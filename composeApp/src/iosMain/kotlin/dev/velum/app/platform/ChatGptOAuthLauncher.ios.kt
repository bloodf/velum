package dev.velum.app.platform

import dev.velum.core.integrations.ChatGptOAuthSession
import dev.velum.core.integrations.ChatGptOAuthStore
import io.ktor.client.HttpClient

actual object ChatGptOAuthLauncher {
    actual val isSupported: Boolean = false

    actual suspend fun signIn(
        store: ChatGptOAuthStore,
        httpClient: HttpClient,
    ): Result<ChatGptOAuthSession> =
        Result.failure(UnsupportedOperationException("Sign in with ChatGPT is not yet enabled on iOS; use BYOK API keys or on-device models."))
}
