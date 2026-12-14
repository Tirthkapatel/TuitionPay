package com.tuitionpay.app

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Palette: prototype light colours + a proper dark palette. Every colour is
 * read through [dark] (snapshot state), so flipping dark mode recolours the
 * whole app — no component keeps a hardcoded light background.
 */
object C {
    var dark by mutableStateOf(false)
    private fun c(light: Long, darkC: Long) = if (dark) Color(darkC) else Color(light)
    val Deep get() = c(0xFF14532D, 0xFF1B7A43)
    val Green get() = c(0xFF166534, 0xFF4ADE80)
    val GreenBright get() = c(0xFF14713A, 0xFF4ADE80)
    val GreenDark get() = Color(0xFF123F2A)
    val Marigold get() = Color(0xFFE8A317)
    val MarigoldInk get() = Color(0xFF2A1E02)
    val Bg get() = c(0xFFF4F5F2, 0xFF0F1511)
    val Paper get() = Bg
    val Card get() = c(0xFFFFFFFF, 0xFF1A221C)
    val Line get() = c(0xFFE1E5DF, 0xFF2E3B32)
    val Ink get() = c(0xFF1C2420, 0xFFEDF3EE)
    val Muted get() = c(0xFF5F6D64, 0xFFA7B8AB)
    val Red get() = c(0xFFB91C1C, 0xFFF87171)
    val RedSolid get() = c(0xFFB91C1C, 0xFFC62828)
    val RedBg get() = c(0xFFFBEAE8, 0xFF3A1F1F)
    val Amber get() = c(0xFFC2410C, 0xFFFB923C)
    val AmberBg get() = c(0xFFFFF1E6, 0xFF3A2410)
    val AmberBorder get() = c(0xFFFFD8B8, 0xFF7A4A21)
    val GreenBg get() = c(0xFFE7F4EA, 0xFF17301F)
    val GreenSoft get() = c(0xFFEDF4EE, 0xFF16281B)
    val GreenBorder get() = c(0xFFCFE0D3, 0xFF2A4A34)
    val GreyBg get() = c(0xFFECEFEC, 0xFF242E27)
    val Teal get() = c(0xFF0F766E, 0xFF2DD4BF)
    val TealBg get() = c(0xFFE0F2F0, 0xFF123330)
    val PaleOnGreen get() = Color(0xFFBCD6C4)
    val Blue get() = c(0xFF1D4ED8, 0xFF93C5FD)
    val BlueBg get() = c(0xFFE3EBFD, 0xFF1E2A44)
}

/**
 * One bundled family for Gujarati + Latin (Noto Sans Gujarati merged with
 * Noto Sans Latin, subset): mixed lines like "WhatsApp પર..." / "CSV" keep
 * the same size, weight and baseline instead of a system fallback jump.
 */
val AppFontFamily = FontFamily(
    Font(R.font.noto_sans_gujarati_regular, FontWeight.Normal),
    Font(R.font.noto_sans_gujarati_medium, FontWeight.Medium),
    Font(R.font.noto_sans_gujarati_semibold, FontWeight.SemiBold),
    Font(R.font.noto_sans_gujarati_bold, FontWeight.Bold)
)

/** True when the system animator duration scale is 0 (reduce animations). */
object AnimationsOff { var value by mutableStateOf(false) }

