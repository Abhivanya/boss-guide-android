package com.abhivanya.bossguide.google

import android.net.Uri
import com.abhivanya.bossguide.domain.AppConfig
import com.abhivanya.bossguide.domain.columnLetter
import com.abhivanya.bossguide.domain.headerIndex
import com.abhivanya.bossguide.domain.quoteSheet
import com.abhivanya.bossguide.net.ApiException
import com.abhivanya.bossguide.net.Http
import com.abhivanya.bossguide.net.arr
import com.abhivanya.bossguide.net.obj
import com.abhivanya.bossguide.net.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

data class SheetGrid(
    val title: String,
    val sheetNames: List<String>,
    val headers: List<String>,
    val rows: List<GridRow>,
)

data class GridRow(val rowNumber: Int, val cells: List<String>)

data class CellUpdate(val row: Int, val col: Int, val value: String)

/**
 * Google Sheets through the signed-in account. The sheet only has to be one this Google
 * account can open: no service account and no sharing step.
 */
class SheetsApi(private val auth: GoogleAuth) {

    suspend fun meta(spreadsheetId: String): Pair<String, List<String>> = guarded {
        val url = "$BASE/${enc(spreadsheetId)}?fields=properties.title,sheets.properties.title"
        val json = Http.getJson(url, auth.accessToken(), "SHEETS")
        val title = json.obj("properties")?.str("title") ?: "Spreadsheet"
        val names = json.arr("sheets").mapNotNull { it.obj("properties")?.str("title") }
        title to names
    }

    suspend fun readGrid(config: AppConfig): SheetGrid {
        requireTarget(config)
        val (title, names) = meta(config.sheet.spreadsheetId)
        if (config.sheet.sheetName !in names) {
            throw ApiException("SHEET_TAB", "There is no tab named “${config.sheet.sheetName}”. Tabs: ${names.joinToString(", ").ifEmpty { "none" }}.")
        }
        val values = values(config.sheet.spreadsheetId, "${quoteSheet(config.sheet.sheetName)}!A${config.sheet.headerRow}:ZZ")
        val headers = values.firstOrNull().orEmpty().map { it.trim() }
        if (headers.all { it.isEmpty() }) {
            throw ApiException("SHEET_HEADERS", "The header row is empty. Set the header row to the row that contains the column names.")
        }
        val rows = values.drop(1).mapIndexed { index, cells -> GridRow(config.sheet.headerRow + 1 + index, cells.map { it.trim() }) }
        return SheetGrid(title, names, headers, rows)
    }

    suspend fun headers(config: AppConfig): List<String> {
        requireTarget(config)
        val row = config.sheet.headerRow
        return values(config.sheet.spreadsheetId, "${quoteSheet(config.sheet.sheetName)}!A$row:ZZ$row").firstOrNull().orEmpty().map { it.trim() }
    }

    private suspend fun values(spreadsheetId: String, range: String): List<List<String>> = guarded {
        val url = "$BASE/${enc(spreadsheetId)}/values/${enc(range)}?valueRenderOption=FORMATTED_VALUE"
        val json = Http.getJson(url, auth.accessToken(), "SHEETS")
        (json["values"] as? JsonArray).orEmpty().map { row ->
            (row as? JsonArray).orEmpty().map { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }
        }
    }

    suspend fun writeCells(config: AppConfig, updates: List<CellUpdate>) {
        if (updates.isEmpty()) return
        requireTarget(config)
        val tab = quoteSheet(config.sheet.sheetName)
        for (chunk in updates.chunked(400)) guarded {
            val body = buildJsonObject {
                put("valueInputOption", "USER_ENTERED")
                putJsonArray("data") {
                    for (u in chunk) add(buildJsonObject {
                        put("range", "$tab!${columnLetter(u.col)}${u.row}")
                        putJsonArray("values") { add(buildJsonArray { add(JsonPrimitive(u.value)) }) }
                    })
                }
            }
            Http.sendJson("POST", "$BASE/${enc(config.sheet.spreadsheetId)}/values:batchUpdate", body, auth.accessToken(), "SHEETS")
        }
    }

    /** Writes desk fields to one row by header. Unmapped fields are skipped; missing headers are reported. */
    suspend fun writeMappedFields(config: AppConfig, sheetRow: Int, writes: List<Pair<String, String>>): List<String> {
        val headers = headers(config)
        val updates = mutableListOf<CellUpdate>()
        val skipped = mutableListOf<String>()
        for ((field, value) in writes) {
            val header = config.headerFor(field)
            if (header.isEmpty()) continue
            val col = headerIndex(headers, header)
            if (col < 0) { skipped += header; continue }
            updates += CellUpdate(sheetRow, col, value)
        }
        writeCells(config, updates)
        return skipped
    }

