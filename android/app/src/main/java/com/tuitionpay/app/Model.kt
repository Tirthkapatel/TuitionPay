package com.tuitionpay.app

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.UUID

val YEARS = listOf("2024-25", "2025-26", "2026-27", "2027-28")
const val CURRENT_YEAR = "2026-27"
/** The one and only admin account. No role chooser anywhere in the UI. */
val ADMIN_EMAIL: String = BuildConfig.ADMIN_EMAIL
const val APP_VERSION_NAME = "1.4.3"
const val APP_VERSION_CODE = 34

fun isValidEmail(v: String): Boolean =
    Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$").matches(v.trim())
/** Indian mobile: 10 digits, optional +91 / 91 prefix. */
fun isValidPhone(v: String): Boolean {
    val d = v.filter { it.isDigit() }
    val core = when {
        d.length == 12 && d.startsWith("91") -> d.drop(2)
        d.length == 11 && d.startsWith("0") -> d.drop(1)
        else -> d
    }
    return core.length == 10 && core[0] in '6'..'9'
}
fun isValidUpi(v: String): Boolean =
    Regex("^[a-zA-Z0-9._-]{2,}@[a-zA-Z]{2,}$").matches(v.trim())
/** Compare dotted versions: negative if a<b, 0 if equal, positive if a>b. */
fun compareVersions(a: String, b: String): Int {
    val pa = a.split(".").map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
    val pb = b.split(".").map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(pa.size, pb.size)) {
        val d = (pa.getOrElse(i) { 0 }) - (pb.getOrElse(i) { 0 })
        if (d != 0) return d
    }
    return 0
}

fun newId(): String = UUID.randomUUID().toString().take(12)
fun money(n: Int): String = "₹" + String.format("%,d", n).replace(",", ",")
fun today(): LocalDate = LocalDate.now()
fun fmtDate(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern("dd MMM yyyy"))

/** "12 Dec 2026" / Gujarati "12 ડિસે 2026" from an ISO date string. */
fun fmtDateStr(iso: String, gu: Boolean): String = try {
    val d = LocalDate.parse(iso.take(10))
    val en = listOf("Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec")
    val guM = listOf("જાન્યુ","ફેબ્રુ","માર્ચ","એપ્રિલ","મે","જૂન","જુલાઈ","ઓગસ્ટ","સપ્ટે","ઓક્ટો","નવે","ડિસે")
    "${d.dayOfMonth} ${(if (gu) guM else en)[d.monthValue - 1]} ${d.year}"
} catch (e: Exception) { iso }

data class Student(
    var id: String = "", var year: String = CURRENT_YEAR, var name: String = "",
    var std: Int = 1, var parentPhone: String = "", var joiningDate: String = "",
    var feeAmount: Int = 0, var feeType: String = "monthly", var dueDay: Int = 10,
    var discount: Int = 0, var openingBalance: Int = 0, var batchTime: String = "",
    var active: Boolean = true,
    /** Server row id once synced ("" = only on this phone so far). */
    var serverId: String = "",
    /** Local last-write time (ms). Simple last-write conflict rule. */
    var updatedAt: Long = 0L
) {
    fun effectiveFee(): Int = maxOf(0, feeAmount - discount)
}

data class Payment(
    var id: String = "", var studentId: String = "", var year: String = "",
    var amount: Int = 0, var method: String = "cash", var utr: String = "",
    var allocations: String = "", var createdAt: String = "", var receiptNo: String = "",
    /** Server payment id once synced; server receiptNo then replaces the local one. */
    var serverId: String = ""
) {
    fun allocMap(): Map<String, Int> =
        if (allocations.isBlank()) emptyMap()
        else allocations.split(";").mapNotNull {
            val p = it.split(":"); if (p.size == 2) p[0] to (p[1].toIntOrNull() ?: 0) else null
        }.toMap()
}

data class LedgerRow(
    val period: String, val dueDate: LocalDate, val fee: Int, var paid: Int = 0
) {
    val pending: Int get() = maxOf(0, fee - paid)
    fun status(): String {
        val t = today()
        return when {
            pending == 0 -> "paid"
            dueDate.isAfter(t) -> if (paid > 0) "advance" else "upcoming"
            paid > 0 -> if (dueDate.isBefore(t)) "partial_overdue" else "partial"
            dueDate.isBefore(t) -> "overdue"
            else -> "pending"
        }
    }
    fun overdueDays(): Long = if (pending > 0 && dueDate.isBefore(today()))
        ChronoUnit.DAYS.between(dueDate, today()) else 0
}

