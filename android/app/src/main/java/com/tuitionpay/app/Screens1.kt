package com.tuitionpay.app

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
fun SplashScreen(vm: AppVm, nav: Nav) {
    val animOff = rememberAnimationsOff()
    val scale = remember { Animatable(if (animOff) 1f else 0.9f) }
    val logoAlpha = remember { Animatable(if (animOff) 1f else 0f) }
    val progress = remember { Animatable(0.04f) }
    LaunchedEffect(Unit) {
        if (!animOff) {
            launch { scale.animateTo(1f, tween(300, easing = EaseOut)) }
            logoAlpha.animateTo(1f, tween(300, easing = EaseOut))
        }
    }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(if (animOff) 0 else 1700, easing = LinearEasing))
        delay(150)
        nav.reset(if (vm.loggedIn) "home" else "login")
    }
    Column(Modifier.fillMaxSize().background(C.GreenDark)
        .padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(72.dp))
        BrandIcon(92.dp, Modifier.scale(scale.value)
            .graphicsLayer { alpha = logoAlpha.value })
        Spacer(Modifier.height(26.dp))
        Text(vm.s.greeting, color = C.PaleOnGreen, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text("TuitionPay", color = Color.White, fontSize = 30.sp, lineHeight = 36.sp,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Text(vm.s.appName, color = C.PaleOnGreen, fontSize = 15.sp,
            fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
        Spacer(Modifier.weight(1f))
        Box(Modifier.fillMaxWidth().padding(horizontal = 44.dp).height(4.dp)
            .background(Color.White.copy(alpha = 0.22f), RoundedCornerShape(99.dp))) {
            Box(Modifier.fillMaxWidth(progress.value).fillMaxHeight()
                .background(C.Marigold, RoundedCornerShape(99.dp)))
        }
        Spacer(Modifier.height(28.dp))
        Text("v$APP_VERSION_NAME", color = Color(0xFF7FA58C).copy(alpha = 0.45f), fontSize = 10.5.sp)
    }
}

@Composable
fun AuthScreen(vm: AppVm, nav: Nav, mode: String) {
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var identifier by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var info by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var nameErr by remember { mutableStateOf("") }
    var emailErr by remember { mutableStateOf("") }
    var phoneErr by remember { mutableStateOf("") }
    var idErr by remember { mutableStateOf("") }
    var pwErr by remember { mutableStateOf("") }
    var retryAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val scope = rememberCoroutineScope()

    fun finishLogin(n: String, claimedRole: String, demo: Boolean, email: String = "",
                    phone: String = "") {
        if (demo != vm.demoMode) { vm.demoMode = demo; vm.loadData() }
        vm.userName = n; vm.userEmail = email.trim()
        // Single admin: real mode role comes only from the admin email.
        vm.userRole = vm.roleFor(vm.userEmail, claimedRole)
        vm.loggedIn = true
        vm.touchKnownUser(vm.userEmail, n, phone, vm.userRole, true)
        vm.saveSettings(); vm.saveData()
        vm.logActivity("login")
        vm.syncNow()
        nav.reset("home")
    }

    fun doSignup() {
        nameErr = if (name.trim().length < 2) vm.s.nameRequired else ""
        emailErr = if (!isValidEmail(email)) vm.s.invalidEmail else ""
        phoneErr = if (!isValidPhone(phone)) vm.s.invalidPhone else ""
        pwErr = if (password.length < 6) vm.s.passwordTooShort else ""
        if (listOf(nameErr, emailErr, phoneErr, pwErr).any { it.isNotBlank() }) return
        // No role chooser: Teacher, unless this is the one admin email.
        val role = if (email.trim().equals(ADMIN_EMAIL, true)) "admin" else "teacher"
        if (vm.serverUrl.isNotBlank()) {
            busy = true; error = ""
            scope.launch {
                try {
                    val r = withContext(Dispatchers.IO) {
                        Api.signup(vm.serverUrl, name.trim(), email.trim(), phone.trim(), password) }
                    vm.serverToken = r.optString("token")
                    val u = r.optJSONObject("user")
                    finishLogin(u?.optString("name")?.ifBlank { name.trim() } ?: name.trim(),
                        u?.optString("role") ?: role, false,
                        u?.optString("email")?.ifBlank { email.trim() } ?: email.trim(), phone.trim())
                } catch (e: Exception) {
                    error = friendlyApiError(vm, e); retryAction = { doSignup() }
                }
                busy = false
            }
        } else {
            if (vm.users.none { it.optString("email").equals(email.trim(), true) }) {
                vm.users.add(org.json.JSONObject().put("name", name.trim())
                    .put("email", email.trim()).put("phone", phone.trim()).put("role", role))
            }
            vm.saveData(); finishLogin(name.trim(), role, false, email.trim(), phone.trim())
        }
    }

    fun doForgot() {
        emailErr = if (!isValidEmail(email)) vm.s.invalidEmail else ""
        if (emailErr.isNotBlank()) return
        if (vm.serverUrl.isNotBlank()) {
            busy = true; error = ""
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { Api.forgot(vm.serverUrl, email.trim()) }
                    // Never show any reset token in the UI.
                    info = vm.s.resetLinkSent.format(email.trim())
                } catch (e: Exception) {
                    error = friendlyApiError(vm, e); retryAction = { doForgot() }
                }
                busy = false
            }
        } else info = vm.s.serverNotSetAskAdmin
    }

    fun doLogin() {
        val id = identifier.trim()
        idErr = if (isValidEmail(id) || isValidPhone(id)) "" else vm.s.invalidIdentifier
        pwErr = if (password.isBlank()) vm.s.passwordTooShort else ""
        if (idErr.isNotBlank() || pwErr.isNotBlank()) return
        if (vm.serverUrl.isNotBlank()) {
            busy = true; error = ""
            scope.launch {
                try {
                    val r = withContext(Dispatchers.IO) {
                        Api.login(vm.serverUrl, id, password) }
                    vm.serverToken = r.optString("token")
                    val u = r.optJSONObject("user")
                    finishLogin(u?.optString("name")?.ifBlank { id } ?: id,
                        u?.optString("role") ?: "teacher", false,
                        u?.optString("email")?.ifBlank { if (isValidEmail(id)) id else "" }
                            ?: if (isValidEmail(id)) id else "",
                        u?.optString("phone") ?: "")
                } catch (e: ApiServerException) {
                    // Wrong credentials vs server down: 401/403 = invalid login.
                    if (e.code == 401 || e.code == 403) { error = vm.s.invalidLogin; retryAction = null }
                    else { error = friendlyApiError(vm, e); retryAction = { doLogin() } }
                } catch (e: Exception) {
                    error = friendlyApiError(vm, e); retryAction = { doLogin() }
                }
                busy = false
            }
        } else {
            val u = vm.users.firstOrNull {
                it.optString("email").equals(id, true) || it.optString("phone") == id }
            if (u != null) finishLogin(u.optString("name"), u.optString("role", "teacher"),
                false, u.optString("email"), u.optString("phone"))
            else error = vm.s.invalidLogin
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(vm, when (mode) { "signup" -> vm.s.signup; "forgot" -> vm.s.forgotPassword; else -> vm.s.login })
        LazyColumn(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { Spacer(Modifier.height(28.dp)) }
            item {
                Column(Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    BrandIcon(76.dp)
                    Spacer(Modifier.height(16.dp))
                    Text("TuitionPay", fontSize = 26.sp, lineHeight = 32.sp,
                        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Text(vm.s.appName, color = C.Muted, fontSize = 14.sp,
                        fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
                    Text(vm.s.greeting, color = C.Muted, fontSize = 14.sp,
                        fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
                }
            }
            if (error.isNotBlank()) item {
                if (retryAction != null) FriendlyErrorRetry(vm, error) {
                    val a = retryAction; retryAction = null; a?.invoke()
                } else WarnText(error)
            }
            if (info.isNotBlank()) item { OkText(info) }
            when (mode) {
                "signup" -> {
                    item { Field(vm.s.name, name, { name = it; nameErr = "" },
                        icon = Ic.Users, error = nameErr) }
                    item { Field(vm.s.email, email, { email = it; emailErr = "" },
                        icon = Ic.Mail, error = emailErr) }
                    item { Field(vm.s.phone, phone, { phone = it; phoneErr = "" },
                        phone = true, icon = Ic.Phone, error = phoneErr) }
                    item { Field(vm.s.password, password, { password = it; pwErr = "" },
                        password = true, icon = Ic.Lock, error = pwErr) }
                    item {
                        PrimaryButton(vm.s.createAccount, { doSignup() },
                            Modifier.fillMaxWidth(), enabled = !busy)
                    }
                    item { TextButton(onClick = { nav.go("login") },
                        modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(vm.s.login, color = C.Green, fontSize = 14.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1) } }
                }
                "forgot" -> {
                    item { Field(vm.s.email, email, { email = it; emailErr = "" },
                        icon = Ic.Mail, error = emailErr) }
                    item {
                        PrimaryButton(vm.s.resetPassword, { doForgot() },
                            Modifier.fillMaxWidth(), enabled = !busy)
                    }
                    item { TextButton(onClick = { nav.back() },
                        modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(vm.s.back, color = C.Green, fontSize = 14.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1) } }
                }
                else -> {
                    item { Field(vm.s.emailOrPhone, identifier,
                        { identifier = it; idErr = "" }, icon = Ic.Mail, error = idErr) }
                    item { Field(vm.s.password, password, { password = it; pwErr = "" },
                        password = true, icon = Ic.Lock, error = pwErr) }
                    item {
                        PrimaryButton(vm.s.login, { doLogin() },
                            Modifier.fillMaxWidth(), enabled = !busy)
                    }
                    item {
                        Row(Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { nav.go("signup") },
                                modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(vm.s.createAccount, color = C.Green, fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                            TextButton(onClick = { nav.go("forgot") },
                                modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(vm.s.forgotPassword, color = C.Green, fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                        }
                    }
                    if (!BuildConfig.PRODUCTION) item {
                        Column(Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            TextButton(onClick = {
                                finishLogin("Demo Admin", "admin", true, "admin@demo.in")
                            }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Icon(Ic.Star, null, Modifier.size(17.dp), tint = C.Amber)
                                Spacer(Modifier.width(7.dp))
                                Text(vm.s.tryDemo, color = C.Amber, fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                            Text(vm.s.demoData, fontSize = 12.5.sp, lineHeight = 17.sp,
                                color = C.Muted, textAlign = TextAlign.Center)
                        }
                    }
                    item { Spacer(Modifier.height(36.dp)) }
                }
            }
        }
    }
}

@Composable
fun YearSelector(vm: AppVm, selectedYear: String = vm.year,
                 horizontalPadding: Int = 18,
                 onYearChange: ((String) -> Unit)? = null) {
    // Compact dropdown pill: calendar + selected year + chevron.
    var expanded by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = horizontalPadding.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box {
            Row(
                Modifier.height(48.dp)
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(99.dp))
                    .border(1.dp, C.Line, RoundedCornerShape(99.dp))
                    .clickable { expanded = true }
                    .padding(horizontal = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Icon(Ic.Calendar, null, Modifier.size(17.dp), tint = C.Green)
                Text(vm.s.academicYear, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    color = C.Muted, maxLines = 1)
                Text(selectedYear, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Icon(Ic.ChevR, null, Modifier.size(16.dp).rotate(90f), tint = C.Muted)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                YEARS.forEach { y ->
                    DropdownMenuItem(
                        text = { Text(y, fontWeight = if (selectedYear == y) FontWeight.Bold
                            else FontWeight.Normal) },
                        leadingIcon = {
                            if (selectedYear == y) Icon(Ic.Check, null, Modifier.size(17.dp),
                                tint = C.Green)
                            else Spacer(Modifier.size(17.dp))
                        },
                        onClick = { if (onYearChange != null) onYearChange(y) else { vm.year = y; vm.saveSettings(); vm.bump() }; expanded = false }
                    )
                }
            }
        }
        if (onYearChange == null && vm.readOnly) Text(vm.s.archiveNote, fontSize = 11.sp, lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold, color = C.Amber, maxLines = 2,
            modifier = Modifier.weight(1f))
    }
    Spacer(Modifier.height(14.dp))
}

class DashData(val students: List<Student>, val collectedToday: Int, val collectedMonth: Int,
    val onlineToday: Int, val due: Int, val paidDue: Int, val pending: Int,
    val overdueSorted: List<Pair<Student, Int>>)

fun computeDash(vm: AppVm): DashData {
    val students = vm.yearStudents()
    val pays = vm.yearPayments()
    val todayStr = LocalDate.now().toString()
    val monthPrefix = todayStr.take(7)
    var due = 0; var paidDue = 0; var pending = 0
    val pendingList = mutableListOf<Pair<Student, Int>>()
    val overdueDays = HashMap<String, Long>()
    students.forEach { st ->
        val rows = vm.rowsOf(st)
        due += dueTillToday(rows); paidDue += paidAgainstDue(rows)
        val p = pendingTotal(rows); pending += p
        if (p > 0) {
            pendingList.add(st to p)
            overdueDays[st.id] = dueRows(rows).maxOfOrNull { it.overdueDays() } ?: 0
        }
    }
    return DashData(students,
        pays.filter { it.createdAt == todayStr }.sumOf { it.amount },
        pays.filter { it.createdAt.startsWith(monthPrefix) }.sumOf { it.amount },
        pays.filter { it.createdAt == todayStr && it.method != "cash" }.sumOf { it.amount },
        due, paidDue, pending,
        pendingList.sortedByDescending { overdueDays[it.first.id] ?: 0 })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(vm: AppVm, nav: Nav) {
    // Recompute only when data/year changes, not on every recomposition.
    val dash = remember(vm.tick, vm.year, vm.students.size, vm.payments.size) { computeDash(vm) }
    val students = dash.students
    val collectedToday = dash.collectedToday
    val collectedMonth = dash.collectedMonth
    val onlineToday = dash.onlineToday
    val due = dash.due; val paidDue = dash.paidDue; val pending = dash.pending
    val overdueSorted = dash.overdueSorted
    val isZero = students.isEmpty()
    var showFormula by remember { mutableStateOf(false) }
    // v1.4.0 pending-confirmation: banner + dialog on reopen (oldest first)
    var pcDialogId by remember { mutableStateOf("") }
    LaunchedEffect(vm.pendingConfirms.size, vm.locked) {
        if (vm.pendingConfirms.isNotEmpty() && !vm.pendingPromptShown && !vm.locked) {
            vm.pendingPromptShown = true
            pcDialogId = vm.pendingConfirms.minByOrNull { it.createdAt }?.id ?: ""
        }
    }
    val pcDialog = vm.pendingConfirms.firstOrNull { it.id == pcDialogId }
    if (pcDialog != null && !vm.locked) PendingConfirmDialog(vm, pcDialog,
        onDismiss = { pcDialogId = "" },
        onRecorded = { p -> pcDialogId = ""; nav.paymentId = p.id; nav.go("receipt") })
    if (false) {
    val pays = vm.yearPayments()
    val todayStr = LocalDate.now().toString()
    val monthPrefix = todayStr.take(7)
    val collectedToday = pays.filter { it.createdAt == todayStr }.sumOf { it.amount }
    val collectedMonth = pays.filter { it.createdAt.startsWith(monthPrefix) }.sumOf { it.amount }
    val onlineToday = pays.filter { it.createdAt == todayStr && it.method != "cash" }.sumOf { it.amount }
    var due = 0; var paidDue = 0; var pending = 0
    val pendingList = mutableListOf<Pair<Student, Int>>()
    students.forEach { st ->
        val rows = vm.rowsOf(st)
        due += dueTillToday(rows); paidDue += paidAgainstDue(rows)
        val p = pendingTotal(rows); pending += p
        if (p > 0) pendingList.add(st to p)
    }
    val overdueSortedOld = pendingList.sortedByDescending { (st, _) ->
        dueRows(vm.rowsOf(st)).maxOfOrNull { it.overdueDays() } ?: 0 }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(vm, vm.s.home, vm.s.subHome, showGreeting = true)
        if (rememberSectionSkeleton(vm, "home")) { SkeletonScreen(); return@Column }
        PullRefresh(vm, Modifier.weight(1f)) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { YearSelector(vm) }
            if (vm.pendingConfirms.isNotEmpty()) item {
                PendingConfirmBanner(vm,
                    Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) {
                    pcDialogId = it.id }
            }
            if (!vm.demoMode && (vm.serverUrl.isNotBlank() || vm.syncQueue.isNotEmpty())) item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp)
                    .clickable { vm.syncNow() }
                    .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Ic.Refresh, null, Modifier.size(16.dp),
                        tint = if (vm.syncState == "synced") C.Green else C.Amber)
                    Text(vm.syncStatusText(), fontSize = 13.sp, lineHeight = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (vm.syncState == "synced") C.Green else C.Muted,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (vm.serverError.isNotBlank() || (!vm.online && vm.serverUrl.isNotBlank())) item {
                // Friendly message only; raw server/exception text never shown.
                ErrorState(vm, if (vm.serverError == "network" || !vm.online)
                    vm.s.networkError else vm.s.serverErrorFriendly) { vm.refreshData {} }
            }
            item { RiseIn(0) {
                // Home hero card
                Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)
                    .background(C.Deep, RoundedCornerShape(14.dp))
                    .padding(if (isZero) 13.dp else 17.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BrandIcon(if (isZero) 40.dp else 48.dp)
                        Column(Modifier.weight(1f)) {
                            Text("TuitionPay", color = Color.White,
                                fontSize = if (isZero) 17.sp else 19.sp,
                                lineHeight = 23.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            Text(vm.s.appName, color = C.PaleOnGreen, fontSize = 11.sp,
                                lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                    Spacer(Modifier.height(if (isZero) 10.dp else 15.dp))
                    HorizontalDivider(color = Color.White.copy(alpha = 0.22f))
                    Spacer(Modifier.height(if (isZero) 9.dp else 13.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(vm.s.todayOnline, color = C.PaleOnGreen, fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        CountUpMoney(onlineToday, if (isZero) 22 else 27, Color.White)
                    }
                    Spacer(Modifier.height(if (isZero) 10.dp else 14.dp))
                    MarigoldButton(vm.s.collectFee, { nav.go("collect") },
                        Modifier.fillMaxWidth(), icon = Ic.Wallet)
                }
            } }
            item { RiseIn(1) {
                Column(Modifier.padding(horizontal = 18.dp)) {
                    Row(Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Ic.Chart, null, Modifier.size(18.dp), tint = C.Green)
                        Text(if (isZero) vm.s.getStarted else vm.s.feesOverview, fontSize = 15.sp, lineHeight = 20.sp,
                            fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        if (!isZero) IconButton(onClick = { showFormula = true },
                            modifier = Modifier.size(48.dp)) {
                            Icon(Ic.Info, vm.s.formulaTitle, Modifier.size(20.dp), tint = C.Green)
                        }
                    }
                    if (isZero) {
                        // Onboarding: no misleading zero stats until students exist.
                        // Real completion state: batch time lives only on Student
                        // (any year), fee suggestion in vm.feeStructure, student
                        // step from this year's students.
                        val batchDone = vm.defaultBatchTime.isNotBlank() || vm.students.any { it.batchTime.isNotBlank() }
                        val feeDone = vm.feeStructure.values.any { it > 0 }
                        val studentDone = students.isNotEmpty()
                        val stepDone = listOf(batchDone, feeDone, studentDone)
                        val doneCount = stepDone.count { it }
                        val currentStep = stepDone.indexOfFirst { !it }
                        Column(Modifier.fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                            .border(1.dp, C.Line, RoundedCornerShape(12.dp)).padding(17.dp)) {
                            // No title repeat inside the card (heading above
                            // already says Get Started) — progress only.
                            Row(verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Spacer(Modifier.weight(1f))
                                Text(String.format(vm.s.stepsDone, doneCount),
                                    fontSize = 13.sp, lineHeight = 18.sp,
                                    fontWeight = FontWeight.Bold, color = C.Green)
                            }
                            Spacer(Modifier.height(10.dp))
                            val stepPct by animateFloatAsState(
                                doneCount / 3f, tween(500), label = "onboardProgress")
                            Box(Modifier.fillMaxWidth().height(7.dp)
                                .background(C.Line, RoundedCornerShape(99.dp))) {
                                Box(Modifier.fillMaxWidth(stepPct).fillMaxHeight()
                                    .background(C.GreenBright, RoundedCornerShape(99.dp)))
                            }
                            Spacer(Modifier.height(14.dp))
                            listOf(
                                Triple(Ic.Clock, vm.s.onboardStepBatch, "batches"),
                                Triple(Ic.List, vm.s.onboardStepFee, "feeStructure"),
                                Triple(Ic.Users, vm.s.onboardStepStudent, "addStudent")
                            ).forEachIndexed { i, (icon, label, route) ->
                                if (i > 0) Spacer(Modifier.height(8.dp))
                                val done = stepDone[i]
                                val current = i == currentStep
                                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                    .background(
                                        when {
                                            done -> C.GreenBg
                                            current -> C.GreenSoft
                                            else -> MaterialTheme.colorScheme.surface
                                        }, RoundedCornerShape(11.dp))
                                    .border(
                                        if (current) 2.dp else 1.dp,
                                        when {
                                            done -> C.GreenBorder
                                            current -> C.Green
                                            else -> C.Line
                                        }, RoundedCornerShape(11.dp))
                                    .clickable {
                                        if (route == "addStudent") {
                                            nav.presetStd = 0; nav.editStudentId = ""
                                        }
                                        nav.go(route)
                                    }.padding(horizontal = 13.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                                    Box(Modifier.size(28.dp).background(
                                            when {
                                                done -> C.GreenBright
                                                current -> C.Deep
                                                else -> C.GreyBg
                                            }, CircleShape),
                                        contentAlignment = Alignment.Center) {
                                        if (done) Icon(Ic.Check, null,
                                            Modifier.size(16.dp), tint = Color.White)
                                        else Text((i + 1).toString(),
                                            color = if (current) Color.White else C.Muted,
                                            fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    }
                                    Icon(icon, null, Modifier.size(19.dp),
                                        tint = if (done || current) C.Green else C.Muted)
                                    Text(label, fontSize = 14.5.sp, lineHeight = 20.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (done) C.Muted
                                            else MaterialTheme.colorScheme.onSurface,
                                        textDecoration = if (done)
                                            TextDecoration.LineThrough else null,
                                        modifier = Modifier.weight(1f))
                                    Icon(Ic.ChevR, null, Modifier.size(17.dp), tint = C.Muted)
                                }
                            }
                        }
                    } else {
                        Column(Modifier.fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                            .border(1.dp, C.Line, RoundedCornerShape(12.dp)).padding(17.dp)) {
                            Text(vm.s.pendingTotal.uppercase(), fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold, color = C.Muted)
                            CountUpMoney(pending, 32, if (pending > 0) C.Red else C.GreenBright)
                            Text(if (due > 0) "${vm.s.percentCollected}: ${paidDue * 100 / due}%"
                                else "${vm.s.percentCollected}: \u2014",
                                fontSize = 13.sp, color = C.Muted)
                            Spacer(Modifier.height(14.dp))
                            val pct = if (due > 0) paidDue.toFloat() / due else 0f
                            val animPct by animateFloatAsState(pct.coerceIn(0f, 1f), tween(500), label = "dashProgress")
                            Box(Modifier.fillMaxWidth().height(7.dp)
                                .background(C.Line, RoundedCornerShape(99.dp))) {
                                Box(Modifier.fillMaxWidth(animPct).fillMaxHeight()
                                    .background(C.GreenBright, RoundedCornerShape(99.dp)))
                            }
                            Spacer(Modifier.height(15.dp))
                            HorizontalDivider(color = C.Line)
                            Spacer(Modifier.height(13.dp))
                            Row(Modifier.height(IntrinsicSize.Max)) {
                                listOf(
                                    money(due) to vm.s.dueTillToday,
                                    money(paidDue) to vm.s.paid,
                                    money(collectedMonth) to vm.s.collectedMonth
                                ).forEachIndexed { i, (v, k) ->
                                    if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight()
                                        .background(C.Line))
                                    Column(Modifier.weight(1f).fillMaxHeight()
                                        .padding(start = if (i > 0) 8.dp else 0.dp, end = 4.dp)) {
                                        Text(v, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold,
                                            maxLines = 1)
                                        Text(k, fontSize = 10.5.sp, lineHeight = 15.sp,
                                            fontWeight = FontWeight.Bold, color = C.Muted,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.height(IntrinsicSize.Max),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            StatCard(vm.s.collectedToday, money(collectedToday),
                                Modifier.weight(1f).fillMaxHeight())
                            StatCard(vm.s.totalStudents, students.size.toString(),
                                Modifier.weight(1f).fillMaxHeight())
                        }
                    }
                    // Prototype .quick actions
                    SectionHead(vm.s.quickActions, icon = Ic.Grid)
                    Row(Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                        .border(1.dp, C.Line, RoundedCornerShape(12.dp))) {
                        listOf(
                            Triple(Ic.Plus, vm.s.addStudent, "addStudent"),
                            Triple(Ic.Msg, vm.s.remind, "pending"),
                            Triple(Ic.Chart, vm.s.report, "reports"),
                            Triple(Ic.Receipt, vm.s.history, "history")
                        ).forEachIndexed { i, (icon, label, route) ->
                            if (i > 0) Box(Modifier.width(1.dp).height(84.dp).background(C.Line))
                            Column(Modifier.weight(1f).height(84.dp)
                                .clickable {
                                    if (route == "addStudent") {
                                        nav.presetStd = 0; nav.editStudentId = ""
                                    }
                                    nav.go(route)
                                }.padding(horizontal = 2.dp, vertical = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Box(Modifier.size(34.dp)
                                    .background(C.GreenSoft, RoundedCornerShape(10.dp)),
                                    contentAlignment = Alignment.Center) {
                                    AnimatedQuickIcon(route, C.Green,
                                        Modifier.size(20.dp), delayMs = i * 90)
                                }
                                Text(label, fontSize = 12.5.sp, lineHeight = 16.sp,
                                    fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.height(16.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlineBtn(vm.s.importData, { nav.go("import") },
                        Modifier.fillMaxWidth(), icon = Ic.Book)
                }
            } }
            if (!students.isEmpty()) {
                item {
                    Box(Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) {
                        MonthlyChart(vm)
                    }
                }
                item {
                    Column(Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Ic.Bell, null, Modifier.size(18.dp), tint = C.Red)
                            Text(vm.s.aajBaki, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        }
                        Text(vm.s.aajBakiSub, color = C.Muted, fontSize = 13.5.sp, lineHeight = 18.sp)
                    }
                }
                if (overdueSorted.isEmpty()) item {
                    Box(Modifier.padding(horizontal = 18.dp)) { OkText(vm.s.allClearToday) }
                }
                items(overdueSorted.take(5), key = { it.first.id }) { (st, p) ->
                    StudentRow(vm, st, p) { nav.studentId = st.id; nav.go("collect") }
                }
                if (overdueSorted.isNotEmpty()) item {
                    Box(Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) {
                        OutlineBtn(vm.s.viewAllPending, { nav.go("pending") },
                            Modifier.fillMaxWidth(), icon = Ic.Bell)
                    }
                }
            }
        }
        }
        if (showFormula) {
            val sheetState = rememberModalBottomSheetState()
            ModalBottomSheet(onDismissRequest = { showFormula = false },
                sheetState = sheetState,
                dragHandle = { BottomSheetDefaults.DragHandle() }) {
                Column(Modifier.fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .padding(bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(vm.s.formulaTitle, fontSize = 17.sp, lineHeight = 23.sp,
                            fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { showFormula = false },
                            modifier = Modifier.size(48.dp)) {
                            Icon(Ic.X, vm.s.close, Modifier.size(20.dp), tint = C.Muted)
                        }
                    }
                    Text(vm.s.pendingFormula, fontSize = 15.sp, lineHeight = 22.sp,
                        fontWeight = FontWeight.Bold)
                    Text("${money(pending)} = ${money(due)} (${vm.s.dueTillToday}) \u2212 ${money(paidDue)} (${vm.s.paid})",
                        fontSize = 14.sp, lineHeight = 21.sp, color = C.Muted)
                    Spacer(Modifier.height(6.dp))
                    OutlineBtn(vm.s.close, { showFormula = false }, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(11.dp))
        .border(1.dp, C.Line, RoundedCornerShape(11.dp)).padding(14.dp)) {
        Text(value, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold,
            maxLines = 1)
        Text(label, fontSize = 11.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold,
            color = C.Muted)
    }
}

@Composable
fun StudentRow(vm: AppVm, st: Student, pending: Int, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp)
        .heightIn(min = 64.dp)
        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(11.dp))
        .border(1.dp, C.Line, RoundedCornerShape(11.dp))
        .clickable { onClick() }.padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(42.dp).background(C.Deep, CircleShape),
            contentAlignment = Alignment.Center) {
            Text(st.name.take(1).uppercase(), fontWeight = FontWeight.Bold,
                color = Color.White, fontSize = 14.sp)
        }
        // Name gets all spare width; right side stays compact so the full
        // name shows (ellipsis only for truly long names).
        Column(Modifier.weight(1f)) {
            Text(st.name, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, lineHeight = 20.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (st.effectiveFee() > 0)
                    "${vm.s.std} ${st.std} \u2022 ${money(st.effectiveFee())}/" +
                        if (st.feeType == "yearly") vm.s.perYear else vm.s.perMonth
                else "${vm.s.std} ${st.std} \u2022 ${vm.s.feeNotSet}",
                fontSize = 13.sp, lineHeight = 18.sp, color = C.Muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (pending > 0) Text("${vm.s.dueAmount} ${money(pending)}",
                fontWeight = FontWeight.Bold, fontSize = 14.5.sp,
                maxLines = 1, color = C.Red)
            StatusChip(vm, studentStatus(vm, st),
                dueRows(vm.rowsOf(st)).maxOfOrNull { it.overdueDays() } ?: 0)
        }
    }
}

@Composable
fun StudentsScreen(vm: AppVm, nav: Nav) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }
    var collapsed by remember { mutableStateOf<Set<Int>>(emptySet()) }
    val all = vm.yearStudents().filter {
        (query.isBlank() || it.name.contains(query, true) || it.parentPhone.contains(query)) &&
        (filter == "all" || studentStatus(vm, it) == filter)
    }
    Column(Modifier.fillMaxSize()) {
        TopBar(vm, vm.s.students, vm.s.subStudents)
        YearSelector(vm)
        val hasStudents = vm.yearStudents().isNotEmpty()
        Column(Modifier.padding(horizontal = 18.dp)) {
            if (!vm.readOnly && hasStudents) {
                PrimaryButton(vm.s.addStudent, {
                    nav.presetStd = 0; nav.editStudentId = ""; nav.go("addStudent")
                }, Modifier.fillMaxWidth(), icon = Ic.Plus)
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = { nav.go("import") },
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
                    Icon(Ic.Book, null, Modifier.size(17.dp), tint = C.Green)
                    Spacer(Modifier.width(7.dp))
                    Text(vm.s.importData, color = C.Green, fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1)
                }
                Spacer(Modifier.height(8.dp))
            }
            if (hasStudents) {
            OutlinedTextField(value = query, onValueChange = { query = it },
                placeholder = { Text(vm.s.searchPlaceholder, color = C.Muted.copy(alpha = 0.75f),
                    fontSize = 14.sp, maxLines = 1) },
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
            Spacer(Modifier.height(12.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Chip(vm.s.all, filter == "all") { filter = "all" }
                Chip(vm.s.pending, filter == "pending") { filter = "pending" }
                Chip(vm.s.overdue, filter == "overdue") { filter = "overdue" }
                Chip(vm.s.partial, filter == "partial") { filter = "partial" }
                Chip(vm.s.paid, filter == "paid") { filter = "paid" }
            }
            Spacer(Modifier.height(6.dp))
            }
        }
        if (hasStudents) { StatusLegend(vm); Spacer(Modifier.height(6.dp)) }
        if (rememberSectionSkeleton(vm, "students")) { SkeletonScreen(); return@Column }
        PullRefresh(vm, Modifier.weight(1f)) {
        if (all.isEmpty()) {
          LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp)) { item {
            if (vm.yearStudents().isEmpty())
                EmptyState(vm.s.noStudents, vm.s.studentsEmptySub,
                    if (vm.readOnly) null else vm.s.addStudent,
                    art = R.drawable.empty_welcome) {
                    nav.presetStd = 0; nav.editStudentId = ""; nav.go("addStudent") }
            else EmptyState(vm.s.noSearchResult, vm.s.noSearchSub,
                art = R.drawable.empty_waiting)
          } }
        } else {
            // Stagger only the first 8 rows overall (deterministic index by
            // std/name order); later rows render direct so scrolling the
            // LazyColumn does not replay the entry animation.
            val rowIndexById = remember(all) {
                (1..12).flatMap { std -> all.filter { it.std == std }.sortedBy { it.name } }
                    .mapIndexed { i, st -> st.id to i }.toMap()
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp, top = 8.dp)) {
                (1..12).forEach { std ->
                    val group = all.filter { it.std == std }.sortedBy { it.name }
                    if (group.isNotEmpty()) {
                        item {
                            val isCollapsed = std in collapsed
                            val chevRot by animateFloatAsState(
                                if (isCollapsed) 0f else 90f,
                                tween(200, easing = EaseOut), label = "groupChev")
                            Row(Modifier.fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 2.dp)
                                .heightIn(min = 48.dp)
                                .clickable {
                                    collapsed = if (isCollapsed) collapsed - std
                                        else collapsed + std
                                },
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(Ic.ChevR, null, Modifier.size(18.dp)
                                    .rotate(chevRot), tint = C.Green)
                                Spacer(Modifier.width(6.dp))
                                Text("${vm.s.std} $std (${group.size})", fontWeight = FontWeight.Bold,
                                    fontSize = 14.5.sp, maxLines = 1,
                                    modifier = Modifier.weight(1f))
                                if (!vm.readOnly) IconButton(onClick = {
                                        nav.presetStd = std; nav.editStudentId = ""
                                        nav.go("addStudent") },
                                    modifier = Modifier.size(48.dp)
                                        .background(C.GreenSoft, CircleShape)
                                        .border(1.dp, C.GreenBorder, CircleShape)) {
                                    Icon(Ic.Plus, "${vm.s.addInStd} $std",
                                        Modifier.size(20.dp), tint = C.Green)
                                }
                            }
                        }
                        if (std !in collapsed) items(group, key = { it.id }) { st ->
                            val idx = rowIndexById[st.id] ?: 8
                            if (idx < 8) RiseIn(idx) {
                                StudentRow(vm, st, vm.pendingOf(st)) {
                                    nav.studentId = st.id; nav.go("studentDetail") }
                            } else StudentRow(vm, st, vm.pendingOf(st)) {
                                nav.studentId = st.id; nav.go("studentDetail") }
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
fun StudentDetailScreen(vm: AppVm, nav: Nav) {
    val st = vm.students.firstOrNull { it.id == nav.studentId }
    var confirmDelete by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopBar(vm, st?.name ?: vm.s.students, vm.s.subDetail) { nav.back() }
        if (st == null) { EmptyState(vm.s.noData, vm.s.noDataSub, art = R.drawable.empty_waiting); return@Column }
        val rows = vm.rowsOf(st)
        val display = rows.filter { !it.dueDate.isAfter(today().plusMonths(2)) }
        val pending = pendingTotal(rows)
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                CardBox {
                    Text("${vm.s.std} ${st.std} • ${st.parentPhone}", fontSize = 15.sp)
                    Text("${vm.s.feeAmount}: ${money(st.effectiveFee())} / " +
                        if (st.feeType == "yearly") vm.s.yearly else vm.s.monthly, fontSize = 15.sp)
                    if (st.discount > 0) Text("${vm.s.discount}: ${money(st.discount)}", fontSize = 14.sp, color = C.Muted)
                    if (st.batchTime.isNotBlank()) Text("${vm.s.batches}: ${fmtBatchTime(st.batchTime, vm.gu)}", fontSize = 14.sp, color = C.Muted)
                    Spacer(Modifier.height(8.dp))
                    Text(vm.s.pendingFormula, color = C.Green, fontWeight = FontWeight.Bold)
                    Text("${vm.s.pendingTotal}: ${money(pending)} = ${money(dueTillToday(rows))} − ${money(paidAgainstDue(rows))}",
                        fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (!vm.readOnly) item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton(vm.s.collectFee, { nav.studentId = st.id; nav.go("collect") },
                        Modifier.weight(1f), icon = Ic.Wallet)
                    OutlineBtn(vm.s.edit, { nav.editStudentId = st.id; nav.go("addStudent") }, Modifier.weight(1f), icon = Ic.Edit)
                }
            }
            item { Text(vm.s.ledger, fontWeight = FontWeight.Bold, fontSize = 17.sp) }
            item {
                CardBox {
                    Row(Modifier.fillMaxWidth()) {
                        Text(vm.s.month, Modifier.weight(1.2f), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text(vm.s.fee, Modifier.weight(0.8f), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text(vm.s.paid, Modifier.weight(0.8f), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text(vm.s.pending, Modifier.weight(0.8f), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    Spacer(Modifier.height(6.dp))
                    display.forEach { r ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1.2f)) {
                                Text(periodLabel(r.period, vm.gu), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text(fmtDate(r.dueDate), fontSize = 11.sp, color = C.Muted)
                            }
                            Text(money(r.fee), Modifier.weight(0.8f), fontSize = 13.sp)
                            Text(money(r.paid), Modifier.weight(0.8f), fontSize = 13.sp, color = C.Green)
                            Column(Modifier.weight(0.8f)) {
                                Text(money(r.pending), fontSize = 13.sp,
                                    color = if (r.pending > 0) C.Red else C.Green, fontWeight = FontWeight.Bold)
                                StatusChip(vm, r.status(), r.overdueDays())
                            }
                        }
                        HorizontalDivider(color = C.Line)
                    }
                }
            }
            if (!vm.readOnly) item {
                OutlinedButton(onClick = { confirmDelete = true },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    shape = RoundedCornerShape(11.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, C.Line),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = MaterialTheme.colorScheme.surface)) {
                    Icon(Ic.Trash, null, Modifier.size(18.dp), tint = C.Red)
                    Spacer(Modifier.width(8.dp))
                    Text(vm.s.delete, color = C.Red, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (confirmDelete) ConfirmDialog(
            title = vm.s.delete, body = "${st.name} — ${vm.s.deleteConfirm}",
            confirmLabel = vm.s.delete, cancelLabel = vm.s.cancel, danger = true,
            onConfirm = {
                vm.queueStudentDelete(st)
                vm.students.remove(st); vm.logActivity("student_deleted", st.name); nav.back() },
            onDismiss = { confirmDelete = false })
    }
}

@Composable
fun AddStudentScreen(vm: AppVm, nav: Nav) {
    val editing = vm.students.firstOrNull { it.id == nav.editStudentId }
    var std by remember { mutableStateOf(editing?.std ?: nav.presetStd) }
    var name by remember { mutableStateOf(editing?.name ?: "") }
    var phone by remember { mutableStateOf(editing?.parentPhone ?: "") }
    var joining by remember { mutableStateOf(editing?.joiningDate ?: LocalDate.now().toString()) }
    var fee by remember { mutableStateOf(
        editing?.feeAmount?.toString() ?: vm.feeStructure[std]?.toString() ?: "") }
    var feeType by remember { mutableStateOf(editing?.feeType ?: "monthly") }
    var dueDay by remember { mutableStateOf((editing?.dueDay ?: 10).toString()) }
    var discount by remember { mutableStateOf(editing?.discount?.takeIf { it > 0 }?.toString() ?: "") }
    var opening by remember { mutableStateOf(editing?.openingBalance?.takeIf { it > 0 }?.toString() ?: "") }
    var batch by remember { mutableStateOf(editing?.batchTime ?: vm.defaultBatchTime) }
    var error by remember { mutableStateOf("") }
    var nameErr by remember { mutableStateOf("") }
    var phoneErr by remember { mutableStateOf("") }
    var feeErr by remember { mutableStateOf("") }
    var dateErr by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize()) {
        TopBar(vm, if (editing != null) vm.s.edit else vm.s.addStudent, vm.s.subAddStudent) { nav.go("students") }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Text(vm.s.selectClass, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(vm.s.feeSetByTeacher, color = C.Muted, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                // class grid: std only, NO fixed fees shown
                for (rowStart in listOf(1, 5, 9)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(vertical = 4.dp)) {
                        for (c in rowStart until rowStart + 4) {
                            Box(Modifier.weight(1f).heightIn(min = 50.dp)
                                .background(if (std == c) C.Deep else MaterialTheme.colorScheme.surface,
                                    RoundedCornerShape(10.dp))
                                .border(1.dp, if (std == c) C.Deep else C.Line, RoundedCornerShape(10.dp))
                                .clickable {
                                    std = c
                                    if (editing == null) fee = vm.feeStructure[c]?.toString() ?: ""
                                }, contentAlignment = Alignment.Center) {
                                Text("${vm.s.std} $c", fontWeight = FontWeight.Bold,
                                    color = if (std == c) Color.White else C.Muted)
                            }
                        }
                    }
                }
            }
            if (error.isNotBlank()) item { WarnText(error) }
            item { Field(vm.s.studentName, name, { name = it; nameErr = "" },
                icon = Ic.Users, error = nameErr) }
            item { Field(vm.s.parentPhone, phone, { phone = it; phoneErr = "" },
                phone = true, icon = Ic.Phone, error = phoneErr) }
            item { Field(vm.s.joiningDate, joining, { joining = it; dateErr = "" },
                icon = Ic.Calendar, error = dateErr) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Chip(vm.s.monthly, feeType == "monthly") { feeType = "monthly" }
                    Chip(vm.s.yearly, feeType == "yearly") { feeType = "yearly" }
                }
            }
            item { Field(vm.s.feeAmount, fee,
                { fee = it.filter { ch -> ch.isDigit() }; feeErr = "" },
                number = true, error = feeErr) }
            item { Field(vm.s.discount, discount, { discount = it.filter { ch -> ch.isDigit() } }, number = true) }
            item { Field(vm.s.dueDay, dueDay, { dueDay = it.filter { ch -> ch.isDigit() } }, number = true) }
            item {
                Field(vm.s.openingBalance, opening, { opening = it.filter { ch -> ch.isDigit() } }, number = true)
                Text(vm.s.openingBalSub, fontSize = 13.sp, lineHeight = 18.sp, color = C.Muted)
            }
            item { Field(vm.s.batchTime, batch, { batch = it }, icon = Ic.Clock) }
            item {
                PrimaryButton(vm.s.save, {
                    val feeInt = fee.toIntOrNull() ?: 0
                    val joinDate = try { LocalDate.parse(joining) } catch (e: Exception) { null }
                    nameErr = if (name.trim().length < 2) vm.s.nameRequired else ""
                    phoneErr = if (!isValidPhone(phone)) vm.s.invalidPhone else ""
                    feeErr = if (feeInt <= 0) vm.s.feeRequired else ""
                    dateErr = if (joinDate == null || joinDate.isAfter(LocalDate.now()))
                        vm.s.invalidDate else ""
                    when {
                        std !in 1..12 -> error = vm.s.selectClass
                        listOf(nameErr, phoneErr, feeErr, dateErr).any { it.isNotBlank() } ->
                            error = ""
                        else -> {
                            val target = editing ?: Student().apply { id = newId() }
                            target.apply {
                                year = vm.year; this.name = name.trim(); this.std = std
                                parentPhone = phone; joiningDate = joining; feeAmount = feeInt
                                this.feeType = feeType
                                this.dueDay = (dueDay.toIntOrNull() ?: 10).coerceIn(1, 28)
                                this.discount = discount.toIntOrNull() ?: 0
                                openingBalance = opening.toIntOrNull() ?: 0; batchTime = batch
                            }
                            if (editing == null) {
                                vm.students.add(target)
                                vm.queueStudentUpsert(target)
                                vm.logActivity("student_added", target.name)
                            } else {
                                vm.queueStudentUpsert(target); vm.saveData()
                            }
                            nav.studentId = target.id; nav.replace("studentDetail")
                        }
                    }
                }, Modifier.fillMaxWidth(), icon = Ic.Check)
            }
        }
    }
}
