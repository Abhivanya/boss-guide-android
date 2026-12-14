package com.abhivanya.bossguide.domain

/** What the Add job form can fill in from a shared post. Every field stays editable. */
data class PostGuess(
    val company: String = "",
    val role: String = "",
    val location: String = "",
    val emails: String = "",
    val applyLink: String = "",
    val salary: String = "",
    val workMode: String = "",
    val source: String = "",
    val jd: String = "",
)

private val URL = Regex("https?://[^\\s<>\"')]+", RegexOption.IGNORE_CASE)

/**
 * Reads a job post shared from LinkedIn, Chrome, WhatsApp or mail. It only fills what it can
 * see in the text: addresses, the link, and common "Role at Company" shapes.
 */
fun guessFromPost(subject: String, text: String): PostGuess {
    val all = listOf(subject, text).filter { it.isNotBlank() }.joinToString("\n").trim()
    val emails = findEmails(all).joinToString(", ")
    val link = URL.find(all)?.value?.trimEnd('.', ',', ';').orEmpty()
    val source = sourceOf(link, all)
    val lines = all.lines().map { it.trim() }.filter { it.isNotEmpty() && !URL.matches(it) }

    var role = ""
    var company = ""
    val patterns = listOf(
        Regex("^(.{2,80}?)\\s+(?:at|@)\\s+(.{2,60}?)(?:\\s*[|\\-–—(,]|$)", RegexOption.IGNORE_CASE),
        Regex("^(.{2,60}?)\\s+is\\s+hiring\\s*(?:an?|for)?\\s*:?\\s*(.{2,80}?)(?:\\s*[|\\-–—(,!.]|$)", RegexOption.IGNORE_CASE),
        Regex("^(?:hiring|we(?:'re| are) hiring|job opening|opening)\\s*[:\\-–—]?\\s*(?:an?\\s+)?(.{2,80}?)(?:\\s*[|\\-–—(,!.]|$)", RegexOption.IGNORE_CASE),
    )
    for (line in lines.take(6)) {
        val clean = line.removePrefix("Check out this job at ").trim()
        patterns[0].find(clean)?.let { m ->
            if (role.isEmpty()) { role = m.groupValues[1].trim(); company = m.groupValues[2].trim() }
        }
        if (role.isEmpty()) patterns[1].find(clean)?.let { m -> company = m.groupValues[1].trim(); role = m.groupValues[2].trim() }
        if (role.isEmpty()) patterns[2].find(clean)?.let { m -> role = m.groupValues[1].trim() }
        if (role.isNotEmpty()) break
    }
    Regex("(?:company|organisation|organization|employer)\\s*[:\\-–]\\s*(.{2,60})", RegexOption.IGNORE_CASE).find(all)?.let { if (company.isEmpty()) company = it.groupValues[1].trim() }
    Regex("(?:role|position|title|designation)\\s*[:\\-–]\\s*(.{2,80})", RegexOption.IGNORE_CASE).find(all)?.let { if (role.isEmpty()) role = it.groupValues[1].trim() }

    val location = Regex("(?:location|based in|city)\\s*[:\\-–]\\s*([^\\n|]{2,60})", RegexOption.IGNORE_CASE).find(all)?.groupValues?.get(1)?.trim().orEmpty()
    val workMode = when {
        Regex("\\bhybrid\\b", RegexOption.IGNORE_CASE).containsMatchIn(all) -> "Hybrid"
        Regex("\\b(remote|work from home|wfh)\\b", RegexOption.IGNORE_CASE).containsMatchIn(all) -> "Remote"
        Regex("\\b(on-?site|in office|work from office|wfo)\\b", RegexOption.IGNORE_CASE).containsMatchIn(all) -> "On-site"
        else -> ""
    }
    val salary = Regex("(?:salary|ctc|package|stipend|compensation)\\s*[:\\-–]?\\s*([^\\n]{2,50})", RegexOption.IGNORE_CASE).find(all)?.groupValues?.get(1)?.trim()
        ?: Regex("(₹|rs\\.?|inr|\\$)\\s?[\\d,.]+\\s*(?:k|l|lpa|lakh|lakhs|cr)?(?:\\s*[-–to]+\\s*(₹|rs\\.?|inr|\\$)?\\s?[\\d,.]+\\s*(?:k|l|lpa|lakh|lakhs|cr)?)?", RegexOption.IGNORE_CASE).find(all)?.value
        ?: Regex("[\\d.]+\\s*(?:-|–|to)\\s*[\\d.]+\\s*(?:lpa|lakh|lakhs)", RegexOption.IGNORE_CASE).find(all)?.value
        ?: ""

    return PostGuess(
        company = company.take(80), role = role.take(100), location = location, emails = emails, applyLink = link,
        salary = salary.take(60), workMode = workMode, source = source, jd = all.take(20_000),
    )
}

private fun sourceOf(link: String, text: String): String {
    val host = Regex("https?://(?:www\\.)?([^/]+)", RegexOption.IGNORE_CASE).find(link)?.groupValues?.get(1)?.lowercase().orEmpty()
    return when {
        "linkedin" in host -> "LinkedIn"
        "naukri" in host -> "Naukri"
        "indeed" in host -> "Indeed"
        "wellfound" in host || "angel.co" in host -> "Wellfound"
        "instahyre" in host -> "Instahyre"
        "glassdoor" in host -> "Glassdoor"
        "whatsapp" in text.lowercase() -> "WhatsApp"
        host.isNotEmpty() -> host
        else -> "Shared to phone"
    }
}
