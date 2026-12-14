package com.tuitionpay.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object AppLockState {
    var backgroundAt: Long = 0L
    var startedOnce: Boolean = false
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Push.handleIntent(intent) // notification tap (cold start)
        enableEdgeToEdge()
        setContent { App() }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Push.handleIntent(intent) // notification tap (already running)
    }
    override fun onStart() {
        super.onStart()
        Push.foreground = true
    }
    override fun onStop() {
        super.onStop()
        Push.foreground = false
        AppLockState.backgroundAt = System.currentTimeMillis()
    }
}

@Composable
fun App() {
    val ctx = LocalContext.current
    val vm = remember { AppVm(ctx).apply { init() } }
    val nav = remember { Nav() }
    // Respect system "remove animations": ANIMATOR_DURATION_SCALE == 0.
    val reduceMotion = remember {
        Settings.Global.getFloat(ctx.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    // Language crossfade WITHOUT Crossfade(): Crossfade would recompose the
    // whole screen tree and reset screen-local state (typed amount, scroll,
    // unsaved settings fields). Instead dip content alpha 150ms total
    // (75ms out + 75ms in) keyed by vm.gu; state/nav untouched.
    val langAlpha = remember { Animatable(1f) }
    var firstLang by remember { mutableStateOf(true) }
    LaunchedEffect(vm.gu) {
        if (firstLang) { firstLang = false; return@LaunchedEffect }
        if (!reduceMotion) {
            langAlpha.animateTo(0.35f, tween(75, easing = LinearOutSlowInEasing))
            langAlpha.animateTo(1f, tween(75, easing = LinearOutSlowInEasing))
        }
    }
    rememberOnline(vm)
    // App lock: cold start + resume after 60s in background.
    val lifecycleOwner = ctx as ComponentActivity
    var sessionStart by remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) {
        // Launch: local app-config applies immediately; server config is
        // fetched when a server URL is configured (fails silently offline).
        vm.fetchAppConfig()
        if (vm.loggedIn) vm.logActivity("app_open")
        vm.syncNow()
    }
    // Push: Android 13+ permission (once per process, only when logged in)
    // + FCM token registration on app start and on login. Both are no-ops
    // until google-services.json is added (see Push.kt).
    val notifPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(vm.loggedIn) {
        if (vm.loggedIn && !vm.demoMode) {
            if (Build.VERSION.SDK_INT >= 33 && !Push.permissionAsked &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED) {
                Push.permissionAsked = true
                try { notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
                catch (_: Exception) { }
            }
            Push.registerIfPossible(ctx, vm)
        }
    }
    // Notification-tap deep link: wait until logged in and past splash/auth.
    LaunchedEffect(Push.pendingRoute, vm.loggedIn, nav.screen) {
        val route = Push.pendingRoute
        if (route.isNotBlank() && vm.loggedIn &&
            nav.screen !in setOf("splash", "login", "signup", "forgot")) {
            Push.pendingRoute = ""
            nav.go(Push.destination(route, vm.isAdmin))
        }
    }
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_START) {
                if (AppLockState.startedOnce && sessionStart == 0L && vm.loggedIn)
                    vm.logActivity("app_open")
                // Foreground: retry the offline queue.
                if (AppLockState.startedOnce) vm.syncNow()
                sessionStart = System.currentTimeMillis()
                val away = System.currentTimeMillis() - AppLockState.backgroundAt
                if (vm.pinEnabled && vm.loggedIn &&
                    (!AppLockState.startedOnce || away > 60_000)) vm.locked = true
                AppLockState.startedOnce = true
            }
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                // Next open after a PIN force-reset must ask for a new PIN.
                vm.pinResetJustNow = false
                if (vm.loggedIn && sessionStart > 0L) {
                    val secs = (System.currentTimeMillis() - sessionStart) / 1000
                    vm.logActivity("app_close", durationSec = secs)
                    sessionStart = 0L
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    C.dark = vm.dark
    val colors = if (vm.dark) darkColorScheme(
        primary = C.Green, background = C.Bg, surface = C.Card,
        surfaceVariant = C.GreyBg, outline = C.Line,
        onBackground = C.Ink, onSurface = C.Ink, onSurfaceVariant = C.Muted
    ) else lightColorScheme(
        primary = C.Green, background = C.Bg, surface = C.Card,
        surfaceVariant = C.GreyBg, outline = C.Line,
        onBackground = C.Ink, onSurface = C.Ink, onSurfaceVariant = C.Muted
    )
    var showExit by remember { mutableStateOf(false) }
    // System back (gesture + 3-button): walk the nav stack; only Home/Login
    // reaches here with false, and then we ask instead of exiting instantly.
    // Dialogs register their own back handling later, so they close first.
    BackHandler(enabled = nav.screen != "splash") {
        val gated = nav.screen !in setOf("login", "signup", "forgot") &&
            ((forceUpdateRequired(vm) && !vm.isAdmin) || maintenanceActive(vm))
        if (!gated && !nav.back()) showExit = true
    }
    if (showExit) {
        AlertDialog(
            onDismissRequest = { showExit = false },
            title = { Text(vm.s.exitTitle, fontWeight = FontWeight.Bold) },
            text = { Text(vm.s.exitSub) },
            confirmButton = {
                TextButton(onClick = { (ctx as? Activity)?.finish() }) {
                    Text(vm.s.exitYes, fontWeight = FontWeight.Bold, color = C.Red)
                }
            },
            dismissButton = {
                TextButton(onClick = { showExit = false }) {
                    Text(vm.s.stay, fontWeight = FontWeight.Bold)
                }
            }
        )
    }
    val typography = Typography().let { base ->
        Typography(
            displayLarge = base.displayLarge.copy(fontFamily = AppFontFamily),
            displayMedium = base.displayMedium.copy(fontFamily = AppFontFamily),
            displaySmall = base.displaySmall.copy(fontFamily = AppFontFamily),
            headlineLarge = base.headlineLarge.copy(fontFamily = AppFontFamily),
            headlineMedium = base.headlineMedium.copy(fontFamily = AppFontFamily),
            headlineSmall = base.headlineSmall.copy(fontFamily = AppFontFamily),
            titleLarge = base.titleLarge.copy(fontFamily = AppFontFamily),
            titleMedium = base.titleMedium.copy(fontFamily = AppFontFamily),
            titleSmall = base.titleSmall.copy(fontFamily = AppFontFamily),
            bodyLarge = base.bodyLarge.copy(fontFamily = AppFontFamily),
            bodyMedium = base.bodyMedium.copy(fontFamily = AppFontFamily),
            bodySmall = base.bodySmall.copy(fontFamily = AppFontFamily),
            labelLarge = base.labelLarge.copy(fontFamily = AppFontFamily),
            labelMedium = base.labelMedium.copy(fontFamily = AppFontFamily),
            labelSmall = base.labelSmall.copy(fontFamily = AppFontFamily)
        )
    }
    MaterialTheme(colorScheme = colors, typography = typography) {
        CompositionLocalProvider(
            LocalTextStyle provides TextStyle(fontFamily = AppFontFamily)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            // Status-bar + navigation-bar + keyboard insets applied ONCE here,
            // so no screen header can ever slide under the phone status bar.
            // Splash: status bar same green as splash background.
            val isSplash = nav.screen == "splash"
            SideEffect {
                val window = (ctx as Activity).window
                window.statusBarColor = if (isSplash) C.GreenDark.toArgb()
                    else android.graphics.Color.TRANSPARENT
                WindowCompat.getInsetsController(window, window.decorView)
                    .isAppearanceLightStatusBars = !isSplash && !vm.dark
            }
            Box(
                Modifier.fillMaxSize()
                    .background(if (isSplash) C.GreenDark
                        else MaterialTheme.colorScheme.background)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .imePadding()
            ) {
                Column(Modifier.fillMaxSize()
                    .graphicsLayer { alpha = langAlpha.value }) {
                if (nav.screen != "splash") OfflineBanner(vm)
                if (nav.screen != "splash") PushBannerBar(vm, nav)
                if (nav.screen != "splash") UpdateAvailableBanner(vm)
                Box(Modifier.weight(1f)) {
                when (nav.screen) {
                    "splash" -> SplashScreen(vm, nav)
                    "login" -> AuthScreen(vm, nav, "login")
                    "signup" -> AuthScreen(vm, nav, "signup")
                    "forgot" -> AuthScreen(vm, nav, "forgot")
                    else -> {
                        if (forceUpdateRequired(vm) && !vm.isAdmin) {
                            // Non-dismissible: back button cannot bypass (see below).
                            UpdateGateScreen(vm)
                        } else if (maintenanceActive(vm)) {
                            MaintenanceGateScreen(vm) { vm.fetchAppConfig() }
                        } else {
                            Column(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(1f)) {
                                    // Directional slide+fade so a section change is
                                    // clearly felt; 220ms tween, graphics only.
                                    val order = listOf("home","students","collect","history","more")
                                    fun tabIdx(s: String) = when (s) {
                                        "studentDetail","addStudent" -> 1
                                        "receipt" -> 2
                                        "pending","reports","batches","feeStructure","import",
                                        "settings","admin",
                                        "contactDeveloper","reportProblem","adminTickets",
                                        "adminTicket","adminActivity","adminUser",
                                        "adminNotify","adminAppConfig" -> 4
                                        else -> order.indexOf(s).coerceAtLeast(0)
                                    }
                                    val slidePx = with(LocalDensity.current) { 8.dp.roundToPx() }
                                    AnimatedContent(
                                        targetState = nav.screen,
                                        transitionSpec = {
                                            if (reduceMotion) {
                                                EnterTransition.None togetherWith ExitTransition.None
                                            } else {
                                                val dir = if (tabIdx(targetState) >= tabIdx(initialState)) 1 else -1
                                                (slideInHorizontally(
                                                    tween(200, easing = LinearOutSlowInEasing)
                                                ) { dir * slidePx } +
                                                    fadeIn(tween(200, easing = LinearOutSlowInEasing))) togetherWith
                                                    (slideOutHorizontally(
                                                        tween(200, easing = LinearOutSlowInEasing)
                                                    ) { -dir * slidePx } +
                                                        fadeOut(tween(200, easing = LinearOutSlowInEasing)))
                                            }
                                        },
                                        label = "section"
                                    ) { screen ->
                                    when (screen) {
                                        "home" -> DashboardScreen(vm, nav)
                                        "students" -> StudentsScreen(vm, nav)
                                        "studentDetail" -> StudentDetailScreen(vm, nav)
                                        "addStudent" -> AddStudentScreen(vm, nav)
                                        "collect" -> CollectScreen(vm, nav)
                                        "receipt" -> ReceiptScreen(vm, nav)
                                        "history" -> HistoryScreen(vm, nav)
                                        "pending" -> PendingScreen(vm, nav)
                                        "reports" -> ReportsScreen(vm, nav)
                                        "batches" -> BatchesScreen(vm, nav)
                                        "feeStructure" -> FeeStructureScreen(vm, nav)
                                        "import" -> ImportScreen(vm, nav)
                                        "more" -> MoreScreen(vm, nav)
                                        "settings" -> SettingsScreen(vm, nav)
                                        "admin" -> AdminScreen(vm, nav)
                                        "contactDeveloper" -> ContactDeveloperScreen(vm, nav)
                                        "reportProblem" -> ReportProblemScreen(vm, nav)
                                        "adminTickets" -> AdminTicketsScreen(vm, nav)
                                        "adminTicket" -> AdminTicketDetailScreen(vm, nav)
                                        "adminActivity" -> UserActivityScreen(vm, nav)
                                        "adminUser" -> AdminUserDetailScreen(vm, nav)
                                        "adminNotify" -> SendNotificationScreen(vm, nav)
                                        "adminAppConfig" -> AdminAppConfigScreen(vm, nav)
                                        else -> DashboardScreen(vm, nav)
                                    }
                                    }
                                }
                                BottomNav(vm, nav, reduceMotion)
                            }
                        }
                    }
                }
                }
                }
                if (vm.locked && vm.pinEnabled && vm.loggedIn && nav.screen != "splash") {
                    PinLockScreen(vm) { vm.locked = false }
                }
                if (vm.pinResetPending && !vm.pinResetJustNow && vm.loggedIn &&
                    nav.screen != "splash") {
                    SetNewPinScreen(vm)
                }
            }
        }
        }
    }
}

