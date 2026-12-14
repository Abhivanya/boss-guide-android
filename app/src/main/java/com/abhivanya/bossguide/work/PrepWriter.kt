package com.abhivanya.bossguide.work

import com.abhivanya.bossguide.data.SecretStore
import com.abhivanya.bossguide.data.Store
import com.abhivanya.bossguide.domain.AppConfig
import com.abhivanya.bossguide.domain.DetectedPrep
import com.abhivanya.bossguide.domain.Job
import com.abhivanya.bossguide.domain.PrepDay
import com.abhivanya.bossguide.domain.PrepGuide
import com.abhivanya.bossguide.domain.PrepItem
import com.abhivanya.bossguide.domain.PrepRound
import com.abhivanya.bossguide.domain.PrepSection
import com.abhivanya.bossguide.domain.StoredGuide
import com.abhivanya.bossguide.domain.buildLocalGuide
import com.abhivanya.bossguide.domain.detectPrep
import com.abhivanya.bossguide.domain.genuineDetail
import com.abhivanya.bossguide.domain.genuineProse
import com.abhivanya.bossguide.domain.jobBrief
import com.abhivanya.bossguide.domain.readExtra
import com.abhivanya.bossguide.domain.readJsonObjectText
import com.abhivanya.bossguide.domain.splitSkills
import com.abhivanya.bossguide.net.ApiException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Builds and stores a job-specific interview guide from the job and the profile
 * (services/prep.ts). The local question banks always work; AI rewrites sections when it is on.
 */
