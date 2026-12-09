package dev.velum.ble.wifi

import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Regression stress test for #357: a device that sends its trailing frames and immediately
 * closes the socket must never lose those frames before PEER_CLOSED_FRAME.
 */
class WifiRapidCloseNoFrameLossTest {
    @Test
    fun rapidCloseAfterFinalFrames_neverLosesTrailingFramesAcross100Runs() = runBlocking {
        val preamble = WifiTransferPreamble.defaultToken("stress-357")
        val framesPerRun = 8
        val runs = 100
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val server = JavaWebsocketTransferServer()
        server.start(port, "127.0.0.1", preamble)
        try {
            @Suppress("UNCHECKED_CAST")
            val incoming = server.incomingEncryptedFrames() as SharedFlow<ByteArray>
            repeat(runs) { runIndex ->
                val expected = List(framesPerRun) { frameIndex ->
                    byteArrayOf(runIndex.toByte(), frameIndex.toByte(), 0x5A, 0x2F)
                }
                val subscribed = CompletableDeferred<Unit>()
                val collected = async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeout(15_000) {
                        incoming.onSubscription { subscribed.complete(Unit) }
                            .take(framesPerRun + 1)
                            .toList()
                    }
                }
                subscribed.await()
                val sender = launch(Dispatchers.IO) {
                    val device = FakeWifiDeviceClient(port = port)
                    device.connect(timeoutMs = 10_000)
                    device.sendPreamble(preamble)
                    for (frame in expected) {
                        device.sendBinary(frame)
                    }
                    // Immediately close right after sending the last frame.
                    device.close(timeoutMs = 1_000)
                }
                val received = withContext(Dispatchers.Default) { collected.await() }
                sender.join()
                assertEquals(framesPerRun + 1, received.size, "run $runIndex: expected all frames + PEER_CLOSED_FRAME")
                for (i in 0 until framesPerRun) {
                    assertContentEquals(expected[i], received[i], "run $runIndex frame $i mismatch")
                }
                assertEquals(true, received[framesPerRun] === WifiTransferServer.PEER_CLOSED_FRAME, "run $runIndex: last item must be PEER_CLOSED_FRAME")
            }
        } finally {
            server.stop()
        }
    }
}
