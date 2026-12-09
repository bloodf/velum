package dev.velum.ble.client

import dev.velum.ble.BleTransport
import dev.velum.ble.gatt.GattProfiles
import dev.velum.ble.gatt.GuardedLink
import dev.velum.recorder.omi.OmiBattery
import dev.velum.recorder.pocket.PocketProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * BLE session client for Pocket / OpenPocket (#17).
 *
 * Every write passes through [GuardedLink] with [GattProfiles.Pocket] ([dev.velum.ble.gatt.PocketWriteGuard]).
 * Captures MP3 audio stream bytes on [GattProfiles.POCKET_AUDIO_DATA] for normalization into Velum's library.
 */
class PocketBleSessionClient(
    private val transport: BleTransport,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val link = GuardedLink(transport, GattProfiles.Pocket)
    private val clientScope = CoroutineScope(SupervisorJob(scope.coroutineContext[Job]) + Dispatchers.Default)
    private var batteryJob: Job? = null
    private var captureJob: Job? = null
    private val mp3Chunks = mutableListOf<ByteArray>()

    private val _batteryPercent = MutableStateFlow<Int?>(null)
    val batteryPercent: StateFlow<Int?> = _batteryPercent.asStateFlow()

    private val _capturedBytes = MutableStateFlow(0L)
    val capturedBytes: StateFlow<Long> = _capturedBytes.asStateFlow()

    fun startObserving() {
        batteryJob?.cancel()
        batteryJob = clientScope.launch {
            transport.notifications(GattProfiles.POCKET_BATTERY_LEVEL)
                .mapNotNull { OmiBattery.parse(it) }
                .collect { _batteryPercent.value = it }
        }
    }

    suspend fun authenticate(sessionKey: String, timeoutMs: Long = 5_000L): Boolean = coroutineScope {
        val waiter = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(timeoutMs) {
                transport.notifications(GattProfiles.POCKET_REPLIES)
                    .mapNotNull { raw ->
                        PocketProtocol.splitMessages(raw.decodeToString())
                            .firstOrNull { it.startsWith("${PocketProtocol.RSP_PREFIX}SK&") }
                    }
                    .first()
            }
        }
        val cmd = PocketProtocol.authenticate(sessionKey).encodeToByteArray()
        link.write(GattProfiles.POCKET_CMD, cmd, withoutResponse = false)
        val reply = waiter.await() ?: return@coroutineScope false
        PocketProtocol.parseSkResponse(reply)
    }

    suspend fun listRecordings(date: String? = null, timeoutMs: Long = 3_000L): List<PocketProtocol.ListedRecording> = coroutineScope {
        val waiter = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(timeoutMs) {
                transport.notifications(GattProfiles.POCKET_REPLIES).first()
            }
        }
        val cmd = (if (date == null) PocketProtocol.listDirs() else PocketProtocol.listFiles(date)).encodeToByteArray()
        link.write(GattProfiles.POCKET_CMD, cmd, withoutResponse = false)
        val raw = waiter.await() ?: return@coroutineScope emptyList()
        PocketProtocol.splitMessages(raw.decodeToString())
            .mapNotNull { PocketProtocol.parseListRow(it) }
    }

    suspend fun startAudioCapture(onChunk: ((ByteArray) -> Unit)? = null) {
        captureJob?.cancel()
        mp3Chunks.clear()
        _capturedBytes.value = 0L
        captureJob = clientScope.launch(start = CoroutineStart.UNDISPATCHED) {
            transport.notifications(GattProfiles.POCKET_AUDIO_DATA).collect { chunk ->
                if (chunk.isNotEmpty()) {
                    mp3Chunks += chunk.copyOf()
                    _capturedBytes.value += chunk.size.toLong()
                    onChunk?.invoke(chunk)
                }
            }
        }
        link.write(GattProfiles.POCKET_CMD, "${PocketProtocol.CMD_PREFIX}START".encodeToByteArray(), withoutResponse = false)
    }

    suspend fun stopAudioCapture(): ByteArray {
        runCatching {
            link.write(GattProfiles.POCKET_CMD, "${PocketProtocol.CMD_PREFIX}STOP".encodeToByteArray(), withoutResponse = false)
        }
        captureJob?.cancel()
        captureJob = null
        val total = mp3Chunks.sumOf { it.size }
        val result = ByteArray(total)
        var offset = 0
        for (chunk in mp3Chunks) {
            chunk.copyInto(result, destinationOffset = offset)
            offset += chunk.size
        }
        mp3Chunks.clear()
        return result
    }

    fun close() {
        captureJob?.cancel()
        batteryJob?.cancel()
        clientScope.cancel()
    }
}