@Composable
fun rememberAnimationsOff(): Boolean {
    val ctx = LocalContext.current
    val off = remember(ctx) {
        try {
            Settings.Global.getFloat(
                ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        } catch (e: Exception) { false }
    }
    SideEffect { AnimationsOff.value = off }
    return off
}

class Nav {
    var screen by mutableStateOf("splash")
    var studentId by mutableStateOf("")
    var paymentId by mutableStateOf("")
    var presetStd by mutableStateOf(0)
    var editStudentId by mutableStateOf("")
    var ticketId by mutableStateOf("")
    var knownUserEmail by mutableStateOf("")
    /** Back stack of previous screens (tab history + sub-screens). */
    private val stack = mutableStateListOf<String>()
    private val tabs = setOf("home", "students", "collect", "history", "more")
    private val parentOf = mapOf(
        "studentDetail" to "students", "addStudent" to "students",
        "receipt" to "home", "pending" to "more", "reports" to "more",
        "batches" to "more", "feeStructure" to "more", "import" to "more",
        "settings" to "more", "admin" to "more",
        "contactDeveloper" to "settings", "reportProblem" to "settings",
        "adminTickets" to "admin", "adminTicket" to "adminTickets",
        "adminActivity" to "admin", "adminUser" to "adminActivity",
        "adminNotify" to "admin", "adminAppConfig" to "admin",
        "signup" to "login", "forgot" to "login"
    )
    fun go(s: String) {
        if (s == screen) return
        // Auth/splash transitions never enter the back stack.
        if (screen !in setOf("splash", "login")) {
            if (stack.lastOrNull() != screen) stack.add(screen)
            while (stack.size > 30) stack.removeAt(0)
        }
        screen = s
    }
    /** Replace current screen without pushing (login/logout/save/receipt-done). */
    fun reset(s: String) { stack.clear(); screen = s }
    /** Replace top: back should skip the current screen (e.g. add -> detail). */
    fun replace(s: String) { screen = s }
    /**
     * System/in-app back. Returns false only on Home/Login, where the
     * caller shows the exit-confirm dialog instead of exiting instantly.
     */
    fun back(): Boolean {
        if (screen == "receipt") { reset("home"); return true }
        while (stack.isNotEmpty()) {
            val prev = stack.removeAt(stack.lastIndex)
            if (prev != screen && prev !in setOf("splash", "login")) {
                screen = prev; return true
            }
        }
        val parent = parentOf[screen]
        if (parent != null) { screen = parent; return true }
        if (screen in tabs && screen != "home") { screen = "home"; return true }
        return false
    }
}


/**
 * ONE brand mark everywhere (splash, login, launcher, home hero):
 * open book — white pages, mustard cover, deep-green ground.
 * Same shapes as res/drawable/ic_launcher_foreground.xml.
 */
@Composable
fun BrandIcon(size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).background(Color(0xFF14532D), RoundedCornerShape(24))
        .clip(RoundedCornerShape(24)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = this.size.width; val h = this.size.height
            fun pt(x: Float, y: Float) = Offset(w * x / 108f, h * y / 108f)
            // Mustard cover behind pages
            val cover = Path().apply {
                moveTo(pt(54f, 30f).x, pt(54f, 30f).y)
                cubicTo(pt(44f,22f).x, pt(44f,22f).y, pt(30f,20f).x, pt(30f,20f).y, pt(19f,22f).x, pt(19f,22f).y)
                lineTo(pt(19f,80f).x, pt(19f,80f).y)
                cubicTo(pt(30f,78f).x, pt(30f,78f).y, pt(44f,80f).x, pt(44f,80f).y, pt(54f,88f).x, pt(54f,88f).y)
                cubicTo(pt(64f,80f).x, pt(64f,80f).y, pt(78f,78f).x, pt(78f,78f).y, pt(89f,80f).x, pt(89f,80f).y)
                lineTo(pt(89f,22f).x, pt(89f,22f).y)
                cubicTo(pt(78f,20f).x, pt(78f,20f).y, pt(64f,22f).x, pt(64f,22f).y, pt(54f,30f).x, pt(54f,30f).y)
                close()
            }
            drawPath(cover, C.Marigold)
            // White pages
            val pages = Path().apply {
                moveTo(pt(54f, 35f).x, pt(54f, 35f).y)
                cubicTo(pt(45f,28f).x, pt(45f,28f).y, pt(33f,26f).x, pt(33f,26f).y, pt(24f,28f).x, pt(24f,28f).y)
                lineTo(pt(24f,75f).x, pt(24f,75f).y)
                cubicTo(pt(33f,73f).x, pt(33f,73f).y, pt(45f,75f).x, pt(45f,75f).y, pt(54f,82f).x, pt(54f,82f).y)
                cubicTo(pt(63f,75f).x, pt(63f,75f).y, pt(75f,73f).x, pt(75f,73f).y, pt(84f,75f).x, pt(84f,75f).y)
                lineTo(pt(84f,28f).x, pt(84f,28f).y)
                cubicTo(pt(75f,26f).x, pt(75f,26f).y, pt(63f,28f).x, pt(63f,28f).y, pt(54f,35f).x, pt(54f,35f).y)
                close()
            }
            drawPath(pages, Color.White)
            // Spine + text lines
            val sw = w * 3.2f / 108f
            drawLine(Color(0xFF14532D), pt(54f,35f), pt(54f,82f), sw, StrokeCap.Round)
            listOf(42f, 52f, 62f).forEach { y ->
                drawLine(Color(0xFF166534), pt(31f,y), pt(46f,y-2f), sw*0.8f, StrokeCap.Round)
                drawLine(Color(0xFF166534), pt(62f,y-2f), pt(77f,y), sw*0.8f, StrokeCap.Round)
            }
        }
    }
}

