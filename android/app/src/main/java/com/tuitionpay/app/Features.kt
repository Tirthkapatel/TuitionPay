package com.tuitionpay.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AColor
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.YearMonth

/* ---------------- connectivity / offline ---------------- */

@Composable
fun rememberOnline(vm: AppVm): Boolean {
    val ctx = LocalContext.current
    DisposableEffect(ctx) {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        fun current(): Boolean {
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
        vm.online = current()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val wasOffline = !vm.online
                vm.online = true
                // Reconnect: flush the offline sync queue.
                if (wasOffline) vm.syncNow()
            }
            override fun onLost(network: Network) { vm.online = current() }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val nowOnline = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                val wasOffline = !vm.online
                vm.online = nowOnline
                if (nowOnline && wasOffline) vm.syncNow()
            }
        }
        try { cm.registerDefaultNetworkCallback(cb) } catch (e: Exception) { }
        onDispose { try { cm.unregisterNetworkCallback(cb) } catch (e: Exception) { } }
    }
    return vm.online
}

@Composable
fun OfflineBanner(vm: AppVm) {
    if (vm.online) return
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp)
            .background(C.RedBg, RoundedCornerShape(10.dp))
            .border(1.dp, C.Red.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Ic.Alert, null, Modifier.size(17.dp), tint = C.Red)
        Column {
            Text(vm.s.offlineTitle, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = C.Red)
            Text(vm.s.offlineSub, fontSize = 13.5.sp, lineHeight = 18.sp, color = C.Red)
            if (vm.syncQueue.isNotEmpty()) Text(
                vm.s.syncPending.format(vm.syncQueue.size),
                fontSize = 13.sp, lineHeight = 18.sp, color = C.Red,
                fontWeight = FontWeight.Bold)
        }
    }
    Spacer(Modifier.height(10.dp))
}

/** Friendly error state with character + retry (never blank/crash). */
@Composable
fun ErrorState(vm: AppVm, message: String, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp)
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
            .border(1.dp, C.Line, RoundedCornerShape(12.dp))
            .clip(RoundedCornerShape(12.dp)),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TeacherCharacter(Modifier.fillMaxWidth().height(170.dp).background(C.GreenSoft),
            R.drawable.empty_waiting)
        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (vm.online) vm.s.errorTitle else vm.s.offlineTitle,
                fontSize = 17.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text(message.ifBlank { vm.s.errorSub }, fontSize = 14.sp, lineHeight = 21.sp,
                color = C.Muted, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            PrimaryButton(vm.s.retry, onRetry, Modifier.fillMaxWidth(), icon = Ic.Refresh)
        }
    }
    Spacer(Modifier.height(16.dp))
}

/* ---------------- loading skeleton ---------------- */

@Composable
fun SkeletonBox(modifier: Modifier) {
    // Simple opacity pulse on a flat GreyBg box (no shimmer gradient);
    // fully static when reduce-animations is on.
    if (rememberAnimationsOff()) {
        Box(modifier.clip(RoundedCornerShape(10.dp)).background(C.GreyBg))
        return
    }
    val transition = rememberInfiniteTransition(label = "skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.45f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "skeletonAlpha")
    Box(modifier.clip(RoundedCornerShape(10.dp))
        .graphicsLayer { this.alpha = alpha }
        .background(C.GreyBg))
}

/** Skeleton matching real card/row layout, shown on first section entry. */
@Composable
fun SkeletonScreen() {
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SkeletonBox(Modifier.fillMaxWidth().height(150.dp))
        SkeletonBox(Modifier.fillMaxWidth(0.55f).height(22.dp))
        repeat(4) {
            Row(Modifier.fillMaxWidth().height(68.dp)
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(11.dp))
                .border(1.dp, C.Line, RoundedCornerShape(11.dp))
                .padding(13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SkeletonBox(Modifier.size(42.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SkeletonBox(Modifier.fillMaxWidth(0.6f).height(15.dp))
                    SkeletonBox(Modifier.fillMaxWidth(0.4f).height(12.dp))
                }
                SkeletonBox(Modifier.width(56.dp).height(16.dp))
            }
        }
    }
}

/** True briefly on first entry to a section (min display, no fake long delay). */
@Composable
fun rememberSectionSkeleton(vm: AppVm, key: String): Boolean {
    var show by remember(key) { mutableStateOf(key !in vm.visitedSections) }
    LaunchedEffect(key) {
        if (show) { delay(420); vm.visitedSections.add(key); show = false }
    }
    return show
}

/* ---------------- pull to refresh ---------------- */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullRefresh(vm: AppVm, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val state = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            refreshing = true
            scope.launch {
                vm.refreshData { refreshing = false }
                delay(900); refreshing = false
            }
        },
        state = state,
        modifier = modifier,
        indicator = {
            androidx.compose.material3.pulltorefresh.PullToRefreshDefaults.Indicator(
                state = state, isRefreshing = refreshing,
                modifier = Modifier.align(Alignment.TopCenter),
                containerColor = MaterialTheme.colorScheme.surface, color = C.Green
            )
        }
    ) { content() }
}

