package dev.velum.cloud.store

import dev.velum.core.cloud.CloudFeatureAvailability

/**
 * Build-time injected configuration for store builds (#75).
 * Never committed with real server URLs; returns null (disabled) unless a valid HTTPS URL is injected.
 */
data class StoreCloudConfig(
    val baseUrl: String,
    val publicClientId: String = "",
) {
    val availability: CloudFeatureAvailability get() = CloudFeatureAvailability.Configured()

    companion object {
        fun fromInjected(baseUrl: String?, publicClientId: String? = null): StoreCloudConfig? {
            val trimmed = baseUrl?.trim()?.trimEnd('/').orEmpty()
            if (trimmed.isEmpty()) return null
            if (!trimmed.startsWith("https://")) return null
            val host = trimmed.removePrefix("https://").substringBefore('/').substringBefore(':')
            if (host.isBlank() || host == "localhost" || host.startsWith("127.") || host.startsWith("169.254.")) {
                return null
            }
            return StoreCloudConfig(baseUrl = trimmed, publicClientId = publicClientId?.trim().orEmpty())
        }
    }
}
