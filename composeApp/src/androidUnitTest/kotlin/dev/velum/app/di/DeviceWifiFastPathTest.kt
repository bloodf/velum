package dev.velum.app.di

import androidx.lifecycle.ViewModelStore
import dev.velum.app.platform.WifiFastTransferFactory
import dev.velum.app.platform.WifiFastTransferHandle
import dev.velum.app.ui.DeviceViewModel
import dev.velum.ble.crypto.JcaFileDecryptor
import dev.velum.ble.crypto.createFileDecryptor
import dev.velum.ble.crypto.createSessionCipher
import dev.velum.ble.crypto.rsaKeyPairToPem
import dev.velum.ble.fake.FakeBleTransport
import dev.velum.ble.fake.FakePlaudPeripheral
import dev.velum.ble.wifi.AndroidWifiTransferServer
import dev.velum.ble.wifi.WifiFastTransferSession
import dev.velum.ble.wifi.WifiFrameCipher
import dev.velum.ble.wifi.WifiSoftApJoiner
import dev.velum.ble.wifi.WifiTransferPreamble
import dev.velum.core.security.DeviceKeyImporter
import dev.velum.protocol.DeviceIdentityKeys
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Software wiring tests for #8 and #96: [DeviceViewModel] uses SoftAP Wi-Fi fast transfer when
 * preferred and supported, falls back to BLE cleanly on mid-transfer drop, and skips Wi-Fi when
 * disabled or unsupported.
 */
class DeviceWifiFastPathTest {
    private val pems = rsaKeyPairToPem()
    private val keys = DeviceIdentityKeys(
        serialNumber = "881WIFI1",
        serialSignature = ByteArray(256) { (it % 251).toByte() },
        publicKeyPem = pems.first,
        privateKeyPem = pems.second,
        bindToken = "wifi-bind-token",
    )
    private val plainAudio = ByteArray(4096) { ((it * 29 + 3) and 0xFF).toByte() }
    private val encryptedFile = (createFileDecryptor() as JcaFileDecryptor).encryptFile(pems.first, plainAudio)

    private class Importer(private val keys: DeviceIdentityKeys) : DeviceKeyImporter {
        override suspend fun hasKeys() = true
        override suspend fun loadKeys() = keys
        override suspend fun importKeys(serialNumber: String, serialSignatureBase64: String, bindToken: String, publicKeyPem: String, privateKeyPem: String) = error("Not used")
        override suspend fun clearKeys() = error("Not used")
    }

    private class RecordingJoiner : WifiSoftApJoiner {
        @Volatile var joined = false
        val joinCalls = AtomicInteger(0)
        val leaveCalls = AtomicInteger(0)
        override suspend fun join(ssid: String, password: String, ssidIsPattern: Boolean) {
            joined = true
            joinCalls.incrementAndGet()
        }
        override suspend fun leave() {
            joined = false
            leaveCalls.incrementAndGet()
        }
    }

    private fun freePort(): Int = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    private fun writeMaskedBinaryFrame(out: OutputStream, payload: ByteArray) {
        val mask = byteArrayOf(0x11, 0x22, 0x33, 0x44)
        out.write(0x82)
        when {
            payload.size <= 125 -> out.write(0x80 or payload.size)
            payload.size <= 0xFFFF -> {
                out.write(0x80 or 126)
                out.write((payload.size ushr 8) and 0xFF)
                out.write(payload.size and 0xFF)
            }
            else -> error("Test payload too large")
        }
        out.write(mask)
        val masked = ByteArray(payload.size) { i -> (payload[i].toInt() xor mask[i and 3].toInt()).toByte() }
        out.write(masked)
        out.flush()
    }

