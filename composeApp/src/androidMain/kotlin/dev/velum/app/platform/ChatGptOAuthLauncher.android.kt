package dev.velum.app.platform

import android.content.Intent
import android.net.Uri
import dev.velum.ai.ChatGptOAuthClient
import dev.velum.core.integrations.ChatGptOAuth
import dev.velum.core.integrations.ChatGptOAuthSession
import dev.velum.core.integrations.ChatGptOAuthStore
import io.ktor.client.HttpClient
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

actual object ChatGptOAuthLauncher {
    actual val isSupported: Boolean = true

    private val appResumed = MutableStateFlow(true)

    fun onAppResumed() {
        appResumed.value = true
    }

    fun onAppPaused() {
        appResumed.value = false
    }

    actual suspend fun signIn(
        store: ChatGptOAuthStore,
        httpClient: HttpClient,
    ): Result<ChatGptOAuthSession> = runCatching {
        val context = ShareTextHolder.context
            ?: error("Android context unavailable for browser OAuth")
        val existing = store.load()
        val server = withContext(Dispatchers.IO) {
            ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).apply {
                soTimeout = 5 * 60 * 1000
            }
        }
        try {
            val request = ChatGptOAuth.createAuthorizationRequest(
                port = server.localPort,
                existingClientId = existing?.clientId,
                existingHostId = existing?.hostId,
            )
            withContext(Dispatchers.Main) {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(request.authorizeUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
            val query = withContext(Dispatchers.IO) { awaitLoopbackCallback(server) }
            val callback = ChatGptOAuth.parseCallback(query, request.state)
            // Wait for app foreground resume so OEM background network/DNS restrictions lift.
            withTimeoutOrNull(5_000L) { appResumed.first { it } }
            delay(200L)
            val session = exchangeWithRetry(httpClient, request, callback.code, callback.issuedClientId)
            store.save(session)
            session
        } finally {
            runCatching { server.close() }
        }
    }

    private suspend fun exchangeWithRetry(
        httpClient: HttpClient,
        request: dev.velum.core.integrations.ChatGptAuthorizationRequest,
        code: String,
        issuedClientId: String?,
    ): ChatGptOAuthSession {
        val delays = listOf(300L, 600L, 1000L)
        var lastError: Throwable? = null
        for (attempt in 0..delays.size) {
            try {
                return ChatGptOAuthClient.exchangeCode(httpClient, request, code, issuedClientId)
            } catch (io: IOException) {
                lastError = io
                if (attempt < delays.size) delay(delays[attempt])
            }
        }
        throw lastError ?: IOException("ChatGPT OAuth exchange failed")
    }

    private fun awaitLoopbackCallback(server: ServerSocket): String {
        while (true) {
            val socket = server.accept()
            socket.use { s ->
                s.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                val requestLine = reader.readLine() ?: return@use // Ignore Chrome speculative preconnect sockets.
                val parts = requestLine.split(' ')
                if (parts.size < 2) return@use
                val target = parts[1]
                val path = target.substringBefore('?')
                if (path != "/callback") {
                    writeHttpResponse(s.getOutputStream(), 404, "Not Found", "Not found")
                    return@use
                }
                val html = """
                    <!doctype html>
                    <html><head>
                    <meta charset="utf-8">
                    <meta http-equiv="refresh" content="0;url=velum://oauth/return">
                    <title>Velum</title>
                    <style>body{font-family:-apple-system,sans-serif;text-align:center;padding:48px 20px;background:#F9F9F9;color:#111;}a{display:inline-block;margin-top:16px;padding:12px 24px;background:#000;color:#fff;border-radius:999px;text-decoration:none;font-weight:600;}</style>
                    </head><body>
                    <h2>Returning to Velum…</h2>
                    <p>You can close this tab if Velum does not open automatically.</p>
                    <a href="velum://oauth/return">Open Velum</a>
                    <script>window.location.replace("velum://oauth/return");</script>
                    </body></html>
                """.trimIndent()
                writeHttpResponse(s.getOutputStream(), 200, "OK", html)
                return target.substringAfter('?', "")
            }
        }
    }

    private fun writeHttpResponse(out: java.io.OutputStream, status: Int, reason: String, body: String) {
        val bytes = body.encodeToByteArray()
        val header = "HTTP/1.1 $status $reason\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        out.write(header.encodeToByteArray())
        out.write(bytes)
        out.flush()
    }
}
