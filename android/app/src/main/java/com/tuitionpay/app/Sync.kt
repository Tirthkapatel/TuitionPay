package com.tuitionpay.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * v1.3.0 server sync.
 *
 * Default server URL is EMPTY on purpose: the server is not deployed yet and
 * no domain is owned, so the app must not point at an unowned address.
 * After deploy (Vercel + Turso, see server/README.md), either fill the real
 * URL here as the default or set it in Settings > Server URL on the phone.
 * Example shape only: "https://<your-project>.vercel.app"
 */
val DEFAULT_SERVER_URL: String = BuildConfig.SERVER_URL

/* ---------------- queue persistence ---------------- */

fun syncOpToJson(o: SyncOp): JSONObject = JSONObject().apply {
    put("id", o.id); put("type", o.type); put("entityId", o.entityId)
    put("payload", o.payload); put("createdAt", o.createdAt)
    put("attempts", o.attempts); put("lastError", o.lastError)
}

fun syncOpFromJson(o: JSONObject): SyncOp = SyncOp().apply {
    id = o.optString("id"); type = o.optString("type"); entityId = o.optString("entityId")
    payload = o.optString("payload"); createdAt = o.optLong("createdAt")
    attempts = o.optInt("attempts"); lastError = o.optString("lastError")
}

/* ---------------- payload builders (server field names) ---------------- */

private fun studentPayload(st: Student): JSONObject = JSONObject().apply {
    put("clientId", st.id); put("year", st.year); put("name", st.name); put("std", st.std)
    put("parentPhone", st.parentPhone); put("joiningDate", st.joiningDate)
    put("feeAmount", st.feeAmount); put("feeType", st.feeType); put("dueDay", st.dueDay)
    put("discount", st.discount); put("openingBalance", st.openingBalance)
    put("batchTime", st.batchTime); put("active", st.active)
}

private fun supportMessageBody(m: SupportMessage): JSONObject = JSONObject().apply {
    put("clientId", m.id)
    put("message", if (m.subject.isBlank()) m.message else m.subject + "\n\n" + m.message)
    put("deviceModel", m.device); put("osVersion", m.osVersion); put("appVersion", m.appVersion)
}

private fun supportTicketBody(t: SupportTicket): JSONObject = JSONObject().apply {
    put("clientId", t.id); put("category", t.category); put("description", t.description)
    if (t.screenshotBase64.isNotBlank()) put("screenshotBase64", t.screenshotBase64)
    put("deviceModel", t.device); put("osVersion", t.osVersion); put("appVersion", t.appVersion)
}

private fun activityBody(e: ActivityEvent): JSONObject = JSONObject().apply {
    put("clientId", e.id); put("type", e.type); put("description", e.detail)
    put("meta", JSONObject().apply {
        if (e.amount != 0) put("amount", e.amount)
        if (e.durationSec != 0L) put("durationSec", e.durationSec)
    })
    put("deviceModel", e.device); put("osVersion", e.osVersion); put("appVersion", e.appVersion)
}

/* ---------------- enqueue (called from every mutation site) ---------------- */

private fun AppVm.enqueueOp(type: String, entityId: String, payload: JSONObject,
                            trigger: Boolean = true) {
    if (demoMode) return
    // Student edits coalesce: only the latest snapshot matters (last-write).
    if (type == "student_upsert" || type == "support_resolve") {
        val existing = syncQueue.firstOrNull { it.type == type && it.entityId == entityId }
        if (existing != null) {
            existing.payload = payload.toString()
            if (trigger) { saveData(); syncNow() }
            return
        }
    }
    syncQueue.add(SyncOp().apply {
        id = newId(); this.type = type; this.entityId = entityId
        this.payload = payload.toString(); createdAt = System.currentTimeMillis()
    })
    // Activity is high-volume; keep at most the newest 200 queued events.
    while (syncQueue.count { it.type == "activity" } > 200) {
        val oldest = syncQueue.firstOrNull { it.type == "activity" } ?: break
        syncQueue.remove(oldest)
    }
    if (syncState != "syncing") syncState =
        if (serverUrl.isBlank()) "not_configured" else "pending"
    if (trigger) { saveData(); syncNow() }
}

