package com.tuitionpay.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.security.MessageDigest
import android.os.Build

class AppVm(private val ctx: Context) {
    var tick by mutableStateOf(0); private set
    var demoMode by mutableStateOf(false)
    var loggedIn by mutableStateOf(false)
    var userName by mutableStateOf("")
    var userEmail by mutableStateOf("")
    var userRole by mutableStateOf("teacher")
    /** Single-admin rule: real mode = only ADMIN_EMAIL; demo mode keeps a
     *  clearly-labelled demo admin for testing only. */
    val isAdmin: Boolean get() = loggedIn && userRole == "admin" &&
        (if (demoMode) true else userEmail.equals(ADMIN_EMAIL, ignoreCase = true))
    val isDemoAdmin: Boolean get() = demoMode && isAdmin
    var gu by mutableStateOf(true)
    var dark by mutableStateOf(false)
    var year by mutableStateOf(CURRENT_YEAR)
    var serverUrl by mutableStateOf(DEFAULT_SERVER_URL)
    var serverToken by mutableStateOf("")
    var upiId by mutableStateOf("")
    var holderName by mutableStateOf("")
    var announcement by mutableStateOf("")
    var maintenance by mutableStateOf(false)
    var forceUpdate by mutableStateOf(false)
    var pinEnabled by mutableStateOf(false)
    var pinHash by mutableStateOf("")
    /** Admin force-reset: hash cleared, new PIN required on next open. */
    var pinResetPending by mutableStateOf(false)
    var pinResetJustNow = false
    var locked by mutableStateOf(false)
    var lastBackupAt by mutableStateOf("")
    var defaultBatchTime by mutableStateOf("")
    var nameSetupDismissed by mutableStateOf(false)
    var loading by mutableStateOf(true)
    var online by mutableStateOf(true)
    var serverError by mutableStateOf("")
    // ---- v1.3.0 server sync (engine in Sync.kt) ----
    /** idle | syncing | synced | pending | offline | error | not_configured | login_needed */
    var syncState by mutableStateOf("idle")
    var lastSyncAt by mutableStateOf(0L)
    val syncQueue = mutableStateListOf<SyncOp>()
    /** Ops the server permanently rejected (4xx). Kept for manual retry. */
    val syncFailedOps = mutableStateListOf<SyncOp>()
    /** Server payments deleted on this phone (server has no payment-delete
     *  endpoint, so pull-merge must not resurrect them here). */
    val deletedPaymentServerIds = mutableStateListOf<String>()
    var syncRunning = false
    var syncAgain = false
    /** Sections whose skeleton already showed this session (no repeat flicker). */
    val visitedSections = mutableSetOf<String>()

    // Snapshot lists: only composables that read them recompose on change,
    // instead of the whole app recomposing via a root tick read.
    val supportMessages = mutableStateListOf<SupportMessage>()
    val supportTickets = mutableStateListOf<SupportTicket>()
    val activityEvents = mutableStateListOf<ActivityEvent>()
    val adminNotifications = mutableStateListOf<AdminNotification>()
    val knownUsers = mutableStateListOf<KnownUser>()
    var appConfigRemote by mutableStateOf(AppConfigRemote())
    /** Config pushed in demo must never lock out real mode. */
    var appConfigFromDemo by mutableStateOf(false)
    var dismissedUpdateVersion by mutableStateOf("")
    val configApplies: Boolean get() = !appConfigFromDemo || demoMode
    /** v1.4.0 pending-confirmation intents (QR shown, money not yet
     *  confirmed). Persisted in the data file, demo/real separate. */
    val pendingConfirms = mutableStateListOf<PendingConfirm>()
    /** Auto-dialog on Home once per app open (not persisted). */
    var pendingPromptShown = false
    val students = mutableStateListOf<Student>()
    val payments = mutableStateListOf<Payment>()
    val feeStructure = mutableStateMapOf<Int, Int>()
    val users = mutableStateListOf<JSONObject>()

    private var cachedS: S? = null
    private var cachedGu: Boolean? = null
    val s: S get() {
        if (cachedS == null || cachedGu != gu) { cachedS = strings(gu); cachedGu = gu }
        return cachedS!!
    }
    private val io = Executors.newSingleThreadExecutor()
    /** Sync runs on Main (state mutations) with network on IO. */
    val syncScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
    private val rowsCache = HashMap<String, List<LedgerRow>>()
    private val pendingCache = HashMap<String, Int>()
    val readOnly: Boolean get() = year < CURRENT_YEAR

    private fun file(name: String) = File(ctx.filesDir, name)
    private fun dataFile() = file(if (demoMode) "demo-data.json" else "real-data.json")