/* ---------------- confirm dialog ---------------- */

@Composable
fun ConfirmDialog(title: String, body: String, confirmLabel: String, cancelLabel: String,
                  danger: Boolean = false, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = { Text(body, fontSize = 14.5.sp, lineHeight = 22.sp) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmLabel, fontWeight = FontWeight.Bold,
                    color = if (danger) C.Red else C.Green)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(cancelLabel, fontWeight = FontWeight.Bold) }
        }
    )
}

/* ---------------- receipt PDF / image share ---------------- */

private fun drawReceiptPage(canvas: Canvas, w: Int, h: Int, vm: AppVm, p: Payment, st: Student,
                            pendingAfter: Int) {
    val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AColor.rgb(28, 36, 32) }
    val muted = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AColor.rgb(95, 109, 100) }
    val green = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AColor.rgb(22, 101, 52) }
    fun text(txt: String, x: Float, y: Float, size: Float, paint: Paint, bold: Boolean = false,
             align: Paint.Align = Paint.Align.LEFT) {
        paint.textSize = size; paint.textAlign = align
        paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        canvas.drawText(txt, x, y, paint)
    }
    canvas.drawColor(AColor.WHITE)
    // header band
    val band = Paint().apply { color = AColor.rgb(18, 63, 42) }
    canvas.drawRect(0f, 0f, w.toFloat(), 118f, band)
    val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AColor.WHITE }
    text(vm.s.greeting, w / 2f, 44f, 19f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AColor.rgb(188, 214, 196) }, align = Paint.Align.CENTER)
    text(vm.s.appName, w / 2f, 82f, 30f, white, bold = true, align = Paint.Align.CENTER)
    text(vm.s.receipt, w / 2f, 150f, 24f, green, bold = true, align = Paint.Align.CENTER)
    var y = 205f
    val left = 56f; val right = w - 56f
    fun line(label: String, value: String, bold: Boolean = false, size: Float = 20f) {
        text(label, left, y, size, muted)
        text(value, right, y, size, ink, bold = bold, align = Paint.Align.RIGHT)
        y += 40f
    }
    line(vm.s.receiptNo, p.receiptNo)
    line(vm.s.date, p.createdAt)
    line(vm.s.studentName, "${st.name} (${vm.s.std} ${st.std})")
    line(vm.s.academicYear, p.year)
    line(vm.s.method, when (p.method) {
        "cash" -> vm.s.cash; "upi_qr" -> vm.s.upiQr; else -> vm.s.upiQr })
    if (p.utr.isNotBlank()) line("UTR", p.utr)
    y += 6f
    text(vm.s.month, left, y, 19f, muted); y += 36f
    p.allocMap().entries.sortedBy { it.key }.forEach { (period, amt) ->
        text("   " + periodLabel(period, vm.gu), left, y, 20f, ink)
        text(money(amt), right, y, 20f, ink, align = Paint.Align.RIGHT)
        y += 38f
    }
    y += 10f
    val rule = Paint().apply { color = AColor.rgb(225, 229, 223); strokeWidth = 2f }
    canvas.drawLine(left, y, right, y, rule); y += 48f
    line(vm.s.amount, money(p.amount), bold = true, size = 26f)
    line(vm.s.pendingAfter, money(pendingAfter), bold = true, size = 22f)
    y += 30f
    text(vm.s.greeting, w / 2f, y, 19f, green, bold = true, align = Paint.Align.CENTER)
    if (vm.demoMode) text(vm.s.demoMode, w / 2f, y + 34f, 17f,
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AColor.rgb(146, 64, 14) },
        bold = true, align = Paint.Align.CENTER)
}

