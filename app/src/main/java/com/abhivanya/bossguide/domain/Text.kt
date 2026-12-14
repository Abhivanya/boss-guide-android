package com.abhivanya.bossguide.domain

/*
 * Ported from boss-guide/server/src/domain: text.ts, greeting.ts, template.ts, emails.ts,
 * status.ts, letters.ts, rank.ts. Keep the rules in step with the web desk.
 */

// ---- text.ts ----

fun escapeHtml(value: String): String =
    value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

fun oneLine(value: String, max: Int = 140): String =
    value.replace(Regex("[\\r\\n]+"), " ").replace(Regex("\\s+"), " ").trim().take(max)

fun sameText(left: String, right: String): Boolean = left.trim().lowercase() == right.trim().lowercase()

// ---- greeting.ts ----

private val PLACEHOLDER = Regex(
    "^(unknown|unkown|n/a|na|n\\.a\\.?|none|null|nil|not available|not disclosed|not mentioned|not provided|not specified|unavailable|tbd|tba|-+|—+|–+|\\.+|x+|xx+)$",
    RegexOption.IGNORE_CASE,
)

private val NOT_A_PERSON = Regex(
    "^(hr|hrs|human resources|recruiter|recruiters|recruitment|hiring manager|hiring team|talent acquisition|talent team|people team|team|sir|madam|ma'?am|dear|to whom it may concern|respected sir|respected ma'?am|hr team)$",
    RegexOption.IGNORE_CASE,
)

/** A real value. "Unknown", "N/A", and similar placeholders become blank. */
fun genuineDetail(value: String?): String {
    val text = (value ?: "").replace(Regex("\\s+"), " ").trim()
    if (text.isEmpty() || PLACEHOLDER.matches(text)) return ""
    return text
}

/** Drops placeholder lines, including "Salary: Unknown", from a block of text. */
fun genuineProse(value: String): String =
    value.split("\n").map { line ->
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return@map ""
        val labeled = Regex("^([^:]{1,48}):\\s*(.+)$").find(trimmed)
        if (labeled != null && genuineDetail(labeled.groupValues[2]).isEmpty()) return@map ""
        if (genuineDetail(trimmed).isNotEmpty()) trimmed else ""
    }.filter { it.isNotEmpty() }.joinToString("\n")

/**
 * Who the letter should greet. One real person and one address keeps the name. Several
 * addresses, or no real name, uses Sir/Ma'am. A single HR inbox with no person uses HR Team.
 */
fun greetingName(contactName: String, emailsRaw: String): String {
    val emails = parseEmails(emailsRaw)
    val names = uniqueIgnoreCase(people(contactName) + peopleFromAddresses(emailsRaw))
    if (emails.size > 1 || names.size > 1) return "Sir/Ma'am"
    if (names.size == 1) return names[0]
    if (emails.size == 1 && hrInbox(emails[0])) return "HR Team"
    return "Sir/Ma'am"
}

private fun people(value: String): List<String> =
    value.split(Regex("[,;/|&]+|\\s+and\\s+", RegexOption.IGNORE_CASE)).map { personName(it) }.filter { it.isNotEmpty() }

private fun peopleFromAddresses(raw: String): List<String> =
    raw.split(Regex("[,;\\n]+")).mapNotNull { part ->
        val named = Regex("^\\s*([^<@]+?)\\s*<[^>]+>").find(part) ?: return@mapNotNull null
        personName(named.groupValues[1]).ifEmpty { null }
    }

private val PERSON_CHARS = Regex("^\\p{L}[\\p{L}.'’\\- ]*$")

