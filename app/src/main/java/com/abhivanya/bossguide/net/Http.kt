package com.abhivanya.bossguide.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

open class ApiException(
    val code: String,
    message: String,
    val httpStatus: Int = 0,
    val retryable: Boolean = false,
) : Exception(message)

object Http {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false; isLenient = true }

    val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

    /** One shared client: one connection pool and thread pool for the whole app. */
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(300, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun execute(request: Request): Response = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isCancelled) cont.resumeWithException(
                    ApiException("NETWORK", "Network error: ${e.message ?: e.javaClass.simpleName}", retryable = true),
                )
            }

            override fun onResponse(call: Call, response: Response) {
                @Suppress("DEPRECATION")
                cont.resume(response) { _ -> response.close() }
            }
        })
    }

    /** Executes and parses a JSON body; throws [ApiException] with the provider's message on errors. */
    suspend fun executeJson(request: Request, provider: String): JsonObject {
        val response = execute(request)
        val body = withContext(Dispatchers.IO) { response.use { it.body?.string().orEmpty() } }
        if (!response.isSuccessful) throw errorFrom(provider, response.code, body)
        if (body.isBlank()) return JsonObject(emptyMap())
        return runCatching { json.parseToJsonElement(body).jsonObject }
            .getOrElse { JsonObject(mapOf("raw" to json.parseToJsonElement("\"${body.take(200).replace("\"", "'")}\""))) }
    }

    suspend fun getJson(url: String, token: String? = null, provider: String): JsonObject =
        executeJson(Request.Builder().url(url).apply { token?.let { header("Authorization", "Bearer $it") } }.get().build(), provider)

    suspend fun postForm(url: String, fields: Map<String, String>, token: String? = null, provider: String): JsonObject {
        val form = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
        return executeJson(
            Request.Builder().url(url).apply { token?.let { header("Authorization", "Bearer $it") } }.post(form).build(),
            provider,
        )
    }

    suspend fun sendJson(method: String, url: String, body: JsonElement, token: String, provider: String): JsonObject =
        executeJson(
            Request.Builder().url(url).header("Authorization", "Bearer $token")
                .method(method, body.toString().toRequestBody(JSON_TYPE)).build(),
            provider,
        )

    fun errorFrom(provider: String, status: Int, body: String): ApiException {
        val parsed = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
        val error = parsed?.get("error")
        val message = when (error) {
            is JsonObject -> error["message"]?.jsonPrimitive?.contentOrNull
                ?: error["error_user_msg"]?.jsonPrimitive?.contentOrNull
            null -> null
            else -> error.jsonPrimitive.contentOrNull + (parsed["error_description"]?.jsonPrimitive?.contentOrNull?.let { ": $it" } ?: "")
        } ?: body.take(300).ifBlank { "HTTP $status" }
        val retryable = status == 429 || status >= 500
        val code = when (status) {
            401 -> "${provider}_UNAUTHORIZED"
            403 -> "${provider}_FORBIDDEN"
            429 -> "${provider}_RATE_LIMITED"
            else -> "${provider}_HTTP_$status"
        }
        return ApiException(code, "$provider: $message", status, retryable)
    }
}

fun JsonObject.str(key: String): String? = (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull

fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

fun JsonObject.arr(key: String): List<JsonObject> =
    (this[key] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