    fun bump() { rowsCache.clear(); pendingCache.clear(); tick++ }

    fun init() {
        loadSettings()
        loadData()
    }

    private fun loadSettings() {
        val f = file("settings.json"); if (!f.exists()) return
        try {
            val o = JSONObject(f.readText())
            gu = o.optBoolean("gu", true); dark = o.optBoolean("dark", false)
            year = o.optString("year", CURRENT_YEAR)
            serverUrl = o.optString("serverUrl", "").ifBlank { DEFAULT_SERVER_URL }
            serverToken = o.optString("serverToken", "")
            lastSyncAt = o.optLong("lastSyncAt", 0L)
            upiId = o.optString("upiId", ""); holderName = o.optString("holderName", "")
            demoMode = o.optBoolean("demoMode", false)
            userName = o.optString("userName", ""); userRole = o.optString("userRole", "teacher")
            loggedIn = o.optBoolean("loggedIn", false)
            announcement = o.optString("announcement", "")
            maintenance = o.optBoolean("maintenance", false)
            forceUpdate = o.optBoolean("forceUpdate", false)
            pinEnabled = o.optBoolean("pinEnabled", false); pinHash = o.optString("pinHash", "")
            lastBackupAt = o.optString("lastBackupAt", "")
            defaultBatchTime = o.optString("defaultBatchTime", "")
            nameSetupDismissed = o.optBoolean("nameSetupDismissed", false)
            userEmail = o.optString("userEmail", "")
            pinResetPending = o.optBoolean("pinResetPending", false)
            appConfigFromDemo = o.optBoolean("appConfigFromDemo", false)
            dismissedUpdateVersion = o.optString("dismissedUpdateVersion", "")
            val cfgJson = o.optJSONObject("appConfigRemote")
            if (cfgJson != null) appConfigRemote = appConfigFromJson(cfgJson)
            else if (maintenance) appConfigRemote.maintenanceMode = true // legacy switch
            // Single-admin migration: old role-chooser admin accounts in real
            // mode are downgraded unless the email is the one admin email.
            if (!demoMode && userRole == "admin" &&
                !userEmail.equals(ADMIN_EMAIL, ignoreCase = true)) userRole = "teacher"
        } catch (e: Exception) { }
    }

    fun saveSettings() {
        val o = JSONObject()
        o.put("gu", gu); o.put("dark", dark); o.put("year", year); o.put("serverUrl", serverUrl)
        o.put("serverToken", serverToken); o.put("lastSyncAt", lastSyncAt)
        o.put("upiId", upiId); o.put("holderName", holderName); o.put("demoMode", demoMode)
        o.put("userName", userName); o.put("userRole", userRole); o.put("loggedIn", loggedIn)
        o.put("announcement", announcement); o.put("maintenance", maintenance)
        o.put("forceUpdate", forceUpdate); o.put("pinEnabled", pinEnabled)
        o.put("pinHash", pinHash); o.put("lastBackupAt", lastBackupAt)
        o.put("defaultBatchTime", defaultBatchTime); o.put("nameSetupDismissed", nameSetupDismissed)
        o.put("userEmail", userEmail); o.put("pinResetPending", pinResetPending)
        o.put("appConfigFromDemo", appConfigFromDemo)
        o.put("dismissedUpdateVersion", dismissedUpdateVersion)
        o.put("appConfigRemote", appConfigToJson(appConfigRemote))
        val txt = o.toString(); io.execute { try { file("settings.json").writeText(txt) } catch (e: Exception) {} }
    }

