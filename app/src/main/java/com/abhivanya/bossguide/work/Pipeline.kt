package com.abhivanya.bossguide.work

import com.abhivanya.bossguide.data.RunRecord
import com.abhivanya.bossguide.data.RunStep
import com.abhivanya.bossguide.data.Store
import com.abhivanya.bossguide.domain.AppConfig
import com.abhivanya.bossguide.domain.Job
import com.abhivanya.bossguide.domain.SendKind
import com.abhivanya.bossguide.domain.calendarDay
import com.abhivanya.bossguide.domain.canonicalStatus
import com.abhivanya.bossguide.domain.followGateFor
import com.abhivanya.bossguide.domain.jobFingerprint
import com.abhivanya.bossguide.domain.matchesStatus
import com.abhivanya.bossguide.domain.normalizeDate
import com.abhivanya.bossguide.domain.parseEmails
import com.abhivanya.bossguide.domain.priorityRank
import com.abhivanya.bossguide.domain.samePosting
import com.abhivanya.bossguide.domain.sendBlock
import com.abhivanya.bossguide.domain.sendDecisionFor
import com.abhivanya.bossguide.domain.startOfZonedDay
import com.abhivanya.bossguide.google.SheetsApi
import com.abhivanya.bossguide.mail.Mailer
import com.abhivanya.bossguide.mail.OutboundMail
import com.abhivanya.bossguide.net.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/** A send that was refused by the rules (the web desk's 409): skipped, not failed. */
class BlockedException(message: String) : ApiException("BLOCKED", message, 409)

data class SendResult(val sent: Boolean, val dryRun: Boolean, val summary: String, val letter: ComposedLetter)

data class PreparedLetter(val job: Job, val letter: ComposedLetter)

data class HeldJob(val job: Job, val reason: String)

data class BatchPreview(val dryRun: Boolean, val letters: List<PreparedLetter>, val held: List<HeldJob>)

data class QueueResult(val dryRun: Boolean, val sync: SyncResult?, val applied: Int, val followedUp: Int, val skipped: Int, val errors: List<String>, val summary: String)

private const val MISSING_EMAIL = "Add a contact email before this job can be sent."
private const val SELECTED_LIMIT = 40

/**
 * Sends one application or follow-up, runs a selected batch, and runs the daily queue
 * (services/pipeline.ts). A dry run prepares the letter and records it, but does not send or
 * change the status.
 */
