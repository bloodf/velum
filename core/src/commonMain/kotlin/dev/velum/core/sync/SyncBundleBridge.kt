package dev.velum.core.sync

import dev.velum.core.bundle.BundleContents
import dev.velum.core.bundle.BundleImporter
import dev.velum.core.bundle.SealedBundle
import dev.velum.core.bundle.SectionImporter
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Offline encrypted sync bundle export/import built on [SealedBundle] + [BundleContents] (#71).
 *
 * Supports sealing with either:
 * - a user-chosen passphrase (PBKDF2-HMAC-SHA256 600k + ChaCha20-Poly1305), or
 * - a paired-peer X25519 shared secret derived deterministically between the two paired devices.
 */
object SyncBundleBridge {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    const val SECTION_RECORDINGS = "sync.recordings"
    const val SECTION_TEMPLATES = "sync.templates"
    const val SECTION_VOICE_PROFILES = "sync.voice_profiles"
    const val SECTION_SETTINGS = "sync.settings"

    /**
     * Derives a deterministic high-entropy passphrase string from two paired peers' static X25519 keys.
     */
    @OptIn(ExperimentalEncodingApi::class)
    fun derivePairedPassphrase(localPrivateKey: ByteArray, peerPublicKey: ByteArray): String {
        val shared = X25519.sharedSecret(localPrivateKey, peerPublicKey)
        return try {
            val key = HkdfSha256.deriveKey(
                salt = "velum-offline-bundle-v1".encodeToByteArray(),
                ikm = shared,
                info = "paired-bundle-passphrase",
                length = 32,
            )
            try {
                Base64.encode(key)
            } finally {
                key.fill(0)
            }
        } finally {
            shared.fill(0)
        }
    }

    fun exportSealedBundle(
        engine: SyncEngine,
        passphrase: String,
        iterations: Int = SealedBundle.DEFAULT_ITERATIONS,
    ): ByteArray {
        val all = engine.exportAllEnvelopes()
        val sections = mapOf(
            SECTION_RECORDINGS to json.encodeToString(all.filter { it.entityType == SyncEngine.ENTITY_RECORDING }).encodeToByteArray(),
            SECTION_TEMPLATES to json.encodeToString(all.filter { it.entityType == SyncEngine.ENTITY_TEMPLATE }).encodeToByteArray(),
            SECTION_VOICE_PROFILES to json.encodeToString(all.filter { it.entityType == SyncEngine.ENTITY_VOICE_PROFILE }).encodeToByteArray(),
            SECTION_SETTINGS to json.encodeToString(all.filter { it.entityType == SyncEngine.ENTITY_SETTINGS }).encodeToByteArray(),
        )
        return SealedBundle.seal(passphrase, BundleContents(sections).encode(), iterations)
    }

    fun importSealedBundle(
        engine: SyncEngine,
        passphrase: String,
        sealed: ByteArray,
    ): SyncMergeReport {
        val staged = ArrayList<SyncEntityEnvelope>()
        fun sectionImporter() = SectionImporter { data ->
            val decoded = json.decodeFromString<List<SyncEntityEnvelope>>(data.decodeToString())
            return@SectionImporter {
                staged.addAll(decoded)
                Unit
            }
        }
        val importers = mapOf(
            SECTION_RECORDINGS to sectionImporter(),
            SECTION_TEMPLATES to sectionImporter(),
            SECTION_VOICE_PROFILES to sectionImporter(),
            SECTION_SETTINGS to sectionImporter(),
        )
        var report = SyncMergeReport(0, 0, 0)
        BundleImporter.import(
            passphrase = passphrase,
            sealed = sealed,
            importers = importers,
            atomically = { commit ->
                commit()
                report = engine.applyRemoteEnvelopes(staged)
            },
        )
        return report
    }
}
