package com.abhivanya.bossguide.mail

import com.abhivanya.bossguide.net.ApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * A small SMTP client: implicit TLS (port 465) or STARTTLS (587), AUTH PLAIN or LOGIN.
 * Enough for Gmail app passwords, Outlook, Zoho and most hosts, without JavaMail.
 */
class Smtp(
    private val host: String,
    private val port: Int,
    private val secure: Boolean,
    private val user: String,
    private val password: String,
) {
    private lateinit var socket: Socket
    private lateinit var reader: BufferedReader
    private lateinit var writer: OutputStream

    /** Connects and signs in, then closes. Used by "Check connection". */
    suspend fun verify(): Unit = withContext(Dispatchers.IO) {
        try {
            open()
            command("QUIT")
        } finally {
            close()
        }
    }

    suspend fun send(from: String, recipients: List<String>, message: ByteArray): Unit = withContext(Dispatchers.IO) {
        try {
            open()
            expect(command("MAIL FROM:<$from>"), 250)
            for (rcpt in recipients) expect(command("RCPT TO:<$rcpt>"), 250, 251)
            expect(command("DATA"), 354)
            writer.write(dotStuff(message))
            writer.write(".\r\n".toByteArray())
            writer.flush()
            expect(readReply(), 250)
            command("QUIT")
        } finally {
            close()
        }
    }

    private fun open() {
        if (host.isBlank()) throw ApiException("SMTP", "Add the SMTP host in Settings → Email.")
        try {
            val raw = Socket().apply { connect(InetSocketAddress(host, port), 20_000); soTimeout = 60_000 }
            socket = if (secure) (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(raw, host, port, true).also { (it as SSLSocket).startHandshake() } else raw
            streams()
            expect(readReply(), 220)
            var ehlo = command("EHLO bossguide.app")
            expect(ehlo, 250)
            if (!secure) {
                if (!ehlo.text.uppercase().contains("STARTTLS")) {
                    throw ApiException("SMTP", "This server does not offer a secure connection on port $port. Use port 465 with SSL on.")
                }
                expect(command("STARTTLS"), 220)
                socket = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(socket, host, port, true).also { (it as SSLSocket).startHandshake() }
                streams()
                ehlo = command("EHLO bossguide.app")
                expect(ehlo, 250)
            }
            if (user.isNotBlank()) login(ehlo.text.uppercase())
        } catch (e: ApiException) {
            throw e
        } catch (e: Exception) {
            throw ApiException("SMTP", explain(e.message ?: e.javaClass.simpleName), retryable = true)
        }
    }

    private fun login(capabilities: String) {
        val reply = if (capabilities.contains("PLAIN") || !capabilities.contains("LOGIN")) {
            command("AUTH PLAIN " + b64("\u0000$user\u0000$password"))
        } else {
            expect(command("AUTH LOGIN"), 334)
            expect(command(b64(user)), 334)
            command(b64(password))
        }
        if (reply.code != 235) {
            throw ApiException(
                "SMTP_AUTH",
                "The email server rejected the username or password. For Gmail, turn on 2-step verification and use an app password — or choose “Gmail (Google sign-in)” instead.",
            )
        }
    }

    private fun streams() {
        reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.ISO_8859_1))
        writer = socket.getOutputStream()
    }

    private data class Reply(val code: Int, val text: String)

    private fun command(line: String): Reply {
        writer.write("$line\r\n".toByteArray(Charsets.UTF_8))
        writer.flush()
        return readReply()
    }

    private fun readReply(): Reply {
        val text = StringBuilder()
        while (true) {
            val line = reader.readLine() ?: throw ApiException("SMTP", "The email server closed the connection.")
            text.append(line).append('\n')
            if (line.length < 4 || line[3] != '-') {
                return Reply(line.take(3).toIntOrNull() ?: 0, text.toString())
            }
        }
    }

    private fun expect(reply: Reply, vararg codes: Int) {
        if (reply.code !in codes) throw ApiException("SMTP", "The email server said: ${reply.text.trim().take(300)}")
    }

    private fun dotStuff(message: ByteArray): ByteArray {
        val text = String(message, Charsets.UTF_8)
        val stuffed = text.split("\r\n").joinToString("\r\n") { if (it.startsWith(".")) ".$it" else it }
        return (if (stuffed.endsWith("\r\n")) stuffed else "$stuffed\r\n").toByteArray(Charsets.UTF_8)
    }

    private fun close() {
        if (::socket.isInitialized) runCatching { socket.close() }
    }

    private fun b64(value: String) = Base64.getEncoder().encodeToString(value.toByteArray(Charsets.UTF_8))

    private fun explain(message: String): String {
        val lower = message.lowercase()
        return when {
            lower.contains("timeout") || lower.contains("timed out") -> "The email server did not answer. Check the host and port."
            lower.contains("unable to resolve") || lower.contains("unknownhost") || lower.contains("refused") -> "Could not reach the email server. Check the host and port."
            lower.contains("ssl") || lower.contains("handshake") || lower.contains("certificate") -> "The secure connection failed. Gmail uses port 465 with SSL on, or port 587 with SSL off."
            else -> message
        }
    }
}
