package com.abhivanya.bossguide.mail

import com.abhivanya.bossguide.data.SecretStore
import com.abhivanya.bossguide.domain.AppConfig
import com.abhivanya.bossguide.domain.Transport
import com.abhivanya.bossguide.google.GoogleAuth
import com.abhivanya.bossguide.net.ApiException
import com.abhivanya.bossguide.net.Http
import com.abhivanya.bossguide.net.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64

/**
 * Sends application email. The default is Gmail through the Google sign-in (nothing to type).
 * SMTP, Resend and the web desk's Gmail Apps Script work too.
 */
class Mailer(private val google: GoogleAuth, private val secrets: SecretStore) {

    suspend fun deliver(config: AppConfig, mail: OutboundMail) {
        if (mail.to.isEmpty()) throw ApiException("MAIL_NO_TO", "This job has no contact email.")
        val total = mail.attachments.sumOf { it.content.size }
        if (total > MAX_ATTACHMENT_BYTES) throw ApiException("MAIL_TOO_BIG", "The resume is larger than 18 MB. Choose a smaller file.")
        when (config.email.transport) {
            Transport.SMTP -> deliverSmtp(config, mail)
            Transport.RESEND -> deliverResend(config, mail)
            Transport.SCRIPT -> deliverScript(config, mail)
            else -> deliverGmail(config, mail)
        }
    }

    /** "Check connection" on Settings → Email. Returns a sentence for the screen. */
    suspend fun verify(config: AppConfig): String = when (config.email.transport) {
        Transport.SMTP -> {
            val password = secrets.get(SecretStore.SMTP_PASSWORD).orEmpty()
            if (config.email.host.isBlank() || config.email.user.isBlank() || password.isBlank()) {
                throw ApiException("SMTP", "Add the SMTP host, username, and password first.")
            }
            Smtp(config.email.host, config.email.port, config.email.secure, config.email.user, password).verify()
            "The email server accepted the username and password."
        }
        Transport.RESEND -> {
            if (!secrets.has(SecretStore.RESEND_KEY)) throw ApiException("RESEND", "Add a Resend API key.")
            if (config.email.fromEmail.isBlank()) throw ApiException("RESEND", "Add the From address Resend should use. It must be on a verified domain.")
            "The Resend key is saved. Send a test email to confirm it."
        }
        Transport.SCRIPT -> {
            postScript(config, buildJsonObject { put("ping", true) })
            "The Gmail script answered. Send a test email to confirm delivery."
        }
        else -> {
            val email = google.account.value ?: throw ApiException("GOOGLE_NOT_CONNECTED", "Sign in with Google first.")
            google.accessToken(forceRefresh = true)
            if (google.missingScopes.contains(GoogleAuth.SCOPE_GMAIL_SEND)) {
                throw ApiException("GMAIL_SCOPE", "Gmail sending was not allowed at sign-in. Sign in again and tick “Send email on your behalf”.")
            }
            "Mail will go out from $email. Send a test email to confirm."
        }
    }

    private fun fromName(config: AppConfig) = config.email.fromName.ifBlank { config.profile.fullName }

    private fun replyTo(config: AppConfig) = config.email.replyTo.ifBlank { config.profile.email }

    private suspend fun deliverGmail(config: AppConfig, mail: OutboundMail) {
        val account = google.account.value ?: throw ApiException("GOOGLE_NOT_CONNECTED", "Sign in with Google to send from Gmail (Settings → Google account).")
        val message = Mime.build(fromName(config), account, replyTo(config), mail)
        val request = Request.Builder()
            .url("https://gmail.googleapis.com/upload/gmail/v1/users/me/messages/send?uploadType=media")
            .header("Authorization", "Bearer ${google.accessToken()}")
            .post(message.toRequestBody("message/rfc822".toMediaType()))
            .build()
        try {
            Http.executeJson(request, "GMAIL")
        } catch (e: ApiException) {
            val lower = e.message.orEmpty().lowercase()
            throw when {
                lower.contains("has not been used") || lower.contains("is disabled") ->
                    ApiException("GMAIL_API_OFF", "The Gmail API is off in the Google Cloud project. Enable it under APIs & Services → Library, wait a minute, and try again.", e.httpStatus)
                e.httpStatus == 403 && lower.contains("scope") ->
                    ApiException("GMAIL_SCOPE", "Gmail sending was not allowed at sign-in. Sign in again and tick “Send email on your behalf”.", 403)
                else -> e
            }
        }
    }

