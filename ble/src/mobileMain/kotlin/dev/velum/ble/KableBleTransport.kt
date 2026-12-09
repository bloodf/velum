package dev.velum.ble

import com.juul.kable.Advertisement
import com.juul.kable.Peripheral
import com.juul.kable.Scanner
import com.juul.kable.State
import com.juul.kable.WriteType
import com.juul.kable.characteristicOf
import dev.velum.ble.gatt.GattChar
import dev.velum.ble.gatt.GattProfile
import dev.velum.ble.gatt.GattProfiles
import dev.velum.ble.gatt.GattWrite
import dev.velum.ble.gatt.requireSameLink
import dev.velum.ble.gatt.requireTransportAllowed
import dev.velum.core.model.ConnectedDevice
import dev.velum.protocol.PlaudAdvertisement
import dev.velum.protocol.PlaudUuids
import dev.velum.recorder.RecorderDriverRegistry
import dev.velum.recorder.omi.OmiUuids
import dev.velum.recorder.pocket.PocketUuids
import dev.velum.recorder.soundcore.SoundcoreUuids
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Kable-backed BLE transport for Android and iOS.
 * Desktop uses [StubBleTransport] until a SimpleBLE (or similar) binding exists.
 */
@OptIn(ExperimentalUuidApi::class, ExperimentalAtomicApi::class)
class KableBleTransport : BleTransport {
    override val isAvailable: Boolean = true

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow<BleConnectionState>(BleConnectionState.Idle)
    override val connectionState: StateFlow<BleConnectionState> = _state.asStateFlow()

    private val _devices = MutableStateFlow<List<ConnectedDevice>>(emptyList())
    override val discoveredDevices: StateFlow<List<ConnectedDevice>> = _devices.asStateFlow()

    private val advertisementFlow = MutableSharedFlow<ConnectedDevice>(extraBufferCapacity = 64)
    private val notifyFlow = MutableSharedFlow<ByteArray>(extraBufferCapacity = 128)

    private var scanJob: Job? = null
    private var peripheral: Peripheral? = null
    private var notifyJob: Job? = null
    private var disconnectWatchJob: Job? = null
    private val seen = mutableMapOf<String, Advertisement>()

    private val writeCharacteristic = characteristicOf(
        service = Uuid.parse(PlaudUuids.SERVICE),
        characteristic = Uuid.parse(PlaudUuids.WRITE),
    )
    private val notifyCharacteristic = characteristicOf(
        service = Uuid.parse(PlaudUuids.SERVICE),
        characteristic = Uuid.parse(PlaudUuids.NOTIFY),
    )

    private var activeProfile: GattProfile = GattProfiles.Plaud
    private val profileNotifyFlows = mutableMapOf<GattChar, MutableSharedFlow<ByteArray>>()
    private val profileNotifyJobs = mutableListOf<Job>()

    private val scanner = Scanner {
        filters {
            match {
                services = listOf(Uuid.parse(PlaudUuids.SERVICE))
            }
            match {
                manufacturerData = listOf(
                    com.juul.kable.Filter.ManufacturerData(
                        id = PlaudUuids.MANUFACTURER_ID,
                        data = null,
                        dataMask = null,
                    ),
                )
            }
            match {
                services = listOf(Uuid.parse(OmiUuids.SERVICE))
            }
            match {
                services = listOf(Uuid.parse(PocketUuids.AUDIO_SERVICE))
            }
            match {
                services = listOf(Uuid.parse(SoundcoreUuids.SERVICE))
            }
        }
    }

    // Atomic: the connect path and the disconnect watcher can both bump it, and two bumps must not collapse into one.
    private val generation = AtomicLong(0L)
    override val linkGeneration: Long get() = generation.load()

    override fun advertisements(): Flow<ConnectedDevice> = advertisementFlow.asSharedFlow()

    override suspend fun startScan() {
        stopScan()
        _state.value = BleConnectionState.Scanning
        _devices.value = emptyList()
        seen.clear()
        scanJob = scope.launch {
            try {
                scanner.advertisements.collect { adv ->
                    // The scanner also matches on company id alone; drop those whose payload is not Plaud.
                    val device = adv.toConnectedDevice() ?: return@collect
                    seen[device.id] = adv
                    _devices.update { current ->
                        val without = current.filterNot { it.id == device.id }
                        (without + device).sortedByDescending { it.rssi ?: Int.MIN_VALUE }
                    }
                    advertisementFlow.emit(device)
                }
            } catch (t: Throwable) {
                _state.value = BleConnectionState.Failed(t.message ?: t.toString())
            }
        }
    }

    override suspend fun stopScan() {
        scanJob?.cancelAndJoin()
        scanJob = null
        if (_state.value is BleConnectionState.Scanning) {
            _state.value = BleConnectionState.Idle
        }
    }

    override suspend fun connect(deviceId: String) = connect(deviceId, GattProfiles.Plaud)

