package dev.velum.core.sync

import dev.velum.core.db.VelumDatabase
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class WireHlc(
    val wallMs: Long,
    val counter: Int,
    val node: String,
) {
    fun toHlc(): Hlc = Hlc(wallMs, counter, node)
    companion object {
        fun from(hlc: Hlc): WireHlc = WireHlc(hlc.wallMs, hlc.counter, hlc.node)
    }
}

@Serializable
data class WireSyncField(
    val value: String?,
    val hlc: WireHlc,
) {
    fun toSyncField(): SyncField = SyncField(value, hlc.toHlc())
    companion object {
        fun from(field: SyncField): WireSyncField = WireSyncField(field.value, WireHlc.from(field.hlc))
    }
}

@Serializable
data class SyncEntityEnvelope(
    val entityType: String,
    val entityId: String,
    val fields: Map<String, WireSyncField>,
) {
    fun toSyncRecord(): SyncRecord = SyncRecord(fields.mapValues { it.value.toSyncField() })
    fun maxHlc(): Hlc = fields.values.map { it.hlc.toHlc() }.maxOrNull() ?: Hlc(0L, 0, "")
}

@Serializable
data class SyncBatchPayload(
    val senderNodeId: String,
    val entities: List<SyncEntityEnvelope>,
    val audioOffers: List<ChunkedAudioProtocol.Message.Offer> = emptyList(),
)

data class SyncMergeReport(
    val appliedEntities: Int,
    val rejectedDriftEntities: Int,
    val audioBlobsTransferred: Int,
)

/**
 * Conflict-free per-field LWW sync engine backed by [HlcClock], [SyncRecord], and SQLDelight `sync_record_state` (#69).
 *
 * Syncs four entity types:
 * - [ENTITY_RECORDING]: title, transcript, summary_markdown, folder_id, status, trashed (tombstone), audio_sha256, duration_seconds, started_at, source
 * - [ENTITY_TEMPLATE]: user templates (name, category, description, body, trashed)
 * - [ENTITY_VOICE_PROFILE]: speaker profiles (display_name, embedding_b64, sample_count, trashed)
 * - [ENTITY_SETTINGS]: allowlisted non-secret settings ONLY (never API keys, webhook secrets, or device identity)
 */