/** Consistent payment-mode label: રોકડા/Cash, UPI QR. */
fun methodLabel(vm: AppVm, method: String): String = when (method) {
    "cash" -> vm.s.cash
    "upi_qr" -> vm.s.upiQr
    else -> vm.s.upiQr
}

@Composable
fun MethodChip(vm: AppVm, method: String) {
    val icon = when (method) {
        "cash" -> Ic.Cash; "upi_qr" -> Ic.Qr; else -> Ic.Wallet
    }
    Row(Modifier.background(C.GreenSoft, RoundedCornerShape(99.dp))
        .border(1.dp, C.GreenBorder, RoundedCornerShape(99.dp))
        .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(icon, null, Modifier.size(13.dp), tint = C.Green)
        Text(methodLabel(vm, method), fontSize = 11.5.sp, lineHeight = 15.sp,
            fontWeight = FontWeight.Bold, color = C.Green, maxLines = 1)
    }
}

/** Small Demo chip next to the title; full demo note lives in a tap sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DemoChip(vm: AppVm) {
    if (!vm.demoMode) return
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.heightIn(min = 32.dp)
            .background(C.AmberBg, RoundedCornerShape(99.dp))
            .border(1.dp, C.AmberBorder, RoundedCornerShape(99.dp))
            .clickable { open = true }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(Ic.Star, null, Modifier.size(13.dp), tint = C.Amber)
        Text(vm.s.demoChip, fontSize = 12.sp, lineHeight = 16.sp,
            fontWeight = FontWeight.Bold, color = C.Amber, maxLines = 1)
    }
    if (open) {
        val sheetState = rememberModalBottomSheetState()
        ModalBottomSheet(onDismissRequest = { open = false }, sheetState = sheetState,
            dragHandle = { BottomSheetDefaults.DragHandle() }) {
            Column(Modifier.fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp).padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Ic.Star, null, Modifier.size(20.dp), tint = C.Amber)
                    Text(vm.s.demoMode, fontSize = 17.sp, lineHeight = 23.sp,
                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = { open = false }, modifier = Modifier.size(48.dp)) {
                        Icon(Ic.X, vm.s.close, Modifier.size(20.dp), tint = C.Muted)
                    }
                }
                Text(vm.s.demoData, fontSize = 15.sp, lineHeight = 22.sp, color = C.Muted)
                Spacer(Modifier.height(6.dp))
                OutlineBtn(vm.s.close, { open = false }, Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * Prototype .appbar: title on the page background (no green header bar),
 * labelled back button, language segment on the right.
 * Caller is responsible for status-bar insets (applied once in MainActivity).
 */