    private suspend fun sendFramesFromFakeDevice(
        port: Int,
        preamble: ByteArray,
        frames: List<ByteArray>,
    ) = withContext(Dispatchers.IO) {
        val deadline = System.nanoTime() + 15_000_000_000L
        var socket: Socket? = null
        while (System.nanoTime() < deadline) {
            val candidate = runCatching { Socket("127.0.0.1", port) }.getOrNull()
            if (candidate != null) {
                socket = candidate
                break
            }
            delay(25)
        }
        val connected = requireNotNull(socket) { "Fake device could not connect to :$port" }
        connected.use { s ->
            s.soTimeout = 10_000
            val out = s.getOutputStream()
            val input = s.getInputStream()
            val upgrade = "GET / HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nUpgrade: websocket\r\n" +
                "Connection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n" +
                "Sec-WebSocket-Version: 13\r\n\r\n"
            out.write(upgrade.toByteArray(Charsets.US_ASCII))
            out.flush()
            val resp = StringBuilder()
            while (!resp.endsWith("\r\n\r\n")) {
                val b = input.read()
                check(b != -1) { "Server closed during handshake" }
                resp.append(b.toChar())
            }
            check(resp.startsWith("HTTP/1.1 101")) { "Unexpected handshake response: $resp" }
            writeMaskedBinaryFrame(out, preamble)
            for (f in frames) writeMaskedBinaryFrame(out, f)
        }
    }

    @Test
    fun wifiPreferredAndSupported_transfersViaSoftApAndPersistsDecryptedBytes() = runBlocking {
        val port = freePort()
        val joiner = RecordingJoiner()
        val preamble = WifiTransferPreamble.defaultToken(keys.bindToken)
        var capturedCipher: WifiFrameCipher? = null
        val factory = object : WifiFastTransferFactory {
            override val isSupported: Boolean = true
            override fun create(frameCipher: WifiFrameCipher): WifiFastTransferHandle {
                capturedCipher = frameCipher
                val session = WifiFastTransferSession(joiner, AndroidWifiTransferServer(), frameCipher)
                return object : WifiFastTransferHandle {
                    override val session: WifiFastTransferSession = session
                    override val port: Int = port
                    override fun bindHost(): String = "127.0.0.1"
                }
            }
        }
        val peripheral = FakePlaudPeripheral(createSessionCipher(), keys, encryptedFile, requirePublicKey = false)
        val saved = ByteArrayOutputStream()
        val owner = ViewModelStore()
        try {
            val vm = DeviceViewModel(
                ble = FakeBleTransport(peripheral),
                keyImporter = Importer(keys),
                preferWifiFastPath = { true },
                persistDownloadedSession = { downloaded ->
                    downloaded.writeDecryptedAudio { saved.write(it) }
                    "rec-wifi-1"
                },
                localeTag = { "en" },
                openPartialTransfer = { _, _ -> null },
                wifiTransferFactory = factory,
                wifiTimeout = 10.seconds,
            )
            owner.put("device", vm)
            vm.connect("fake-note-pro")
            withTimeout(15_000) { while (vm.sessionUi.value.sessions.isEmpty()) delay(20) }
            assertTrue(vm.sessionUi.value.wifiFastPath, "UI must advertise Wi-Fi fast path when supported and preferred")
            val sessionId = vm.sessionUi.value.sessions.first().sessionId

            val sender = launch(Dispatchers.IO) {
                withTimeout(10_000) { while (capturedCipher == null) delay(10) }
                val cipher = capturedCipher!!
                val chunks = encryptedFile.toList().chunked(512).map { it.toByteArray() }
                val sealed = chunks.mapIndexed { i, chunk -> cipher.seal(i.toLong(), chunk) }
                sendFramesFromFakeDevice(port, preamble, sealed)
            }
            vm.downloadSession(sessionId)
            withTimeout(15_000) { while (vm.sessionUi.value.lastDownloadedRecordingId == null) delay(20) }
            sender.join()

            assertEquals("rec-wifi-1", vm.sessionUi.value.lastDownloadedRecordingId)
            assertContentEquals(plainAudio, saved.toByteArray())
            assertEquals(1, joiner.joinCalls.get(), "SoftAP join should run once")
            assertFalse(joiner.joined, "SoftAP must be released after transfer")
        } finally {
            owner.clear()
        }
    }

