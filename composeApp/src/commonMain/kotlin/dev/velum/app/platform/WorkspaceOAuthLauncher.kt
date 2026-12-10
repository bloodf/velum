package dev.velum.app.platform

import dev.velum.ai.integrations.OAuthTokenClient
import dev.velum.core.integrations.IntegrationConfig
import dev.velum.core.integrations.MultiProviderOAuthStore
import dev.velum.core.integrations.OAuthProvider
import dev.velum.core.integrations.OAuthTokenBundle

/**
 * Browser-based OAuth 2.0 + PKCE (RFC 8252 loopback) launcher for Google Workspace
 * (Calendar, Gmail Drafts, Docs, Drive) and Microsoft 365 (Outlook Calendar, OneDrive, OneNote).
 */
expect object WorkspaceOAuthLauncher {
    val isSupported: Boolean

    suspend fun authorize(
        provider: OAuthProvider,
        clientId: String,
        tenant: String = IntegrationConfig.DEFAULT_MICROSOFT_TENANT,
        tokenClient: OAuthTokenClient,
        store: MultiProviderOAuthStore,
    ): Result<OAuthTokenBundle>
}