private data class Tab(val route: String, val label: String)

/** Prototype .bottom-nav: white, top line, selected = soft-green pill + animated icon. */
@Composable
fun BottomNav(vm: AppVm, nav: Nav, reduceMotion: Boolean = false) {
    val tabs = listOf(
        Tab("home", vm.s.home),
        Tab("students", vm.s.students),
        Tab("collect", vm.s.collectFee),
        Tab("history", vm.s.history),
        Tab("more", vm.s.more)
    )
    // Re-tapping the current tab replays its icon animation.
    var replay by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    val active = when (nav.screen) {
        "studentDetail", "addStudent" -> "students"
        "receipt" -> "collect"
        "pending", "reports", "batches", "feeStructure", "import",
        "settings", "admin" -> "more"
        else -> nav.screen
    }
    Column(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .border(width = 0.dp, color = Color.Transparent)
    ) {
        HorizontalDivider(color = C.Line, thickness = 1.dp)
        val activeIdx = tabs.indexOfFirst { it.route == active }.coerceAtLeast(0)
        // No horizontal padding on the container: maxWidth IS the inner width
        // the 5 equal tab slots divide, so pill and tabs share one geometry.
        BoxWithConstraints(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(vertical = 5.dp)
        ) {
            val tabW = maxWidth / tabs.size
            val pillX by animateDpAsState(tabW * activeIdx,
                if (reduceMotion) tween(0) else tween(180, easing = LinearOutSlowInEasing),
                label = "pill")
            // Pill fade: brief alpha dip while it slides (180ms total feel).
            val pillAlpha = remember { Animatable(1f) }
            var firstPill by remember { mutableStateOf(true) }
            LaunchedEffect(activeIdx) {
                if (firstPill) { firstPill = false; return@LaunchedEffect }
                if (!reduceMotion) {
                    pillAlpha.snapTo(0.55f)
                    pillAlpha.animateTo(1f, tween(180, easing = LinearOutSlowInEasing))
                }
            }
            // Sliding active pill: same size in every slot, inset 6dp each side
            // (widened 8dp so labels never touch the pill edge; equal margins
            // incl. first/last tab, still clear of the screen edge).
            Box(Modifier.offset(x = pillX + 6.dp).width(tabW - 12.dp).height(56.dp)
                .graphicsLayer { alpha = pillAlpha.value }
                .background(C.GreenSoft, RoundedCornerShape(12.dp))
                .border(1.dp, C.GreenBorder, RoundedCornerShape(12.dp)))
            Row(Modifier.fillMaxWidth()) {
            tabs.forEach { tab ->
                NavTabItem(
                    tab = tab,
                    selected = active == tab.route,
                    replay = replay[tab.route] ?: 0,
                    reduceMotion = reduceMotion,
                    modifier = Modifier.weight(1f)
                ) {
                    replay = replay + (tab.route to ((replay[tab.route] ?: 0) + 1))
                    nav.go(tab.route)
                }
            }
            }
        }
        }
    }

