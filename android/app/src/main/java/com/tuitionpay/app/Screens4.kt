package com.tuitionpay.app

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/* v1.2.0: support, admin tickets/activity/notifications, app update +
 * maintenance gates. Server calls happen ONLY when a server URL is
 * configured; otherwise everything is honestly local-only.
 * FCM push is NOT live (no Firebase project / google-services.json), so no
 * token is registered or faked; admin notifications show as the in-app
 * announcement banner and stay in local history with a queued status.
 * Admin NEVER sees any password or PIN here - only force-reset actions. */

fun relativeTime(vm: AppVm, at: Long): String {
    if (at <= 0L) return vm.s.neverSeen
    val diff = System.currentTimeMillis() - at
    return when {
        diff < 60_000 -> vm.s.justNow
        diff < 3_600_000 -> vm.s.minutesAgo.format((diff / 60_000).toInt())
        diff < 86_400_000 -> vm.s.hoursAgo.format((diff / 3_600_000).toInt())
        else -> vm.s.daysAgo.format((diff / 86_400_000).toInt())
    }
}

fun fmtDateTime(at: Long): String = if (at <= 0L) "—" else
    SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US).format(Date(at))

fun categoryLabel(vm: AppVm, cat: String): String = when (cat) {
    "bug" -> vm.s.catBug; "crash" -> vm.s.catCrash
    "payment" -> vm.s.catPaymentIssue; "suggestion" -> vm.s.catSuggestion
    else -> vm.s.catOther
}

fun activityLabel(vm: AppVm, type: String): String = when (type) {
    "app_open" -> vm.s.actAppOpen; "app_close" -> vm.s.actAppClose
    "login" -> vm.s.actLogin; "student_added" -> vm.s.actStudentAdded
    "student_deleted" -> vm.s.actStudentDeleted; "fee_collected" -> vm.s.actFeeCollected
    "batch_changed" -> vm.s.actBatchChanged; else -> type
}

fun activityIcon(type: String): ImageVector = when (type) {
    "app_open" -> Ic.Home; "app_close" -> Ic.Logout; "login" -> Ic.Lock
    "student_added" -> Ic.Plus; "student_deleted" -> Ic.Trash
    "fee_collected" -> Ic.Wallet; "batch_changed" -> Ic.Clock; else -> Ic.Info
}

@Composable
fun FriendlyErrorRetry(vm: AppVm, message: String, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(C.RedBg, RoundedCornerShape(10.dp))
            .border(1.dp, C.Red.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Ic.Alert, null, Modifier.size(17.dp), tint = C.Red)
            Text(message, color = C.Red, fontSize = 14.sp, lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold)
        }
        OutlineBtn(vm.s.retry, onRetry, Modifier.fillMaxWidth(), icon = Ic.Refresh)
    }
}

@Composable
fun ContactDeveloperScreen(vm: AppVm, nav: Nav) {
    val ctx = LocalContext.current
    var subject by remember { mutableStateOf("TuitionPay - Support") }
    var message by remember { mutableStateOf("") }
    var msgError by remember { mutableStateOf("") }
    var info by remember { mutableStateOf("") }
    var apiError by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<SupportMessage?>(null) }
    val scope = rememberCoroutineScope()

    fun postToServer(m: SupportMessage) {
        // Offline queue: saved on phone first, synced when server+internet.
        vm.queueSupportMessage(m)
        info = if (vm.serverUrl.isBlank()) vm.s.messageSavedLocal else vm.syncStatusText()
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(vm, vm.s.contactDeveloper, vm.s.contactDeveloperSub) { nav.back() }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                CardBox {
                    Field(vm.s.subjectLabel, subject, { subject = it }, icon = Ic.Mail)
                    Spacer(Modifier.height(12.dp))
                    Field(vm.s.messageLabel, message,
                        { message = it; msgError = "" }, singleLine = false,
                        error = msgError, placeholder = vm.s.messageLabel)
                    if (vm.serverUrl.isBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(vm.s.serverNotConfiguredNote, color = C.Muted, fontSize = 13.sp,
                            lineHeight = 18.sp)
                    }
                    Spacer(Modifier.height(14.dp))
                    PrimaryButton(vm.s.sendLabel, {
                        if (message.isBlank()) { msgError = vm.s.messageRequired; return@PrimaryButton }
                        val m = SupportMessage().apply {
                            id = newId(); this.subject = subject.trim()
                            this.message = message.trim(); fromName = vm.userName
                            fromEmail = vm.userEmail; device = vm.deviceLabel()
                            osVersion = vm.osLabel(); appVersion = APP_VERSION_NAME
                            createdAt = System.currentTimeMillis()
                        }
                        vm.supportMessages.add(m); vm.saveData(); pending = m
                        info = vm.s.messageSavedLocal
                        postToServer(m)
                        val body = message.trim() + "\n\n---\n" +
                            "Name: ${vm.userName}\nEmail: ${vm.userEmail}\n" +
                            "Device: ${vm.deviceLabel()}\nOS: ${vm.osLabel()}\n" +
                            "App version: $APP_VERSION_NAME"
                        try {
                            ctx.startActivity(Intent(Intent.ACTION_SENDTO).apply {
                                data = Uri.parse("mailto:$ADMIN_EMAIL" +
                                    "?subject=" + Uri.encode(subject.trim()) +
                                    "&body=" + Uri.encode(body))
                            })
                        } catch (_: Exception) { }
                    }, Modifier.fillMaxWidth(), enabled = !busy, icon = Ic.Msg)
                }
            }
            if (apiError.isNotBlank()) item {
                FriendlyErrorRetry(vm, apiError) { pending?.let { postToServer(it) } }
            }
            if (info.isNotBlank()) item { OkText(info) }
        }
    }
}

