package com.abhivanya.bossguide.domain

/*
 * Ported from boss-guide/server/src/domain: headers.ts, sheetColumns.ts, syncPlan.ts.
 * Pure: no Google, no database. Keep the rules in step with the web desk.
 */

// ---- headers.ts ----

fun columnLetter(index: Int): String {
    var n = index + 1
    val letters = StringBuilder()
    while (n > 0) {
        val rem = (n - 1) % 26
        letters.insert(0, ('A' + rem))
        n = (n - 1) / 26
    }
    return letters.toString()
}

fun headerIndex(headers: List<String>, name: String): Int {
    val want = name.trim().lowercase()
    if (want.isEmpty()) return -1
    return headers.indexOfFirst { it.trim().lowercase() == want }
}

fun quoteSheet(name: String): String = "'" + name.replace("'", "''") + "'"

// ---- sheetColumns.ts ----

private fun headerText(header: String) =
    header.trim().lowercase().replace(Regex("[_/]+"), " ").replace(Regex("\\s+"), " ")

private fun Regex.hit(text: String) = containsMatchIn(text)

fun columnRole(header: String): String {
    val text = headerText(header)
    if (text.isEmpty()) return "other"
    if (text.contains("email") || text.contains("e-mail")) return "emails"
    if (Regex("\\b(phone|mobile|whatsapp)\\b").hit(text)) return "phone"
    if (Regex("\\b(contact|recruiter|hiring manager|hr)\\b").hit(text) && Regex("\\b(name|person|people)\\b").hit(text)) return "contactName"
    if (Regex("^(contacts?|recruiters?|hiring managers?)$").matches(text)) return "contactName"
    if (text == "jd" || text == "description" ||
        Regex("\\b(job description|job details|jd details|responsibilities|requirements|about the role|about the job)\\b").hit(text)
    ) return "jd"
    return "other"
}

/** Matches a sheet header to a desk field. A career URL or job status stays an extra column. */
fun fieldForHeader(header: String): String? {
    val text = headerText(header)
    if (text.isEmpty()) return null
    if (text.contains("email") || text.contains("e-mail")) return "emails"
    if (Regex("\\b(phone|mobile|whatsapp)\\b").hit(text)) return null
    if (Regex("\\b(contact|recruiter|hiring manager|hr)\\b").hit(text) && Regex("\\b(name|person|people)\\b").hit(text)) return "contactName"
    if (Regex("^(contacts?|recruiters?|hiring managers?)$").matches(text)) return "contactName"
    if (text == "jd" || text == "description" ||
        Regex("\\b(job description|full job description|job details|responsibilities|requirements|about the role|about the job)\\b").hit(text)
    ) return "jd"
    if (Regex("\\b(career|website)\\b").hit(text) || (Regex("\\burl\\b").hit(text) && !Regex("\\b(apply|application)\\b").hit(text))) return null
    if (Regex("\\b(apply|application)\\b").hit(text) && Regex("\\b(url|link)\\b").hit(text)) return "applyLink"
    if (Regex("\\bjob status\\b").hit(text) || Regex("\\bopening status\\b").hit(text)) return null
    if (text == "status" || Regex("\\bapplied status\\b").hit(text)) return "status"
    if (Regex("\\b(company|employer|organisation|organization)\\b").hit(text)) return "company"
    if (Regex("\\b(job title|role|position|designation)\\b").hit(text)) return "role"
    if (text == "location" || text == "city") return "location"
    if (Regex("\\b(match score|priority)\\b").hit(text) || text == "score") return "priority"
    if (text == "source" || text == "job source") return "source"
    if (text == "notes" || text == "note") return "notes"
    if (Regex("\\bcover letter\\b").hit(text)) return "coverLetter"
    if (Regex("\\bresume mode\\b").hit(text)) return "resumeMode"
    // Tracking columns written by the phone's own "Create a jobs sheet" (and readable from any sheet).
    if (text == "id" || text == "row id") return "id"
    if (text == "applied at" || text == "applied on" || text == "applied date") return "appliedAt"
    if (text == "last email at" || text == "last email") return "lastEmailAt"
    if (Regex("^(next )?follow ?-?up (date|on|at)$").matches(text)) return "followUpAt"
    if (Regex("^follow ?-?ups? (sent|count)$").matches(text)) return "followUpCount"
    if (text == "last error" || text == "error") return "lastError"
    return null
}

data class Absorbed(val columns: ColumnConfig, val added: List<String>, val changed: Boolean)

private val BINDABLE = listOf("jd", "emails", "contactName")

/**
 * New sheet headers are adopted on sync. A blank job description, contact name, or email slot
 * takes the first matching header. Later columns with the same job are kept and still used.
 */
