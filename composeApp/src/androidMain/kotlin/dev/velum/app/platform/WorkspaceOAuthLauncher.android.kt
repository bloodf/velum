package dev.velum.app.platform

import android.content.Intent
import android.net.Uri
import dev.velum.ai.integrations.OAuthTokenClient
import dev.velum.core.data.epochSecondsNow
import dev.velum.core.integrations.MultiProviderOAuthStore
import dev.velum.core.integrations.OAuthAuthorizeUrl
import dev.velum.core.integrations.OAuthPkceChallenge
import dev.velum.core.integrations.OAuthProvider
import dev.velum.core.integrations.OAuthTokenBundle
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
        val context = ShareTextHolder.context
            ?: error("Android context unavailable for browser OAuth")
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
            withContext(Dispatchers.Main) {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
            val callbackPathAndQuery = withContext(Dispatchers.IO) { awaitLoopbackCallback(server) }
            val callbackUri = "http://127.0.0.1:${server.localPort}$callbackPathAndQuery"
            val code = pkce.parseAndVerifyCallbackCode(callbackUri, redirectUri)
                ?: error("OAuth authorization was cancelled or state verification failed")
            delay(350L)
            val bundle = exchangeWithRetry(
                tokenClient = tokenClient,
                provider = provider,
                clientId = clientId,
                redirectUri = redirectUri,
                code = code,
                codeVerifier = pkce.codeVerifier,
                tenant = tenant,
            )
            store.saveTokens(provider, bundle)
            bundle
        } finally {
            runCatching { server.close() }
        }
    }

    private suspend fun exchangeWithRetry(
        tokenClient: OAuthTokenClient,
        provider: OAuthProvider,
        clientId: String,
        redirectUri: String,
        code: String,
        codeVerifier: String,
        tenant: String,
    ): OAuthTokenBundle {
        val delays = listOf(300L, 600L, 1000L)
        var lastError: Throwable? = null
        for (attempt in 0..delays.size) {
            try {
                return tokenClient.exchangeCode(
                    provider = provider,
                    clientId = clientId,
                    redirectUri = redirectUri,
                    code = code,
                    codeVerifier = codeVerifier,
                    nowEpochSeconds = epochSecondsNow(),
                    tenant = tenant,
                )
            } catch (io: IOException) {
                lastError = io
                if (attempt < delays.size) delay(delays[attempt])
            }
        }
        throw lastError ?: IOException("OAuth token exchange failed")
    }

    private fun awaitLoopbackCallback(server: ServerSocket): String {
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
                    <h2>Connected to Velum</h2>
                    <p>Returning to Velum…</p>
                    <a href="velum://oauth/return">Open Velum</a>
                    <script>window.location.replace("velum://oauth/return");</script>
                    </body></html>
                """.trimIndent()
                writeHttpResponse(s.getOutputStream(), 200, "OK", html)
                return target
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