class PrepWriter(private val store: Store, private val secrets: SecretStore) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; isLenient = true; encodeDefaults = true; explicitNulls = false }

    suspend fun load(jobId: String): StoredGuide? =
        store.guide(jobId)?.let { (data, _) -> runCatching { json.decodeFromString(StoredGuide.serializer(), data) }.getOrNull() }

    suspend fun markPracticed(jobId: String, itemId: String, practiced: Boolean): StoredGuide {
        val current = load(jobId) ?: throw ApiException("PREP", "Write a guide before you mark questions.")
        val next = current.copy(guide = current.guide.withPracticed(itemId, practiced))
        store.saveGuide(jobId, json.encodeToString(StoredGuide.serializer(), next))
        return next
    }

    suspend fun generate(job: Job, progress: suspend (String) -> Unit = {}): StoredGuide {
        val config = store.configNow()
        val jd = job.jd.trim().ifEmpty { jobBrief(job.extras) }
        val matching = splitSkills(readExtra(job.extras, config.columns.extras, listOf("matching_skills"), Regex("matching skill", RegexOption.IGNORE_CASE)))
        val missing = splitSkills(readExtra(job.extras, config.columns.extras, listOf("missing_skills"), Regex("missing", RegexOption.IGNORE_CASE)))
        val detected = detectPrep(job.company, job.role, jd)
        val local = buildLocalGuide(job.company, job.role, jd, matching, missing, config.profile, detected)

        val key = secrets.get(SecretStore.AI_KEY)
        val stored = if (config.templates.useAi && !key.isNullOrBlank()) {
            withAi(config, key, job, jd, matching, missing, detected, local, progress)
        } else {
            StoredGuide("local", local)
        }
        store.saveGuide(job.id, json.encodeToString(StoredGuide.serializer(), stored))
        store.addActivity(job.id, "prep", "Wrote an interview guide for ${job.label}.", when (stored.source) {
            "local" -> "Used the built-in question banks and your profile."
            "mixed" -> "Wrote some sections with AI. The rest used the built-in banks."
            else -> "Wrote the guide with AI from your profile and the job description."
        })
        return stored
    }

    @Serializable
    private data class BriefReply(
        val rounds: List<PrepRound> = emptyList(),
        val whatTheyLookFor: List<String> = emptyList(),
        val studyFocus: List<String> = emptyList(),
        val howToTalk: List<String> = emptyList(),
        val plan: List<PrepDay> = emptyList(),
    )

    @Serializable
    private data class ItemsReply(val items: List<PrepItem> = emptyList())

    private suspend fun withAi(
        config: AppConfig, key: String, job: Job, jd: String, matching: List<String>, missing: List<String>,
        detected: DetectedPrep, local: PrepGuide, progress: suspend (String) -> Unit,
    ): StoredGuide {
        val facts = profileFacts(config)
        val jobJson = buildJsonObject {
            put("company", genuineDetail(job.company).ifEmpty { "the company" })
            put("role", genuineDetail(job.role).ifEmpty { "the role" })
            put("location", genuineDetail(job.location))
            put("jd", genuineProse(jd).replace(Regex("\\s+"), " ").trim().take(2200))
            put("matching", JsonArray(matching.map { JsonPrimitive(it) }))
            put("missing", JsonArray(missing.map { JsonPrimitive(it) }))
            put("stack", JsonArray(detected.stacks.map { JsonPrimitive(it) }))
        }.toString()
        var usedAi = false
        var usedLocal = false
        var guide = local

        progress("Writing the brief and study plan.")
        val brief = ask(config, key, facts, jobJson, listOf(
            "Write the interview brief, fit talk-track, and a short study plan for this job.",
            "Return JSON: { \"rounds\": [{\"name\",\"focus\",\"tip\"}], \"whatTheyLookFor\": string[], \"studyFocus\": string[], \"howToTalk\": string[], \"plan\": [{\"day\",\"tasks\": string[]}] }",
            "Keep rounds realistic. howToTalk must use only profile facts. If experience is missing, say so.",
        ).joinToString("\n"))?.let { runCatching { json.decodeFromString(BriefReply.serializer(), it) }.getOrNull() }
        if (brief != null) {
            usedAi = true
            guide = guide.copy(
                brief = guide.brief.copy(
                    rounds = brief.rounds.filter { it.name.isNotBlank() }.ifEmpty { guide.brief.rounds },
                    whatTheyLookFor = brief.whatTheyLookFor.ifEmpty { guide.brief.whatTheyLookFor },
                    studyFocus = brief.studyFocus.ifEmpty { guide.brief.studyFocus },
                ),
                fit = guide.fit.copy(howToTalk = brief.howToTalk.ifEmpty { guide.fit.howToTalk }),
                plan = brief.plan.filter { it.day.isNotBlank() }.ifEmpty { guide.plan },
            )
        } else usedLocal = true

        val sections = mutableListOf<PrepSection>()
        for (section in guide.sections) {
            if (!section.included) { sections += section; continue }
            progress("Writing the ${section.title} questions.")
            val items = askSection(config, key, facts, jobJson, section, matching)
            if (!items.isNullOrEmpty()) {
                usedAi = true
                sections += section.copy(items = items)
            } else {
                usedLocal = true
                sections += section
            }
        }
        guide = guide.copy(sections = sections).normalized()
        return StoredGuide(if (usedAi && usedLocal) "mixed" else if (usedAi) "ai" else "local", guide)
    }

    private suspend fun askSection(config: AppConfig, key: String, facts: String, jobJson: String, section: PrepSection, matching: List<String>): List<PrepItem>? {
        val extra = when (section.id) {
            "skills" -> "Write questions about these skills only: ${matching.joinToString(", ").ifEmpty { config.profile.skills.joinToString(", ").ifEmpty { "the profile skills" } }}."
            "dsa" -> "Write original coding problems. Do not copy LeetCode statements. Include approach and a short JavaScript sketch."
            "design" -> "Write design prompts, not code. Stay at the level of this role."
            else -> "Write interview questions and spoken answers for this section."
        }
        val kind = when (section.id) { "dsa" -> "dsa"; "design" -> "topic"; else -> "qa" }
        val text = ask(config, key, facts, jobJson, listOf(
            "Write the ${section.title} section of an interview guide for this job.",
            extra,
            "Return JSON: { \"items\": [{ \"kind\": \"$kind\", \"question\", \"answer\", \"why\", \"difficulty?\", \"topics?\", \"approach?\", \"code?\" }] }",
            if (section.id == "dsa") "6 items. kind must be dsa." else "6 to 8 items.",
            "Answers may use only the profile. Do not invent employers, titles, dates, metrics, degrees, or skills.",
        ).joinToString("\n")) ?: return null
        val items = runCatching { json.decodeFromString(ItemsReply.serializer(), text).items }.getOrNull() ?: return null
        return items.filter { it.question.isNotBlank() }.take(40).mapIndexed { i, item -> item.copy(id = "${section.id}-${i + 1}", practiced = false) }
    }

    private suspend fun ask(config: AppConfig, key: String, facts: String, jobJson: String, task: String): String? = runCatching {
        val text = Ai.chat(
            baseUrl = config.templates.aiBaseUrl,
            apiKey = key,
            model = config.templates.aiModel,
            temperature = 0.3,
            timeoutMs = 90_000,
            system = listOf(
                "You write interview preparation guides.",
                "Return JSON only. No markdown.",
                "Use only the facts in the profile. Do not invent employers, titles, dates, metrics, degrees, skills, or a person's name.",
                "If a fact is missing, say the candidate should use a real story and leave the invented detail out.",
                "Never write Unknown or N/A.",
            ).joinToString(" "),
            user = listOf(task, "Job JSON: $jobJson", "Profile JSON: $facts").joinToString("\n\n"),
        )
        if (text.isBlank()) null else readJsonObjectText(text)
    }.getOrNull()

    private fun profileFacts(config: AppConfig): String {
        val p = config.profile
        return buildJsonObject {
            put("name", genuineDetail(p.fullName))
            put("headline", genuineDetail(p.headline))
            put("summary", genuineProse(p.summary))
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
            put("location", genuineDetail(p.location))
        }.toString()
    }
}
