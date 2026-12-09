package dev.velum.core.sync

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.velum.core.bundle.BundleUnreadableException
import dev.velum.core.db.VelumDatabase
import dev.velum.core.security.InMemorySecureStore
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking

class P2pSyncTransportsAndMergeTest {

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun newDb(): VelumDatabase {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        VelumDatabase.Schema.create(driver)
        return VelumDatabase(driver)
    }

    private suspend fun pairedStores(): Pair<PairedPeerStore, PairedPeerStore> {
        val storeA = PairedPeerStore(InMemorySecureStore())
        val storeB = PairedPeerStore(InMemorySecureStore())
        val idA = storeA.getOrCreateIdentity("Phone")
        val idB = storeB.getOrCreateIdentity("MacBook")
        storeA.upsertPeer(PairedPeer(idB.nodeId, idB.displayName, idB.publicKeyBase64, 1_700_000_000_000L))
        storeB.upsertPeer(PairedPeer(idA.nodeId, idA.displayName, idA.publicKeyBase64, 1_700_000_000_000L))
        return storeA to storeB
    }

    @Test
    fun lanTcpSync_mergesConcurrentEdits_honorsTombstones_andTransfersChunkedAudioResumable(): Unit = runBlocking {
        var now = 1_700_000_100_000L
        val (storeA, storeB) = pairedStores()
        val idA = storeA.getOrCreateIdentity("Phone")
        val idB = storeB.getOrCreateIdentity("MacBook")

        val dbA = newDb()
        val dbB = newDb()
        val audioA = InMemoryAudioBlobStore(::sha256Hex)
        val audioB = InMemoryAudioBlobStore(::sha256Hex)
        val engineA = SyncEngine(dbA, HlcClock(idA.nodeId, now = { now }), nowMs = { now }, audioStore = audioA)
        val engineB = SyncEngine(dbB, HlcClock(idB.nodeId, now = { now }), nowMs = { now }, audioStore = audioB)

        // Concurrent edits on two different fields of the same recording + secret setting must be stripped
        val sampleAudio = ByteArray(140_000) { (it * 7).toByte() }
        val audioHash = audioA.putCommitted(sampleAudio)
        // Simulate interrupted previous transfer: B already has the first 64 KiB partial chunk
        audioB.appendPartial(audioHash, 0L, sampleAudio.copyOfRange(0, 65_536))

        engineA.recordLocalMutation(
            SyncEngine.ENTITY_RECORDING,
            "rec-sync-1",
            mapOf(
                "title" to "Phone Title",
                "transcript" to "**You**: Hello from phone",
                "audio_sha256" to audioHash,
                "audio_size_bytes" to sampleAudio.size.toString(),
            ),
        )
        now += 500L
        engineB.recordLocalMutation(
            SyncEngine.ENTITY_RECORDING,
            "rec-sync-1",
            mapOf(
                "summary_markdown" to "## Summary from Mac",
            ),
        )
        // Non-secret setting syncs; secret key must NEVER sync
        engineA.recordLocalMutation(
            SyncEngine.ENTITY_SETTINGS,
            "prefs",
            mapOf("summary_language" to "pt-BR", "ai.api_key" to "sk-should-never-sync"),
        )

        val server = TcpSyncServer(
            peerStore = storeB,
            engine = engineB,
            displayName = "MacBook",
            port = 0,
        )
        val port = server.start(this)
        try {
            val report = TcpSyncClient.syncWith(
                host = "127.0.0.1",
                port = port,
                peerStore = storeA,
                engine = engineA,
                expectedPeerPublicKey = idB.publicKey,
                displayName = "Phone",
                audioOffers = listOf(ChunkedAudioProtocol.Message.Offer("rec-sync-1", audioHash, sampleAudio.size.toLong())),
            )
            assertTrue(report.appliedEntities >= 1)

            // Both devices converged on BOTH title/transcript AND summary_markdown
            val recOnA = assertNotNull(engineA.loadRecord(SyncEngine.ENTITY_RECORDING, "rec-sync-1"))
            val recOnB = assertNotNull(engineB.loadRecord(SyncEngine.ENTITY_RECORDING, "rec-sync-1"))
            assertEquals("Phone Title", recOnA.value("title"))
            assertEquals("## Summary from Mac", recOnA.value("summary_markdown"))
            assertEquals("Phone Title", recOnB.value("title"))
            assertEquals("## Summary from Mac", recOnB.value("summary_markdown"))

            // Resumed chunked audio completed & matched SHA-256 on B
            assertTrue(audioB.hasBlob(audioHash))
            assertContentEquals(sampleAudio, audioB.getCommitted(audioHash))

            // Secret setting was never synced; allowlisted setting synced
            val prefsOnB = assertNotNull(engineB.loadRecord(SyncEngine.ENTITY_SETTINGS, "prefs"))
            assertEquals("pt-BR", prefsOnB.value("summary_language"))
            assertNull(prefsOnB.value("ai.api_key"))

            // Tombstone delete on B wins over older write on A
            now += 1000L
            engineB.recordLocalMutation(SyncEngine.ENTITY_RECORDING, "rec-sync-1", mapOf("trashed" to "1"))
            TcpSyncClient.syncWith(
                host = "127.0.0.1",
                port = port,
                peerStore = storeA,
                engine = engineA,
                expectedPeerPublicKey = idB.publicKey,
            )
            assertEquals("1", engineA.loadRecord(SyncEngine.ENTITY_RECORDING, "rec-sync-1")?.value("trashed"))
            assertEquals(1L, dbA.velumQueries.selectRecordingById("rec-sync-1").executeAsOne().trashed)
        } finally {
            server.stop()
        }
        Unit
    }