fun receiptPdfFile(ctx: Context, vm: AppVm, p: Payment, st: Student, pendingAfter: Int): File {
    val dir = File(ctx.cacheDir, "receipts").apply { mkdirs() }
    val file = File(dir, "receipt-${p.receiptNo}.pdf")
    val doc = PdfDocument()
    val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
    drawReceiptPage(page.canvas, 595, 842, vm, p, st, pendingAfter)
    doc.finishPage(page)
    FileOutputStream(file).use { doc.writeTo(it) }
    doc.close()
    return file
}

fun receiptImageFile(ctx: Context, vm: AppVm, p: Payment, st: Student, pendingAfter: Int): File {
    val dir = File(ctx.cacheDir, "receipts").apply { mkdirs() }
    val file = File(dir, "receipt-${p.receiptNo}.png")
    val bmp = Bitmap.createBitmap(900, 1273, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    canvas.scale(900f / 595f, 1273f / 842f)
    drawReceiptPage(canvas, 595, 842, vm, p, st, pendingAfter)
    FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return file
}

/** Share a cache/files file via FileProvider. Never throws: returns false
 *  on any failure (missing provider root, no target app) so callers can
 *  show a friendly localized error instead of crashing. */
fun shareFile(ctx: Context, file: File, mime: String, whatsappOnly: Boolean = false): Boolean {
    return try {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
        fun sendIntent() = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            val intent = sendIntent()
            if (whatsappOnly) intent.setPackage("com.whatsapp")
            ctx.startActivity(if (whatsappOnly) intent else Intent.createChooser(intent, "Share"))
            true
        } catch (e: Exception) {
            // WhatsApp missing / chooser failed: plain chooser fallback.
            ctx.startActivity(Intent.createChooser(sendIntent(), "Share"))
            true
        }
    } catch (e: Exception) { false }
}

/* ---------------- backup export / restore ---------------- */

/** Save backup to Downloads (MediaStore on API 29+) and return display name. */
fun exportBackupToDownloads(ctx: Context, vm: AppVm): String {
    val name = "ShreeHariTuition-backup-${LocalDate.now()}.json"
    val json = vm.backupJson()
    if (Build.VERSION.SDK_INT >= 29) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/json")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("downloads")
        ctx.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
            ?: throw IllegalStateException("downloads")
    } else {
        val dir = File(ctx.cacheDir, "backups").apply { mkdirs() }
        File(dir, name).writeText(json)
    }
    // Shareable copy in cache as well.
    val dir = File(ctx.cacheDir, "backups").apply { mkdirs() }
    File(dir, name).writeText(json)
    vm.markBackupDone()
    return name
}

