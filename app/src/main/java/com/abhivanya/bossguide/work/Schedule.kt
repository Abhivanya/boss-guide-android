package com.abhivanya.bossguide.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.abhivanya.bossguide.BossGuideApp
import com.abhivanya.bossguide.data.Store
import com.abhivanya.bossguide.domain.ScheduleConfig
import com.abhivanya.bossguide.domain.zonedNow
import com.abhivanya.bossguide.net.ApiException
import com.abhivanya.bossguide.notify.Notifications
import java.util.concurrent.TimeUnit

/**
 * The phone's version of the server's clock check (services/scheduler.ts).
 *
 * Android does not wake an app at an exact minute without special permissions, so a background
 * check runs every 15 minutes. It runs the queue once per scheduled day, at the first check after
 * the scheduled time. Without catch-up it only runs within 2 hours of that time, so a phone that
 * was off all morning does not send at night.
 */
object Schedule {
    private const val WORK_NAME = "schedule-check"
    private const val LATE_LIMIT_MINUTES = 120

    /** The slot to run now, or null. Pure, so it can be tested. */
    fun dueSlot(schedule: ScheduleConfig, nowMs: Long = System.currentTimeMillis()): String? {
        if (!schedule.enabled) return null
        val now = zonedNow(schedule.timezone, nowMs)
        val weekday = now.dayOfWeek.value % 7 // Sun = 0, like the web desk
        if (weekday !in schedule.days) return null
        val scheduled = schedule.hour * 60 + schedule.minute
        val current = now.hour * 60 + now.minute
        if (current < scheduled) return null
        if (!schedule.catchUp && current - scheduled > LATE_LIMIT_MINUTES) return null
        val slot = "${now.toLocalDate()}-${schedule.hour}-${schedule.minute}"
        return if (schedule.lastRunSlot == slot) null else slot
    }

    fun ensure(context: Context) {
        val request = PeriodicWorkRequestBuilder<ScheduleWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Claims the slot first, so two checks can never send the same day twice. */
    suspend fun runIfDue(context: Context, store: Store, pipeline: Pipeline): Boolean {
        val slot = dueSlot(store.configNow().schedule) ?: return false
        store.saveConfig { it.copy(schedule = it.schedule.copy(lastRunSlot = slot)) }
        try {
            val result = pipeline.runQueue("schedule")
            val title = if (result.dryRun) "Dry run finished" else "Boss Guide sent your queue"
            Notifications.runFinished(context, title, result.summary + if (result.errors.isNotEmpty()) " ${result.errors.size} need a look." else "")
        } catch (e: ApiException) {
            if (e.code == "GOOGLE_RECONNECT") Notifications.reconnect(context)
            else Notifications.runFinished(context, "The scheduled run stopped", e.message.orEmpty())
        }
        return true
    }
}

class ScheduleWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as BossGuideApp).container
        c.store.load()
        c.google.load()
        runCatching { Schedule.runIfDue(applicationContext, c.store, c.pipeline) }
        runCatching { c.maintenance(applicationContext) }
        return Result.success()
    }
}