private fun personName(value: String): String {
    val text = genuineDetail(value).replace(Regex("^(mr|mrs|ms|miss|dr|prof)\\.?\\s+", RegexOption.IGNORE_CASE), "").trim()
    if (text.isEmpty() || NOT_A_PERSON.matches(text)) return ""
    if (Regex("@|\\d|https?:|www\\.", RegexOption.IGNORE_CASE).containsMatchIn(text)) return ""
    if (Regex("\\b(unknown|undisclosed|n/a|recruiter|recruitment|hiring|human resources|talent acquisition)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) return ""
    if (text.length > 60) return ""
    if (!PERSON_CHARS.matches(text)) return ""
    val words = text.split(" ").filter { it.isNotEmpty() }
    if (words.isEmpty() || words.size > 4) return ""
    if (words.any { it.length > 20 }) return ""
    return text
}

private fun hrInbox(email: String): Boolean {
    val local = email.substringBefore('@').replace(Regex("[._+\\-]"), "")
    return Regex(
        "^(hr|humanresources|careers?|jobs?|job|recruit(ment|ing)?|talent|hiring|people|apply|career|recruitmentteam|hrteam|hrdepartment)$",
        RegexOption.IGNORE_CASE,
    ).matches(local)
}

private fun uniqueIgnoreCase(values: List<String>): List<String> {
    val seen = HashSet<String>()
    return values.filter { seen.add(it.lowercase()) }
}

// ---- template.ts ----

private val TEMPLATE_VAR = Regex("\\{\\{\\s*([a-zA-Z0-9_]+)(?:\\|([^}]*))?\\s*\\}\\}")

/** {{role}} and {{contactName|Sir/Ma'am}}. A missing or placeholder value uses the fallback. */
fun renderTemplate(template: String, vars: Map<String, String>): String {
    val rendered = TEMPLATE_VAR.replace(template) { match ->
        val value = genuineDetail(vars[match.groupValues[1]])
        value.ifEmpty { match.groups[2]?.value ?: "" }
    }
    return polishLetter(rendered)
}

/** Takes out the empty pieces, so the sentence does not say "at Unknown" or "at ." */
fun polishLetter(text: String): String = text
    .replace(Regex("[ \\t]+\\n"), "\n")
    .replace(Regex("[ \\t]{2,}"), " ")
    .replace(Regex("\\s+\\b(at|in|from)\\s*(?=[,.;:!?]|$)", RegexOption.IGNORE_CASE), "")
    .replace(Regex("\\s+[—–-]\\s*$"), "")
    .replace(Regex("\\s+([,.;:!?])"), "$1")
    .replace(Regex("\\n{3,}"), "\n\n")
    .trim()

// ---- emails.ts ----

private val EMAIL_RE = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
private val EMAIL_FIND = Regex("[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}", RegexOption.IGNORE_CASE)

/** Pulls addresses out of a cell. "Ada <ada@x.com>, jobs@x.com" becomes two addresses. */
fun parseEmails(raw: String): List<String> {
    val found = mutableListOf<String>()
    for (part in raw.split(Regex("[,;\\n]+"))) {
        val email = EMAIL_FIND.find(part)?.value?.lowercase().orEmpty()
        if (email.isEmpty() || !EMAIL_RE.matches(email) || email in found) continue
        found += email
    }
    return found
}

/** Every address anywhere in a block of text (a shared job post). */
fun findEmails(text: String): List<String> =
    EMAIL_FIND.findAll(text).map { it.value.lowercase().trimEnd('.') }.distinct().toList()

data class Recipients(val to: List<String>, val cc: List<String>)

fun splitRecipients(raw: String, mode: String): Recipients {
    val emails = parseEmails(raw)
    if (mode == "all-to") return Recipients(emails, emptyList())
    return Recipients(emails.take(1), emails.drop(1))
}

// ---- status.ts ----

fun canonicalStatus(raw: String, options: List<StatusOption>, fallback: String): String {
    val trimmed = raw.trim()
    options.firstOrNull { sameText(it.label, trimmed) }?.let { return it.label }
    return trimmed.ifEmpty { fallback }
}

fun toneFor(status: String, options: List<StatusOption>): String =
    options.firstOrNull { sameText(it.label, status) }?.tone ?: "active"

/**
 * Sheet wins when the cell changed since the last agreement.
 * Otherwise the desk keeps its status (an email may already have been sent).
 */
fun decideStatus(sheetStatus: String, localStatus: String, agreedStatus: String, fallback: String): String {
    val sheet = sheetStatus.trim()
    val agreed = agreedStatus.trim()
    if (!sameText(sheet, agreed)) return sheet.ifEmpty { localStatus.trim().ifEmpty { fallback } }
    return localStatus.trim().ifEmpty { sheet.ifEmpty { fallback } }
}

fun matchesStatus(status: String, labels: List<String>): Boolean = labels.any { sameText(it, status) }

// ---- letters.ts ----

data class ChosenLetter(val body: String, val name: String, val source: String)

/**
 * A chosen saved letter wins. Text written on the job wins when that is selected.
 * Otherwise the letter marked as the default is used.
 */
fun resolveLetter(coverLetterId: String, rowText: String, letters: List<SavedLetter>, defaultLetterId: String, fallbackBody: String): ChosenLetter {
    val id = coverLetterId.trim()
    val saved = if (id.isNotEmpty() && id != "default" && id != "custom") letters.firstOrNull { it.id == id } else null
    if (saved != null) return ChosenLetter(saved.body, saved.name, "saved")
    val row = rowText.trim()
    if (row.isNotEmpty() && (id == "custom" || id.isEmpty())) return ChosenLetter(row, "Text on this job", "row")
    val fallback = letters.firstOrNull { it.id == defaultLetterId } ?: letters.firstOrNull()
    if (fallback != null) return ChosenLetter(fallback.body, fallback.name, "default")
    return ChosenLetter(fallbackBody, "Default", "default")
}

// ---- rank.ts ----

private val STOP = setOf(
    "the", "and", "for", "with", "you", "your", "our", "this", "that", "from", "are", "was", "were",
    "will", "have", "has", "not", "but", "can", "all", "any", "job", "role", "work", "team", "who",
    "what", "when", "where", "into", "about", "over", "they", "them", "their", "been", "being",
)

fun keywords(text: String): Set<String> =
    text.lowercase().split(Regex("[^a-z0-9+#.]+")).filter { it.length > 2 && it !in STOP }.toSet()

fun overlap(text: String, words: Set<String>): Int = keywords(text).count { it in words }

/** Stable sort: higher overlap with the job description first, original order otherwise. */
fun <T> sortByOverlap(items: List<T>, textOf: (T) -> String, words: Set<String>): List<T> =
    items.withIndex().sortedWith(compareByDescending<IndexedValue<T>> { overlap(textOf(it.value), words) }.thenBy { it.index }).map { it.value }
