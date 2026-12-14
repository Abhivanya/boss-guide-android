package com.abhivanya.bossguide.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Every knob the desk understands. Mirrors boss-guide/server/src/domain/config.ts field for
 * field, so the JSON the web desk returns from /api/admin/settings loads as is.
 * Column names default to the sample sheet; Settings can point them at any headers.
 */

val TONES = listOf("pending", "waiting", "active", "good", "closed", "bad")

@Serializable
data class StatusOption(val label: String = "", val tone: String = "active")

data class ColumnField(val key: String, val label: String, val hint: String, val group: String)

val COLUMN_FIELDS = listOf(
    ColumnField("id", "Row ID", "Stable id. If the cell is empty, Boss Guide fills one in so rows can move.", "tracking"),
    ColumnField("company", "Company", "Employer name.", "job"),
    ColumnField("role", "Role", "Job title.", "job"),
    ColumnField("location", "Location", "City, remote, or hybrid.", "job"),
    ColumnField("jd", "Job description", "Used for the cover letter and a tailored resume.", "job"),
    ColumnField("contactName", "Contact name", "Used in the greeting. A missing name or several addresses becomes “Sir/Ma'am”. A lone HR inbox becomes “HR Team”.", "job"),
    ColumnField("emails", "Emails", "Separate several addresses with commas. The first is To. The rest are CC.", "job"),
    ColumnField("applyLink", "Apply link", "Included only when the template uses {{applyLink}}.", "job"),
    ColumnField("source", "Source", "Where this lead came from.", "job"),
    ColumnField("priority", "Priority", "High is sent first. A match score works too: a larger number goes first.", "job"),
    ColumnField("resumeMode", "Resume mode", "default, tailored, or blank to use the global setting.", "job"),
    ColumnField("notes", "Notes", "Private notes. They are not pasted into the email.", "job"),
    ColumnField("coverLetter", "Cover letter", "If this cell has text, it is sent instead of the template.", "job"),
    ColumnField("status", "Status", "The desk writes Applied after a send.", "tracking"),
    ColumnField("appliedAt", "Applied at", "Written when an application email is sent.", "tracking"),
    ColumnField("lastEmailAt", "Last email at", "The last application or follow-up.", "tracking"),
    ColumnField("followUpAt", "Follow-up date", "The next follow-up. Cleared when the limit is reached.", "tracking"),
    ColumnField("followUpCount", "Follow-ups sent", "How many follow-ups have gone out.", "tracking"),
    ColumnField("lastError", "Last error", "Why the last attempt did not finish.", "tracking"),
)

val COLUMN_KEYS: List<String> = COLUMN_FIELDS.map { it.key }

fun isColumnKey(value: String) = value in COLUMN_KEYS

@Serializable
data class SheetConfig(
    val spreadsheetId: String = "",
    val sheetName: String = "Jobs",
    val headerRow: Int = 1,
)

@Serializable
data class ExtraColumn(val key: String = "", val header: String = "")

@Serializable
data class ColumnConfig(
    val map: Map<String, String> = DEFAULT_MAP,
    val extras: List<ExtraColumn> = DEFAULT_EXTRAS,
) {
    fun header(key: String): String = map[key].orEmpty()
}

@Serializable
data class StatusConfig(
    val options: List<StatusOption> = DEFAULT_STATUSES,
    val defaultStatus: String = "Not Applied",
    val applyWhen: List<String> = listOf("Not Applied"),
    val afterApply: String = "Applied",
    val followUpWhen: List<String> = listOf("Applied", "Followed up"),
    val afterFollowUp: String = "Followed up",
)

@Serializable
data class ScheduleConfig(
    val enabled: Boolean = false,
    val timezone: String = "Asia/Kolkata",
    val days: List<Int> = listOf(1, 2, 3, 4, 5),
    val hour: Int = 9,
    val minute: Int = 0,
    val applyEnabled: Boolean = true,
    val followUpEnabled: Boolean = true,
    val maxAppliesPerRun: Int = 8,
    val maxFollowUpsPerRun: Int = 8,
    val dryRun: Boolean = true,
    val syncBeforeRun: Boolean = true,
    val catchUp: Boolean = true,
    val lastRunSlot: String = "",
)

object Transport {
    /** Gmail through the Google sign-in (gmail.send). Phone only; the easy default. */
    const val GOOGLE = "google"
    const val SMTP = "smtp"
    const val RESEND = "resend"
    /** Gmail Apps Script web app, same as the web desk's "gmail" transport. */
    const val SCRIPT = "gmail"
    val ALL = listOf(GOOGLE, SMTP, RESEND, SCRIPT)
}