@Composable
fun BackupCard(vm: AppVm) {
    val ctx = LocalContext.current
    var msg by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var pendingRestore by remember { mutableStateOf<String?>(null) }
    var restoreInfo by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try {
                val text = ctx.contentResolver.openInputStream(uri)
                    ?.bufferedReader()?.readText() ?: ""
                val o = org.json.JSONObject(text)
                if (o.optString("app") != "Your Tuition Classes")
                    throw IllegalArgumentException("bad")
                val ns = o.optJSONArray("students")?.length() ?: 0
                val np = o.optJSONArray("payments")?.length() ?: 0
                restoreInfo = "$ns ${vm.s.students} • $np ${vm.s.transactions} • " +
                    o.optString("exportedAt")
                pendingRestore = text; error = ""
            } catch (e: Exception) { error = vm.s.backupInvalid }
        }
    }
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconBadge(Ic.Download)
            Column(Modifier.weight(1f)) {
                Text(vm.s.backup, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(vm.s.backupSub, color = C.Muted, fontSize = 13.5.sp, lineHeight = 18.sp)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text("${vm.s.lastBackup}: " +
            if (vm.lastBackupAt.isBlank()) vm.s.neverBackup else vm.lastBackupAt,
            color = C.Muted, fontSize = 13.sp)
        Text("${vm.students.size} ${vm.s.students} • ${vm.payments.size} ${vm.s.transactions}" +
            if (vm.demoMode) " • ${vm.s.demoMode}" else "", color = C.Muted, fontSize = 13.sp)
        Spacer(Modifier.height(10.dp))
        PrimaryButton(vm.s.exportBackup, {
            try {
                val name = exportBackupToDownloads(ctx, vm)
                val f = File(File(ctx.cacheDir, "backups"), name)
                msg = "${vm.s.backupSaved}: Downloads/$name"; error = ""
                if (!shareFile(ctx, f, "application/json")) error = vm.s.shareFailed
            } catch (e: Exception) { error = vm.s.serverErrorFriendly }
        }, Modifier.fillMaxWidth(), icon = Ic.Download)
        Spacer(Modifier.height(8.dp))
        OutlineBtn(vm.s.restoreBackup, {
            picker.launch(arrayOf("application/json", "text/plain", "*/*"))
        }, Modifier.fillMaxWidth(), icon = Ic.Refresh)
        if (msg.isNotBlank()) Box(Modifier.padding(top = 10.dp)) { OkText(msg) }
        if (error.isNotBlank()) Box(Modifier.padding(top = 10.dp)) { WarnText(error) }
    }
    if (pendingRestore != null) ConfirmDialog(
        title = vm.s.restoreBackup,
        body = vm.s.restoreWarning + "\n\n" + restoreInfo + "\n" +
            "${vm.s.students}: ${vm.students.size} • " +
            "${vm.s.transactions}: ${vm.payments.size}",
        confirmLabel = vm.s.yesRestore, cancelLabel = vm.s.cancel, danger = true,
        onConfirm = {
            try {
                vm.restoreBackup(pendingRestore!!)
                msg = vm.s.backupRestored; error = ""
            } catch (e: Exception) { error = vm.s.backupInvalid }
            pendingRestore = null
        },
        onDismiss = { pendingRestore = null }
    )
}

/* ---------------- app lock / PIN ---------------- */

