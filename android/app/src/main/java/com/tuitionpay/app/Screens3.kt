package com.tuitionpay.app

import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

data class ImportRow(
    var name: String = "", var std: String = "", var fee: String = "",
    var phone: String = "", var opening: String = "0", var uncertain: Boolean = false
)

@Composable
fun ImportScreen(vm: AppVm, nav: Nav) {
    var tab by remember { mutableStateOf("scan") }
    var rows by remember { mutableStateOf<List<ImportRow>>(emptyList()) }
    var importYear by remember { mutableStateOf(vm.year) }
    var info by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    var photoUri by remember { mutableStateOf<Uri?>(null) }
    var csvText by remember { mutableStateOf("") }
    var nameText by remember { mutableStateOf("") }
    var listStd by remember { mutableStateOf<Int?>(null) }
    var confirmSave by remember { mutableStateOf(false) }
    var listFee by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            photoUri = uri; scanning = true; info = ""
            scope.launch {
                // Server OCR when connected; otherwise clearly-labelled demo extraction.
                var serverRows: List<ImportRow>? = null
                if (vm.serverUrl.isNotBlank()) {
                    try {
                        val r = withContext(Dispatchers.IO) { Api.ocr(vm.serverUrl, vm.serverToken) }
                        val arr = r.optJSONArray("rows")
                        if (arr != null) serverRows = (0 until arr.length()).map { i ->
                            val o = arr.getJSONObject(i)
                            ImportRow(o.optString("name"), o.optInt("std").toString(),
                                o.optInt("feeAmount").toString(), o.optString("parentPhone"),
                                o.optInt("openingPending").toString(), o.optBoolean("uncertain"))
                        }
                        info = vm.s.demoExtraction
                    } catch (e: Exception) { info = friendlyApiError(vm, e) }
                }
                delay(1200)
                rows = serverRows ?: listOf(
                    ImportRow("Aarav Patel", "3", "600", "9876543210", "0"),
                    ImportRow("Priya Shah", "5", "800", "9876543211", "800"),
                    ImportRow("Sahil Sheikh", "8", "980", "9876543212", "1960", uncertain = true),
                    ImportRow("Meera Desai", "10", "1200", "9876543213", "0"),
                    ImportRow("Kavya Patel", "1", "500", "9876543214", "0", uncertain = true),
                    ImportRow("Aarav Patel", "3", "600", "9876543210", "0")
                )
                if (info.isBlank()) info = vm.s.demoExtraction
                scanning = false
            }
        }
    }

    fun isDup(r: ImportRow): Boolean =
        vm.students.any { it.year == importYear && it.name.equals(r.name, true) } ||
        rows.count { it.name.equals(r.name, true) && it.std == r.std } > 1 &&
            rows.indexOf(r) != rows.indexOfFirst { it.name.equals(r.name, true) && it.std == r.std }

    Column(Modifier.fillMaxSize()) {
        TopBar(vm, vm.s.importData, vm.s.subImport, iconOnlyBack = true,
            showDemoChip = false) { nav.back() }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                // Equal-width segmented control: Scan / Table / CSV.
                Row(Modifier.fillMaxWidth()
                    .background(C.GreyBg, RoundedCornerShape(12.dp)).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("scan" to vm.s.tabScan, "quick" to vm.s.tabTable,
                        "csv" to "CSV").forEach { (key, label) ->
                        val on = tab == key
                        Box(Modifier.weight(1f).heightIn(min = 48.dp)
                            .background(if (on) C.Deep else Color.Transparent,
                                RoundedCornerShape(9.dp))
                            .clickable { tab = key }
                            .padding(horizontal = 6.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center) {
                            Text(label, fontSize = 14.sp, lineHeight = 19.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (on) Color.White else C.Muted)
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                YearSelector(vm, selectedYear = importYear, horizontalPadding = 0) {
                    importYear = it
                }
            }
            when (tab) {
                "scan" -> item {
                    Column(Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(14.dp))
                        .border(1.5.dp, C.Green, RoundedCornerShape(14.dp)).padding(16.dp)) {
                        TeacherCharacter(Modifier.fillMaxWidth().aspectRatio(1.6f)
                            .clip(RoundedCornerShape(10.dp)), R.drawable.empty_import)
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            IconBadge(Ic.Camera, size = 44, iconSize = 22)
                            Column(Modifier.weight(1f)) {
                                Text(vm.s.scanNotebook, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(vm.s.scanSub, color = C.Muted, fontSize = 13.sp,
                                    lineHeight = 20.sp)
                            }
                        }
                        Spacer(Modifier.height(13.dp))
                        if (photoUri != null) {
                            Row(verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Ic.Image, null, Modifier.size(18.dp), tint = C.Green)
                                Text(photoUri!!.lastPathSegment ?: "photo",
                                    fontSize = 13.sp, color = C.Green, fontWeight = FontWeight.Bold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.height(10.dp))
                        }
                        PrimaryButton(vm.s.choosePhoto, { picker.launch("image/*") },
                            Modifier.fillMaxWidth(), icon = Ic.Camera)
                        if (scanning) {
                            Spacer(Modifier.height(12.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(color = C.Green)
                                Spacer(Modifier.width(12.dp))
                                Text(if (vm.gu) "વાંચી રહ્યું છે…" else "Reading notebook page…")
                            }
                        }
                    }
                }
                "quick" -> item {
                    CardBox {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            IconBadge(Ic.List)
                            Text(vm.s.wholeClass, fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.height(16.dp))
                        Text(vm.s.selectStd, fontSize = 14.sp, lineHeight = 19.sp,
                            fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        // Clean 6-per-row grid, numbers only, all equal size.
                        listOf(1..6, 7..12).forEach { range ->
                            Row(Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                range.forEach { c ->
                                    Chip("$c", listStd == c, Modifier.weight(1f)) { listStd = c }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                        Spacer(Modifier.height(10.dp))
                        Field(vm.s.feeAmount, listFee,
                            { listFee = it.filter { ch -> ch.isDigit() } },
                            number = true, placeholder = vm.s.monthlyFeeHint,
                            error = if (listFee.isNotBlank() &&
                                (listFee.toIntOrNull() ?: 0) <= 0) vm.s.feeRequired else "")
                        Spacer(Modifier.height(16.dp))
                        Text(vm.s.nameList, fontSize = 14.sp, lineHeight = 19.sp,
                            fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(value = nameText, onValueChange = { nameText = it },
                            placeholder = { Text(vm.s.namesExample,
                                color = C.Muted.copy(alpha = 0.75f), fontSize = 14.sp,
                                lineHeight = 20.sp) },
                            modifier = Modifier.fillMaxWidth().height(150.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = C.Green, unfocusedBorderColor = C.Line,
                                focusedContainerColor = MaterialTheme.colorScheme.surface,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                                focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                unfocusedTextColor = MaterialTheme.colorScheme.onSurface))
                        Spacer(Modifier.height(16.dp))
                        val names = nameText.lines().map { it.trim() }
                            .filter { it.isNotBlank() }
                        PrimaryButton(vm.s.preview, {
                            rows = names.map {
                                ImportRow(it, listStd.toString(), listFee, "", "0") }
                            info = ""
                        }, Modifier.fillMaxWidth(),
                            enabled = listStd != null &&
                                (listFee.toIntOrNull() ?: 0) > 0 && names.isNotEmpty(),
                            icon = Ic.Eye)
                    }
                }
                else -> item {
                    CardBox {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { IconBadge(Ic.File); Text(vm.s.csvImport, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(value = csvText, onValueChange = { csvText = it },
                            label = { Text(vm.s.pasteCsv) },
                            placeholder = { Text("name,std,fee,phone\nname,std,fee,phone",
                                color = C.Muted.copy(alpha = 0.75f)) },
                            modifier = Modifier.fillMaxWidth().height(150.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = C.Green, unfocusedBorderColor = C.Line,
                                focusedContainerColor = MaterialTheme.colorScheme.surface,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                                focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                unfocusedTextColor = MaterialTheme.colorScheme.onSurface))
                        Spacer(Modifier.height(8.dp))
                        PrimaryButton(vm.s.preview, {
                            rows = csvText.lines().map { it.trim() }.filter { it.isNotBlank() }
                                .filter { !it.lowercase().startsWith("name") }
                                .map { line ->
                                    val p = line.split(",").map { it.trim() }
                                    ImportRow(p.getOrElse(0) { "" }, p.getOrElse(1) { "" },
                                        p.getOrElse(2) { "" }, p.getOrElse(3) { "" },
                                        p.getOrElse(4) { "0" })
                                }
                            info = ""
                        }, Modifier.fillMaxWidth(),
                            enabled = csvText.lines().any { line ->
                                val s = line.trim()
                                s.isNotBlank() && !s.lowercase().startsWith("name") },
                            icon = Ic.Eye)
                    }
                }
            }
            if (info.isNotBlank()) item {
                WarnText(info)
            }
            if (rows.isNotEmpty()) {
                item {
                    Text("${vm.s.preview} (${rows.size})", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text(vm.s.checkRows, color = C.Muted, fontSize = 13.sp)
                }
                items(rows.indices.toList()) { idx ->
                    val r = rows[idx]
                    val dup = isDup(r)
                    val invalid = r.name.isBlank() || (r.std.toIntOrNull() ?: 0) !in 1..12 ||
                        (r.fee.toIntOrNull() ?: 0) <= 0 ||
                        (r.phone.isNotBlank() && !isValidPhone(r.phone))
                    Column(Modifier.fillMaxWidth()
                        .background(when {
                            invalid -> C.RedBg; dup -> C.AmberBg
                            r.uncertain -> C.AmberBg
                            else -> MaterialTheme.colorScheme.surface }, RoundedCornerShape(12.dp))
                        .border(1.dp, when {
                            invalid -> C.Red; dup || r.uncertain -> C.Amber
                            else -> C.Line }, RoundedCornerShape(12.dp))
                        .padding(13.dp)) {
                            if (dup) Row(verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Ic.Alert, null, Modifier.size(16.dp), tint = C.Amber)
                                Text(vm.s.duplicateWarning, color = C.Amber,
                                    fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                            if (r.uncertain) Row(verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(Modifier.size(10.dp)
                                    .background(C.Amber, CircleShape))
                                Text(vm.s.uncertain, fontSize = 13.sp,
                                    color = C.Amber, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Field(vm.s.studentName, r.name, { v ->
                                    rows = rows.toMutableList().also { it[idx] = r.copy(name = v, uncertain = false) }
                                }, Modifier.weight(1.4f),
                                    error = if (r.name.isBlank()) vm.s.nameRequired else "")
                                Field(vm.s.std, r.std, { v ->
                                    rows = rows.toMutableList().also { it[idx] = r.copy(std = v.filter { c -> c.isDigit() }) }
                                }, Modifier.weight(0.6f), number = true,
                                    error = if ((r.std.toIntOrNull() ?: 0) !in 1..12)
                                        vm.s.selectClass else "")
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Field(vm.s.feeAmount, r.fee, { v ->
                                    rows = rows.toMutableList().also { it[idx] = r.copy(fee = v.filter { c -> c.isDigit() }, uncertain = false) }
                                }, Modifier.weight(1f), number = true,
                                    error = if ((r.fee.toIntOrNull() ?: 0) <= 0)
                                        vm.s.feeRequired else "")
                                Field(vm.s.parentPhone, r.phone, { v ->
                                    rows = rows.toMutableList().also { it[idx] = r.copy(phone = v) }
                                }, Modifier.weight(1.2f), phone = true,
                                    error = if (r.phone.isNotBlank() && !isValidPhone(r.phone))
                                        vm.s.invalidPhone else "")
                            }
                            Field(vm.s.openingBalance, r.opening, { v ->
                                rows = rows.toMutableList().also { it[idx] = r.copy(opening = v.filter { c -> c.isDigit() }) }
                            }, number = true)
                    }
                }
                item {
                    val saveable = rows.count { r ->
                        val stdInt = r.std.toIntOrNull() ?: 0
                        val feeInt = r.fee.toIntOrNull() ?: 0
                        r.name.isNotBlank() && stdInt in 1..12 && feeInt > 0 &&
                            (r.phone.isBlank() || isValidPhone(r.phone)) &&
                            vm.students.none {
                                it.year == importYear && it.name.equals(r.name, true) } &&
                            rows.indexOf(r) == rows.indexOfFirst {
                                it.name.equals(r.name, true) && it.std == r.std }
                    }
                    PrimaryButton(vm.s.saveStudents.format(saveable),
                        { confirmSave = true }, Modifier.fillMaxWidth(),
                        enabled = saveable > 0, icon = Ic.Check)
                    if (confirmSave) {
                        AlertDialog(onDismissRequest = { confirmSave = false },
                            title = { Text(vm.s.confirmSaveImport, fontWeight = FontWeight.Bold) },
                            text = { Text(vm.s.confirmSaveImportSub.format(saveable, importYear)) },
                            confirmButton = {
                                TextButton(onClick = {
                                    confirmSave = false
                                    var added = 0; var skipped = 0
                                    rows.forEach { r ->
                                        val stdInt = r.std.toIntOrNull() ?: 0
                                        val feeInt = r.fee.toIntOrNull() ?: 0
                                        val dup = vm.students.any {
                                            it.year == importYear &&
                                                it.name.equals(r.name, true) }
                                        if (r.name.isBlank() || stdInt !in 1..12 ||
                                            feeInt <= 0 || dup ||
                                            (r.phone.isNotBlank() && !isValidPhone(r.phone))) skipped++
                                        else {
                                            val imported = Student().apply {
                                                id = newId(); year = importYear
                                                name = r.name.trim(); std = stdInt
                                                parentPhone = r.phone
                                                joiningDate = LocalDate.now().toString()
                                                feeAmount = feeInt; feeType = "monthly"
                                                dueDay = 10
                                                openingBalance =
                                                    r.opening.toIntOrNull() ?: 0
                                            }
                                            vm.students.add(imported)
                                            vm.queueStudentUpsert(imported, trigger = false)
                                            added++
                                        }
                                    }
                                    vm.saveData(); vm.syncNow()
                                    info = vm.s.importedSkipped.format(added, skipped, importYear)
                                    rows = emptyList()
                                }) {
                                    Text(vm.s.saveStudents.format(saveable),
                                        color = C.Green, fontWeight = FontWeight.Bold)
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { confirmSave = false }) {
                                    Text(vm.s.cancel, color = C.Muted)
                                }
                            })
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoreScreen(vm: AppVm, nav: Nav) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var confirmLogout by remember { mutableStateOf(false) }
    var editNameOpen by remember { mutableStateOf(false) }
    var nameDraft by remember { mutableStateOf("") }
    // First-time name setup: dismissed for this session only (no persisted
    // flag owned here); never shown once a real name is set, never in demo.
    var setupDismissed by rememberSaveable { mutableStateOf(vm.nameSetupDismissed) }
    var setupDraft by remember { mutableStateOf("") }
    // Trim, min 2 chars, letters/spaces only (Gujarati + Latin).
    fun nameValid(v: String): Boolean {
        val t = v.trim()
        return t.length >= 2 && t.all { it.isLetter() || it == ' ' }
    }
    fun nameError(v: String): String? = when {
        v.isEmpty() -> null
        v.trim().length < 2 -> vm.s.nameTooShort
        !v.trim().all { it.isLetter() || it == ' ' } -> vm.s.nameLettersOnly
        else -> null
    }
    fun saveName(v: String) {
        vm.userName = v.trim().replace(Regex("\\s+"), " "); vm.saveSettings()
        // Keep local account record in sync when present.
        vm.users.firstOrNull()?.put("name", vm.userName); vm.saveData()
    }
    // Placeholder names from testing/demo never show as the client's name.
    // Empty real name -> setup card asks (no "તમારું નામ" placeholder shown).
    val realName = vm.userName.trim().takeUnless {
        it.isBlank() || it.equals("test", true) || it.equals("demo admin", true)
    }
    val displayName = realName ?: if (vm.demoMode) "Demo Admin" else vm.s.addYourName
    val onlineToday = vm.yearPayments()
        .filter { it.createdAt == LocalDate.now().toString() && it.method != "cash" }.sumOf { it.amount }
    Column(Modifier.fillMaxSize()) {
        TopBar(vm, vm.s.more, vm.s.subMore)
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp),
            contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                // First-time setup: placeholder name + not demo -> ask once
                // (this card on More; "Later" hides it for the session).
                if (realName == null && !vm.demoMode) {
                    Column(Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(13.dp))
                        .border(1.5.dp, C.Green, RoundedCornerShape(13.dp))
                        .padding(16.dp)) {
                        Text(vm.s.addYourName,
                            fontWeight = FontWeight.Bold, fontSize = 16.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(vm.s.nameShowsOn,
                            color = C.Muted, fontSize = 13.sp)
                        Spacer(Modifier.height(10.dp))
                        Field(vm.s.name, setupDraft, { setupDraft = it }, icon = Ic.Users,
                            placeholder = vm.s.yourName)
                        nameError(setupDraft)?.let { err ->
                            Text(err,
                                color = C.Red, fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 6.dp))
                        }
                        Spacer(Modifier.height(10.dp))
                        PrimaryButton(vm.s.save, { saveName(setupDraft) },
                            Modifier.fillMaxWidth(), enabled = nameValid(setupDraft),
                            icon = Ic.Check)
                    }
                    Spacer(Modifier.height(10.dp))
                }
                // UPI payment settings card.
                Row(Modifier.fillMaxWidth().heightIn(min = 76.dp, max = 96.dp)
                    .background(C.Deep, RoundedCornerShape(13.dp))
                    .clickable {
                        nav.go("settings") }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                    Box(Modifier.size(48.dp).background(Color.White, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center) {
                        Icon(Ic.Wallet, null, Modifier.size(26.dp), tint = C.Deep)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(vm.s.paymentSettings, color = Color.White, fontSize = 18.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        // Two lines only; ">" already says tappable.
                        Text("${vm.s.todayOnline}: ${money(onlineToday)}",
                            color = C.PaleOnGreen, fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                    Icon(Ic.ChevR, null, Modifier.size(20.dp), tint = C.PaleOnGreen)
                }
                Spacer(Modifier.height(10.dp))
                // Profile row
                Row(Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(11.dp))
                    .border(1.dp, C.Line, RoundedCornerShape(11.dp))
                    .clickable { nav.go("settings") }.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(52.dp).background(C.Deep, CircleShape),
                        contentAlignment = Alignment.Center) {
                        if (realName == null && !vm.demoMode)
                            Icon(Ic.Users, null, Modifier.size(24.dp), tint = Color.White)
                        else Text(displayName.take(1).uppercase(),
                            color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(displayName, fontSize = 16.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Text(if (vm.isDemoAdmin) vm.s.demoAdminLabel
                             else if (vm.isAdmin) vm.s.admin else vm.s.teacher,
                            fontSize = 12.sp, color = C.Muted, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = {
                        nameDraft = realName ?: ""
                        editNameOpen = true
                    }, modifier = Modifier.size(48.dp)) {
                        Icon(Ic.Edit, vm.s.editName, Modifier.size(19.dp), tint = C.Green)
                    }
                    Icon(Ic.ChevR, null, Modifier.size(18.dp), tint = C.Muted)
                }
                SectionHead(vm.s.grpPayments, icon = Ic.Wallet)
                RiseIn(1) { Column(Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                    .border(1.dp, C.Line, RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp, vertical = 4.dp)) {
                    MenuRow(Ic.Bell, vm.s.pendingTotal, vm.s.topPending) { nav.go("pending") }
                    HorizontalDivider(color = C.Line)
                    MenuRow(Ic.Chart, vm.s.reports, vm.s.subReports) { nav.go("reports") }
                } }
                SectionHead(vm.s.grpManage, icon = Ic.Users)
                RiseIn(2) { Column(Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                    .border(1.dp, C.Line, RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp, vertical = 4.dp)) {
                    MenuRow(Ic.Clock, vm.s.batches, vm.s.subBatches) { nav.go("batches") }
                    HorizontalDivider(color = C.Line)
                    MenuRow(Ic.Cash, vm.s.feeStructure, vm.s.feeStructureSub) {
                        nav.go("feeStructure") }
                    HorizontalDivider(color = C.Line)
                    MenuRow(Ic.Book, vm.s.importData, vm.s.scanSub) { nav.go("import") }
                    if (vm.isAdmin) {
                        HorizontalDivider(color = C.Line)
                        MenuRow(Ic.Shield, vm.s.adminPanel,
                            vm.s.users + " • " + vm.s.backup) { nav.go("admin") }
                    }
                } }
                SectionHead(vm.s.grpApp, icon = Ic.Sliders)
                RiseIn(3) { Column(Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                    .border(1.dp, C.Line, RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp, vertical = 4.dp)) {
                    MenuRow(Ic.Sliders, vm.s.settings, vm.s.settingsSub) { nav.go("settings") }
                } }
                Spacer(Modifier.height(12.dp))
                OutlineBtn(vm.s.logout, { confirmLogout = true },
                    Modifier.fillMaxWidth(), icon = Ic.Logout)
                if (editNameOpen) {
                    val sheetState = rememberModalBottomSheetState()
                    ModalBottomSheet(onDismissRequest = { editNameOpen = false },
                        sheetState = sheetState,
                        dragHandle = { BottomSheetDefaults.DragHandle() }) {
                        Column(Modifier.fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp)
                            .padding(bottom = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(vm.s.editName, fontSize = 17.sp, lineHeight = 23.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f))
                                IconButton(onClick = { editNameOpen = false },
                                    modifier = Modifier.size(48.dp)) {
                                    Icon(Ic.X, vm.s.close, Modifier.size(20.dp), tint = C.Muted)
                                }
                            }
                            Text(vm.s.nameShowsOn, color = C.Muted, fontSize = 13.sp,
                                lineHeight = 18.sp)
                            Field(vm.s.name, nameDraft, { nameDraft = it }, icon = Ic.Users,
                                placeholder = vm.s.yourName)
                            nameError(nameDraft)?.let { err ->
                                Text(err, color = C.Red, fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.height(4.dp))
                            PrimaryButton(vm.s.save, {
                                saveName(nameDraft); editNameOpen = false
                            }, Modifier.fillMaxWidth(),
                                enabled = nameValid(nameDraft), icon = Ic.Check)
                            OutlineBtn(vm.s.cancel, { editNameOpen = false },
                                Modifier.fillMaxWidth())
                        }
                    }
                }
                if (confirmLogout) ConfirmDialog(
                    title = vm.s.logout, body = vm.s.logoutConfirm,
                    confirmLabel = vm.s.yesLogout, cancelLabel = vm.s.cancel, danger = true,
                    onConfirm = {
                        confirmLogout = false
                        Push.unregisterAsync(ctx, vm)
                        vm.loggedIn = false; vm.locked = false; vm.serverToken = ""
                        vm.saveSettings()
                        nav.reset("login")
                    },
                    onDismiss = { confirmLogout = false })
            }
        }
    }
}

@Composable
fun SettingsScreen(vm: AppVm, nav: Nav) {
    val ctx = LocalContext.current
    var newUpi by remember { mutableStateOf(vm.upiId) }
    var holder by remember { mutableStateOf(vm.holderName) }
    var verified by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var server by remember { mutableStateOf(vm.serverUrl) }
    val scope = rememberCoroutineScope()
    val upiRegex = Regex("^[a-zA-Z0-9._-]{2,}@[a-zA-Z]{2,}$")

    Column(Modifier.fillMaxSize()) {
        TopBar(vm, vm.s.settings, vm.s.subSettings) { nav.back() }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 24.dp)) {
            // Payment Settings on top
            item {
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { IconBadge(Ic.Wallet); Text(vm.s.paymentSettings, fontWeight = FontWeight.Bold, fontSize = 15.sp) }
                    Spacer(Modifier.height(8.dp))
                    Text(vm.s.upiId, color = C.Muted, fontSize = 13.sp)
                    Text(vm.upiId.ifBlank { vm.s.upiNotSet }, fontSize = 16.sp, lineHeight = 22.sp,
                        fontWeight = FontWeight.Bold, color = if (vm.upiId.isBlank()) C.Muted else C.Green)
                    if (vm.holderName.isNotBlank()) Text(vm.holderName, fontSize = 14.sp)
                    if (vm.upiId.isNotBlank()) {
                        // v1.4.0: prominent branded QR card (general card,
                        // no locked amount — payer types the amount).
                        // Share/Download export the FULL card image.
                        val card = qrCardData(vm)
                        Spacer(Modifier.height(10.dp))
                        BrandedQrCard(vm, card)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlineBtn(vm.s.shareQr, {
                                val ok = try {
                                    shareFile(ctx, qrCardFile(ctx, vm, card,
                                        qrCardFileName()), "image/png")
                                } catch (e: Exception) { false }
                                if (!ok) {
                                    msg = vm.s.shareFailed
                                    android.widget.Toast.makeText(ctx, vm.s.shareFailed,
                                        android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }, Modifier.weight(1f), icon = Ic.Share)
                            OutlineBtn(vm.s.downloadQr, {
                                try {
                                    downloadQrCard(ctx, vm, card, qrCardFileName())
                                    msg = vm.s.qrSaved
                                    android.widget.Toast.makeText(ctx, vm.s.qrSaved,
                                        android.widget.Toast.LENGTH_SHORT).show()
                                } catch (e: Exception) {
                                    msg = vm.s.downloadFailed
                                    android.widget.Toast.makeText(ctx, vm.s.downloadFailed,
                                        android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }, Modifier.weight(1f), icon = Ic.Download)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Field("${vm.s.change} ${vm.s.upiId}", newUpi,
                        { newUpi = it.trim(); verified = false }, icon = Ic.Wallet,
                        error = if (newUpi.isNotBlank() && !isValidUpi(newUpi))
                            vm.s.invalidUpi else "")
                    Spacer(Modifier.height(8.dp))
                    OutlineBtn(vm.s.verify, {
                        if (!upiRegex.matches(newUpi)) msg = vm.s.invalidUpi
                        else { verified = true; msg = "" }
                    }, Modifier.fillMaxWidth(), icon = Ic.Shield)
                    if (verified) {
                        Spacer(Modifier.height(8.dp))
                        Box(Modifier.fillMaxWidth().background(C.GreenBg, RoundedCornerShape(12.dp)).padding(12.dp)) {
                            Column {
                                OkText("${vm.s.holderName}:")
                                Text(holder.ifBlank { "Your Tuition Classes" }, fontSize = 16.sp)
                                Text(if (vm.gu) "નામ બેંક સાથે મેળ ખાય છે કે નહીં ચકાસો."
                                     else "Check this name matches the bank account holder.",
                                    fontSize = 12.sp, color = C.Muted)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Field(vm.s.holderName, holder, { holder = it })
                        Spacer(Modifier.height(8.dp))
                        PrimaryButton(vm.s.saveUpi, {
                            vm.upiId = newUpi; vm.holderName = holder; vm.saveSettings()
                            msg = vm.s.saved; vm.bump()
                        }, Modifier.fillMaxWidth(), icon = Ic.Check)
                    }
                    if (msg.isNotBlank()) Box(Modifier.padding(top = 10.dp)) {
                        if (msg == vm.s.saved || msg == vm.s.qrSaved) OkText(msg) else WarnText(msg)
                    }
                }
            }
            item {
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { IconBadge(Ic.Sliders); Text(vm.s.grpApp, fontWeight = FontWeight.Bold, fontSize = 15.sp) }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { IconBadge(Ic.Globe); Text(vm.s.language, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Chip("English", !vm.gu) { vm.gu = false; vm.saveSettings() }
                        Chip("ગુજરાતી", vm.gu) { vm.gu = true; vm.saveSettings() }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        IconBadge(Ic.Moon)
                        Text(vm.s.darkMode, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                        AppSwitch(checked = vm.dark, onCheckedChange = { vm.dark = it; vm.saveSettings() })
                    }
                }
            }
            item {
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        IconBadge(Ic.Msg); Text(vm.s.grpApp, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                    MenuRow(Ic.Mail, vm.s.contactDeveloper, vm.s.contactDeveloperSub) {
                        nav.go("contactDeveloper") }
                    HorizontalDivider(color = C.Line)
                    MenuRow(Ic.Alert, vm.s.reportProblem, vm.s.reportProblemSub) {
                        nav.go("reportProblem") }
                }
            }
            item { AppLockCard(vm) }
            item { BackupCard(vm) }
            item {
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { IconBadge(Ic.Server); Text(vm.s.syncTitle, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
                    Text(vm.syncStatusText(),
                        color = if (vm.syncState == "synced") C.Green else C.Muted,
                        fontSize = 13.sp, lineHeight = 18.sp,
                        fontWeight = FontWeight.SemiBold)
                    if (vm.lastSyncAt > 0L) Text(
                        vm.s.lastSyncedLabel.format(fmtDateTime(vm.lastSyncAt)),
                        color = C.Muted, fontSize = 12.5.sp)
                    if (vm.serverUrl.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        if (vm.syncFailedOps.isNotEmpty()) {
                            OutlineBtn(vm.s.syncRetryFailed, { vm.retryFailedSync() },
                                Modifier.fillMaxWidth(), icon = Ic.Refresh,
                                enabled = vm.syncState != "syncing")
                            Spacer(Modifier.height(8.dp))
                        }
                        OutlineBtn(vm.s.syncNowLabel, { vm.syncNow() },
                            Modifier.fillMaxWidth(), icon = Ic.Refresh,
                            enabled = vm.syncState != "syncing")
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(vm.s.serverUrl, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text(if (vm.serverUrl.isBlank()) vm.s.serverNotSet else vm.serverUrl,
                        color = C.Muted, fontSize = 12.5.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    Field(if (vm.gu) "નવું સર્વર URL" else "New Server URL", server, { server = it.trim() }, icon = Ic.Globe)
                    Spacer(Modifier.height(8.dp))
                    OutlineBtn(vm.s.connectServer, {
                        vm.serverUrl = server; vm.saveSettings(); msg = vm.s.saved
                        vm.fetchAppConfig(); vm.syncNow()
                    }, Modifier.fillMaxWidth(), icon = Ic.Refresh,
                        enabled = server != vm.serverUrl)
                }
            }
            item {
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        IconBadge(Ic.Star)
                        Text(if (vm.demoMode) vm.s.demoMode else vm.s.realMode,
                            fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    Text(vm.s.demoData, color = C.Muted, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    if (BuildConfig.PRODUCTION && !vm.demoMode) { /* demo hidden in production */ }
                    else if (vm.demoMode) OutlineBtn(vm.s.exitDemo, {
                        vm.demoMode = false; vm.loggedIn = false; vm.saveSettings()
                        vm.loadData(); nav.reset("login")
                    }, Modifier.fillMaxWidth())
                    else MarigoldButton(vm.s.tryDemo, {
                        vm.demoMode = true; vm.userRole = "admin"; vm.userName = "Demo Admin"
                        vm.userEmail = "admin@demo.in"; vm.loggedIn = true
                        vm.loadData()
                        vm.touchKnownUser(vm.userEmail, vm.userName, "", "admin", true)
                        vm.saveSettings(); vm.logActivity("login"); nav.reset("home")
                    }, Modifier.fillMaxWidth(), icon = Ic.Star)
                }
            }
            item {
                Text("${vm.s.version} $APP_VERSION_NAME • ${vm.s.appName}", color = C.Muted, fontSize = 13.sp)
            }
        }
    }
}

@Composable
fun AdminScreen(vm: AppVm, nav: Nav) {
    if (!vm.isAdmin) {
        Column(Modifier.fillMaxSize()) {
            TopBar(vm, vm.s.adminPanel, vm.s.subAdmin) { nav.back() }
            EmptyState(vm.s.noData, vm.s.subAdmin, art = R.drawable.empty_waiting)
        }
        return
    }
    val ctx = LocalContext.current
    var announcement by remember { mutableStateOf(vm.announcement) }
    var msg by remember { mutableStateOf("") }
    var confirmPromote by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopBar(vm, vm.s.adminPanel,
            if (vm.isDemoAdmin) vm.s.demoAdminLabel else vm.s.subAdmin) { nav.back() }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                CardBox {
                    MenuRow(Ic.Alert, vm.s.supportTickets,
                        vm.supportTickets.count { it.status == "open" }.toString() +
                            " " + vm.s.openTickets) { nav.go("adminTickets") }
                    HorizontalDivider(color = C.Line)
                    MenuRow(Ic.Clock, vm.s.userActivity, vm.s.timelineLabel) {
                        nav.go("adminActivity") }
                    HorizontalDivider(color = C.Line)
                    MenuRow(Ic.Mega, vm.s.sendNotification, vm.s.notifHistory) {
                        nav.go("adminNotify") }
                    HorizontalDivider(color = C.Line)
                    MenuRow(Ic.Download, vm.s.appUpdate, vm.s.maintenance) {
                        nav.go("adminAppConfig") }
                }
            }
            item {
                CardBox {
                    Text(vm.s.users, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    if (vm.users.isEmpty()) Text(vm.s.noData, color = C.Muted)
                    vm.users.forEachIndexed { idx, u ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(u.optString("name"), fontWeight = FontWeight.Bold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${u.optString("email")} • ${u.optString("phone")}",
                                    fontSize = 12.sp, color = C.Muted, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                            // Read-only role label (not a tappable chip).
                            val userIsAdmin = vm.roleFor(u.optString("email"),
                                u.optString("role")) == "admin"
                            Box(Modifier.background(
                                if (userIsAdmin) C.GreenBg else C.GreyBg,
                                RoundedCornerShape(99.dp))
                                .border(1.dp, C.Line, RoundedCornerShape(99.dp))
                                .padding(horizontal = 11.dp, vertical = 5.dp)) {
                                Text(if (userIsAdmin) vm.s.admin else vm.s.teacher,
                                    fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                    color = if (userIsAdmin) C.Green else C.Muted,
                                    maxLines = 1)
                            }
                        }
                    }
                }
            }
            item {
                CardBox {
                    Field(vm.s.announcement, announcement, { announcement = it })
                    Spacer(Modifier.height(8.dp))
                    PrimaryButton(vm.s.save, {
                        vm.announcement = announcement; vm.saveSettings(); vm.bump()
                        msg = vm.s.saved
                    }, Modifier.fillMaxWidth(),
                        enabled = announcement != vm.announcement, icon = Ic.Check)
                }
            }
            item { BackupCard(vm) }
            item {
                CardBox {
                    Text(vm.s.promote, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(vm.s.promoteSub, color = C.Muted, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlineBtn("${vm.s.promote}: ${vm.year} → next", {
                        confirmPromote = true
                    }, Modifier.fillMaxWidth(), icon = Ic.Refresh)
                    if (confirmPromote) {
                        val idx = YEARS.indexOf(vm.year)
                        ConfirmDialog(
                            title = vm.s.promote,
                            body = vm.s.promoteConfirm + "\n\n${vm.year} → " +
                                (if (idx in 0 until YEARS.size - 1) YEARS[idx + 1] else "—") +
                                "\n" + vm.s.promoteSub,
                            confirmLabel = vm.s.yesPromote, cancelLabel = vm.s.cancel,
                            onConfirm = {
                                confirmPromote = false
                                if (idx in 0 until YEARS.size - 1) {
                                    val n = vm.promote(vm.year, YEARS[idx + 1])
                                    msg = "$n ${vm.s.students} → ${YEARS[idx + 1]}"
                                }
                            },
                            onDismiss = { confirmPromote = false })
                    }
                }
            }
            // Super-admin-only controls live in App Update / Maintenance.
            if (vm.isAdmin) item {
                Column(Modifier.fillMaxWidth()
                    .background(C.RedBg, RoundedCornerShape(12.dp))
                    .border(1.dp, C.Red, RoundedCornerShape(12.dp))
                    .padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Ic.Alert, null, Modifier.size(20.dp), tint = C.Red)
                        Text(vm.s.superAdmin, fontWeight = FontWeight.Bold,
                            fontSize = 16.sp, color = C.Red)
                    }
                    Text(vm.s.superAdminSub, color = C.Muted, fontSize = 13.sp,
                        lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp))
                    Spacer(Modifier.height(10.dp))
                    OutlineBtn(vm.s.appUpdate + " • " + vm.s.maintenance,
                        { nav.go("adminAppConfig") }, Modifier.fillMaxWidth(),
                        icon = Ic.Download)
                }
            }
            if (msg.isNotBlank()) item { OkText(msg) }
        }
    }
}
