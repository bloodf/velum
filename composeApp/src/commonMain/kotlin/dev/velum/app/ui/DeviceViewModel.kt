package dev.velum.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.velum.app.i18n.DeviceUiCopy
import dev.velum.app.platform.DownloadNotifyKind
import dev.velum.app.platform.DownloadProgressNotifier
import dev.velum.app.platform.PartialTransfer
import dev.velum.app.platform.UnsupportedWifiFastTransferFactory
import dev.velum.app.platform.WifiFastTransferFactory
import dev.velum.app.platform.deleteAllPartialTransfers
import dev.velum.app.platform.deletePartialTransfer as defaultDeletePartialTransfer
import dev.velum.app.platform.openPartialTransfer as defaultOpenPartialTransfer
import dev.velum.app.platform.systemLanguageTag
import dev.velum.ble.BleConnectionState
import dev.velum.ble.BleTransport
import dev.velum.ble.client.CrcPolicy
import dev.velum.ble.client.CrcStatus
import dev.velum.ble.client.OmiBleSessionClient
import dev.velum.ble.client.PlaudDeviceClient
import dev.velum.ble.client.PocketBleSessionClient
import dev.velum.ble.client.ResumableSessionDownload
import dev.velum.ble.client.SoundcoreBleSessionClient
import dev.velum.ble.crypto.createFileDecryptor
import dev.velum.ble.crypto.createSessionCipher
import dev.velum.ble.gatt.GattProfiles
import dev.velum.ble.wifi.WifiFastTransferSession
import dev.velum.ble.wifi.WifiPayloadCipher
import dev.velum.ble.wifi.WifiTransferCoordinator
import dev.velum.ble.wifi.WifiTransferFailure
import dev.velum.ble.wifi.WifiTransferPreamble
import dev.velum.core.model.ConnectedDevice
import dev.velum.core.model.ProcessingWarning
import dev.velum.core.security.DeviceKeyImporter
import dev.velum.core.security.SecureStoreUnavailableException
import dev.velum.protocol.DeviceCapabilities
import dev.velum.protocol.DeviceCapabilityRegistry
import dev.velum.protocol.DeviceIdentityKeys
import dev.velum.protocol.PlaudFileCrypto
import dev.velum.protocol.SessionEntry
import dev.velum.recorder.RecorderDriverRegistry
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class DeviceSessionUi(
    val batteryPercent: Int? = null,
    val sessions: List<SessionEntry> = emptyList(),
    val statusMessage: String? = null,
    val protocolVersion: Int? = null,
    val modelDisplayName: String? = null,
    val wifiFastPath: Boolean = false,
    val capabilities: DeviceCapabilities? = null,
    val recorderDriverId: String? = null,
    val downloadingSessionId: Long? = null,
    val downloadProgress: Float? = null,
    val lastDownloadedRecordingId: String? = null,
    /** CRC result of the last download's final transfer; null until one completes. A resumed save can report a kept mismatch in its status message instead. */
    val lastDownloadCrc: CrcStatus? = null,
    /** Device sessions already in the library (#113); their action re-downloads into the same row. */
    val librarySessionIds: Set<Long> = emptySet(),
    /** True for community-tested non-Plaud drivers (Omi/Friend, Pocket, Soundcore Work). */
    val communityTested: Boolean = false,
    /** True when the connected recorder supports live BLE audio streaming capture. */
    val supportsLiveCapture: Boolean = false,
    val liveCapturing: Boolean = false,
    val liveCapturedBytes: Long = 0L,
    val lastButtonEvent: String? = null,
)

/** Real device serial for the #113 dedup key, or null (dedup off) when none is known. */
internal fun dedupDeviceSerial(keySerial: String?, advertisedSerial: String?): String? =
    keySerial?.takeIf { it.isNotBlank() } ?: advertisedSerial?.takeIf { it.isNotBlank() }

/** A complete partial that cannot be read back this many times in a row is discarded and downloaded again (#212). */
internal const val MAX_READ_FAILURES = 3

data class DownloadedSessionAudio(
    val sessionId: Long,
    val deviceSerial: String?,
    val startedAtEpochSeconds: Long,
    /** A [dev.velum.core.model.ProcessingWarning] code stored on the recording, or null. Before the lambda so callers can pass it trailing. */
    val processingWarning: String? = null,
    /**
     * Streams decrypted audio into the sink in bounded chunks (never the whole file at
     * once) and returns the total byte count. Throws on decrypt failure or cancellation.
     */
    val writeDecryptedAudio: (sink: (ByteArray) -> Unit) -> Long,
)

/** How the downloads ended for "Wipe all data". */
enum class DownloadWipeResult { Clean, PartialsLeft, StillRunning, Incomplete }