@Composable
fun PinPad(onDigit: (String) -> Unit, onBackspace: () -> Unit,
           forgotLabel: String = "", onForgot: (() -> Unit)? = null) {
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"),
        listOf("7", "8", "9"), listOf("forgot", "0", "⌫"))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEach { key ->
                    when {
                        key == "forgot" && onForgot != null -> PinForgotKey(forgotLabel, onForgot)
                        key == "forgot" -> Spacer(Modifier.size(64.dp))
                        key == "⌫" -> PinKey(onClick = onBackspace, desc = "Backspace") {
                            Icon(Ic.ChevL, null, Modifier.size(24.dp), tint = C.Ink)
                        }
                        else -> PinKey(onClick = { onDigit(key) }) {
                            Text(key, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

/** One round keypad key: ripple clipped to the circle (never a square grey
 *  highlight), green splash at 12% opacity, 0.95 press scale (100ms,
 *  transform only) + selection haptic. */
@Composable
private fun PinKey(onClick: () -> Unit, desc: String? = null,
                   content: @Composable () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val animOff = rememberAnimationsOff()
    val haptic = LocalHapticFeedback.current
    val scale by animateFloatAsState(
        if (pressed && !animOff) 0.95f else 1f,
        tween(if (animOff) 0 else 100, easing = EaseOut), label = "pinKeyScale")
    Box(
        Modifier.size(64.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surface, CircleShape)
            .border(1.dp, C.Line, CircleShape)
            .then(if (desc != null) Modifier.semantics { contentDescription = desc }
                  else Modifier)
            .clickable(interactionSource = interaction,
                indication = ripple(bounded = true, color = C.Green.copy(alpha = 0.12f))) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) { content() }
}

/** Bottom-left cell: "Forgot PIN?" text button (no biometric library is
 *  available offline, so no fake fingerprint button). */
@Composable
private fun PinForgotKey(label: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val animOff = rememberAnimationsOff()
    val haptic = LocalHapticFeedback.current
    val scale by animateFloatAsState(
        if (pressed && !animOff) 0.95f else 1f,
        tween(if (animOff) 0 else 100, easing = EaseOut), label = "pinForgotScale")
    Box(
        Modifier.size(64.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .clickable(interactionSource = interaction,
                indication = ripple(bounded = true, color = C.Green.copy(alpha = 0.12f))) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = C.Green, fontSize = 11.5.sp, lineHeight = 15.sp,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2)
    }
}

@Composable
fun PinDots(filled: Int, shake: Int) {
    val animOff = rememberAnimationsOff()
    val shakePx = with(LocalDensity.current) { 8.dp.toPx() }
    val offsetX = remember { Animatable(0f) }
    LaunchedEffect(shake) {
        if (shake > 0 && !animOff) {
            offsetX.animateTo(0f, keyframes {
                durationMillis = 250
                shakePx at 50; -shakePx at 100; shakePx * 0.6f at 150
                -shakePx * 0.6f at 200; 0f at 250
            })
        } else offsetX.snapTo(0f)
    }
    Row(Modifier.graphicsLayer { translationX = offsetX.value },
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        repeat(4) { i ->
            val isFilled = i < filled
            val dotScale by animateFloatAsState(
                if (isFilled) 1f else 0f,
                tween(if (animOff) 0 else 120, easing = EaseOut), label = "pinDot$i")
            Box(Modifier.size(16.dp)
                .border(2.dp, if (isFilled) C.Deep else C.Muted, CircleShape),
                contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxSize()
                    .graphicsLayer { scaleX = dotScale; scaleY = dotScale }
                    .background(C.Deep, CircleShape))
            }
        }
    }
}

/** Full-screen lock shown on cold start / resume after background.
 *  Compact layout: fits 360x640 without scrolling even at 1.3x font. */
@Composable
fun PinLockScreen(vm: AppVm, onUnlock: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var shake by remember { mutableStateOf(0) }
    var attempts by remember { mutableStateOf(0) }
    var showForgot by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().background(C.Bg)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(vm.s.lockBrand, fontSize = 17.sp, fontWeight = FontWeight.Bold,
            color = C.Deep, maxLines = 1)
        Text(vm.s.lockBrandSub, color = C.Muted, fontSize = 12.5.sp, maxLines = 1)
        Spacer(Modifier.height(6.dp))
        // Illustration capped well under 170dp, Fit inside TeacherCharacter:
        // never cropped. Title is the single heavy element (no lock badge).
        TeacherCharacter(Modifier.fillMaxWidth().height(110.dp), R.drawable.empty_welcome)
        Spacer(Modifier.height(8.dp))
        Text(vm.s.appLock, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(vm.s.pinHint, color = C.Muted, fontSize = 14.sp,
            textAlign = TextAlign.Center)
        Spacer(Modifier.height(14.dp))
        PinDots(pin.length, shake)
        // Fixed-height error slot: keypad never jumps when error appears.
        Box(Modifier.height(24.dp).padding(top = 6.dp),
            contentAlignment = Alignment.Center) {
            if (error.isNotBlank())
                Text(error, color = C.Red, fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp, textAlign = TextAlign.Center, maxLines = 1)
        }
        Spacer(Modifier.height(8.dp))
        PinPad(
            onDigit = { d ->
                if (pin.length < 4) {
                    pin += d; error = ""
                    if (pin.length == 4) {
                        if (vm.checkPin(pin)) { pin = ""; onUnlock() }
                        else {
                            attempts++; shake++
                            error = vm.s.wrongPinShort +
                                if (attempts >= 3) " (${maxOf(0, 5 - attempts)} ${vm.s.attemptsLeft})" else ""
                            pin = ""
                        }
                    }
                }
            },
            onBackspace = { if (pin.isNotEmpty()) pin = pin.dropLast(1) },
            forgotLabel = vm.s.forgotPin,
            onForgot = { showForgot = true }
        )
    }
    if (showForgot) AlertDialog(
        onDismissRequest = { showForgot = false },
        title = { Text(vm.s.forgotPin, fontWeight = FontWeight.Bold) },
        text = { Text(vm.s.forgotPinBody, fontSize = 14.5.sp, lineHeight = 22.sp) },
        confirmButton = {
            TextButton(onClick = { showForgot = false }) {
                Text(vm.s.close, fontWeight = FontWeight.Bold, color = C.Green)
            }
        }
    )
}

/** Settings card: enable/change/remove PIN (current PIN required to change/remove). */
@Composable
fun AppLockCard(vm: AppVm) {
    var mode by remember { mutableStateOf("") } // set | change | remove
    var current by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    fun reset() { mode = ""; current = ""; newPin = ""; confirm = "" }
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconBadge(Ic.Lock)
            Column(Modifier.weight(1f)) {
                Text(vm.s.appLock, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(vm.s.appLockSub, color = C.Muted, fontSize = 13.5.sp, lineHeight = 18.sp)
            }
            // Pending state: while the set-PIN form is open the switch already
            // shows ON; cancel flips it back, save keeps it ON. While removing,
            // it stays ON until the correct current PIN is entered.
            AppSwitch(checked = vm.pinEnabled || mode == "set", onCheckedChange = { on ->
                error = ""; msg = ""
                when {
                    mode == "set" && !on -> reset()          // tapped OFF while setting = cancel
                    mode.isNotEmpty() -> reset()             // tapped while change/remove open = cancel, stays ON
                    on -> mode = "set"
                    else -> mode = "remove"
                }
            })
        }
        if (mode.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            if (mode == "change" || mode == "remove")
                Field(vm.s.currentPin, current,
                    { current = it.filter { c -> c.isDigit() }.take(4); error = "" },
                    number = true, password = true, icon = Ic.Lock)
            if (mode == "set" || mode == "change") {
                Spacer(Modifier.height(8.dp))
                Field(vm.s.enterNewPin, newPin,
                    { newPin = it.filter { c -> c.isDigit() }.take(4); error = "" },
                    number = true, password = true, icon = Ic.Lock)
                Spacer(Modifier.height(8.dp))
                Field(vm.s.confirmPin, confirm,
                    { confirm = it.filter { c -> c.isDigit() }.take(4); error = "" },
                    number = true, password = true, icon = Ic.Lock)
            }
            val mismatch = (mode == "set" || mode == "change") &&
                confirm.length == 4 && newPin.length == 4 && newPin != confirm
            if (mismatch) Box(Modifier.padding(top = 8.dp)) { WarnText(vm.s.pinMismatch) }
            if (mode == "set" || mode == "change")
                Text(vm.s.pinNoRecovery, color = C.Muted, fontSize = 12.5.sp,
                    lineHeight = 17.sp, modifier = Modifier.padding(top = 8.dp))
            val canSave = when (mode) {
                "remove" -> current.length == 4
                "change" -> current.length == 4 && newPin.length == 4 &&
                    confirm.length == 4 && newPin == confirm
                else -> newPin.length == 4 && confirm.length == 4 && newPin == confirm
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(vm.s.save, {
                    when {
                        (mode == "change" || mode == "remove") && !vm.checkPin(current) ->
                            error = vm.s.wrongPin
                        mode == "remove" -> { vm.removePin(); msg = vm.s.pinRemoved; error = ""; reset() }
                        newPin.length != 4 -> error = vm.s.enterNewPin
                        newPin != confirm -> error = vm.s.pinMismatch
                        else -> { vm.setPin(newPin); msg = vm.s.pinSet; error = ""; reset() }
                    }
                }, Modifier.weight(1f), enabled = canSave, icon = Ic.Check)
                OutlineBtn(vm.s.cancel, { reset() }, Modifier.weight(1f))
            }
        } else if (vm.pinEnabled) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineBtn(vm.s.changePin, { mode = "change" }, Modifier.weight(1f), icon = Ic.Edit)
                OutlineBtn(vm.s.removePin, { mode = "remove" }, Modifier.weight(1f), icon = Ic.Trash)
            }
        }
        if (msg.isNotBlank()) Box(Modifier.padding(top = 10.dp)) { OkText(msg) }
        if (error.isNotBlank()) Box(Modifier.padding(top = 10.dp)) { WarnText(error) }
    }
}

