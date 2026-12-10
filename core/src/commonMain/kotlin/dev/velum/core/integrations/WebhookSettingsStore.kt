package dev.velum.core.integrations

import dev.velum.core.security.SecureKeys
import dev.velum.core.security.SecureStore
import dev.velum.core.settings.AiBaseUrl

/**
 * User-configured outbound webhook URL + optional HMAC secret.
 * Secrets live in [SecureStore] (Android Keystore-backed) and must never be logged.
 */
class WebhookSettingsStore(
    private val store: SecureStore,
) {
    suspend fun getUrl(): String? =
        store.getString(SecureKeys.WEBHOOK_URL)?.trim()?.takeIf { it.isNotEmpty() }

    suspend fun getSecret(): String? =
        store.getString(SecureKeys.WEBHOOK_SECRET)?.takeIf { it.isNotEmpty() }

    suspend fun isConfigured(): Boolean = getUrl() != null

    suspend fun hasSecret(): Boolean = !getSecret().isNullOrEmpty()

    /**
     * Persist a validated HTTPS (or localhost HTTP) webhook URL and optional HMAC secret.
     * Blank [secret] clears any previously stored secret.
     */
    suspend fun save(url: String, secret: String?) {
        val normalized = WebhookUrl.normalizeAndValidate(url)
        store.putString(SecureKeys.WEBHOOK_URL, normalized)
        val trimmedSecret = secret?.trim().orEmpty()
        if (trimmedSecret.isEmpty()) {
            store.remove(SecureKeys.WEBHOOK_SECRET)
        } else {
            store.putString(SecureKeys.WEBHOOK_SECRET, trimmedSecret)
        }
    }

    suspend fun clear() {
        store.remove(SecureKeys.WEBHOOK_URL)
        store.remove(SecureKeys.WEBHOOK_SECRET)
    }
}

/**
 * Same host rules as AI base URLs: HTTPS required except loopback; block metadata hosts.
 */
object WebhookUrl {
    fun normalizeAndValidate(url: String): String {
        val parsed = AiBaseUrl.parseStrict(url, label = "Webhook URL", trimTrailingSlash = false)
        val loopback = parsed.host == "localhost" || parsed.host == "127.0.0.1" || parsed.host == "::1"
        require(loopback || !AiBaseUrl.isPrivateNetworkIp(parsed.host)) {
            "Webhook URL host '${parsed.host}' is blocked (private network range)"
        }
        when (parsed.scheme) {
            "https" -> Unit
            "http" -> require(loopback) {
                "HTTP webhook URLs are only allowed for localhost (got host=${parsed.host})"
            }
            else -> error("Webhook URL scheme must be https (or http for localhost), got '${parsed.scheme}'")
        }
        return parsed.normalized
    }
}