@OptIn(ExperimentalEncodingApi::class)
class SyncEngine(
    private val db: VelumDatabase,
    private val clock: HlcClock,
    private val nowMs: () -> Long,
    private val audioStore: SyncAudioBlobStore? = null,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val q = db.velumQueries

    fun recordLocalMutation(
        entityType: String,
        entityId: String,
        updates: Map<String, String?>,
    ): SyncEntityEnvelope {
        require(entityType in ALLOWED_ENTITY_TYPES) { "Unsupported sync entity type: $entityType" }
        val filtered = if (entityType == ENTITY_SETTINGS) {
            updates.filterKeys { it in ALLOWED_SETTINGS_KEYS }
        } else {
            updates
        }
        var current = loadRecord(entityType, entityId) ?: SyncRecord()
        var latestHlc = clock.current()
        for ((k, v) in filtered) {
            latestHlc = clock.send()
            current = current.write(k, v, latestHlc)
        }
        saveRecord(entityType, entityId, current, latestHlc)
        return toEnvelope(entityType, entityId, current)
    }

    fun loadRecord(entityType: String, entityId: String): SyncRecord? {
        val row = q.selectSyncRecordState(entityType, entityId).executeAsOneOrNull() ?: return null
        val wireFields = json.decodeFromString<Map<String, WireSyncField>>(row.fields_json)
        return SyncRecord(wireFields.mapValues { it.value.toSyncField() })
    }

    fun exportAllEnvelopes(): List<SyncEntityEnvelope> =
        q.selectAllSyncRecordStates().executeAsList().map { row ->
            val fields = json.decodeFromString<Map<String, WireSyncField>>(row.fields_json)
            SyncEntityEnvelope(row.entity_type, row.entity_id, fields)
        }

    fun exportEnvelopesSince(sinceWallMs: Long, sinceCounter: Int): List<SyncEntityEnvelope> =
        q.selectSyncRecordsSince(sinceWallMs, sinceWallMs, sinceCounter.toLong()).executeAsList().map { row ->
            val fields = json.decodeFromString<Map<String, WireSyncField>>(row.fields_json)
            SyncEntityEnvelope(row.entity_type, row.entity_id, fields)
        }

    /**
     * Deterministically merges remote envelopes using [SyncRecord.mergeRemote] (rejects far-future HLC drift).
     * Commutative, associative, and idempotent.
     */
    fun applyRemoteEnvelopes(envelopes: List<SyncEntityEnvelope>): SyncMergeReport {
        var applied = 0
        var rejected = 0
        val currentNow = nowMs()
        db.transaction {
            for (env in envelopes) {
                if (env.entityType !in ALLOWED_ENTITY_TYPES) continue
                val incoming = if (env.entityType == ENTITY_SETTINGS) {
                    SyncRecord(env.fields.filterKeys { it in ALLOWED_SETTINGS_KEYS }.mapValues { it.value.toSyncField() })
                } else {
                    env.toSyncRecord()
                }
                val local = loadRecord(env.entityType, env.entityId) ?: SyncRecord()
                val merged = local.mergeRemote(incoming, currentNow)
                if (merged == null) {
                    rejected++
                    continue
                }
                for (field in incoming.fields.values) {
                    clock.receive(field.hlc)
                }
                val maxHlc = merged.fields.values.maxOfOrNull { it.hlc } ?: clock.current()
                saveRecord(env.entityType, env.entityId, merged, maxHlc)
                projectToDomainTables(env.entityType, env.entityId, merged)
                applied++
            }
        }
        return SyncMergeReport(appliedEntities = applied, rejectedDriftEntities = rejected, audioBlobsTransferred = 0)
    }

    /**
     * Runs a full bidirectional encrypted sync exchange (records + resumable chunked audio) over [channel].
     */
    suspend fun syncSession(
        channel: EncryptedSyncChannel,
        localNodeId: String,
        isInitiator: Boolean,
        audioOffers: List<ChunkedAudioProtocol.Message.Offer> = emptyList(),
    ): SyncMergeReport {
        val localBatch = SyncBatchPayload(
            senderNodeId = localNodeId,
            entities = exportAllEnvelopes(),
            audioOffers = audioOffers,
        )
        val remoteBatch: SyncBatchPayload
        if (isInitiator) {
            channel.send(json.encodeToString(localBatch).encodeToByteArray())
            val replyBytes = channel.receive() ?: throw SyncAuthException("Peer closed during batch sync")
            remoteBatch = json.decodeFromString(replyBytes.decodeToString())
        } else {
            val reqBytes = channel.receive() ?: throw SyncAuthException("Peer closed before sending sync batch")
            remoteBatch = json.decodeFromString(reqBytes.decodeToString())
            channel.send(json.encodeToString(localBatch).encodeToByteArray())
        }

        val mergeReport = applyRemoteEnvelopes(remoteBatch.entities)
        var blobsTransferred = 0

        // Exchange offered audio blobs (initiator pulls remote offers first, then responder pulls initiator offers)
        if (audioStore != null) {
            if (isInitiator) {
                blobsTransferred += pullOfferedAudio(channel, remoteBatch.audioOffers)
                serveAudioRequests(channel, audioOffers)
            } else {
                serveAudioRequests(channel, audioOffers)
                blobsTransferred += pullOfferedAudio(channel, remoteBatch.audioOffers)
            }
        }

        val hlc = clock.current()
        q.upsertSyncPeerCursor(
            peer_id = channel.remotePeer.peerId,
            last_hlc_wall_ms = hlc.wallMs,
            last_hlc_counter = hlc.counter.toLong(),
            last_hlc_node = hlc.node,
            last_sync_ms = nowMs(),
        )
        // Final encrypted barrier so neither peer closes the socket before the other finishes committing.
        val ack = "sync-ack".encodeToByteArray()
        if (isInitiator) {
            channel.send(ack)
            channel.receive()
        } else {
            channel.receive()
            channel.send(ack)
        }
        return mergeReport.copy(audioBlobsTransferred = blobsTransferred)
    }

    private suspend fun pullOfferedAudio(
        channel: EncryptedSyncChannel,
        offers: List<ChunkedAudioProtocol.Message.Offer>,
    ): Int {
        val store = audioStore ?: return 0
        var received = 0
        for (offer in offers) {
            if (!SHA256_HEX_REGEX.matches(offer.sha256Hex)) {
                throw SyncAuthException("Invalid audio offer sha256Hex")
            }
            if (offer.totalBytes <= 0 || offer.totalBytes > ChunkedAudioProtocol.MAX_AUDIO_BYTES) {
                channel.send(json.encodeToString<ChunkedAudioProtocol.Message>(
                    ChunkedAudioProtocol.Message.Have(offer.recordingId, offer.sha256Hex),
                ).encodeToByteArray())
                continue
            }
            if (store.hasBlob(offer.sha256Hex)) {
                channel.send(json.encodeToString<ChunkedAudioProtocol.Message>(
                    ChunkedAudioProtocol.Message.Have(offer.recordingId, offer.sha256Hex),
                ).encodeToByteArray())
                continue
            }
            val resumeOffset = store.partialOffset(offer.sha256Hex).coerceAtLeast(0L)
            channel.send(json.encodeToString<ChunkedAudioProtocol.Message>(
                ChunkedAudioProtocol.Message.Want(offer.recordingId, offer.sha256Hex, resumeOffset),
            ).encodeToByteArray())

            var expectedOffset = resumeOffset
            while (true) {
                val raw = channel.receive() ?: throw SyncAuthException("Peer closed during audio transfer")
                when (val msg = json.decodeFromString<ChunkedAudioProtocol.Message>(raw.decodeToString())) {
                    is ChunkedAudioProtocol.Message.Chunk -> {
                        if (msg.recordingId != offer.recordingId) {
                            throw SyncAuthException("Unexpected recordingId in audio chunk")
                        }
                        if (msg.offset != expectedOffset) {
                            throw SyncAuthException("Out-of-order audio chunk offset=${msg.offset} expected=$expectedOffset")
                        }
                        val bytes = Base64.decode(msg.dataBase64)
                        if (bytes.size > ChunkedAudioProtocol.CHUNK_SIZE_BYTES) {
                            throw SyncAuthException("Audio chunk exceeds max size (${bytes.size})")
                        }
                        if (expectedOffset + bytes.size.toLong() > offer.totalBytes) {
                            throw SyncAuthException("Audio chunks exceed declared totalBytes (${offer.totalBytes})")
                        }
                        store.appendPartial(offer.sha256Hex, msg.offset, bytes)
                        expectedOffset += bytes.size.toLong()
                    }
                    is ChunkedAudioProtocol.Message.Done -> {
                        if (store.commitPartial(offer.sha256Hex, offer.totalBytes)) {
                            received++
                        }
                        break
                    }
                    else -> break
                }
            }
        }
        return received
    }

    private suspend fun serveAudioRequests(
        channel: EncryptedSyncChannel,
        offers: List<ChunkedAudioProtocol.Message.Offer>,
    ) {
        val store = audioStore ?: return
        for (offer in offers) {
            val raw = channel.receive() ?: throw SyncAuthException("Peer closed waiting for audio decision")
            val msg = json.decodeFromString<ChunkedAudioProtocol.Message>(raw.decodeToString())
            if (msg is ChunkedAudioProtocol.Message.Want) {
                var offset = msg.fromOffset.coerceAtLeast(0L)
                while (offset < offer.totalBytes) {
                    val chunk = store.readChunk(offer.sha256Hex, offset, ChunkedAudioProtocol.CHUNK_SIZE_BYTES)
                    if (chunk == null || chunk.isEmpty()) break
                    channel.send(json.encodeToString<ChunkedAudioProtocol.Message>(
                        ChunkedAudioProtocol.Message.Chunk(offer.recordingId, offset, Base64.encode(chunk)),
                    ).encodeToByteArray())
                    offset += chunk.size
                }
                channel.send(json.encodeToString<ChunkedAudioProtocol.Message>(
                    ChunkedAudioProtocol.Message.Done(offer.recordingId, offer.sha256Hex, offer.totalBytes),
                ).encodeToByteArray())
            }
        }
    }

    private fun saveRecord(entityType: String, entityId: String, record: SyncRecord, hlc: Hlc) {
        val wire = record.fields.mapValues { WireSyncField.from(it.value) }
        q.upsertSyncRecordState(
            entity_type = entityType,
            entity_id = entityId,
            hlc_wall_ms = hlc.wallMs,
            hlc_counter = hlc.counter.toLong(),
            hlc_node = hlc.node,
            fields_json = json.encodeToString(wire),
        )
    }

    private fun toEnvelope(entityType: String, entityId: String, record: SyncRecord): SyncEntityEnvelope =
        SyncEntityEnvelope(entityType, entityId, record.fields.mapValues { WireSyncField.from(it.value) })

    private fun projectToDomainTables(entityType: String, entityId: String, record: SyncRecord) {
        if (entityType == ENTITY_RECORDING) {
            val existing = q.selectRecordingById(entityId).executeAsOneOrNull()
            val trashed = if (record.value("trashed") == "1") 1L else 0L
            val title = record.value("title") ?: existing?.title ?: "Synced Recording"
            val transcript = record.value("transcript") ?: existing?.transcript
            val summary = record.value("summary_markdown") ?: existing?.summary_markdown
            if (existing == null) {
                q.insertRecording(
                    id = entityId,
                    session_id = null,
                    folder_id = record.value("folder_id"),
                    title = title,
                    source = record.value("source") ?: "p2p_sync",
                    device_serial = null,
                    started_at = record.value("started_at")?.toLongOrNull() ?: (nowMs() / 1000L),
                    duration_seconds = record.value("duration_seconds")?.toLongOrNull() ?: 0L,
                    size_bytes = record.value("audio_size_bytes")?.toLongOrNull() ?: 0L,
                    local_path = null,
                    transcript = transcript,
                    summary_markdown = summary,
                    status = record.value("status") ?: "ready",
                    trashed = trashed,
                    created_at = nowMs() / 1000L,
                )
            } else {
                q.updateRecordingTitle(title, entityId)
                if (transcript != null) q.updateTranscript(transcript, entityId)
                if (summary != null) q.updateSummary(summary, entityId)
                if (trashed == 1L) q.trashRecording(entityId) else q.restoreRecording(entityId)
            }
        }
    }

    companion object {
        private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")
        const val ENTITY_RECORDING = "recording"
        const val ENTITY_TEMPLATE = "template"
        const val ENTITY_VOICE_PROFILE = "voice_profile"
        const val ENTITY_SETTINGS = "settings"

        val ALLOWED_ENTITY_TYPES = setOf(
            ENTITY_RECORDING,
            ENTITY_TEMPLATE,
            ENTITY_VOICE_PROFILE,
            ENTITY_SETTINGS,
        )

        /** Strictly non-secret preferences; API keys, webhook secrets, and device identity are NEVER synced. */
        val ALLOWED_SETTINGS_KEYS = setOf(
            "summary_language",
            "default_template_id",
            "glossary",
            "theme_mode",
        )
    }
}
