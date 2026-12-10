package dev.velum.app.platform

import dev.velum.ai.ChatGptOAuthClient
import dev.velum.core.integrations.ChatGptOAuth
import dev.velum.core.integrations.ChatGptOAuthSession
import dev.velum.core.integrations.ChatGptOAuthStore
import io.ktor.client.HttpClient
import java.awt.Desktop
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

actual object ChatGptOAuthLauncher {
    actual val isSupported: Boolean = true

    actual suspend fun signIn(
        store: ChatGptOAuthStore,
        httpClient: HttpClient,
    ): Result<ChatGptOAuthSession> = runCatching {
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
            withContext(Dispatchers.IO) {
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                    Desktop.getDesktop().browse(URI(request.authorizeUrl))
                } else {
                    error("System browser unavailable")
                }
            }
            val query = withContext(Dispatchers.IO) { awaitCallback(server) }
            val callback = ChatGptOAuth.parseCallback(query, request.state)
            val session = ChatGptOAuthClient.exchangeCode(httpClient, request, callback.code, callback.issuedClientId)
            store.save(session)
            session
        } finally {
            runCatching { server.close() }
        }
    }

    private fun awaitCallback(server: ServerSocket): String {
        while (true) {
            val socket = server.accept()
            socket.use { s ->
                s.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                val requestLine = reader.readLine() ?: return@use
                val parts = requestLine.split(' ')
                if (parts.size < 2) return@use
                val target = parts[1]
                if (target.substringBefore('?') != "/callback") {
                    writeResponse(s.getOutputStream(), 404, "Not Found", "Not found")
                    return@use
                }
                val html = "<!doctype html><html><body style='font-family:-apple-system,sans-serif;text-align:center;padding:48px'><h2>Signed in to Velum</h2><p>You can close this tab and return to Velum.</p></body></html>"
                writeResponse(s.getOutputStream(), 200, "OK", html)
                return target.substringAfter('?', "")
            }
        }
    }

    private fun writeResponse(out: java.io.OutputStream, status: Int, reason: String, body: String) {
        val bytes = body.encodeToByteArray()
        val header = "HTTP/1.1 $status $reason\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        out.write(header.encodeToByteArray())
        out.write(bytes)
        out.flush()
    }
}