class Pipeline(
    private val store: Store,
    private val sheets: SheetsApi,
    private val letters: Letters,
    private val mailer: Mailer,
    private val sync: Sync,
) {
    /** One send or run at a time, like the server's lock. */
    val lock = Mutex()

    // ---- One job ----

    suspend fun send(
        id: String,
        kind: SendKind,
        dryRun: Boolean,
        confirmRetry: Boolean = false,
        step: suspend (String, String, String) -> Unit = { _, _, _ -> },
    ): SendResult {
        val config = store.configNow()
        val job = store.job(id) ?: throw ApiException("NOT_FOUND", "That job is no longer on the phone.")
        val who = job.label
        step("check", "active", "Checking $who.")
        if (job.missingFromSheet) throw ApiException("MISSING", "This row is no longer on the sheet. Sync again after it is back.")
        if (kind == SendKind.FOLLOW_UP) {
            val gate = followGateFor(job, config)
            if (!gate.ready) throw ApiException("FOLLOW_CLOSED", gate.wait.ifBlank { "This follow-up is not open yet." })
        }
        val now = System.currentTimeMillis()
        val block = sendBlock(kind, job, config.statuses.applyWhen, config.templates.maxFollowUps, now, confirmRetry, twinsOf(job))
        if (block != null) {
            store.addActivity(id, "duplicate", block)
            if (block.contains("did not finish") || block.contains("another row")) store.updateJob(id) { it.copy(lastError = block) }
            throw BlockedException(block)
        }
        if (kind == SendKind.APPLY) {
            val decision = sendDecisionFor(job, config)
            if (!decision.ok) {
                val message = decision.reasons.joinToString(" ")
                store.updateJob(id) { it.copy(lastError = message) }
                throw BlockedException(message)
            }
        }
        store.updateJob(id) { it.copy(sendingAt = now) }
        step("check", "done", "$who can be emailed.")
        step("letter", "active", "Writing the letter and attaching the resume.")

        val letter = try {
            letters.compose(config, job, kind)
        } catch (e: Exception) {
            if (e is CancellationException) { store.updateJob(id) { it.copy(sendingAt = null) }; throw e }
            val message = e.message ?: "The letter could not be prepared."
            store.updateJob(id) { it.copy(sendingAt = null, lastError = message) }
            store.addActivity(id, "error", message)
            throw ApiException("LETTER", message)
        }
        step("letter", "done", "Subject: ${letter.subject}. To ${letter.to.joinToString(", ")}.")

        if (dryRun) {
            val summary = if (kind == SendKind.APPLY) "Dry run. Would email ${letter.to.joinToString(", ")} about $who."
            else "Dry run. Would follow up with ${letter.to.joinToString(", ")} about $who."
            store.updateJob(id) { it.copy(sendingAt = null) }
            store.addActivity(id, "email_dry_run", summary, letter.detail())
            step("send", "done", summary)
            step("sheet", "skipped", "A dry run does not change the sheet.")
            return SendResult(false, true, summary, letter)
        }

        step("send", "active", "Sending the email to ${letter.to.joinToString(", ")}.")
        try {
            mailer.deliver(config, OutboundMail(letter.to, letter.cc, letter.subject, letter.text, listOfNotNull(letter.attachment)))
        } catch (e: Exception) {
            // Cancelled mid-send: we can't know if it went out, so sendingAt stays and a retry must be confirmed.
            if (e is CancellationException) throw e
            val message = e.message ?: "The email could not be sent."
            store.updateJob(id) { it.copy(sendingAt = null, lastError = message) }
            store.addActivity(id, "error", message, letter.detail())
            throw ApiException("SEND", message)
        }
        step("send", "done", "Sent to ${letter.to.first()}.")
        step("sheet", "active", "Writing the status back to the sheet.")

        val sentAt = System.currentTimeMillis()
        val zone = config.schedule.timezone
        val today = calendarDay(zone, sentAt)
        if (kind == SendKind.APPLY) {
            val status = config.statuses.afterApply
            val followUpOn = calendarDay(zone, sentAt, config.templates.followUpAfterDays)
            store.updateJob(id) {
                it.copy(status = status, ownedTracking = true, appliedAt = sentAt, sendingAt = null, lastEmailAt = sentAt,
                    followUpAt = startOfZonedDay(followUpOn, zone), lastError = "")
            }
            val sheetNote = rememberOnSheet(id, listOf(
                "status" to status, "appliedAt" to today, "lastEmailAt" to today, "followUpAt" to followUpOn,
                "followUpCount" to job.followUpCount.toString(), "lastError" to "",
            ), status)
            store.addActivity(id, "email", "Applied to $who.", listOf(letter.detail(), sheetNote).filter { it.isNotBlank() }.joinToString("\n\n"))
            val summary = if (sheetNote.isNotBlank()) "Sent to ${letter.to.first()}. $sheetNote" else "Sent to ${letter.to.first()}."
            step("sheet", if (sheetNote.startsWith("Email was sent, but")) "failed" else "done", sheetNote.ifBlank { "The status is on the sheet." })
            return SendResult(true, false, summary, letter)
        }

        val nextCount = job.followUpCount + 1
        val status = config.statuses.afterFollowUp
        val followUpOn = if (nextCount < config.templates.maxFollowUps) calendarDay(zone, sentAt, config.templates.followUpAfterDays) else ""
        store.updateJob(id) {
            it.copy(status = status, ownedTracking = true, sendingAt = null, lastEmailAt = sentAt, followUpCount = nextCount,
                followUpAt = if (followUpOn.isNotEmpty()) startOfZonedDay(followUpOn, zone) else null, lastError = "")
        }
        val sheetNote = rememberOnSheet(id, listOf(
            "status" to status, "lastEmailAt" to today, "followUpAt" to followUpOn, "followUpCount" to nextCount.toString(), "lastError" to "",
        ), status)
        store.addActivity(id, "follow_up", "Follow-up $nextCount sent for $who.", listOf(letter.detail(), sheetNote).filter { it.isNotBlank() }.joinToString("\n\n"))
        val summary = if (sheetNote.isNotBlank()) "Follow-up sent to ${letter.to.first()}. $sheetNote" else "Follow-up sent to ${letter.to.first()}."
        step("sheet", if (sheetNote.startsWith("Email was sent, but")) "failed" else "done", sheetNote.ifBlank { "The status is on the sheet." })
        return SendResult(true, false, summary, letter)
    }

    private suspend fun rememberOnSheet(id: String, writes: List<Pair<String, String>>, status: String): String {
        val config = store.configNow()
        val job = store.job(id) ?: return ""
        if (config.sheet.spreadsheetId.isBlank() || job.pendingAppend || job.sheetRow <= 0) {
            return "The sheet is not connected for this job, so the status was saved on the phone. It will be written on the next sync."
        }
        return try {
            val skipped = sheets.writeMappedFields(config, job.sheetRow, writes)
            store.updateJob(id) { it.copy(agreedStatus = status, lastError = "") }
            if (skipped.isNotEmpty()) "Some columns were not on the sheet: ${skipped.joinToString(", ")}." else ""
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            val message = "Email was sent, but the sheet was not updated. ${e.message}"
            store.updateJob(id) { it.copy(lastError = message) }
            message
        }
    }

    private fun twinsOf(job: Job): List<Job> {
        val print = job.fingerprint.ifBlank { jobFingerprint(job) }
        if (print.isEmpty()) return emptyList()
        return store.jobs.value.filter { it.id != job.id && (it.fingerprint.ifBlank { jobFingerprint(it) }) == print && samePosting(job, it) }
    }

    // ---- Several jobs, chosen by hand ----

    private fun ranked(ids: Collection<String>): List<Job> {
        val wanted = ids.toSet()
        return store.jobs.value.filter { it.id in wanted }.sortedWith(compareBy<Job> { priorityRank(it.priority) }.thenBy { it.sheetRow })
    }

    /** The letters a manual apply or follow-up would send, before anything is delivered. */
    suspend fun previewBatch(ids: Collection<String>, kind: SendKind, confirmRetry: Boolean = false): BatchPreview {
        if (ids.isEmpty()) throw ApiException("EMPTY", "Select at least one job.")
        val config = store.configNow()
        val now = System.currentTimeMillis()
        val prepared = mutableListOf<PreparedLetter>()
        val held = mutableListOf<HeldJob>()
        for (job in ranked(ids)) {
            if (job.missingFromSheet) { held += HeldJob(job, "This row is no longer on the sheet."); continue }
            if (parseEmails(job.emailsRaw).isEmpty()) {
                held += HeldJob(job, if (kind == SendKind.FOLLOW_UP) "Add a contact email before a follow-up can be sent." else MISSING_EMAIL)
                continue
            }
            if (kind == SendKind.FOLLOW_UP) {
                val gate = followGateFor(job, config, now)
                if (!gate.ready) { held += HeldJob(job, gate.wait.ifBlank { "This follow-up is not open yet." }); continue }
            }
            val block = sendBlock(kind, job, config.statuses.applyWhen, config.templates.maxFollowUps, now, confirmRetry, twinsOf(job))
            if (block != null) { held += HeldJob(job, block); continue }
            if (kind == SendKind.APPLY) {
                val decision = sendDecisionFor(job, config)
                if (!decision.ok) { held += HeldJob(job, decision.reasons.joinToString(" ")); continue }
            }
            if (prepared.size >= SELECTED_LIMIT) { held += HeldJob(job, "This round sends 40 jobs. Select it again to continue."); continue }
            try {
                prepared += PreparedLetter(job, letters.compose(config, job, kind))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                held += HeldJob(job, e.message ?: "The letter could not be prepared.")
            }
        }
        return BatchPreview(config.schedule.dryRun, prepared, held)
    }

    /** Sends the chosen jobs one by one, reporting each step. Returns the finished run. */
    suspend fun sendSelected(
        ids: Collection<String>,
        kind: SendKind,
        confirmRetry: Boolean,
        onUpdate: suspend (RunRecord) -> Unit = {},
    ): RunRecord = lock.withLock {
        val config = store.configNow()
        val dryRun = config.schedule.dryRun
        val following = kind == SendKind.FOLLOW_UP
        val jobs = ranked(ids).take(SELECTED_LIMIT)
        var steps = jobs.map { RunStep(it.id, it.label, "waiting", "") }
        var run = store.startRun(if (following) "follow" else "apply", "manual",
            "${if (following) "Starting follow-ups" else "Starting auto apply"} for ${jobs.size} job${if (jobs.size == 1) "" else "s"}.", steps)
        suspend fun publish(status: String = "running", finished: Boolean = false) {
            run = store.saveRun(run.copy(status = status, summary = progressSummary(steps, dryRun, following), steps = steps,
                finishedAt = if (finished) System.currentTimeMillis() else null))
            onUpdate(run)
        }
        fun mark(id: String, state: String, message: String) {
            steps = steps.map { if (it.id == id) it.copy(state = state, message = message) else it }
        }
        try {
            for (job in jobs) {
                mark(job.id, "sending", if (following) "Writing the follow-up and sending the email." else "Writing the letter and sending the email.")
                publish()
                try {
                    val result = send(job.id, kind, dryRun, confirmRetry)
                    mark(job.id, if (dryRun) "prepared" else "sent", result.summary)
                } catch (e: BlockedException) {
                    mark(job.id, "skipped", e.message.orEmpty())
                } catch (e: ApiException) {
                    mark(job.id, "failed", e.message.orEmpty())
                }
                publish()
            }
            val attention = steps.any { it.state == "failed" || it.state == "skipped" }
            publish(if (attention) "attention" else "ok", finished = true)
        } catch (e: CancellationException) {
            steps = steps.map { if (it.state == "sending" || it.state == "waiting") it.copy(state = "skipped", message = "Stopped.") else it }
            run = store.saveRun(run.copy(status = "error", summary = "Stopped.", steps = steps, finishedAt = System.currentTimeMillis()))
            throw e
        }
        run
    }

    private fun progressSummary(steps: List<RunStep>, dryRun: Boolean, following: Boolean): String {
        val current = steps.firstOrNull { it.state == "sending" }
        val sent = steps.count { it.state == "sent" || it.state == "prepared" }
        val failed = steps.count { it.state == "failed" }
        val skipped = steps.count { it.state == "skipped" }
        val finished = sent + failed + skipped
        if (current != null) return "${if (following) "Following up on" else "Applying to"} ${current.label}. $finished of ${steps.size} finished."
        if (finished < steps.size) return "${if (following) "Starting follow-ups" else "Starting auto apply"} for ${steps.size} jobs."
        return listOf(
            if (dryRun) "Dry run finished." else if (following) "Follow-ups finished." else "Auto apply finished.",
            if (following) "$sent followed up." else "$sent applied.",
            if (failed > 0) "$failed failed." else "",
            if (skipped > 0) "$skipped skipped." else "",
        ).filter { it.isNotEmpty() }.joinToString(" ")
    }

    // ---- The scheduled queue ----

    suspend fun runQueue(trigger: String, dryRunOverride: Boolean? = null, onUpdate: suspend (RunRecord) -> Unit = {}): QueueResult = lock.withLock {
        val config = store.configNow()
        val dryRun = dryRunOverride ?: config.schedule.dryRun
        val s = config.schedule
        val canSync = s.syncBeforeRun && config.sheet.spreadsheetId.isNotBlank()
        var steps = buildList {
            if (canSync) add(RunStep("sync", "Sync", "waiting", "Waiting to read the sheet."))
            if (s.applyEnabled) add(RunStep("apply", "Apply", "waiting", if (dryRun) "Waiting to prepare application letters." else "Waiting to send applications."))
            if (s.followUpEnabled) add(RunStep("follow", "Follow-up", "waiting", if (dryRun) "Waiting to prepare follow-ups." else "Waiting to send follow-ups."))
            if (isEmpty()) add(RunStep("queue", "Queue", "done", "Sync, applications, and follow-ups are turned off in Settings."))
        }
        var run = store.startRun("queue", trigger, if (dryRun) "Running the queue as a dry run." else "Running the queue.", steps)
        suspend fun upsert(step: RunStep, summary: String) {
            steps = if (steps.any { it.id == step.id }) steps.map { if (it.id == step.id) step else it } else steps + step
            run = store.saveRun(run.copy(summary = summary, steps = steps))
            onUpdate(run)
        }
        val errors = mutableListOf<String>()
        var syncResult: SyncResult? = null
        var applied = 0
        var followed = 0
        var skipped = 0
        try {
            if (canSync) {
                upsert(RunStep("sync", "Sync", "active", "Reading the sheet."), "Reading the sheet.")
                try {
                    val result = sync.run { message -> upsert(RunStep("sync", "Sync", "active", message), message) }
                    syncResult = result
                    errors += result.errors
                    val message = listOf(result.summary(), result.errors.firstOrNull().orEmpty()).filter { it.isNotEmpty() }.joinToString(" ")
                    upsert(RunStep("sync", "Sync", if (result.errors.isEmpty()) "done" else "failed", message), message)
                } catch (e: ApiException) {
                    errors += e.message.orEmpty()
                    upsert(RunStep("sync", "Sync", "failed", "${e.message} The queue used the jobs already on the phone."), e.message.orEmpty())
                }
            }
            if (s.applyEnabled) {
                upsert(RunStep("apply", "Apply", "active", if (dryRun) "Preparing application letters." else "Sending applications."), "Applying.")
                val now = store.configNow()
                val ready = store.jobs.value.filter { !it.missingFromSheet && matchesStatus(it.status, now.statuses.applyWhen) }
                    .sortedWith(compareBy<Job> { priorityRank(it.priority) }.thenBy { it.sheetRow })
                var handled = 0
                var failures = 0
                for (job in ready) {
                    if (!sendDecisionFor(job, now).ok) { skipped += 1; continue }
                    if (parseEmails(job.emailsRaw).isEmpty()) {
                        if (job.lastError != MISSING_EMAIL) store.updateJob(job.id) { it.copy(lastError = MISSING_EMAIL) }
                        continue
                    }
                    if (handled >= s.maxAppliesPerRun) break
                    upsert(RunStep(job.id, "Applying", "active", "Writing the letter for ${job.label}."), "Applying to ${job.label}.")
                    try {
                        val result = send(job.id, SendKind.APPLY, dryRun)
                        handled += 1
                        upsert(RunStep(job.id, if (dryRun) "Prepared" else "Applied", "done", result.summary), result.summary)
                    } catch (e: BlockedException) {
                        skipped += 1
                        upsert(RunStep(job.id, "Skipped", "skipped", "${job.label}. ${e.message}"), e.message.orEmpty())
                    } catch (e: ApiException) {
                        failures += 1
                        errors += "${job.label}. ${e.message}"
                        upsert(RunStep(job.id, "Failed", "failed", "${job.label}. ${e.message}"), e.message.orEmpty())
                    }
                }
                applied = handled
                val message = listOf(
                    "$handled application${if (handled == 1) "" else "s"}.",
                    if (skipped > 0) "$skipped skipped by the filters." else "",
                    if (failures > 0) "$failures failed." else "",
                ).filter { it.isNotEmpty() }.joinToString(" ")
                upsert(RunStep("apply", "Apply", if (failures > 0) "failed" else "done", message), message)
            }
            if (s.followUpEnabled) {
                upsert(RunStep("follow", "Follow-up", "active", if (dryRun) "Preparing follow-ups." else "Sending follow-ups."), "Following up.")
                val now = store.configNow()
                val due = store.jobs.value
                    .filter { !it.missingFromSheet && it.followUpCount < now.templates.maxFollowUps && followGateFor(it, now).ready }
                    .sortedBy { it.followUpAt ?: it.appliedAt ?: 0L }
                var failures = 0
                for (job in due.take(s.maxFollowUpsPerRun)) {
                    val stepId = "follow-${job.id}"
                    upsert(RunStep(stepId, "Following up", "active", "Writing the follow-up for ${job.label}."), "Following up on ${job.label}.")
                    try {
                        val result = send(job.id, SendKind.FOLLOW_UP, dryRun)
                        followed += 1
                        upsert(RunStep(stepId, if (dryRun) "Prepared" else "Followed up", "done", result.summary), result.summary)
                    } catch (e: BlockedException) {
                        upsert(RunStep(stepId, "Skipped", "skipped", "${job.label}. ${e.message}"), e.message.orEmpty())
                    } catch (e: ApiException) {
                        failures += 1
                        errors += "${job.label}. ${e.message}"
                        upsert(RunStep(stepId, "Failed", "failed", "${job.label}. ${e.message}"), e.message.orEmpty())
                    }
                }
                val message = listOf("$followed follow-up${if (followed == 1) "" else "s"}.", if (failures > 0) "$failures failed." else "").filter { it.isNotEmpty() }.joinToString(" ")
                upsert(RunStep("follow", "Follow-up", if (failures > 0) "failed" else "done", message), message)
            }
            val summary = listOf(
                if (dryRun) "Dry run." else "Sent.",
                syncResult?.let { "${it.created} new, ${it.updated} updated." } ?: "Sheet was not synced.",
                "$applied application${if (applied == 1) "" else "s"}.",
                "$followed follow-up${if (followed == 1) "" else "s"}.",
                if (skipped > 0) "$skipped skipped by the send filters." else "",
            ).filter { it.isNotEmpty() }.joinToString(" ")
            run = store.saveRun(run.copy(status = if (errors.isEmpty()) "ok" else "attention", summary = summary, steps = steps, finishedAt = System.currentTimeMillis()))
            onUpdate(run)
            QueueResult(dryRun, syncResult, applied, followed, skipped, errors, summary)
        } catch (e: Exception) {
            val message = if (e is CancellationException) "Stopped." else e.message ?: "The run failed."
            steps = steps.map { if (it.state == "active") it.copy(state = "failed", message = message) else it }
            run = store.saveRun(run.copy(status = "error", summary = message, steps = steps, finishedAt = System.currentTimeMillis()))
            onUpdate(run)
            throw e
        }
    }

    /** Sync on its own, recorded as a run. */
    suspend fun syncNow(trigger: String = "manual", onUpdate: suspend (RunRecord) -> Unit = {}): SyncResult = lock.withLock {
        var run = store.startRun("sync", trigger, "Reading the sheet.", listOf(RunStep("sync", "Sync", "active", "Reading the sheet.")))
        try {
            val result = sync.run { message ->
                run = store.saveRun(run.copy(summary = message, steps = listOf(RunStep("sync", "Sync", "active", message))))
                onUpdate(run)
            }
            val details = (listOf(result.summary()) + result.warnings + result.errors).joinToString(" ")
            run = store.saveRun(run.copy(status = if (result.errors.isEmpty()) "ok" else "attention", summary = result.summary(),
                steps = listOf(RunStep("sync", "Sync", if (result.errors.isEmpty()) "done" else "failed", details)), finishedAt = System.currentTimeMillis()))
            onUpdate(run)
            result
        } catch (e: Exception) {
            val message = if (e is CancellationException) "Stopped." else e.message ?: "The sheet could not be synced."
            run = store.saveRun(run.copy(status = "error", summary = message, steps = listOf(RunStep("sync", "Sync", "failed", message)), finishedAt = System.currentTimeMillis()))
            onUpdate(run)
            throw e
        }
    }

    // ---- Adding and editing jobs ----

    data class NewJob(
        val company: String,
        val role: String,
        val location: String = "",
        val jd: String = "",
        val contactName: String = "",
        val emails: String = "",
        val applyLink: String = "",
        val source: String = "",
        val priority: String = "",
        val notes: String = "",
        val salary: String = "",
        val workMode: String = "",
    )

    /**
     * Adds a job on the phone and appends it to the sheet. Without a sheet (or offline) it stays on
     * the phone, marked to be added on the next sync. Returns the job and a sentence for the screen.
     */
    suspend fun addJob(input: NewJob): Pair<Job, String> {
        val config = store.configNow()
        val extras = buildMap {
            if (input.salary.isNotBlank()) put("salary", input.salary.trim())
            if (input.workMode.isNotBlank()) put("work_mode", input.workMode.trim())
        }
        var job = Job(
            id = UUID.randomUUID().toString(),
            sheetKey = newSheetKey(),
            company = input.company.trim(), role = input.role.trim(), location = input.location.trim(), jd = input.jd.trim(),
            contactName = input.contactName.trim(), emailsRaw = input.emails.trim(), applyLink = input.applyLink.trim(),
            source = input.source.trim().ifBlank { "Added on phone" }, priority = input.priority.trim(), notes = input.notes.trim(),
            extras = extras, status = config.statuses.defaultStatus,
        )
        job = job.copy(fingerprint = jobFingerprint(job))
        val twin = store.jobs.value.firstOrNull { samePosting(it, job) }
        if (twin != null) throw ApiException("DUPLICATE", "This job is already on the list: ${twin.label} (${twin.status}).")

        var notice: String
        if (config.sheet.spreadsheetId.isBlank()) {
            notice = "Saved on the phone. Connect a sheet to keep a copy there."
            job = job.copy(pendingAppend = true)
        } else {
            try {
                val row = sheets.appendRow(config, Sync.sheetFields(job, config))
                job = job.copy(sheetRow = row, agreedStatus = job.status)
                notice = "Added to the sheet${if (row > 0) " (row $row)" else ""}."
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                job = job.copy(pendingAppend = true, lastError = "Not on the sheet yet. ${e.message}")
                notice = "Saved on the phone. The sheet could not be reached, so it will be added on the next sync."
            }
        }
        store.upsertJob(job)
        store.addActivity(job.id, "edit", "Added ${job.label}.", notice)
        return job to notice
    }

    data class Patch(
        val company: String? = null, val role: String? = null, val location: String? = null, val jd: String? = null,
        val contactName: String? = null, val emailsRaw: String? = null, val applyLink: String? = null, val source: String? = null,
        val priority: String? = null, val resumeMode: String? = null, val notes: String? = null, val coverLetter: String? = null,
        val coverLetterId: String? = null, val resumePick: String? = null, val status: String? = null,
        /** yyyy-MM-dd, or "" to clear. */
        val followUpAt: String? = null,
    )

    /** Saves edits and writes the changed cells back to the sheet (services/desk.ts updateApplication). */
    suspend fun updateJob(id: String, patch: Patch): String {
        val config = store.configNow()
        val existing = store.job(id) ?: throw ApiException("NOT_FOUND", "That job is no longer on the phone.")
        val writes = mutableListOf<Pair<String, String>>()
        var next = existing
        fun text(value: String?, column: String, apply: (Job, String) -> Job) {
            val v = value?.trim() ?: return
            if (v == existing.fieldFor(column)) return
            next = apply(next, v)
            writes += column to v
        }
        text(patch.company, "company") { j, v -> j.copy(company = v) }
        text(patch.role, "role") { j, v -> j.copy(role = v) }
        text(patch.location, "location") { j, v -> j.copy(location = v) }
        text(patch.jd, "jd") { j, v -> j.copy(jd = v) }
        text(patch.contactName, "contactName") { j, v -> j.copy(contactName = v) }
        text(patch.emailsRaw, "emails") { j, v -> j.copy(emailsRaw = v) }
        text(patch.applyLink, "applyLink") { j, v -> j.copy(applyLink = v) }
        text(patch.source, "source") { j, v -> j.copy(source = v) }
        text(patch.priority, "priority") { j, v -> j.copy(priority = v) }
        text(patch.resumeMode, "resumeMode") { j, v -> j.copy(resumeMode = v) }
        text(patch.notes, "notes") { j, v -> j.copy(notes = v) }
        text(patch.coverLetter, "coverLetter") { j, v -> j.copy(coverLetter = v) }
        patch.coverLetterId?.trim()?.let { pick ->
            if (pick.isNotEmpty() && pick != "default" && pick != "custom" && config.templates.letters.none { it.id == pick }) {
                throw ApiException("LETTER", "That cover letter is not saved.")
            }
            next = next.copy(coverLetterId = pick)
        }
        patch.resumePick?.trim()?.let { pick ->
            if (pick.isNotEmpty() && pick != "default" && pick != "tailored" && config.meta.resumes.none { it.id == pick }) {
                throw ApiException("RESUME", "That resume is not saved.")
            }
            next = next.copy(resumePick = pick)
        }
        patch.status?.let { raw ->
            val status = canonicalStatus(raw, config.statuses.options, raw.trim().ifBlank { config.statuses.defaultStatus })
            if (status != existing.status) {
                next = next.copy(status = status)
                writes += "status" to status
            }
        }
        patch.followUpAt?.let { raw ->
            next = next.copy(ownedTracking = true)
            if (raw.isBlank()) {
                next = next.copy(followUpAt = null)
                writes += "followUpAt" to ""
            } else {
                val ymd = normalizeDate(raw).ifEmpty { throw ApiException("DATE", "Use a follow-up date like 2026-10-10.") }
                next = next.copy(followUpAt = startOfZonedDay(ymd, config.schedule.timezone))
                writes += "followUpAt" to ymd
            }
        }
        next = next.copy(fingerprint = jobFingerprint(next))

        var notice = ""
        if (writes.isNotEmpty() && config.sheet.spreadsheetId.isNotBlank() && !existing.pendingAppend && existing.sheetRow > 0) {
            try {
                val skipped = sheets.writeMappedFields(config, existing.sheetRow, writes)
                if (skipped.isNotEmpty()) notice = "Saved. These columns were not on the sheet: ${skipped.joinToString(", ")}."
                val statusHeader = config.headerFor("status")
                if (patch.status != null && statusHeader.isNotEmpty() && statusHeader !in skipped) next = next.copy(agreedStatus = next.status)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                notice = "Saved on the phone. The sheet was not updated: ${e.message}"
            }
        } else if (writes.isNotEmpty() && config.sheet.spreadsheetId.isBlank()) {
            notice = "Saved on the phone. Connect a sheet when you want this written back."
        } else if (writes.isEmpty() && (patch.coverLetterId != null || patch.resumePick != null)) {
            notice = "Saved for this job."
        }
        val saved = next
        store.updateJob(id) { saved }
        val statusChanged = saved.status != existing.status
        store.addActivity(id, "edit", if (statusChanged) "Status set to ${saved.status}." else "Details updated.", notice)
        return notice.ifBlank { "Saved." }
    }

    /** Clears a stuck "sending" mark after the person checked the mail did not go out. */
    suspend fun clearSending(id: String) {
        store.updateJob(id) { it.copy(sendingAt = null) }
        store.addActivity(id, "edit", "Marked the last send as not delivered, so it can be sent again.")
    }

    suspend fun deleteJob(id: String) = store.deleteJob(id)

    /** "Test email" on Settings → Email. */
    suspend fun testEmail(to: String) {
        mailer.deliver(store.configNow(), OutboundMail(listOf(to), emptyList(), "Boss Guide test email",
            "This is a test from Boss Guide on your phone. If you can read it, application email is ready to send."))
    }

    fun configNow(): AppConfig = store.configNow()
}

private fun Job.fieldFor(column: String): String = when (column) {
    "company" -> company; "role" -> role; "location" -> location; "jd" -> jd; "contactName" -> contactName
    "emails" -> emailsRaw; "applyLink" -> applyLink; "source" -> source; "priority" -> priority
    "resumeMode" -> resumeMode; "notes" -> notes; "coverLetter" -> coverLetter
    else -> ""
}