    fun loadData() {
        students.clear(); payments.clear(); feeStructure.clear(); users.clear()
        pendingConfirms.clear()
        supportMessages.clear(); supportTickets.clear(); activityEvents.clear()
        adminNotifications.clear(); knownUsers.clear()
        syncQueue.clear(); syncFailedOps.clear(); deletedPaymentServerIds.clear()
        val f = dataFile()
        if (!f.exists()) {
            if (demoMode) seedDemo()
            saveData(); bump(); return
        }
        try {
            val o = JSONObject(f.readText())
            val sa = o.optJSONArray("students") ?: JSONArray()
            for (i in 0 until sa.length()) students.add(studentFromJson(sa.getJSONObject(i)))
            val pa = o.optJSONArray("payments") ?: JSONArray()
            for (i in 0 until pa.length()) payments.add(paymentFromJson(pa.getJSONObject(i)))
            val fs = o.optJSONObject("feeStructure") ?: JSONObject()
            fs.keys().forEach { k -> feeStructure[k.toInt()] = fs.optInt(k) }
            val ua = o.optJSONArray("users") ?: JSONArray()
            for (i in 0 until ua.length()) users.add(ua.getJSONObject(i))
            // v1.2.0 additions: absent keys in old files default to empty.
            o.optJSONArray("supportMessages")?.let { a ->
                for (i in 0 until a.length()) supportMessages.add(supportMessageFromJson(a.getJSONObject(i))) }
            o.optJSONArray("supportTickets")?.let { a ->
                for (i in 0 until a.length()) supportTickets.add(supportTicketFromJson(a.getJSONObject(i))) }
            o.optJSONArray("activityEvents")?.let { a ->
                for (i in 0 until a.length()) activityEvents.add(activityEventFromJson(a.getJSONObject(i))) }
            o.optJSONArray("adminNotifications")?.let { a ->
                for (i in 0 until a.length()) adminNotifications.add(adminNotificationFromJson(a.getJSONObject(i))) }
            o.optJSONArray("knownUsers")?.let { a ->
                for (i in 0 until a.length()) knownUsers.add(knownUserFromJson(a.getJSONObject(i))) }
            // v1.3.0 sync queue: absent in old files = empty queue.
            o.optJSONArray("syncQueue")?.let { a ->
                for (i in 0 until a.length()) syncQueue.add(syncOpFromJson(a.getJSONObject(i))) }
            o.optJSONArray("syncFailedOps")?.let { a ->
                for (i in 0 until a.length()) syncFailedOps.add(syncOpFromJson(a.getJSONObject(i))) }
            o.optJSONArray("deletedPaymentServerIds")?.let { a ->
                for (i in 0 until a.length()) deletedPaymentServerIds.add(a.optString(i)) }
            // v1.4.0 pending-confirmation intents: absent in old files = none.
            o.optJSONArray("pendingConfirms")?.let { a ->
                for (i in 0 until a.length()) pendingConfirms.add(pendingConfirmFromJson(a.getJSONObject(i))) }
        } catch (e: Exception) { }
        // v1.4.3 migration: older builds echoed a sent admin notification
        // into the persistent announcement strip. Clear that stale echo.
        if (announcement.isNotBlank() && adminNotifications.any {
                announcement == it.title + " — " + it.body }) {
            announcement = ""; saveSettings()
        }
        syncKnownUsersFromLegacy()
        bump()
    }

    /** Legacy users[] JSON -> knownUsers (once), roles normalized. */
    fun syncKnownUsersFromLegacy() {
        users.forEach { u ->
            val em = u.optString("email")
            if (em.isNotBlank() && knownUsers.none { it.email.equals(em, true) }) {
                knownUsers.add(KnownUser().apply {
                    name = u.optString("name"); email = em; phone = u.optString("phone")
                    role = roleFor(em, u.optString("role", "teacher"))
                })
            }
        }
        if (loggedIn && userEmail.isNotBlank()) touchKnownUser(userEmail, userName, "", userRole, false)
    }

    fun roleFor(email: String, claimed: String): String = when {
        demoMode -> claimed.ifBlank { "teacher" }
        email.equals(ADMIN_EMAIL, ignoreCase = true) -> "admin"
        else -> "teacher"
    }

    fun deviceLabel(): String = listOf(Build.MANUFACTURER, Build.MODEL)
        .filter { it.isNotBlank() }.joinToString(" ").ifBlank { "Android" }
    fun osLabel(): String = "Android " + (Build.VERSION.RELEASE ?: "")

    fun touchKnownUser(email: String, name: String, phone: String, role: String,
                       countLogin: Boolean) {
        if (email.isBlank()) return
        val existing = knownUsers.firstOrNull { it.email.equals(email, true) }
        val ku = existing ?: KnownUser().also { knownUsers.add(it) }
        if (name.isNotBlank()) ku.name = name
        ku.email = email
        if (phone.isNotBlank()) ku.phone = phone
        ku.role = roleFor(email, role)
        ku.lastSeenAt = System.currentTimeMillis(); ku.lastDevice = deviceLabel()
        if (countLogin) ku.loginCount++
    }

    /** Local activity log. NEVER pass passwords/PINs in detail. */
    fun logActivity(type: String, detail: String = "", amount: Int = 0, durationSec: Long = 0) {
        activityEvents.add(ActivityEvent().apply {
            id = newId(); this.type = type; userEmail = this@AppVm.userEmail
            userName = this@AppVm.userName; this.detail = detail; this.amount = amount
            this.durationSec = durationSec; device = deviceLabel(); osVersion = osLabel()
            appVersion = APP_VERSION_NAME; createdAt = System.currentTimeMillis()
        })
        while (activityEvents.size > 500) activityEvents.removeAt(0)
        if (userEmail.isNotBlank()) touchKnownUser(userEmail, userName, "", userRole, false)
        queueActivity(activityEvents.last())
        saveData()
    }

