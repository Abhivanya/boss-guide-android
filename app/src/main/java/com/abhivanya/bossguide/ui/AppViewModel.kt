package com.abhivanya.bossguide.ui

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.abhivanya.bossguide.BossGuideApp
import com.abhivanya.bossguide.data.ActivityEntry
import com.abhivanya.bossguide.data.RunRecord
import com.abhivanya.bossguide.data.SecretStore
import com.abhivanya.bossguide.domain.AppConfig
import com.abhivanya.bossguide.domain.NEW_SHEET_HEADERS
import com.abhivanya.bossguide.domain.NEW_SHEET_MAP
import com.abhivanya.bossguide.domain.SendKind
import com.abhivanya.bossguide.domain.StoredGuide
import com.abhivanya.bossguide.domain.absorbHeaders
import com.abhivanya.bossguide.domain.guessFromPost
import com.abhivanya.bossguide.domain.normalizeSpreadsheetId
import com.abhivanya.bossguide.net.ApiException
import com.abhivanya.bossguide.work.BatchPreview
import com.abhivanya.bossguide.work.Pipeline
import com.abhivanya.bossguide.work.UpdateInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/** The batch preview: every letter that would go out, and the jobs held back with the reason. */
data class PreviewState(
    val kind: SendKind,
    val ids: List<String>,
    val confirmRetry: Boolean,
    val loading: Boolean = true,
    val result: BatchPreview? = null,
    val error: String = "",
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val c = (app as BossGuideApp).container

    val jobs = c.store.jobs
    val config = c.store.config
    val runs = c.store.runs
    val activityVersion = c.store.activityVersion
    val account = c.google.account
    val reconnect = c.google.reconnect

    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val _googleAuthorizationRequests = MutableSharedFlow<PendingIntent>(extraBufferCapacity = 1)
    val googleAuthorizationRequests: SharedFlow<PendingIntent> = _googleAuthorizationRequests.asSharedFlow()

    /** A short label while something runs (top progress bar). */
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()

    /** The run shown in the progress sheet. */
    private val _activeRun = MutableStateFlow<RunRecord?>(null)
    val activeRun: StateFlow<RunRecord?> = _activeRun.asStateFlow()

    private val _preview = MutableStateFlow<PreviewState?>(null)
    val preview: StateFlow<PreviewState?> = _preview.asStateFlow()

    private val _openTarget = MutableStateFlow<String?>(null)
    val openTarget: StateFlow<String?> = _openTarget.asStateFlow()

    /** A job post shared into the app, waiting for the Add job form. */
    private val _shared = MutableStateFlow<Pipeline.NewJob?>(null)
    val shared: StateFlow<Pipeline.NewJob?> = _shared.asStateFlow()

    private val _update = MutableStateFlow<UpdateInfo?>(null)
    val update: StateFlow<UpdateInfo?> = _update.asStateFlow()

    private val _updateProgress = MutableStateFlow<Float?>(null)
    val updateProgress: StateFlow<Float?> = _updateProgress.asStateFlow()

    private var running: Job? = null

    init {
        viewModelScope.launch {
            c.store.load()
            c.google.load()
            _loaded.value = true
            // Same rule as the server's catch-up: a slot that passed while the app was closed runs now.
            runCatching { com.abhivanya.bossguide.work.Schedule.runIfDue(getApplication(), c.store, c.pipeline) }
        }
    }

    fun say(text: String) { _messages.tryEmit(text) }

    /** Runs [block] with a busy label; an error becomes a snackbar instead of a crash. */
    private fun task(label: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            _busy.value = label
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(e.message ?: "Something went wrong.")
            } finally {
                _busy.value = null
            }
        }
    }

    fun openTarget(target: String) { _openTarget.value = target }
    fun consumeOpenTarget() { _openTarget.value = null }

    fun sharedPost(subject: String, text: String) {
        val g = guessFromPost(subject, text)
        _shared.value = Pipeline.NewJob(
            company = g.company, role = g.role, location = g.location, jd = g.jd, emails = g.emails,
            applyLink = g.applyLink, source = g.source, salary = g.salary, workMode = g.workMode,
        )
    }

    fun consumeShared() { _shared.value = null }

    // ---- Google ----

    fun signIn() = task("Waiting for Google…") {
        val result = c.google.beginSignIn()
        if (result.hasResolution()) {
            val pendingIntent = result.pendingIntent
                ?: throw ApiException("GOOGLE_AUTH_FAILED", "Google did not provide an authorization prompt. Try again.")
            _googleAuthorizationRequests.emit(pendingIntent)
        } else {
            announceGoogleSignIn(c.google.completeSignIn(result))
        }
    }

    fun completeGoogleSignIn(intent: Intent?) = task("Finishing Google sign-in…") {
        announceGoogleSignIn(c.google.completeSignIn(intent))
    }

    fun cancelGoogleSignIn() {
        say("Google sign-in was cancelled.")
    }

    private fun announceGoogleSignIn(email: String) {
        val missing = c.google.missingScopes
        say(if (missing.isEmpty()) "Signed in as $email." else "Signed in as $email, but some permissions were not granted. Sign in again and allow Sheets and Gmail send.")
    }

    fun signOut() = task("Signing out…") {
        c.google.disconnect()
        say("Signed out of Google.")
    }

    // ---- Sheet ----

    fun connectSheet(link: String, tab: String, headerRow: Int, done: () -> Unit = {}) = task("Opening the sheet…") {
        val id = normalizeSpreadsheetId(link)
        if (id.isBlank()) throw ApiException("SHEET", "Paste the spreadsheet link.")
        val (title, names) = c.sheets.meta(id)
        val pickedTab = tab.trim().ifBlank { names.firstOrNull().orEmpty() }
        if (pickedTab !in names) throw ApiException("SHEET_TAB", "Connected to “$title”, but there is no tab named “$pickedTab”. Tabs: ${names.joinToString(", ")}.")
        var cfg = c.store.saveConfig { it.copy(sheet = it.sheet.copy(spreadsheetId = id, sheetName = pickedTab, headerRow = headerRow)) }
        val headers = c.sheets.headers(cfg)
        val absorbed = absorbHeaders(cfg.columns, headers)
        cfg = c.store.saveConfig {
            it.copy(
                columns = if (absorbed.changed) absorbed.columns else it.columns,
                meta = it.meta.copy(spreadsheetTitle = title, sheetNames = names, headers = headers),
            )
        }
        say("Connected to “$title” → $pickedTab. ${headers.count { h -> h.isNotBlank() }} columns.${if (absorbed.added.isNotEmpty()) " Picked up: ${absorbed.added.joinToString(", ")}." else ""}")
        done()
        sync()
    }

    /** "Create a jobs sheet for me": a new spreadsheet with every column the app uses. */
    fun createSheet() = task("Creating your jobs sheet…") {
        val id = c.sheets.create("Boss Guide jobs", "Jobs", NEW_SHEET_HEADERS)
        c.store.saveConfig {
            it.copy(
                sheet = it.sheet.copy(spreadsheetId = id, sheetName = "Jobs", headerRow = 1),
                columns = it.columns.copy(map = NEW_SHEET_MAP, extras = it.columns.extras.filter { e -> e.key !in listOf("salary", "work_mode") } +
                    listOf(com.abhivanya.bossguide.domain.ExtraColumn("salary", "Salary"), com.abhivanya.bossguide.domain.ExtraColumn("work_mode", "Work Mode"))),
                meta = it.meta.copy(spreadsheetTitle = "Boss Guide jobs", sheetNames = listOf("Jobs"), headers = NEW_SHEET_HEADERS),
            )
        }
        say("Created “Boss Guide jobs” in your Google Drive. Jobs you add here go onto it.")
        // Jobs added before there was a sheet go onto it now.
        if (jobs.value.any { it.pendingAppend }) sync()
    }

    fun openSheetInBrowser() {
        val id = config.value.sheet.spreadsheetId.ifBlank { return }
        getApplication<Application>().startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://docs.google.com/spreadsheets/d/$id")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    // ---- Runs ----

    fun sync() = runTracked("Syncing…") { onUpdate ->
        val result = c.pipeline.syncNow("manual", onUpdate)
        say(listOf(result.summary(), result.errors.firstOrNull().orEmpty()).filter { it.isNotEmpty() }.joinToString(" "))
    }

    fun runQueue(dryRun: Boolean? = null) = runTracked("Running the queue…") { onUpdate ->
        val result = c.pipeline.runQueue("manual", dryRun, onUpdate)
        say(result.summary)
    }

    private fun runTracked(label: String, block: suspend (suspend (RunRecord) -> Unit) -> Unit) {
        if (running?.isActive == true) { say("Something is already running. Wait for it, or stop it."); return }
        running = viewModelScope.launch {
            _busy.value = label
            try {
                block { run -> _activeRun.value = run }
            } catch (e: CancellationException) {
                say("Stopped.")
            } catch (e: Exception) {
                say(e.message ?: "The run failed.")
            } finally {
                _busy.value = null
            }
        }
    }

    fun stopRun() { running?.cancel() }

    fun showRun(run: RunRecord?) { _activeRun.value = run }

    // ---- Sending ----

    fun preview(ids: List<String>, kind: SendKind, confirmRetry: Boolean = false) {
        if (ids.isEmpty()) { say("Select at least one job."); return }
        _preview.value = PreviewState(kind, ids, confirmRetry)
        viewModelScope.launch {
            try {
                val result = c.pipeline.previewBatch(ids, kind, confirmRetry)
                _preview.value = _preview.value?.copy(loading = false, result = result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _preview.value = _preview.value?.copy(loading = false, error = e.message ?: "The letters could not be prepared.")
            }
        }
    }

    fun closePreview() { _preview.value = null }

    /** Sends the previewed letters (or prepares them, in dry run). */
    fun confirmPreview() {
        val state = _preview.value ?: return
        val ids = state.result?.letters?.map { it.job.id }.orEmpty()
        _preview.value = null
        if (ids.isEmpty()) return
        runTracked(if (state.kind == SendKind.APPLY) "Applying…" else "Following up…") { onUpdate ->
            val run = c.pipeline.sendSelected(ids, state.kind, state.confirmRetry, onUpdate)
            say(run.summary)
        }
    }

    fun clearSending(id: String) = task("Saving…") {
        c.pipeline.clearSending(id)
        say("Marked as not delivered. You can send it again.")
    }

    // ---- Jobs ----

    fun addJob(input: Pipeline.NewJob, applyNow: Boolean, done: (String) -> Unit) = task("Saving the job…") {
        if (input.company.isBlank() && input.role.isBlank()) throw ApiException("JOB", "Add at least the company or the role.")
        val (job, notice) = c.pipeline.addJob(input)
        say(notice)
        done(job.id)
        if (applyNow) preview(listOf(job.id), SendKind.APPLY)
    }

    fun updateJob(id: String, patch: Pipeline.Patch) = task("Saving…") {
        say(c.pipeline.updateJob(id, patch))
    }

    fun deleteJob(id: String) = task("Removing…") {
        c.pipeline.deleteJob(id)
        say("Removed from the phone. The sheet row was not touched.")
    }

    suspend fun activities(jobId: String? = null, kinds: List<String> = emptyList(), query: String = "", limit: Int = 200): List<ActivityEntry> =
        c.store.activities(jobId, kinds, query, limit)

    fun clearLog() = task("Clearing…") { c.store.clearActivity(); say("The activity log is empty.") }

    /** The letter a job would send, for the preview on the job screen. */
    suspend fun letterFor(jobId: String, kind: SendKind) = runCatching {
        val job = c.store.job(jobId) ?: throw ApiException("NOT_FOUND", "That job is gone.")
        c.letters.compose(config.value, job, kind, withAttachment = true)
    }

    // ---- Settings ----

    fun saveConfig(message: String = "Saved.", transform: (AppConfig) -> AppConfig) = task("Saving…") {
        c.store.saveConfig(transform)
        say(message)
    }

    fun saveSecret(name: String, value: String, message: String = "Saved.") = task("Saving…") {
        c.secrets.put(name, value.trim())
        say(message)
    }

    suspend fun hasSecret(name: String) = c.secrets.has(name)

    fun verifyEmail() = task("Checking…") { say(c.mailer.verify(config.value)) }

    fun testEmail(to: String) = task("Sending a test…") {
        val address = to.trim().ifBlank { account.value ?: config.value.profile.email }
        if (address.isBlank()) throw ApiException("TEST", "Enter the address that should receive the test.")
        c.pipeline.lock.withLock { c.pipeline.testEmail(address) }
        say("Test email sent to $address.")
    }

    fun setDefaultResume(uri: Uri) = task("Saving the resume…") { say("Default resume: ${c.resumes.setDefault(uri)}.") }
    fun removeDefaultResume() = task("Removing…") { c.resumes.removeDefault(); say("Default resume removed.") }
    fun addResume(uri: Uri, label: String) = task("Saving the resume…") { say("Added “${c.resumes.addToLibrary(uri, label).name}”.") }
    fun removeResume(id: String) = task("Removing…") { c.resumes.removeFromLibrary(id); say("Resume removed.") }

    /** Opens a resume (the file, or the PDF the job would get) in a viewer. */
    fun viewResume(jobId: String?) = task("Opening the resume…") {
        val context = getApplication<Application>()
        val cfg = config.value
        val job = jobId?.let { c.store.job(it) }
        val attachment = if (job != null) c.resumes.resumeFor(cfg, job)
        else c.resumes.resumeFor(cfg, com.abhivanya.bossguide.domain.Job(id = "preview", sheetKey = "preview", resumePick = "default"))
        val dir = java.io.File(context.cacheDir, "previews").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val file = java.io.File(dir, com.abhivanya.bossguide.mail.Mime.attachmentName(attachment.filename)).apply { writeBytes(attachment.content) }
        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        context.startActivity(
            Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, attachment.contentType).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Open resume")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    fun importDesk(url: String, password: String, done: () -> Unit) = task("Importing from the web desk…") {
        val result = c.deskImport.run(url, password) { _busy.value = it }
        say("Imported ${result.jobs} jobs and ${result.resumes} resume file${if (result.resumes == 1) "" else "s"}. ${result.notes.joinToString(" ")}")
        done()
        if (config.value.sheet.spreadsheetId.isNotBlank() && account.value != null) sync()
    }

    suspend fun deskUrl(): String = c.store.kv(com.abhivanya.bossguide.data.Store.KEY_DESK_URL).orEmpty()

    /** Settings as a JSON file (no passwords), the same shape as the web desk's settings. */
    fun exportSettings(uri: Uri) = task("Exporting…") {
        getApplication<Application>().contentResolver.openOutputStream(uri)?.use { it.write(config.value.encode().toByteArray()) }
            ?: throw ApiException("EXPORT", "That file could not be written.")
        say("Settings exported. Passwords and keys are not in the file.")
    }

    fun importSettings(uri: Uri) = task("Importing…") {
        val text = getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: throw ApiException("IMPORT", "That file could not be read.")
        val root = runCatching { com.abhivanya.bossguide.net.Http.json.parseToJsonElement(text) }.getOrNull()
            ?: throw ApiException("IMPORT", "That file is not Boss Guide settings.")
        // Accept the phone's own export, or the web desk's {"settings": {...}} answer.
        val body = (root as? kotlinx.serialization.json.JsonObject)?.get("settings") ?: root
        val imported = AppConfig.json.decodeFromJsonElement(AppConfig.serializer(), body).normalized()
        val keep = config.value
        c.store.saveConfig { imported.copy(schedule = imported.schedule.copy(lastRunSlot = keep.schedule.lastRunSlot), meta = keep.meta) }
        say("Settings imported.")
    }

    // ---- Interview prep ----

    suspend fun guide(jobId: String): StoredGuide? = c.prep.load(jobId)

    fun writeGuide(jobId: String, done: (StoredGuide) -> Unit) = task("Writing the interview guide…") {
        val job = c.store.job(jobId) ?: throw ApiException("NOT_FOUND", "That job is gone.")
        done(c.prep.generate(job) { _busy.value = it })
    }

    fun markPracticed(jobId: String, itemId: String, practiced: Boolean, done: (StoredGuide) -> Unit) = task("Saving…") {
        done(c.prep.markPracticed(jobId, itemId, practiced))
    }

    suspend fun guideIds(): Set<String> = c.store.guideIds()

    // ---- Updates ----

    fun checkUpdate(quiet: Boolean = false) = task("Checking for updates…") {
        val info = try { c.updater.check() } catch (e: ApiException) { if (quiet) return@task else throw e }
        _update.value = info
        if (info == null && !quiet) say("You have the newest version.")
    }

    fun installUpdate() {
        val info = _update.value ?: return
        if (!c.updater.canInstall()) {
            say("Allow Boss Guide to install updates, then tap Update again.")
            c.updater.openInstallPermission()
            return
        }
        task("Downloading the update…") {
            _updateProgress.value = 0f
            try {
                val file = c.updater.download(info) { _updateProgress.value = it }
                c.updater.install(file)
            } finally {
                _updateProgress.value = null
            }
        }
    }

    companion object {
        val SECRET_AI = SecretStore.AI_KEY
    }
}
