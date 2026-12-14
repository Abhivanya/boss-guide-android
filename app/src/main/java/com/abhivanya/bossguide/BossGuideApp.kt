package com.abhivanya.bossguide

import android.app.Application
import android.content.Context
import com.abhivanya.bossguide.data.SecretStore
import com.abhivanya.bossguide.data.Store
import com.abhivanya.bossguide.google.GoogleAuth
import com.abhivanya.bossguide.google.SheetsApi
import com.abhivanya.bossguide.mail.Mailer
import com.abhivanya.bossguide.net.ApiException
import com.abhivanya.bossguide.notify.Notifications
import com.abhivanya.bossguide.work.DeskImport
import com.abhivanya.bossguide.work.Letters
import com.abhivanya.bossguide.work.Pipeline
import com.abhivanya.bossguide.work.PrepWriter
import com.abhivanya.bossguide.work.Resumes
import com.abhivanya.bossguide.work.Schedule
import com.abhivanya.bossguide.work.Sync
import com.abhivanya.bossguide.work.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class BossGuideApp : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        installCrashCatcher()
        container = AppContainer(this)
        Notifications.createChannels(this)
        Schedule.ensure(this)
        appScope.launch {
            container.store.load()
            container.google.load()
            reportLastCrash()
        }
    }

    /** A crash kills the process before anything async can finish, so the trace goes to a file first. */
    private fun installCrashCatcher() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                File(filesDir, CRASH_FILE).writeText(
                    "App crashed on thread \"${thread.name}\" (version ${BuildConfig.VERSION_NAME})\n" + error.stackTraceToString().take(3800),
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

    private suspend fun reportLastCrash() {
        val file = File(filesDir, CRASH_FILE)
        if (!file.exists()) return
        runCatching { container.store.addActivity(null, "error", "The app closed unexpectedly last time.", file.readText()) }
        file.delete()
    }

    private companion object {
        const val CRASH_FILE = "last-crash.txt"
    }
}

/** Hand-written dependency container: no reflection, no annotation processing at startup. */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    val store by lazy { Store(appContext) }
    val secrets by lazy { SecretStore(store) }
    val google by lazy { GoogleAuth(appContext, store, secrets) }
    val sheets by lazy { SheetsApi(google) }
    val mailer by lazy { Mailer(google, secrets) }
    val resumes by lazy { Resumes(appContext, store) }
    val letters by lazy { Letters(resumes, secrets) }
    val sync by lazy { Sync(store, sheets) }
    val pipeline by lazy { Pipeline(store, sheets, letters, mailer, sync) }
    val deskImport by lazy { DeskImport(store, resumes) }
    val updater by lazy { Updater(appContext) }
    val prep by lazy { PrepWriter(store, secrets) }

    /** Daily housekeeping from the background check: trim logs, keep the sign-in alive, look for updates. */
    suspend fun maintenance(context: Context) {
        val today = java.time.LocalDate.now().toString()
        if (store.kv("maintenance_day") == today) return
        store.putKv("maintenance_day", today)
        runCatching { store.pruneActivity() }
        if (google.account.value != null) {
            try {
                google.accessToken(forceRefresh = true)
            } catch (e: ApiException) {
                if (e.code == "GOOGLE_RECONNECT") Notifications.reconnect(context)
            }
        }
        runCatching { updater.check() }.getOrNull()?.let { info ->
            if (store.kv("update_notified") != info.versionName) {
                store.putKv("update_notified", info.versionName)
                Notifications.updateReady(context, info.versionName)
            }
        }
    }
}
