package dev.velum.ble.fake

import dev.velum.ble.BleConnectionState
import dev.velum.ble.BleTransport
import dev.velum.ble.gatt.GattChar
import dev.velum.ble.gatt.GattProfile
import dev.velum.ble.gatt.GattProfiles
import dev.velum.ble.gatt.GattWrite
import dev.velum.core.model.ConnectedDevice
import dev.velum.recorder.omi.OmiButtonEvent
import dev.velum.recorder.omi.OmiCodec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Test-only simulated Omi / Friend / DIY ESP32-XIAO peripheral (#15, #16).
 */
class FakeOmiTransport(
    val device: ConnectedDevice = ConnectedDevice(
        id = "fake-omi-1",
        name = "Friend XIAO-ESP32",
        serial = null,
        modelCode = null,
        protocolVersion = null,
        rssi = -48,
    ),
    private val codec: OmiCodec = OmiCodec.Pcm16,
    private val batteryPercent: Int = 84,
) : BleTransport {
    override val isAvailable: Boolean = true
    private val _state = MutableStateFlow<BleConnectionState>(BleConnectionState.Idle)
    override val connectionState: StateFlow<BleConnectionState> = _state.asStateFlow()
    private val _devices = MutableStateFlow(listOf(device))
    override val discoveredDevices: StateFlow<List<ConnectedDevice>> = _devices.asStateFlow()
    private val _adverts = MutableSharedFlow<ConnectedDevice>(extraBufferCapacity = 8)
    override fun advertisements(): Flow<ConnectedDevice> = _adverts.asSharedFlow()

    private val audioFlow = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
    private val batteryFlow = MutableSharedFlow<ByteArray>(replay = 1, extraBufferCapacity = 8)
    private val buttonFlow = MutableSharedFlow<ByteArray>(extraBufferCapacity = 16)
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

    override suspend fun connect(deviceId: String) = connect(deviceId, GattProfiles.Omi)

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
        error("FakeOmiTransport is strictly read-only; no writes allowed")
    }

    override fun notifications(): Flow<ByteArray> = emptyFlow()

    override fun notifications(char: GattChar): Flow<ByteArray> = when (char) {
        GattProfiles.OMI_AUDIO_DATA -> audioFlow.asSharedFlow()
        GattProfiles.OMI_BATTERY_LEVEL -> batteryFlow.asSharedFlow()
        GattProfiles.OMI_BUTTON -> buttonFlow.asSharedFlow()
        else -> emptyFlow()
    }

    override suspend fun readCharacteristic(char: GattChar): ByteArray? =
        if (char == GattProfiles.OMI_AUDIO_CODEC) byteArrayOf(codec.code.toByte()) else null

    /** Emits a fragmented Omi audio packet (2-byte LE packet number + 1-byte fragment index + payload). */
    fun emitAudioPacket(packetNum: Int, fragmentIndex: Int, payload: ByteArray) {
        val packet = ByteArray(3 + payload.size)
        packet[0] = (packetNum and 0xFF).toByte()
        packet[1] = ((packetNum ushr 8) and 0xFF).toByte()
        packet[2] = (fragmentIndex and 0xFF).toByte()
        payload.copyInto(packet, 3)
        audioFlow.tryEmit(packet)
    }

    fun emitButton(event: OmiButtonEvent) {
        buttonFlow.tryEmit(byteArrayOf(event.code.toByte()))
    }
}