fun absorbHeaders(columns: ColumnConfig, headers: List<String>): Absorbed {
    val present = headers.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
    val map = COLUMN_KEYS.associateWith { columns.map[it].orEmpty() }.toMutableMap()
    for (key in COLUMN_KEYS) {
        val current = map[key].orEmpty().trim()
        if (current.isNotEmpty() && current.lowercase() !in present) map[key] = ""
    }
    val extras = columns.extras.filter { it.header.trim().lowercase() in present }.toMutableList()
    val claimed = HashSet<String>()
    for (key in COLUMN_KEYS) map[key].orEmpty().trim().lowercase().takeIf { it.isNotEmpty() }?.let { claimed += it }
    for (extra in extras) claimed += extra.header.trim().lowercase()
    val usedKeys = HashSet<String>(COLUMN_KEYS + extras.map { it.key })
    val added = mutableListOf<String>()

    for (header in headers) {
        val name = header.trim()
        val token = name.lowercase()
        if (name.isEmpty() || token in claimed) continue
        claimed += token
        val field = fieldForHeader(name)
        val role = columnRole(name)
        if (field != null && map[field].orEmpty().isBlank()) {
            map[field] = name
            added += name
            continue
        }
        if (role in BINDABLE && map[role].orEmpty().isBlank()) {
            map[role] = name
            added += name
            continue
        }
        extras += ExtraColumn(freshKey(name, usedKeys), name)
        added += name
    }
    val next = ColumnConfig(map, extras)
    val changed = added.isNotEmpty() || columns.map.filterKeys { it in COLUMN_KEYS } != map || columns.extras != extras
    return Absorbed(next, added, changed)
}

private fun freshKey(header: String, used: MutableSet<String>): String {
    var key = header.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(40)
    if (key.isEmpty() || key in used) key = "x_${key.ifEmpty { "field" }}".take(40)
    var next = key
    var n = 2
    while (next in used) {
        next = "${key.take(36)}_$n"
        n += 1
    }
    used += next
    return next
}

data class Assembled(val jd: String, val emails: String, val contactName: String)

/** Folds extra job-description and contact columns into the fields the letter and the list use. */
fun assembleFields(
    jd: String,
    emails: String,
    contactName: String,
    extras: Map<String, String>,
    columns: ColumnConfig,
    present: Map<String, Boolean>,
    brief: String,
): Assembled {
    val emailList = splitList(emails).toMutableList()
    val names = splitList(contactName).toMutableList()
    val jdParts = mutableListOf<String>()
    val description = genuineProse(jd)
    if (present["jd"] == true && description.isNotEmpty()) jdParts += description
    val briefText = genuineProse(brief)
    if (briefText.isNotEmpty() && jdParts.none { it.contains(briefText) }) jdParts += briefText

    for (extra in columns.extras) {
        val value = extras[extra.key].orEmpty().trim()
        if (genuineDetail(value).isEmpty()) continue
        when (columnRole(extra.header)) {
            "emails" -> pushUnique(emailList, value)
            "contactName" -> pushUnique(names, value)
            "jd" -> if (jdParts.none { it.contains(value) }) jdParts += value
        }
    }
    return Assembled(jdParts.joinToString("\n\n"), emailList.joinToString(", "), names.joinToString(", "))
}

private fun splitList(value: String): List<String> =
    value.split(Regex("[,;\\n]+")).map { genuineDetail(it) }.filter { it.isNotEmpty() }

private fun pushUnique(list: MutableList<String>, value: String) {
    val parts = splitList(value).ifEmpty { listOf(value) }
    for (part in parts) {
        if (list.any { it.lowercase() == part.lowercase() }) continue
        list += part
    }
}

// ---- syncPlan.ts ----

/** A row as read from the sheet (or as the desk last agreed it). Dates are yyyy-MM-dd. */
data class SheetRow(
    val company: String = "",
    val role: String = "",
    val location: String = "",
    val jd: String = "",
    val contactName: String = "",
    val emails: String = "",
    val applyLink: String = "",
    val source: String = "",
    val priority: String = "",
    val resumeMode: String = "",
    val notes: String = "",
    val coverLetter: String = "",
    val status: String = "",
    val appliedAt: String = "",
    val lastEmailAt: String = "",
    val followUpAt: String = "",
    val followUpCount: String = "",
    val lastError: String = "",
    val extras: Map<String, String> = emptyMap(),
) {
    fun get(field: String): String = when (field) {
        "company" -> company; "role" -> role; "location" -> location; "jd" -> jd
        "contactName" -> contactName; "emails" -> emails; "applyLink" -> applyLink; "source" -> source
        "priority" -> priority; "resumeMode" -> resumeMode; "notes" -> notes; "coverLetter" -> coverLetter
        "status" -> status; "appliedAt" -> appliedAt; "lastEmailAt" -> lastEmailAt; "followUpAt" -> followUpAt
        "followUpCount" -> followUpCount; "lastError" -> lastError
        else -> ""
    }

    fun isBlank(id: String) = listOf(id, company, role, emails, jd, contactName, applyLink, status).all { it.isBlank() }
}

