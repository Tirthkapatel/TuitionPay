package com.tuitionpay.app

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.time.LocalDate

fun qrBitmap(text: String, size: Int = 320): Bitmap? = try {
    val hints = mapOf(
        com.google.zxing.EncodeHintType.MARGIN to 2,
        com.google.zxing.EncodeHintType.ERROR_CORRECTION to
            com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M,
        com.google.zxing.EncodeHintType.CHARACTER_SET to "UTF-8")
    val bits = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
    for (x in 0 until size) for (y in 0 until size)
        bmp.setPixel(x, y, if (bits[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
    bmp
} catch (e: Exception) { null }

@Composable
fun CollectScreen(vm: AppVm, nav: Nav) {
    val ctx = LocalContext.current
    var selectedId by remember { mutableStateOf(nav.studentId) }
    var amount by remember { mutableStateOf("") }
    var method by remember { mutableStateOf("upi_qr") }
    var utr by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var confirmCollect by remember { mutableStateOf(false) }
    var qrPaid by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    // v1.4.0: pending intent for the QR currently on screen + banner dialog
    var currentPendingId by remember { mutableStateOf("") }
    var pcDialogId by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // Paid students sink to the bottom (dimmed, not selectable); the rest
    // keep their std/name order. Presentation only.
    val students = vm.yearStudents()
        .sortedWith(compareBy({ vm.pendingOf(it) == 0 }, { it.std }, { it.name }))
    val visibleStudents = students.filter {
        query.isBlank() || it.name.contains(query, true) || it.parentPhone.contains(query) }
    val st = students.firstOrNull { it.id == selectedId }
    Column(Modifier.fillMaxSize()) {
        // Subtitle only once a student exists; year pill on every
        // year-scoped tab (Home/Students/Collect/History) — collect
        // already reads vm.yearStudents(), so the rule matches logic.
        TopBar(vm, vm.s.collectFee, if (students.isEmpty()) "" else vm.s.subCollect)
        YearSelector(vm)
        if (students.isEmpty()) {
            EmptyState(vm.s.collectEmpty, vm.s.collectEmptySub, vm.s.addStudent,
                art = R.drawable.empty_collect) {
                nav.presetStd = 0; nav.editStudentId = ""; nav.go("addStudent") }
            return@Column
        }
        LazyColumn(state = listState, modifier = Modifier.weight(1f).padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 24.dp)) {
            if (vm.pendingConfirms.isNotEmpty()) item {
                PendingConfirmBanner(vm) { pcDialogId = it.id }
            }
            item { StepHead(1, vm.s.stepStudent) }
            item {
                OutlinedTextField(value = query, onValueChange = { query = it },
                    placeholder = { Text(vm.s.searchPlaceholder,
                        color = C.Muted.copy(alpha = 0.75f), fontSize = 14.sp, maxLines = 1) },
                    leadingIcon = { Icon(Ic.Search, null, Modifier.size(18.dp), tint = C.Muted) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = C.Green, unfocusedBorderColor = C.Line,
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        cursorColor = C.Green,
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface))
            }
            if (visibleStudents.isEmpty()) item {
                Text(vm.s.noSearchResult, color = C.Muted, fontSize = 14.sp,
                    modifier = Modifier.padding(vertical = 8.dp))
            }
            // Section label above the disabled (paid) students.
            val firstPaidId = visibleStudents.firstOrNull { vm.pendingOf(it) == 0 }?.id
            items(visibleStudents, key = { it.id }) { s2 ->
                if (s2.id == firstPaidId) {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Ic.CheckCircle, null, Modifier.size(17.dp), tint = C.GreenBright)
                        Text(vm.s.paid, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                            color = C.Green, maxLines = 1)
                        HorizontalDivider(Modifier.weight(1f), color = C.Line)
                    }
                    Spacer(Modifier.height(8.dp))
                }
                val p = vm.pendingOf(s2)
                val isPaid = p == 0
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp)
                    .alpha(if (isPaid) 0.45f else 1f)
                    .background(if (s2.id == selectedId && !isPaid) C.GreenSoft
                        else MaterialTheme.colorScheme.surface, RoundedCornerShape(11.dp))
                    .border(1.dp, if (s2.id == selectedId && !isPaid) C.Green else C.Line,
                        RoundedCornerShape(11.dp))
                    .clickable(enabled = !isPaid) { selectedId = s2.id; nav.studentId = s2.id; qrPaid = false; utr = ""; currentPendingId = "" }
                    .padding(horizontal = 13.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                        RadioDot(s2.id == selectedId && !isPaid)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s2.name, fontWeight = FontWeight.Bold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            Text("${vm.s.std} ${s2.std}", fontSize = 12.sp, color = C.Muted,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (isPaid) StatusChip(vm, "paid")
                        else Text("${vm.s.dueAmount} ${money(p)}",
                            fontWeight = FontWeight.Bold, maxLines = 1, color = C.Red)
                }
            }
            if (st != null) {
                val rows = vm.rowsOf(st)
                val pending = pendingTotal(rows)
                item {
                    CardBox {
                        Text("${vm.s.hisab} — ${st.name}", fontWeight = FontWeight.Bold, fontSize = 16.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(6.dp))
                        dueRows(rows).filter { it.pending > 0 }.forEach { r ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                Text("${periodLabel(r.period, vm.gu)} (${fmtDate(r.dueDate)})",
                                    Modifier.weight(1f), fontSize = 14.sp)
                                Text(money(r.pending), fontWeight = FontWeight.Bold, color = C.Red)
                            }
                        }
                        if (pending == 0) OkText(vm.s.allPaid)
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        Text(vm.s.pendingFormula, color = C.Green, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text("${vm.s.pendingTotal}: ${money(pending)} = ${money(dueTillToday(rows))} − ${money(paidAgainstDue(rows))}",
                            fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (pending > 0) Chip(money(pending), amount == pending.toString()) {
                                amount = pending.toString() }
                            Chip(money(st.effectiveFee()), amount == st.effectiveFee().toString()) {
                                amount = st.effectiveFee().toString() }
                        }
                    }
                }
                item { Column {
                    StepHead(2, vm.s.stepAmount); Spacer(Modifier.height(8.dp))
                    val amtNow = amount.toIntOrNull() ?: 0
                    val amountErr = when {
                        amount.isBlank() -> ""
                        amtNow <= 0 -> vm.s.amountRequired
                        allocate(rows, amtNow) == null -> vm.s.amountOverPending
                        else -> ""
                    }
                    Field(vm.s.amount, amount,
                        { amount = it.filter { ch -> ch.isDigit() }; error = ""; qrPaid = false },
                        number = true, error = amountErr)
                } }
                item {
                    StepHead(3, vm.s.stepMethod)
                    Spacer(Modifier.height(8.dp))
                    MethodOption(Ic.Qr, "${vm.s.upiQr} (${vm.s.manualConfirm})",
                        vm.s.onlinePaySub, method == "upi_qr", hero = true) { method = "upi_qr"; qrPaid = false }
                    MethodOption(Ic.Cash, vm.s.cash, vm.s.receipt,
                        method == "cash") { method = "cash"; qrPaid = false }
                }
                val amt = amount.toIntOrNull() ?: 0
                when (method) {
                    "upi_qr" -> item {
                        Column(Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            if (vm.upiId.isBlank()) {
                                WarnText(vm.s.upiNotSet)
                                Spacer(Modifier.height(10.dp))
                                PrimaryButton(vm.s.setUpiInSettings,
                                    { nav.go("settings") }, Modifier.fillMaxWidth(), icon = Ic.Edit)
                            } else if (amt <= 0) {
                                WarnText(vm.s.enterAmount)
                            } else if (allocate(rows, amt) == null) {
                                // No QR for an amount that can never be recorded.
                                WarnText(vm.s.amountOverPending)
                            } else {
                                val firstPeriod = allocate(rows, amt)
                                    ?.substringBefore(";")?.substringBefore(":") ?: vm.year
                                val note = ("Fees ${st.name} " +
                                    periodLabel(firstPeriod, false)).take(50)
                                val card = qrCardData(vm, amt, st.name, note)
                                val link = card.link
                                // v1.4.0 pending-confirmation safety: once
                                // this QR is on screen (debounced so typing
                                // digits does not stack intents), persist
                                // the intent. Back / app-close keeps it;
                                // explicit Cancel or confirm+record clears it.
                                fun ensurePending() {
                                    currentPendingId = if (currentPendingId.isBlank())
                                        vm.addPendingConfirm(st, amt, note)
                                    else vm.updatePendingConfirm(
                                        currentPendingId, st, amt, note)
                                }
                                LaunchedEffect(link) {
                                    kotlinx.coroutines.delay(800)
                                    ensurePending()
                                }
                                BrandedQrCard(vm, card)
                                Spacer(Modifier.height(10.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlineBtn(vm.s.shareQr, {
                                        ensurePending()
                                        val ok = try { shareFile(ctx,
                                            qrCardFile(ctx, vm, card,
                                                qrCardFileName(st.name)), "image/png")
                                        } catch (e: Exception) { false }
                                        if (!ok) error = vm.s.shareFailed
                                    }, Modifier.weight(1f), icon = Ic.Share)
                                    OutlineBtn(vm.s.downloadQr, {
                                        ensurePending()
                                        try {
                                            downloadQrCard(ctx, vm, card,
                                                qrCardFileName(st.name))
                                            android.widget.Toast.makeText(ctx, vm.s.qrSaved,
                                                android.widget.Toast.LENGTH_SHORT).show()
                                        } catch (e: Exception) { error = vm.s.downloadFailed }
                                    }, Modifier.weight(1f), icon = Ic.Download)
                                }
                                Spacer(Modifier.height(8.dp))
                                PrimaryButton(vm.s.payWithUpiApp, {
                                    ensurePending()
                                    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
                                    catch (e: Exception) { error = vm.s.noData }
                                }, Modifier.fillMaxWidth(), icon = Ic.Qr)
                                Text(vm.s.change, color = C.Green, fontWeight = FontWeight.Bold,
                                    fontSize = 13.5.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.heightIn(min = 48.dp)
                                        .clickable { nav.go("settings") }
                                        .padding(horizontal = 16.dp, vertical = 14.dp))
                            }
                            if (vm.upiId.isNotBlank() && amt > 0 &&
                                allocate(rows, amt) != null) {
                                if (!qrPaid) {
                                    WarnText(vm.s.waitingPayment)
                                    Spacer(Modifier.height(12.dp))
                                    PrimaryButton(vm.s.ivePaid, { qrPaid = true },
                                        Modifier.fillMaxWidth(), icon = Ic.Check)
                                    Spacer(Modifier.height(6.dp))
                                    TextButton(onClick = {
                                            // Explicit Cancel clears the intent.
                                            vm.removePendingConfirm(currentPendingId)
                                            currentPendingId = ""
                                            qrPaid = false; utr = ""; amount = ""
                                        }, modifier = Modifier.heightIn(min = 48.dp)) {
                                        Text(vm.s.cancel, color = C.Red,
                                            fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    }
                                } else {
                                    OkText(vm.s.ivePaid)
                                    Spacer(Modifier.height(12.dp))
                                    WarnText("${vm.s.manualConfirm}: ${vm.s.hisab}")
                                    Spacer(Modifier.height(12.dp))
                                    Field("UTR / Transaction ID", utr, { utr = it }, icon = Ic.Receipt)
                                    Spacer(Modifier.height(6.dp))
                                    TextButton(onClick = {
                                            vm.removePendingConfirm(currentPendingId)
                                            currentPendingId = ""
                                            qrPaid = false; utr = ""; amount = ""
                                        }, modifier = Modifier.heightIn(min = 48.dp)) {
                                        Text(vm.s.cancel, color = C.Red,
                                            fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    }
                                }
                            }
                        }
                    }
                    else -> item {
                        CardBox {
                            Row(verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                IconBadge(Ic.Cash)
                                Column(Modifier.weight(1f)) {
                                    Text(vm.s.cash, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                    Text(if (amt > 0) money(amt) else vm.s.enterAmount,
                                        color = if (amt > 0) C.Green else C.Amber,
                                        fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                }
                                if (amt > 0) Icon(Ic.CheckCircle, null, Modifier.size(22.dp),
                                    tint = C.GreenBright)
                            }
                        }
                    }
                }
                if (error.isNotBlank()) item { WarnText(error) }
                if (!vm.readOnly) item {
                    PrimaryButton(
                        if (method == "cash") vm.s.collectFee
                        else vm.s.paymentReceivedConfirm,
                        {
                            val amt = amount.toIntOrNull() ?: 0
                            if (amt <= 0) { error = vm.s.amountRequired; return@PrimaryButton }
                            // Validate allocation first so confirm never promises impossible.
                            if (allocate(rows, amt) == null) { error = vm.s.amountOverPending; return@PrimaryButton }
                            if (method != "cash" && !qrPaid) { error = vm.s.waitingPayment; return@PrimaryButton }
                            error = ""; confirmCollect = true
                        }, Modifier.fillMaxWidth(),
                        enabled = method == "cash" || qrPaid, icon = Ic.Check)
                    if (confirmCollect) {
                        val amt = amount.toIntOrNull() ?: 0
                        val alloc = allocate(rows, amt)
                        val months = alloc?.split(";")?.joinToString(", ") {
                            periodLabel(it.substringBefore(":"), vm.gu) } ?: ""
                        ConfirmDialog(
                            title = vm.s.confirmPayment,
                            body = vm.s.confirmPaymentSub + "\n\n" +
                                "${st.name} (${vm.s.std} ${st.std})\n" +
                                "${vm.s.amount}: ${money(amt)}\n" +
                                "${vm.s.method}: " + when (method) {
                                    "cash" -> vm.s.cash; "upi_qr" -> vm.s.upiQr
                                    else -> vm.s.upiQr } +
                                if (months.isNotBlank()) "\n${vm.s.month}: $months" else "",
                            confirmLabel = vm.s.yesCollect, cancelLabel = vm.s.cancel,
                            onConfirm = {
                                confirmCollect = false
                                val p = vm.collect(st, amt, method, utr)
                                if (p == null) error = vm.s.amountOverPending
                                else {
                                    if (method == "upi_qr") {
                                        vm.removePendingConfirm(currentPendingId)
                                        currentPendingId = ""; vm.saveDataNow()
                                    }
                                    nav.paymentId = p.id; nav.go("receipt")
                                }
                            },
                            onDismiss = { confirmCollect = false })
                    }
                }
            }
        }
        val pcDialog = vm.pendingConfirms.firstOrNull { it.id == pcDialogId }
        if (pcDialog != null) PendingConfirmDialog(vm, pcDialog,
            onDismiss = { pcDialogId = "" },
            onRecorded = { p -> pcDialogId = ""; nav.paymentId = p.id; nav.go("receipt") })
        // Sticky Continue bar once a student is selected (above bottom nav).
        val selPending = st?.let { vm.pendingOf(it) } ?: 0
        if (st != null && selPending > 0 && !vm.readOnly) {
            val entered = amount.toIntOrNull() ?: 0
            val showAmt = if (entered > 0) entered else selPending
            Column(Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, C.Line)
                .padding(horizontal = 18.dp, vertical = 10.dp)) {
                PrimaryButton("${vm.s.continueLabel} ${money(showAmt)}", {
                    if (entered <= 0) amount = selPending.toString()
                    // Scroll to hisab/amount/method steps below the list.
                    scope.launch {
                        listState.animateScrollToItem(
                            (if (vm.pendingConfirms.isEmpty()) 2 else 3) +
                                visibleStudents.size)
                    }
                }, Modifier.fillMaxWidth(), icon = Ic.ChevR)
            }
        }
    }
}

@Composable
fun RadioDot(selected: Boolean) {
    val bg by androidx.compose.animation.animateColorAsState(if (selected) C.Green else Color.Transparent, tween(180), label = "radio")
    Box(Modifier.size(20.dp)
        .border(2.dp, if (selected) C.Green else C.Muted, CircleShape)
        .padding(3.dp)) {
        Box(Modifier.fillMaxSize().background(bg, CircleShape))
    }
}

/** Payment method rows; hero = UPI QR (deep green when selected). */
@Composable
fun MethodOption(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String,
                 sub: String, selected: Boolean, hero: Boolean = false, onClick: () -> Unit) {
    val bgTarget = when {
            hero && selected -> C.Deep
            selected -> C.GreenSoft
            hero -> C.GreenSoft
            else -> MaterialTheme.colorScheme.surface
        }
    val bg by androidx.compose.animation.animateColorAsState(bgTarget, tween(200), label = "methodBg")
    val fg = if (hero && selected) Color.White else if (selected || hero) C.Green
        else MaterialTheme.colorScheme.onSurface
    val iconScale by animateFloatAsState(if (selected) 1.15f else 1f, tween(200), label = "methodIcon")
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)
        .heightIn(min = if (hero) 84.dp else 64.dp)
        .background(bg, RoundedCornerShape(11.dp))
        .border(if (hero) 2.dp else 1.dp,
            if (selected || hero) C.Green else C.Line, RoundedCornerShape(11.dp))
        .clickable { onClick() }
        .padding(horizontal = 15.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(if (hero) 30.dp else 21.dp).scale(iconScale), tint = fg)
        Column(Modifier.weight(1f)) {
            Text(label, fontWeight = FontWeight.Bold, maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                fontSize = if (hero) 16.5.sp else 14.5.sp, lineHeight = 21.sp, color = fg)
            Text(sub, fontSize = 11.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (hero && selected) C.PaleOnGreen else C.Muted)
        }
        if (selected) Icon(Ic.CheckCircle, null, Modifier.size(22.dp),
            tint = if (hero) C.Marigold else C.GreenBright)
    }
}

@Composable
fun ReceiptScreen(vm: AppVm, nav: Nav) {
    val ctx = LocalContext.current
    val p = vm.payments.firstOrNull { it.id == nav.paymentId }
    val st = vm.students.firstOrNull { it.id == p?.studentId }
    Column(Modifier.fillMaxSize()) {
        TopBar(vm, vm.s.receipt) { nav.back() }
        if (p == null || st == null) { EmptyState(vm.s.noData, vm.s.noDataSub, art = R.drawable.empty_waiting); return@Column }
        val pendingAfter = vm.pendingOf(st)
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(top = 14.dp, bottom = 24.dp)) {
            item {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    AnimatedSuccessCheck()
                    Spacer(Modifier.height(12.dp))
                    Text(vm.s.paymentSuccess, color = C.Green, fontWeight = FontWeight.Bold,
                        fontSize = 23.sp, lineHeight = 29.sp)
                    Text(vm.s.paymentSuccessSub, color = C.Muted, fontSize = 13.5.sp)
                    Spacer(Modifier.height(8.dp))
                    CountUpMoney(p.amount, 34, C.Green)
                    Text("${st.name} (${vm.s.std} ${st.std})", fontWeight = FontWeight.Bold,
                        fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Text("${vm.s.receiptNo}: ${p.receiptNo} • ${vm.s.pendingAfter}: ${money(pendingAfter)}",
                        color = C.Muted, fontSize = 13.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    // Sync state of this receipt (server number is authoritative).
                    if (!vm.demoMode && vm.serverUrl.isNotBlank()) Text(
                        if (p.serverId.isNotBlank()) vm.s.receiptServerLabel
                        else vm.s.receiptPendingSync,
                        color = if (p.serverId.isNotBlank()) C.Green else C.Amber,
                        fontSize = 12.5.sp, lineHeight = 17.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    Text(vm.s.greeting, color = C.Green, fontWeight = FontWeight.Bold)
                    Text(vm.s.appName, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    if (vm.demoMode) Text(vm.s.demoMode, color = C.Amber,
                        fontWeight = FontWeight.Bold)
                }
            }
            item {
                CardBox {
                    ReceiptLine(vm.s.receiptNo, p.receiptNo)
                    ReceiptLine(vm.s.date, fmtDateStr(p.createdAt, vm.gu))
                    ReceiptLine(vm.s.studentName, "${st.name} (${vm.s.std} ${st.std})")
                    ReceiptLine(vm.s.academicYear, p.year)
                    ReceiptLine(vm.s.amount, money(p.amount))
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(vm.s.method, Modifier.weight(1f), color = C.Muted,
                            fontSize = 14.sp, lineHeight = 20.sp)
                        MethodChip(vm, p.method)
                    }
                    if (p.utr.isNotBlank()) ReceiptLine("UTR", p.utr)
                    // Each allocated month its own row: joined text overlapped/clipped in Gujarati.
                    Text(vm.s.month, color = C.Muted, fontSize = 14.sp, lineHeight = 20.sp,
                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp))
                    p.allocMap().entries.sortedBy { it.key }.forEach { (period, amt) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp, horizontal = 10.dp)) {
                            Text(periodLabel(period, vm.gu), Modifier.weight(1f),
                                fontSize = 14.5.sp, lineHeight = 21.sp)
                            Text(money(amt), fontSize = 14.5.sp, lineHeight = 21.sp,
                                fontWeight = FontWeight.SemiBold)
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    ReceiptLine(vm.s.pendingAfter, money(pendingAfter), bold = true)
                }
            }
            item {
                val msg = "${vm.s.greeting}\n${vm.s.appName}\n${vm.s.receiptNo}: ${p.receiptNo}\n" +
                    "${st.name} (${vm.s.std} ${st.std})\n${vm.s.amount}: ${money(p.amount)}\n" +
                    "${vm.s.pendingAfter}: ${money(pendingAfter)}"
                MarigoldButton(vm.s.whatsappReceipt, {
                    if (st.parentPhone.isNotBlank()) openWhatsApp(ctx, st.parentPhone, msg)
                    else shareText(ctx, msg)
                }, Modifier.fillMaxWidth(), icon = Ic.Msg)
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlineBtn(vm.s.sharePdf, {
                        val ok = try { shareFile(ctx,
                            receiptPdfFile(ctx, vm, p, st, pendingAfter), "application/pdf")
                        } catch (e: Exception) { false }
                        if (!ok) android.widget.Toast.makeText(ctx, vm.s.shareFailed,
                            android.widget.Toast.LENGTH_SHORT).show()
                    }, Modifier.weight(1f), icon = Ic.File)
                    OutlineBtn(vm.s.shareImage, {
                        val ok = try { shareFile(ctx,
                            receiptImageFile(ctx, vm, p, st, pendingAfter), "image/png")
                        } catch (e: Exception) { false }
                        if (!ok) android.widget.Toast.makeText(ctx, vm.s.shareFailed,
                            android.widget.Toast.LENGTH_SHORT).show()
                    }, Modifier.weight(1f), icon = Ic.Image)
                }
            }
            item { PrimaryButton(vm.s.done, { nav.reset("home") }, Modifier.fillMaxWidth(), icon = Ic.Check) }
            if (!vm.readOnly) item {
                var confirmDelete by remember { mutableStateOf(false) }
                OutlinedButton(onClick = { confirmDelete = true },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    shape = RoundedCornerShape(11.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, C.Red),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = C.Red)) {
                    Icon(Ic.Trash, null, Modifier.size(17.dp))
                    Spacer(Modifier.width(7.dp))
                    Text(vm.s.deletePayment, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (confirmDelete) ConfirmDialog(
                    title = vm.s.deletePayment,
                    body = "${st.name} \u2022 ${money(p.amount)} \u2022 ${p.receiptNo}\n" +
                        vm.s.deletePaymentConfirm,
                    confirmLabel = vm.s.delete, cancelLabel = vm.s.cancel, danger = true,
                    onConfirm = {
                        confirmDelete = false; vm.deletePayment(p); nav.reset("history") },
                    onDismiss = { confirmDelete = false })
            }
        }
    }
}

@Composable
fun ReceiptLine(label: String, value: String, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(label, Modifier.weight(1f), color = C.Muted, fontSize = 14.sp, lineHeight = 20.sp)
        Text(value, Modifier.weight(1.15f), textAlign = androidx.compose.ui.text.style.TextAlign.End,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            fontSize = 15.sp, lineHeight = 21.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(vm: AppVm, nav: Nav) {
    val pays = vm.yearPayments().sortedByDescending { it.createdAt }
    var deleteTarget by remember { mutableStateOf<Payment?>(null) }
    var query by remember { mutableStateOf("") }
    val visible = pays.filter { p ->
        if (query.isBlank()) true else {
            val name = vm.students.firstOrNull { it.id == p.studentId }?.name ?: ""
            name.contains(query, true) || p.receiptNo.contains(query, true)
        }
    }
    val grouped = visible.groupBy { it.createdAt.take(10) }
        .entries.sortedByDescending { it.key }
    Column(Modifier.fillMaxSize()) {
        TopBar(vm, vm.s.history, vm.s.subHistory)
        YearSelector(vm)
        if (pays.isNotEmpty()) {
            OutlinedTextField(value = query, onValueChange = { query = it },
                placeholder = { Text(vm.s.searchHistory,
                    color = C.Muted.copy(alpha = 0.75f), fontSize = 14.sp, maxLines = 1) },
                leadingIcon = { Icon(Ic.Search, null, Modifier.size(18.dp), tint = C.Muted) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp)
                    .heightIn(min = 50.dp),
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = C.Green, unfocusedBorderColor = C.Line,
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    cursorColor = C.Green,
                    focusedTextColor = MaterialTheme.colorScheme.onSurface,
                    unfocusedTextColor = MaterialTheme.colorScheme.onSurface))
            Spacer(Modifier.height(8.dp))
        }
        if (rememberSectionSkeleton(vm, "history")) { SkeletonScreen(); return@Column }
        PullRefresh(vm, Modifier.weight(1f)) {
        if (pays.isEmpty()) {
            LazyColumn(Modifier.fillMaxSize()) { item {
            EmptyState(vm.s.noHistory, vm.s.noDataSub, vm.s.collectFee,
                art = R.drawable.empty_history) { nav.go("collect") }
            } }
        }
        else if (visible.isEmpty()) {
            LazyColumn(Modifier.fillMaxSize()) { item {
            EmptyState(vm.s.noSearchResult, vm.s.noSearchSub,
                art = R.drawable.empty_waiting)
            } }
        }
        else LazyColumn(Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp, top = 4.dp)) {
            grouped.forEach { (dateKey, dayPays) ->
                item(key = "head-$dateKey") {
                    Text(fmtDateStr(dateKey, vm.gu), fontWeight = FontWeight.Bold,
                        fontSize = 13.sp, color = C.Muted, maxLines = 1,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp))
                }
                items(dayPays, key = { it.id }) { p ->
                    val st = vm.students.firstOrNull { it.id == p.studentId }
                    val rowContent: @Composable () -> Unit = {
                        Row(Modifier.fillMaxWidth()
                            .heightIn(min = 64.dp)
                            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(11.dp))
                            .border(1.dp, C.Line, RoundedCornerShape(11.dp))
                            .clickable { nav.paymentId = p.id; nav.go("receipt") }
                            .padding(horizontal = 13.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                IconBadge(Ic.Receipt)
                                Column(Modifier.weight(1f)) {
                                    Text(st?.name ?: "\u2014", fontWeight = FontWeight.Bold,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(p.receiptNo, fontSize = 12.sp, color = C.Muted,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.height(3.dp))
                                    MethodChip(vm, p.method)
                                }
                                Text(money(p.amount), fontWeight = FontWeight.Bold, maxLines = 1,
                                    color = C.GreenBright, fontSize = 14.5.sp)
                                Icon(Ic.ChevR, null, Modifier.size(17.dp), tint = C.Muted)
                        }
                    }
                    Box(Modifier.padding(horizontal = 18.dp, vertical = 4.dp)) {
                        if (vm.readOnly) rowContent()
                        else {
                            // Swipe-to-delete: opens the confirm dialog and
                            // always snaps back (cancel restores the row).
                            val dismissState = rememberSwipeToDismissBoxState(
                                confirmValueChange = { value ->
                                    if (value == SwipeToDismissBoxValue.EndToStart)
                                        deleteTarget = p
                                    false
                                })
                            SwipeToDismissBox(state = dismissState,
                                enableDismissFromStartToEnd = false,
                                backgroundContent = {
                                    Row(Modifier.fillMaxSize()
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(C.RedSolid)
                                        .padding(horizontal = 16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.End) {
                                        Text(vm.s.swipeToDelete, color = Color.White,
                                            fontWeight = FontWeight.Bold, fontSize = 13.sp,
                                            maxLines = 1)
                                        Spacer(Modifier.width(8.dp))
                                        Icon(Ic.Trash, vm.s.deletePayment,
                                            Modifier.size(19.dp), tint = Color.White)
                                    }
                                }) { rowContent() }
                        }
                    }
                }
            }
        }
        }
        deleteTarget?.let { target ->
            val stName = vm.students.firstOrNull { it.id == target.studentId }?.name ?: ""
            ConfirmDialog(
                title = vm.s.deletePayment,
                body = "$stName \u2022 ${money(target.amount)} \u2022 ${target.receiptNo}\n" +
                    vm.s.deletePaymentConfirm,
                confirmLabel = vm.s.delete, cancelLabel = vm.s.cancel, danger = true,
                onConfirm = { vm.deletePayment(target); deleteTarget = null },
                onDismiss = { deleteTarget = null })
        }
    }
}

@Composable
fun PendingScreen(vm: AppVm, nav: Nav) {
    val ctx = LocalContext.current
    var confirmRemindAll by remember { mutableStateOf(false) }
    fun remindMsg(st: Student, pending: Int): String {
        val link = if (vm.upiId.isNotBlank())
            "\nUPI: " + upiLink(vm.upiId, vm.holderName.ifBlank { CLASS_NAME_EN }, pending,
                "Fees ${st.name}") else ""
        return "${vm.s.greeting}\n${vm.s.appName}\n${st.name} (${vm.s.std} ${st.std}) — " +
            "${vm.s.pendingTotal}: ${money(pending)}$link"
    }
    val list = vm.yearStudents().map { it to vm.pendingOf(it) }.filter { it.second > 0 }
        .sortedByDescending { (st, _) -> dueRows(vm.rowsOf(st)).maxOfOrNull { it.overdueDays() } ?: 0 }
    Column(Modifier.fillMaxSize()) {
        TopBar(vm, vm.s.pendingTotal, vm.s.subPending) { nav.back() }
        YearSelector(vm)
        StatusLegend(vm)
        if (rememberSectionSkeleton(vm, "pending")) { SkeletonScreen(); return@Column }
        PullRefresh(vm, Modifier.weight(1f)) {
        if (list.isEmpty()) {
          LazyColumn(Modifier.fillMaxSize()) { item {
            if (vm.yearStudents().isEmpty())
                EmptyState(vm.s.noStudents, vm.s.noStudentsSub, vm.s.addStudent,
                    art = R.drawable.empty_welcome) {
                    nav.presetStd = 0; nav.editStudentId = ""; nav.go("addStudent") }
            else EmptyState(vm.s.noPending, vm.s.allPaid, art = R.drawable.empty_celebrate)
          } }
        }
        else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp, top = 8.dp)) {
            item {
                // Top summary: total pending + Remind All.
                Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp)
                    .background(C.Deep, RoundedCornerShape(13.dp)).padding(16.dp)) {
                    Text(vm.s.pendingTotal, color = C.PaleOnGreen, fontSize = 13.sp,
                        fontWeight = FontWeight.Bold)
                    Text(money(list.sumOf { it.second }), color = Color.White,
                        fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
                    Text("${list.size} ${vm.s.students}", color = C.PaleOnGreen,
                        fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(10.dp))
                    MarigoldButton(vm.s.remindAll, { confirmRemindAll = true },
                        Modifier.fillMaxWidth(), icon = Ic.Msg)
                }
                if (confirmRemindAll) ConfirmDialog(
                    title = vm.s.remindAllConfirm,
                    body = vm.s.remindAllSub + "\n\n" +
                        "${list.size} ${vm.s.students} • ${money(list.sumOf { it.second })}",
                    confirmLabel = vm.s.remindAll, cancelLabel = vm.s.cancel,
                    onConfirm = {
                        confirmRemindAll = false
                        // WhatsApp opens one chat at a time (platform limit):
                        // first student with a phone; repeat for the next.
                        list.firstOrNull { it.first.parentPhone.isNotBlank() }
                            ?.let { (st, pending) ->
                                openWhatsApp(ctx, st.parentPhone, remindMsg(st, pending)) }
                    },
                    onDismiss = { confirmRemindAll = false })
            }
            items(list, key = { it.first.id }) { (st, pending) ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp)
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(11.dp))
                    .border(1.dp, C.Line, RoundedCornerShape(11.dp))
                    .padding(horizontal = 13.dp, vertical = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clickable {
                                nav.studentId = st.id; nav.go("studentDetail") }) {
                                Text(st.name, fontWeight = FontWeight.Bold, fontSize = 16.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${vm.s.std} ${st.std} • ${st.parentPhone}",
                                    fontSize = 12.sp, color = C.Muted, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                            Text("${vm.s.dueAmount} ${money(pending)}",
                                fontWeight = FontWeight.Bold, color = C.Red,
                                fontSize = 15.sp, maxLines = 1)
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatusChip(vm, studentStatus(vm, st),
                                dueRows(vm.rowsOf(st)).maxOfOrNull { it.overdueDays() } ?: 0)
                            Spacer(Modifier.weight(1f))
                            if (st.parentPhone.isNotBlank()) {
                                // Small green outlined WhatsApp button.
                                Row(Modifier.heightIn(min = 48.dp)
                                    .border(1.5.dp, C.GreenBright, RoundedCornerShape(10.dp))
                                    .clickable {
                                        openWhatsApp(ctx, st.parentPhone,
                                            remindMsg(st, pending)) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Ic.Msg, null, Modifier.size(17.dp),
                                        tint = C.GreenBright)
                                    Text("WhatsApp", fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = C.GreenBright, maxLines = 1)
                                }
                                // Call as icon button only.
                                Box(Modifier.size(48.dp)
                                    .background(C.GreenSoft, RoundedCornerShape(10.dp))
                                    .border(1.dp, C.GreenBorder, RoundedCornerShape(10.dp))
                                    .clickable {
                                        try { ctx.startActivity(Intent(Intent.ACTION_DIAL,
                                            Uri.parse("tel:${st.parentPhone}"))) }
                                        catch (e: Exception) { } },
                                    contentAlignment = Alignment.Center) {
                                    Icon(Ic.Phone, vm.s.call, Modifier.size(19.dp),
                                        tint = C.Green)
                                }
                            } else Text(vm.s.noPhone, fontSize = 12.5.sp, color = C.Muted)
                        }
                }
            }
        }
        }
    }
}

