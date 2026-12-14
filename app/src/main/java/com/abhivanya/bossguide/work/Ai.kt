package com.abhivanya.bossguide.work

import com.abhivanya.bossguide.net.ApiException
import com.abhivanya.bossguide.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** One OpenAI-compatible chat call. Letters and interview prep both use this (services/ai.ts). */
object Ai {
    suspend fun chat(
        baseUrl: String,
        apiKey: String,
        model: String,
        system: String,
        user: String,
        temperature: Double = 0.4,
        timeoutMs: Long = 45_000,
        jsonMode: Boolean = false,
    ): String = withTimeout(timeoutMs) {
        val body = buildJsonObject {
            put("model", model.ifBlank { "gpt-4o-mini" })
            put("temperature", temperature)
            if (jsonMode) put("response_format", buildJsonObject { put("type", "json_object") })
            putJsonArray("messages") {
                add(buildJsonObject { put("role", "system"); put("content", system) })
                add(buildJsonObject { put("role", "user"); put("content", user) })
            }
        }
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .post(body.toString().toRequestBody(Http.JSON_TYPE))
            .build()
        val response = Http.execute(request)
        val text = withContext(Dispatchers.IO) { response.use { it.body?.string().orEmpty() } }
        if (!response.isSuccessful) throw ApiException("AI", "The AI service refused the request (HTTP ${response.code}).", response.code)
        val json = runCatching { Http.json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return@withTimeout ""
        val first = (json["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
        ((first?.get("message") as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull.orEmpty()
    }
}