/** Full ledger incl. future rows (for advance allocation). Display filters separately. */
fun ledgerRows(s: Student, payments: List<Payment>): List<LedgerRow> {
    val rows = mutableListOf<LedgerRow>()
    val join = try { LocalDate.parse(s.joiningDate) } catch (e: Exception) { today() }
    if (s.openingBalance > 0)
        rows.add(LedgerRow("Opening balance", join, s.openingBalance))
    if (s.feeType == "yearly") {
        rows.add(LedgerRow(s.year, join.withDayOfMonth(minOf(s.dueDay, join.lengthOfMonth())), s.effectiveFee()))
        val nextStart = (s.year.take(4).toIntOrNull() ?: 2026) + 1
        rows.add(LedgerRow("$nextStart-${(nextStart + 1) % 100}", join.plusYears(1), s.effectiveFee()))
    } else {
        var ym = YearMonth.from(join)
        val end = YearMonth.from(today()).plusMonths(12)
        while (!ym.isAfter(end)) {
            val due = ym.atDay(minOf(s.dueDay, ym.lengthOfMonth()))
            rows.add(LedgerRow(ym.toString(), due, s.effectiveFee()))
            ym = ym.plusMonths(1)
        }
    }
    val paidByPeriod = mutableMapOf<String, Int>()
    payments.filter { it.studentId == s.id }.forEach { p ->
        p.allocMap().forEach { (k, v) -> paidByPeriod[k] = (paidByPeriod[k] ?: 0) + v }
    }
    rows.forEach { it.paid = minOf(it.fee, paidByPeriod[it.period] ?: 0) }
    return rows
}

fun dueRows(rows: List<LedgerRow>): List<LedgerRow> = rows.filter { !it.dueDate.isAfter(today()) }
fun pendingTotal(rows: List<LedgerRow>): Int = dueRows(rows).sumOf { it.pending }
fun dueTillToday(rows: List<LedgerRow>): Int = dueRows(rows).sumOf { it.fee }
fun paidAgainstDue(rows: List<LedgerRow>): Int = dueRows(rows).sumOf { it.paid }

/** Allocate oldest-first. Returns allocations string or null if amount too big. */
fun allocate(rows: List<LedgerRow>, amount: Int): String? {
    if (amount <= 0) return null
    if (amount > rows.sumOf { it.pending }) return null
    var left = amount
    val parts = mutableListOf<String>()
    for (r in rows.sortedBy { it.dueDate }) {
        if (left <= 0) break
        val take = minOf(left, r.pending)
        if (take > 0) { parts.add("${r.period}:$take"); left -= take }
    }
    return if (left == 0) parts.joinToString(";") else null
}

fun periodLabel(period: String, gu: Boolean): String {
    if (period == "Opening balance") return if (gu) "જૂની બાકી" else "Opening balance"
    return try {
        val ym = YearMonth.parse(period)
        val monthsEn = listOf("Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec")
        val monthsGu = listOf("જાન્યુ","ફેબ્રુ","માર્ચ","એપ્રિલ","મે","જૂન","જુલાઈ","ઓગસ્ટ","સપ્ટે","ઓક્ટો","નવે","ડિસે")
        (if (gu) monthsGu else monthsEn)[ym.monthValue - 1] + " " + ym.year
    } catch (e: Exception) { period }
}

/**
 * Batch time follows the app language: GU "સાંજે 4:00 – 5:00",
 * EN "4:00 – 5:00 PM". Parses free text like "4:00 PM", "16:00",
 * "સાંજે 4:00 – 5:00". Unparseable text is returned unchanged.
 */
