package com.abhivanya.bossguide.work

import com.abhivanya.bossguide.data.Store
import com.abhivanya.bossguide.domain.AppConfig
import com.abhivanya.bossguide.domain.COLUMN_KEYS
import com.abhivanya.bossguide.domain.Job
import com.abhivanya.bossguide.domain.LocalRow
import com.abhivanya.bossguide.domain.Plan
import com.abhivanya.bossguide.domain.SheetRow
import com.abhivanya.bossguide.domain.absorbHeaders
import com.abhivanya.bossguide.domain.assembleFields
import com.abhivanya.bossguide.domain.calendarDay
import com.abhivanya.bossguide.domain.headerIndex
import com.abhivanya.bossguide.domain.jobBrief
import com.abhivanya.bossguide.domain.jobFingerprint
import com.abhivanya.bossguide.domain.normalizeDate
import com.abhivanya.bossguide.domain.planRow
import com.abhivanya.bossguide.domain.startOfZonedDay
import com.abhivanya.bossguide.google.CellUpdate
import com.abhivanya.bossguide.google.SheetsApi
import com.abhivanya.bossguide.net.ApiException
import java.time.Instant
import java.util.UUID

data class SyncResult(
    val seen: Int,
    val created: Int,
    val updated: Int,
    val pushed: Int,
    val missing: Int,
    val duplicates: Int,
    val appended: Int,
    val warnings: List<String>,
    val errors: List<String>,
) {
    fun summary(): String = buildString {
        append("$seen rows, $created new, $updated updated")
        if (appended > 0) append(", $appended added from the phone")
        if (duplicates > 0) append(", $duplicates duplicates kept as one")
        append(".")
    }
}

fun newSheetKey(): String = "bg_" + UUID.randomUUID().toString().replace("-", "").take(12)

/**
 * Pulls job rows from the sheet and writes tracking cells back (services/sync.ts).
 *
 * Job text always follows the sheet. Status stays on the phone when the sheet cell still
 * matches the last agreed value, so a sent application is not reset. An edit in the sheet wins.
 * Tracking dates are imported until this app sends mail, and after that the app writes them.
 */
class Sync(private val store: Store, private val sheets: SheetsApi) {

