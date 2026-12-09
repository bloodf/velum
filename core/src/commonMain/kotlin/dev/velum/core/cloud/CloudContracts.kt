package dev.velum.core.cloud

import dev.velum.core.sync.SyncTransportLink

/**
 * Public client-side cloud contract (#76).
 *
 * Strictly zero endpoints, zero URLs, zero secrets, and zero implementations here.
 * Open-source (`oss`) builds never include `:cloud-store` and always report [CloudFeatureAvailability.Disabled].
 */
sealed class CloudFeatureAvailability {
    data object Disabled : CloudFeatureAvailability()
    data class Configured(val displayLabel: String = "Velum Cloud") : CloudFeatureAvailability()
}

data class CloudSession(
    val userId: String,
    val provider: String, // "google" or "apple"
    val accessToken: String,
    val expiresAtEpochSeconds: Long,
) {
    override fun toString(): String = "CloudSession(userId=$userId, provider=$provider, [redacted])"
}

data class CloudQuotaStatus(
    val planId: String,
    val usedMinutes: Long,
    val limitMinutes: Long,
    val resetsAtEpochSeconds: Long,
) {
    val remainingMinutes: Long get() = (limitMinutes - usedMinutes).coerceAtLeast(0L)
    val isExhausted: Boolean get() = usedMinutes >= limitMinutes
}

data class CloudSubscriptionEntitlement(
    val active: Boolean,
    val planId: String,
    val store: String, // "google_play" or "app_store"
    val inGracePeriod: Boolean,
    val expiresAtEpochSeconds: Long,
)

sealed class HostedAiResult {
    data class Success(val text: String, val billedMinutes: Long, val quota: CloudQuotaStatus) : HostedAiResult()
    data class QuotaExceededFallbackToLocal(val quota: CloudQuotaStatus) : HostedAiResult()
    data class Failed(val message: String) : HostedAiResult()
}

/** Store-only account contract (#78). */
interface CloudAccountContract {
    suspend fun signInWithIdToken(provider: String, idToken: String): CloudSession
    suspend fun currentSession(): CloudSession?
    suspend fun signOut()
    suspend fun deleteAccountAndAllData()
}

/** Store-only Play Billing / StoreKit 2 receipt verification contract (#79). */
interface CloudBillingContract {
    suspend fun verifyPurchase(store: String, productId: String, receiptOrToken: String): CloudSubscriptionEntitlement
    suspend fun restoreEntitlement(): CloudSubscriptionEntitlement
}

/** Store-only hosted metered AI contract with Local fallback (#80). */
interface HostedAiContract {
    suspend fun fetchQuota(): CloudQuotaStatus
    suspend fun transcribeHosted(filename: String, mimeType: String, audioBytes: ByteArray, languageHint: String? = null): HostedAiResult
    suspend fun summarizeHosted(transcript: String, templateBody: String, outputLanguage: String): HostedAiResult
}

/** Store-only client-side E2EE cloud backup and P2P sync relay contract (#81). */
interface CloudBackupRelayContract {
    suspend fun uploadEncryptedBackup(backupId: String, passphrase: String, plaintext: ByteArray): String
    suspend fun downloadEncryptedBackup(backupId: String, passphrase: String): ByteArray
    suspend fun openRelayTransport(sessionToken: String): SyncTransportLink
}

/** Store-only managed third-party integration broker contract (#82). */
interface ManagedIntegrationsContract {
    suspend fun listConnectedProviders(): List<String>
    suspend fun connectUrl(provider: String): String
    suspend fun disconnect(provider: String)
    suspend fun exportNoteViaBroker(provider: String, destinationId: String, title: String, markdown: String): String
}
