package com.abhivanya.bossguide.domain

import kotlinx.serialization.Serializable
import java.net.URI
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Ported from boss-guide/server/src/domain: time.ts, identity.ts, filters.ts, openJobs.ts,
 * followUp.ts, sendGuard.ts. Keep the rules in step with the web desk.
 */

/** One job on the desk. Same fields as the web desk's Application table. Dates are epoch ms. */
@Serializable
data class Job(
    val id: String,
    val sheetKey: String,
    val sheetRow: Int = 0,
    val company: String = "",
    val role: String = "",
    val location: String = "",
    val jd: String = "",
    val contactName: String = "",
    val emailsRaw: String = "",
    val applyLink: String = "",
    val fingerprint: String = "",
    val source: String = "",
    val priority: String = "",
    val resumeMode: String = "",
    val notes: String = "",
    val coverLetter: String = "",
    val coverLetterId: String = "",
    val resumePick: String = "",
    val extras: Map<String, String> = emptyMap(),
    val status: String = "Not Applied",
    val agreedStatus: String = "",
    val ownedTracking: Boolean = false,
    val appliedAt: Long? = null,
    val sendingAt: Long? = null,
    val lastEmailAt: Long? = null,
    val followUpAt: Long? = null,
    val followUpCount: Int = 0,
    val lastError: String = "",
    val missingFromSheet: Boolean = false,
    /** Added on the phone and not yet written to the sheet (no sheet, or the append failed). */
    val pendingAppend: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val label: String
        get() = when {
            company.isNotBlank() && role.isNotBlank() -> "$role at $company"
            company.isNotBlank() -> company
            role.isNotBlank() -> role
            sheetRow > 0 -> "row $sheetRow"
            else -> "this job"
        }

    val searchText: String
        get() = listOf(company, role, location, emailsRaw, contactName, source, priority, status, extras.values.joinToString(" "))
            .joinToString(" ").lowercase()
}

// ---- time.ts ----

fun isTimeZone(value: String): Boolean = runCatching { ZoneId.of(value) }.isSuccess

fun zoneOf(name: String): ZoneId = runCatching { ZoneId.of(name) }.getOrDefault(ZoneId.systemDefault())

/** The calendar day in [timeZone] as yyyy-MM-dd, plus [addDays]. */
fun calendarDay(timeZone: String, epochMs: Long, addDays: Int = 0): String =
    Instant.ofEpochMilli(epochMs).atZone(zoneOf(timeZone)).toLocalDate().plusDays(addDays.toLong()).toString()

/** Epoch ms of 00:00 on that calendar day in the timezone. */
fun startOfZonedDay(ymd: String, timeZone: String): Long =
    LocalDate.parse(ymd).atStartOfDay(zoneOf(timeZone)).toInstant().toEpochMilli()

fun zonedNow(timeZone: String, epochMs: Long = System.currentTimeMillis()): ZonedDateTime =
    Instant.ofEpochMilli(epochMs).atZone(zoneOf(timeZone))

private val DATE_FORMATS = listOf(
    "d/M/yyyy", "M/d/yyyy", "d-M-yyyy", "yyyy/M/d", "d MMM yyyy", "MMM d, yyyy", "MMMM d, yyyy", "d MMMM yyyy", "dd-MMM-yyyy",
).map { DateTimeFormatter.ofPattern(it, Locale.ENGLISH) }

/** yyyy-MM-dd, or blank when the cell is not a date. */
fun normalizeDate(value: String): String {
    val trimmed = value.trim()
    if (trimmed.isEmpty()) return ""
    Regex("^(\\d{4})-(\\d{2})-(\\d{2})").find(trimmed)?.let { return "${it.groupValues[1]}-${it.groupValues[2]}-${it.groupValues[3]}" }
    for (format in DATE_FORMATS) {
        runCatching { return LocalDate.parse(trimmed, format).toString() }
    }
    return ""
}

// ---- identity.ts ----

/** One identity for a job, so a repeated row or a slightly different link stays the same application. */
fun normalizeJobUrl(raw: String): String {
    val text = raw.trim()
    if (text.isEmpty() || text.lowercase() == "unknown") return ""
    val withProtocol = if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(text)) text else "https://$text"
    return runCatching {
        val uri = URI(withProtocol)
        val host = (uri.host ?: error("no host")).lowercase().removePrefix("www.")
        val params = (uri.rawQuery ?: "").split("&").filter { it.isNotEmpty() }.filter { pair ->
            val name = pair.substringBefore("=").lowercase()
            !(name.startsWith("utm_") || name == "ref" || name == "source" || name == "fbclid" || name == "gclid")
        }
        val path = (uri.rawPath ?: "").trimEnd('/').ifEmpty { "/" }
        host + path + if (params.isNotEmpty()) "?" + params.joinToString("&") else ""
    }.getOrElse { text.lowercase().trimEnd('/') }
}

