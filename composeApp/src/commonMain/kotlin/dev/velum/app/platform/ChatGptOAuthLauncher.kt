package dev.velum.app.platform

import dev.velum.core.integrations.ChatGptOAuthSession
import dev.velum.core.integrations.ChatGptOAuthStore
import io.ktor.client.HttpClient

/**
 * Platform OAuth 2.0 + PKCE loopback launcher for Sign in with ChatGPT.
 * Implemented on Android (loopback ServerSocket + browser intent + velum://oauth return)
 * and Desktop (loopback ServerSocket + system browser).
 */
expect object ChatGptOAuthLauncher {
    val isSupported: Boolean
    suspend fun signIn(store: ChatGptOAuthStore, httpClient: HttpClient): Result<ChatGptOAuthSession>
}