@Composable
fun TopBar(vm: AppVm, title: String, subtitle: String = "", showGreeting: Boolean = false,
           iconOnlyBack: Boolean = false, showDemoChip: Boolean = true,
           onBack: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            // Sub-screens (onBack != null): arrow-icon-only back, no Demo chip.
            // Demo chip lives on the 5 main tabs only.
            val isSubScreen = onBack != null
            if (onBack != null) {
                Row(
                    Modifier.height(48.dp).widthIn(min = 48.dp)
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
                        .border(1.dp, C.Line, RoundedCornerShape(10.dp))
                        .clickable { onBack() }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Ic.ChevL, vm.s.back, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurface)
                }
            }
            Column(Modifier.weight(1f)) {
                if (showGreeting) Text(vm.s.greeting, fontSize = 11.sp, lineHeight = 15.sp,
                    fontWeight = FontWeight.Bold, color = C.GreenBright)
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                    if (showDemoChip && !isSubScreen) DemoChip(vm)
                }
                if (subtitle.isNotBlank()) Text(subtitle, fontSize = 13.5.sp, lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold, color = C.Muted, maxLines = 2)
            }
            LangSegment(vm)
        }
        Spacer(Modifier.height(10.dp))
        if (vm.readOnly) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp)
                    .background(C.AmberBg, RoundedCornerShape(10.dp))
                    .border(1.dp, C.AmberBorder, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Ic.Alert, null, Modifier.size(16.dp), tint = C.Amber)
                Text("${vm.year} • ${vm.s.archiveNote}", fontSize = 13.5.sp, lineHeight = 18.sp,
                    fontWeight = FontWeight.Bold, color = C.Amber)
            }
            Spacer(Modifier.height(12.dp))
        }
        if (vm.announcement.isNotBlank()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp)
                    .background(C.GreenSoft, RoundedCornerShape(10.dp))
                    .border(1.dp, C.GreenBorder, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Ic.Mega, null, Modifier.size(16.dp), tint = C.Deep)
                Text(vm.announcement, fontSize = 14.sp, lineHeight = 19.sp,
                    fontWeight = FontWeight.Bold, color = C.Deep)
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** Prototype .segment language toggle: English | ગુજરાતી */
@Composable
fun LangSegment(vm: AppVm) {
    Row(
        Modifier.background(C.GreyBg, RoundedCornerShape(10.dp)).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        listOf(false to "EN", true to "ગુ").forEach { (gu, label) ->
            val on = vm.gu == gu
            val bg by animateColorAsState(if (on) C.Deep else Color.Transparent, tween(150), label = "lang")
            val fg by animateColorAsState(if (on) Color.White else C.Muted, tween(150), label = "langFg")
            Box(
                Modifier.height(40.dp).background(bg, RoundedCornerShape(8.dp))
                    .clickable { vm.gu = gu; vm.saveSettings() }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = fg)
            }
        }
    }
}

@Composable
fun TeacherCharacter(modifier: Modifier = Modifier, art: Int = R.drawable.teacher_character) {
    // Fit (never Crop): characters are never cut off, whatever box the caller gives.
    Image(
        painterResource(art), contentDescription = null,
        modifier = modifier, contentScale = ContentScale.Fit, alignment = Alignment.Center
    )
}

/** Prototype .empty-state card with the real character illustration. */
@Composable
fun EmptyState(title: String, sub: String, actionLabel: String? = null,
               art: Int = R.drawable.empty_welcome, onAction: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp)
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
            .border(1.dp, C.Line, RoundedCornerShape(12.dp))
            .clip(RoundedCornerShape(12.dp)),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Art assets have transparent backgrounds now: no mint box / square
        // patch — illustration sits directly on the card (light + dark).
        val animOff = rememberAnimationsOff()
        var artShown by remember { mutableStateOf(animOff) }
        LaunchedEffect(Unit) { artShown = true }
        val artAlpha by animateFloatAsState(
            if (artShown) 1f else 0f, tween(250, easing = EaseOut), label = "emptyArt")
        // Soft static oval ground shadow + 16dp below the art, so the
        // illustration never ends in a hard straight cut edge.
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.padding(bottom = 10.dp).width(190.dp).height(16.dp)
                .background(C.Ink.copy(alpha = 0.10f), RoundedCornerShape(50)))
            TeacherCharacter(
                Modifier.fillMaxWidth().height(200.dp)
                    .padding(top = 10.dp, bottom = 16.dp)
                    .graphicsLayer { alpha = if (animOff) 1f else artAlpha }, art)
        }
        Column(
            Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(title, fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(6.dp))
            // Narrower measure + 2-line cap: balanced wrap, no orphan word.
            Text(sub, fontSize = 14.sp, lineHeight = 22.sp, color = C.Muted,
                textAlign = TextAlign.Center, maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 14.dp))
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(16.dp))
                PrimaryButton(actionLabel, onAction, Modifier.fillMaxWidth(), icon = Ic.Plus)
            }
        }
    }
    Spacer(Modifier.height(16.dp))
}