@Serializable
data class EmailConfig(
    val transport: String = Transport.GOOGLE,
    val host: String = "smtp.gmail.com",
    val port: Int = 465,
    val secure: Boolean = true,
    val user: String = "",
    val fromName: String = "",
    val fromEmail: String = "",
    val replyTo: String = "",
    val gmailScriptUrl: String = "",
    val recipientMode: String = "first-to-rest-cc",
)

@Serializable
data class Experience(
    val title: String = "",
    val company: String = "",
    val dates: String = "",
    val bullets: List<String> = emptyList(),
)

@Serializable
data class Education(val school: String = "", val credential: String = "", val dates: String = "")

@Serializable
data class ProfileConfig(
    val fullName: String = "",
    val email: String = "",
    val phone: String = "",
    val location: String = "",
    val headline: String = "",
    val summary: String = "",
    val links: String = "",
    val skills: List<String> = emptyList(),
    val experience: List<Experience> = emptyList(),
    val education: List<Education> = emptyList(),
    val signature: String = "{{fullName}}\n{{headline}}\n{{email}}\n{{phone}}",
)

@Serializable
data class SavedLetter(val id: String = "", val name: String = "", val body: String = "")

@Serializable
data class TemplateConfig(
    val subject: String = "{{role}} application — {{fullName}}",
    val coverLetter: String = DEFAULT_COVER_LETTER,
    val letters: List<SavedLetter> = listOf(SavedLetter("default", "Default", DEFAULT_COVER_LETTER)),
    val defaultLetterId: String = "default",
    val followUpSubject: String = "Following up: {{role}} at {{company}}",
    val followUpBody: String = DEFAULT_FOLLOW_UP,
    val useAi: Boolean = false,
    val aiBaseUrl: String = "https://api.openai.com/v1",
    val aiModel: String = "gpt-4o-mini",
    val resumeMode: String = "default",
    val followUpAfterDays: Int = 7,
    val maxFollowUps: Int = 2,
    val attachResumeOnFollowUp: Boolean = false,
)

@Serializable
data class SavedResume(
    val id: String = "",
    val name: String = "",
    val originalName: String = "",
    val storedName: String = "",
    val uploadedAt: String = "",
)

@Serializable
data class FilterConfig(
    val enabled: Boolean = false,
    val locations: List<String> = emptyList(),
    val salaryMin: Double? = null,
    val salaryMax: Double? = null,
    val allowUnknownSalary: Boolean = true,
    val workModes: List<String> = emptyList(),
    val employmentTypes: List<String> = emptyList(),
)

@Serializable
data class MetaConfig(
    val spreadsheetTitle: String = "",
    val sheetNames: List<String> = emptyList(),
    val headers: List<String> = emptyList(),
    val lastSyncAt: String = "",
    val resumeOriginalName: String = "",
    val resumeStoredName: String = "",
    val resumeUploadedAt: String = "",
    val resumes: List<SavedResume> = emptyList(),
)