    private fun dataJson(): String {
        val o = JSONObject()
        o.put("students", JSONArray(students.map { studentToJson(it) }))
        o.put("payments", JSONArray(payments.map { paymentToJson(it) }))
        val fs = JSONObject(); feeStructure.forEach { (k, v) -> fs.put(k.toString(), v) }
        o.put("feeStructure", fs)
        o.put("users", JSONArray(users))
        o.put("supportMessages", JSONArray(supportMessages.map { supportMessageToJson(it) }))
        o.put("supportTickets", JSONArray(supportTickets.map { supportTicketToJson(it) }))
        o.put("activityEvents", JSONArray(activityEvents.map { activityEventToJson(it) }))
        o.put("adminNotifications", JSONArray(adminNotifications.map { adminNotificationToJson(it) }))
        o.put("knownUsers", JSONArray(knownUsers.map { knownUserToJson(it) }))
        o.put("syncQueue", JSONArray(syncQueue.map { syncOpToJson(it) }))
        o.put("syncFailedOps", JSONArray(syncFailedOps.map { syncOpToJson(it) }))
        o.put("deletedPaymentServerIds", JSONArray(deletedPaymentServerIds.toList()))
        o.put("pendingConfirms", JSONArray(pendingConfirms.map { pendingConfirmToJson(it) }))
        return o.toString()
    }

    fun saveData() {
        val txt = dataJson(); val f = dataFile()
        io.execute { try { f.writeText(txt) } catch (e: Exception) {} }
        bump()
    }

    /** Synchronous save for pending-confirmation changes: the intent must
     *  be on disk before the QR is shown / the app can be closed. */
    fun saveDataNow() {
        try { dataFile().writeText(dataJson()) } catch (e: Exception) { }
        bump()
    }

    /** Record (or refresh) a pending intent for a shown Collect QR.
     *  Same student+amount reuses the existing intent (no duplicates when
     *  the QR screen is revisited). Returns the intent id. */
    fun addPendingConfirm(st: Student, amount: Int, note: String): String {
        if (amount <= 0) return ""
        val existing = pendingConfirms.firstOrNull {
            it.studentId == st.id && it.amount == amount }
        if (existing != null) {
            existing.studentName = st.name; existing.std = st.std; existing.note = note
            saveDataNow(); return existing.id
        }
        val pc = PendingConfirm().apply {
            id = newId(); studentId = st.id; studentName = st.name; std = st.std
            this.amount = amount; this.note = note; createdAt = System.currentTimeMillis()
        }
        pendingConfirms.add(pc)
        pendingPromptShown = false
        saveDataNow()
        return pc.id
    }

    /** Amount edited while the same QR is still on screen: move the same
     *  intent instead of stacking one intent per typed digit. */
    fun updatePendingConfirm(id: String, st: Student, amount: Int, note: String): String {
        val pc = pendingConfirms.firstOrNull { it.id == id }
            ?: return addPendingConfirm(st, amount, note)
        // Another intent already covers this student+amount: drop this one.
        val dup = pendingConfirms.firstOrNull {
            it.id != id && it.studentId == st.id && it.amount == amount }
        if (dup != null) { pendingConfirms.remove(pc); saveDataNow(); return dup.id }
        pc.studentId = st.id; pc.studentName = st.name; pc.std = st.std
        pc.amount = amount; pc.note = note; pc.createdAt = System.currentTimeMillis()
        saveDataNow(); return pc.id
    }

    fun removePendingConfirm(id: String) {
        if (id.isBlank()) return
        if (pendingConfirms.removeAll { it.id == id }) saveDataNow()
    }

    fun backupJson(): String {
        val o = JSONObject()
        o.put("app", "Your Tuition Classes"); o.put("exportedAt", LocalDate.now().toString())
        o.put("demoMode", demoMode)
        o.put("students", JSONArray(students.map { studentToJson(it) }))
        o.put("payments", JSONArray(payments.map { paymentToJson(it) }))
        val fs = JSONObject(); feeStructure.forEach { (k, v) -> fs.put(k.toString(), v) }
        o.put("feeStructure", fs)
        return o.toString(2)
    }

    // ---- domain helpers ----
    fun yearStudents(): List<Student> = students.filter { it.year == year && it.active }
    fun yearPayments(): List<Payment> = payments.filter { it.year == year }
    fun rowsOf(st: Student): List<LedgerRow> =
        rowsCache.getOrPut(st.id) { ledgerRows(st, payments) }
    fun pendingOf(st: Student): Int =
        pendingCache.getOrPut(st.id) { pendingTotal(rowsOf(st)) }

