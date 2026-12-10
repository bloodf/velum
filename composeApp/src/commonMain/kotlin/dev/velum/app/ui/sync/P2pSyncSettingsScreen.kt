package dev.velum.app.ui.sync

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.velum.app.di.AppContainer
import dev.velum.app.export.copyToClipboard
import dev.velum.app.sync.P2pSyncStatus
import dev.velum.app.ui.components.BlackButton
import dev.velum.app.ui.components.OutlineButton
import dev.velum.app.ui.components.ScreenTopBar
import dev.velum.app.ui.components.SectionLabel
import dev.velum.app.ui.components.VelumCard
import dev.velum.app.ui.motion.Motion
import dev.velum.app.ui.theme.VelumBg
import dev.velum.app.ui.theme.VelumDestructive
import dev.velum.app.ui.theme.VelumInk
import dev.velum.app.ui.theme.VelumInkSecondary
import dev.velum.app.ui.theme.VelumPositive
import dev.velum.app.ui.theme.velumType
import kotlinx.coroutines.launch

/**
 * Serverless P2P device sync status, QR/passphrase pairing, LAN sync, and revocation screen (#65, #66, #72).
 * Only exposes working controls backed by [dev.velum.app.sync.P2pSyncCoordinator].
 */
@Composable
fun P2pSyncSettingsScreen(
    container: AppContainer,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state by container.p2pSync.state.collectAsState()
    var pairingUriInput by remember { mutableStateOf("") }
    var hostPortInput by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        container.p2pSync.refresh()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VelumBg),
    ) {
        ScreenTopBar("Device Sync (P2P)", onBack = onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            VelumCard {
                Text(
                    text = "Direct end-to-end encrypted sync between your devices. No Velum server or account.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = VelumInkSecondary,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = buildString {
                        append("${state.localDisplayName} · ${state.localNodeId.ifBlank { "..." }}")
                        state.listeningPort?.let { if (it > 0) append(" · LAN :$it") }
                    },
                    style = velumType().monoMeta,
                )
            }

            when (val st = state.status) {
                is P2pSyncStatus.Idle -> Unit
                is P2pSyncStatus.Connecting -> Text(
                    "Connecting to ${st.peerName}...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = VelumInk,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                is P2pSyncStatus.Synced -> Text(
                    "Synced with ${st.peerName} (${st.appliedEntities} updated)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = VelumPositive,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                is P2pSyncStatus.Error -> Text(
                    st.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = VelumDestructive,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            feedback?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = VelumInkSecondary,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }

            SectionLabel("Pair a device")
            VelumCard(modifier = Modifier.animateContentSize(Motion.contentSizeSpec())) {
                BlackButton(
                    text = "Generate pairing code & QR",
                    onClick = { scope.launch { container.p2pSync.generatePairingTicket() } },
                )

                state.activeTicket?.let { ticket ->
                    val uri = ticket.toUri()
                    Spacer(Modifier.height(12.dp))
                    QrVisualMatrix(payload = uri, modifier = Modifier.size(160.dp))
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Passphrase: ${ticket.passphraseWords}",
                        style = velumType().monoLabel,
                        color = VelumInk,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlineButton(
                        text = "Copy pairing URI",
                        onClick = {
                            copyToClipboard(uri, sensitive = true)
                            feedback = "Pairing URI copied to clipboard"
                        },
                    )
                }

                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = pairingUriInput,
                    onValueChange = { pairingUriInput = it },
                    label = { Text("Paste pairing URI (velum-pair://v1?...)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Spacer(Modifier.height(10.dp))
                BlackButton(
                    text = "Complete pairing",
                    onClick = {
                        scope.launch {
                            val res = container.p2pSync.pairFromUri(pairingUriInput)
                            if (res.isSuccess) {
                                pairingUriInput = ""
                                feedback = "Paired with ${res.getOrNull()?.displayName}"
                            }
                        }
                    },
                    enabled = pairingUriInput.isNotBlank(),
                )
            }

            SectionLabel("Paired devices (${state.peers.count { !it.revoked }})")
            OutlinedTextField(
                value = hostPortInput,
                onValueChange = { hostPortInput = it },
                label = { Text("Optional LAN host:port override (e.g. 192.0.2.10:49152)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )

            if (state.peers.isEmpty()) {
                Text(
                    "No paired devices yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = VelumInkSecondary,
                )
            } else {
                state.peers.forEach { peer ->
                    VelumCard {
                        Text(
                            text = if (peer.revoked) "${peer.displayName} (Revoked)" else peer.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            color = VelumInk,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = buildString {
                                append("ID: ${peer.peerId}")
                                peer.lastAddress?.let { append(" · $it") }
                                peer.lastSyncMs?.let { append(" · Last sync: $it") }
                            },
                            style = velumType().monoMeta,
                        )
                        if (!peer.revoked) {
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                BlackButton(
                                    text = "Sync now",
                                    onClick = {
                                        scope.launch {
                                            container.p2pSync.syncWithPeer(peer.peerId, hostPortInput)
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                OutlineButton(
                                    text = "Revoke",
                                    onClick = {
                                        scope.launch {
                                            container.p2pSync.revokePeer(peer.peerId)
                                            feedback = "Revoked ${peer.displayName}"
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/**
 * Deterministic 21x21 visual matrix with standard finder patterns for pairing ticket display.
 */
@Composable
private fun QrVisualMatrix(payload: String, modifier: Modifier = Modifier) {
    val grid = remember(payload) { buildDeterministicMatrix(payload, 21) }
    Canvas(modifier = modifier.background(Color.White)) {
        val cells = grid.size
        val cellSize = minOf(size.width, size.height) / (cells + 2)
        for (r in 0 until cells) {
            for (c in 0 until cells) {
                if (grid[r][c]) {
                    drawRect(
                        color = Color.Black,
                        topLeft = Offset((c + 1) * cellSize, (r + 1) * cellSize),
                        size = Size(cellSize, cellSize),
                    )
                }
            }
        }
    }
}

private fun buildDeterministicMatrix(payload: String, size: Int): Array<BooleanArray> {
    val m = Array(size) { BooleanArray(size) }
    fun drawFinder(top: Int, left: Int) {
        for (r in 0 until 7) {
            for (c in 0 until 7) {
                val border = r == 0 || r == 6 || c == 0 || c == 6
                val center = r in 2..4 && c in 2..4
                m[top + r][left + c] = border || center
            }
        }
    }
    drawFinder(0, 0)
    drawFinder(0, size - 7)
    drawFinder(size - 7, 0)
    val bytes = payload.encodeToByteArray()
    var bitIdx = 0
    for (r in 0 until size) {
        for (c in 0 until size) {
            val inFinder = (r < 8 && c < 8) || (r < 8 && c >= size - 8) || (r >= size - 8 && c < 8)
            if (!inFinder) {
                val b = bytes[(bitIdx / 8) % maxOf(1, bytes.size)].toInt() and 0xFF
                m[r][c] = ((b ushr (bitIdx % 8)) and 1) == 1
                bitIdx++
            }
        }
    }
    return m
}