fun AppVm.queueStudentUpsert(st: Student, trigger: Boolean = true) {
    // Old academic years are read-only on the server; never queue them.
    if (st.year < CURRENT_YEAR) return
    st.updatedAt = System.currentTimeMillis()
    enqueueOp("student_upsert", st.id, JSONObject().apply {
        put("student", studentPayload(st)); put("serverId", st.serverId)
    }, trigger)
}

/** Call BEFORE removing the student locally (snapshot is taken here). */
fun AppVm.queueStudentDelete(st: Student) {
    syncQueue.removeAll { it.type == "student_upsert" && it.entityId == st.id }
    if (st.serverId.isBlank()) {
        // Never reached the server: its queued collects die with it
        // (last-write deletion; local payment rows stay as history).
        val payIds = payments.filter { it.studentId == st.id }.map { it.id }.toSet()
        syncQueue.removeAll { it.type == "collect" && it.entityId in payIds }
        saveData(); return
    }
    enqueueOp("student_delete", st.id, JSONObject().apply {
        put("serverId", st.serverId); put("year", st.year)
    })
}

fun AppVm.queueCollect(p: Payment, st: Student, trigger: Boolean = true) {
    enqueueOp("collect", p.id, JSONObject().apply {
        put("studentLocalId", st.id); put("studentServerId", st.serverId)
        put("amount", p.amount); put("method", p.method); put("utr", p.utr)
        put("year", p.year)
    }, trigger)
}

fun AppVm.queueSupportMessage(m: SupportMessage, trigger: Boolean = true) {
    enqueueOp("support_message", m.id, JSONObject().put("body", supportMessageBody(m)), trigger)
}

fun AppVm.queueSupportTicket(t: SupportTicket, trigger: Boolean = true) {
    enqueueOp("support_ticket", t.id, JSONObject().put("body", supportTicketBody(t)), trigger)
}

fun AppVm.queueSupportResolve(t: SupportTicket) {
    enqueueOp("support_resolve", t.id, JSONObject().put("serverId", t.serverId))
}

fun AppVm.queueActivity(e: ActivityEvent, trigger: Boolean = true) {
    enqueueOp("activity", e.id, JSONObject().apply {
        put("body", activityBody(e)); put("userEmail", e.userEmail)
    }, trigger)
}

/**
 * Self-healing scan before every flush: anything local the server does not
 * have yet (first connect, restored backup, missed hook) gets queued.
 * This is what makes "set Server URL later" migrate existing phone data.
 */
private fun AppVm.scanEnqueueMissing() {
    fun queued(type: String, entityId: String) =
        syncQueue.any { it.type == type && it.entityId == entityId } ||
            syncFailedOps.any { it.type == type && it.entityId == entityId }
    students.filter { it.active && it.serverId.isBlank() && it.year >= CURRENT_YEAR }
        .forEach { if (!queued("student_upsert", it.id)) queueStudentUpsert(it, trigger = false) }
    payments.filter { it.serverId.isBlank() && it.year >= CURRENT_YEAR }.forEach { p ->
        val st = students.firstOrNull { it.id == p.studentId }
        if (st != null && !queued("collect", p.id)) queueCollect(p, st, trigger = false)
    }
    supportMessages.filter { !it.sentToServer }
        .forEach { if (!queued("support_message", it.id)) queueSupportMessage(it, trigger = false) }
    supportTickets.filter { !it.sentToServer }
        .forEach { if (!queued("support_ticket", it.id)) queueSupportTicket(it, trigger = false) }
    activityEvents.filter { !it.sentToServer &&
            (it.userEmail.isBlank() || it.userEmail.equals(userEmail, true)) }
        .takeLast(200)
        .forEach { if (!queued("activity", it.id)) queueActivity(it, trigger = false) }
}

/* ---------------- status text (EN + GU via Strings) ---------------- */

fun AppVm.syncStatusText(): String = when {
    demoMode -> s.demoMode
    serverUrl.isBlank() -> s.syncNotConfigured
    syncState == "syncing" -> s.syncingLabel
    syncState == "login_needed" -> s.syncLoginNeeded
    !online && syncQueue.isNotEmpty() -> s.syncOffline
    syncFailedOps.isNotEmpty() -> s.syncFailedLabel.format(syncFailedOps.size)
    syncQueue.isNotEmpty() -> s.syncPending.format(syncQueue.size)
    syncState == "error" -> s.syncErrorLabel
    lastSyncAt > 0L -> s.syncSynced
    else -> s.serverConnected
}