/** Lightweight press feedback: graphicsLayer scale only (GPU), 100ms tween. */
@Composable
fun Modifier.pressScale(source: MutableInteractionSource): Modifier {
    if (rememberAnimationsOff()) return this
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(
        if (pressed) 0.97f else 1f, tween(100, easing = EaseOut), label = "press")
    return this.graphicsLayer { scaleX = s; scaleY = s }
}

/** Staggered fade + 8dp rise on entry: 200ms, delay index*40ms (cap 8), EaseOut. */
@Composable
fun RiseIn(index: Int = 0, content: @Composable () -> Unit) {
    if (rememberAnimationsOff()) { content(); return }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay((index.coerceIn(0, 8) * 40).toLong()); shown = true }
    val risePx = with(LocalDensity.current) { 8.dp.toPx() }
    val a by animateFloatAsState(
        if (shown) 1f else 0f, tween(200, easing = EaseOut), label = "riseA")
    val y by animateFloatAsState(
        if (shown) 0f else risePx, tween(200, easing = EaseOut), label = "riseY")
    Box(Modifier.graphicsLayer { alpha = a; translationY = y }) { content() }
}

/** Quick count-up for dashboard numbers (500ms, once on entry / value change). */
@Composable
fun CountUpMoney(value: Int, fontSize: Int = 32, color: Color = C.Red) {
    val animOff = rememberAnimationsOff()
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val v by animateIntAsState(if (entered) value else 0,
        tween(500, easing = EaseOut), label = "countUp")
    Text(money(if (animOff) value else v), fontSize = fontSize.sp, lineHeight = (fontSize + 5).sp,
        fontWeight = FontWeight.Bold, color = color, maxLines = 1)
}

/** Numbered step heading so flows (Collect Fee) are instantly obvious. */
@Composable
fun StepHead(number: Int, title: String) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(28.dp).background(C.Deep, CircleShape),
            contentAlignment = Alignment.Center) {
            Text(number.toString(), color = Color.White, fontSize = 14.sp,
                fontWeight = FontWeight.Bold)
        }
        Text(title, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground)
    }
}

