package com.tuitionpay.app

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Global crash handling (local only).
 *
 * Firebase Crashlytics is NOT integrated (FCM messaging is, see Push.kt,
 * but it stays off until google-services.json is added). Instead an
 * uncaught-exception handler writes filesDir/crash-log.txt (timestamp + stack,
 * never shown to the user) and opens the friendly CrashActivity.
 */
class ShreeHariApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Push.ensureChannels(this)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                File(filesDir, "crash-log.txt").appendText(
                    "\n--- $stamp thread=${thread.name} app=$APP_VERSION_NAME ---\n$sw\n")
            } catch (_: Exception) { }
            try {
                val intent = Intent(this, CrashActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TASK)
                }
                startActivity(intent)
            } catch (_: Exception) {
                previous?.uncaughtException(thread, error)
            }
            Process.killProcess(Process.myPid())
        }
    }
}

class CrashActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { CrashScreen() }
    }
}

@Composable
fun CrashScreen() {
    val ctx = LocalContext.current
    // Language from saved settings if readable; default Gujarati (app default).
    val gu = remember {
        try {
            val f = File(ctx.filesDir, "settings.json")
            if (f.exists()) org.json.JSONObject(f.readText()).optBoolean("gu", true) else true
        } catch (_: Exception) { true }
    }
    val s = remember(gu) { strings(gu) }
    C.dark = false
    MaterialTheme {
        Surface(Modifier.fillMaxSize(), color = C.Bg) {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                TeacherCharacter(
                    Modifier.fillMaxWidth().aspectRatio(1286f / 1018f),
                    R.drawable.empty_waiting)
                Spacer(Modifier.height(20.dp))
                Text(s.crashTitle, fontSize = 21.sp, lineHeight = 28.sp,
                    fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = C.Ink)
                Spacer(Modifier.height(8.dp))
                Text(s.crashSub, fontSize = 14.5.sp, lineHeight = 21.sp,
                    color = C.Muted, textAlign = TextAlign.Center)
                Spacer(Modifier.height(22.dp))
                PrimaryButton(s.restartApp, {
                    val intent = Intent(ctx, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    }
                    ctx.startActivity(intent)
                    (ctx as? ComponentActivity)?.finish()
                }, Modifier.fillMaxWidth(), icon = Ic.Refresh)
            }
        }
    }
}