fun AppVm.retryFailedSync() {
    if (syncFailedOps.isEmpty()) { syncNow(); return }
    syncQueue.addAll(syncFailedOps); syncFailedOps.clear()
    saveData(); syncNow()
}

/* ---------------- the engine ---------------- */

private val syncCallbacks = mutableListOf<() -> Unit>()

/**
 * Push the offline queue (in order), then pull students/history (+ admin
 * support/activity) and merge. Local data remains the source of truth
 * while offline; conflicts are simple last-write, except collect where
 * the server receipt number is authoritative once online.
 * Safe to call from any thread / repeatedly (reconnect, foreground, login).
 */
fun AppVm.syncNow(onDone: () -> Unit = {}) {
    syncScope.launch {
        if (syncRunning) { syncAgain = true; syncCallbacks.add(onDone); return@launch }
        syncRunning = true
        try {
            runSync()
        } catch (e: Exception) {
            if (syncState == "syncing") syncState = "error"
        } finally {
            syncRunning = false
            onDone()
            val cbs = syncCallbacks.toList(); syncCallbacks.clear()
            cbs.forEach { it() }
            if (syncAgain) { syncAgain = false; syncNow() }
        }
    }
}

private suspend fun AppVm.runSync() {
    if (demoMode || serverUrl.isBlank()) { syncState = "not_configured"; return }
    if (!loggedIn || serverToken.isBlank()) { syncState = "login_needed"; return }
    if (!online) { syncState = "offline"; return }
    syncState = "syncing"
    scanEnqueueMissing(); saveData()

    var stopped = false
    while (syncQueue.isNotEmpty()) {
        val op = syncQueue.first()
        op.attempts++
        try {
            executeOp(op)
            syncQueue.remove(op); saveData()
        } catch (e: ApiNetworkException) {
            syncState = "offline"; stopped = true; break
        } catch (e: ApiServerException) {
            when {
                e.code == 401 -> { syncState = "login_needed"; stopped = true; break }
                e.code in listOf(400, 403, 404, 409, 413) -> {
                    // Permanent rejection (e.g. overpay after a conflict, old
                    // year): park it for manual retry, keep syncing the rest.
                    op.lastError = "http_" + e.code
                    syncQueue.remove(op); syncFailedOps.add(op); saveData()
                }
                else -> { syncState = "error"; stopped = true; break }
            }
        } catch (e: Exception) {
            syncState = "error"; stopped = true; break
        }
    }
    if (stopped) { saveData(); return }

    // Pull phase: server rows merge into local (last-write; rows with a
    // pending/failed local write are not overwritten).
    try {
        for (y in YEARS) {
            val stu = withContext(Dispatchers.IO) { Api.students(serverUrl, serverToken, y) }
            mergeStudents(y, stu.optJSONArray("students"))
            val pay = withContext(Dispatchers.IO) { Api.payments(serverUrl, serverToken, y) }
            mergePayments(y, pay.optJSONArray("payments"))
        }
        if (isAdmin) {
            val sup = withContext(Dispatchers.IO) { Api.adminSupport(serverUrl, serverToken) }
            mergeSupport(sup)
            pullAdminActivity()
        }
        lastSyncAt = System.currentTimeMillis(); saveSettings()
    } catch (e: ApiNetworkException) {
        syncState = "offline"; saveData(); return
    } catch (e: ApiServerException) {
        syncState = if (e.code == 401) "login_needed" else "error"; saveData(); return
    }
    syncState = when {
        syncFailedOps.isNotEmpty() -> "error"
        syncQueue.isNotEmpty() -> "pending"
        else -> "synced"
    }
    serverError = ""
    saveData()
}

