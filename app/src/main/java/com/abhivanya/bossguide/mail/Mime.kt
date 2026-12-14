package com.abhivanya.bossguide.mail

import com.abhivanya.bossguide.domain.escapeHtml
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.UUID

data class Attachment(val filename: String, val content: ByteArray, val contentType: String)

data class OutboundMail(
    val to: List<String>,
    val cc: List<String>,
    val subject: String,
    val text: String,
    val attachments: List<Attachment> = emptyList(),
)

/** Builds an RFC 5322 message: plain text + HTML, and attachments. CRLF line ends throughout. */
object Mime {
    fun build(fromName: String, fromEmail: String, replyTo: String, mail: OutboundMail): ByteArray {
        val mixed = "bg_mixed_" + UUID.randomUUID().toString().replace("-", "")
        val alt = "bg_alt_" + UUID.randomUUID().toString().replace("-", "")
        val out = StringBuilder()
        fun line(text: String = "") { out.append(text).append("\r\n") }

        line("From: ${address(fromName, fromEmail)}")
        line("To: ${mail.to.joinToString(", ")}")
        if (mail.cc.isNotEmpty()) line("Cc: ${mail.cc.joinToString(", ")}")
        if (replyTo.isNotBlank() && !replyTo.equals(fromEmail, ignoreCase = true)) line("Reply-To: $replyTo")
        line("Subject: ${encodeHeader(mail.subject)}")
        line("Date: ${DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now())}")
        line("Message-ID: <${UUID.randomUUID()}@bossguide.app>")
        line("MIME-Version: 1.0")
        line("Content-Type: multipart/mixed; boundary=\"$mixed\"")
        line()
        line("--$mixed")
        line("Content-Type: multipart/alternative; boundary=\"$alt\"")
        line()
        line("--$alt")
        line("Content-Type: text/plain; charset=UTF-8")
        line("Content-Transfer-Encoding: base64")
        line()
        line(base64(mail.text.replace("\r\n", "\n").replace("\n", "\r\n").toByteArray()))
        line("--$alt")
        line("Content-Type: text/html; charset=UTF-8")
        line("Content-Transfer-Encoding: base64")
        line()
        line(base64(letterHtml(mail.text).toByteArray()))
        line("--$alt--")
        for (file in mail.attachments) {
            val name = attachmentName(file.filename)
            line("--$mixed")
            line("Content-Type: ${file.contentType}; name=\"${encodeHeader(name)}\"")
            line("Content-Disposition: attachment; filename=\"${encodeHeader(name)}\"")
            line("Content-Transfer-Encoding: base64")
            line()
            line(base64(file.content))
        }
        line("--$mixed--")
        return out.toString().toByteArray(Charsets.UTF_8)
    }

    fun address(name: String, email: String): String =
        if (name.isBlank()) email else "${encodeHeader(name.replace("\"", "'"))} <$email>"

    /** RFC 2047: plain ASCII stays as is, anything else is base64 UTF-8. */
    fun encodeHeader(value: String): String {
        val clean = value.replace(Regex("[\\r\\n]+"), " ")
        if (clean.all { it.code in 32..126 }) return clean
        return "=?UTF-8?B?" + Base64.getEncoder().encodeToString(clean.toByteArray(Charsets.UTF_8)) + "?="
    }

    private fun base64(bytes: ByteArray): String = Base64.getMimeEncoder().encodeToString(bytes)

    fun attachmentName(filename: String): String {
        val base = filename.split('/', '\\').last().replace(Regex("[^\\w.\\- ()]"), "")
        return base.take(120).ifBlank { "attachment" }
    }

    fun letterHtml(text: String): String {
        val body = escapeHtml(text).replace("\n", "<br>")
        return """<!doctype html>
<html>
  <body style="margin:0;background:#ffffff;font-family:Arial,Helvetica,sans-serif;color:#1c1915;">
    <div style="max-width:640px;margin:0 auto;padding:24px 16px;">
      <div style="font-size:15px;line-height:1.55;">$body</div>
    </div>
  </body>
</html>"""
    }
}
