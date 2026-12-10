package dev.velum.cloud.store

import dev.velum.core.cloud.HostedAiResult
import dev.velum.core.security.InMemorySecureStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.headersOf
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class StoreCloudClientsTest {

    @Test
    fun config_rejectsBlankHttpOrLoopbackUrls() {
        assertNull(StoreCloudConfig.fromInjected(null))
        assertNull(StoreCloudConfig.fromInjected(""))
        assertNull(StoreCloudConfig.fromInjected("http://api.example.com"))
        assertNull(StoreCloudConfig.fromInjected("https://localhost:8443"))
        assertNotNull(StoreCloudConfig.fromInjected("https://cloud.example.com"))
    }

    @OptIn(ExperimentalEncodingApi::class)
    @Test
    fun storeCloudClients_coverAccountBillingHostedAiFallbackE2eeBackupAndBroker(): Unit = runBlocking {
        val config = assertNotNull(StoreCloudConfig.fromInjected("https://cloud.example.com"))
        var storedCiphertext: ByteArray? = null
        var relayedFrameB64: String? = null
        var transcribeCalls = 0

        val engine = MockEngine { req ->
            val path = req.url.encodedPath
            when {
                path == "/v1/auth/signin" -> respond(
                    """{"user_id":"usr-1","access_token":"jwt-abc","expires_at":9999999999}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
                path == "/v1/account" && req.method == HttpMethod.Delete -> respond("""{"deleted":true}""", HttpStatusCode.OK)
                path == "/v1/billing/verify" -> respond(
                    """{"active":true,"plan_id":"pro_monthly","store":"google_play","in_grace_period":false,"expires_at":9999999999}""",
                    HttpStatusCode.OK,
                )
                path == "/v1/billing/entitlement" -> respond(
                    """{"active":true,"plan_id":"pro_monthly","store":"google_play","in_grace_period":true,"expires_at":9999999999}""",
                    HttpStatusCode.OK,
                )
                path == "/v1/ai/transcribe" -> {
                    transcribeCalls++
                    if (transcribeCalls == 1) {
                        respond(
                            """{"transcript":"Hello cloud","billed_minutes":5,"quota":{"plan_id":"pro_monthly","used_minutes":5,"limit_minutes":300,"resets_at":9999999}}""",
                            HttpStatusCode.OK,
                        )
                    } else {
                        respond(
                            """{"quota":{"plan_id":"pro_monthly","used_minutes":300,"limit_minutes":300,"resets_at":9999999}}""",
                            HttpStatusCode.PaymentRequired,
                        )
                    }
                }
                path == "/v1/backup/bak-1" && req.method == HttpMethod.Put -> {
                    storedCiphertext = (req.body as io.ktor.http.content.OutgoingContent.ByteArrayContent).bytes()
                    respond("""{"etag":"etag-1"}""", HttpStatusCode.OK)
                }
                path == "/v1/backup/bak-1" && req.method == HttpMethod.Get -> respond(
                    storedCiphertext ?: ByteArray(0),
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, ContentType.Application.OctetStream.toString()),
                )
                path == "/v1/relay/send" -> {
                    val body = (req.body as io.ktor.http.content.TextContent).text
                    relayedFrameB64 = Regex("\"frame_base64\":\"([^\"]+)\"").find(body)?.groupValues?.get(1)
                    respond("""{"ok":true}""", HttpStatusCode.OK)
                }
                path == "/v1/relay/poll" -> {
                    assertEquals("sess-1", req.headers["X-Velum-Relay-Token"])
                    assertNull(req.url.parameters["session_token"])
                    respond(
                        """{"frame_base64":"${relayedFrameB64.orEmpty()}"}""",
                        HttpStatusCode.OK,
                    )
                }
                path == "/v1/integrations" -> respond("""{"providers":["google","notion"]}""", HttpStatusCode.OK)
                path == "/v1/integrations/notion/export" -> respond("""{"remote_id":"page-99"}""", HttpStatusCode.OK)
                else -> respond("unexpected $path", HttpStatusCode.BadRequest)
            }
        }
        val http = HttpClient(engine)
        val store = InMemorySecureStore()

        // 1. Account (#78)
        val account = StoreAccountClient(config, http, store)
        val session = account.signInWithIdToken("google", "id-token-123")
        assertEquals("usr-1", session.userId)
        assertNotNull(account.currentSession())

        // 2. Billing (#79)
        val billing = StoreBillingClient(config, http, account)
        val ent = billing.verifyPurchase("google_play", "pro_monthly", "purchase-tok")
        assertTrue(ent.active)
        assertEquals("pro_monthly", ent.planId)
        assertTrue(billing.restoreEntitlement().inGracePeriod)

        // 3. Hosted AI metered + clean Local fallback on 402 (#80)
        val hostedAi = HostedAiClient(config, http, account)
        val ok = hostedAi.transcribeHosted("a.wav", "audio/wav", ByteArray(64))
        assertTrue(ok is HostedAiResult.Success && ok.text == "Hello cloud" && ok.quota.remainingMinutes == 295L)
        val exhausted = hostedAi.transcribeHosted("b.wav", "audio/wav", ByteArray(64))
        assertTrue(exhausted is HostedAiResult.QuotaExceededFallbackToLocal && exhausted.quota.isExhausted)

        // 4. Client-side E2EE backup (server NEVER sees plaintext) + relay transport (#81)
        val backup = CloudBackupRelayClient(config, http, account, kdfIterations = 210_000)
        val secretPlaintext = "confidential-meeting-transcript-payload".encodeToByteArray()
        backup.uploadEncryptedBackup("bak-1", "my-strong-passphrase", secretPlaintext)
        val uploaded = assertNotNull(storedCiphertext)
        assertEquals("VLMB", uploaded.copyOfRange(0, 4).decodeToString())
        assertFalse(uploaded.decodeToString().contains("confidential-meeting-transcript"))
        assertContentEquals(secretPlaintext, backup.downloadEncryptedBackup("bak-1", "my-strong-passphrase"))

        val relay = backup.openRelayTransport("sess-1")
        relay.sendFrame("opaque-e2ee-frame".encodeToByteArray())
        assertEquals("opaque-e2ee-frame", relay.receiveFrame()?.decodeToString())

        // 5. Managed integration broker (#82) + path traversal rejection
        val broker = ManagedIntegrationBrokerClient(config, http, account)
        assertEquals(listOf("google", "notion"), broker.listConnectedProviders())
        assertEquals("page-99", broker.exportNoteViaBroker("notion", "db-1", "Notes", "## Summary"))
        assertTrue(runCatching { broker.disconnect("../account") }.isFailure)
        assertTrue(runCatching { backup.downloadEncryptedBackup("../other", "pass") }.isFailure)

        // 6. Self-service LGPD/GDPR account deletion clears local session (#83)
        account.deleteAccountAndAllData()
        assertNull(account.currentSession())
        Unit
    }
}