private suspend fun AppVm.executeOp(op: SyncOp) {
    val payload = try { JSONObject(op.payload) } catch (e: Exception) { JSONObject() }
    when (op.type) {
        "student_upsert" -> {
            val body = payload.optJSONObject("student") ?: JSONObject()
            val local = students.firstOrNull { it.id == op.entityId }
            var serverId = local?.serverId?.ifBlank { payload.optString("serverId") }
                ?: payload.optString("serverId")
            val resp = if (serverId.isBlank()) {
                withContext(Dispatchers.IO) { Api.createStudent(serverUrl, serverToken, body) }
            } else try {
                withContext(Dispatchers.IO) {
                    Api.updateStudent(serverUrl, serverToken, serverId, body) }
            } catch (e: ApiServerException) {
                // Server row gone (fresh DB): recreate; clientId dedupe keeps
                // this safe if the row actually exists under another id.
                if (e.code != 404) throw e
                serverId = ""
                withContext(Dispatchers.IO) { Api.createStudent(serverUrl, serverToken, body) }
            }
            val sid = resp.optJSONObject("student")?.optString("id") ?: ""
            if (sid.isNotBlank()) local?.serverId = sid
        }
        "student_delete" -> {
            val serverId = payload.optString("serverId")
            if (serverId.isNotBlank()) try {
                withContext(Dispatchers.IO) { Api.deleteStudent(serverUrl, serverToken, serverId) }
            } catch (e: ApiServerException) {
                if (e.code != 404) throw e // already gone = done
            }
        }
        "collect" -> {
            val local = payments.firstOrNull { it.id == op.entityId }
            if (local != null && local.serverId.isNotBlank()) return
            val student = students.firstOrNull { it.id == payload.optString("studentLocalId") }
            val studentServerId = student?.serverId?.ifBlank { payload.optString("studentServerId") }
                ?: payload.optString("studentServerId")
            if (studentServerId.isBlank()) throw ApiServerException(409)
            val resp = withContext(Dispatchers.IO) {
                Api.collect(serverUrl, serverToken, studentServerId,
                    payload.optInt("amount"), payload.optString("method", "cash"),
                    payload.optString("utr"), op.entityId)
            }
            val pay = resp.optJSONObject("payment")
            if (local != null && pay != null) {
                local.serverId = pay.optString("id")
                // Server receipt number is authoritative.
                val receipt = resp.optString("receiptNo").ifBlank { pay.optString("receiptNo") }
                if (receipt.isNotBlank()) local.receiptNo = receipt
                local.allocations = allocationsToLocal(pay.optJSONArray("allocations"))
                    .ifBlank { local.allocations }
            }
        }
        "support_message" -> {
            val local = supportMessages.firstOrNull { it.id == op.entityId }
            if (local != null && local.sentToServer && local.serverId.isNotBlank()) return
            val resp = withContext(Dispatchers.IO) {
                Api.supportMessage(serverUrl, serverToken,
                    payload.optJSONObject("body") ?: JSONObject()) }
            if (local != null) {
                local.serverId = resp.optJSONObject("message")?.optString("id") ?: local.serverId
                local.sentToServer = true
            }
        }
        "support_ticket" -> {
            val local = supportTickets.firstOrNull { it.id == op.entityId }
            if (local != null && local.sentToServer && local.serverId.isNotBlank()) return
            val resp = withContext(Dispatchers.IO) {
                Api.supportTicket(serverUrl, serverToken,
                    payload.optJSONObject("body") ?: JSONObject()) }
            if (local != null) {
                local.serverId = resp.optJSONObject("ticket")?.optString("id") ?: local.serverId
                local.sentToServer = true
            }
        }
        "support_resolve" -> {
            val local = supportTickets.firstOrNull { it.id == op.entityId }
            val serverId = local?.serverId?.ifBlank { payload.optString("serverId") }
                ?: payload.optString("serverId")
            if (serverId.isBlank()) throw ApiServerException(409)
            try {
                withContext(Dispatchers.IO) { Api.resolveTicket(serverUrl, serverToken, serverId) }
            } catch (e: ApiServerException) {
                if (e.code != 404) throw e
            }
        }
        "activity" -> {
            val local = activityEvents.firstOrNull { it.id == op.entityId }
            if (local != null && local.sentToServer) return
            val owner = payload.optString("userEmail")
            // Never attribute another user's queued activity to this login.
            if (owner.isNotBlank() && !owner.equals(userEmail, true)) return
            val resp = withContext(Dispatchers.IO) {
                Api.activityEvent(serverUrl, serverToken,
                    payload.optJSONObject("body") ?: JSONObject()) }
            if (local != null) {
                local.serverId = resp.optJSONObject("event")?.optString("id") ?: local.serverId
                local.sentToServer = true
            }
        }
        else -> { /* unknown op from a newer version: drop it */ }
    }
}