    fun collect(st: Student, amount: Int, method: String, utr: String, presetId: String = ""): Payment? {
        val alloc = allocate(rowsOf(st), amount) ?: return null
        val seq = payments.count { it.year == st.year } + 1
        val p = Payment().apply {
            id = presetId.ifBlank { newId() }; studentId = st.id; year = st.year; this.amount = amount
            this.method = method; this.utr = utr; allocations = alloc
            createdAt = LocalDate.now().toString()
            receiptNo = "SH-${st.year.take(4)}-" + seq.toString().padStart(4, '0')
        }
        payments.add(p)
        queueCollect(p, st)
        logActivity("fee_collected", st.name + " • " + method, amount)
        return p
    }

    fun promote(fromYear: String, toYear: String): Int {
        var count = 0
        students.filter { it.year == fromYear && it.active && it.std < 12 }.forEach { st ->
            if (students.none { it.year == toYear && it.name == st.name && it.parentPhone == st.parentPhone }) {
                val promoted = st.copy(id = newId(), year = toYear, std = st.std + 1,
                    joiningDate = LocalDate.now().toString(), openingBalance = pendingOf(st),
                    serverId = "", updatedAt = System.currentTimeMillis())
                students.add(promoted); queueStudentUpsert(promoted)
                count++
            }
        }
        saveData(); return count
    }


    /** Pull-to-refresh: push the offline queue, then pull server data.
     *  Local data stays the source of truth while offline. */
    fun refreshData(onDone: () -> Unit) {
        syncNow {
            serverError = when (syncState) {
                "offline" -> "network"; "error", "login_needed" -> "server"; else -> ""
            }
            onDone()
        }
    }

    fun deletePayment(p: Payment) {
        payments.remove(p)
        // Never reached the server: just drop its queued collect.
        syncQueue.removeAll { it.type == "collect" && it.entityId == p.id }
        syncFailedOps.removeAll { it.type == "collect" && it.entityId == p.id }
        // Already on the server: no server delete endpoint exists, so keep a
        // tombstone so pull-merge does not resurrect it on this phone.
        if (p.serverId.isNotBlank() && p.serverId !in deletedPaymentServerIds)
            deletedPaymentServerIds.add(p.serverId)
        saveData()
    }

    fun hashPin(pin: String): String {
        val d = MessageDigest.getInstance("SHA-256")
            .digest(("shree-hari-pin:" + pin).toByteArray(Charsets.UTF_8))
        return d.joinToString("") { "%02x".format(it) }
    }
    fun checkPin(pin: String): Boolean = pinEnabled && pinHash.isNotBlank() && hashPin(pin) == pinHash
    fun setPin(pin: String) {
        pinHash = hashPin(pin); pinEnabled = true
        pinResetPending = false; pinResetJustNow = false; saveSettings()
    }
    /** Admin force PIN reset for the user on THIS phone: hash cleared only,
     *  the old PIN is never shown anywhere. New PIN required next open. */
    fun forcePinResetLocal() {
        pinHash = ""; pinEnabled = false; locked = false
        pinResetPending = true; pinResetJustNow = true; saveSettings()
    }
    fun removePin() { pinHash = ""; pinEnabled = false; locked = false; pinResetPending = false; saveSettings() }

    /** Validate + restore a backup JSON. Returns (students, payments) counts. */
    fun restoreBackup(jsonText: String): Pair<Int, Int> {
        val o = JSONObject(jsonText)
        if (o.optString("app") != "Your Tuition Classes")
            throw IllegalArgumentException("bad backup")
        val sa = o.optJSONArray("students") ?: throw IllegalArgumentException("bad backup")
        val pa = o.optJSONArray("payments") ?: throw IllegalArgumentException("bad backup")
        val newStudents = (0 until sa.length()).map { studentFromJson(sa.getJSONObject(it)) }
        val newPayments = (0 until pa.length()).map { paymentFromJson(pa.getJSONObject(it)) }
        if (newStudents.any { it.name.isBlank() }) throw IllegalArgumentException("bad backup")
        students.clear(); students.addAll(newStudents)
        payments.clear(); payments.addAll(newPayments)
        // Old queue ops referred to pre-restore data; the next sync re-scans
        // restored rows and enqueues whatever the server does not have yet.
        syncQueue.clear(); syncFailedOps.clear()
        o.optJSONObject("feeStructure")?.let { fs ->
            feeStructure.clear(); fs.keys().forEach { k -> feeStructure[k.toInt()] = fs.optInt(k) }
        }
        saveData()
        return newStudents.size to newPayments.size
    }