    @Test
    fun webrtcDataChannelAndBluetoothTransports_syncEndToEndEncrypted(): Unit = runBlocking {
        val now = 1_700_000_200_000L
        val (storeA, storeB) = pairedStores()
        val idA = storeA.getOrCreateIdentity("Phone")
        val idB = storeB.getOrCreateIdentity("MacBook")

        // 1. WebRTC signaling compact round-trip + NAT diagnostics
        val offer = WebRtcSignalEnvelope("offer", idA.nodeId, "v=0\r\no=- 1 2 IN IP4 127.0.0.1\r\n", listOf("candidate:1"))
        val decoded = assertNotNull(WebRtcSignalEnvelope.decodeCompact(offer.encodeCompact()))
        assertEquals(offer, decoded)
        assertTrue(WebRtcNatError.SymmetricNatOrFirewall().userMessage.contains("symmetric NAT"))
        assertTrue(WebRtcIceConfig().stunServers.isNotEmpty())
        assertNull(WebRtcIceConfig().userTurnServer)

        // 2. WebRTC DataChannel E2EE sync (including >16 KiB payload to exercise SCTP chunking)
        val dbA = newDb()
        val dbB = newDb()
        val engA = SyncEngine(dbA, HlcClock(idA.nodeId, now = { now }), nowMs = { now })
        val engB = SyncEngine(dbB, HlcClock(idB.nodeId, now = { now }), nowMs = { now })
        val longTranscript = "word ".repeat(5_000) // >25 KiB -> spans multiple 16 KiB WebRTC chunks
        engA.recordLocalMutation(SyncEngine.ENTITY_RECORDING, "rec-rtc-1", mapOf("title" to "WebRTC Sync", "transcript" to longTranscript))

        val rtcPair = LoopbackWebRtcDataChannelPair()
        val rtcResp = async {
            val chB = SyncHandshake.respond(rtcPair.peerB, idB, peerAuthorizer = { storeB.isActivePublicKey(it) })
            try { engB.syncSession(chB, idB.nodeId, isInitiator = false) } finally { chB.close() }
        }
        val chA = SyncHandshake.initiate(rtcPair.peerA, idA, peerAuthorizer = { storeA.isActivePublicKey(it) })
        try { engA.syncSession(chA, idA.nodeId, isInitiator = true) } finally { chA.close() }
        rtcResp.await()
        assertEquals(longTranscript, engB.loadRecord(SyncEngine.ENTITY_RECORDING, "rec-rtc-1")?.value("transcript"))

        // 3. Offline Bluetooth 244-byte MTU transport E2EE sync
        engB.recordLocalMutation(SyncEngine.ENTITY_TEMPLATE, "tpl-bt-1", mapOf("name" to "Standup Notes", "body" to "## Updates"))
        val btPair = LoopbackBluetoothSyncPair(mtuPayloadBytes = 244)
        val btResp = async {
            val bCh = SyncHandshake.respond(btPair.peerB, idB, peerAuthorizer = { storeB.isActivePublicKey(it) })
            try { engB.syncSession(bCh, idB.nodeId, isInitiator = false) } finally { bCh.close() }
        }
        val aCh = SyncHandshake.initiate(btPair.peerA, idA, peerAuthorizer = { storeA.isActivePublicKey(it) })
        try { engA.syncSession(aCh, idA.nodeId, isInitiator = true) } finally { aCh.close() }
        btResp.await()
        assertEquals("Standup Notes", engA.loadRecord(SyncEngine.ENTITY_TEMPLATE, "tpl-bt-1")?.value("name"))
        Unit
    }