/* ---------------- pull merge ---------------- */

/** Server allocations [{key,amount}] -> local "period:amount;..." string. */
fun allocationsToLocal(arr: JSONArray?): String {
    if (arr == null) return ""
    val parts = mutableListOf<String>()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val key = o.optString("key")
        val period = when {
            key == "opening" -> "Opening balance"
            key.startsWith("yearly-") -> key.removePrefix("yearly-")
            else -> key
        }
        if (period.isNotBlank()) parts.add(period + ":" + o.optInt("amount"))
    }
    return parts.joinToString(";")
}

private fun parseIsoMs(v: String): Long =
    try { Instant.parse(v).toEpochMilli() } catch (e: Exception) { 0L }

private fun AppVm.mergeStudents(year: String, arr: JSONArray?) {
    if (arr == null) return
    val pendingLocal = (syncQueue + syncFailedOps)
        .filter { it.type == "student_upsert" }.map { it.entityId }.toSet()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val sid = o.optString("id"); if (sid.isBlank()) continue
        var local = students.firstOrNull { it.serverId == sid }
        if (local == null) {
            // Adopt an unsynced local twin instead of duplicating it.
            local = students.firstOrNull {
                it.serverId.isBlank() && it.year == year &&
                    it.name.equals(o.optString("name"), true) &&
                    it.parentPhone == o.optString("parentPhone") &&
                    it.std == o.optInt("std")
            }
        }
        if (local == null) {
            val clientId = o.optString("clientId")
            local = Student().apply {
                id = if (clientId.isNotBlank() && students.none { it.id == clientId })
                    clientId else newId()
            }
            students.add(local)
        }
        local.serverId = sid
        if (local.id in pendingLocal) continue // local last-write still pending
        local.apply {
            this.year = o.optString("year", year); name = o.optString("name")
            std = o.optInt("std", 1); parentPhone = o.optString("parentPhone")
            joiningDate = o.optString("joiningDate"); feeAmount = o.optInt("feeAmount")
            feeType = o.optString("feeType", "monthly"); dueDay = o.optInt("dueDay", 10)
            discount = o.optInt("discount"); openingBalance = o.optInt("openingBalance")
            batchTime = o.optString("batchTime"); active = o.optBoolean("active", true)
        }
    }
}

private fun AppVm.mergePayments(year: String, arr: JSONArray?) {
    if (arr == null) return
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val sid = o.optString("id"); if (sid.isBlank()) continue
        if (sid in deletedPaymentServerIds) continue
        var local = payments.firstOrNull { it.serverId == sid }
            ?: payments.firstOrNull { it.serverId.isBlank() && it.id == o.optString("clientId") }
        if (local == null) {
            val student = students.firstOrNull { it.serverId == o.optString("studentId") }
                ?: continue
            val clientId = o.optString("clientId")
            local = Payment().apply {
                id = if (clientId.isNotBlank() && payments.none { it.id == clientId })
                    clientId else newId()
                studentId = student.id
            }
            payments.add(local)
        }
        local.apply {
            serverId = sid; this.year = o.optString("year", year)
            amount = o.optInt("amount"); method = o.optString("method", "cash")
            utr = o.optString("utr")
            allocations = allocationsToLocal(o.optJSONArray("allocations"))
                .ifBlank { allocations }
            createdAt = o.optString("createdAt").take(10).ifBlank { createdAt }
            receiptNo = o.optString("receiptNo").ifBlank { receiptNo }
        }
    }
}