    @Test
    fun wifiDropsMidTransfer_fallsBackCleanlyToBleWithExactBytes() = runBlocking {
        val port = freePort()
        val joiner = RecordingJoiner()
        val preamble = WifiTransferPreamble.defaultToken(keys.bindToken)
        var capturedCipher: WifiFrameCipher? = null
        val factory = object : WifiFastTransferFactory {
            override val isSupported: Boolean = true
            override fun create(frameCipher: WifiFrameCipher): WifiFastTransferHandle {
                capturedCipher = frameCipher
                val session = WifiFastTransferSession(joiner, AndroidWifiTransferServer(), frameCipher)
                return object : WifiFastTransferHandle {
                    override val session: WifiFastTransferSession = session
                    override val port: Int = port
                    override fun bindHost(): String = "127.0.0.1"
                }
            }
        }
        val peripheral = FakePlaudPeripheral(createSessionCipher(), keys, encryptedFile, requirePublicKey = false)
        val saved = ByteArrayOutputStream()
        val owner = ViewModelStore()
        try {
            val vm = DeviceViewModel(
                ble = FakeBleTransport(peripheral),
                keyImporter = Importer(keys),
                preferWifiFastPath = { true },
                persistDownloadedSession = { downloaded ->
                    downloaded.writeDecryptedAudio { saved.write(it) }
                    "rec-fallback-1"
                },
                localeTag = { "en" },
                openPartialTransfer = { _, _ -> null },
                wifiTransferFactory = factory,
                wifiTimeout = 5.seconds,
            )
            owner.put("device", vm)
            vm.connect("fake-note-pro")
            withTimeout(15_000) { while (vm.sessionUi.value.sessions.isEmpty()) delay(20) }
            val sessionId = vm.sessionUi.value.sessions.first().sessionId

            val sender = launch(Dispatchers.IO) {
                withTimeout(10_000) { while (capturedCipher == null) delay(10) }
                val cipher = capturedCipher!!
                // Send only first 256 bytes and close immediately to simulate mid-transfer drop.
                val partialSealed = listOf(cipher.seal(0L, encryptedFile.copyOf(256)))
                sendFramesFromFakeDevice(port, preamble, partialSealed)
            }
            vm.downloadSession(sessionId)
            withTimeout(15_000) { while (vm.sessionUi.value.lastDownloadedRecordingId == null) delay(20) }
            sender.join()

            assertEquals("rec-fallback-1", vm.sessionUi.value.lastDownloadedRecordingId)
            assertContentEquals(plainAudio, saved.toByteArray(), "BLE fallback must deliver complete decrypted bytes")
            assertEquals(1, joiner.joinCalls.get())
            assertFalse(joiner.joined, "SoftAP must be released on failure")
        } finally {
            owner.clear()
        }
    }

    @Test
    fun wifiSkippedWhenPreferenceDisabled() = runBlocking {
        val joiner = RecordingJoiner()
        val factory = object : WifiFastTransferFactory {
            override val isSupported: Boolean = true
            override fun create(frameCipher: WifiFrameCipher): WifiFastTransferHandle =
                error("Wi-Fi factory must not be called when preferWifiFastPath is false")
        }
        val peripheral = FakePlaudPeripheral(createSessionCipher(), keys, encryptedFile, requirePublicKey = false)
        val saved = ByteArrayOutputStream()
        val owner = ViewModelStore()
        try {
            val vm = DeviceViewModel(
                ble = FakeBleTransport(peripheral),
                keyImporter = Importer(keys),
                preferWifiFastPath = { false },
                persistDownloadedSession = { downloaded ->
                    downloaded.writeDecryptedAudio { saved.write(it) }
                    "rec-ble-only"
                },
                localeTag = { "en" },
                openPartialTransfer = { _, _ -> null },
                wifiTransferFactory = factory,
            )
            owner.put("device", vm)
            vm.connect("fake-note-pro")
            withTimeout(15_000) { while (vm.sessionUi.value.sessions.isEmpty()) delay(20) }
            assertFalse(vm.sessionUi.value.wifiFastPath)
            vm.downloadSession(vm.sessionUi.value.sessions.first().sessionId)
            withTimeout(15_000) { while (vm.sessionUi.value.lastDownloadedRecordingId == null) delay(20) }
            assertEquals("rec-ble-only", vm.sessionUi.value.lastDownloadedRecordingId)
            assertContentEquals(plainAudio, saved.toByteArray())
            assertEquals(0, joiner.joinCalls.get())
        } finally {
            owner.clear()
        }
    }
}