    suspend fun run(note: suspend (String) -> Unit = {}): SyncResult {
        var config = store.configNow()
        if (config.sheet.spreadsheetId.isBlank()) throw ApiException("SHEET_MISSING", "Connect a sheet first (Settings → Sheet).")

        val appended = pushPendingJobs(config, note)

        note("Opening the spreadsheet.")
        val grid = sheets.readGrid(config)
        note("Opened “${grid.title}” and read ${grid.rows.size} rows.")
        val absorbed = absorbHeaders(config.columns, grid.headers)
        if (absorbed.changed) config = store.saveConfig { it.copy(columns = absorbed.columns) }
        val warnings = missingHeaderWarnings(config, grid.headers).toMutableList()
        if (absorbed.added.isNotEmpty()) warnings.add(0, "Picked up columns from the sheet: ${absorbed.added.joinToString(", ")}.")
        val present = COLUMN_KEYS.associateWith { key -> config.columns.header(key).isNotBlank() && headerIndex(grid.headers, config.columns.header(key)) >= 0 }
        val foundExtras = config.columns.extras.filter { headerIndex(grid.headers, it.header) >= 0 }.map { it.key }
        val idCol = if (present["id"] == true) headerIndex(grid.headers, config.columns.header("id")) else -1

        val locals = store.jobs.value.filterNot { it.pendingAppend }
        val byKey = locals.associateBy { it.sheetKey }
        val byRow = locals.associateBy { it.sheetRow }
        val byPrint = HashMap<String, Job>()
        for (local in locals) jobFingerprint(local).takeIf { it.isNotEmpty() }?.let { byPrint.putIfAbsent(it, local) }
        val idsOnSheet = grid.rows.mapNotNull { row -> cell(row.cells, idCol).takeIf { it.isNotEmpty() } }.toSet()

        data class Item(val plan: Plan, val rowNumber: Int, val local: Job?)
        val plans = mutableListOf<Item>()
        val seen = HashSet<String>()
        val seenPrints = HashSet<String>()
        val claimed = HashSet<String>()
        val errors = mutableListOf<String>()
        var duplicates = 0

        for (row in grid.rows) {
            val rawId = cell(row.cells, idCol)
            val raw = readRow(row.cells, config, grid.headers, present, foundExtras)
            if (raw.isBlank(rawId)) continue
            val print = jobFingerprint(raw.applyLink, raw.company, raw.role)
            val naturalKey = rawId.ifEmpty { print }
            var local: Job? = if (naturalKey.isNotEmpty()) byKey[naturalKey] else null
            val urlMatch = print.startsWith("url:")
            val weakMatch = print.startsWith("job:") && rawId.isEmpty()
            if (local == null && print.isNotEmpty() && (urlMatch || weakMatch)) local = byPrint[print]
            if (local == null && rawId.isEmpty()) {
                val candidate = byRow[row.rowNumber]
                val generated = candidate != null && (candidate.sheetKey.startsWith("bg_") || candidate.sheetKey.startsWith("row:"))
                if (candidate != null && generated && candidate.sheetKey !in idsOnSheet && candidate.sheetKey !in seen) local = candidate
            }
            val sheetKey = naturalKey.ifEmpty { local?.sheetKey ?: newSheetKey() }
            val repeat = sheetKey in seen || (print.isNotEmpty() && print in seenPrints && (urlMatch || weakMatch)) || (local != null && local.id in claimed)
            if (repeat) {
                duplicates += 1
                seen += sheetKey
                local?.let { seen += it.sheetKey }
                continue
            }
            seen += sheetKey
            if (local != null) {
                seen += local.sheetKey
                claimed += local.id
            }
            if (print.isNotEmpty() && (urlMatch || weakMatch || rawId.isEmpty())) seenPrints += print
            plans += Item(
                planRow(
                    sheetKey = sheetKey,
                    writeId = present["id"] == true && rawId.isEmpty(),
                    sheet = raw,
                    local = local?.let { toLocal(it, config) },
                    options = config.statuses.options,
                    fallbackStatus = config.statuses.defaultStatus,
                    present = present,
                    foundExtras = foundExtras,
                ),
                row.rowNumber,
                local,
            )
        }

        if (present["id"] != true) {
            warnings += "There is no ID column. Each row is matched by its application link, then by company and job title."
        }
        note("Matched ${plans.size} job${if (plans.size == 1) "" else "s"}.")

        if (plans.isEmpty() && locals.isNotEmpty()) {
            return SyncResult(0, 0, 0, 0, 0, duplicates, appended, warnings,
                errors + "No job rows were found, so the jobs on the phone were left as they are. Check the tab name and header row.")
        }

        val cellWrites = mutableListOf<CellUpdate>()
        for (item in plans) for (write in item.plan.writes) {
            val header = config.headerFor(write.field)
            val col = headerIndex(grid.headers, header)
            if (header.isEmpty() || col < 0) {
                errors += "Row ${item.rowNumber}: ${write.field} could not be written because its column is missing."
                continue
            }
            cellWrites += CellUpdate(item.rowNumber, col, write.value)
        }
        var pushedOk = cellWrites.isEmpty()
        if (cellWrites.isNotEmpty()) {
            note("Writing ${cellWrites.size} cells back to the sheet.")
            try {
                sheets.writeCells(config, cellWrites)
                pushedOk = true
            } catch (e: ApiException) {
                errors += e.message ?: "The sheet could not be updated."
            }
        }

        note("Saving ${plans.size} jobs.")
        var created = 0
        var updated = 0
        val saves = mutableListOf<Job>()
        val activities = mutableListOf<Triple<String, String, String>>() // jobId, kind, summary
        for (item in plans) {
            val agreed = if (pushedOk) item.plan.status else item.plan.agreedIfUnpushed
            val lastError = if (!pushedOk && item.plan.writes.isNotEmpty()) errors.lastOrNull() ?: item.plan.content.lastError else item.plan.content.lastError
            val job = toJob(item.plan, item.rowNumber, agreed, lastError, config, item.local, present)
            saves += job
            if (item.local == null) {
                created += 1
                activities += Triple(job.id, "sync", "Imported ${job.label} from the sheet.")
            } else {
                if (item.plan.changed) updated += 1
                if (item.local.missingFromSheet) activities += Triple(job.id, "sync", "This row is back on the sheet.")
                else if (item.local.status != item.plan.status) activities += Triple(job.id, "status", "Status is now ${item.plan.status}.")
            }
        }
        var missing = 0
        for (local in locals) {
            if (local.sheetKey in seen) continue
            missing += 1
            if (local.missingFromSheet) continue
            saves += local.copy(missingFromSheet = true)
            activities += Triple(local.id, "sync", "This row is no longer on the sheet.")
        }
        store.upsertJobs(saves)
        for ((jobId, kind, summary) in activities) store.addActivity(jobId, kind, summary)

        if (duplicates > 0) warnings += "$duplicates duplicate row${if (duplicates == 1) "" else "s"} matched a job already on the phone. Kept one record."
        store.saveConfig {
            it.copy(meta = it.meta.copy(spreadsheetTitle = grid.title, sheetNames = grid.sheetNames, headers = grid.headers, lastSyncAt = Instant.now().toString()))
        }
        return SyncResult(plans.size, created, updated, if (pushedOk) cellWrites.size else 0, missing, duplicates, appended, warnings, errors)
    }

