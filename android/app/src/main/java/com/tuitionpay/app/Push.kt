package com.tuitionpay.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.File

/**
 * Firebase Cloud Messaging prep (v1.4.1).
 *
 * The app builds and runs WITHOUT google-services.json: the google-services
 * Gradle plugin is applied only when that file exists (see app/build.gradle.kts),
 * and every Firebase call here is guarded by [firebaseReady]. Without the
 * file FirebaseApp never initialises, no token is fetched, nothing is
 * registered and nothing crashes — push simply stays off. Once
 * google-services.json (package com.tuitionpay.app) is dropped into
 * android/app/ and the app is rebuilt, token registration, foreground
 * banners, background notifications and tap deep-links all work as-is.
 */
data class PushBanner(val title: String, val body: String, val route: String)

object Push {
    const val CHANNEL_GENERAL = "tuitionpay_general"
    const val CHANNEL_SUPPORT = "tuitionpay_support"
    const val CHANNEL_ADMIN = "tuitionpay_admin"
    const val CHANNEL_UPDATES = "tuitionpay_updates"
    private val CHANNELS = setOf(CHANNEL_GENERAL, CHANNEL_SUPPORT, CHANNEL_ADMIN, CHANNEL_UPDATES)

    /** True while MainActivity is started; foreground pushes show a banner. */
    @Volatile var foreground = false
    /** Ask for POST_NOTIFICATIONS at most once per process. */
    var permissionAsked = false
    var banner by mutableStateOf<PushBanner?>(null)
    // The admin who just sent an all-users notification also receives the
    // push; suppress that echo (same title+body, 2 minutes) so it is not
    // shown back to the sender. Also dedupes repeat foreground banners.
    @Volatile private var ownTitle = ""
    @Volatile private var ownBody = ""
    @Volatile private var ownUntil = 0L
    @Volatile private var lastShownKey = ""
    @Volatile private var lastShownAt = 0L
    fun suppressOwn(title: String, body: String) {
        ownTitle = title; ownBody = body
        ownUntil = System.currentTimeMillis() + 120_000
        if (banner?.title == title && banner?.body == body) banner = null
    }
    fun isOwnEcho(title: String, body: String): Boolean =
        System.currentTimeMillis() < ownUntil && title == ownTitle && body == ownBody
    fun shouldShowForeground(title: String, body: String): Boolean {
        if (isOwnEcho(title, body)) return false
        val key = title + "\u0000" + body
        val now = System.currentTimeMillis()
        if (key == lastShownKey && now - lastShownAt < 60_000) return false
        lastShownKey = key; lastShownAt = now; return true
    }
    /** Deep-link route from a notification tap, consumed by App() after login. */
    var pendingRoute by mutableStateOf("")