@Composable
fun ReportsScreen(vm: AppVm, nav: Nav) {
    val students = vm.yearStudents(); val pays = vm.yearPayments()
    var due = 0; var paidDue = 0
    students.forEach { val r = vm.rowsOf(it); due += dueTillToday(r); paidDue += paidAgainstDue(r) }
    val pct = if (due > 0) paidDue * 100 / due else 0
    Column(Modifier.fillMaxSize()) {
        TopBar(vm, vm.s.reports, vm.s.subReports) { nav.back() }
        YearSelector(vm)
        if (students.isEmpty()) EmptyState(vm.s.noStudents, vm.s.noStudentsSub, vm.s.addStudent,
            art = R.drawable.empty_reports) {
            nav.presetStd = 0; nav.editStudentId = ""; nav.go("addStudent") }
        else LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                CardBox {
                    Text("${vm.s.percentCollected}: $pct%", fontSize = 22.sp,
                        fontWeight = FontWeight.Bold, color = C.Green)
                    Text("${money(paidDue)} / ${money(due)} (${vm.s.dueTillToday})", color = C.Muted)
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(progress = { pct / 100f },
                        modifier = Modifier.fillMaxWidth().height(10.dp)
                            .clip(RoundedCornerShape(99.dp)),
                        color = C.Green, trackColor = C.GreyBg,
                        drawStopIndicator = {})
                }
            }
            item { SectionHead(vm.s.byClass) }
            item {
                CardBox {
                    // Class table header row.
                    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                        Text(vm.s.std, Modifier.weight(1.1f), fontWeight = FontWeight.Bold,
                            color = C.Muted, fontSize = 13.sp, maxLines = 1)
                        Text(vm.s.paid, Modifier.weight(1f), fontWeight = FontWeight.Bold,
                            color = C.Muted, fontSize = 13.sp, maxLines = 1,
                            textAlign = androidx.compose.ui.text.style.TextAlign.End)
                        Text(vm.s.pending, Modifier.weight(1f), fontWeight = FontWeight.Bold,
                            color = C.Muted, fontSize = 13.sp, maxLines = 1,
                            textAlign = androidx.compose.ui.text.style.TextAlign.End)
                    }
                    HorizontalDivider(color = C.Line)
                    (1..12).forEach { std ->
                        val group = students.filter { it.std == std }
                        if (group.isNotEmpty()) {
                            val collected = pays.filter { p -> group.any { it.id == p.studentId } }
                                .sumOf { it.amount }
                            val pend = group.sumOf { vm.pendingOf(it) }
                            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                Row(Modifier.fillMaxWidth()) {
                                    Text("${vm.s.std} $std (${group.size})",
                                        Modifier.weight(1.1f), fontWeight = FontWeight.Bold,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(money(collected), Modifier.weight(1f),
                                        color = C.Green, fontSize = 13.5.sp, maxLines = 1,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.End)
                                    Text(money(pend), Modifier.weight(1f),
                                        color = C.Red, fontSize = 13.5.sp, maxLines = 1,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.End)
                                }
                                Spacer(Modifier.height(5.dp))
                                val total = collected + pend
                                LinearProgressIndicator(
                                    progress = { if (total > 0) collected.toFloat() / total else 0f },
                                    modifier = Modifier.fillMaxWidth().height(5.dp)
                                        .clip(RoundedCornerShape(99.dp)),
                                    color = C.Green, trackColor = C.GreyBg,
                                    drawStopIndicator = {})
                            }
                        }
                    }
                }
            }
            item { SectionHead(vm.s.byMonth) }
            item { MonthlyChart(vm) }
        }
    }
}