    fun markBackupDone() {
        lastBackupAt = LocalDate.now().toString(); saveSettings()
    }

    /** Launch check: local config always; server config when URL configured.
     *  Fails silently offline (local config stays). */
    fun fetchAppConfig(onDone: () -> Unit = {}) {
        if (serverUrl.isBlank()) { onDone(); return }
        io.execute {
            try {
                val r = Api.appConfig(serverUrl, serverToken)
                val cfg = appConfigFromJson(r.optJSONObject("config") ?: r)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    appConfigRemote = cfg; appConfigFromDemo = false
                    maintenance = cfg.maintenanceMode; saveSettings(); bump(); onDone()
                }
            } catch (e: Exception) {
                android.os.Handler(android.os.Looper.getMainLooper()).post { onDone() }
            }
        }
    }

    private fun seedDemo() {
        val t = today()
        fun join(monthsAgo: Long) = t.minusMonths(monthsAgo).withDayOfMonth(1).toString()
        fun add(name: String, std: Int, fee: Int, type: String, monthsAgo: Long,
                paidMonths: Int, phone: String, opening: Int = 0, yr: String = CURRENT_YEAR,
                method: String = "cash") {
            val st = Student().apply {
                id = newId(); year = yr; this.name = name; this.std = std; parentPhone = phone
                joiningDate = join(monthsAgo); feeAmount = fee; feeType = type; dueDay = 10
                openingBalance = opening; batchTime = if (std <= 5) "4:00 PM" else "6:00 PM"
            }
            students.add(st)
            if (paidMonths > 0) {
                val amt = if (type == "yearly") fee else fee * paidMonths
                val alloc = allocate(ledgerRows(st, payments), amt)
                if (alloc != null) {
                    val seq = payments.count { it.year == yr } + 1
                    payments.add(Payment().apply {
                        id = newId(); studentId = st.id; year = yr; amount = amt
                        this.method = method; allocations = alloc
                        createdAt = t.minusDays(2).toString()
                        receiptNo = "SH-${yr.take(4)}-" + seq.toString().padStart(4, '0')
                    })
                }
            }
        }
        add("Aarav Patel", 3, 600, "monthly", 5, 5, "9876543210")
        add("Priya Shah", 5, 800, "monthly", 5, 4, "9876543211", method = "upi_qr")
        add("Sahil Sheikh", 8, 980, "monthly", 5, 3, "9876543212")
        add("Meera Desai", 10, 1200, "monthly", 4, 4, "9876543213", method = "upi_qr")
        add("Kavya Patel", 1, 500, "monthly", 2, 2, "9876543214")
        add("Rohan Mehta", 12, 15000, "yearly", 5, 0, "9876543215", opening = 2000)
        add("Isha Trivedi", 7, 900, "monthly", 3, 1, "9876543216", method = "upi_qr")
        add("Dev Patel", 6, 850, "monthly", 5, 6, "9876543217", method = "upi_qr")
        // old year archive sample
        add("Old Year Student", 4, 550, "monthly", 17, 10, "9876543218", yr = "2024-25")
        users.add(JSONObject().put("name", "Demo Admin").put("email", "admin@demo.in")
            .put("phone", "9000000001").put("role", "admin"))
        users.add(JSONObject().put("name", "Demo Teacher").put("email", "teacher@demo.in")
            .put("phone", "9000000002").put("role", "teacher"))
        knownUsers.add(KnownUser().apply {
            name = "Demo Admin"; email = "admin@demo.in"; phone = "9000000001"
            role = "admin"; lastSeenAt = System.currentTimeMillis()
            lastDevice = deviceLabel(); loginCount = 1 })
        knownUsers.add(KnownUser().apply {
            name = "Demo Teacher"; email = "teacher@demo.in"; phone = "9000000002"
            role = "teacher"; lastSeenAt = System.currentTimeMillis() - 3_600_000
            lastDevice = deviceLabel(); loginCount = 3 })
        supportTickets.add(SupportTicket().apply {
            id = newId(); category = "suggestion"
            description = "Demo ticket: sample support request for testing."
            fromName = "Demo Teacher"; fromEmail = "teacher@demo.in"
            device = deviceLabel(); osVersion = osLabel(); appVersion = APP_VERSION_NAME
            status = "open"; createdAt = System.currentTimeMillis() - 7_200_000 })
        if (upiId.isBlank()) { upiId = ""; holderName = "Your Tuition Classes" }
    }
}

