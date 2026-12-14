package com.abhivanya.bossguide.work

import com.abhivanya.bossguide.data.SecretStore
import com.abhivanya.bossguide.domain.AppConfig
import com.abhivanya.bossguide.domain.ChosenLetter
import com.abhivanya.bossguide.domain.Job
import com.abhivanya.bossguide.domain.SendKind
import com.abhivanya.bossguide.domain.calendarDay
import com.abhivanya.bossguide.domain.genuineDetail
import com.abhivanya.bossguide.domain.genuineProse
import com.abhivanya.bossguide.domain.greetingName
import com.abhivanya.bossguide.domain.jobBrief
import com.abhivanya.bossguide.domain.oneLine
import com.abhivanya.bossguide.domain.renderTemplate
import com.abhivanya.bossguide.domain.resolveLetter
import com.abhivanya.bossguide.domain.splitRecipients
import com.abhivanya.bossguide.mail.Attachment
import com.abhivanya.bossguide.net.ApiException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class ComposedLetter(
    val to: List<String>,
    val cc: List<String>,
    val subject: String,
    val text: String,
    val attachment: Attachment?,
    val notes: List<String>,
) {
    /** The record kept on the activity log, same layout as the web desk. */
    fun detail(): String = listOfNotNull(
        "To: ${to.joinToString(", ")}",
        if (cc.isNotEmpty()) "CC: ${cc.joinToString(", ")}" else null,
        "Subject: $subject",
        attachment?.let { "Attachment: ${it.filename}" } ?: "No attachment",
    ).plus(notes).plus(listOf("", text)).joinToString("\n")
}

/**
 * Builds the letter and the resume that would be sent (services/compose.ts). A saved cover letter
 * on the row wins. Otherwise the template is used, and AI may rewrite it when that is turned on.
 * AI is told to stick to the profile.
 */
class Letters(private val resumes: Resumes, private val secrets: SecretStore) {

    suspend fun compose(config: AppConfig, job: Job, kind: SendKind, withAttachment: Boolean = true): ComposedLetter {
        val described = if (job.jd.isNotBlank()) job else job.copy(jd = jobBrief(job.extras))
        val recipients = splitRecipients(described.emailsRaw, config.email.recipientMode)
        if (recipients.to.isEmpty()) throw ApiException("NO_EMAIL", "Add a contact email on this job before it can be sent.")

        val vars = templateVars(config, described)
        val notes = mutableListOf<String>()
        if (config.profile.fullName.isBlank()) notes += "Your profile name is empty, so the letter may not be signed."
        if (job.jd.isBlank() && described.jd.isNotBlank()) notes += "This job has no description, so the letter uses the match reason and skills."

        val chosen = resolveLetter(job.coverLetterId, job.coverLetter, config.templates.letters, config.templates.defaultLetterId, config.templates.coverLetter)
        val text = body(config, kind, vars, notes, chosen)
        val subjectTemplate = if (kind == SendKind.APPLY) config.templates.subject else config.templates.followUpSubject
        val subject = oneLine(renderTemplate(subjectTemplate, vars).ifBlank { "${job.role.ifBlank { "Job" }} application" })

        var attachment: Attachment? = null
        if (withAttachment && (kind == SendKind.APPLY || config.templates.attachResumeOnFollowUp)) {
            val choice = resolveResumeChoice(job.resumePick, job.resumeMode, config.templates.resumeMode)
            attachment = resumes.resumeFor(config, described)
            val tailored = choice is ResumeChoice.Mode && choice.mode == "tailored"
            notes += if (tailored) "Attached a resume written for ${job.role.ifBlank { "this job" }}." else "Attached ${attachment.filename}."
        }
        return ComposedLetter(recipients.to, recipients.cc, subject, text, attachment, notes)
    }

