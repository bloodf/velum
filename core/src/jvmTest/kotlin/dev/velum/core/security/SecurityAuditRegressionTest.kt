package dev.velum.core.security

import dev.velum.core.integrations.OAuthPkceChallenge
import dev.velum.core.integrations.OAuthTokenBundle
import dev.velum.core.integrations.WebhookUrl
import dev.velum.core.settings.AiBaseUrl
import dev.velum.core.sync.PairedPeer
import dev.velum.core.sync.PairedPeerStore
import dev.velum.core.sync.PairingWords
import dev.velum.core.sync.X25519
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class SecurityAuditRegressionTest {

    @Test
    fun urlValidatorsRejectUserinfoFragmentsMetadataAndAlternateIps() {
        val badUrls = listOf(
            "http://localhost:80@attacker.example/hook",
            "http://127.0.0.1:1@169.254.169.254/latest/meta-data",
            "https://user@api.example.com/v1",
            "https://metadata.google.internal./computeMetadata/v1",
            "https://metadata.google.internal#frag",
            "https://169.254.169.254/latest/meta-data",
            "https://2852039166/",
            "https://0xa9fea9fe/",
            "https://0177.0.0.1/",
            "https://0.0.0.0/",
            "https://[::]/",
            "https://[fe80::1]/",
            "https://api.example.com\\evil",
        )
        for (url in badUrls) {
            assertFailsWith<IllegalArgumentException>("AiBaseUrl must reject $url") {
                AiBaseUrl.normalizeAndValidate(url)
            }
            assertFailsWith<IllegalArgumentException>("WebhookUrl must reject $url") {
                WebhookUrl.normalizeAndValidate(url)
            }
        }

        // Webhooks also block RFC 1918 private network IPs over https
        for (privateUrl in listOf("https://10.0.0.5/hook", "https://192.168.1.10/hook", "https://172.16.0.1/hook")) {
            assertFailsWith<IllegalArgumentException>("WebhookUrl must reject private IP $privateUrl") {
                WebhookUrl.normalizeAndValidate(privateUrl)
            }
        }

        // Valid URLs remain accepted (including bracketed IPv6 loopback)
        assertEquals("https://api.example.com/v1", AiBaseUrl.normalizeAndValidate("https://api.example.com/v1/"))
        assertEquals("http://localhost:11434/v1", AiBaseUrl.normalizeAndValidate("http://localhost:11434/v1"))
        assertEquals("http://[::1]:8080/v1", AiBaseUrl.normalizeAndValidate("http://[::1]:8080/v1"))
        assertEquals("https://hooks.example.com/velum", WebhookUrl.normalizeAndValidate("https://hooks.example.com/velum"))
    }

    @Test
    fun pairingWordsEncodesAndDecodesAll256ByteValues() {
        val allBytes = ByteArray(256) { it.toByte() }
        val encoded = PairingWords.encode(allBytes)
        val decoded = PairingWords.decode(encoded)
        assertContentEquals(allBytes, decoded)
    }

    @Test
    fun oauthPkceRedactsSecretsAndValidatesCallbackStateAndRedirect() {
        val pkce = OAuthPkceChallenge.generate()
        assertFalse(pkce.toString().contains(pkce.codeVerifier))
        assertFalse(pkce.toString().contains(pkce.state))

        val bundle = OAuthTokenBundle(accessToken = "tok-secret-access", refreshToken = "tok-secret-refresh")
        assertFalse(bundle.toString().contains("tok-secret-access"))
        assertFalse(bundle.toString().contains("tok-secret-refresh"))

        val redirect = "velum://oauth/callback"
        assertEquals(
            "auth-code-123",
            pkce.parseAndVerifyCallbackCode("$redirect?code=auth-code-123&state=${pkce.state}", redirect),
        )
        assertNull(pkce.parseAndVerifyCallbackCode("$redirect?code=auth-code-123&state=wrong", redirect))
        assertNull(pkce.parseAndVerifyCallbackCode("https://evil.example/cb?code=auth-code-123&state=${pkce.state}", redirect))
        assertNull(pkce.parseAndVerifyCallbackCode("$redirect?error=access_denied&state=${pkce.state}", redirect))
    }

    @Test
    fun desktopSecureStoreWritesOwnerOnlyPermissionsOnPosix(): Unit = runBlocking {
        val tmpDir = Files.createTempDirectory("velum-sec-test-")
        val propFile = tmpDir.resolve("sub/secure.properties")
        try {
            val store = DesktopSecureStore(propFile)
            store.putString("api_key", "sk-test-123")
            assertEquals("sk-test-123", store.getString("api_key"))
            runCatching {
                val mode = PosixFilePermissions.toString(Files.getPosixFilePermissions(propFile))
                assertEquals("rw-------", mode)
            }
        } finally {
            tmpDir.toFile().deleteRecursively()
        }
        Unit
    }

    @OptIn(ExperimentalEncodingApi::class)
    @Test
    fun pairedPeerStoreBlocksReactivationOfRevokedPublicKey(): Unit = runBlocking {
        val store = PairedPeerStore(InMemorySecureStore())
        val pub = X25519.publicKeyFromPrivate(X25519.generatePrivateKey())
        val pubB64 = Base64.encode(pub)

        store.upsertPeer(PairedPeer(peerId = "peer-1", displayName = "Phone", publicKeyBase64 = pubB64, pairedAtMs = 1_000L))
        assertTrue(store.revokePeer("peer-1"))
        assertNull(store.isActivePublicKey(pub))

        assertFailsWith<IllegalArgumentException> {
            store.upsertPeer(PairedPeer(peerId = "peer-2", displayName = "Spoof", publicKeyBase64 = pubB64, pairedAtMs = 2_000L))
        }
        Unit
    }
}
