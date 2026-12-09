package dev.velum.ble.client

import dev.velum.ble.BleTransport
import dev.velum.ble.gatt.GattProfiles
import dev.velum.ble.gatt.GuardedLink
import dev.velum.recorder.omi.OmiBattery
import dev.velum.recorder.soundcore.SoundcoreProtocol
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
 * Clean-room BLE session client for Soundcore Work D3200 (#432).
 *
 * Every write passes through [GuardedLink] with [GattProfiles.Soundcore] ([dev.velum.ble.gatt.SoundcoreWriteGuard]),
 * strictly blocking delete, unbind, factory wipe, and OTA opcodes.
 */
class SoundcoreBleSessionClient(
    private val transport: BleTransport,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val link = GuardedLink(transport, GattProfiles.Soundcore)
    private val clientScope = CoroutineScope(SupervisorJob(scope.coroutineContext[Job]) + Dispatchers.Default)
    private var batteryJob: Job? = null

    private val _batteryPercent = MutableStateFlow<Int?>(null)
    val batteryPercent: StateFlow<Int?> = _batteryPercent.asStateFlow()

    fun startObserving() {
        batteryJob?.cancel()
        batteryJob = clientScope.launch {
            transport.notifications(GattProfiles.SOUNDCORE_BATTERY_LEVEL)
                .mapNotNull { OmiBattery.parse(it) }
                .collect { _batteryPercent.value = it }
        }
    }

    suspend fun readBattery(timeoutMs: Long = 3_000L): Int? = coroutineScope {
        val waiter = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(timeoutMs) {
                transport.notifications(GattProfiles.SOUNDCORE_CMD_NOTIFY)
                    .mapNotNull { SoundcoreProtocol.decodeFrame(it) }
                    .first { it.group == SoundcoreProtocol.CMD_GROUP_INFO && it.commandId == SoundcoreProtocol.CMD_ID_BATTERY }
            }
        }
        link.write(GattProfiles.SOUNDCORE_CMD_WRITE, SoundcoreProtocol.buildBatteryRequest(), withoutResponse = false)
        val frame = waiter.await() ?: return@coroutineScope _batteryPercent.value
        val pct = frame.payload.firstOrNull()?.toInt()?.and(0xFF)?.takeIf { it in 0..100 }
        if (pct != null) _batteryPercent.value = pct
        pct
    }

    suspend fun listFiles(timeoutMs: Long = 5_000L): List<SoundcoreProtocol.ListedFile> = coroutineScope {
        val waiter = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(timeoutMs) {
                transport.notifications(GattProfiles.SOUNDCORE_CMD_NOTIFY)
                    .mapNotNull { SoundcoreProtocol.decodeFrame(it) }
                    .first { it.group == SoundcoreProtocol.CMD_GROUP_FILE && it.commandId == SoundcoreProtocol.CMD_ID_LIST_FILES }
            }
        }
        link.write(GattProfiles.SOUNDCORE_CMD_WRITE, SoundcoreProtocol.buildListFilesRequest(), withoutResponse = false)
        val frame = waiter.await() ?: return@coroutineScope emptyList()
        SoundcoreProtocol.parseFileList(frame.payload)
    }

    suspend fun downloadFile(
        sessionId: Long,
        expectedBytes: Long,
        onProgress: ((Long) -> Unit)? = null,
        timeoutMs: Long = 15_000L,
    ): ByteArray {
        val chunks = mutableListOf<ByteArray>()
        var received = 0L
        val collectJob = clientScope.launch(start = CoroutineStart.UNDISPATCHED) {
            transport.notifications(GattProfiles.SOUNDCORE_DATA_NOTIFY).collect { chunk ->
                if (chunk.isNotEmpty()) {
                    chunks += chunk.copyOf()
                    received += chunk.size.toLong()
                    onProgress?.invoke(received)
                }
            }
        }
        try {
            link.write(
                GattProfiles.SOUNDCORE_CMD_WRITE,
                SoundcoreProtocol.buildPullFileRequest(sessionId, 0L),
                withoutResponse = false,
            )
            withTimeoutOrNull(timeoutMs) {
                while (received < expectedBytes) {
                    kotlinx.coroutines.delay(10)
                }
            }
        } finally {
            runCatching {
                link.write(GattProfiles.SOUNDCORE_CMD_WRITE, SoundcoreProtocol.buildStopPullRequest(), withoutResponse = false)
            }
            collectJob.cancel()
        }
        val out = ByteArray(received.toInt())
        var offset = 0
        for (c in chunks) {
            c.copyInto(out, destinationOffset = offset)
            offset += c.size
        }
        return out
    }

    fun close() {
        batteryJob?.cancel()
        clientScope.cancel()
    }
}