/* ---------------- monthly collection chart ---------------- */

@Composable
fun MonthlyChart(vm: AppVm) {
    val pays = vm.yearPayments()
    val months = (5 downTo 0).map { YearMonth.now().minusMonths(it.toLong()) }
    val values = months.map { ym ->
        pays.filter { it.createdAt.startsWith(ym.toString()) }.sumOf { it.amount }
    }
    var selected by remember { mutableStateOf(months.lastIndex) }
    var grown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { grown = true }
    val grow by animateFloatAsState(if (grown) 1f else 0f, tween(550), label = "chartGrow")
    val maxV = maxOf(values.maxOrNull() ?: 0, 1)
    val green = C.GreenBright; val deep = C.Deep; val marigold = C.Marigold
    val grid = C.Line
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Ic.Chart, null, Modifier.size(18.dp), tint = C.Green)
            Column(Modifier.weight(1f)) {
                Text(vm.s.monthlyChart, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(vm.s.monthlyChartSub, color = C.Muted, fontSize = 13.sp)
            }
            Text(money(values[selected]), fontWeight = FontWeight.Bold,
                color = C.Green, fontSize = 16.sp)
        }
        Text(periodLabel(months[selected].toString(), vm.gu),
            color = C.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(12.dp))
        ComposeCanvas(
            Modifier.fillMaxWidth().height(132.dp)
                .pointerInput(values) {
                    detectTapGestures { offset ->
                        val slot = size.width / months.size
                        selected = (offset.x / slot).toInt().coerceIn(0, months.lastIndex)
                    }
                }
        ) {
            val slot = size.width / months.size
            val barW = slot * 0.52f
            val baseY = size.height - 4f
            // gridlines
            listOf(0.25f, 0.5f, 0.75f, 1f).forEach { f ->
                drawLine(grid, Offset(0f, baseY - size.height * f),
                    Offset(size.width, baseY - size.height * f), strokeWidth = 1.5f)
            }
            values.forEachIndexed { i, v ->
                val h = (size.height - 14f) * (v.toFloat() / maxV) * grow
                val x = slot * i + (slot - barW) / 2f
                drawRoundRect(
                    color = if (i == selected) marigold else if (i == months.lastIndex) deep else green,
                    topLeft = Offset(x, baseY - maxOf(h, 5f)),
                    size = Size(barW, maxOf(h, 5f)),
                    cornerRadius = CornerRadius(7f, 7f)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth()) {
            months.forEachIndexed { i, ym ->
                Text(periodLabel(ym.toString(), vm.gu).substringBefore(" "),
                    Modifier.weight(1f), textAlign = TextAlign.Center,
                    fontSize = 11.sp, maxLines = 1,
                    fontWeight = if (i == selected) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (i == selected) C.Green else C.Muted)
            }
        }
    }
}
