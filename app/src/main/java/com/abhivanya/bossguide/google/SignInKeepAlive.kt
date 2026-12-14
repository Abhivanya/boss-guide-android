package com.abhivanya.bossguide.google

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.abhivanya.bossguide.R
import com.abhivanya.bossguide.notify.Notifications

/**
 * Keeps Boss Guide awake while the Google sign-in is open in the browser.
 *
 * The sign-in reply comes back to a small server inside the app (see [LoopbackServer]). Once the
 * browser is in front, Android treats Boss Guide as a background app and, on Android 14 and later,
 * freezes it within seconds: the server can't answer, and the browser spins on localhost until it
 * times out. A foreground service ("Waiting for sign-in…" notification) stops Android from
 * freezing the app for as long as the sign-in is open.
 */
class SignInKeepAlive : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val label = intent?.getStringExtra(EXTRA_LABEL) ?: "Waiting for sign-in…"
        val notification = NotificationCompat.Builder(this, Notifications.CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_send)
            .setContentTitle(label)
            .setContentText("Finish signing in in the browser, then come back to Boss Guide.")
            .setOngoing(true)
            .setSilent(true)
            .build()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        return START_NOT_STICKY
    }

    companion object {
        private const val NOTIFICATION_ID = 4100
        private const val EXTRA_LABEL = "label"

        /** Runs [block] (a sign-in) with the app kept awake, and always lets go afterwards. */
        suspend fun <T> during(context: Context, label: String, block: suspend () -> T): T {
            val app = context.applicationContext
            val intent = Intent(app, SignInKeepAlive::class.java).putExtra(EXTRA_LABEL, label)
            // Started while the app is on screen (the user just tapped Connect), which Android allows.
            val started = runCatching { ContextCompat.startForegroundService(app, intent) }.isSuccess
            try {
                return block()
            } finally {
                if (started) app.stopService(intent)
            }
        }
    }
}