fun studentToJson(s: Student): JSONObject = JSONObject().apply {
    put("id", s.id); put("year", s.year); put("name", s.name); put("std", s.std)
    put("parentPhone", s.parentPhone); put("joiningDate", s.joiningDate)
    put("feeAmount", s.feeAmount); put("feeType", s.feeType); put("dueDay", s.dueDay)
    put("discount", s.discount); put("openingBalance", s.openingBalance)
    put("batchTime", s.batchTime); put("active", s.active)
    put("serverId", s.serverId); put("updatedAt", s.updatedAt)
}
fun studentFromJson(o: JSONObject): Student = Student().apply {
    id = o.optString("id"); year = o.optString("year", CURRENT_YEAR); name = o.optString("name")
    std = o.optInt("std", 1); parentPhone = o.optString("parentPhone")
    joiningDate = o.optString("joiningDate"); feeAmount = o.optInt("feeAmount")
    feeType = o.optString("feeType", "monthly"); dueDay = o.optInt("dueDay", 10)
    discount = o.optInt("discount"); openingBalance = o.optInt("openingBalance")
    batchTime = o.optString("batchTime"); active = o.optBoolean("active", true)
    serverId = o.optString("serverId"); updatedAt = o.optLong("updatedAt")
}
fun paymentToJson(p: Payment): JSONObject = JSONObject().apply {
    put("id", p.id); put("studentId", p.studentId); put("year", p.year); put("amount", p.amount)
    put("method", p.method); put("utr", p.utr); put("allocations", p.allocations)
    put("createdAt", p.createdAt); put("receiptNo", p.receiptNo); put("serverId", p.serverId)
}
fun paymentFromJson(o: JSONObject): Payment = Payment().apply {
    id = o.optString("id"); studentId = o.optString("studentId"); year = o.optString("year")
    amount = o.optInt("amount"); method = o.optString("method", "cash"); utr = o.optString("utr")
    allocations = o.optString("allocations"); createdAt = o.optString("createdAt")
    receiptNo = o.optString("receiptNo"); serverId = o.optString("serverId")
}

