package dev.velum.core.sync

import dev.velum.core.security.InMemorySecureStore
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking

class P2pSyncCryptoAndPairingTest {

    private fun hex(s: String): ByteArray = ByteArray(s.length / 2) { i ->
        ((s[2 * i].digitToInt(16) shl 4) or s[2 * i + 1].digitToInt(16)).toByte()
    }

    private fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    @Test
    fun x25519_matchesRfc7748Section61TestVectorsAndRejectsLowOrder() {
        // RFC 7748 §6.1 Alice and Bob official test vectors
        val alicePriv = hex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val expectedAlicePub = "8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a"
        val bobPriv = hex("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
        val expectedBobPub = "de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f"
        val expectedShared = "4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742"

        val alicePub = X25519.publicKeyFromPrivate(alicePriv)
        val bobPub = X25519.publicKeyFromPrivate(bobPriv)
        assertEquals(expectedAlicePub, alicePub.toHex())
        assertEquals(expectedBobPub, bobPub.toHex())

        val sharedAB = X25519.sharedSecret(alicePriv, bobPub)
        val sharedBA = X25519.sharedSecret(bobPriv, alicePub)
        assertEquals(expectedShared, sharedAB.toHex())
        assertContentEquals(sharedAB, sharedBA)

        // All-zero low-order point MUST be rejected
        assertFailsWith<SyncAuthException> {
            X25519.sharedSecret(alicePriv, ByteArray(32))
        }
    }

    private fun memoryLinkPair(): Pair<SyncTransportLink, SyncTransportLink> {
        val aToB = Channel<ByteArray>(Channel.UNLIMITED)
        val bToA = Channel<ByteArray>(Channel.UNLIMITED)
        val a = object : SyncTransportLink {
            override suspend fun sendFrame(frame: ByteArray) { aToB.send(frame) }
            override suspend fun receiveFrame(): ByteArray? = bToA.receiveCatching().getOrNull()
            override suspend fun close() { aToB.close(); bToA.close() }
        }
        val b = object : SyncTransportLink {
            override suspend fun sendFrame(frame: ByteArray) { bToA.send(frame) }
            override suspend fun receiveFrame(): ByteArray? = aToB.receiveCatching().getOrNull()
            override suspend fun close() { aToB.close(); bToA.close() }
        }
        return a to b
    }

    @Test
    fun handshake_authenticatesPairedPeers_andRejectsUnpairedRevokedOrTampered(): Unit = runBlocking {
        val storeA = PairedPeerStore(InMemorySecureStore())
        val storeB = PairedPeerStore(InMemorySecureStore())
        val idA = storeA.getOrCreateIdentity("Phone")
        val idB = storeB.getOrCreateIdentity("MacBook")

        // 1. Unpaired peer MUST be rejected
        val (uLinkA, uLinkB) = memoryLinkPair()
        val uResp = async {
            assertFailsWith<SyncAuthException> {
                SyncHandshake.respond(uLinkB, idB, peerAuthorizer = { storeB.isActivePublicKey(it) })
            }
        }
        assertFailsWith<SyncAuthException> {
            SyncHandshake.initiate(uLinkA, idA, peerAuthorizer = { storeA.isActivePublicKey(it) })
        }
        uResp.await()

        // 2. Pair both directions via PairingCoordinator + QR URI + Beans 4-word passphrase
        var now = 1_700_000_000_000L
        val pairingB = PairingCoordinator(storeB, nowMs = { now })
        val pairingA = PairingCoordinator(storeA, nowMs = { now })
        val ticketB = pairingB.createTicket(host = "192.0.2.10", port = 49152, displayName = "MacBook")
        assertTrue(ticketB.passphraseWords.split('-').size == 4)
        assertNotNull(pairingB.consumeActiveToken(ticketB.passphraseWords))
        assertNull(pairingB.consumeActiveToken(ticketB.passphraseWords), "Single-use token must not be reused")

        val peerBonA = pairingA.pairFromUri(ticketB.toUri())
        val ticketA = pairingA.createTicket(displayName = "Phone")
        val peerAonB = pairingB.pairFromUri(ticketA.toUri())
        assertEquals(idB.nodeId, peerBonA.peerId)
        assertEquals(idA.nodeId, peerAonB.peerId)

        // 3. Mutually authenticated E2EE session succeeds & exchanges encrypted messages
        val (linkA, linkB) = memoryLinkPair()
        val respDeferred = async {
            SyncHandshake.respond(linkB, idB, peerAuthorizer = { storeB.isActivePublicKey(it) })
        }
        val chanA = SyncHandshake.initiate(linkA, idA, peerAuthorizer = { storeA.isActivePublicKey(it) })
        val chanB = respDeferred.await()

        chanA.send("hello-from-phone".encodeToByteArray())
        assertEquals("hello-from-phone", chanB.receive()!!.decodeToString())
        chanB.send("hello-from-mac".encodeToByteArray())
        assertEquals("hello-from-mac", chanA.receive()!!.decodeToString())
        chanA.close()
        chanB.close()

        // 4. Tampered frame rejected
        val tamIn = Channel<ByteArray>(Channel.UNLIMITED)
        val tamOut = Channel<ByteArray>(Channel.UNLIMITED)
        val (tLinkA, tLinkB) = memoryLinkPair()
        val tResp = async { SyncHandshake.respond(tLinkB, idB, peerAuthorizer = { storeB.isActivePublicKey(it) }) }
        val tChanA = SyncHandshake.initiate(tLinkA, idA, peerAuthorizer = { storeA.isActivePublicKey(it) })
        val tChanB = tResp.await()
        // Send a corrupted raw frame directly into B's underlying link
        tLinkA.sendFrame(ByteArray(32) { 0x42 })
        assertFailsWith<SyncAuthException> { tChanB.receive() }
        tChanA.close()
        tChanB.close()

        // 5. Revoking peer immediately blocks future handshakes
        assertTrue(storeB.revokePeer(idA.nodeId))
        assertFalse(storeB.activePeers().any { it.peerId == idA.nodeId })
        val (rLinkA, rLinkB) = memoryLinkPair()
        val rResp = async {
            assertFailsWith<SyncAuthException> {
                SyncHandshake.respond(rLinkB, idB, peerAuthorizer = { storeB.isActivePublicKey(it) })
            }
        }
        assertFailsWith<SyncAuthException> {
            SyncHandshake.initiate(rLinkA, idA, peerAuthorizer = { storeA.isActivePublicKey(it) })
        }
        rResp.await()

        // 6. Expired pairing ticket rejected
        now += 10 * 60 * 1000L
        assertFailsWith<SyncAuthException> {
            pairingA.pairFromUri(ticketB.toUri())
        }
        tamIn.close(); tamOut.close()
        Unit
    }
}
