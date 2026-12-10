package dev.velum.app.platform

import dev.velum.ai.integrations.OAuthTokenClient
import dev.velum.core.data.epochSecondsNow
import dev.velum.core.integrations.MultiProviderOAuthStore
import dev.velum.core.integrations.OAuthAuthorizeUrl
import dev.velum.core.integrations.OAuthPkceChallenge
import dev.velum.core.integrations.OAuthProvider
import dev.velum.core.integrations.OAuthTokenBundle
import java.awt.Desktop
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

actual object WorkspaceOAuthLauncher {
    actual val isSupported: Boolean = true

    actual suspend fun authorize(
        provider: OAuthProvider,
        clientId: String,
        tenant: String,
        tokenClient: OAuthTokenClient,
        store: MultiProviderOAuthStore,
    ): Result<OAuthTokenBundle> = runCatching {
        val server = withContext(Dispatchers.IO) {
            ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).apply {
                soTimeout = 5 * 60 * 1000
            }
        }
        try {
            val redirectUri = "http://127.0.0.1:${server.localPort}/callback"
            val pkce = OAuthPkceChallenge.generate()
            val authUrl = OAuthAuthorizeUrl.build(
                provider = provider,
                clientId = clientId,
                redirectUri = redirectUri,
                pkce = pkce,
                tenant = tenant,
            )
            withContext(Dispatchers.IO) {
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                    Desktop.getDesktop().browse(URI(authUrl))
                } else {
                    error("System browser unavailable")
                }
            }
            val target = withContext(Dispatchers.IO) { awaitCallback(server) }
            val callbackUri = "http://127.0.0.1:${server.localPort}$target"
            val code = pkce.parseAndVerifyCallbackCode(callbackUri, redirectUri)
                ?: error("OAuth authorization was cancelled or state verification failed")
            val bundle = tokenClient.exchangeCode(
                provider = provider,
                clientId = clientId,
                redirectUri = redirectUri,
                code = code,
                codeVerifier = pkce.codeVerifier,
                nowEpochSeconds = epochSecondsNow(),
                tenant = tenant,
            )
            store.saveTokens(provider, bundle)
            bundle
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
                val html = "<!doctype html><html><body style='font-family:-apple-system,sans-serif;text-align:center;padding:48px'><h2>Connected to Velum</h2><p>You can close this tab and return to Velum.</p></body></html>"
                writeResponse(s.getOutputStream(), 200, "OK", html)
                return target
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