fun fmtBatchTime(raw: String, gu: Boolean): String {
    val s = raw.trim()
    if (s.isBlank() || s == "—") return s
    val times = Regex("(\\d{1,2})[:.](\\d{2})").findAll(s).toList()
    if (times.isEmpty()) return s
    val lower = s.lowercase()
    val explicitPm = lower.contains("pm") || s.contains("સાંજે") || s.contains("બપોરે") ||
        s.contains("રાત્રે")
    val explicitAm = lower.contains("am") || s.contains("સવારે")
    fun to24(h: Int, isSecond: Boolean, first24: Int): Int = when {
        h > 12 -> h
        explicitPm -> if (h == 12) 12 else h + 12
        explicitAm -> if (h == 12) 0 else h
        isSecond && first24 >= 12 && h < 12 -> h + 12
        h in 1..7 -> h + 12   // tuition batches are evening by default
        h == 12 -> 12
        else -> h
    }
    val parsed = times.take(2).mapIndexed { i, m ->
        val h = m.groupValues[1].toInt(); val min = m.groupValues[2].toInt()
        val prev = if (i == 0) 0 else to24(times[0].groupValues[1].toInt(), false, 0)
        to24(h, i > 0, prev) to min
    }
    fun h12(h24: Int) = when { h24 == 0 -> 12; h24 > 12 -> h24 - 12; else -> h24 }
    fun mm(min: Int) = min.toString().padStart(2, '0')
    if (gu) {
        fun daypart(h24: Int) = when (h24) {
            in 4..11 -> "સવારે"; in 12..15 -> "બપોરે"; in 16..19 -> "સાંજે"; else -> "રાત્રે"
        }
        val first = "${daypart(parsed[0].first)} ${h12(parsed[0].first)}:${mm(parsed[0].second)}"
        if (parsed.size == 1) return first
        val second = if (daypart(parsed[1].first) == daypart(parsed[0].first))
            "${h12(parsed[1].first)}:${mm(parsed[1].second)}"
        else "${daypart(parsed[1].first)} ${h12(parsed[1].first)}:${mm(parsed[1].second)}"
        return "$first – $second"
    }
    fun ampm(h24: Int) = if (h24 >= 12) "PM" else "AM"
    if (parsed.size == 1)
        return "${h12(parsed[0].first)}:${mm(parsed[0].second)} ${ampm(parsed[0].first)}"
    val sameHalf = ampm(parsed[0].first) == ampm(parsed[1].first)
    val first = "${h12(parsed[0].first)}:${mm(parsed[0].second)}" +
        if (sameHalf) "" else " ${ampm(parsed[0].first)}"
    return "$first – ${h12(parsed[1].first)}:${mm(parsed[1].second)} ${ampm(parsed[1].first)}"
}

/* ---- v1.2.0 support / admin / activity models (no-arg + apply, DEX-safe) ---- */
/** Contact-Developer message. Never contains any password or PIN. */
class SupportMessage {
    var id = ""; var subject = ""; var message = ""; var fromName = ""
    var fromEmail = ""; var device = ""; var osVersion = ""; var appVersion = ""
    var createdAt = 0L; var sentToServer = false; var serverId = ""
}
class SupportTicket {
    var id = ""; var category = "other"; var description = ""
    var fromName = ""; var fromEmail = ""; var device = ""; var osVersion = ""
    var appVersion = ""; var screenshotName = ""; var screenshotBase64 = ""
    var status = "open"; var createdAt = 0L; var sentToServer = false; var serverId = ""
    var reply = "" // admin reply (push is sent to the user when it is saved)
}
/** Local activity log entry. NO credentials are ever recorded here. */
class ActivityEvent {
    var id = ""; var type = ""; var userEmail = ""; var userName = ""
    var detail = ""; var amount = 0; var durationSec = 0L
    var device = ""; var osVersion = ""; var appVersion = ""; var createdAt = 0L
    var sentToServer = false; var serverId = ""
}
class AdminNotification {
    var id = ""; var title = ""; var body = ""; var target = "all"
    var targetEmail = ""; var status = "queued"; var createdAt = 0L
}
/** Remote/local app config. Defaults must never lock the user out. */
class AppConfigRemote {
    var latestVersion = APP_VERSION_NAME; var latestVersionCode = APP_VERSION_CODE
    var minSupportedVersion = APP_VERSION_NAME; var minSupportedVersionCode = APP_VERSION_CODE
    var updateMessageEn = ""; var updateMessageGu = ""; var updateUrl = ""
    var maintenanceMode = false; var maintenanceMessageEn = ""
    var maintenanceMessageGu = ""; var maintenanceEta = ""
}
class KnownUser {
    var name = ""; var email = ""; var phone = ""; var role = "teacher"
    var lastSeenAt = 0L; var lastDevice = ""; var loginCount = 0
}

/** One queued offline sync operation (persisted in the data file).
 *  type: student_upsert | student_delete | collect | support_message |
 *        support_ticket | support_resolve | activity.
 *  payload = JSON snapshot taken when the change was made, so the queue
 *  survives app restarts and later edits. clientId idempotency on the
 *  server makes retries safe (no duplicate student/payment). */
/** v1.4.0: a Collect UPI QR was shown but the teacher has not yet said
 *  whether the money arrived. Persisted locally (data file) so closing
 *  the app / going back never loses it. NO fee is recorded until the
 *  teacher confirms "money received". No-arg + apply (DEX-safe). */
class PendingConfirm {
    var id = ""; var studentId = ""; var studentName = ""; var std = 0
    var amount = 0; var note = ""; var createdAt = 0L
}

class SyncOp {
    var id = ""; var type = ""; var entityId = ""; var payload = ""
    var createdAt = 0L; var attempts = 0; var lastError = ""
}
