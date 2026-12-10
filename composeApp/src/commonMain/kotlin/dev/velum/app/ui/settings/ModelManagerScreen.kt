package dev.velum.app.ui.settings

import dev.velum.ai.local.LocalModelErrors
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.velum.ai.local.LocalModelKind
import dev.velum.ai.local.LocalModelState
import dev.velum.ai.local.LocalModelStatus
import dev.velum.app.di.AppContainer
import dev.velum.app.i18n.DeviceUiCopy
import dev.velum.app.i18n.LocalStrings
import dev.velum.app.i18n.ModelCatalogUi
import dev.velum.app.i18n.Strings
import dev.velum.app.platform.DownloadNotifyKind
import dev.velum.app.platform.DownloadProgressNotifier
import dev.velum.app.platform.LocalLlmFitPolicy
import dev.velum.app.platform.readDeviceCapacity
import dev.velum.app.ui.components.BlackButton
import dev.velum.app.ui.components.OutlineButton
import dev.velum.app.ui.components.ScreenTopBar
import dev.velum.app.ui.components.VelumCard
import dev.velum.app.ui.motion.Motion
import dev.velum.app.ui.motion.PulsingStatusDot
import dev.velum.app.ui.theme.VelumAccentSubtle
import dev.velum.app.ui.theme.VelumBg
import dev.velum.app.ui.theme.VelumBlack
import dev.velum.app.ui.theme.VelumDivider
import dev.velum.app.ui.theme.VelumInk
import dev.velum.app.ui.theme.VelumInkSecondary
import dev.velum.app.ui.theme.VelumOnBlack
import dev.velum.app.ui.theme.VelumPositive
import dev.velum.app.ui.theme.VelumShapes
import dev.velum.app.ui.theme.VelumSurface
import dev.velum.app.ui.theme.velumType
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/**
 * A download outlives Model manager: when one fails while the user is elsewhere, say so with a way back.
 * [currentRoute] is read when the failure happens; Model manager itself already shows its rows.
 */
@Composable
fun ModelFailureNotifier(
    states: kotlinx.coroutines.flow.Flow<List<LocalModelState>>,
    snackbar: androidx.compose.material3.SnackbarHostState,
    currentRoute: () -> String?,
    onOpenModelManager: () -> Unit,
) {
    val latestStrings by androidx.compose.runtime.rememberUpdatedState(LocalStrings.current)
    LaunchedEffect(states) {
        var before: Map<String, LocalModelStatus>? = null
        states.collect { list ->
            val previous = before
            before = list.associate { it.spec.id to it.status }
            if (previous == null) return@collect
            for (failed in dev.velum.ai.local.newlyFailed(previous, list)) {
                if (currentRoute() == dev.velum.app.navigation.Routes.MODEL_MANAGER) continue // the row shows it
                launch {
                    val result = snackbar.showSnackbar(
                        message = modelFailureNotice(failed, latestStrings),
                        actionLabel = latestStrings.modelManager,
                        withDismissAction = true,
                    )
                    if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) onOpenModelManager()
                }
            }
        }
    }
}

/** Lives at the app level: a download outlives the Model manager screen, so its notification must too. */
@Composable
fun ModelDownloadNotification(container: AppContainer) {
    val strings = LocalStrings.current
    val states by container.localModelManager.states.collectAsState()
    val downloading = states.firstOrNull { it.status == LocalModelStatus.Downloading }
    LaunchedEffect(downloading?.spec?.id, downloading?.progress) {
        val active = downloading
        if (active == null) {
            DownloadProgressNotifier.dismiss(DownloadNotifyKind.LocalModel)
            DownloadProgressNotifier.setCancelHandler(DownloadNotifyKind.LocalModel, null)
            return@LaunchedEffect
        }
        DownloadProgressNotifier.ensureChannel()
        DownloadProgressNotifier.setCancelHandler(DownloadNotifyKind.LocalModel) {
            container.localModelManager.cancelDownload(active.spec.id)
        }
        val title = DeviceUiCopy.modelDownloadNotificationTitle(
            strings.localeTag,
            active.spec.displayName,
        )
        val percent = (active.progress * 100).toInt().coerceIn(0, 99)
        DownloadProgressNotifier.show(
            kind = DownloadNotifyKind.LocalModel,
            title = title,
            body = "$percent%",
            progress = active.progress,
            cancelLabel = strings.cancel,
        )
    }
    DisposableEffect(Unit) {
        onDispose {
            DownloadProgressNotifier.dismiss(DownloadNotifyKind.LocalModel)
            DownloadProgressNotifier.setCancelHandler(DownloadNotifyKind.LocalModel, null)
        }
    }
}