@Serializable
data class AppConfig(
    val sheet: SheetConfig = SheetConfig(),
    val columns: ColumnConfig = ColumnConfig(),
    val statuses: StatusConfig = StatusConfig(),
    val schedule: ScheduleConfig = ScheduleConfig(),
    val email: EmailConfig = EmailConfig(),
    val profile: ProfileConfig = ProfileConfig(),
    val templates: TemplateConfig = TemplateConfig(),
    val filters: FilterConfig = FilterConfig(),
    val meta: MetaConfig = MetaConfig(),
) {
    /** Clamps numbers and repairs lists, like mergeConfig on the server. */
    fun normalized(): AppConfig {
        val options = statuses.options
            .map { it.copy(label = it.label.trim()) }
            .filter { it.label.isNotEmpty() && it.tone in TONES }
            .ifEmpty { DEFAULT_STATUSES }
        fun pick(list: List<String>, fallback: List<String>) =
            list.map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { fallback }
        val letters = templates.letters.filter { it.id.isNotBlank() && it.name.isNotBlank() && it.body.isNotBlank() }
            .ifEmpty { listOf(SavedLetter("default", "Default", templates.coverLetter.ifBlank { DEFAULT_COVER_LETTER })) }
        val defaultLetterId = templates.defaultLetterId.takeIf { id -> letters.any { it.id == id } } ?: letters.first().id
        val map = DEFAULT_MAP.keys.associateWith { key -> columns.map[key] ?: "" }
        return copy(
            sheet = sheet.copy(headerRow = sheet.headerRow.coerceIn(1, 20), spreadsheetId = normalizeSpreadsheetId(sheet.spreadsheetId)),
            columns = columns.copy(map = map, extras = columns.extras.filter { it.key.isNotBlank() && it.header.isNotBlank() }),
            statuses = statuses.copy(
                options = options,
                defaultStatus = statuses.defaultStatus.ifBlank { options.first().label },
                applyWhen = pick(statuses.applyWhen, listOf("Not Applied")),
                afterApply = statuses.afterApply.ifBlank { options.first().label },
                followUpWhen = pick(statuses.followUpWhen, listOf("Applied", "Followed up")),
                afterFollowUp = statuses.afterFollowUp.ifBlank { options.first().label },
            ),
            schedule = schedule.copy(
                timezone = schedule.timezone.takeIf { isTimeZone(it) } ?: "Asia/Kolkata",
                days = schedule.days.filter { it in 0..6 }.distinct().sorted().ifEmpty { listOf(1, 2, 3, 4, 5) },
                hour = schedule.hour.coerceIn(0, 23),
                minute = schedule.minute.coerceIn(0, 59),
                maxAppliesPerRun = schedule.maxAppliesPerRun.coerceIn(1, 50),
                maxFollowUpsPerRun = schedule.maxFollowUpsPerRun.coerceIn(0, 50),
            ),
            email = email.copy(
                transport = email.transport.takeIf { it in Transport.ALL } ?: Transport.GOOGLE,
                port = email.port.coerceIn(1, 65535),
                recipientMode = if (email.recipientMode == "all-to") "all-to" else "first-to-rest-cc",
            ),
            profile = profile.copy(
                skills = profile.skills.map { it.trim() }.filter { it.isNotEmpty() },
                experience = profile.experience
                    .map { e -> e.copy(title = e.title.trim(), company = e.company.trim(), dates = e.dates.trim(), bullets = e.bullets.map { it.trim() }.filter { it.isNotEmpty() }) }
                    .filter { it.title.isNotEmpty() || it.company.isNotEmpty() || it.bullets.isNotEmpty() },
                education = profile.education.filter { it.school.isNotBlank() || it.credential.isNotBlank() },
            ),
            templates = templates.copy(
                letters = letters,
                defaultLetterId = defaultLetterId,
                coverLetter = letters.first { it.id == defaultLetterId }.body,
                resumeMode = if (templates.resumeMode == "tailored") "tailored" else "default",
                followUpAfterDays = templates.followUpAfterDays.coerceIn(1, 90),
                maxFollowUps = templates.maxFollowUps.coerceIn(0, 10),
                aiBaseUrl = templates.aiBaseUrl.ifBlank { "https://api.openai.com/v1" },
                aiModel = templates.aiModel.ifBlank { "gpt-4o-mini" },
            ),
            filters = filters.copy(
                locations = uniqueLines(filters.locations),
                workModes = uniqueLines(filters.workModes),
                employmentTypes = uniqueLines(filters.employmentTypes),
            ),
        )
    }

    fun headerFor(field: String): String {
        if (field.startsWith("extra:")) {
            val key = field.removePrefix("extra:")
            return columns.extras.firstOrNull { it.key == key }?.header?.trim().orEmpty()
        }
        if (!isColumnKey(field)) return ""
        return columns.header(field).trim()
    }

    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            encodeDefaults = true
            explicitNulls = false
            isLenient = true
        }

        fun parse(text: String): AppConfig = json.decodeFromString(serializer(), text).normalized()
    }

    fun encode(): String = json.encodeToString(serializer(), this)
}

private fun uniqueLines(lines: List<String>): List<String> {
    val seen = HashSet<String>()
    return lines.map { it.trim() }.filter { it.isNotEmpty() && seen.add(it.lowercase()) }.take(40)
}

val DEFAULT_MAP: Map<String, String> = linkedMapOf(
    "id" to "",
    "company" to "Company Name",
    "role" to "Job Title",
    "location" to "Location",
    "jd" to "",
    "contactName" to "HR/Recruiter Name",
    "emails" to "HR/Recruiter Email",
    "applyLink" to "Application URL",
    "source" to "Source",
    "priority" to "Match Score",
    "resumeMode" to "",
    "notes" to "Notes",
    "coverLetter" to "",
    "status" to "Applied Status",
    "appliedAt" to "",
    "lastEmailAt" to "",
    "followUpAt" to "",
    "followUpCount" to "",
    "lastError" to "",
)

