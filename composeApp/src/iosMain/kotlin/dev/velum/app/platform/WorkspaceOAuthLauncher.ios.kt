package dev.velum.app.platform

import dev.velum.ai.integrations.OAuthTokenClient
import dev.velum.core.integrations.MultiProviderOAuthStore
import dev.velum.core.integrations.OAuthProvider
import dev.velum.core.integrations.OAuthTokenBundle

actual object WorkspaceOAuthLauncher {
    actual val isSupported: Boolean = false

    actual suspend fun authorize(
        provider: OAuthProvider,
        clientId: String,
        tenant: String,
        tokenClient: OAuthTokenClient,
        store: MultiProviderOAuthStore,
    ): Result<OAuthTokenBundle> = Result.failure(
        UnsupportedOperationException("Use ASWebAuthenticationSession on iOS builds"),
    )
}