    private suspend fun deliverSmtp(config: AppConfig, mail: OutboundMail) {
        val password = secrets.get(SecretStore.SMTP_PASSWORD).orEmpty()
        val from = config.email.fromEmail.ifBlank { config.email.user }
        if (from.isBlank()) throw ApiException("SMTP", "Add a From address in Settings → Email.")
        val message = Mime.build(fromName(config), from, replyTo(config), mail)
        Smtp(config.email.host, config.email.port, config.email.secure, config.email.user, password)
            .send(from, mail.to + mail.cc, message)
    }

    private suspend fun deliverResend(config: AppConfig, mail: OutboundMail) {
        val key = secrets.get(SecretStore.RESEND_KEY) ?: throw ApiException("RESEND", "Add a Resend API key in Settings → Email.")
        if (config.email.fromEmail.isBlank()) throw ApiException("RESEND", "Add a From address on a domain verified in Resend.")
        val body = buildJsonObject {
            put("from", if (fromName(config).isBlank()) config.email.fromEmail else "${fromName(config)} <${config.email.fromEmail}>")
            putJsonArray("to") { mail.to.forEach { add(JsonPrimitive(it)) } }
            if (mail.cc.isNotEmpty()) putJsonArray("cc") { mail.cc.forEach { add(JsonPrimitive(it)) } }
            replyTo(config).takeIf { it.isNotBlank() }?.let { put("reply_to", it) }
            put("subject", mail.subject)
            put("text", mail.text)
            put("html", Mime.letterHtml(mail.text))
            putJsonArray("attachments") {
                mail.attachments.forEach { a ->
                    add(buildJsonObject {
                        put("filename", Mime.attachmentName(a.filename))
                        put("content", Base64.getEncoder().encodeToString(a.content))
                    })
                }
            }
        }
        Http.sendJson("POST", "https://api.resend.com/emails", body, key, "RESEND")
    }

    private suspend fun deliverScript(config: AppConfig, mail: OutboundMail) {
        postScript(config, buildJsonObject {
            put("to", mail.to.joinToString(", "))
            put("cc", mail.cc.joinToString(", "))
            put("subject", mail.subject)
            put("text", mail.text)
            put("html", Mime.letterHtml(mail.text))
            put("fromName", fromName(config))
            put("replyTo", replyTo(config))
            putJsonArray("attachments") {
                mail.attachments.forEach { a ->
                    add(buildJsonObject {
                        put("filename", Mime.attachmentName(a.filename))
                        put("contentType", a.contentType)
                        put("content", Base64.getEncoder().encodeToString(a.content))
                    })
                }
            }
        })
    }

    /**
     * Google runs the script on the first POST, then redirects to an address that only accepts
     * GET. OkHttp follows a 302 with GET, which is exactly what is needed.
     */
    private suspend fun postScript(config: AppConfig, payload: kotlinx.serialization.json.JsonObject) {
        val url = config.email.gmailScriptUrl
        val secret = secrets.get(SecretStore.SCRIPT_SECRET)
        if (url.isBlank() || secret.isNullOrBlank()) throw ApiException("SCRIPT", "Add the Gmail script URL and secret in Settings → Email.")
        val body = kotlinx.serialization.json.JsonObject(payload + ("secret" to JsonPrimitive(secret)))
        val request = Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0")
            .post(body.toString().toRequestBody("text/plain;charset=utf-8".toMediaType()))
            .build()
        val response = Http.execute(request)
        val text = withContext(Dispatchers.IO) { response.use { it.body?.string().orEmpty() } }
        val parsed = runCatching { Http.json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (parsed?.get("ok")?.toString() == "true") return
        parsed?.str("error")?.let { throw ApiException("SCRIPT", it) }
        if (text.lowercase().contains("<html") || text.contains("accounts.google.com")) {
            throw ApiException("SCRIPT", "Gmail did not run the script. Deploy it as a web app, execute as you, and set access to Anyone.")
        }
        throw ApiException("SCRIPT", "The Gmail script did not accept the message. Check the URL and secret, then deploy the script again.")
    }

    companion object {
        const val MAX_ATTACHMENT_BYTES = 18 * 1024 * 1024
    }
}