/** Status colour legend: small dots + labels (Paid green, Pending amber, Partial blue, Overdue red). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StatusLegend(vm: AppVm) {
    val items = listOf(
        vm.s.paid to C.GreenBright, vm.s.pending to C.Amber,
        vm.s.partial to C.Blue, vm.s.overdue to C.Red
    )
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically) {
        Text(vm.s.colourMeaning + ":", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = C.Muted)
        items.forEach { (label, dot) ->
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(8.dp).background(dot, CircleShape))
                Text(label, fontSize = 11.sp, lineHeight = 15.sp,
                    fontWeight = FontWeight.SemiBold, color = C.Muted, maxLines = 1)
            }
        }
    }
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
                  enabled: Boolean = true, icon: ImageVector? = null) {
    val src = remember { MutableInteractionSource() }
    Button(onClick = onClick, enabled = enabled, interactionSource = src,
        modifier = modifier.heightIn(min = 50.dp).pressScale(src),
        shape = RoundedCornerShape(11.dp), elevation = ButtonDefaults.buttonElevation(0.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        colors = ButtonDefaults.buttonColors(containerColor = C.Deep, contentColor = Color.White,
            disabledContainerColor = C.GreyBg, disabledContentColor = C.Muted)) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
        }
        Text(text, fontSize = 14.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun MarigoldButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
                   icon: ImageVector? = null) {
    val src = remember { MutableInteractionSource() }
    Button(onClick = onClick, interactionSource = src,
        modifier = modifier.heightIn(min = 50.dp).pressScale(src),
        shape = RoundedCornerShape(11.dp), elevation = ButtonDefaults.buttonElevation(0.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        colors = ButtonDefaults.buttonColors(containerColor = C.Marigold, contentColor = C.MarigoldInk)) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
        }
        Text(text, fontSize = 14.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun OutlineBtn(text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
               icon: ImageVector? = null, enabled: Boolean = true) {
    val src = remember { MutableInteractionSource() }
    OutlinedButton(onClick = onClick, enabled = enabled, interactionSource = src,
        modifier = modifier.heightIn(min = 50.dp).pressScale(src),
        shape = RoundedCornerShape(11.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, C.Line),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            disabledContainerColor = C.GreyBg, disabledContentColor = C.Muted)) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(18.dp), tint = C.Green); Spacer(Modifier.width(8.dp))
        }
        Text(text, fontSize = 14.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}


/** Example placeholder for every field, in the label's own language (EN/GU). */
fun autoHint(label: String): String {
    val gu = label.any { it in '\u0A80'..'\u0AFF' }
    fun e(en: String, g: String) = if (gu) g else en
    return when {
        label.contains("UPI") -> e("e.g. name@okhdfcbank", "દા.ત. name@okhdfcbank")
        label.contains("UTR") -> e("12-digit UTR number", "12-અંકનો UTR નંબર")
        label.contains("URL") -> "https://your-server.vercel.app"
        label.contains("CSV") -> "name,std,fee,phone"
        label.contains("Email") || label.contains("ઇમેઇલ") ->
            if (label.contains("Phone") || label.contains("ફોન"))
                e("Email or mobile number", "ઇમેઇલ અથવા મોબાઇલ નંબર")
            else e("Your email address", "તમારું ઇમેઇલ સરનામું")
        label.contains("Password") || label.contains("પાસવર્ડ") ->
            e("Enter your password", "તમારો પાસવર્ડ લખો")
        label.contains("Phone") || label.contains("ફોન") ->
            e("Parent mobile number", "વાલીનો મોબાઇલ નંબર")
        label.contains("Search") || label.contains("શોધો") ->
            e("Name or phone number", "નામ કે ફોન નંબર")
        label.contains("Student Name") || label.contains("વિદ્યાર્થીનું નામ") ->
            e("e.g. Aarav Patel", "દા.ત. Aarav Patel")
        label.contains("Full Name") || label.contains("પૂરું નામ") ->
            e("e.g. Meera Patel", "દા.ત. Meera Patel")
        label.contains("Holder") || label.contains("ખાતાધારક") ->
            e("e.g. Meera Patel", "દા.ત. Meera Patel")
        label.contains("Joining") || label.contains("જોડાયાની") -> "2026-06-15"
        label.contains("Batch") || label.contains("બેચ") ->
            e("e.g. 4:00 – 5:00 PM", "દા.ત. સાંજે 4:00 – 5:00")
        label.contains("Due Day") || label.contains("ફીની તારીખ") ->
            e("e.g. 10", "દા.ત. 10")
        label.contains("Discount") || label.contains("ડિસ્કાઉન્ટ") ->
            e("e.g. 100 (leave 0 if none)", "દા.ત. 100 (ન હોય તો 0)")
        label.contains("Old Pending") || label.contains("જૂની બાકી") ->
            e("e.g. 1600 (leave 0 if none)", "દા.ત. 1600 (ન હોય તો 0)")
        label.contains("Suggested") || label.contains("સૂચવેલી") ->
            e("e.g. 800", "દા.ત. 800")
        label.contains("Fee Amount") || label.contains("ફીની રકમ") ->
            e("e.g. 800", "દા.ત. 800")
        label.contains("Amount") || label.contains("રકમ") ->
            e("e.g. 800", "દા.ત. 800")
        label.contains("Announcement") || label.contains("જાહેરાત") ->
            e("e.g. Tomorrow is a holiday", "દા.ત. કાલે રજા છે")
        label.contains("Std") || label.contains("ધોરણ") ->
            e("e.g. 5", "દા.ત. 5")
        else -> e("Type here", "અહીં લખો")
    }
}