    /** Jobs added on the phone while the sheet could not be reached go onto the sheet first. */
    private suspend fun pushPendingJobs(config: AppConfig, note: suspend (String) -> Unit): Int {
        val pending = store.jobs.value.filter { it.pendingAppend }
        if (pending.isEmpty()) return 0
        note("Adding ${pending.size} job${if (pending.size == 1) "" else "s"} from the phone to the sheet.")
        var done = 0
        for (job in pending) {
            try {
                val row = sheets.appendRow(config, sheetFields(job, config))
                store.updateJob(job.id) { it.copy(pendingAppend = false, sheetRow = row, lastError = "") }
                done += 1
            } catch (e: ApiException) {
                store.updateJob(job.id) { it.copy(lastError = "Not on the sheet yet. ${e.message}") }
            }
        }
        return done
    }

    private fun missingHeaderWarnings(config: AppConfig, headers: List<String>): List<String> {
        val warnings = mutableListOf<String>()
        for (key in COLUMN_KEYS) {
            val header = config.columns.header(key).trim()
            if (header.isNotEmpty() && headerIndex(headers, header) < 0) warnings += "Mapped column “$header” ($key) is not on this sheet."
        }
        for (extra in config.columns.extras) {
            if (extra.header.isNotBlank() && headerIndex(headers, extra.header) < 0) warnings += "Extra column “${extra.header}” is not on this sheet."
        }
        return warnings
    }

    private fun cell(cells: List<String>, index: Int): String = if (index < 0) "" else cells.getOrNull(index).orEmpty().trim()

    private fun readRow(cells: List<String>, config: AppConfig, headers: List<String>, present: Map<String, Boolean>, foundExtras: List<String>): SheetRow {
        fun take(key: String) = if (present[key] == true) cell(cells, headerIndex(headers, config.columns.header(key))) else ""
        val extras = foundExtras.associateWith { key ->
            val extra = config.columns.extras.first { it.key == key }
            cell(cells, headerIndex(headers, extra.header))
        }
        return SheetRow(
            company = take("company"), role = take("role"), location = take("location"), jd = take("jd"),
            contactName = take("contactName"), emails = take("emails"), applyLink = take("applyLink"), source = take("source"),
            priority = take("priority"), resumeMode = take("resumeMode"), notes = take("notes"), coverLetter = take("coverLetter"),
            status = take("status"), appliedAt = normalizeDate(take("appliedAt")), lastEmailAt = normalizeDate(take("lastEmailAt")),
            followUpAt = normalizeDate(take("followUpAt")), followUpCount = take("followUpCount"), lastError = take("lastError"),
            extras = extras,
        )
    }