    @Test
    fun offlineEncryptedBundle_roundTripsAllTypes_andRejectsWrongPassphraseOrTamper(): Unit = runBlocking {
        val now = 1_700_000_300_000L
        val (storeA, storeB) = pairedStores()
        val idA = storeA.getOrCreateIdentity("Phone")
        val idB = storeB.getOrCreateIdentity("MacBook")

        val dbA = newDb()
        val dbB = newDb()
        val engA = SyncEngine(dbA, HlcClock(idA.nodeId, now = { now }), nowMs = { now })
        val engB = SyncEngine(dbB, HlcClock(idB.nodeId, now = { now }), nowMs = { now })

        engA.recordLocalMutation(SyncEngine.ENTITY_RECORDING, "rec-b-1", mapOf("title" to "Offline Note", "transcript" to "Hello"))
        engA.recordLocalMutation(SyncEngine.ENTITY_TEMPLATE, "tpl-b-1", mapOf("name" to "1:1 Template"))
        engA.recordLocalMutation(SyncEngine.ENTITY_VOICE_PROFILE, "vp-1", mapOf("display_name" to "Alice"))
        engA.recordLocalMutation(SyncEngine.ENTITY_SETTINGS, "prefs", mapOf("summary_language" to "en"))

        // Paired-key derived passphrase is identical on both devices
        val passA = SyncBundleBridge.derivePairedPassphrase(idA.privateKey, idB.publicKey)
        val passB = SyncBundleBridge.derivePairedPassphrase(idB.privateKey, idA.publicKey)
        assertEquals(passA, passB)

        val sealed = SyncBundleBridge.exportSealedBundle(engA, passA, iterations = 210_000)

        // Wrong passphrase rejected without mutating B
        assertFailsWith<BundleUnreadableException> {
            SyncBundleBridge.importSealedBundle(engB, "wrong-passphrase", sealed)
        }
        assertNull(engB.loadRecord(SyncEngine.ENTITY_RECORDING, "rec-b-1"))

        // Tampered byte rejected
        val tampered = sealed.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
        assertFailsWith<BundleUnreadableException> {
            SyncBundleBridge.importSealedBundle(engB, passB, tampered)
        }

        // Valid import merges all 4 entity types
        val report = SyncBundleBridge.importSealedBundle(engB, passB, sealed)
        assertEquals(4, report.appliedEntities)
        assertEquals("Offline Note", engB.loadRecord(SyncEngine.ENTITY_RECORDING, "rec-b-1")?.value("title"))
        assertEquals("1:1 Template", engB.loadRecord(SyncEngine.ENTITY_TEMPLATE, "tpl-b-1")?.value("name"))
        assertEquals("Alice", engB.loadRecord(SyncEngine.ENTITY_VOICE_PROFILE, "vp-1")?.value("display_name"))
        assertEquals("en", engB.loadRecord(SyncEngine.ENTITY_SETTINGS, "prefs")?.value("summary_language"))
        Unit
    }
}