    override suspend fun connect(deviceId: String, profile: GattProfile) {
        require(profile in SUPPORTED_PROFILES) { "No driver path for profile '${profile.id}' on this transport" }
        val adv = seen[deviceId]
            ?: run {
                _state.value = BleConnectionState.Failed("Unknown device $deviceId — scan first")
                return
            }
        // Validate before opening a peripheral so a bad advert never leaks a connection or notify job.
        val device = adv.toConnectedDevice() ?: run {
            _state.value = BleConnectionState.Failed("Device $deviceId is not a supported recorder")
            return
        }
        stopScan()
        _state.value = BleConnectionState.Connecting(deviceId)
        try {
            peripheral?.close()
            cancelNotifyJobs()
            val p = Peripheral(adv)
            // Bumped before the peripheral is visible: a write for the old link can never meet the new peripheral.
            generation.incrementAndFetch()
            peripheral = p
            activeProfile = profile
            p.connect()
            if (profile == GattProfiles.Plaud) {
                notifyJob = scope.launch {
                    p.observe(notifyCharacteristic).collect { notifyFlow.emit(it) }
                }
            } else {
                for (char in profile.notify) {
                    val target = characteristicOf(
                        service = Uuid.parse(char.service),
                        characteristic = Uuid.parse(char.characteristic),
                    )
                    val flow = profileNotifyFlows.getOrPut(char) {
                        MutableSharedFlow(extraBufferCapacity = 64)
                    }
                    profileNotifyJobs += scope.launch {
                        runCatching { p.observe(target).collect { flow.emit(it) } }
                    }
                }
            }
            _state.value = BleConnectionState.Connected(device)
            disconnectWatchJob?.cancel()
            disconnectWatchJob = scope.launch {
                p.state
                    .filter { it is State.Disconnected }
                    .collect {
                        // Only for the link this watcher belongs to: a late event from an old watcher must not tear
                        // down, or publish Idle over, a newer link.
                        if (peripheral === p) {
                            cancelNotifyJobs()
                            runCatching { p.close() }
                            peripheral = null
                            generation.incrementAndFetch()
                            _state.value = BleConnectionState.Idle
                        }
                    }
            }
        } catch (t: Throwable) {
            generation.incrementAndFetch()
            _state.value = BleConnectionState.Failed(t.message ?: t.toString())
        }
    }

    private fun cancelNotifyJobs() {
        notifyJob?.cancel()
        notifyJob = null
        profileNotifyJobs.forEach { it.cancel() }
        profileNotifyJobs.clear()
    }

    override suspend fun disconnect() {
        disconnectWatchJob?.cancelAndJoin()
        disconnectWatchJob = null
        cancelNotifyJobs()
        runCatching { peripheral?.disconnect() }
        peripheral?.close()
        peripheral = null
        generation.incrementAndFetch()
        _state.value = BleConnectionState.Idle
    }

    override suspend fun writeRaw(write: GattWrite) {
        val p = peripheral ?: error("Not connected")
        require(write.char in activeProfile.writes) { "Unsupported write characteristic ${write.char} for profile ${activeProfile.id}" }
        requireTransportAllowed(write)
        // The write goes to the peripheral read above, which belongs to one link, so a later change cannot send it to a newer one.
        requireSameLink(write.linkGeneration, generation.load())
        val type = if (write.withoutResponse) WriteType.WithoutResponse else WriteType.WithResponse
        val target = if (write.char == GattProfiles.PLAUD_WRITE) {
            writeCharacteristic
        } else {
            characteristicOf(
                service = Uuid.parse(write.char.service),
                characteristic = Uuid.parse(write.char.characteristic),
            )
        }
        p.write(target, write.bytes, type)
    }

    override fun notifications(): Flow<ByteArray> = notifyFlow.asSharedFlow()

    override fun notifications(char: GattChar): Flow<ByteArray> =
        if (char == GattProfiles.PLAUD_NOTIFY) {
            notifyFlow.asSharedFlow()
        } else {
            profileNotifyFlows.getOrPut(char) { MutableSharedFlow(extraBufferCapacity = 64) }.asSharedFlow()
        }

    override suspend fun readCharacteristic(char: GattChar): ByteArray? {
        val p = peripheral ?: return null
        val target = characteristicOf(
            service = Uuid.parse(char.service),
            characteristic = Uuid.parse(char.characteristic),
        )
        return runCatching { p.read(target) }.getOrNull()
    }

    /** Matches Plaud (strict 0x005D / 1910 check) or any registered community-tested recorder driver. */
    private fun Advertisement.toConnectedDevice(): ConnectedDevice? {
        val mfg = manufacturerData(PlaudUuids.MANUFACTURER_ID)
        val parsed = mfg?.let { PlaudAdvertisement.parse(PlaudUuids.MANUFACTURER_ID, it) }
        val hasPlaudService = uuids.contains(Uuid.parse(PlaudUuids.SERVICE))
        val advName = name ?: peripheralName
        if (PlaudAdvertisement.shouldList(hasPlaudService, mfg, advName)) {
            return ConnectedDevice(
                id = identifier.toString(),
                name = advName,
                serial = parsed?.serial,
                modelCode = parsed?.modelCode,
                protocolVersion = parsed?.protocolVersion,
                rssi = rssi,
            )
        }
        val serviceStrings = uuids.map { it.toString() }
        val match = RecorderDriverRegistry.matchAdvertisement(
            name = advName,
            serviceUuids = serviceStrings,
        ) ?: return null
        if (match.driver.id == "plaud") return null
        return ConnectedDevice(
            id = identifier.toString(),
            name = advName ?: match.capabilities.productLabel,
            serial = null,
            modelCode = null,
            protocolVersion = null,
            rssi = rssi,
        )
    }

    private companion object {
        val SUPPORTED_PROFILES = setOf(
            GattProfiles.Plaud,
            GattProfiles.Omi,
            GattProfiles.Pocket,
            GattProfiles.Soundcore,
        )
    }
}

actual fun createBleTransport(): BleTransport = KableBleTransport()