/** Prototype .field: bold label above a white 50dp input with leading line icon. */
@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier,
          number: Boolean = false, password: Boolean = false, phone: Boolean = false,
          icon: ImageVector? = null, singleLine: Boolean = true, placeholder: String = "",
          error: String = "") {
    var showPw by remember { mutableStateOf(false) }
    Column(modifier) {
        Text(label, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = value, onValueChange = onChange,
            placeholder = { Text(placeholder.ifBlank { autoHint(label) },
                color = C.Muted.copy(alpha = 0.75f), fontSize = 14.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
            singleLine = singleLine && !label.contains("CSV"),
            leadingIcon = icon?.let { { Icon(it, null, Modifier.size(18.dp), tint = C.Muted) } },
            trailingIcon = if (password) {
                {
                    IconButton(onClick = { showPw = !showPw }) {
                        Icon(Ic.Eye, null, Modifier.size(19.dp),
                            tint = if (showPw) C.Green else C.Muted)
                    }
                }
            } else null,
            visualTransformation = if (password && !showPw) PasswordVisualTransformation()
                else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = when {
                number -> KeyboardType.Number; phone -> KeyboardType.Phone
                password -> KeyboardType.Password; else -> KeyboardType.Text
            }),
            isError = error.isNotBlank(),
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = if (error.isNotBlank()) C.Red else C.Green,
                unfocusedBorderColor = if (error.isNotBlank()) C.Red else C.Line,
                errorBorderColor = C.Red,
                focusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                cursorColor = C.Green,
                focusedTextColor = MaterialTheme.colorScheme.onSurface,
                unfocusedTextColor = MaterialTheme.colorScheme.onSurface)
        )
        if (error.isNotBlank()) Text(error, color = C.Red, fontSize = 12.5.sp,
            lineHeight = 17.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 4.dp))
    }
}

/** Prototype .chip: white bordered, deep-green when on. */
@Composable
fun Chip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val bg by animateColorAsState(if (selected) C.Deep else MaterialTheme.colorScheme.surface, tween(180), label = "chip")
    Box(
        modifier.heightIn(min = 48.dp)
            .background(bg, RoundedCornerShape(9.dp))
            .border(1.dp, if (selected) C.Deep else C.Line, RoundedCornerShape(9.dp))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (selected) Color.White else C.Muted, fontSize = 13.sp,
            lineHeight = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
}

/** Prototype .pill status colours. */
@Composable
fun StatusChip(vm: AppVm, status: String, overdueDays: Long = 0) {
    val (label, bg, fg) = when (status) {
        "paid" -> Triple(vm.s.paid, C.GreenBg, C.GreenBright)
        "overdue", "partial_overdue" -> Triple(
            if (overdueDays > 0)
                "$overdueDays ${if (overdueDays == 1L) vm.s.dayOverdue else vm.s.daysOverdue}"
            else vm.s.overdue,
            C.RedSolid, Color.White)
        "partial" -> Triple(vm.s.partial, C.BlueBg, C.Blue)
        "advance" -> Triple(vm.s.advance, C.TealBg, C.Teal)
        "upcoming" -> Triple(vm.s.upcoming, C.GreyBg, C.Muted)
        else -> Triple(vm.s.pending, C.AmberBg, C.Amber)
    }
    Box(Modifier.background(bg, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp)) {
        Text(label, color = fg, fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold,
            maxLines = 1)
    }
}

/** Prototype .card: white, 1dp line border, radius 12, padding 16, flat. */
@Composable
fun CardBox(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
            .border(1.dp, C.Line, RoundedCornerShape(12.dp))
            .padding(16.dp),
        content = content
    )
}

/** Prototype .menu-ic: soft green rounded square with line icon. */
@Composable
fun IconBadge(icon: ImageVector, tint: Color = C.Green, bg: Color = C.GreenSoft,
              size: Int = 38, iconSize: Int = 19) {
    Box(
        Modifier.size(size.dp).background(bg, RoundedCornerShape(9.dp)),
        contentAlignment = Alignment.Center
    ) { Icon(icon, null, Modifier.size(iconSize.dp), tint = tint) }
}

/** Prototype .menu-row inside a card. */
@Composable
fun MenuRow(icon: ImageVector, title: String, sub: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { onClick() }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        IconBadge(icon)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface)
            if (sub.isNotBlank()) Text(sub, fontSize = 13.sp, lineHeight = 18.sp, color = C.Muted)
        }
        Icon(Ic.ChevR, null, Modifier.size(18.dp), tint = C.Muted)
    }
}

