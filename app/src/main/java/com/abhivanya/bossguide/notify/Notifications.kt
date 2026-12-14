package com.abhivanya.bossguide.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.abhivanya.bossguide.MainActivity
import com.abhivanya.bossguide.R

object Notifications {
    const val CHANNEL_PROGRESS = "progress"
    const val CHANNEL_RESULTS = "results"
    const val CHANNEL_ACCOUNT = "account"

    private const val ID_RUN = 5001
    private const val ID_RECONNECT = 5002
    private const val ID_UPDATE = 5003

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannels(listOf(
            NotificationChannel(CHANNEL_PROGRESS, "Sign-in and sending", NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(CHANNEL_RESULTS, "Run results", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(CHANNEL_ACCOUNT, "Google account", NotificationManager.IMPORTANCE_HIGH),
        ))
    }

    fun runFinished(context: Context, title: String, text: String) =
        post(context, ID_RUN, CHANNEL_RESULTS, title, text, MainActivity.OPEN_RUNS)

    fun reconnect(context: Context) =
        post(context, ID_RECONNECT, CHANNEL_ACCOUNT, "Reconnect Google", "Google ended the sign-in. Open Boss Guide and tap Reconnect so sending keeps working.", MainActivity.OPEN_ACCOUNT)

    fun updateReady(context: Context, version: String) =
        post(context, ID_UPDATE, CHANNEL_RESULTS, "Boss Guide update", "Version $version is ready. Tap to update; your jobs and settings stay.", MainActivity.OPEN_UPDATE)

    private fun post(context: Context, id: Int, channel: String, title: String, text: String, open: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_OPEN, open)
        val pending = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_send)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(id, notification) }
    }
}