@Composable
fun BatchesScreen(vm: AppVm, nav: Nav) {
    val students = vm.yearStudents()
    var defaultDraft by remember { mutableStateOf(vm.defaultBatchTime) }
    var defaultSaved by remember { mutableStateOf(false) }
    var editStudent by remember { mutableStateOf<Student?>(null) }
    var editDraft by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        TopBar(vm, vm.s.batches, vm.s.subBatches) { nav.back() }
        Column(Modifier.padding(horizontal = 18.dp)) {
            CardBox {
                Text(vm.s.defaultBatch, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(vm.s.defaultBatchSub, color = C.Muted, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                Field(vm.s.batchTime, defaultDraft, { defaultDraft = it; defaultSaved = false },
                    icon = Ic.Clock)
                Spacer(Modifier.height(10.dp))
                PrimaryButton(vm.s.save, {
                    vm.defaultBatchTime = defaultDraft.trim(); vm.saveSettings()
                    vm.logActivity("batch_changed", vm.defaultBatchTime)
                    defaultSaved = true
                }, Modifier.fillMaxWidth(),
                    enabled = defaultDraft.trim() != vm.defaultBatchTime,
                    icon = Ic.Check)
                if (defaultSaved) { Spacer(Modifier.height(8.dp)); OkText(vm.s.saved) }
            }
            Spacer(Modifier.height(14.dp))
        }
        if (students.isEmpty()) EmptyState(vm.s.noStudents, vm.s.noStudentsSub, vm.s.addStudent,
            art = R.drawable.empty_pending) {
            nav.presetStd = 0; nav.editStudentId = ""; nav.go("addStudent") }
        else LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 24.dp)) {
            val groups = students.groupBy { it.batchTime.ifBlank { "—" } }
            items(groups.entries.toList()) { (time, list) ->
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        IconBadge(Ic.Clock)
                        Text("${fmtBatchTime(time, vm.gu)} (${list.size})", fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 2)
                    }
                    Spacer(Modifier.height(8.dp))
                    list.sortedWith(compareBy({ it.std }, { it.name })).forEach { st ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("${st.name} — ${vm.s.std} ${st.std}", fontSize = 14.sp,
                                lineHeight = 19.sp, maxLines = 2,
                                modifier = Modifier.weight(1f).padding(vertical = 2.dp))
                            IconButton(onClick = {
                                editStudent = st; editDraft = st.batchTime
                            }, modifier = Modifier.size(48.dp)) {
                                Icon(Ic.Edit, vm.s.editBatch, Modifier.size(18.dp),
                                    tint = C.Green)
                            }
                        }
                    }
                }
            }
        }
    }
        editStudent?.let { st ->
            AlertDialog(onDismissRequest = { editStudent = null },
                title = { Text(vm.s.editBatch, fontWeight = FontWeight.Bold) },
                text = {
                    Column {
                        Text(vm.s.batchTimeFor.format(st.name), color = C.Muted,
                            fontSize = 13.5.sp, lineHeight = 19.sp)
                        Spacer(Modifier.height(10.dp))
                        Field(vm.s.batchTime, editDraft, { editDraft = it },
                            icon = Ic.Clock)
                        if (editDraft.isNotBlank()) Text(
                            fmtBatchTime(editDraft, vm.gu), color = C.Green,
                            fontWeight = FontWeight.Bold, fontSize = 13.5.sp,
                            modifier = Modifier.padding(top = 6.dp))
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        st.batchTime = editDraft.trim()
                        vm.queueStudentUpsert(st)
                        vm.logActivity("batch_changed", st.name + " • " + st.batchTime)
                        vm.bump(); editStudent = null
                    }, enabled = editDraft.trim() != st.batchTime) {
                        Text(vm.s.save,
                            color = if (editDraft.trim() != st.batchTime) C.Green else C.Muted,
                            fontWeight = FontWeight.Bold) }
                },
                dismissButton = {
                    TextButton(onClick = { editStudent = null }) {
                        Text(vm.s.cancel, color = C.Muted) }
                })
        }
}