/** Prototype .section-head */
@Composable
fun SectionHead(title: String, action: String? = null, onAction: (() -> Unit)? = null,
                icon: ImageVector? = null) {
    Row(
        Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = C.Green)
        Text(title, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) {
            Text(action, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = C.Green,
                modifier = Modifier.clickable { onAction() }.padding(horizontal = 8.dp, vertical = 14.dp))
        }
    }
}

/** Animated success check: 400ms scale-in + one light haptic. */
@Composable
fun AnimatedSuccessCheck() {
    val animOff = rememberAnimationsOff()
    val haptic = LocalHapticFeedback.current
    var shown by remember { mutableStateOf(animOff) }
    LaunchedEffect(Unit) {
        shown = true
        if (!animOff) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    val scale by animateFloatAsState(
        if (shown) 1f else 0.4f,
        tween(400, easing = EaseOut),
        label = "successScale")
    Box(
        Modifier.size(78.dp).scale(scale).background(C.GreenBg, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(Ic.Check, null, Modifier.size(38.dp), tint = C.GreenBright)
    }
}

/** Inline saved/ok message with vector check (never emoji). */
@Composable
fun OkText(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Ic.CheckCircle, null, Modifier.size(18.dp), tint = C.GreenBright)
        Text(text, color = C.Green, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}

@Composable
fun WarnText(text: String) {
    Row(
        Modifier.fillMaxWidth().background(C.AmberBg, RoundedCornerShape(10.dp))
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Ic.Alert, null, Modifier.size(17.dp).padding(top = 1.dp), tint = C.Amber)
        Text(text, color = C.Amber, fontSize = 14.sp, lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold)
    }
}

fun studentStatus(vm: AppVm, st: Student): String {
    val rows = dueRows(vm.rowsOf(st))
    if (rows.isEmpty() || rows.all { it.pending == 0 }) return "paid"
    if (rows.any { it.status() == "overdue" || it.status() == "partial_overdue" }) return "overdue"
    if (rows.any { it.paid > 0 && it.pending > 0 }) return "partial"
    return "pending"
}

fun openWhatsApp(ctx: android.content.Context, phone: String, msg: String) {
    val num = phone.filter { it.isDigit() }.let { if (it.length == 10) "91$it" else it }
    val url = "https://wa.me/$num?text=" + Uri.encode(msg)
    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) { }
}

fun shareText(ctx: android.content.Context, text: String) {
    val i = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text)
    }
    try { ctx.startActivity(Intent.createChooser(i, "Share")) } catch (e: Exception) { }
}

/** UPI amount, always exactly 2 decimals (500 -> "500.00", never "500"
 *  and never integer-truncated). Locale.US so the dot is never a comma. */
fun formatUpiAmount(amount: Int): String =
    String.format(java.util.Locale.US, "%.2f", amount.toDouble())

/** upi://pay link. amount=null -> no am= (general card: payer types the
 *  amount). amount>0 -> am=<exact 2dp> locked in the payer's UPI app. */
fun upiLink(upiId: String, name: String, amount: Int?, note: String): String {
    val sb = StringBuilder("upi://pay?pa=").append(upiId.trim())
        .append("&pn=").append(Uri.encode(name.ifBlank { "Your Tuition Classes" }))
    if (amount != null && amount > 0) sb.append("&am=").append(formatUpiAmount(amount))
    sb.append("&cu=INR")
    if (note.isNotBlank()) sb.append("&tn=").append(Uri.encode(note))
    return sb.toString()
}


/** Switch whose off state still shows a clear border + knob in both themes. */
@Composable
fun AppSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Switch(checked = checked, onCheckedChange = onCheckedChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = C.Deep,
            checkedBorderColor = C.Deep,
            uncheckedThumbColor = if (C.dark) Color(0xFFD7E2D9) else Color(0xFF5F6D64),
            uncheckedTrackColor = if (C.dark) Color(0xFF242E27) else Color(0xFFDDE3DC),
            uncheckedBorderColor = if (C.dark) Color(0xFF8FA695) else Color(0xFF5F6D64)))
}
