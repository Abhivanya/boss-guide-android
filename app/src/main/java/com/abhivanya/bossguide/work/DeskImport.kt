package com.abhivanya.bossguide.work

import com.abhivanya.bossguide.data.Store
import com.abhivanya.bossguide.domain.AppConfig
import com.abhivanya.bossguide.domain.Job
import com.abhivanya.bossguide.domain.Transport
import com.abhivanya.bossguide.domain.jobFingerprint
import com.abhivanya.bossguide.net.ApiException
import com.abhivanya.bossguide.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Instant
import java.util.UUID

data class ImportResult(val jobs: Int, val resumes: Int, val notes: List<String>)

/**
 * Copies the web desk's configuration to the phone, so nothing has to be typed twice:
 * signs in with the desk password, reads /api/admin/settings (same JSON shape as [AppConfig]),
 * downloads the resumes, and brings over each job's applied and follow-up dates.
 * Passwords and keys are never sent by the desk, so mail switches to the Google sign-in.
 */
class DeskImport(private val store: Store, private val resumes: Resumes) {

    suspend fun run(rawUrl: String, password: String, progress: suspend (String) -> Unit = {}): ImportResult {
        val base = rawUrl.trim().trimEnd('/').let { if (it.startsWith("http")) it else "https://$it" }.removeSuffix("/api")
        progress("Signing in to the web desk.")
        val cookie = login(base, password)

        progress("Reading the settings.")
        val settings = getJson("$base/api/admin/settings", cookie)["settings"] as? JsonObject
            ?: throw ApiException("DESK", "The web desk did not return its settings.")
        val imported = AppConfig.json.decodeFromJsonElement(AppConfig.serializer(), settings)
        val notes = mutableListOf<String>()
        val current = store.configNow()
        val wasTransport = imported.email.transport
        store.saveConfig {
            imported.copy(
                // Mail goes through the Google sign-in: the desk never hands out its passwords.
                email = imported.email.copy(transport = Transport.GOOGLE),
                schedule = imported.schedule.copy(lastRunSlot = current.schedule.lastRunSlot),
                // The phone keeps its own files; the desk's file names are re-created below.
                meta = imported.meta.copy(resumeOriginalName = "", resumeStoredName = "", resumeUploadedAt = "", resumes = emptyList()),
            )
        }
        notes += "Copied the sheet link, columns, statuses, schedule, profile, letters and filters."
        if (wasTransport != Transport.GOOGLE) {
            notes += "The desk sent mail with ${if (wasTransport == "gmail") "a Gmail script" else wasTransport.uppercase()}. Its password can't be copied, so the phone sends from your Google sign-in. You can change this in Settings → Email."
        }
        if (imported.templates.useAi) notes += "AI letters are on. Add the AI key again in Settings → Letters; the desk does not share it."

        progress("Downloading resumes.")
        var files = 0
        if (imported.meta.resumeStoredName.isNotBlank()) {
            runCatching { download("$base/api/admin/resume", cookie) }.onSuccess { bytes ->
                resumes.setDefaultBytes(imported.meta.resumeOriginalName.ifBlank { "resume.pdf" }, bytes)
                files += 1
            }.onFailure { notes += "The default resume could not be downloaded: ${it.message}" }
        }
        for (saved in imported.meta.resumes) {
            runCatching { download("$base/api/admin/resumes/${saved.id}", cookie) }.onSuccess { bytes ->
                resumes.addBytes(saved.name, saved.originalName.ifBlank { saved.storedName }, bytes, id = saved.id)
                files += 1
            }.onFailure { notes += "Resume “${saved.name}” could not be downloaded." }
        }

        progress("Copying each job's history.")
        val jobs = importJobs(base, cookie)
        store.putKv(Store.KEY_DESK_URL, base)
        return ImportResult(jobs, files, notes)
    }

