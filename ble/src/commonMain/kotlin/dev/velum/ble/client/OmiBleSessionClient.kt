package dev.velum.ble.client

import dev.velum.ble.BleTransport
import dev.velum.ble.gatt.GattProfiles
import dev.velum.recorder.omi.OmiAudioSession
import dev.velum.recorder.omi.OmiBattery
import dev.velum.recorder.omi.OmiButtonEvent
import dev.velum.recorder.omi.OmiCodec
import dev.velum.recorder.omi.OmiMuLawDecoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch

/**
 * Read-only BLE session client for Omi / Friend / DIY ESP32-XIAO Friend firmware (#15, #16).
 *
 * Uses [GattProfiles.Omi] exclusively (zero GATT writes). Captures live fragmented audio frames
 * into 16-bit mono PCM (or raw Opus frames via [opusFrameDecoder] when supplied).
 */
class OmiBleSessionClient(
    private val transport: BleTransport,
    private val opusFrameDecoder: ((ByteArray) -> ByteArray)? = null,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val clientScope = CoroutineScope(SupervisorJob(scope.coroutineContext[Job]) + Dispatchers.Default)
    private var captureJob: Job? = null
    private var batteryJob: Job? = null
    private var buttonJob: Job? = null
    private var session: OmiAudioSession? = null
    private val capturedChunks = mutableListOf<ByteArray>()

    private val _batteryPercent = MutableStateFlow<Int?>(null)
    val batteryPercent: StateFlow<Int?> = _batteryPercent.asStateFlow()

    private val _lastButtonEvent = MutableStateFlow<OmiButtonEvent?>(null)
    val lastButtonEvent: StateFlow<OmiButtonEvent?> = _lastButtonEvent.asStateFlow()

    private val _capturedBytes = MutableStateFlow(0L)
    val capturedBytes: StateFlow<Long> = _capturedBytes.asStateFlow()

    var codec: OmiCodec = OmiCodec.Opus16
        private set

    val syncLosses: Long get() = session?.syncLosses ?: 0L

    suspend fun initialize(): OmiCodec {
        val raw = transport.readCharacteristic(GattProfiles.OMI_AUDIO_CODEC)
        codec = raw?.firstOrNull()?.let { OmiCodec.fromByte(it.toInt() and 0xFF) } ?: OmiCodec.Opus16
        batteryJob?.cancel()
        batteryJob = clientScope.launch {
            transport.notifications(GattProfiles.OMI_BATTERY_LEVEL)
                .mapNotNull { OmiBattery.parse(it) }
                .collect { _batteryPercent.value = it }
        }
        buttonJob?.cancel()
        buttonJob = clientScope.launch {
            transport.notifications(GattProfiles.OMI_BUTTON)
                .mapNotNull { OmiButtonEvent.parse(it) }
                .collect { _lastButtonEvent.value = it }
        }
        return codec
    }

    fun startCapture(onPcmChunk: ((ByteArray) -> Unit)? = null) {
        captureJob?.cancel()
        capturedChunks.clear()
        _capturedBytes.value = 0L
        val activeSession = OmiAudioSession(codec)
        session = activeSession
        captureJob = clientScope.launch {
            transport.notifications(GattProfiles.OMI_AUDIO_DATA).collect { packet ->
                val frame = activeSession.accept(packet) ?: return@collect
                appendDecodedFrame(frame, onPcmChunk)
            }
        }
    }

    fun stopCapture(): ByteArray {
        captureJob?.cancel()
        captureJob = null
        session?.finish()?.let { appendDecodedFrame(it, null) }
        val total = capturedChunks.sumOf { it.size }
        val result = ByteArray(total)
        var offset = 0
        for (chunk in capturedChunks) {
            chunk.copyInto(result, destinationOffset = offset)
            offset += chunk.size
        }
        capturedChunks.clear()
        return result
    }

    private fun appendDecodedFrame(frame: ByteArray, onPcmChunk: ((ByteArray) -> Unit)?) {
        val decoded = when (codec) {
            OmiCodec.Pcm16, OmiCodec.Pcm8 -> frame
            OmiCodec.MuLaw16, OmiCodec.MuLaw8 -> OmiMuLawDecoder.decodeToPcm16Le(frame)
            OmiCodec.Opus16 -> opusFrameDecoder?.invoke(frame) ?: frame
        }
        if (decoded.isNotEmpty()) {
            capturedChunks += decoded
            _capturedBytes.value += decoded.size.toLong()
            onPcmChunk?.invoke(decoded)
        }
    }

    fun close() {
        captureJob?.cancel()
        batteryJob?.cancel()
        buttonJob?.cancel()
        clientScope.cancel()
    }
}