class DeviceViewModel(
    private val ble: BleTransport,
    private val keyImporter: DeviceKeyImporter? = null,
    private val preferWifiFastPath: () -> Boolean = { true },
    private val persistDownloadedSession: suspend (DownloadedSessionAudio) -> String = {
        error("persistDownloadedSession not configured")
    },
    private val localeTag: () -> String = { systemLanguageTag() },
    private val librarySessionIds: suspend (sessionIds: List<Long>, deviceSerial: String?) -> Set<Long> = { _, _ -> emptySet() },
    private val openPartialTransfer: (sessionId: Long, deviceSerial: String?) -> PartialTransfer? = ::defaultOpenPartialTransfer,
    private val deletePartialTransfers: () -> Unit = ::deleteAllPartialTransfers,
    private val deletePartialTransfer: (sessionId: Long, deviceSerial: String?) -> Boolean = ::defaultDeletePartialTransfer,
    private val wipeJoinTimeout: Duration = 15.seconds,
    private val wifiTransferFactory: WifiFastTransferFactory = UnsupportedWifiFastTransferFactory,
    private val wifiTimeout: Duration = 45.seconds,
) : ViewModel() {
    val connectionState: StateFlow<BleConnectionState> =
        ble.connectionState.stateIn(viewModelScope, SharingStarted.Eagerly, BleConnectionState.Idle)

    val devices: StateFlow<List<ConnectedDevice>> =
        ble.discoveredDevices.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _sessionUi = MutableStateFlow(DeviceSessionUi())
    val sessionUi: StateFlow<DeviceSessionUi> = _sessionUi.asStateFlow()

    private var client: PlaudDeviceClient? = null
    private var omiClient: OmiBleSessionClient? = null
    private var pocketClient: PocketBleSessionClient? = null
    private var soundcoreClient: SoundcoreBleSessionClient? = null
    private var communityObserverJob: Job? = null
    internal val liveClient: PlaudDeviceClient? get() = client
    private var connectedSerial: String? = null
    private var connectedDeviceName: String? = null
    private var connectedCapabilities: DeviceCapabilities? = null

    /** Set when a download attempt discarded its partial after repeated read errors; picks the failure text. */
    private var discardedUnreadablePartial = false
    private var connectedDeviceId: String? = null
    private var downloadJob: Job? = null
    /** The session of every unfinished download, from the tap on, including one waiting for an older one to unwind. */
    private val unfinishedDownloads = MutableStateFlow<Map<Job, Long>>(emptyMap())
    // Parent of every unfinished download: a cancelled one can still be unwinding after a newer one replaced downloadJob.
    private val downloads = SupervisorJob(viewModelScope.coroutineContext[Job])
    private val downloadMutex = Mutex()
    private val wipes = MutableStateFlow(0)

    init {
        viewModelScope.launch {
            connectionState.collect { state ->
                when (state) {
                    is BleConnectionState.Connected,
                    is BleConnectionState.Connecting,
                    -> Unit
                    BleConnectionState.Idle,
                    BleConnectionState.Scanning,
                    is BleConnectionState.Failed,
                    -> closeClient()
                }
            }
        }
    }

    fun startScan() {
        // A scan publishes Scanning, which closes the live client below, and competes with the transfer for the radio.
        // Any download job still alive counts, including one that was cancelled and is unwinding (cancelDownload clears
        // the shown id at once, the job can take a while to finish). The button is disabled too; this covers any caller.
        if (downloads.children.any() || downloadJob?.isActive == true && _sessionUi.value.downloadingSessionId != null) return
        viewModelScope.launch { ble.startScan() }
    }

    fun stopScan() {
        viewModelScope.launch { ble.stopScan() }
    }

    fun connect(deviceId: String) {
        // The link and its client belong to the running download; a second connect would replace them mid-transfer.
        // Same condition as downloadSession: a queued job that has not started yet owns nothing.
        if (downloadJob?.isActive == true && _sessionUi.value.downloadingSessionId != null) return
        viewModelScope.launch {
            // A cancelled download may still be unwinding (a BLE write can ignore cancellation) and a queued one may
            // start right behind it; both use the client, so connect only after them, with the same bound as a wipe.
            val settled = withTimeoutOrNull(wipeJoinTimeout) {
                awaitDownloads()
                true
            }
            if (settled == null) {
                _sessionUi.value = _sessionUi.value.copy(statusMessage = DeviceUiCopy.connectBusy(localeTag()))
                return@launch
            }
            try {
                connectedDeviceId = deviceId
                val discovered = devices.value.firstOrNull { it.id == deviceId }
                val matchedDriverId = RecorderDriverRegistry.matchAdvertisement(
                    name = discovered?.name,
                    manufacturerPayload = null,
                )?.driver?.id
                when (matchedDriverId) {
                    "omi" -> ble.connect(deviceId, GattProfiles.Omi)
                    "pocket" -> ble.connect(deviceId, GattProfiles.Pocket)
                    "soundcore" -> ble.connect(deviceId, GattProfiles.Soundcore)
                    else -> ble.connect(deviceId)
                }
                runProtocolIfKeysPresent()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecureStoreUnavailableException) {
                _sessionUi.value = DeviceSessionUi(statusMessage = DeviceUiCopy.secureStorageUnavailable(localeTag()))
            }
        }
    }

    fun disconnect() {
        viewModelScope.launch {
            cancelDownload()
            // Bounded like a wipe: a BLE write that ignores cancellation must not keep the link open forever.
            withTimeoutOrNull(wipeJoinTimeout) { awaitDownloads() }
            closeClient()
            connectedSerial = null // an explicit disconnect forgets the device; a link drop does not
            connectedDeviceName = null
            connectedCapabilities = null
            _sessionUi.value = DeviceSessionUi()
            ble.disconnect()
        }
    }

    internal suspend fun awaitDownloads() {
        downloads.children.toList().forEach { it.join() }
    }

    /**
     * Stops every download of [sessionId], and no other, because its recording is being deleted for good and the
     * download would add it back when it ends (#407).
     * ponytail: matches on session id alone, which is the session's start time; two devices sharing one only costs a
     * cancelled download. Compare the serial too if that ever matters.
     */
    fun cancelDownloadOf(sessionId: Long) {
        val jobs = unfinishedDownloads.value.filterValues { it == sessionId }.keys
        jobs.forEach { it.cancel() }
        if (_sessionUi.value.downloadingSessionId == sessionId) {
            DownloadProgressNotifier.dismiss(DownloadNotifyKind.DeviceSession)
            DownloadProgressNotifier.setCancelHandler(DownloadNotifyKind.DeviceSession, null)
        }
        showDownloadCancelled { it == sessionId }
    }

    /**
     * Removes [sessionId]'s partial, because the audio can be recovered from it, so a later Re-download starts from zero.
     * False when it is still there. A download still unwinding keeps writing to the removed file, and what it leaves
     * behind is ignored on the next open.
     */
    fun deletePartialOf(sessionId: Long, deviceSerial: String?): Boolean = deletePartialTransfer(sessionId, deviceSerial)

    fun cancelDownload() {
        downloads.cancelChildren()
        DownloadProgressNotifier.dismiss(DownloadNotifyKind.DeviceSession)
        DownloadProgressNotifier.setCancelHandler(DownloadNotifyKind.DeviceSession, null)
        showDownloadCancelled { true }
    }

    private fun showDownloadCancelled(matches: (Long) -> Boolean) {
        val message = DeviceUiCopy.downloadCancelled(localeTag())
        _sessionUi.update { ui ->
            val session = ui.downloadingSessionId
            if (session == null || !matches(session)) ui else ui.copy(downloadingSessionId = null, downloadProgress = null, statusMessage = message)
        }
    }

    /**
     * For "Wipe all data": stops any download first, so it can't write or save anything afterwards. The wait
     * is bounded because a BLE write may ignore cancellation, in which case that download can still save.
     */
    suspend fun wipePartialDownloads(): DownloadWipeResult {
        cancelDownload()
        val stopped = withTimeoutOrNull(wipeJoinTimeout) { awaitDownloads() } != null
        val deleted = try {
            withContext(Dispatchers.IO) { deletePartialTransfers() }
            true
        } catch (_: Exception) {
            false
        }
        return when {
            !stopped -> DownloadWipeResult.StillRunning
            !deleted -> DownloadWipeResult.PartialsLeft
            else -> DownloadWipeResult.Clean
        }
    }

    /** No download can start during [block], so one can't read the keys or save while a wipe is removing them. */
    suspend fun <T> holdingDownloads(block: suspend () -> T): T {
        wipes.update { it + 1 }
        try {
            return block()
        } finally {
            wipes.update { it - 1 }
        }
    }

    fun downloadSession(sessionId: Long) {
        if (wipes.value > 0) return
        if (downloadJob?.isActive == true && _sessionUi.value.downloadingSessionId != null) return
        val previous = downloadJob
        // Started only once registered, so a delete can't miss it.
        val started = viewModelScope.launch(downloads, start = CoroutineStart.LAZY) {
            previous?.join()
            try {
                downloadMutex.withLock {
                    runDownloadSession(sessionId)
                }
            } catch (_: SecureStoreUnavailableException) {
                _sessionUi.value = _sessionUi.value.copy(
                    downloadingSessionId = null,
                    downloadProgress = null,
                    statusMessage = DeviceUiCopy.secureStorageUnavailable(localeTag()),
                )
            } finally {
                DownloadProgressNotifier.dismiss(DownloadNotifyKind.DeviceSession)
                DownloadProgressNotifier.setCancelHandler(DownloadNotifyKind.DeviceSession, null)
            }
        }
        downloadJob = started
        unfinishedDownloads.update { it + (started to sessionId) }
        started.invokeOnCompletion {
            unfinishedDownloads.update { it - started }
            if (downloadJob === started) downloadJob = null
        }
        started.start()
    }

    private suspend fun runDownloadSession(sessionId: Long) {
        discardedUnreadablePartial = false
        val locale = localeTag()
        val entry = _sessionUi.value.sessions.firstOrNull { it.sessionId == sessionId }
        if (entry == null) {
            _sessionUi.value = _sessionUi.value.copy(statusMessage = DeviceUiCopy.sessionNotFound(locale))
            return
        }
        val sc = soundcoreClient
        if (_sessionUi.value.recorderDriverId == "soundcore" && sc != null) {
            _sessionUi.value = _sessionUi.value.copy(
                downloadingSessionId = sessionId,
                downloadProgress = 0f,
                statusMessage = DeviceUiCopy.downloadingSession(locale, sessionId),
                lastDownloadedRecordingId = null,
            )
            try {
                val bytes = withContext(Dispatchers.IO) {
                    sc.downloadFile(
                        sessionId = sessionId,
                        expectedBytes = entry.sizeBytes.coerceAtLeast(1L),
                        onProgress = { received ->
                            val pct = (received.toDouble() / entry.sizeBytes.coerceAtLeast(1L).toDouble()).toFloat().coerceIn(0f, 0.99f)
                            _sessionUi.value = _sessionUi.value.copy(downloadProgress = pct)
                        },
                    )
                }
                val recordingId = persistDownloadedSession(
                    DownloadedSessionAudio(
                        sessionId = sessionId,
                        deviceSerial = connectedDeviceId,
                        startedAtEpochSeconds = sessionId.coerceAtLeast(0L),
                        writeDecryptedAudio = { sink ->
                            sink(bytes)
                            bytes.size.toLong()
                        },
                    ),
                )
                _sessionUi.value = _sessionUi.value.copy(
                    downloadingSessionId = null,
                    downloadProgress = null,
                    lastDownloadedRecordingId = recordingId,
                    statusMessage = DeviceUiCopy.downloadedSession(localeTag(), sessionId),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _sessionUi.value = _sessionUi.value.copy(
                    downloadingSessionId = null,
                    downloadProgress = null,
                    statusMessage = DeviceUiCopy.downloadFailed(localeTag()),
                )
            }
            return
        }
        // No client is fine while the link is up (an earlier attempt closed it): the download reconnects.
        val c = client
        if (c == null && connectionState.value !is BleConnectionState.Connected) {
            _sessionUi.value = _sessionUi.value.copy(statusMessage = DeviceUiCopy.notConnected(locale))
            return
        }
        // A job queued before the wipe began reaches this point during it.
        if (wipes.value > 0) return
        val keys = keyImporter?.loadKeys()
        if (keys == null) {
            _sessionUi.value = _sessionUi.value.copy(statusMessage = DeviceUiCopy.importKeysToDownload(locale))
            return
        }
        val totalBytes = entry.sizeBytes.coerceAtLeast(1L)
        _sessionUi.value = _sessionUi.value.copy(
            downloadingSessionId = sessionId,
            downloadProgress = 0f,
            statusMessage = DeviceUiCopy.downloadingSession(locale, sessionId),
            lastDownloadedRecordingId = null,
            lastDownloadCrc = null,
        )
        val serial = dedupDeviceSerial(keys.serialNumber, connectedSerial)
        try {
            // Inside the try: if the notifier throws, the shown download id is cleared by the handlers below.
            DownloadProgressNotifier.ensureChannel()
            DownloadProgressNotifier.setCancelHandler(DownloadNotifyKind.DeviceSession) { cancelDownload() }
            DownloadProgressNotifier.show(
                kind = DownloadNotifyKind.DeviceSession,
                title = DeviceUiCopy.downloadNotificationTitle(locale),
                body = DeviceUiCopy.downloadingSession(locale, sessionId),
                progress = 0f,
                cancelLabel = DeviceUiCopy.cancel(locale),
            )
            val outcome = withContext(Dispatchers.IO) {
                assembleDecryptAndPersist(
                    initialClient = c,
                    keys = keys,
                    sessionId = sessionId,
                    sizeBytes = entry.sizeBytes,
                    totalBytes = totalBytes,
                    deviceSerial = serial,
                    startedAtEpochSeconds = sessionId.coerceAtLeast(0L),
                )
            }
            adoptClient(outcome.client)
            connectedSerial = connectedSerial ?: serial
            // The recording is saved: a failed refresh must not report the download as failed.
            val sessions = try { outcome.client?.listSessions()?.entries } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
                ?: _sessionUi.value.sessions
            val inLibrary = loadLibrarySessionIds(sessions.map { it.sessionId }, serial)
            _sessionUi.value = _sessionUi.value.copy(
                sessions = sessions,
                librarySessionIds = inLibrary,
                downloadingSessionId = null,
                downloadProgress = null,
                lastDownloadedRecordingId = outcome.recordingId,
                lastDownloadCrc = outcome.crc,
                statusMessage = if (outcome.crcMismatch) {
                    DeviceUiCopy.downloadedSessionCrcMismatch(localeTag(), sessionId)
                } else {
                    DeviceUiCopy.downloadedSession(localeTag(), sessionId)
                },
            )
        } catch (e: CancellationException) {
            _sessionUi.value = _sessionUi.value.copy(
                downloadingSessionId = null,
                downloadProgress = null,
                statusMessage = DeviceUiCopy.downloadCancelled(localeTag()),
            )
            throw e
        } catch (_: Exception) {
            _sessionUi.value = _sessionUi.value.copy(
                downloadingSessionId = null,
                downloadProgress = null,
                statusMessage = if (discardedUnreadablePartial) {
                    DeviceUiCopy.savedDownloadUnreadable(localeTag())
                } else {
                    DeviceUiCopy.downloadFailed(localeTag())
                },
            )
        }
    }

    private suspend fun assembleDecryptAndPersist(
        initialClient: PlaudDeviceClient?,
        keys: DeviceIdentityKeys,
        sessionId: Long,
        sizeBytes: Long,
        totalBytes: Long,
        deviceSerial: String?,
        startedAtEpochSeconds: Long,
    ): DownloadOutcome {
        fun onProgress(received: Long) {
            val progress = (received.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 0.99f)
            _sessionUi.value = _sessionUi.value.copy(downloadProgress = progress)
            DownloadProgressNotifier.update(DownloadNotifyKind.DeviceSession, progress)
        }
        val job = currentCoroutineContext()[Job]
        val decryptor = createFileDecryptor()
        var saveFailed = false
        var readFailed = false
        var undecryptable = false
        var crcMismatch = false // set from the partial's mark, then from this attempt's result
        val deviceId = connectedDeviceId
        fun persist(size: Long, readAt: (Long, Int) -> ByteArray) = DownloadedSessionAudio(
            sessionId = sessionId,
            deviceSerial = deviceSerial,
            startedAtEpochSeconds = startedAtEpochSeconds,
            processingWarning = if (crcMismatch) ProcessingWarning.DEVICE_CRC_MISMATCH else null,
            writeDecryptedAudio = { sink ->
                try {
                    val checkedRead = { position: Long, length: Int ->
                        try {
                            readAt(position, length)
                        } catch (e: Exception) {
                            readFailed = true
                            throw e
                        }
                    }
                    PlaudFileCrypto.decryptStream(size, checkedRead, keys.privateKeyPem, decryptor) {
                        job?.ensureActive()
                        try {
                            sink(it)
                        } catch (e: Exception) {
                            saveFailed = true
                            throw e
                        }
                    }
                } catch (e: Exception) {
                    if (!saveFailed && !readFailed && e !is CancellationException) undecryptable = true
                    throw e
                }
            },
        )
        val partial = openPartialTransfer(sessionId, deviceSerial)
        // A mismatch seen on an earlier attempt that then failed to save is remembered with the partial.
        crcMismatch = partial?.crcMismatch() == true
        // Try SoftAP Wi-Fi fast path on fresh downloads when supported and preferred; fall back to BLE on any failure (#8, #96).
        val caps = connectedCapabilities
        val canTryWifi = initialClient != null &&
            preferWifiFastPath() &&
            wifiTransferFactory.isSupported &&
            caps != null &&
            DeviceCapabilityRegistry.supportsWifiFastPath(caps) &&
            sizeBytes > 0L &&
            (partial == null || partial.length() == 0L)
        if (canTryWifi) {
            val wifiBytes = tryDownloadViaWifi(
                client = initialClient,
                keys = keys,
                capabilities = caps,
                sizeBytes = sizeBytes,
                onProgress = ::onProgress,
            )
            if (wifiBytes != null) {
                val recordingId = persistDownloadedSession(
                    persist(wifiBytes.size.toLong()) { position, length ->
                        wifiBytes.copyOfRange(position.toInt(), position.toInt() + length)
                    },
                )
                partial?.delete()
                return DownloadOutcome(recordingId, initialClient, crcMismatch = false, crc = CrcStatus.NotProvided)
            }
        }
        if (partial == null) {
            val c = initialClient ?: throw IllegalStateException("Not connected")
            val encrypted = c.downloadSession(sessionId, sizeBytes, ::onProgress)
            val recordingId = persistDownloadedSession(
                persist(encrypted.size.toLong()) { position, length ->
                    encrypted.copyOfRange(position.toInt(), position.toInt() + length)
                },
            )
            return DownloadOutcome(recordingId, c, crcMismatch = false, crc = CrcStatus.NotProvided)
        }
        // A transfer failure or cancellation keeps the partial for the next attempt.
        client = null // the download owns it now: it may close it and reconnect
        var finished = initialClient
        val result = try {
            ResumableSessionDownload(
                connect = { reconnect(keys, deviceId) },
                crcPolicy = CrcPolicy.ReportOnly,
                initialClient = initialClient,
                onSuccess = { finished = it },
            ).download(sessionId, sizeBytes, partial, ::onProgress)
        } catch (e: Throwable) {
            partial.close()
            // The download owned the client; a cancel before its first attempt leaves it open otherwise.
            finished?.close()
            throw e
        }
        // Verified clears an old mark; NotProvided (nothing was transferred this time) keeps it.
        when (result.crc) {
            // The in-memory verdict is set first: a failure to write the mark only costs the retry-after-failed-save case.
            is CrcStatus.Mismatch -> { crcMismatch = true; runCatching { partial.setCrcMismatch(true) } }
            is CrcStatus.Verified -> { crcMismatch = false; runCatching { partial.setCrcMismatch(false) } }
            else -> Unit
        }
        val recordingId = try {
            persistDownloadedSession(persist(partial.length()) { position, length -> partial.read(position, length) })
        } catch (e: Throwable) {
            adoptClient(finished)
            // Only bytes that can't be decrypted are useless. A read error, full disk or database error can be retried,
            // but a read error that repeats would make every Re-download fail the same way until the 7-day sweep.
            when {
                undecryptable -> partial.delete()
                readFailed -> {
                    val failures = runCatching { partial.readFailures() }.getOrDefault(0) + 1
                    if (failures >= MAX_READ_FAILURES) {
                        partial.delete()
                        discardedUnreadablePartial = true
                    } else {
                        runCatching { partial.setReadFailures(failures) }
                        partial.close()
                    }
                }
                else -> {
                    // The partial read back fine this time (the failure was a save, database or cancel), so any
                    // earlier read errors were not permanent.
                    runCatching { partial.setReadFailures(0) }
                    partial.close()
                }
            }
            throw e
        }
        partial.delete()
        return DownloadOutcome(recordingId, finished, crcMismatch, result.crc)
    }

    private suspend fun tryDownloadViaWifi(
        client: PlaudDeviceClient,
        keys: DeviceIdentityKeys,
        capabilities: DeviceCapabilities,
        sizeBytes: Long,
        onProgress: (Long) -> Unit,
    ): ByteArray? {
        val frameCipher = client.createWifiFrameCipher(WifiPayloadCipher.ChaCha20Poly1305) ?: return null
        val handle = wifiTransferFactory.create(frameCipher)
        val ssid = connectedDeviceName?.takeIf { it.isNotBlank() } ?: "PLAUD"
        val password = keys.bindToken.ifBlank { "12345678" }
        val preamble = WifiTransferPreamble.defaultToken(keys.bindToken.ifBlank { "local" })
        val coordinator = WifiTransferCoordinator(
            sessionFactory = { handle.session },
            bleDownload = { ByteArray(0) },
            wifiTimeout = wifiTimeout,
            capabilities = capabilities,
        )
        val outcome = coordinator.transferOrFallback(
            ssid = ssid,
            password = password,
            ssidIsPattern = connectedDeviceName.isNullOrBlank(),
            port = handle.port,
            preamble = preamble,
            bindHost = handle.bindHost(),
            assemble = { session -> assembleWifiSession(session, sizeBytes, onProgress) },
        )
        return (outcome as? WifiTransferCoordinator.Outcome.Wifi)?.bytes
    }

    private suspend fun assembleWifiSession(
        session: WifiFastTransferSession,
        expectedBytes: Long,
        onProgress: (Long) -> Unit,
    ): ByteArray {
        val target = expectedBytes.toInt()
        val assembled = ByteArray(target)
        var offset = 0
        session.incomingEncryptedFrames()
            .transformWhile<ByteArray, Unit> { sealed ->
                val plain = session.openIncoming(sealed)
                    ?: throw WifiTransferFailure("wifi_frame_rejected")
                val copyLen = minOf(plain.size, target - offset)
                if (copyLen > 0) {
                    plain.copyInto(assembled, destinationOffset = offset, startIndex = 0, endIndex = copyLen)
                    offset += copyLen
                    onProgress(offset.toLong())
                }
                offset < target
            }
            .collect { }
        if (offset < target) {
            throw WifiTransferFailure("wifi_incomplete")
        }
        return assembled
    }

    private class DownloadOutcome(val recordingId: String, val client: PlaudDeviceClient?, val crcMismatch: Boolean, val crc: CrcStatus)

    /** New link and client for a resume attempt; [ResumableSessionDownload] unlocks it. */
    private suspend fun reconnect(keys: DeviceIdentityKeys, deviceId: String?): PlaudDeviceClient {
        checkNotNull(deviceId) { "No device to reconnect to" }
        ble.disconnect()
        ble.connect(deviceId)
        // It outlives the download's withContext block, so it must not collect in that scope.
        return PlaudDeviceClient(ble, createSessionCipher(), keys, notificationScope = viewModelScope)
    }

    private fun showUnlockFailed() {
        _sessionUi.value = DeviceSessionUi(
            recorderDriverId = "plaud",
            statusMessage = DeviceUiCopy.unlockFailed(localeTag()),
        )
    }

    /** Library marking is best-effort: a lookup failure must not break the session list. */
    private suspend fun loadLibrarySessionIds(ids: List<Long>, serial: String?): Set<Long> =
        try {
            librarySessionIds(ids, serial)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptySet()
        }

    fun startLiveCapture() {
        if (_sessionUi.value.liveCapturing) return
        val locale = localeTag()
        val omi = omiClient
        val pocket = pocketClient
        if (omi != null) {
            omi.startCapture()
            _sessionUi.update {
                it.copy(
                    liveCapturing = true,
                    liveCapturedBytes = 0L,
                    statusMessage = DeviceUiCopy.liveCapturingStatus(locale, 0L),
                )
            }
            return
        }
        if (pocket != null) {
            viewModelScope.launch {
                try {
                    pocket.startAudioCapture()
                    _sessionUi.update {
                        it.copy(
                            liveCapturing = true,
                            liveCapturedBytes = 0L,
                            statusMessage = DeviceUiCopy.liveCapturingStatus(locale, 0L),
                        )
                    }
                } catch (_: Exception) {
                    _sessionUi.update { it.copy(statusMessage = DeviceUiCopy.downloadFailed(localeTag())) }
                }
            }
        }
    }

    fun stopLiveCapture() {
        if (!_sessionUi.value.liveCapturing) return
        val omi = omiClient
        val pocket = pocketClient
        viewModelScope.launch {
            try {
                val rawBytes: ByteArray = when {
                    omi != null -> wrapPcm16MonoWav(omi.stopCapture(), omi.codec.sampleRateHz)
                    pocket != null -> pocket.stopAudioCapture()
                    else -> ByteArray(0)
                }
                if (rawBytes.isNotEmpty()) {
                    val nowSec = dev.velum.ai.pipeline.epochMsNow() / 1000L
                    val recordingId = persistDownloadedSession(
                        DownloadedSessionAudio(
                            sessionId = nowSec,
                            deviceSerial = connectedDeviceId,
                            startedAtEpochSeconds = nowSec,
                            writeDecryptedAudio = { sink ->
                                sink(rawBytes)
                                rawBytes.size.toLong()
                            },
                        ),
                    )
                    _sessionUi.update {
                        it.copy(
                            liveCapturing = false,
                            liveCapturedBytes = rawBytes.size.toLong(),
                            lastDownloadedRecordingId = recordingId,
                            statusMessage = DeviceUiCopy.liveCaptureSaved(localeTag()),
                        )
                    }
                } else {
                    _sessionUi.update { it.copy(liveCapturing = false) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _sessionUi.update {
                    it.copy(
                        liveCapturing = false,
                        statusMessage = DeviceUiCopy.downloadFailed(localeTag()),
                    )
                }
            }
        }
    }

    private fun wrapPcm16MonoWav(pcm: ByteArray, sampleRateHz: Int): ByteArray {
        val out = ByteArray(44 + pcm.size)
        fun putAscii(off: Int, s: String) { for (i in s.indices) out[off + i] = s[i].code.toByte() }
        fun putIntLe(off: Int, v: Int) {
            out[off] = (v and 0xFF).toByte()
            out[off + 1] = ((v ushr 8) and 0xFF).toByte()
            out[off + 2] = ((v ushr 16) and 0xFF).toByte()
            out[off + 3] = ((v ushr 24) and 0xFF).toByte()
        }
        fun putShortLe(off: Int, v: Int) {
            out[off] = (v and 0xFF).toByte()
            out[off + 1] = ((v ushr 8) and 0xFF).toByte()
        }
        putAscii(0, "RIFF")
        putIntLe(4, 36 + pcm.size)
        putAscii(8, "WAVE")
        putAscii(12, "fmt ")
        putIntLe(16, 16)
        putShortLe(20, 1)
        putShortLe(22, 1)
        putIntLe(24, sampleRateHz)
        putIntLe(28, sampleRateHz * 2)
        putShortLe(32, 2)
        putShortLe(34, 16)
        putAscii(36, "data")
        putIntLe(40, pcm.size)
        pcm.copyInto(out, 44)
        return out
    }

    private fun closeClient() {
        communityObserverJob?.cancel()
        communityObserverJob = null
        omiClient?.close()
        omiClient = null
        pocketClient?.close()
        pocketClient = null
        soundcoreClient?.close()
        soundcoreClient = null
        client?.close()
        client = null
    }

    /** Takes [next] as the live client, closing the one it replaces so a link is never left open and unreferenced. */
    private fun adoptClient(next: PlaudDeviceClient?) {
        if (client !== next) client?.close()
        client = next
    }

    private suspend fun runProtocolIfKeysPresent() {
        val locale = localeTag()
        val connected = (ble.connectionState.value as? BleConnectionState.Connected)?.device
        connectedSerial = connected?.serial // never the BLE name: it is not a stable device identity (#113)
        val scanMatch = RecorderDriverRegistry.matchAdvertisement(
            name = connected?.name,
            manufacturerPayload = null,
        )
        val driverId = scanMatch?.driver?.id
        if (driverId != null && driverId != "plaud") {
            connectCommunityDriver(driverId, scanMatch.capabilities.productLabel)
            return
        }
        val importer = keyImporter ?: run {
            _sessionUi.value = DeviceSessionUi(
                recorderDriverId = "plaud",
                statusMessage = DeviceUiCopy.connectedImportKeys(locale),
            )
            return
        }
        if (!importer.hasKeys()) {
            _sessionUi.value = DeviceSessionUi(
                recorderDriverId = "plaud",
                statusMessage = DeviceUiCopy.connectedImportKeys(locale),
            )
            return
        }
        val keys = importer.loadKeys() ?: run {
            _sessionUi.value = DeviceSessionUi(
                recorderDriverId = "plaud",
                statusMessage = DeviceUiCopy.connectedKeysIncomplete(locale),
            )
            return
        }
        _sessionUi.value = DeviceSessionUi(
            statusMessage = DeviceUiCopy.unlocking(locale),
            recorderDriverId = "plaud",
        )
        try {
            val capsBase = DeviceCapabilityRegistry.detect(
                productCode = connected?.modelCode,
                advertisedName = connected?.name,
            )
            val c = PlaudDeviceClient(ble, createSessionCipher(), keys)
            adoptClient(c)
            c.unlock()
            val hs = c.handshake()
            val caps = capsBase.withHandshake(hs)
            val sessions = c.listSessions()
            val battery = c.readBattery()
            val wifiCapable = DeviceCapabilityRegistry.supportsWifiFastPath(caps)
            val wifiEnabled = preferWifiFastPath() && wifiCapable && wifiTransferFactory.isSupported
            connectedCapabilities = caps
            connectedDeviceName = connected?.name
            val inLibrary = loadLibrarySessionIds(sessions.entries.map { it.sessionId }, dedupDeviceSerial(keys.serialNumber, connectedSerial))
            _sessionUi.value = DeviceSessionUi(
                batteryPercent = battery.percent,
                sessions = sessions.entries,
                librarySessionIds = inLibrary,
                protocolVersion = hs.protocolVersion,
                modelDisplayName = caps.displayName,
                wifiFastPath = wifiEnabled,
                capabilities = caps,
                recorderDriverId = "plaud",
                statusMessage = DeviceUiCopy.readyStatus(
                    localeTag = localeTag(),
                    displayName = caps.displayName,
                    protocolVersion = hs.protocolVersion,
                    wifiPreferred = wifiEnabled,
                    wifiCapable = wifiCapable,
                ),
            )
        } catch (cancelled: CancellationException) {
            // A hung link's timeout must not leave the screen on "unlocking".
            if (cancelled !is TimeoutCancellationException) throw cancelled
            currentCoroutineContext().ensureActive()
            showUnlockFailed()
        } catch (_: Exception) {
            showUnlockFailed()
        }
    }

    private suspend fun connectCommunityDriver(driverId: String, productLabel: String) {
        val locale = localeTag()
        closeClient()
        when (driverId) {
            "omi" -> {
                val omi = OmiBleSessionClient(ble, scope = viewModelScope)
                omiClient = omi
                omi.initialize()
                _sessionUi.value = DeviceSessionUi(
                    batteryPercent = omi.batteryPercent.value,
                    modelDisplayName = productLabel,
                    recorderDriverId = "omi",
                    communityTested = true,
                    supportsLiveCapture = true,
                    statusMessage = DeviceUiCopy.communityReady(locale, productLabel),
                )
                communityObserverJob = viewModelScope.launch {
                    launch { omi.batteryPercent.collect { b -> if (b != null) _sessionUi.update { it.copy(batteryPercent = b) } } }
                    launch { omi.capturedBytes.collect { n -> if (_sessionUi.value.liveCapturing) _sessionUi.update { it.copy(liveCapturedBytes = n) } } }
                    launch { omi.lastButtonEvent.collect { ev -> if (ev != null) _sessionUi.update { it.copy(lastButtonEvent = ev.name) } } }
                }
            }
            "pocket" -> {
                val pocket = PocketBleSessionClient(ble, scope = viewModelScope)
                pocketClient = pocket
                pocket.startObserving()
                _sessionUi.value = DeviceSessionUi(
                    batteryPercent = pocket.batteryPercent.value,
                    modelDisplayName = productLabel,
                    recorderDriverId = "pocket",
                    communityTested = true,
                    supportsLiveCapture = true,
                    statusMessage = DeviceUiCopy.communityReady(locale, productLabel),
                )
                communityObserverJob = viewModelScope.launch {
                    launch { pocket.batteryPercent.collect { b -> if (b != null) _sessionUi.update { it.copy(batteryPercent = b) } } }
                    launch { pocket.capturedBytes.collect { n -> if (_sessionUi.value.liveCapturing) _sessionUi.update { it.copy(liveCapturedBytes = n) } } }
                }
            }
            "soundcore" -> {
                val sc = SoundcoreBleSessionClient(ble, scope = viewModelScope)
                soundcoreClient = sc
                sc.startObserving()
                val battery = sc.readBattery()
                val files = sc.listFiles()
                val sessions = files.map { f ->
                    SessionEntry(
                        sessionId = f.sessionId,
                        sizeBytes = f.sizeBytes,
                    )
                }
                _sessionUi.value = DeviceSessionUi(
                    batteryPercent = battery,
                    sessions = sessions,
                    modelDisplayName = productLabel,
                    recorderDriverId = "soundcore",
                    communityTested = true,
                    supportsLiveCapture = false,
                    statusMessage = DeviceUiCopy.communityReady(locale, productLabel),
                )
                communityObserverJob = viewModelScope.launch {
                    sc.batteryPercent.collect { b -> if (b != null) _sessionUi.update { it.copy(batteryPercent = b) } }
                }
            }
            else -> {
                _sessionUi.value = DeviceSessionUi(
                    modelDisplayName = productLabel,
                    recorderDriverId = driverId,
                    statusMessage = DeviceUiCopy.unsupportedRecorder(locale),
                )
            }
        }
    }
}