/**
 * One bottom-nav tab: animated vector icon (see NavIcons.kt) + label.
 * Selected icon is larger and green; press gives a quick squash.
 */
@Composable
private fun NavTabItem(
    tab: Tab,
    selected: Boolean,
    replay: Int,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        if (pressed && !reduceMotion) 0.88f else 1f,
        tween(100, easing = LinearOutSlowInEasing), label = "navPress")
    val iconScale by animateFloatAsState(if (selected) 1.12f else 1f,
        if (reduceMotion) tween(0)
        else tween(220, easing = LinearOutSlowInEasing), label = "navIcon")
    // Inactive: full opacity, a shade darker than C.Muted in light
    // mode so tabs never look disabled.
    val inactive = if (C.dark) C.Muted else Color(0xFF46564C)
    val tint by animateColorAsState(if (selected) C.Green else inactive,
        if (reduceMotion) tween(0)
        else tween(180, easing = LinearOutSlowInEasing), label = "navTint")
    Column(
        modifier.height(56.dp)
            .clickable(interactionSource = interaction, indication = null) { onClick() }
            .padding(horizontal = 4.dp, vertical = 5.dp)
            .graphicsLayer { scaleX = pressScale; scaleY = pressScale },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        AnimatedNavIcon(
            route = tab.route,
            selected = selected,
            replay = replay,
            tint = tint,
            bg = if (selected) C.GreenSoft else MaterialTheme.colorScheme.surface,
            reduceMotion = reduceMotion,
            modifier = Modifier.size(24.dp).graphicsLayer {
                scaleX = iconScale; scaleY = iconScale
            }
        )
        Spacer(Modifier.height(3.dp))
        Text(tab.label, fontSize = 11.5.sp, lineHeight = 14.sp,
            color = tint,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
            textAlign = TextAlign.Center, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}
