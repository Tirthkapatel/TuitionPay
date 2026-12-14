package com.tuitionpay.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties

/**
 * v1.4.0 pending-confirmation safety UI.
 * A Collect QR that was shown without confirm/cancel stays as a pending
 * intent: banner on Home + Collect, and a dialog on reopen. Wording is
 * always Gujarati + English together (easy GU first by default, EN first
 * when the app language is English) so the teacher is never stuck.
 * No fee is recorded until "Money received" -> UTR -> Record.
 */

@Composable
fun PendingConfirmBanner(vm: AppVm, modifier: Modifier = Modifier,
                         onTap: (PendingConfirm) -> Unit) {
    if (vm.pendingConfirms.isEmpty()) return
    val other = remember(vm.gu) { strings(!vm.gu) }
    Column(modifier.fillMaxWidth()
        .background(C.AmberBg, RoundedCornerShape(12.dp))
        .border(1.5.dp, C.AmberBorder, RoundedCornerShape(12.dp))
        .padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Ic.Alert, null, Modifier.size(19.dp), tint = C.Amber)
            Column(Modifier.weight(1f)) {
                Text(vm.s.pcBannerTitle, fontWeight = FontWeight.Bold,
                    fontSize = 14.5.sp, lineHeight = 19.sp, color = C.Amber,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(other.pcBannerTitle, fontSize = 11.5.sp, lineHeight = 15.sp,
                    fontWeight = FontWeight.SemiBold, color = C.Muted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (vm.pendingConfirms.size > 1)
                Text(vm.pendingConfirms.size.toString(), fontWeight = FontWeight.Bold,
                    fontSize = 15.sp, color = C.Amber)
        }
        vm.pendingConfirms.sortedBy { it.createdAt }.forEach { pc ->
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
                .border(1.dp, C.AmberBorder, RoundedCornerShape(10.dp))
                .clickable { onTap(pc) }
                .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(pc.studentName, fontWeight = FontWeight.Bold,
                        fontSize = 14.sp, lineHeight = 18.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text("${vm.s.pcShownAt}: ${fmtDateTime(pc.createdAt)}",
                        fontSize = 11.5.sp, lineHeight = 15.sp, color = C.Muted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(money(pc.amount), fontWeight = FontWeight.Bold,
                    fontSize = 15.sp, color = C.Amber, maxLines = 1)
                Icon(Ic.ChevR, vm.s.pcTapUpdate, Modifier.size(17.dp), tint = C.Muted)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(vm.s.pcTapUpdate, fontSize = 11.5.sp, lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold, color = C.Muted)
    }
}

/** Two-line bilingual button: app language first, the other below it. */
@Composable
private fun BiButton(primary: String, secondary: String, container: Color,
                     content: Color, border: Color? = null, onClick: () -> Unit) {
    Button(onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        shape = RoundedCornerShape(11.dp),
        elevation = ButtonDefaults.buttonElevation(0.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        border = border?.let { androidx.compose.foundation.BorderStroke(1.5.dp, it) },
        colors = ButtonDefaults.buttonColors(containerColor = container,
            contentColor = content)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(primary, fontSize = 14.5.sp, lineHeight = 19.sp,
                fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(secondary, fontSize = 11.5.sp, lineHeight = 15.sp,
                fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = content.copy(alpha = 0.75f))
        }
    }
}

@Composable
fun PendingConfirmDialog(vm: AppVm, pc: PendingConfirm,
                         onDismiss: () -> Unit,
                         onRecorded: (Payment) -> Unit) {
    val other = remember(vm.gu) { strings(!vm.gu) }
    var step by remember(pc.id) { mutableStateOf("main") } // main | utr | cancel
    var utr by remember(pc.id) { mutableStateOf("") }
    var error by remember(pc.id) { mutableStateOf("") }
    val student = vm.students.firstOrNull { it.id == pc.studentId }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnBackPress = true,
            dismissOnClickOutside = false),
        title = {
            Column {
                Text(if (step == "cancel") vm.s.pcCancelTitle else vm.s.pcTitle,
                    fontWeight = FontWeight.Bold, fontSize = 17.sp, lineHeight = 23.sp)
                Text(if (step == "cancel") other.pcCancelTitle else other.pcTitle,
                    fontSize = 12.5.sp, lineHeight = 17.sp, color = C.Muted,
                    fontWeight = FontWeight.SemiBold)
            }
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                // Student / amount / time — always visible, every step.
                Column(Modifier.fillMaxWidth()
                    .background(C.AmberBg, RoundedCornerShape(11.dp))
                    .border(1.dp, C.AmberBorder, RoundedCornerShape(11.dp))
                    .padding(horizontal = 13.dp, vertical = 11.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(pc.studentName + if (pc.std > 0) " (${vm.s.std} ${pc.std})" else "",
                            Modifier.weight(1f), fontWeight = FontWeight.Bold,
                            fontSize = 15.sp, lineHeight = 20.sp, maxLines = 2,
                            overflow = TextOverflow.Ellipsis)
                        Text(money(pc.amount), fontWeight = FontWeight.Bold,
                            fontSize = 17.sp, color = C.Amber, maxLines = 1)
                    }
                    Text("${vm.s.pcShownAt}: ${fmtDateTime(pc.createdAt)}",
                        fontSize = 12.sp, lineHeight = 16.sp, color = C.Muted)
                }
                Spacer(Modifier.height(12.dp))
                when (step) {
                    "main" -> {
                        Text(vm.s.pcSub, fontSize = 14.sp, lineHeight = 20.sp)
                        Text(other.pcSub, fontSize = 12.sp, lineHeight = 17.sp,
                            color = C.Muted)
                        if (student == null) {
                            Spacer(Modifier.height(10.dp)); WarnText(vm.s.pcStudentGone)
                        }
                        if (error.isNotBlank()) {
                            Spacer(Modifier.height(10.dp)); WarnText(error)
                        }
                        Spacer(Modifier.height(14.dp))
                        BiButton(vm.s.pcReceived, other.pcReceived,
                            C.Deep, Color.White) {
                            if (student == null) error = vm.s.pcStudentGone
                            else { error = ""; step = "utr" }
                        }
                        Spacer(Modifier.height(8.dp))
                        BiButton(vm.s.pcNotReceived, other.pcNotReceived,
                            MaterialTheme.colorScheme.surface,
                            MaterialTheme.colorScheme.onSurface, C.Line) {
                            // Keep the intent; banner stays, dialog returns
                            // on next app open.
                            onDismiss()
                        }
                        Spacer(Modifier.height(8.dp))
                        BiButton(vm.s.pcCancel, other.pcCancel,
                            C.RedBg, C.Red, C.Red.copy(alpha = 0.4f)) {
                            error = ""; step = "cancel"
                        }
                    }
                    "utr" -> {
                        Field(vm.s.pcUtrOptional, utr, { utr = it.trim() },
                            icon = Ic.Receipt)
                        if (error.isNotBlank()) {
                            Spacer(Modifier.height(10.dp)); WarnText(error)
                        }
                        Spacer(Modifier.height(14.dp))
                        BiButton("${vm.s.pcRecordFee}  ${money(pc.amount)}",
                            other.pcRecordFee, C.Deep, Color.White) {
                            val st = student
                            if (st == null) { error = vm.s.pcStudentGone; return@BiButton }
                            // Existing collect path: allocation + receipt +
                            // sync queue. Only now is the fee recorded.
                            val p = vm.collect(st, pc.amount, "upi_qr", utr)
                            if (p == null) error = vm.s.amountOverPending
                            else {
                                vm.removePendingConfirm(pc.id)
                                vm.saveDataNow()
                                onRecorded(p)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        BiButton(vm.s.back, other.back,
                            MaterialTheme.colorScheme.surface,
                            MaterialTheme.colorScheme.onSurface, C.Line) {
                            error = ""; step = "main"
                        }
                    }
                    else -> { // cancel confirm
                        Text(vm.s.pcCancelSub, fontSize = 14.sp, lineHeight = 20.sp)
                        Text(other.pcCancelSub, fontSize = 12.sp, lineHeight = 17.sp,
                            color = C.Muted)
                        Spacer(Modifier.height(14.dp))
                        BiButton(vm.s.pcYesCancel, other.pcYesCancel,
                            C.RedSolid, Color.White) {
                            vm.removePendingConfirm(pc.id)
                            onDismiss()
                        }
                        Spacer(Modifier.height(8.dp))
                        BiButton(vm.s.back, other.back,
                            MaterialTheme.colorScheme.surface,
                            MaterialTheme.colorScheme.onSurface, C.Line) {
                            step = "main"
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {}
    )
}