@Composable
fun ReportProblemScreen(vm: AppVm, nav: Nav) {
    val ctx = LocalContext.current
    var category by remember { mutableStateOf("bug") }
    var description by remember { mutableStateOf("") }
    var descError by remember { mutableStateOf("") }
    var shotUri by remember { mutableStateOf<Uri?>(null) }
    var shotName by remember { mutableStateOf("") }
    var info by remember { mutableStateOf("") }
    var apiError by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<SupportTicket?>(null) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            shotUri = uri
            shotName = try {
                ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
                } ?: uri.lastPathSegment ?: "screenshot"
            } catch (_: Exception) { uri.lastPathSegment ?: "screenshot" }
        }
    }
    val thumb = remember(shotUri) {
        shotUri?.let { uri ->
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                ctx.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds) }
                var sample = 1
                while (bounds.outWidth / sample > 600 || bounds.outHeight / sample > 600) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                ctx.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts) }
            } catch (_: Exception) { null }
        }
    }

    fun postToServer(t: SupportTicket) {
        // Offline queue: saved on phone first, synced when server+internet.
        vm.queueSupportTicket(t)
        info = vm.s.reportSent + " • " +
            if (vm.serverUrl.isBlank()) vm.s.savedLocalOnly else vm.syncStatusText()
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(vm, vm.s.reportProblem, vm.s.reportProblemSub) { nav.back() }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                CardBox {
                    Text(vm.s.categoryLabel, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("bug", "crash", "payment", "suggestion", "other").forEach { cat ->
                            Chip(categoryLabel(vm, cat), category == cat) { category = cat }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Field(vm.s.descriptionLabel, description,
                        { description = it; descError = "" }, singleLine = false,
                        error = descError, placeholder = vm.s.descriptionLabel)
                    Spacer(Modifier.height(14.dp))
                    Text(vm.s.screenshotOptional, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    if (thumb != null) {
                        Image(thumb.asImageBitmap(), null,
                            Modifier.fillMaxWidth().height(180.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.dp, C.Line, RoundedCornerShape(10.dp)),
                            contentScale = ContentScale.Fit)
                        Spacer(Modifier.height(6.dp))
                    }
                    if (shotName.isNotBlank()) Text(shotName, color = C.Green,
                        fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlineBtn(vm.s.chooseScreenshot, { picker.launch("image/*") },
                            Modifier.weight(1f), icon = Ic.Image)
                        if (shotUri != null) OutlineBtn(vm.s.removeScreenshot,
                            { shotUri = null; shotName = "" }, Modifier.weight(1f), icon = Ic.Trash)
                    }
                    if (vm.serverUrl.isBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(vm.s.serverNotConfiguredNote, color = C.Muted, fontSize = 13.sp,
                            lineHeight = 18.sp)
                    }
                    Spacer(Modifier.height(14.dp))
                    PrimaryButton(vm.s.sendLabel, {
                        if (description.isBlank()) {
                            descError = vm.s.descriptionRequired; return@PrimaryButton
                        }
                        var b64 = ""; var tooBig = false
                        shotUri?.let { uri ->
                            try {
                                val bytes = ctx.contentResolver.openInputStream(uri)
                                    ?.use { it.readBytes() }
                                if (bytes != null && bytes.size <= 700_000)
                                    b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                                else if (bytes != null) tooBig = true
                            } catch (_: Exception) { }
                        }
                        val t = SupportTicket().apply {
                            id = newId(); this.category = category
                            this.description = description.trim()
                            fromName = vm.userName; fromEmail = vm.userEmail
                            device = vm.deviceLabel(); osVersion = vm.osLabel()
                            appVersion = APP_VERSION_NAME
                            screenshotName = shotName; screenshotBase64 = b64
                            status = "open"; createdAt = System.currentTimeMillis()
                        }
                        vm.supportTickets.add(t); vm.saveData(); pending = t
                        info = vm.s.reportSent + " • " +
                            if (vm.serverUrl.isBlank()) vm.s.savedLocalOnly else vm.s.savedLocalOnly
                        if (tooBig) info += "\n" + vm.s.screenshotTooBig
                        description = ""; shotUri = null; shotName = ""
                        postToServer(t)
                    }, Modifier.fillMaxWidth(), enabled = !busy, icon = Ic.Alert)
                }
            }
            if (apiError.isNotBlank()) item {
                FriendlyErrorRetry(vm, apiError) { pending?.let { postToServer(it) } }
            }
            if (info.isNotBlank()) item { OkText(info) }
        }
    }
}