fun jobFingerprint(applyLink: String, company: String, role: String): String {
    val url = normalizeJobUrl(applyLink)
    if (url.isNotEmpty()) return "url:$url"
    val c = company.trim().lowercase().replace(Regex("\\s+"), " ")
    val r = role.trim().lowercase().replace(Regex("\\s+"), " ")
    if (c.isNotEmpty() && r.isNotEmpty()) return "job:$c|$r"
    return ""
}

fun jobFingerprint(job: Job) = jobFingerprint(job.applyLink, job.company, job.role)

fun samePosting(left: Job, right: Job): Boolean {
    val leftUrl = normalizeJobUrl(left.applyLink)
    val rightUrl = normalizeJobUrl(right.applyLink)
    if (leftUrl.isNotEmpty() && rightUrl.isNotEmpty()) return leftUrl == rightUrl
    if (leftUrl.isNotEmpty() || rightUrl.isNotEmpty()) return false
    val l = jobFingerprint(left)
    return l.isNotEmpty() && l == jobFingerprint(right)
}

// ---- filters.ts ----

data class SalarySpan(val min: Double?, val max: Double?)

fun parseSalary(raw: String): SalarySpan {
    val text = raw.trim()
    if (text.isEmpty() || Regex("not disclosed|undisclosed|competitive|negotiable|unknown|n/a|^na$|^-$", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
        return SalarySpan(null, null)
    }
    val crore = Regex("\\b(crore|cr)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)
    val lakh = !crore && Regex("\\b(lpa|lakh|lacs?)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)
    val thousand = !crore && !lakh && Regex("\\d\\s*k\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)
    val numbers = Regex("\\d[\\d,]*(?:\\.\\d+)?").findAll(text)
        .mapNotNull { scaleAmount(it.value.replace(",", "").toDoubleOrNull() ?: return@mapNotNull null, crore, lakh, thousand) }
        .toList()
    if (numbers.isEmpty()) return SalarySpan(null, null)
    return SalarySpan(numbers.min(), numbers.max())
}

private fun scaleAmount(value: Double, crore: Boolean, lakh: Boolean, thousand: Boolean): Double? {
    if (!value.isFinite() || value <= 0) return null
    if (crore && value < 1000) return value * 10_000_000
    if (lakh && value < 10_000) return value * 100_000
    if (thousand && value < 10_000) return value * 1_000
    return value
}

fun formatAmount(value: Double): String =
    NumberFormat.getIntegerInstance(Locale("en", "IN")).format(Math.round(value))

fun formatSpan(span: SalarySpan): String {
    if (span.min == null || span.max == null) return ""
    if (span.min == span.max) return formatAmount(span.min)
    return "${formatAmount(span.min)}–${formatAmount(span.max)}"
}

fun salaryOverlaps(span: SalarySpan, min: Double?, max: Double?): Boolean {
    if (span.min == null || span.max == null) return false
    if (min != null && span.max < min) return false
    if (max != null && span.min > max) return false
    return true
}

data class SendDecision(val ok: Boolean, val reasons: List<String>)

fun sendDecision(location: String, extras: Map<String, String>, filters: FilterConfig): SendDecision {
    if (!filters.enabled) return SendDecision(true, emptyList())
    val reasons = mutableListOf<String>()
    val salaryText = extras["salary"].orEmpty()
    val workMode = extras["work_mode"].orEmpty()
    val employment = extras["employment_type"].orEmpty()

    if (filters.locations.isNotEmpty()) {
        val haystack = "$location $workMode".lowercase()
        if (filters.locations.none { haystack.contains(it.lowercase()) }) {
            reasons += "Location “${location.trim().ifEmpty { "blank" }}” is outside ${filters.locations.joinToString(", ")}."
        }
    }
    if (filters.salaryMin != null || filters.salaryMax != null) {
        val span = parseSalary(salaryText)
        if (span.min == null || span.max == null) {
            if (!filters.allowUnknownSalary) reasons += "Salary is missing or could not be read."
        } else if (!salaryOverlaps(span, filters.salaryMin, filters.salaryMax)) {
            val band = listOfNotNull(
                filters.salaryMin?.let { "at least ${formatAmount(it)}" },
                filters.salaryMax?.let { "at most ${formatAmount(it)}" },
            ).joinToString(" and ")
            reasons += "Salary ${formatSpan(span)} is outside the range ($band)."
        }
    }
    if (filters.workModes.isNotEmpty() && filters.workModes.none { workMode.lowercase().contains(it.lowercase()) }) {
        reasons += "Work mode “${workMode.trim().ifEmpty { "blank" }}” is outside ${filters.workModes.joinToString(", ")}."
    }
    if (filters.employmentTypes.isNotEmpty() && filters.employmentTypes.none { employment.lowercase().contains(it.lowercase()) }) {
        reasons += "Employment type “${employment.trim().ifEmpty { "blank" }}” is outside ${filters.employmentTypes.joinToString(", ")}."
    }
    return SendDecision(reasons.isEmpty(), reasons)
}

// ---- records.ts ----

/** First genuine value among the known keys, then among extra columns whose header matches. */
fun readExtra(extras: Map<String, String>, columns: List<ExtraColumn>, keys: List<String>, pattern: Regex): String {
    for (key in keys) genuineDetail(extras[key]).takeIf { it.isNotEmpty() }?.let { return it }
    for (column in columns) {
        if (!pattern.containsMatchIn(column.header) && !pattern.containsMatchIn(column.key.replace('_', ' '))) continue
        genuineDetail(extras[column.key]).takeIf { it.isNotEmpty() }?.let { return it }
    }
    return ""
}

/** The send filters read salary, work mode and employment type wherever the sheet keeps them. */
fun jobFacts(job: Job, config: AppConfig): Map<String, String> {
    val columns = config.columns.extras
    return job.extras + mapOf(
        "salary" to readExtra(job.extras, columns, listOf("salary"), Regex("salary|compensation|\\bctc\\b|stipend|package", RegexOption.IGNORE_CASE)),
        "work_mode" to readExtra(job.extras, columns, listOf("work_mode"), Regex("work mode|workplace", RegexOption.IGNORE_CASE)),
        "employment_type" to readExtra(job.extras, columns, listOf("employment_type"), Regex("employment type|job type", RegexOption.IGNORE_CASE)),
    )
}

fun sendDecisionFor(job: Job, config: AppConfig): SendDecision = sendDecision(job.location, jobFacts(job, config), config.filters)

/** The tracker has no job-description column. The match notes are the brief the letter can use. */
fun jobBrief(extras: Map<String, String>): String {
    fun labeled(key: String, label: String) = genuineDetail(extras[key]).let { if (it.isEmpty()) "" else "$label: $it" }
    return listOf(
        genuineDetail(extras["match_reason"]),
        labeled("matching_skills", "Matching skills"),
        labeled("missing_skills", "Missing skills"),
        labeled("experience_required", "Experience required"),
        labeled("work_mode", "Work mode"),
        labeled("employment_type", "Employment type"),
        labeled("salary", "Salary"),
    ).filter { it.isNotEmpty() }.joinToString("\n")
}

// ---- openJobs.ts ----

data class OpenJobQuery(
    val q: String = "",
    val location: String = "",
    val skill: String = "",
    val experience: String = "",
    val workMode: String = "",
    val employment: String = "",
    val salaryMin: Double? = null,
    val salaryMax: Double? = null,
) {
    val isEmpty get() = q.isBlank() && location.isBlank() && skill.isBlank() && experience.isBlank() &&
        workMode.isBlank() && employment.isBlank() && salaryMin == null && salaryMax == null
}

fun matchesOpenJob(job: Job, config: AppConfig, query: OpenJobQuery): Boolean {
    val facts = jobFacts(job, config)
    val columns = config.columns.extras
    val skills = readExtra(job.extras, columns, listOf("matching_skills"), Regex("skill", RegexOption.IGNORE_CASE))
    val experience = readExtra(job.extras, columns, listOf("experience_required"), Regex("experience", RegexOption.IGNORE_CASE))
    fun has(haystack: String, needle: String) = needle.isBlank() || haystack.lowercase().contains(needle.trim().lowercase())
    if (!has("${job.company} ${job.role} ${job.location} $skills", query.q)) return false
    if (!has("${job.location} ${facts["work_mode"]}", query.location)) return false
    if (!has(skills, query.skill)) return false
    if (!has(experience, query.experience)) return false
    if (!has(facts["work_mode"].orEmpty(), query.workMode)) return false
    if (!has(facts["employment_type"].orEmpty(), query.employment)) return false
    if (query.salaryMin != null || query.salaryMax != null) {
        if (!salaryOverlaps(parseSalary(facts["salary"].orEmpty()), query.salaryMin, query.salaryMax)) return false
    }
    return true
}

// ---- followUp.ts ----

data class FollowGate(val ready: Boolean, val quiet: Boolean, val wait: String, val opensOn: String)

/**
 * A follow-up stays closed until the wait after the application email, and only while the job
 * still has no reply and no other status. The wait is "Follow up after days" (default 7).
 */
fun followGateFor(job: Job, config: AppConfig, now: Long = System.currentTimeMillis()): FollowGate {
    val statuses = config.statuses
    val tone = toneFor(job.status, statuses.options)
    val silent = listOf(statuses.afterApply, statuses.afterFollowUp).filter { it.isNotBlank() }
    val quiet = tone == "waiting" && matchesStatus(job.status, silent) && matchesStatus(job.status, statuses.followUpWhen)
    val touched = job.appliedAt != null || job.followUpAt != null || job.followUpCount > 0
    if (!quiet && !touched) return FollowGate(false, false, "", "")
    if (job.missingFromSheet) return FollowGate(false, false, "This row is no longer on the sheet.", "")
    if (!quiet) return FollowGate(false, false, "No follow-up. The status is ${job.status.trim().ifEmpty { "updated" }}.", "")
    if (parseEmails(job.emailsRaw).isEmpty()) return FollowGate(false, true, "Add a contact email before a follow-up can be sent.", "")
    if (job.followUpCount >= config.templates.maxFollowUps) {
        return FollowGate(false, true, "The follow-up limit for this job has been reached.", "")
    }
    val zone = config.schedule.timezone
    val fromApply = job.appliedAt?.let { startOfZonedDay(calendarDay(zone, it, config.templates.followUpAfterDays), zone) }
    val openAt = when {
        job.followUpAt != null && fromApply != null -> maxOf(job.followUpAt, fromApply)
        else -> job.followUpAt ?: fromApply
    } ?: return FollowGate(false, true, "Apply first. A follow-up opens after the application email.", "")
    val opensOn = calendarDay(zone, openAt)
    if (openAt > now) return FollowGate(false, true, "Follow-up opens on $opensOn.", opensOn)
    return FollowGate(true, true, "", opensOn)
}

// ---- sendGuard.ts ----

const val SENDING_WINDOW_MS = 10 * 60 * 1000L
const val FOLLOW_GAP_MS = 2 * 60 * 1000L

/**
 * Decides whether an email may go out. A finished application is never sent again.
 * A send that did not finish cleanly waits for an explicit retry. Null means it may go.
 */
fun sendBlock(
    kind: SendKind,
    job: Job,
    applyWhen: List<String>,
    maxFollowUps: Int,
    now: Long,
    confirmRetry: Boolean,
    twins: List<Job>,
): String? {
    val twinApplied = twins.any { it.appliedAt != null }
    val twinSending = twins.any { it.sendingAt != null && now - it.sendingAt < SENDING_WINDOW_MS }
    val twinJustEmailed = twins.any { it.lastEmailAt != null && now - it.lastEmailAt < FOLLOW_GAP_MS }
    if (job.sendingAt != null && now - job.sendingAt < SENDING_WINDOW_MS) return "This job is already being sent. No second email was sent."
    if (twinSending) return "This job is already being sent on another row. No second email was sent."
    if (kind == SendKind.APPLY) {
        if (job.appliedAt != null) return "Already applied. No second email was sent."
        if (twinApplied) return "This job was already applied on another row. No second email was sent."
        if (!matchesStatus(job.status, applyWhen)) return "Status is ${job.status.ifBlank { "not ready" }}. No second email was sent."
        if (job.sendingAt != null && !confirmRetry) {
            return "The last send did not finish cleanly. No second email was sent. Retry from the job after you check that it was not delivered."
        }
        return null
    }
    if (job.followUpCount >= maxFollowUps) return "The follow-up limit for this job has been reached."
    if (job.lastEmailAt != null && now - job.lastEmailAt < FOLLOW_GAP_MS) return "A message was just sent for this job. No second email was sent."
    if (twinJustEmailed) return "A message was just sent for this job on another row. No second email was sent."
    if (job.sendingAt != null && !confirmRetry) return "The last send did not finish cleanly. No second follow-up was sent."
    return null
}

enum class SendKind { APPLY, FOLLOW_UP }
