package dev.velum.ble.fake

import dev.velum.ble.BleConnectionState
import dev.velum.ble.BleTransport
import dev.velum.ble.gatt.GattChar
import dev.velum.ble.gatt.GattProfile
import dev.velum.ble.gatt.GattProfiles
import dev.velum.ble.gatt.GattWrite
import dev.velum.core.model.ConnectedDevice
import dev.velum.recorder.soundcore.SoundcoreProtocol
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Test-only simulated Soundcore Work (D3200) peripheral (#432).
 */
class FakeSoundcoreTransport(
    val device: ConnectedDevice = ConnectedDevice(
        id = "fake-soundcore-1",
        name = "Soundcore Work D3200",
        serial = null,
        modelCode = null,
        protocolVersion = null,
        rssi = -52,
    ),
    private val sessionId: Long = 1_765_000_000L,
    private val fileBytes: ByteArray = byteArrayOf(0x4F, 0x67, 0x67, 0x53) + ByteArray(252) { (it and 0xFF).toByte() },
    private val batteryPercent: Int = 92,
) : BleTransport {
    override val isAvailable: Boolean = true
    private val _state = MutableStateFlow<BleConnectionState>(BleConnectionState.Idle)
    override val connectionState: StateFlow<BleConnectionState> = _state.asStateFlow()
    private val _devices = MutableStateFlow(listOf(device))
    override val discoveredDevices: StateFlow<List<ConnectedDevice>> = _devices.asStateFlow()
    private val _adverts = MutableSharedFlow<ConnectedDevice>(extraBufferCapacity = 8)
    override fun advertisements(): Flow<ConnectedDevice> = _adverts.asSharedFlow()

    private val cmdFlow = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    private val dataFlow = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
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

    override suspend fun connect(deviceId: String) = connect(deviceId, GattProfiles.Soundcore)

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
        val frame = SoundcoreProtocol.decodeFrame(write.bytes) ?: return
        when (frame.group to frame.commandId) {
            SoundcoreProtocol.CMD_GROUP_INFO to SoundcoreProtocol.CMD_ID_BATTERY -> {
                cmdFlow.tryEmit(
                    SoundcoreProtocol.encodeFrame(
                        SoundcoreProtocol.CMD_GROUP_INFO,
                        SoundcoreProtocol.CMD_ID_BATTERY,
                        byteArrayOf(batteryPercent.toByte()),
                    ),
                )
            }
            SoundcoreProtocol.CMD_GROUP_FILE to SoundcoreProtocol.CMD_ID_LIST_FILES -> {
                val payload = ByteArray(1 + 16)
                payload[0] = 1
                for (i in 0 until 8) payload[1 + i] = ((sessionId ushr (i * 8)) and 0xFFL).toByte()
                val sz = fileBytes.size.toLong()
                for (i in 0 until 4) payload[9 + i] = ((sz ushr (i * 8)) and 0xFFL).toByte()
                val dur = 30
                for (i in 0 until 4) payload[13 + i] = ((dur ushr (i * 8)) and 0xFF).toByte()
                cmdFlow.tryEmit(
                    SoundcoreProtocol.encodeFrame(
                        SoundcoreProtocol.CMD_GROUP_FILE,
                        SoundcoreProtocol.CMD_ID_LIST_FILES,
                        payload,
                    ),
                )
            }
            SoundcoreProtocol.CMD_GROUP_FILE to SoundcoreProtocol.CMD_ID_PULL_FILE -> {
                val half = fileBytes.size / 2
                dataFlow.tryEmit(fileBytes.copyOfRange(0, half))
                dataFlow.tryEmit(fileBytes.copyOfRange(half, fileBytes.size))
            }
        }
    }

    override fun notifications(): Flow<ByteArray> = emptyFlow()

    override fun notifications(char: GattChar): Flow<ByteArray> = when (char) {
        GattProfiles.SOUNDCORE_CMD_NOTIFY -> cmdFlow.asSharedFlow()
        GattProfiles.SOUNDCORE_DATA_NOTIFY -> dataFlow.asSharedFlow()
        GattProfiles.SOUNDCORE_BATTERY_LEVEL -> batteryFlow.asSharedFlow()
        else -> emptyFlow()
    }
}