    /** Jobs with their tracking, so nothing is applied twice and follow-ups stay on schedule. */
    private suspend fun importJobs(base: String, cookie: String): Int {
        val existing = store.jobs.value.associateBy { it.sheetKey }
        val incoming = mutableListOf<Job>()
        var page = 1
        var pages = 1
        while (page <= pages && page <= 500) {
            val json = getJson("$base/api/admin/applications?page=$page", cookie)
            pages = (json["pageCount"] as? JsonPrimitive)?.intOrNull ?: 1
            for (item in (json["items"] as? JsonArray).orEmpty()) {
                val o = item as? JsonObject ?: continue
                val sheetKey = o.s("sheetKey")
                if (sheetKey.isBlank()) continue
                val prior = existing[sheetKey]
                val job = (prior ?: Job(id = UUID.randomUUID().toString(), sheetKey = sheetKey)).copy(
                    sheetRow = (o["sheetRow"] as? JsonPrimitive)?.intOrNull ?: 0,
                    company = o.s("company"), role = o.s("role"), location = o.s("location"),
                    jd = prior?.jd.orEmpty(),
                    contactName = o.s("contactName"), emailsRaw = o.s("emailsRaw"), applyLink = o.s("applyLink"),
                    source = o.s("source"), priority = o.s("priority"), resumeMode = o.s("resumeMode"), notes = o.s("notes"),
                    coverLetter = o.s("coverLetter"), coverLetterId = o.s("coverLetterId"), resumePick = o.s("resumePick"),
                    extras = (o["extras"] as? JsonObject)?.mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }.orEmpty(),
                    status = o.s("status"), agreedStatus = o.s("status"),
                    ownedTracking = (o["ownedTracking"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    appliedAt = o.time("appliedAt"), lastEmailAt = o.time("lastEmailAt"), followUpAt = o.time("followUpAt"),
                    followUpCount = (o["followUpCount"] as? JsonPrimitive)?.intOrNull ?: 0,
                    lastError = o.s("lastError"),
                    missingFromSheet = (o["missingFromSheet"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    pendingAppend = false,
                )
                incoming += job.copy(fingerprint = jobFingerprint(job))
            }
            page += 1
        }
        store.upsertJobs(incoming)
        if (incoming.isNotEmpty()) store.addActivity(null, "sync", "Copied ${incoming.size} jobs and their history from the web desk.")
        return incoming.size
    }

    private suspend fun login(base: String, password: String): String {
        val body = buildJsonObject { put("password", password) }.toString().toRequestBody(Http.JSON_TYPE)
        val response = try {
            Http.execute(Request.Builder().url("$base/api/admin/login").post(body).build())
        } catch (e: ApiException) {
            throw ApiException("DESK", "Could not reach the web desk at $base. Check the address.")
        }
        val text = withContext(Dispatchers.IO) { response.use { it.body?.string().orEmpty() } }
        if (response.code == 401) throw ApiException("DESK", "That password is not right.")
        if (!response.isSuccessful) throw ApiException("DESK", "The web desk answered HTTP ${response.code}. ${text.take(120)}")
        return response.headers("Set-Cookie").firstOrNull { it.startsWith("bossguide_admin=") }?.substringBefore(';')
            ?: throw ApiException("DESK", "The web desk did not start a session. Is this the Boss Guide address?")
    }

    private suspend fun getJson(url: String, cookie: String): JsonObject {
        val response = Http.execute(Request.Builder().url(url).header("Cookie", cookie).get().build())
        val text = withContext(Dispatchers.IO) { response.use { it.body?.string().orEmpty() } }
        if (!response.isSuccessful) throw ApiException("DESK", "The web desk answered HTTP ${response.code} for ${url.substringAfter("/api/")}.")
        return runCatching { Http.json.parseToJsonElement(text).jsonObject }.getOrElse { throw ApiException("DESK", "The web desk sent something that is not JSON.") }
    }

    private suspend fun download(url: String, cookie: String): ByteArray {
        val response = Http.execute(Request.Builder().url(url).header("Cookie", cookie).get().build())
        return withContext(Dispatchers.IO) {
            response.use {
                if (!it.isSuccessful) throw ApiException("DESK", "HTTP ${it.code}")
                it.body?.bytes() ?: ByteArray(0)
            }
        }
    }

    private fun JsonObject.s(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun JsonObject.time(key: String): Long? = s(key).takeIf { it.isNotBlank() }?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
}