@Composable
fun ModelManagerScreen(
    container: AppContainer,
    onBack: () -> Unit,
) {
    val strings = LocalStrings.current
    val states by container.localModelManager.states.collectAsState()
    val queued by container.localModelManager.queuedIds.collectAsState(initial = emptySet())
    val scope = rememberCoroutineScope()
    var pendingDeleteId by remember { mutableStateOf<String?>(null) }
    val capacity = remember { readDeviceCapacity() }
    val recommendedLlmId = remember(states, capacity) {
        LocalLlmFitPolicy.recommendedLlmId(states.map { it.spec }, capacity)
    }
    val sortedStates = remember(states, recommendedLlmId) {
        states.sortedWith(
            compareBy<LocalModelState>(
                { if (it.status == LocalModelStatus.Ready) 0 else 1 },
                { if (it.spec.id == recommendedLlmId) 0 else 1 },
                { it.spec.kind.ordinal },
            ),
        )
    }

    Column(Modifier.fillMaxSize().background(VelumBg)) {
        ScreenTopBar(strings.modelManager, onBack = onBack)
        Text(
            strings.modelManagerHint,
            color = VelumInkSecondary,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (capacity.totalRamBytes > 0L) {
                item(key = "hardware-fit-banner") {
                    val ramText = "${((capacity.totalRamGb * 10).toInt() / 10.0)} GB RAM"
                    val storageText = "${((capacity.freeStorageGb * 10).toInt() / 10.0)} GB free"
                    val recName = states.firstOrNull { it.spec.id == recommendedLlmId }?.spec?.displayName
                    VelumCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            Text(
                                "On-device hardware",
                                style = MaterialTheme.typography.titleMedium,
                                color = VelumInk,
                            )
                            Text(
                                "$ramText · $storageText",
                                style = velumType().monoMeta,
                                color = VelumPositive,
                            )
                        }
                        if (recName != null) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Recommended for this device: $recName",
                                style = MaterialTheme.typography.bodySmall,
                                color = VelumInkSecondary,
                            )
                        }
                    }
                }
            }
            items(sortedStates, key = { it.spec.id }) { state ->
                ModelCard(
                    state = state,
                    queued = state.spec.id in queued,
                    recommended = state.spec.id == recommendedLlmId,
                    onDownload = { container.localModelManager.startDownloads(listOf(state.spec.id)) },
                    onCancel = { container.localModelManager.cancelDownload(state.spec.id) },
                    onDelete = { pendingDeleteId = state.spec.id },
                )
            }
            item { Spacer(Modifier.height(32.dp)) }
        }
    }

    pendingDeleteId?.let { modelId ->
        AlertDialog(
            onDismissRequest = { pendingDeleteId = null },
            title = { Text(strings.ux.confirmDeleteTitle) },
            text = { Text(strings.ux.confirmDeleteModelBody) },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch(start = CoroutineStart.UNDISPATCHED) { container.localModelManager.delete(modelId) }
                        pendingDeleteId = null
                    },
                ) { Text(strings.delete) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteId = null }) { Text(strings.cancel) }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelCard(
    state: LocalModelState,
    queued: Boolean,
    recommended: Boolean = false,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val strings = LocalStrings.current
    val copy = ModelCatalogUi.copyFor(strings.localeTag, state.spec.id)
    val hwSpec = LocalLlmFitPolicy.specFor(state.spec.id)
    val badges = buildList {
        if (recommended) add("Recommended")
        addAll(modelBadges(state.spec.id))
        if (hwSpec != null) {
            add("${hwSpec.minRamGb} GB RAM")
            add(hwSpec.contextLabel)
            add(hwSpec.license)
        }
    }.distinct()
    val statusLabel = when (state.status) {
        LocalModelStatus.Ready -> strings.modelReady
        LocalModelStatus.Downloading -> strings.modelDownloading
        LocalModelStatus.Failed -> if (queued) strings.ux.modelQueued else strings.modelFailed
        LocalModelStatus.NotDownloaded -> if (queued) strings.ux.modelQueued else strings.modelNotDownloaded
        LocalModelStatus.BlockedOnUrl -> strings.modelBlockedOnUrl
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(VelumShapes.Card)
            .background(VelumSurface)
            .border(1.dp, VelumDivider, VelumShapes.Card)
            .animateContentSize(Motion.contentSizeSpec())
            .padding(16.dp),
    ) {
        Text(
            state.spec.displayName,
            style = MaterialTheme.typography.titleMedium,
            color = VelumInk,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            kindLabel(state.spec.kind, strings).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = VelumInkSecondary,
        )
        if (badges.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                badges.forEach { tag ->
                    val isRecommended = tag == "Recommended"
                    Box(
                        Modifier
                            .clip(VelumShapes.Badge)
                            .background(if (isRecommended) VelumBlack else VelumAccentSubtle)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            tag,
                            color = if (isRecommended) VelumOnBlack else VelumInk,
                            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.2.sp),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(copy.blurb, color = VelumInk, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            "${strings.approxSize}: ${formatBytes(state.spec.approxBytes)}",
            style = velumType().monoMeta,
        )
        if (copy.languages.isNotBlank()) {
            Text(copy.languages, color = VelumInkSecondary, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(8.dp))
        AnimatedContent(
            targetState = statusLabel,
            label = "modelStatus",
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        ) { label ->
            Row(
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (state.status == LocalModelStatus.Downloading) {
                    PulsingStatusDot(color = VelumInk, size = 7.dp)
                }
                Text(label, style = MaterialTheme.typography.labelMedium, color = VelumInk)
            }
        }
        state.error?.takeIf { !queued }?.let { raw ->
            val err = modelErrorText(raw, strings)
            Spacer(Modifier.height(4.dp))
            Text(err, color = VelumInkSecondary, style = MaterialTheme.typography.bodySmall)
        }
        if (state.status == LocalModelStatus.Downloading) {
            val animatedProgress by animateFloatAsState(
                targetValue = state.progress.coerceIn(0f, 1f),
                animationSpec = Motion.tweenOut(Motion.ToggleMs),
                label = "modelProgress",
            )
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { animatedProgress },
                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "${(state.progress * 100).toInt().coerceIn(0, 99)}%",
                style = velumType().monoMeta,
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            when (state.status) {
                LocalModelStatus.Ready -> {
                    OutlineButton(strings.delete, onDelete, Modifier.weight(1f))
                }
                LocalModelStatus.Downloading -> {
                    OutlineButton(strings.cancel, onCancel, Modifier.weight(1f))
                }
                LocalModelStatus.BlockedOnUrl -> {
                    Spacer(Modifier.weight(1f))
                }
                LocalModelStatus.NotDownloaded, LocalModelStatus.Failed -> {
                    // A queued row starts by itself when its turn comes; a second start would run beside the current one.
                    if (queued) {
                        Spacer(Modifier.weight(1f))
                    } else {
                        BlackButton(strings.download, onDownload, Modifier.weight(1f))
                        Spacer(Modifier.width(0.dp))
                    }
                }
            }
        }
    }
}

private fun modelBadges(modelId: String): List<String> = when (modelId) {
    "gemma-4-e4b-gpu" -> listOf("Flagship", "GPU", "iPhone & Galaxy")
    "gemma-4-e4b" -> listOf("Flagship", "High Quality")
    "phi-4-mini-instruct" -> listOf("Flagship", "Structured Notes", "4K")
    "qwen3-4b" -> listOf("Flagship", "Multilingual", "Compact")
    "gemma-4-e2b-gpu" -> listOf("GPU", "Fast")
    "gemma-4-e2b" -> listOf("Balanced")
    "deepseek-r1-qwen-1.5b" -> listOf("Reasoning", "4K")
    "qwen3-1.7b" -> listOf("Fast", "Multilingual")
    "qwen2.5-1.5b-instruct" -> listOf("Compact", "4K")
    else -> emptyList()
}

private fun kindLabel(kind: LocalModelKind, strings: Strings): String = when (kind) {
    LocalModelKind.Asr -> strings.ux.modelKindAsr
    LocalModelKind.Diarization -> strings.ux.modelKindDiarization
    LocalModelKind.Embedding -> strings.ux.modelKindEmbedding
    LocalModelKind.Llm -> strings.ux.modelKindLlm
}

/** Plain notice for a download that failed while Model manager is not open. */
internal fun modelFailureNotice(state: LocalModelState, strings: dev.velum.app.i18n.Strings): String =
    if (state.error == LocalModelErrors.StorageFull) {
        "${state.spec.displayName}: ${strings.ux.modelStorageFull}"
    } else {
        strings.ux.modelDownloadFailedFormat.replace("%s", state.spec.displayName)
    }

/**
 * Every stored error code ([LocalModelErrors]) is shown as plain localized copy, with the HTTP status for
 * `http_<status>`. Any other text is a legacy error saved by an older build: it is shown with URLs removed (it can
 * carry a signed download URL with its query string), or as the generic download-failed copy if nothing is left.
 */
internal fun modelErrorText(raw: String, strings: dev.velum.app.i18n.Strings): String {
    val ux = strings.ux
    LocalModelErrors.httpStatus(raw)?.let { return ux.modelHttpErrorFormat.replace("%d", it.toString()) }
    return when (raw) {
        LocalModelErrors.StorageFull -> ux.modelStorageFull
        LocalModelErrors.DownloadFailed -> ux.modelDownloadFailed
        LocalModelErrors.DownloadError -> ux.modelDownloadError
        LocalModelErrors.ChecksumMismatch -> ux.modelChecksumMismatch
        LocalModelErrors.Incomplete -> ux.modelIncomplete
        LocalModelErrors.NoDownloadUrl -> ux.modelNoDownloadUrl
        LocalModelErrors.ChecksumNotPinned -> ux.modelChecksumNotPinned
        LocalModelErrors.HttpsRequired -> ux.modelHttpsRequired
        else -> raw.replace(URL_IN_TEXT, "").replace(WHITESPACE, " ").trim().ifEmpty { ux.modelDownloadFailed }
    }
}

private val URL_IN_TEXT = Regex("""(?i)https?://\S+""")
private val WHITESPACE = Regex("""\s+""")

private fun formatBytes(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024) {
        val gb = (mb / 1024.0 * 10).toInt() / 10.0
        "$gb GB"
    } else {
        "${mb.toInt()} MB"
    }
}