/** Columns on the tracker that the desk keeps, but does not use to send mail. */
val DEFAULT_EXTRAS = listOf(
    ExtraColumn("found_date", "Found Date"),
    ExtraColumn("work_mode", "Work Mode"),
    ExtraColumn("experience_required", "Experience Required"),
    ExtraColumn("employment_type", "Employment Type"),
    ExtraColumn("salary", "Salary"),
    ExtraColumn("posted_date", "Posted Date"),
    ExtraColumn("missing_skills", "Missing Skills"),
    ExtraColumn("matching_skills", "Matching Skills"),
    ExtraColumn("match_reason", "Match Reason"),
    ExtraColumn("career_url", "Company Career URL"),
    ExtraColumn("job_status", "Job Status"),
    ExtraColumn("verified_at", "Verified At"),
    ExtraColumn("recruiter_role", "HR/Recruiter Role"),
    ExtraColumn("recruiter_phone", "HR/Recruiter Phone"),
    ExtraColumn("contact_source", "Contact Source"),
    ExtraColumn("email_draft_status", "Email Draft Status"),
)

/**
 * Headers for a sheet the app creates itself ("Create a jobs sheet for me"). Every desk field
 * has a column, including the tracking ones, so nothing is skipped on write-back.
 */
val NEW_SHEET_HEADERS = listOf(
    "ID", "Company Name", "Job Title", "Location", "Job Description", "HR/Recruiter Name", "HR/Recruiter Email",
    "Application URL", "Source", "Match Score", "Salary", "Work Mode", "Notes", "Applied Status",
    "Applied At", "Last Email At", "Follow-up Date", "Follow-ups Sent", "Last Error",
)

val NEW_SHEET_MAP: Map<String, String> = linkedMapOf(
    "id" to "ID", "company" to "Company Name", "role" to "Job Title", "location" to "Location",
    "jd" to "Job Description", "contactName" to "HR/Recruiter Name", "emails" to "HR/Recruiter Email",
    "applyLink" to "Application URL", "source" to "Source", "priority" to "Match Score", "resumeMode" to "",
    "notes" to "Notes", "coverLetter" to "", "status" to "Applied Status", "appliedAt" to "Applied At",
    "lastEmailAt" to "Last Email At", "followUpAt" to "Follow-up Date", "followUpCount" to "Follow-ups Sent",
    "lastError" to "Last Error",
)

val DEFAULT_STATUSES = listOf(
    StatusOption("Not Applied", "pending"),
    StatusOption("Applied", "waiting"),
    StatusOption("Followed up", "waiting"),
    StatusOption("Replied", "active"),
    StatusOption("Interview", "active"),
    StatusOption("Offer", "good"),
    StatusOption("Rejected", "bad"),
    StatusOption("Skipped", "closed"),
)

const val DEFAULT_COVER_LETTER = """Hi {{contactName|Sir/Ma'am}},

I am writing to apply for the {{role}} role at {{company}}.

{{summary}}

My resume is attached. I would welcome the chance to talk about how I can help.

Thank you for your time.

{{signature}}"""

const val DEFAULT_FOLLOW_UP = """Hi {{contactName|Sir/Ma'am}},

I applied for the {{role}} role at {{company}} on {{appliedDate}} and wanted to follow up. I remain interested and would be glad to share more.

Thank you,
{{signature}}"""

fun normalizeSpreadsheetId(input: String): String {
    val trimmed = input.trim()
    return Regex("/spreadsheets/d/([a-zA-Z0-9-_]+)").find(trimmed)?.groupValues?.get(1) ?: trimmed
}

fun describeSchedule(schedule: ScheduleConfig): String {
    if (!schedule.enabled) return "Automation is paused."
    val names = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    val days = schedule.days.sorted().joinToString(", ") { names.getOrElse(it) { "$it" } }
    val mode = if (schedule.dryRun) "Dry run only. " else ""
    return "$mode$days at %02d:%02d (%s).".format(schedule.hour, schedule.minute, schedule.timezone)
}

fun priorityRank(value: String): Double {
    val text = value.trim().lowercase()
    if (text == "high" || text == "urgent" || text == "1") return 0.0
    if (text == "medium" || text == "med" || text == "2") return 1.0
    if (text == "low" || text == "3") return 2.0
    if (text.isEmpty()) return 5.0
    val parsed = text.toDoubleOrNull() ?: return 5.0
    return if (parsed > 10) -parsed else parsed
}