/* ---- v1.2.0 JSON converters (backward compatible: opt* with defaults) ---- */
fun supportMessageToJson(m: SupportMessage): JSONObject = JSONObject().apply {
    put("id", m.id); put("subject", m.subject); put("message", m.message)
    put("fromName", m.fromName); put("fromEmail", m.fromEmail); put("device", m.device)
    put("osVersion", m.osVersion); put("appVersion", m.appVersion)
    put("createdAt", m.createdAt); put("sentToServer", m.sentToServer); put("serverId", m.serverId)
}
fun supportMessageFromJson(o: JSONObject): SupportMessage = SupportMessage().apply {
    id = o.optString("id"); subject = o.optString("subject"); message = o.optString("message")
    fromName = o.optString("fromName"); fromEmail = o.optString("fromEmail")
    device = o.optString("device"); osVersion = o.optString("osVersion")
    appVersion = o.optString("appVersion"); createdAt = o.optLong("createdAt")
    sentToServer = o.optBoolean("sentToServer"); serverId = o.optString("serverId")
}
fun supportTicketToJson(m: SupportTicket): JSONObject = JSONObject().apply {
    put("id", m.id); put("category", m.category); put("description", m.description)
    put("fromName", m.fromName); put("fromEmail", m.fromEmail); put("device", m.device)
    put("osVersion", m.osVersion); put("appVersion", m.appVersion)
    put("screenshotName", m.screenshotName); put("screenshotBase64", m.screenshotBase64)
    put("status", m.status); put("createdAt", m.createdAt); put("sentToServer", m.sentToServer)
    put("serverId", m.serverId); put("reply", m.reply)
}
fun supportTicketFromJson(o: JSONObject): SupportTicket = SupportTicket().apply {
    id = o.optString("id"); category = o.optString("category", "other")
    description = o.optString("description"); fromName = o.optString("fromName")
    fromEmail = o.optString("fromEmail"); device = o.optString("device")
    osVersion = o.optString("osVersion"); appVersion = o.optString("appVersion")
    screenshotName = o.optString("screenshotName"); screenshotBase64 = o.optString("screenshotBase64")
    status = o.optString("status", "open"); createdAt = o.optLong("createdAt")
    sentToServer = o.optBoolean("sentToServer"); serverId = o.optString("serverId")
    reply = o.optString("reply")
}
fun activityEventToJson(m: ActivityEvent): JSONObject = JSONObject().apply {
    put("id", m.id); put("type", m.type); put("userEmail", m.userEmail)
    put("userName", m.userName); put("detail", m.detail); put("amount", m.amount)
    put("durationSec", m.durationSec); put("device", m.device)
    put("osVersion", m.osVersion); put("appVersion", m.appVersion); put("createdAt", m.createdAt)
    put("sentToServer", m.sentToServer); put("serverId", m.serverId)
}
fun activityEventFromJson(o: JSONObject): ActivityEvent = ActivityEvent().apply {
    id = o.optString("id"); type = o.optString("type"); userEmail = o.optString("userEmail")
    userName = o.optString("userName"); detail = o.optString("detail")
    amount = o.optInt("amount"); durationSec = o.optLong("durationSec")
    device = o.optString("device"); osVersion = o.optString("osVersion")
    appVersion = o.optString("appVersion"); createdAt = o.optLong("createdAt")
    sentToServer = o.optBoolean("sentToServer"); serverId = o.optString("serverId")
}
fun adminNotificationToJson(m: AdminNotification): JSONObject = JSONObject().apply {
    put("id", m.id); put("title", m.title); put("body", m.body); put("target", m.target)
    put("targetEmail", m.targetEmail); put("status", m.status); put("createdAt", m.createdAt)
}
fun adminNotificationFromJson(o: JSONObject): AdminNotification = AdminNotification().apply {
    id = o.optString("id"); title = o.optString("title"); body = o.optString("body")
    target = o.optString("target", "all"); targetEmail = o.optString("targetEmail")
    status = o.optString("status", "queued"); createdAt = o.optLong("createdAt")
}
fun knownUserToJson(m: KnownUser): JSONObject = JSONObject().apply {
    put("name", m.name); put("email", m.email); put("phone", m.phone); put("role", m.role)
    put("lastSeenAt", m.lastSeenAt); put("lastDevice", m.lastDevice); put("loginCount", m.loginCount)
}
fun knownUserFromJson(o: JSONObject): KnownUser = KnownUser().apply {
    name = o.optString("name"); email = o.optString("email"); phone = o.optString("phone")
    role = o.optString("role", "teacher"); lastSeenAt = o.optLong("lastSeenAt")
    lastDevice = o.optString("lastDevice"); loginCount = o.optInt("loginCount")
}
fun appConfigToJson(c: AppConfigRemote): JSONObject = JSONObject().apply {
    put("latestVersion", c.latestVersion); put("latestVersionCode", c.latestVersionCode)
    put("minSupportedVersion", c.minSupportedVersion)
    put("minSupportedVersionCode", c.minSupportedVersionCode)
    put("updateMessageEn", c.updateMessageEn); put("updateMessageGu", c.updateMessageGu)
    put("updateUrl", c.updateUrl); put("maintenanceMode", c.maintenanceMode)
    put("maintenanceMessageEn", c.maintenanceMessageEn)
    put("maintenanceMessageGu", c.maintenanceMessageGu); put("maintenanceEta", c.maintenanceEta)
}
fun appConfigFromJson(o: JSONObject): AppConfigRemote = AppConfigRemote().apply {
    latestVersion = o.optString("latestVersion", APP_VERSION_NAME).ifBlank { APP_VERSION_NAME }
    latestVersionCode = o.optInt("latestVersionCode", APP_VERSION_CODE)
    minSupportedVersion = o.optString("minSupportedVersion", APP_VERSION_NAME)
        .ifBlank { APP_VERSION_NAME }
    minSupportedVersionCode = o.optInt("minSupportedVersionCode", APP_VERSION_CODE)
    updateMessageEn = o.optString("updateMessageEn", o.optString("updateMessage"))
    updateMessageGu = o.optString("updateMessageGu", o.optString("updateMessage"))
    updateUrl = o.optString("updateUrl")
    maintenanceMode = o.optBoolean("maintenanceMode", o.optBoolean("maintenance", false))
    maintenanceMessageEn = o.optString("maintenanceMessageEn", o.optString("maintenanceMessage"))
    maintenanceMessageGu = o.optString("maintenanceMessageGu", o.optString("maintenanceMessage"))
    maintenanceEta = o.optString("maintenanceEta", o.optString("eta"))
}

fun pendingConfirmToJson(m: PendingConfirm): JSONObject = JSONObject().apply {
    put("id", m.id); put("studentId", m.studentId); put("studentName", m.studentName)
    put("std", m.std); put("amount", m.amount); put("note", m.note)
    put("createdAt", m.createdAt)
}
fun pendingConfirmFromJson(o: JSONObject): PendingConfirm = PendingConfirm().apply {
    id = o.optString("id"); studentId = o.optString("studentId")
    studentName = o.optString("studentName"); std = o.optInt("std")
    amount = o.optInt("amount"); note = o.optString("note")
    createdAt = o.optLong("createdAt")
}