@Composable
fun AdminGuard(vm: AppVm, nav: Nav, title: String, content: @Composable () -> Unit) {
    if (!vm.isAdmin) {
        Column(Modifier.fillMaxSize()) {
            TopBar(vm, title, vm.s.subAdmin) { nav.back() }
            EmptyState(vm.s.noData, vm.s.subAdmin, art = R.drawable.empty_waiting)
        }
    } else content()
}

@Composable
fun AdminTicketsScreen(vm: AppVm, nav: Nav) {
    AdminGuard(vm, nav, vm.s.supportTickets) {
        var filter by remember { mutableStateOf("open") }
        var apiError by remember { mutableStateOf("") }
        var loading by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        fun mergeServer() {
            if (vm.serverUrl.isBlank()) return
            loading = true; apiError = ""
            vm.syncNow {
                loading = false
                apiError = when (vm.syncState) {
                    "offline" -> vm.s.networkError
                    "error", "login_needed" -> vm.s.serverErrorFriendly
                    else -> ""
                }
            }
        }
        LaunchedEffect(Unit) { mergeServer() }
        val list = vm.supportTickets
            .filter { filter == "all" || it.status == filter }
            .sortedByDescending { it.createdAt }
        Column(Modifier.fillMaxSize()) {
            TopBar(vm, vm.s.supportTickets,
                if (vm.isDemoAdmin) vm.s.demoAdminLabel else vm.s.subAdmin) { nav.back() }
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip(vm.s.openTickets, filter == "open") { filter = "open" }
                        Chip(vm.s.resolvedTickets, filter == "resolved") { filter = "resolved" }
                        Chip(vm.s.all, filter == "all") { filter = "all" }
                    }
                    if (loading) {
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(color = C.Green, modifier = Modifier.size(20.dp))
                            Text(vm.s.loading, color = C.Muted, fontSize = 13.5.sp)
                        }
                    }
                }
                if (apiError.isNotBlank()) item {
                    FriendlyErrorRetry(vm, apiError) { mergeServer() }
                }
                if (list.isEmpty()) item {
                    EmptyState(vm.s.noTickets, vm.s.noDataSub, art = R.drawable.empty_waiting)
                }
                items(list, key = { it.id }) { t ->
                    CardBox(Modifier.clickable { nav.ticketId = t.id; nav.go("adminTicket") }) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                            IconBadge(Ic.Alert)
                            Column(Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(categoryLabel(vm, t.category), fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp, maxLines = 1)
                                Text(t.description, color = C.Muted, fontSize = 13.5.sp,
                                    lineHeight = 18.sp, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                                Text("${t.fromName} • ${relativeTime(vm, t.createdAt)}",
                                    color = C.Muted, fontSize = 12.5.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                            Box(Modifier.background(
                                if (t.status == "resolved") C.GreenBg else C.AmberBg,
                                RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp)) {
                                Text(if (t.status == "resolved") vm.s.resolvedLabel
                                     else vm.s.openLabel,
                                    fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                    color = if (t.status == "resolved") C.Green else C.Amber,
                                    maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AdminTicketDetailScreen(vm: AppVm, nav: Nav) {
    AdminGuard(vm, nav, vm.s.ticketDetail) {
        val t = vm.supportTickets.firstOrNull { it.id == nav.ticketId }
        var info by remember { mutableStateOf("") }
        var apiError by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var replyDraft by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        fun sendReply() {
            if (t == null || replyDraft.isBlank()) return
            val msg = replyDraft.trim()
            t.reply = msg; vm.saveData(); replyDraft = ""
            info = vm.s.replySent
            if (!vm.demoMode && vm.serverUrl.isNotBlank() && vm.serverToken.isNotBlank()) {
                busy = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            Api.supportReply(vm.serverUrl, vm.serverToken, "tickets",
                                t.serverId.ifBlank { t.id }, msg) }
                    } catch (e: Exception) { apiError = friendlyApiError(vm, e) }
                    busy = false
                }
            }
        }
        fun resolve() {
            if (t == null) return
            t.status = "resolved"; vm.saveData()
            vm.queueSupportResolve(t)
            info = vm.s.resolvedLabel + " • " + vm.syncStatusText()
        }
        Column(Modifier.fillMaxSize()) {
            TopBar(vm, vm.s.ticketDetail, vm.s.supportTickets) { nav.back() }
            if (t == null) {
                EmptyState(vm.s.noTickets, vm.s.noDataSub, art = R.drawable.empty_waiting)
                return@Column
            }
            val shot = remember(t.id, t.screenshotBase64) {
                if (t.screenshotBase64.isBlank()) null else try {
                    val bytes = Base64.decode(t.screenshotBase64, Base64.NO_WRAP)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                } catch (_: Exception) { null }
            }
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    CardBox {
                        Text(categoryLabel(vm, t.category), fontWeight = FontWeight.Bold,
                            fontSize = 17.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(t.description, fontSize = 14.5.sp, lineHeight = 21.sp)
                        Spacer(Modifier.height(12.dp))
                        Text("${t.fromName} • ${t.fromEmail}", color = C.Muted, fontSize = 13.sp)
                        Text("${fmtDateTime(t.createdAt)} • ${relativeTime(vm, t.createdAt)}",
                            color = C.Muted, fontSize = 13.sp)
                        Text("${t.device} • ${t.osVersion} • ${vm.s.version} ${t.appVersion}",
                            color = C.Muted, fontSize = 13.sp)
                        Text(if (t.status == "resolved") vm.s.resolvedLabel else vm.s.openLabel,
                            color = if (t.status == "resolved") C.Green else C.Amber,
                            fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                        if (t.screenshotName.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(t.screenshotName, color = C.Green, fontSize = 13.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                        if (shot != null) {
                            Spacer(Modifier.height(10.dp))
                            Image(shot.asImageBitmap(), null,
                                Modifier.fillMaxWidth().height(220.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .border(1.dp, C.Line, RoundedCornerShape(10.dp)),
                                contentScale = ContentScale.Fit)
                        }
                    }
                }
                if (t.reply.isNotBlank()) item {
                    CardBox {
                        Text(vm.s.replyLabel, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(t.reply, color = C.Muted, fontSize = 14.sp, lineHeight = 20.sp)
                    }
                }
                item {
                    CardBox {
                        Field(vm.s.replyLabel, replyDraft, { replyDraft = it },
                            icon = Ic.Bell, singleLine = false)
                        Spacer(Modifier.height(10.dp))
                        PrimaryButton(vm.s.replyLabel, { sendReply() },
                            Modifier.fillMaxWidth(),
                            enabled = !busy && replyDraft.isNotBlank(), icon = Ic.Bell)
                    }
                }
                if (t.status != "resolved") item {
                    PrimaryButton(vm.s.markResolved, { resolve() },
                        Modifier.fillMaxWidth(), enabled = !busy, icon = Ic.Check)
                }
                if (apiError.isNotBlank()) item {
                    FriendlyErrorRetry(vm, apiError) { resolve() }
                }
                if (info.isNotBlank()) item { OkText(info) }
            }
        }
    }
}

@Composable
fun UserActivityScreen(vm: AppVm, nav: Nav) {
    AdminGuard(vm, nav, vm.s.userActivity) {
        LaunchedEffect(Unit) { vm.syncKnownUsersFromLegacy() }
        val users = vm.knownUsers.sortedByDescending { it.lastSeenAt }
        Column(Modifier.fillMaxSize()) {
            TopBar(vm, vm.s.userActivity,
                if (vm.isDemoAdmin) vm.s.demoAdminLabel else vm.s.subAdmin) { nav.back() }
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp)) {
                if (users.isEmpty()) item {
                    EmptyState(vm.s.noData, vm.s.noActivity, art = R.drawable.empty_waiting)
                }
                items(users, key = { it.email }) { u ->
                    CardBox(Modifier.clickable {
                        nav.knownUserEmail = u.email; nav.go("adminUser") }) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                            IconBadge(Ic.Users)
                            Column(Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(u.name.ifBlank { u.email }, fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                                Text(u.email, color = C.Muted, fontSize = 13.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                                Text("${vm.s.lastSeen}: ${relativeTime(vm, u.lastSeenAt)} • " +
                                    "${vm.s.lastDevice}: ${u.lastDevice.ifBlank { "—" }}",
                                    color = C.Muted, fontSize = 12.5.sp, maxLines = 2)
                                Text("${vm.s.totalLogins}: ${u.loginCount} • " +
                                    if (u.role == "admin") vm.s.admin else vm.s.teacher,
                                    color = C.Muted, fontSize = 12.5.sp, maxLines = 1)
                            }
                            Icon(Ic.ChevR, null, Modifier.size(18.dp), tint = C.Muted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AdminUserDetailScreen(vm: AppVm, nav: Nav) {
    AdminGuard(vm, nav, vm.s.userDetail) {
        val u = vm.knownUsers.firstOrNull { it.email.equals(nav.knownUserEmail, true) }
        var confirmPw by remember { mutableStateOf(false) }
        var confirmPin by remember { mutableStateOf(false) }
        var info by remember { mutableStateOf("") }
        var apiError by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        val events = vm.activityEvents
            .filter { u != null && it.userEmail.equals(u.email, true) }
            .sortedByDescending { it.createdAt }

        fun forcePassword() {
            if (u == null) return
            if (vm.serverUrl.isBlank()) { info = vm.s.pwResetServerOnly; return }
            busy = true; apiError = ""
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        Api.forcePasswordReset(vm.serverUrl, vm.serverToken, u.email) }
                    info = vm.s.resetDone + " • " + vm.s.sentToServer
                } catch (e: Exception) { apiError = friendlyApiError(vm, e) }
                busy = false
            }
        }
        fun forcePin() {
            if (u == null) return
            val isSelf = u.email.equals(vm.userEmail, true)
            if (isSelf) {
                vm.forcePinResetLocal()
                info = vm.s.pinResetDone
            }
            if (vm.serverUrl.isNotBlank()) {
                busy = true; apiError = ""
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            Api.forcePinReset(vm.serverUrl, vm.serverToken, u.email) }
                        info = vm.s.pinResetDone + " • " + vm.s.sentToServer
                    } catch (e: Exception) { apiError = friendlyApiError(vm, e) }
                    busy = false
                }
            } else if (!isSelf) {
                info = vm.s.pinResetOtherUser
            }
        }

        Column(Modifier.fillMaxSize()) {
            TopBar(vm, vm.s.userDetail, vm.s.userActivity) { nav.back() }
            if (u == null) {
                EmptyState(vm.s.noData, vm.s.noActivity, art = R.drawable.empty_waiting)
                return@Column
            }
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    CardBox {
                        Text(u.name.ifBlank { u.email }, fontWeight = FontWeight.Bold,
                            fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(u.email, color = C.Muted, fontSize = 13.5.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        if (u.phone.isNotBlank()) Text(u.phone, color = C.Muted, fontSize = 13.5.sp)
                        Spacer(Modifier.height(8.dp))
                        Text("${vm.s.lastSeen}: ${relativeTime(vm, u.lastSeenAt)} " +
                            "(${fmtDateTime(u.lastSeenAt)})", fontSize = 13.5.sp)
                        Text("${vm.s.lastDevice}: ${u.lastDevice.ifBlank { "—" }}",
                            fontSize = 13.5.sp)
                        Text("${vm.s.totalLogins}: ${u.loginCount} • " +
                            if (u.role == "admin") vm.s.admin else vm.s.teacher,
                            fontSize = 13.5.sp)
                        Spacer(Modifier.height(14.dp))
                        // Force-reset only. Password/PIN values are never shown.
                        OutlineBtn(vm.s.forcePasswordReset, { confirmPw = true },
                            Modifier.fillMaxWidth(), icon = Ic.Lock, enabled = !busy)
                        Spacer(Modifier.height(8.dp))
                        OutlineBtn(vm.s.forcePinReset, { confirmPin = true },
                            Modifier.fillMaxWidth(), icon = Ic.Shield, enabled = !busy)
                    }
                }
                if (apiError.isNotBlank()) item {
                    FriendlyErrorRetry(vm, apiError) { forcePassword() }
                }
                if (info.isNotBlank()) item { WarnText(info) }
                item { SectionHead(vm.s.timelineLabel, icon = Ic.Clock) }
                if (events.isEmpty()) item {
                    EmptyState(vm.s.noActivity, vm.s.noDataSub, art = R.drawable.empty_history)
                }
                items(events, key = { it.id }) { e ->
                    CardBox {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                            IconBadge(activityIcon(e.type))
                            Column(Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(activityLabel(vm, e.type), fontWeight = FontWeight.Bold,
                                    fontSize = 14.5.sp, maxLines = 1)
                                val extra = listOfNotNull(
                                    e.detail.ifBlank { null },
                                    if (e.amount > 0) money(e.amount) else null,
                                    if (e.durationSec > 0)
                                        vm.s.durationLabel.format(e.durationSec.toInt()) else null
                                ).joinToString(" • ")
                                if (extra.isNotBlank()) Text(extra, color = C.Muted,
                                    fontSize = 13.sp, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                                Text("${relativeTime(vm, e.createdAt)} • ${fmtDateTime(e.createdAt)}",
                                    color = C.Muted, fontSize = 12.5.sp, maxLines = 1)
                                Text("${e.device} • ${e.osVersion} • ${vm.s.version} ${e.appVersion}",
                                    color = C.Muted, fontSize = 12.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            if (confirmPw) ConfirmDialog(
                title = vm.s.forcePasswordReset, body = vm.s.forcePwConfirm,
                confirmLabel = vm.s.forcePasswordReset, cancelLabel = vm.s.cancel,
                danger = true,
                onConfirm = { confirmPw = false; forcePassword() },
                onDismiss = { confirmPw = false })
            if (confirmPin) ConfirmDialog(
                title = vm.s.forcePinReset, body = vm.s.forcePinConfirm,
                confirmLabel = vm.s.forcePinReset, cancelLabel = vm.s.cancel,
                danger = true,
                onConfirm = { confirmPin = false; forcePin() },
                onDismiss = { confirmPin = false })
        }
    }
}

@Composable
fun SendNotificationScreen(vm: AppVm, nav: Nav) {
    AdminGuard(vm, nav, vm.s.sendNotification) {
        var title by remember { mutableStateOf("") }
        var body by remember { mutableStateOf("") }
        var titleError by remember { mutableStateOf("") }
        var bodyError by remember { mutableStateOf("") }
        var target by remember { mutableStateOf("all") }
        var targetEmail by remember { mutableStateOf("") }
        var info by remember { mutableStateOf("") }
        var apiError by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var pending by remember { mutableStateOf<AdminNotification?>(null) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) { vm.syncKnownUsersFromLegacy() }

        fun postToServer(n: AdminNotification) {
            if (vm.serverUrl.isBlank()) return
            busy = true; apiError = ""
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        Api.adminNotification(vm.serverUrl, vm.serverToken,
                            adminNotificationToJson(n)) }
                    n.status = "sent_server"; vm.saveData()
                    info = vm.s.sentToServer
                } catch (e: Exception) { apiError = friendlyApiError(vm, e) }
                busy = false
            }
        }

        Column(Modifier.fillMaxSize()) {
            TopBar(vm, vm.s.sendNotification,
                if (vm.isDemoAdmin) vm.s.demoAdminLabel else vm.s.subAdmin) { nav.back() }
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    CardBox {
                        Field(vm.s.notifTitle, title, { title = it; titleError = "" },
                            icon = Ic.Bell, error = titleError)
                        Spacer(Modifier.height(12.dp))
                        Field(vm.s.notifBody, body, { body = it; bodyError = "" },
                            singleLine = false, error = bodyError)
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Chip(vm.s.targetAll, target == "all") { target = "all" }
                            Chip(vm.s.targetSpecific, target == "specific") { target = "specific" }
                        }
                        if (target == "specific") {
                            Spacer(Modifier.height(10.dp))
                            Text(vm.s.selectUser, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Spacer(Modifier.height(8.dp))
                            if (vm.knownUsers.isEmpty())
                                Text(vm.s.noData, color = C.Muted, fontSize = 13.5.sp)
                            vm.knownUsers.forEach { u ->
                                Row(Modifier.fillMaxWidth()
                                    .clickable { targetEmail = u.email }
                                    .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    RadioDot(targetEmail == u.email)
                                    Column(Modifier.weight(1f)) {
                                        Text(u.name.ifBlank { u.email },
                                            fontWeight = FontWeight.Bold, fontSize = 14.sp,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(u.email, color = C.Muted, fontSize = 12.5.sp,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(vm.s.pushNotLive, color = C.Muted, fontSize = 13.sp,
                            lineHeight = 18.sp)
                        Spacer(Modifier.height(14.dp))
                        PrimaryButton(vm.s.sendLabel, {
                            var ok = true
                            if (title.isBlank()) { titleError = vm.s.titleRequired; ok = false }
                            if (body.isBlank()) { bodyError = vm.s.bodyRequired; ok = false }
                            if (target == "specific" && targetEmail.isBlank()) {
                                bodyError = vm.s.selectUser; ok = false }
                            if (!ok) return@PrimaryButton
                            val n = AdminNotification().apply {
                                id = newId(); this.title = title.trim(); this.body = body.trim()
                                this.target = target
                                this.targetEmail = if (target == "specific") targetEmail else ""
                                status = "queued"; createdAt = System.currentTimeMillis()
                            }
                            vm.adminNotifications.add(n)
                            // Do not echo the sender's own notification as an
                            // announcement strip; recipients get the push.
                            Push.suppressOwn(title = n.title, body = n.body)
                            vm.saveData(); vm.bump(); pending = n
                            info = if (vm.serverUrl.isBlank())
                                vm.s.statusQueued + " • " + vm.s.savedLocalOnly
                            else vm.s.savedLocalOnly
                            title = ""; body = ""
                            postToServer(n)
                        }, Modifier.fillMaxWidth(), enabled = !busy, icon = Ic.Mega)
                    }
                }
                if (apiError.isNotBlank()) item {
                    FriendlyErrorRetry(vm, apiError) { pending?.let { postToServer(it) } }
                }
                if (info.isNotBlank()) item { OkText(info) }
                item { SectionHead(vm.s.notifHistory, icon = Ic.Bell) }
                val history = vm.adminNotifications.sortedByDescending { it.createdAt }
                if (history.isEmpty()) item {
                    EmptyState(vm.s.noNotifications, vm.s.noDataSub,
                        art = R.drawable.empty_waiting)
                }
                items(history, key = { it.id }) { n ->
                    CardBox {
                        Text(n.title, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(n.body, color = C.Muted, fontSize = 13.5.sp, lineHeight = 18.sp,
                            maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(6.dp))
                        Text((if (n.target == "specific") n.targetEmail else vm.s.targetAll) +
                            " • " + relativeTime(vm, n.createdAt),
                            color = C.Muted, fontSize = 12.5.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Text(when (n.status) {
                            "sent_server" -> vm.s.statusSentServer
                            "local" -> vm.s.statusLocalOnly
                            else -> vm.s.statusQueued
                        }, color = if (n.status == "sent_server") C.Green else C.Amber,
                            fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun AdminAppConfigScreen(vm: AppVm, nav: Nav) {
    AdminGuard(vm, nav, vm.s.appUpdate) {
        val cfg = vm.appConfigRemote
        var latest by remember { mutableStateOf(cfg.latestVersion) }
        var minV by remember { mutableStateOf(cfg.minSupportedVersion) }
        var url by remember { mutableStateOf(cfg.updateUrl) }
        var msgEn by remember { mutableStateOf(cfg.updateMessageEn) }
        var msgGu by remember { mutableStateOf(cfg.updateMessageGu) }
        var maintenanceOn by remember { mutableStateOf(cfg.maintenanceMode) }
        var maintEn by remember { mutableStateOf(cfg.maintenanceMessageEn) }
        var maintGu by remember { mutableStateOf(cfg.maintenanceMessageGu) }
        var eta by remember { mutableStateOf(cfg.maintenanceEta) }
        var latestError by remember { mutableStateOf("") }
        var minError by remember { mutableStateOf("") }
        var info by remember { mutableStateOf("") }
        var apiError by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        val versionRegex = Regex("^\\d+(\\.\\d+){1,2}$")

        fun push() {
            var ok = true
            if (!versionRegex.matches(latest.trim())) { latestError = vm.s.latestVersion; ok = false }
            if (!versionRegex.matches(minV.trim())) { minError = vm.s.minVersion; ok = false }
            if (!ok) return
            val newCfg = AppConfigRemote().apply {
                latestVersion = latest.trim(); minSupportedVersion = minV.trim()
                latestVersionCode = when {
                    compareVersions(latestVersion, APP_VERSION_NAME) > 0 -> APP_VERSION_CODE + 1
                    compareVersions(latestVersion, APP_VERSION_NAME) < 0 -> APP_VERSION_CODE - 1
                    else -> APP_VERSION_CODE }
                minSupportedVersionCode = when {
                    compareVersions(minSupportedVersion, APP_VERSION_NAME) > 0 -> APP_VERSION_CODE + 1
                    compareVersions(minSupportedVersion, APP_VERSION_NAME) < 0 -> APP_VERSION_CODE - 1
                    else -> APP_VERSION_CODE }
                updateMessageEn = msgEn.trim(); updateMessageGu = msgGu.trim()
                updateUrl = url.trim(); maintenanceMode = maintenanceOn
                maintenanceMessageEn = maintEn.trim(); maintenanceMessageGu = maintGu.trim()
                maintenanceEta = eta.trim()
            }
            vm.appConfigRemote = newCfg
            vm.appConfigFromDemo = vm.demoMode
            vm.maintenance = maintenanceOn
            vm.forceUpdate = compareVersions(minV.trim(), APP_VERSION_NAME) > 0
            vm.saveSettings(); vm.bump()
            info = vm.s.configSaved + " • " + vm.s.savedLocalOnly
            if (vm.serverUrl.isNotBlank()) {
                busy = true; apiError = ""
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            Api.pushAppConfig(vm.serverUrl, vm.serverToken,
                                appConfigToJson(newCfg)) }
                        vm.appConfigFromDemo = false; vm.saveSettings()
                        info = vm.s.configSaved + " • " + vm.s.sentToServer
                    } catch (e: Exception) { apiError = friendlyApiError(vm, e) }
                    busy = false
                }
            }
        }

        Column(Modifier.fillMaxSize()) {
            TopBar(vm, vm.s.appUpdate,
                if (vm.isDemoAdmin) vm.s.demoAdminLabel else vm.s.subAdmin) { nav.back() }
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    CardBox {
                        Text("${vm.s.version} $APP_VERSION_NAME ($APP_VERSION_CODE)",
                            color = C.Muted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(12.dp))
                        Field(vm.s.latestVersion, latest, { latest = it; latestError = "" },
                            error = latestError, placeholder = APP_VERSION_NAME)
                        Spacer(Modifier.height(12.dp))
                        Field(vm.s.minVersion, minV, { minV = it; minError = "" },
                            error = minError, placeholder = APP_VERSION_NAME)
                        Spacer(Modifier.height(12.dp))
                        Field(vm.s.updateUrlLabel, url, { url = it }, icon = Ic.Globe,
                            placeholder = "https://")
                        Spacer(Modifier.height(12.dp))
                        Field(vm.s.updateMsgEn, msgEn, { msgEn = it }, singleLine = false)
                        Spacer(Modifier.height(12.dp))
                        Field(vm.s.updateMsgGu, msgGu, { msgGu = it }, singleLine = false)
                    }
                }
                item {
                    CardBox {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(vm.s.maintenance, Modifier.weight(1f),
                                fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            AppSwitch(checked = maintenanceOn,
                                onCheckedChange = { maintenanceOn = it })
                        }
                        Spacer(Modifier.height(12.dp))
                        Field(vm.s.maintenanceMsgEn, maintEn, { maintEn = it },
                            singleLine = false)
                        Spacer(Modifier.height(12.dp))
                        Field(vm.s.maintenanceMsgGu, maintGu, { maintGu = it },
                            singleLine = false)
                        Spacer(Modifier.height(12.dp))
                        Field(vm.s.etaField, eta, { eta = it }, icon = Ic.Clock)
                        if (vm.serverUrl.isBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(vm.s.serverNotConfiguredNote, color = C.Muted,
                                fontSize = 13.sp, lineHeight = 18.sp)
                        }
                        Spacer(Modifier.height(14.dp))
                        PrimaryButton(vm.s.pushConfig, { push() },
                            Modifier.fillMaxWidth(), enabled = !busy, icon = Ic.Mega)
                    }
                }
                if (apiError.isNotBlank()) item {
                    FriendlyErrorRetry(vm, apiError) { push() }
                }
                if (info.isNotBlank()) item { OkText(info) }
            }
        }
    }
}

/* ---- launch gates (update / maintenance) ---- */

fun forceUpdateRequired(vm: AppVm): Boolean {
    if (!vm.configApplies) return false
    val cfg = vm.appConfigRemote
    return cfg.minSupportedVersionCode > APP_VERSION_CODE ||
        compareVersions(cfg.minSupportedVersion, APP_VERSION_NAME) > 0
}

fun maintenanceActive(vm: AppVm): Boolean =
    vm.configApplies && vm.appConfigRemote.maintenanceMode && !vm.isAdmin

@Composable
fun UpdateGateScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val cfg = vm.appConfigRemote
    val msg = (if (vm.gu) cfg.updateMessageGu else cfg.updateMessageEn)
        .ifBlank { vm.s.updateRequiredSub }
    Column(Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        TeacherCharacter(Modifier.fillMaxWidth().aspectRatio(1286f / 1018f),
            R.drawable.empty_celebrate)
        Spacer(Modifier.height(18.dp))
        Text(vm.s.updateRequired, fontSize = 21.sp, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(msg, color = C.Muted, fontSize = 14.5.sp, lineHeight = 21.sp,
            textAlign = TextAlign.Center)
        Text("${vm.s.version} $APP_VERSION_NAME → ${cfg.latestVersion}",
            color = C.Muted, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 8.dp))
        if (cfg.updateUrl.isNotBlank()) {
            Spacer(Modifier.height(20.dp))
            PrimaryButton(vm.s.updateNow, {
                try {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cfg.updateUrl)))
                } catch (_: Exception) { }
            }, Modifier.fillMaxWidth(), icon = Ic.Download)
        }
    }
}

@Composable
fun MaintenanceGateScreen(vm: AppVm, onRetry: () -> Unit) {
    val cfg = vm.appConfigRemote
    val msg = (if (vm.gu) cfg.maintenanceMessageGu else cfg.maintenanceMessageEn)
        .ifBlank { vm.s.maintenanceSub }
    Column(Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        TeacherCharacter(Modifier.fillMaxWidth().aspectRatio(1286f / 1018f),
            R.drawable.empty_waiting)
        Spacer(Modifier.height(18.dp))
        Text(vm.s.maintenanceTitle, fontSize = 21.sp, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(msg, color = C.Muted, fontSize = 14.5.sp, lineHeight = 21.sp,
            textAlign = TextAlign.Center)
        if (cfg.maintenanceEta.isNotBlank()) Text(
            "${vm.s.etaLabel}: ${cfg.maintenanceEta}",
            color = C.Amber, fontWeight = FontWeight.Bold, fontSize = 14.sp,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp))
        Spacer(Modifier.height(20.dp))
        PrimaryButton(vm.s.retry, onRetry, Modifier.fillMaxWidth(), icon = Ic.Refresh)
    }
}

/** Dismissible banner when a newer (but not forced) version exists. */
@Composable
fun UpdateAvailableBanner(vm: AppVm) {
    if (!vm.configApplies || forceUpdateRequired(vm)) return
    val cfg = vm.appConfigRemote
    val newer = cfg.latestVersionCode > APP_VERSION_CODE ||
        compareVersions(cfg.latestVersion, APP_VERSION_NAME) > 0
    if (!newer || vm.dismissedUpdateVersion == cfg.latestVersion) return
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp)
        .background(C.BlueBg, RoundedCornerShape(10.dp))
        .border(1.dp, C.Blue.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
        .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Ic.Download, null, Modifier.size(16.dp), tint = C.Blue)
        Text("${vm.s.updateAvailable} ${cfg.latestVersion}",
            fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold,
            color = C.Blue, modifier = Modifier.weight(1f))
        if (cfg.updateUrl.isNotBlank()) TextButton(onClick = {
            try {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cfg.updateUrl)))
            } catch (_: Exception) { }
        }) { Text(vm.s.updateNow, color = C.Blue, fontWeight = FontWeight.Bold,
            fontSize = 13.sp, maxLines = 1) }
        IconButton(onClick = {
            vm.dismissedUpdateVersion = cfg.latestVersion; vm.saveSettings()
        }, modifier = Modifier.size(40.dp)) {
            Icon(Ic.X, vm.s.close, Modifier.size(17.dp), tint = C.Blue)
        }
    }
    Spacer(Modifier.height(10.dp))
}

/** After an admin PIN force-reset: new PIN required on next open. */
@Composable
fun SetNewPinScreen(vm: AppVm) {
    var pin by remember { mutableStateOf("") }
    var first by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().background(C.Bg)
        .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        TeacherCharacter(Modifier.fillMaxWidth().height(110.dp), R.drawable.empty_welcome)
        Spacer(Modifier.height(8.dp))
        Text(vm.s.setNewPinTitle, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(if (first.isEmpty()) vm.s.setNewPinSub else vm.s.confirmPin,
            color = C.Muted, fontSize = 14.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(14.dp))
        PinDots(pin.length, 0)
        Box(Modifier.height(24.dp).padding(top = 6.dp),
            contentAlignment = Alignment.Center) {
            if (error.isNotBlank()) Text(error, color = C.Red,
                fontWeight = FontWeight.Bold, fontSize = 13.5.sp, maxLines = 1)
        }
        Spacer(Modifier.height(8.dp))
        PinPad(
            onDigit = { d ->
                if (pin.length < 4) {
                    pin += d; error = ""
                    if (pin.length == 4) {
                        if (first.isEmpty()) { first = pin; pin = "" }
                        else if (pin == first) { vm.setPin(pin); pin = ""; first = "" }
                        else { error = vm.s.pinMismatch; pin = ""; first = "" }
                    }
                }
            },
            onBackspace = { if (pin.isNotEmpty()) pin = pin.dropLast(1) }
        )
    }
}