    /**
     * Adds one row under the last row of the tab, cells placed by header. Returns the new row
     * number. A field without a matching header is left out.
     */
    suspend fun appendRow(config: AppConfig, fields: Map<String, String>): Int {
        requireTarget(config)
        val headers = headers(config)
        if (headers.all { it.isBlank() }) throw ApiException("SHEET_HEADERS", "The sheet has no header row yet.")
        val cells = MutableList(headers.size) { "" }
        for ((field, value) in fields) {
            val col = headerIndex(headers, config.headerFor(field))
            if (col >= 0) cells[col] = value
        }
        val range = "${quoteSheet(config.sheet.sheetName)}!A${config.sheet.headerRow}:${columnLetter(headers.size - 1)}"
        val url = "$BASE/${enc(config.sheet.spreadsheetId)}/values/${enc(range)}:append?valueInputOption=USER_ENTERED&insertDataOption=INSERT_ROWS"
        val body = buildJsonObject { putJsonArray("values") { add(buildJsonArray { cells.forEach { add(JsonPrimitive(it)) } }) } }
        val json = guarded { Http.sendJson("POST", url, body, auth.accessToken(), "SHEETS") }
        val updated = json.obj("updates")?.str("updatedRange").orEmpty()
        return Regex("![A-Z]+(\\d+)").find(updated)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    /** Makes a new spreadsheet in the signed-in Drive with one tab and the given header row. */
    suspend fun create(title: String, tab: String, headers: List<String>): String = guarded {
        val body = buildJsonObject {
            putJsonObject("properties") { put("title", title) }
            putJsonArray("sheets") {
                add(buildJsonObject {
                    putJsonObject("properties") {
                        put("title", tab)
                        putJsonObject("gridProperties") { put("frozenRowCount", 1) }
                    }
                    putJsonArray("data") {
                        add(buildJsonObject {
                            put("startRow", 0)
                            put("startColumn", 0)
                            putJsonArray("rowData") {
                                add(buildJsonObject {
                                    putJsonArray("values") {
                                        headers.forEach { h ->
                                            add(buildJsonObject {
                                                putJsonObject("userEnteredValue") { put("stringValue", h) }
                                                putJsonObject("userEnteredFormat") { putJsonObject("textFormat") { put("bold", true) } }
                                            })
                                        }
                                    }
                                })
                            }
                        })
                    }
                })
            }
        }
        val json = Http.sendJson("POST", BASE, body, auth.accessToken(), "SHEETS")
        json.str("spreadsheetId") ?: throw ApiException("SHEET_CREATE", "Google did not return the new sheet.")
    }

    private fun requireTarget(config: AppConfig) {
        if (config.sheet.spreadsheetId.isBlank()) throw ApiException("SHEET_MISSING", "Add the spreadsheet link in Settings → Sheet.")
        if (config.sheet.sheetName.isBlank()) throw ApiException("SHEET_TAB", "Add the tab name: the sheet tab that holds the jobs, not the file name.")
    }

    /** Turns Google's answers into sentences that say what to do. */
    private suspend fun <T> guarded(block: suspend () -> T): T = try {
        block()
    } catch (e: ApiException) {
        val msg = e.message.orEmpty()
        val lower = msg.lowercase()
        throw when {
            lower.contains("has not been used") || lower.contains("is disabled") || lower.contains("api has not been enabled") ->
                ApiException("SHEETS_API_OFF", "The Google Sheets API is off in the Google Cloud project. Enable it under APIs & Services → Library, wait a minute, and try again.", e.httpStatus)
            lower.contains("insufficient") && lower.contains("scope") ->
                ApiException("SHEETS_SCOPE", "Google did not allow sheet access. Sign in again and tick “See, edit, create and delete your Google Sheets”.", e.httpStatus)
            e.httpStatus == 403 ->
                ApiException("SHEETS_FORBIDDEN", "Your Google account (${auth.account.value ?: "signed in"}) can't open that sheet. Open it with that account in Google Sheets, or ask the owner to share it with you.", 403)
            e.httpStatus == 404 -> ApiException("SHEETS_NOT_FOUND", "That spreadsheet was not found. Check the link.", 404)
            else -> e
        }
    }

    private fun enc(value: String) = Uri.encode(value)

    companion object {
        private const val BASE = "https://sheets.googleapis.com/v4/spreadsheets"
    }
}
