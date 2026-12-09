package dev.velum.ble.fake

import dev.velum.ble.BleConnectionState
import dev.velum.ble.BleTransport
import dev.velum.ble.gatt.GattChar
import dev.velum.ble.gatt.GattProfile
import dev.velum.ble.gatt.GattProfiles
import dev.velum.ble.gatt.GattWrite
import dev.velum.core.model.ConnectedDevice
import dev.velum.recorder.pocket.PocketProtocol
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Test-only simulated Pocket / OpenPocket peripheral (#17).
 */
class FakePocketTransport(
    val device: ConnectedDevice = ConnectedDevice(
        id = "fake-pocket-1",
        name = "PKT01-9912",
        serial = null,
        modelCode = null,
        protocolVersion = null,
        rssi = -55,
    ),
    private val expectedSessionKey: String = "0123456789abcdef",
    private val mp3Stream: ByteArray = PocketProtocol.MP3_FRAME_HEADER + ByteArray(256) { 0x2A },
    private val batteryPercent: Int = 71,
) : BleTransport {
    override val isAvailable: Boolean = true
    private val _state = MutableStateFlow<BleConnectionState>(BleConnectionState.Idle)
    override val connectionState: StateFlow<BleConnectionState> = _state.asStateFlow()
    private val _devices = MutableStateFlow(listOf(device))
    override val discoveredDevices: StateFlow<List<ConnectedDevice>> = _devices.asStateFlow()
    private val _adverts = MutableSharedFlow<ConnectedDevice>(extraBufferCapacity = 8)
    override fun advertisements(): Flow<ConnectedDevice> = _adverts.asSharedFlow()

    private val audioFlow = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    private val replyFlow = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    private val batteryFlow = MutableSharedFlow<ByteArray>(replay = 1, extraBufferCapacity = 8)
    override var linkGeneration: Long = 1L
        private set

    override suspend fun startScan() {
        _state.value = BleConnectionState.Scanning
        _devices.value = listOf(device)
        _adverts.tryEmit(device)
    }

    override suspend fun stopScan() {
        if (_state.value is BleConnectionState.Scanning) _state.value = BleConnectionState.Idle
    }

    override suspend fun connect(deviceId: String) = connect(deviceId, GattProfiles.Pocket)

    override suspend fun connect(deviceId: String, profile: GattProfile) {
        linkGeneration += 1L
        _state.value = BleConnectionState.Connected(device)
        batteryFlow.tryEmit(byteArrayOf(batteryPercent.toByte()))
    }

    override suspend fun disconnect() {
        linkGeneration += 1L
        _state.value = BleConnectionState.Idle
    }

    override suspend fun writeRaw(write: GattWrite) {
        val text = write.bytes.decodeToString()
        when {
            text.startsWith("${PocketProtocol.CMD_PREFIX}SK&") -> {
                val provided = text.removePrefix("${PocketProtocol.CMD_PREFIX}SK&")
                val reply = if (provided == expectedSessionKey) "${PocketProtocol.RSP_PREFIX}SK&OK" else "${PocketProtocol.RSP_PREFIX}SK&ERR"
                replyFlow.tryEmit(reply.encodeToByteArray())
            }
            text.startsWith("${PocketProtocol.CMD_PREFIX}LIST") -> {
                replyFlow.tryEmit("MCU&F&20261209&103000&60".encodeToByteArray())
            }
            text.startsWith("${PocketProtocol.CMD_PREFIX}START") -> {
                audioFlow.tryEmit(mp3Stream)
            }
        }
    }

    override fun notifications(): Flow<ByteArray> = emptyFlow()

    override fun notifications(char: GattChar): Flow<ByteArray> = when (char) {
        GattProfiles.POCKET_AUDIO_DATA -> audioFlow.asSharedFlow()
        GattProfiles.POCKET_REPLIES -> replyFlow.asSharedFlow()
        GattProfiles.POCKET_BATTERY_LEVEL -> batteryFlow.asSharedFlow()
        else -> emptyFlow()
    }
}
