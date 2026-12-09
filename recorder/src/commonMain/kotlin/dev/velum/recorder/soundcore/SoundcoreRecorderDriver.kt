package dev.velum.recorder.soundcore

import dev.velum.recorder.RecorderAudioCodec
import dev.velum.recorder.RecorderCapabilities
import dev.velum.recorder.RecorderDriver
import dev.velum.recorder.RecorderProtocol

/**
 * Soundcore Work (Anker D3200) recorder driver (#432).
 * Clean-room implementation from documented MIT protocol facts; community-tested / hardware-unverified.
 */
object SoundcoreRecorderDriver : RecorderDriver {
    override val id: String = "soundcore"
    override val displayName: String = "Soundcore Work (D3200)"
    override val protocolLicenseNote: String = "Clean-room from MIT community clients (recording-bean-web / soundcore-pull)"

    override val protocol: RecorderProtocol = object : RecorderProtocol {
        override fun describe(): String =
            "Soundcore Work BLE service ${SoundcoreUuids.SERVICE}; read-only file list + Ogg/Opus sync (deny-by-default write guard)"
    }

    override fun matchesAdvertisement(
        name: String?,
        serviceUuids: List<String>,
        manufacturerId: Int?,
        manufacturerPayload: ByteArray?,
    ): Boolean {
        val normalized = serviceUuids.map { it.lowercase().replace("-", "") }
        val svc = SoundcoreUuids.SERVICE.lowercase().replace("-", "")
        if (normalized.any { it == svc || it.contains("0000fe35") }) return true
        val n = name?.lowercase().orEmpty()
        return n.contains("soundcore work") || n.contains("d3200")
    }

    override fun capabilitiesForAdvertisement(
        name: String?,
        manufacturerPayload: ByteArray?,
    ): RecorderCapabilities = RecorderCapabilities(
        driverId = id,
        productLabel = name?.takeIf { it.isNotBlank() } ?: "Soundcore Work (D3200)",
        supportsFileListDownload = true,
        supportsLiveAudioStream = false,
        supportsWifiFastPath = false,
        audioCodecs = setOf(RecorderAudioCodec.OggOpusInContainer),
        needsImportedIdentityKeys = false,
        notes = "Community-tested (unverified on hardware). Strict deny-by-default write guard forbids delete, unbind, factory wipe, and OTA.",
    )
}