@Composable
fun FeeStructureScreen(vm: AppVm, nav: Nav) {
    val fields = remember { (1..12).associateWith { mutableStateOf(vm.feeStructure[it]?.toString() ?: "") } }
    var savedCount by remember { mutableStateOf(0) }
    // A field counts only with a real fee above zero. "0" or an
    // overflowing number is invalid (highlighted), blank is just unset.
    fun parsed(std: Int): Int? = fields[std]!!.value.trim().toIntOrNull()
    fun invalid(std: Int): Boolean {
        val v = fields[std]!!.value.trim()
        return v.isNotEmpty() && (v.toIntOrNull() == null || v.toInt() <= 0)
    }
    val validCount = (1..12).count { (parsed(it) ?: 0) > 0 }
    val anyInvalid = (1..12).any { invalid(it) }
    val canSave = validCount > 0 && !anyInvalid
    Column(Modifier.fillMaxSize()) {
        TopBar(vm, vm.s.feeStructure, vm.s.subFeeStructure) { nav.back() }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 24.dp)) {
            item { Text(vm.s.feeStructureSub, color = C.Muted) }
            items((1..12).toList()) { std ->
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("${vm.s.std} $std", Modifier.width(90.dp), fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Field(vm.s.suggestedFee, fields[std]!!.value,
                        { fields[std]!!.value = it.filter { ch -> ch.isDigit() }
                          savedCount = 0 },
                        Modifier.weight(1f), number = true,
                        error = if (invalid(std)) vm.s.feeInvalid else "")
                }
            }
            if (!canSave) item {
                Text(vm.s.feeAtLeastOne, color = C.Muted, fontSize = 13.5.sp,
                    lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
            }
            if (savedCount > 0) item { OkText(vm.s.feeSavedCount.format(savedCount)) }
            item {
                PrimaryButton(vm.s.save, {
                    vm.feeStructure.clear()
                    fields.forEach { (std, state) ->
                        state.value.toIntOrNull()?.let { if (it > 0) vm.feeStructure[std] = it } }
                    vm.saveData(); savedCount = vm.feeStructure.size
                }, Modifier.fillMaxWidth(), enabled = canSave, icon = Ic.Check)
            }
        }
    }
}
