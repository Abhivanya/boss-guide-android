package com.abhivanya.bossguide.google

import android.net.Uri
import com.abhivanya.bossguide.net.ApiException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * A one-shot web server on the phone's own localhost that catches an OAuth redirect.
 *
 * Google sends the browser back to the redirect URI already registered on the OAuth client
 * (http://localhost:4000/…). While a sign-in is in
 * progress the app listens on that port, so the same registration works on the phone and
 * nothing has to change in Google Cloud.
 *
 * It binds to loopback only, so nothing on the network can reach it, and it closes as soon
 * as the redirect arrives or the sign-in times out.
 */
class LoopbackServer private constructor(
    private val sockets: List<ServerSocket>,
    private val path: String,
) : Closeable {
    /** Open browser connections; closed with the server so idle preconnects can't hold it open. */
    private val clients = java.util.Collections.synchronizedSet(mutableSetOf<Socket>())

    /**
     * Waits for the browser to request [path] and returns its query parameters, or null if
     * nothing arrived within [timeoutMs]. Other requests (favicon, preconnects) are ignored.
     */
    suspend fun await(timeoutMs: Long): Map<String, String>? = coroutineScope {
        val result = CompletableDeferred<Map<String, String>>()
        val acceptors = sockets.map { server ->
            launch(Dispatchers.IO) {
                while (!server.isClosed && !result.isCompleted) {
                    val client = runCatching { server.accept() }.getOrNull() ?: break
                    clients += client
                    launch(Dispatchers.IO) { handle(client, result) }
                }
            }
        }
        try {
            withTimeoutOrNull(timeoutMs) { result.await() }
        } finally {
            close()
            acceptors.forEach { it.cancel() }
        }
    }

    private fun handle(client: Socket, result: CompletableDeferred<Map<String, String>>) {
        try {
            serve(client, result)
        } finally {
            clients -= client
            runCatching { client.close() }
        }
    }

    private fun serve(client: Socket, result: CompletableDeferred<Map<String, String>>) {
        client.let { socket ->
            runCatching {
                socket.soTimeout = 30_000
                // For HTTPS the TLS handshake happens on this first read. If the browser has not
                // accepted the localhost certificate yet, it fails here and we wait for the next try.
                val reader = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                val requestLine = reader.readLine() ?: return
                while (true) {
                    val header = reader.readLine() ?: break
                    if (header.isEmpty()) break
                }
                val target = requestLine.split(' ').getOrNull(1) ?: return
                val uri = Uri.parse("http://localhost$target")
                val out = socket.getOutputStream()
                if (uri.path != path) {
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    out.flush()
                    return
                }
                val params = uri.queryParameterNames.associateWith { uri.getQueryParameter(it).orEmpty() }
                val failed = params["error"] != null
                val body = page(
                    if (failed) "Sign-in did not finish" else "Signed in",
                    if (failed) (params["error_description"] ?: params["error_message"] ?: params["error"]).orEmpty()
                    else "You can go back to Boss Guide now.",
                ).toByteArray(Charsets.UTF_8)
                out.write(
                    ("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\n" +
                        "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray(),
                )
                out.write(body)
                out.flush()
                result.complete(params)
            }
        }
    }

    override fun close() {
        sockets.forEach { runCatching { it.close() } }
        synchronized(clients) { clients.toList() }.forEach { runCatching { it.close() } }
    }

    companion object {
        /** Deep link the success page uses to bring the app back to the front. */
        const val RETURN_URI = "bossguide://signed-in"

        /** Plain HTTP server for an http://localhost:PORT/PATH redirect. */
        suspend fun http(redirect: Uri): LoopbackServer = withContext(Dispatchers.IO) {
            LoopbackServer(bind(redirect.port) { ServerSocket() }, redirect.path ?: "/")
        }

        /** Binds IPv4 and IPv6 loopback, because browsers may resolve "localhost" to either. */
        private fun bind(port: Int, factory: () -> ServerSocket): List<ServerSocket> {
            if (port !in 1024..65535) {
                throw ApiException("REDIRECT_PORT", "The sign-in redirect must use a localhost port from 1024 to 65535 (got $port).")
            }
            val v4 = try {
                factory().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port))
                }
            } catch (e: Exception) {
                throw ApiException("REDIRECT_PORT_BUSY", "Port $port on this phone is busy, so sign-in can't receive the reply. Close other apps and try again.")
            }
            val v6 = runCatching {
                factory().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(InetAddress.getByName("::1"), port))
                }
            }.getOrNull()
            return listOfNotNull(v4, v6)
        }

        private fun page(title: String, text: String): String {
            val safeTitle = title.escapeHtml()
            val safeText = text.escapeHtml()
            return """
                <!doctype html><html><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width,initial-scale=1">
                <title>Boss Guide</title>
                <style>body{font-family:sans-serif;margin:0;display:flex;min-height:100vh;align-items:center;justify-content:center;background:#f7f8fa;color:#1b1c1f}
                main{text-align:center;padding:24px}a{display:inline-block;margin-top:16px;padding:12px 22px;border-radius:24px;background:#1e4f46;color:#fff;text-decoration:none}</style>
                </head><body><main><h2>$safeTitle</h2><p>$safeText</p>
                <a href="$RETURN_URI">Return to Boss Guide</a></main>
                <script>setTimeout(function(){location.href="$RETURN_URI"},400)</script>
                </body></html>
            """.trimIndent()
        }

        private fun String.escapeHtml() =
            replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    }
}