    fun ensureChannels(ctx: Context) {
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            fun channel(id: String, name: String, desc: String) {
                nm.createNotificationChannel(NotificationChannel(
                    id, name, NotificationManager.IMPORTANCE_HIGH).apply { description = desc })
            }
            channel(CHANNEL_GENERAL, "TuitionPay", "General TuitionPay messages")
            channel(CHANNEL_SUPPORT, "Support replies", "Replies to your support messages")
            channel(CHANNEL_ADMIN, "Admin alerts", "New support reports for the admin")
            channel(CHANNEL_UPDATES, "App updates", "Maintenance and app update news")
        } catch (_: Exception) { }
    }

    /** False until google-services.json is added and the app rebuilt. */
    fun firebaseReady(ctx: Context): Boolean = try {
        FirebaseApp.getApps(ctx).isNotEmpty()
    } catch (_: Exception) { false }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("push", Context.MODE_PRIVATE)
    private fun cacheToken(ctx: Context, token: String) {
        try { prefs(ctx).edit().putString("fcmToken", token).apply() } catch (_: Exception) { }
    }
    fun cachedToken(ctx: Context): String = try {
        prefs(ctx).getString("fcmToken", "") ?: ""
    } catch (_: Exception) { "" }

    private fun postRegister(ctx: Context, serverUrl: String, authToken: String, fcmToken: String) {
        Thread {
            try {
                Api.fcmRegister(serverUrl, authToken, JSONObject()
                    .put("token", fcmToken).put("platform", "android")
                    .put("deviceModel", Build.MANUFACTURER + " " + Build.MODEL)
                    .put("appVersion", APP_VERSION_NAME))
            } catch (_: Exception) { /* offline etc: retried on next app start/login */ }
        }.start()
    }

    /** Fetch the FCM token and register it with the server (login/app start). */
    fun registerIfPossible(ctx: Context, vm: AppVm) {
        if (vm.demoMode || !vm.loggedIn || vm.serverUrl.isBlank() || vm.serverToken.isBlank()) return
        if (!firebaseReady(ctx)) return
        val appCtx = ctx.applicationContext
        val url = vm.serverUrl; val auth = vm.serverToken
        try {
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                try {
                    if (task.isSuccessful) {
                        val token = task.result ?: return@addOnCompleteListener
                        cacheToken(appCtx, token)
                        postRegister(appCtx, url, auth, token)
                    }
                } catch (_: Exception) { }
            }
        } catch (_: Exception) { }
    }

    /** Token rotated: cache it and re-register using the saved session. */
    fun onNewToken(ctx: Context, token: String) {
        cacheToken(ctx, token)
        try {
            val f = File(ctx.filesDir, "settings.json")
            if (!f.exists()) return
            val o = JSONObject(f.readText())
            if (!o.optBoolean("loggedIn") || o.optBoolean("demoMode")) return
            val url = o.optString("serverUrl").ifBlank { DEFAULT_SERVER_URL }
            val auth = o.optString("serverToken")
            if (auth.isNotBlank()) postRegister(ctx, url, auth, token)
        } catch (_: Exception) { }
    }

    /** Logout: stop pushes to this phone for the account that is leaving. */
    fun unregisterAsync(ctx: Context, vm: AppVm) {
        val token = cachedToken(ctx)
        if (token.isBlank() || vm.serverUrl.isBlank() || vm.serverToken.isBlank()) return
        val url = vm.serverUrl; val auth = vm.serverToken
        Thread {
            try { Api.fcmUnregister(url, auth, JSONObject().put("token", token)) }
            catch (_: Exception) { }
        }.start()
    }

    /** Whitelisted deep-link destination for a push route/type. */
    fun destination(route: String, isAdmin: Boolean): String = when (route) {
        "admin", "adminTickets", "adminNotify", "adminAppConfig" ->
            if (isAdmin) route else "home"
        "support", "support_reply" -> "contactDeveloper"
        "home", "students", "collect", "history", "more", "settings",
        "contactDeveloper", "reportProblem" -> route
        else -> "home"
    }

    fun routeFrom(data: Map<String, String>): String =
        data["route"]?.takeIf { it.isNotBlank() } ?: data["type"] ?: "home"

    /** Notification tap (cold start or already running): queue the route. */
    fun handleIntent(intent: Intent?) {
        val route = intent?.getStringExtra("route")?.takeIf { it.isNotBlank() }
            ?: intent?.getStringExtra("type")?.takeIf { it.isNotBlank() } ?: return
        pendingRoute = route
    }

    fun showSystemNotification(ctx: Context, title: String, body: String,
                               data: Map<String, String>) {
        try {
            ensureChannels(ctx)
            val route = routeFrom(data)
            val intent = Intent(ctx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra("route", route)
                putExtra("type", data["type"] ?: "")
            }
            val pending = PendingIntent.getActivity(ctx, route.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val channel = data["channel"]?.takeIf { it in CHANNELS } ?: CHANNEL_GENERAL
            val notif = NotificationCompat.Builder(ctx, channel)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(title.ifBlank { "TuitionPay" })
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pending)
                .build()
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm?.notify((System.currentTimeMillis() % Int.MAX_VALUE).toInt(), notif)
        } catch (_: Exception) { }
    }
}

class TuitionPayFcmService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        Push.onNewToken(applicationContext, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val title = message.notification?.title ?: message.data["title"] ?: "TuitionPay"
        val body = message.notification?.body ?: message.data["body"] ?: ""
        if (Push.foreground) {
            // App is open: one in-app banner (deduped, own echo suppressed).
            if (Push.shouldShowForeground(title, body))
                Push.banner = PushBanner(title, body, Push.routeFrom(message.data))
        } else if (!Push.isOwnEcho(title, body)) {
            Push.showSystemNotification(applicationContext, title, body, message.data)
        }
    }
}

/** Foreground push banner: tap opens the deep-link screen, X dismisses. */
@Composable
fun PushBannerBar(vm: AppVm, nav: Nav) {
    val b = Push.banner ?: return
    LaunchedEffect(b) { delay(7000); if (Push.banner == b) Push.banner = null }
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp)
        .background(C.GreenSoft, RoundedCornerShape(10.dp))
        .border(1.dp, C.GreenBorder, RoundedCornerShape(10.dp))
        .clickable {
            Push.banner = null
            if (vm.loggedIn) nav.go(Push.destination(b.route, vm.isAdmin))
        }
        .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Ic.Bell, null, Modifier.size(17.dp), tint = C.Green)
        Text(if (b.body.isBlank()) b.title else b.title + " — " + b.body,
            fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold,
            color = C.Green, modifier = Modifier.weight(1f),
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        IconButton(onClick = { Push.banner = null }, modifier = Modifier.size(40.dp)) {
            Icon(Ic.X, vm.s.close, Modifier.size(17.dp), tint = C.Green)
        }
    }
    Spacer(Modifier.height(10.dp))
}