    private fun toLocal(job: Job, config: AppConfig): LocalRow {
        val zone = config.schedule.timezone
        return LocalRow(
            SheetRow(
                company = job.company, role = job.role, location = job.location, jd = job.jd, contactName = job.contactName,
                emails = job.emailsRaw, applyLink = job.applyLink, source = job.source, priority = job.priority,
                resumeMode = job.resumeMode, notes = job.notes, coverLetter = job.coverLetter, status = job.status,
                appliedAt = job.appliedAt?.let { calendarDay(zone, it) }.orEmpty(),
                lastEmailAt = job.lastEmailAt?.let { calendarDay(zone, it) }.orEmpty(),
                followUpAt = job.followUpAt?.let { calendarDay(zone, it) }.orEmpty(),
                followUpCount = job.followUpCount.toString(), lastError = job.lastError, extras = job.extras,
            ),
            job.agreedStatus,
            job.ownedTracking,
        )
    }

    private fun toJob(plan: Plan, sheetRow: Int, agreed: String, lastError: String, config: AppConfig, previous: Job?, present: Map<String, Boolean>): Job {
        val zone = config.schedule.timezone
        val c = plan.content
        val assembled = assembleFields(c.jd, c.emails, c.contactName, plan.extras, config.columns, present, jobBrief(plan.extras))
        fun pick(ymd: String, prev: Long?): Long? {
            if (ymd.isEmpty()) return null
            if (prev != null && calendarDay(zone, prev) == ymd) return prev
            return startOfZonedDay(ymd, zone)
        }
        val base = previous ?: Job(id = UUID.randomUUID().toString(), sheetKey = plan.sheetKey)
        return base.copy(
            sheetRow = sheetRow,
            company = c.company, role = c.role, location = c.location, jd = assembled.jd,
            contactName = assembled.contactName, emailsRaw = assembled.emails, applyLink = c.applyLink,
            fingerprint = jobFingerprint(c.applyLink, c.company, c.role),
            source = c.source, priority = c.priority, resumeMode = c.resumeMode, notes = c.notes, coverLetter = c.coverLetter,
            extras = plan.extras, status = plan.status, agreedStatus = agreed, ownedTracking = plan.ownedTracking,
            appliedAt = pick(c.appliedAt, previous?.appliedAt),
            lastEmailAt = pick(c.lastEmailAt, previous?.lastEmailAt),
            followUpAt = pick(c.followUpAt, previous?.followUpAt),
            followUpCount = c.followUpCount.toIntOrNull() ?: 0,
            lastError = lastError,
            missingFromSheet = false,
            updatedAt = System.currentTimeMillis(),
        )
    }

    companion object {
        /** The cells a phone-made job puts on the sheet. */
        fun sheetFields(job: Job, config: AppConfig): Map<String, String> {
            val fields = linkedMapOf(
                "id" to job.sheetKey, "company" to job.company, "role" to job.role, "location" to job.location,
                "jd" to job.jd, "contactName" to job.contactName, "emails" to job.emailsRaw, "applyLink" to job.applyLink,
                "source" to job.source, "priority" to job.priority, "notes" to job.notes, "status" to job.status,
            )
            val zone = config.schedule.timezone
            job.appliedAt?.let { fields["appliedAt"] = calendarDay(zone, it) }
            job.lastEmailAt?.let { fields["lastEmailAt"] = calendarDay(zone, it) }
            job.followUpAt?.let { fields["followUpAt"] = calendarDay(zone, it) }
            if (job.followUpCount > 0 || job.appliedAt != null) fields["followUpCount"] = job.followUpCount.toString()
            for ((key, value) in job.extras) if (value.isNotBlank()) fields["extra:$key"] = value
            return fields
        }
    }
}