    private suspend fun body(config: AppConfig, kind: SendKind, vars: Map<String, String>, notes: MutableList<String>, chosen: ChosenLetter): String {
        if (kind == SendKind.APPLY && chosen.source == "row") {
            notes += "Used the cover letter written on this job."
            return renderTemplate(chosen.body, vars)
        }
        val template = if (kind == SendKind.APPLY) chosen.body else config.templates.followUpBody
        if (kind == SendKind.APPLY) {
            notes += if (chosen.source == "saved") "Used the saved letter “${chosen.name}”." else "Used the default letter “${chosen.name}”."
        }
        val rendered = renderTemplate(template, vars)
        if (!config.templates.useAi) return rendered
        val key = secrets.get(SecretStore.AI_KEY)
        if (key.isNullOrBlank()) {
            notes += "AI is on, but no API key is saved, so the template was used."
            return rendered
        }
        return try {
            val written = writeWithAi(config, key, kind, rendered, vars).trim()
            if (written.isEmpty()) {
                notes += "AI returned an empty letter, so the template was used."
                rendered
            } else {
                notes += "Wrote the letter with AI from your profile and the job description."
                written
            }
        } catch (e: Exception) {
            notes += "${e.message ?: "AI failed."} The template was used."
            rendered
        }
    }

    fun templateVars(config: AppConfig, job: Job): Map<String, String> {
        val zone = config.schedule.timezone
        val p = config.profile
        val base = mapOf(
            "fullName" to genuineDetail(p.fullName),
            "email" to genuineDetail(p.email),
            "phone" to genuineDetail(p.phone),
            "headline" to genuineDetail(p.headline),
            "summary" to genuineProse(p.summary),
            "profileLocation" to genuineDetail(p.location),
            "links" to genuineDetail(p.links),
            "company" to genuineDetail(job.company),
            "role" to genuineDetail(job.role),
            "location" to genuineDetail(job.location),
            "contactName" to greetingName(job.contactName, job.emailsRaw),
            "applyLink" to genuineDetail(job.applyLink),
            "jdExcerpt" to genuineProse(job.jd).replace(Regex("\\s+"), " ").trim().take(700),
            "today" to calendarDay(zone, System.currentTimeMillis()),
            "appliedDate" to (job.appliedAt?.let { calendarDay(zone, it) } ?: "recently"),
        )
        return base + ("signature" to renderTemplate(p.signature, base))
    }

    private suspend fun writeWithAi(config: AppConfig, key: String, kind: SendKind, template: String, vars: Map<String, String>): String {
        val p = config.profile
        val facts = buildJsonObject {
            put("name", vars["fullName"])
            put("headline", vars["headline"])
            put("summary", vars["summary"])
            put("skills", JsonArray(p.skills.map { genuineDetail(it) }.filter { it.isNotEmpty() }.map { JsonPrimitive(it) }))
            put("experience", JsonArray(p.experience.map { e ->
                buildJsonObject {
                    put("title", genuineDetail(e.title)); put("company", genuineDetail(e.company)); put("dates", genuineDetail(e.dates))
                    put("bullets", JsonArray(e.bullets.map { genuineDetail(it) }.filter { it.isNotEmpty() }.map { JsonPrimitive(it) }))
                }
            }))
            put("education", JsonArray(p.education.map { e ->
                buildJsonObject { put("school", genuineDetail(e.school)); put("credential", genuineDetail(e.credential)); put("dates", genuineDetail(e.dates)) }
            }))
            put("links", vars["links"]); put("email", vars["email"]); put("phone", vars["phone"]); put("location", vars["profileLocation"])
        }
        val task = if (kind == SendKind.APPLY) "Write a cover letter email body for this application." else "Write a short follow-up email body. Do not pretend they replied."
        return Ai.chat(
            baseUrl = config.templates.aiBaseUrl,
            apiKey = key,
            model = config.templates.aiModel,
            system = listOf(
                "You write job application emails.",
                "Use only the facts in the profile. Do not invent employers, titles, dates, metrics, degrees, skills, or a person's name.",
                "If a fact is missing, leave it out. Never write Unknown, N/A, or there.",
                "Greet the reader as ${vars["contactName"]}. Keep that greeting when it is Sir/Ma'am or HR Team.",
                "Return only the email body. No subject line.",
            ).joinToString(" "),
            user = listOf(
                task,
                "Greeting: ${vars["contactName"]}",
                "Company: ${vars["company"].orEmpty().ifEmpty { "Leave the company out." }}",
                "Role: ${vars["role"].orEmpty().ifEmpty { "Leave the role out." }}",
                "Location: ${vars["location"].orEmpty().ifEmpty { "Leave the location out." }}",
                "Job description: ${vars["jdExcerpt"].orEmpty().ifEmpty { "No job description was provided." }}",
                "Profile JSON: $facts",
                "Follow this shape and greeting style:",
                template,
            ).joinToString("\n\n"),
        )
    }
}