data class LocalRow(val row: SheetRow, val agreedStatus: String, val ownedTracking: Boolean)

data class CellWrite(val field: String, val value: String)

data class Plan(
    val sheetKey: String,
    val content: SheetRow,
    val extras: Map<String, String>,
    val status: String,
    val ownedTracking: Boolean,
    val writes: List<CellWrite>,
    val agreedIfUnpushed: String,
    val changed: Boolean,
)

val CONTENT_FIELDS = listOf("company", "role", "location", "jd", "contactName", "emails", "applyLink", "source", "priority", "resumeMode", "notes", "coverLetter")
val TRACKING_FIELDS = listOf("appliedAt", "lastEmailAt", "followUpAt", "followUpCount", "lastError")

fun normCount(value: String): String = (value.trim().toIntOrNull()?.takeIf { it >= 0 } ?: 0).toString()

/**
 * Decides what a sheet row should become. Job details come from the sheet when that column is
 * present. Status stays local when the sheet cell still matches the last value we agreed.
 * Tracking dates stay local after the desk has sent mail (ownedTracking); until then, tracking
 * cells already filled in the sheet are imported.
 */
fun planRow(
    sheetKey: String,
    writeId: Boolean,
    sheet: SheetRow,
    local: LocalRow?,
    options: List<StatusOption>,
    fallbackStatus: String,
    present: Map<String, Boolean>,
    foundExtras: List<String>,
): Plan {
    val base = local?.row ?: SheetRow()
    fun content(field: String): String =
        if (present[field] == true) sheet.get(field).take(if (field == "jd") 100_000 else 20_000) else base.get(field)
    val extras = (local?.row?.extras ?: emptyMap()).toMutableMap()
    for (key in foundExtras) extras[key] = sheet.extras[key].orEmpty()

    val status = when {
        local == null -> canonicalStatus(if (present["status"] == true) sheet.status else "", options, fallbackStatus)
        present["status"] != true -> canonicalStatus(local.row.status, options, fallbackStatus)
        else -> canonicalStatus(decideStatus(sheet.status, local.row.status, local.agreedStatus, fallbackStatus), options, fallbackStatus)
    }

    val owned = local?.ownedTracking ?: false
    fun take(field: String) = if (present[field] == true) sheet.get(field) else ""
    val tracking = if (owned) {
        listOf(
            normalizeDate(base.appliedAt), normalizeDate(base.lastEmailAt), normalizeDate(base.followUpAt),
            normCount(base.followUpCount), base.lastError,
        )
    } else {
        listOf(
            normalizeDate(take("appliedAt")), normalizeDate(take("lastEmailAt")), normalizeDate(take("followUpAt")),
            normCount(take("followUpCount").ifEmpty { "0" }), take("lastError").trim(),
        )
    }
    val trackingMap = TRACKING_FIELDS.zip(tracking).toMap()

    val writes = mutableListOf<CellWrite>()
    if (writeId) writes += CellWrite("id", sheetKey)
    if (present["status"] == true && status != sheet.status.trim()) writes += CellWrite("status", status)
    if (owned) {
        for (field in TRACKING_FIELDS) {
            if (present[field] != true) continue
            val next = trackingMap.getValue(field).let { if (field == "followUpCount") normCount(it) else if (field == "lastError") it.trim() else normalizeDate(it) }
            val current = sheet.get(field).let { if (field == "followUpCount") normCount(it) else if (field == "lastError") it.trim() else normalizeDate(it) }
            if (next != current) writes += CellWrite(field, next)
        }
    }

    val next = SheetRow(
        company = content("company"), role = content("role"), location = content("location"), jd = content("jd"),
        contactName = content("contactName"), emails = content("emails"), applyLink = content("applyLink"),
        source = content("source"), priority = content("priority"), resumeMode = content("resumeMode"),
        notes = content("notes"), coverLetter = content("coverLetter"), status = status,
        appliedAt = trackingMap.getValue("appliedAt"), lastEmailAt = trackingMap.getValue("lastEmailAt"),
        followUpAt = trackingMap.getValue("followUpAt"), followUpCount = trackingMap.getValue("followUpCount"),
        lastError = trackingMap.getValue("lastError"), extras = extras,
    )
    val statusWrite = writes.any { it.field == "status" }
    val agreedIfUnpushed = if (statusWrite) local?.agreedStatus.orEmpty() else status
    val changed = local == null ||
        !sameText(local.row.status, status) ||
        CONTENT_FIELDS.any { local.row.get(it) != next.get(it) } ||
        TRACKING_FIELDS.any { f -> if (f == "followUpCount") normCount(local.row.get(f)) != normCount(next.get(f)) else local.row.get(f) != next.get(f) } ||
        local.row.extras != extras ||
        writeId
    return Plan(sheetKey, next, extras, status, owned, writes, agreedIfUnpushed, changed)
}