private fun AppVm.mergeSupport(resp: JSONObject) {
    resp.optJSONArray("messages")?.let { arr ->
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sid = o.optString("id"); if (sid.isBlank()) continue
            var local = supportMessages.firstOrNull { it.serverId == sid }
                ?: supportMessages.firstOrNull { it.id == o.optString("clientId") }
            if (local == null) {
                local = SupportMessage().apply {
                    id = o.optString("clientId").ifBlank { newId() }
                    subject = "TuitionPay - Support"
                }
                supportMessages.add(local)
            }
            local.apply {
                serverId = sid; sentToServer = true
                message = o.optString("message").ifBlank { message }
                fromName = o.optString("userName").ifBlank { fromName }
                fromEmail = o.optString("email").ifBlank { fromEmail }
                device = o.optString("deviceModel").ifBlank { device }
                osVersion = o.optString("osVersion").ifBlank { osVersion }
                appVersion = o.optString("appVersion").ifBlank { appVersion }
                val at = parseIsoMs(o.optString("createdAt"))
                if (at > 0L) createdAt = at
            }
        }
    }
    resp.optJSONArray("tickets")?.let { arr ->
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sid = o.optString("id"); if (sid.isBlank()) continue
            var local = supportTickets.firstOrNull { it.serverId == sid }
                ?: supportTickets.firstOrNull { it.id == o.optString("clientId") }
            if (local == null) {
                local = SupportTicket().apply {
                    id = o.optString("clientId").ifBlank { newId() }
                }
                supportTickets.add(local)
            }
            local.apply {
                serverId = sid; sentToServer = true
                category = o.optString("category", category)
                description = o.optString("description").ifBlank { description }
                status = o.optString("status", status)
                fromName = o.optString("userName").ifBlank { fromName }
                fromEmail = o.optString("email").ifBlank { fromEmail }
                device = o.optString("deviceModel").ifBlank { device }
                osVersion = o.optString("osVersion").ifBlank { osVersion }
                appVersion = o.optString("appVersion").ifBlank { appVersion }
                val at = parseIsoMs(o.optString("createdAt"))
                if (at > 0L) createdAt = at
            }
        }
    }
}

private suspend fun AppVm.pullAdminActivity() {
    val resp = withContext(Dispatchers.IO) { Api.adminActivityUsers(serverUrl, serverToken) }
    val users = resp.optJSONArray("users") ?: return
    for (i in 0 until minOf(users.length(), 50)) {
        val u = users.optJSONObject(i) ?: continue
        val email = u.optString("email"); if (email.isBlank()) continue
        val ku = knownUsers.firstOrNull { it.email.equals(email, true) }
            ?: KnownUser().also { knownUsers.add(it) }
        ku.apply {
            name = u.optString("name").ifBlank { name }; this.email = email
            role = roleFor(email, u.optString("role", "teacher"))
            val seen = parseIsoMs(u.optString("lastSeen"))
            if (seen > 0L) lastSeenAt = seen
            lastDevice = u.optString("lastDevice").ifBlank { lastDevice }
            loginCount = maxOf(loginCount, u.optInt("totalLogins"))
        }
        val uid = u.optString("id"); if (uid.isBlank()) continue
        val detailResp = withContext(Dispatchers.IO) {
            Api.adminActivityUser(serverUrl, serverToken, uid) }
        val events = detailResp.optJSONArray("events") ?: continue
        for (j in 0 until events.length()) {
            val o = events.optJSONObject(j) ?: continue
            val sid = o.optString("id"); if (sid.isBlank()) continue
            var local = activityEvents.firstOrNull { it.serverId == sid }
                ?: activityEvents.firstOrNull { it.id == o.optString("clientId") }
            if (local == null) {
                local = ActivityEvent().apply {
                    id = o.optString("clientId").ifBlank { newId() }
                }
                activityEvents.add(local)
            }
            val meta = o.optJSONObject("meta")
            local.apply {
                serverId = sid; sentToServer = true
                type = o.optString("type", type)
                userEmail = email; userName = u.optString("name").ifBlank { userName }
                this.detail = o.optString("description").ifBlank { this.detail }
                amount = meta?.optInt("amount") ?: amount
                durationSec = meta?.optLong("durationSec") ?: durationSec
                device = o.optString("deviceModel").ifBlank { device }
                osVersion = o.optString("osVersion").ifBlank { osVersion }
                appVersion = o.optString("appVersion").ifBlank { appVersion }
                val at = parseIsoMs(o.optString("createdAt"))
                if (at > 0L) createdAt = at
            }
        }
    }
    while (activityEvents.size > 500) activityEvents.removeAt(0)
}
