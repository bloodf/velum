package dev.velum.app.ui.autoflow

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.velum.app.di.AppContainer
import dev.velum.app.i18n.LocalStrings
import dev.velum.app.i18n.Strings
import dev.velum.app.platform.PlatformBackHandler
import dev.velum.app.ui.components.DualActionRow
import dev.velum.app.ui.components.EmptyState
import dev.velum.app.ui.components.MetaRow
import dev.velum.app.ui.components.OutlineButton
import dev.velum.app.ui.components.ScreenTopBar
import dev.velum.app.ui.components.SmallEditPill
import dev.velum.app.ui.components.ThinDivider
import dev.velum.app.ui.components.ToggleRow
import dev.velum.app.ui.theme.VelumBg
import dev.velum.app.ui.theme.VelumBlack
import dev.velum.app.ui.theme.VelumDivider
import dev.velum.app.ui.theme.VelumInk
import dev.velum.app.ui.theme.VelumInkSecondary
import dev.velum.app.ui.theme.VelumOnBlack
import dev.velum.app.ui.theme.VelumSurface
import dev.velum.core.autoflow.AutoFlowPostAction
import dev.velum.core.autoflow.AutoFlowTemplate
import dev.velum.core.autoflow.AutoFlowTemplateCatalog
import dev.velum.core.autoflow.AutoFlowTemplateSetup
import dev.velum.core.data.epochSecondsNow
import dev.velum.core.integrations.IntegrationId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AutoFlowListScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onEdit: (String) -> Unit,
    onBrowseTemplates: () -> Unit,
) {
    val strings = LocalStrings.current
    val flows by remember(container) { container.repository.observeAutoflows() }.collectAsState(emptyList())
    val prefs by container.settingsRepository.preferences.collectAsState()
    val scope = rememberCoroutineScope()

    // Pin top bar outside scroll so Back CD stays reachable for device walk.
    Column(
        Modifier
            .fillMaxSize()
            .background(VelumBg),
    ) {
        ScreenTopBar(
            title = strings.autoFlow,
            onBack = onBack,
            trailing = {
                Box(
                    Modifier
                        .defaultMinSize(48.dp, 48.dp)
                        .size(48.dp)
                        .border(1.dp, VelumDivider, RoundedCornerShape(8.dp))
                        .clickable { onEdit("new") },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.Add, strings.add, tint = VelumInk)
                }
            },
        )
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
        Spacer(Modifier.height(12.dp))
        Box(
            Modifier
                .size(64.dp)
                .align(Alignment.CenterHorizontally)
                .clip(RoundedCornerShape(14.dp))
                .background(VelumSurface)
                .border(1.dp, VelumDivider, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.AccountTree, null, tint = VelumInk, modifier = Modifier.size(30.dp))
        }
        Spacer(Modifier.height(12.dp))
        Text(
            strings.autoFlow,
            style = MaterialTheme.typography.displayLarge,
            color = VelumInk,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            strings.autoFlowSubtitle,
            color = VelumInkSecondary,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 28.dp),
        )
        Spacer(Modifier.height(16.dp))
        OutlineButton(
            strings.ux.autoFlowBrowseTemplates,
            onBrowseTemplates,
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
        )
        Spacer(Modifier.height(16.dp))
        ThinDivider(0)
        ToggleRow(
            strings.receiveNotifications,
            prefs.autoflowNotify,
            { enabled ->
                container.settingsViewModel.runStorageAction {
                    container.settingsRepository.setAutoflowNotify(enabled)
                    flows.forEach { flow ->
                        container.repository.setAutoflowNotify(flow.id, enabled)
                    }
                }
            },
        )
        if (flows.isEmpty()) {
            Spacer(Modifier.height(32.dp))
            EmptyState(
                title = strings.ux.autoFlowEmpty,
                subtitle = strings.ux.autoFlowEmptyHint,
                actionLabel = strings.ux.autoFlowBrowseTemplates,
                onAction = onBrowseTemplates,
            )
        } else {
            flows.forEach { flow ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onEdit(flow.id) }
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Mic, null, tint = VelumInkSecondary, modifier = Modifier.size(16.dp))
                            Text(" › ", color = VelumInkSecondary)
                            Icon(Icons.Outlined.AutoAwesome, null, tint = VelumInkSecondary, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(flow.name, color = VelumInk, fontSize = 15.sp)
                    }
                    androidx.compose.material3.Switch(
                        checked = flow.enabled == 1L,
                        onCheckedChange = { enabled ->
                            scope.launch { container.repository.setAutoflowEnabled(flow.id, enabled) }
                        },
                    )
                }
                ThinDivider(20)
            }
        }
        Spacer(Modifier.height(40.dp))
        }
    }
}

/** Result of resolving [AutoFlowEditScreen]'s seed template; [template] is null when the id is unknown. */
private class SeedLookup(val template: AutoFlowTemplate?)

@Composable
fun AutoFlowEditScreen(
    container: AppContainer,
    flowId: String,
    onBack: () -> Unit,
    seedTemplateId: String? = null,
    onOpenIntegrations: () -> Unit = {},
) {
    if (seedTemplateId == null) {
        AutoFlowEditContent(container, flowId, onBack, null, onOpenIntegrations)
        return
    }
    // The catalog lazily reads a packaged asset on first use: resolve the seed off the main thread
    // (StrictMode) and compose the editor only once it is known, so its remembered state starts right.
    val lookup by produceState<SeedLookup?>(null, seedTemplateId) {
        // A failed asset read must not leave the editor blank forever: fall back to "no seed".
        value = SeedLookup(
            runCatching { withContext(Dispatchers.Default) { AutoFlowTemplateCatalog.byId(seedTemplateId) } }
                .onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    println("VelumAutoFlow: seed lookup failed: ${it::class.simpleName}")
                }
                .getOrNull(),
        )
    }
    val resolved = lookup
    if (resolved == null) {
        Box(Modifier.fillMaxSize().background(VelumBg))
    } else {
        AutoFlowEditContent(container, flowId, onBack, resolved.template, onOpenIntegrations)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AutoFlowEditContent(
    container: AppContainer,
    flowId: String,
    onBack: () -> Unit,
    seed: AutoFlowTemplate?,
    onOpenIntegrations: () -> Unit,
) {
    val strings = LocalStrings.current
    val flows by remember(container) { container.repository.observeAutoflows() }.collectAsState(emptyList())
    val templatesFlow = remember(container) { container.repository.observeTemplates() }
    val templates by templatesFlow.collectAsState(emptyList())
    val isNew = flowId == "new" || seed != null
    val flow = flows.firstOrNull { it.id == flowId }
    val locale = strings.localeTag
    var enabled by remember(flow, isNew, seed) {
        mutableStateOf(flow?.enabled == 1L || isNew)
    }
    var name by remember(flow, isNew, seed) {
        mutableStateOf(
            flow?.name
                ?: seed?.name?.forLocale(locale)
                ?: strings.newAutoFlow,
        )
    }
    var wakePhrase by remember(flow, seed) {
        mutableStateOf(flow?.wake_phrase ?: seed?.definition?.wakePhrase.orEmpty())
    }
    var sourceFilter by remember(flow, seed) {
        mutableStateOf(flow?.source_filter ?: seed?.definition?.sourceFilter ?: "note_pro")
    }
    var templateId by remember(flow, seed) {
        mutableStateOf(flow?.template_id ?: seed?.definition?.templateId ?: "velum.meeting")
    }
    var language by remember(flow, seed) {
        mutableStateOf(flow?.language ?: seed?.definition?.language ?: "auto")
    }
    var autoLabel by remember(flow, seed) {
        mutableStateOf(
            flow?.auto_label_voice?.let { it == 1L }
                ?: seed?.definition?.autoLabelVoice
                ?: false,
        )
    }
    var notify by remember(flow, isNew, seed) {
        mutableStateOf(
            flow?.notify?.let { it != 0L }
                ?: seed?.definition?.notify
                ?: true,
        )
    }
    var durationMin by remember(flow, seed) {
        mutableStateOf(flow?.duration_min_seconds ?: seed?.definition?.durationMinSeconds ?: 0L)
    }
    var durationMax by remember(flow, seed) {
        mutableStateOf(flow?.duration_max_seconds ?: seed?.definition?.durationMaxSeconds ?: 10800L)
    }
    var durationMinText by remember(flow, seed) {
        mutableStateOf(
            (
                (flow?.duration_min_seconds ?: seed?.definition?.durationMinSeconds ?: 0L) / 60L
                ).toString(),
        )
    }
    var durationMaxText by remember(flow, seed) {
        mutableStateOf(
            (
                (flow?.duration_max_seconds ?: seed?.definition?.durationMaxSeconds ?: 10800L) / 3600L
                ).toString(),
        )
    }
    var postAction by remember(flow, seed) {
        mutableStateOf(
            flow?.post_action
                ?: seed?.definition?.normalizedPostAction().orEmpty(),
        )
    }
    var modelId by remember(flow) { mutableStateOf(flow?.model_id.orEmpty()) }
    var endpointProfileId by remember(flow) {
        mutableStateOf(flow?.endpoint_profile_id.orEmpty())
    }
    var dirty by remember(seed) { mutableStateOf(seed != null) }
    var showDiscard by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var setupMissing by remember { mutableStateOf<AutoFlowTemplateSetup?>(null) }
    var editWhen by remember { mutableStateOf(false) }
    var editDo by remember { mutableStateOf(false) }
    var exportFolderReady by remember { mutableStateOf(false) }
    var webhookReady by remember { mutableStateOf(false) }
    var slackReady by remember { mutableStateOf(false) }
    var notionReady by remember { mutableStateOf(false) }
    val postActionChoices = remember(strings, exportFolderReady, webhookReady, postAction) {
        buildList {
            add("" to strings.postActionNone)
            add("share" to strings.postActionShare)
            add("calendar_insert" to strings.postActionCalendar)
            add("folder_export" to strings.postActionFolderExport)
            add("webhook" to strings.postActionWebhook)
            add("slack" to strings.added.destinations.postActionSlack)
            add("notion" to strings.added.destinations.postActionNotion)
        }
    }
    val scope = rememberCoroutineScope()

    LaunchedEffect(container) {
        val listed = container.integrationRegistry.listed()
        exportFolderReady = listed.any { it.id == IntegrationId.FolderExport && it.configured }
        webhookReady = listed.any { it.id == IntegrationId.Webhook && it.configured }
        slackReady = listed.any { it.id == IntegrationId.Slack && it.configured }
        notionReady = listed.any { it.id == IntegrationId.Notion && it.configured }
    }

    fun markDirty() {
        dirty = true
    }

    fun tryBack() {
        if (dirty) showDiscard = true else onBack()
    }

    PlatformBackHandler(enabled = true, onBack = ::tryBack)

    fun missingSetupFor(action: String): AutoFlowTemplateSetup? = when (AutoFlowPostAction.fromStored(action)) {
        AutoFlowPostAction.FolderExport ->
            if (exportFolderReady) null else AutoFlowTemplateSetup.ExportFolder
        AutoFlowPostAction.Webhook ->
            if (webhookReady) null else AutoFlowTemplateSetup.WebhookUrl
        AutoFlowPostAction.Slack ->
            if (slackReady) null else AutoFlowTemplateSetup.SlackWebhook
        AutoFlowPostAction.Notion ->
            if (notionReady) null else AutoFlowTemplateSetup.NotionDatabase
        AutoFlowPostAction.None,
        AutoFlowPostAction.ShareMarkdown,
        AutoFlowPostAction.CalendarInsert,
        -> null
    }

    suspend fun persist() {
        val id = flow?.id
            ?: "flow-${epochSecondsNow()}-${kotlin.random.Random.nextLong(1_000_000_000L, 9_999_999_999L)}"
        container.repository.upsertAutoflow(
            id = id,
            name = name,
            enabled = enabled,
            wakePhrase = wakePhrase.ifBlank { null },
            durationMinSeconds = durationMin,
            durationMaxSeconds = durationMax,
            sourceFilter = sourceFilter,
            templateId = templateId,
            autoLabelVoice = autoLabel,
            language = language,
            notify = notify,
            postAction = postAction.ifBlank { null },
            modelId = modelId.ifBlank { null },
            endpointProfileId = endpointProfileId.ifBlank { null },
        )
    }

    fun trySave(after: () -> Unit = {}) {
        val missing = missingSetupFor(postAction)
        if (missing != null) {
            setupMissing = missing
            return
        }
        scope.launch {
            persist()
            dirty = false
            after()
        }
    }

    val templateName = templates.firstOrNull { it.id == templateId }?.name
        ?: strings.meetingHighlights
    val languageLabel = when (language) {
        "auto" -> strings.automatic
        "pt-BR" -> strings.languagePtBr
        "en" -> strings.languageEn
        else -> language
    }
    val wakeLabel = wakePhrase.ifBlank { strings.postActionNone }
    val sourceLabel = sourceFilterLabel(sourceFilter, strings)

    Column(
        Modifier
            .fillMaxSize()
            .background(VelumSurface),
    ) {
        ScreenTopBar(
            title = if (isNew) strings.newAutoFlow else name.ifBlank { strings.autoFlow },
            onBack = { tryBack() },
            trailing = {
                Text(
                    strings.save,
                    color = VelumInk,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    modifier = Modifier.clickable { trySave { onBack() } },
                )
            },
        )
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(strings.name, color = VelumInk, fontSize = 16.sp)
            BasicTextField(
                value = name,
                onValueChange = {
                    name = it
                    markDirty()
                },
                singleLine = true,
                cursorBrush = SolidColor(VelumInk),
                textStyle = TextStyle(color = VelumInkSecondary, fontSize = 16.sp),
                modifier = Modifier.width(200.dp),
            )
        }
        ToggleRow(strings.activate + " AutoFlow", enabled, {
            enabled = it
            markDirty()
        })
        ToggleRow(strings.receiveNotifications, notify, {
            notify = it
            markDirty()
        })
        ThinDivider(0)
        Spacer(Modifier.height(12.dp))
        Text(
            strings.whenSection,
            fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp,
            color = VelumInk,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Mic, null, tint = VelumInk)
            SmallEditPill(strings.edit) { editWhen = true }
        }
        Text(strings.whenNewRecording, modifier = Modifier.padding(horizontal = 20.dp), fontSize = 15.sp, color = VelumInk)
        Text(
            strings.whenNewRecordingHint,
            color = VelumInkSecondary,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
        )
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            MetaRow(strings.wakeWord, wakeLabel)
            MetaRow(
                strings.recordingDuration,
                "${durationMin / 60} min - ${durationMax / 3600} h",
            )
            MetaRow(strings.recordingSource, sourceLabel)
        }
        ThinDivider(0)
        Spacer(Modifier.height(12.dp))
        Text(
            strings.doSection,
            fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp,
            color = VelumInk,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.AutoAwesome, null, tint = VelumInk)
            SmallEditPill(strings.edit) { editDo = true }
        }
        Text(strings.doTranscribeSummarize, modifier = Modifier.padding(horizontal = 20.dp), fontSize = 15.sp, color = VelumInk)
        Text(
            strings.doTranscribeSummarizeHint,
            color = VelumInkSecondary,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
        )
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            MetaRow(strings.summaryTemplate, templateName)
            MetaRow(strings.autoSpeakerLabel, if (autoLabel) strings.on else strings.off)
            MetaRow(strings.recordingLanguage, languageLabel)
            MetaRow(
                strings.postActionLabel,
                postActionChoices.firstOrNull { it.first == postAction }?.second
                    ?: strings.postActionNone,
            )
            MetaRow(
                strings.settingsUi.modelForAutoFlow,
                modelId.ifBlank { strings.postActionNone },
            )
            MetaRow(
                strings.settingsUi.endpointProfile,
                endpointProfileId.ifBlank { strings.postActionNone },
            )
        }
        if (!isNew && flow != null) {
            Spacer(Modifier.height(24.dp))
            OutlineButton(
                strings.delete,
                { showDeleteConfirm = true },
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
            )
        }
        Spacer(Modifier.height(40.dp))
        }
    }

    if (editWhen) {
        var sheetWakePhrase by remember { mutableStateOf(wakePhrase) }
        var sheetDurationMin by remember { mutableStateOf(durationMin) }
        var sheetDurationMax by remember { mutableStateOf(durationMax) }
        var sheetDurationMinText by remember { mutableStateOf(durationMinText) }
        var sheetDurationMaxText by remember { mutableStateOf(durationMaxText) }
        var sheetSourceFilter by remember { mutableStateOf(sourceFilter) }
        ModalBottomSheet(
            onDismissRequest = { editWhen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = VelumSurface,
        ) {
            Column(Modifier.padding(vertical = 8.dp)) {
                Text(
                    strings.whenSection,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp,
                    color = VelumInk,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    strings.wakeWord,
                    color = VelumInkSecondary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
                BasicTextField(
                    value = sheetWakePhrase,
                    onValueChange = {
                        sheetWakePhrase = it
                    },
                    singleLine = true,
                    cursorBrush = SolidColor(VelumInk),
                    textStyle = TextStyle(color = VelumInk, fontSize = 16.sp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                )
                ThinDivider(0)
                Spacer(Modifier.height(8.dp))
                Text(
                    strings.ux.durationMinMinutes,
                    color = VelumInkSecondary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
                BasicTextField(
                    value = sheetDurationMinText,
                    onValueChange = { raw ->
                        sheetDurationMinText = raw.filter { it.isDigit() }.take(5)
                        sheetDurationMin = (sheetDurationMinText.toLongOrNull() ?: 0L) * 60L
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    cursorBrush = SolidColor(VelumInk),
                    textStyle = TextStyle(color = VelumInk, fontSize = 16.sp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                )
                Text(
                    strings.ux.durationMaxHours,
                    color = VelumInkSecondary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
                BasicTextField(
                    value = sheetDurationMaxText,
                    onValueChange = { raw ->
                        sheetDurationMaxText = raw.filter { it.isDigit() }.take(3)
                        val hours = sheetDurationMaxText.toLongOrNull() ?: 3L
                        sheetDurationMax = (hours.coerceAtLeast(1L)) * 3600L
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    cursorBrush = SolidColor(VelumInk),
                    textStyle = TextStyle(color = VelumInk, fontSize = 16.sp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                )
                ThinDivider(0)
                Spacer(Modifier.height(8.dp))
                Text(
                    strings.recordingSource,
                    color = VelumInkSecondary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
                listOf("note_pro", "phone", "import", "all").forEach { src ->
                    SelectableSheetRow(
                        label = sourceFilterLabel(src, strings),
                        selected = sheetSourceFilter == src,
                        onClick = {
                            sheetSourceFilter = src
                        },
                    )
                }
                DualActionRow(strings.cancel, strings.done, { editWhen = false }, {
                    if (wakePhrase != sheetWakePhrase ||
                        durationMin != sheetDurationMin ||
                        durationMax != sheetDurationMax ||
                        durationMinText != sheetDurationMinText ||
                        durationMaxText != sheetDurationMaxText ||
                        sourceFilter != sheetSourceFilter) {
                        markDirty()
                    }
                    wakePhrase = sheetWakePhrase
                    durationMin = sheetDurationMin
                    durationMax = sheetDurationMax
                    durationMinText = sheetDurationMinText
                    durationMaxText = sheetDurationMaxText
                    sourceFilter = sheetSourceFilter
                    editWhen = false
                })
            }
        }
    }

    val templateChoices = remember(templates, templateId) {
        val selected = templates.firstOrNull { it.id == templateId }
        val head = templates.take(12)
        if (selected == null || head.any { it.id == selected.id }) {
            head
        } else {
            listOf(selected) + head.take(11)
        }
    }

    if (editDo) {
        var sheetTemplateId by remember { mutableStateOf(templateId) }
        var sheetAutoLabel by remember { mutableStateOf(autoLabel) }
        var sheetLanguage by remember { mutableStateOf(language) }
        var sheetPostAction by remember { mutableStateOf(postAction) }
        var sheetModelId by remember { mutableStateOf(modelId) }
        var sheetEndpointProfileId by remember { mutableStateOf(endpointProfileId) }
        ModalBottomSheet(
            onDismissRequest = { editDo = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = VelumSurface,
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                Text(
                    strings.doSection,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp,
                    color = VelumInk,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    strings.summaryTemplate,
                    color = VelumInkSecondary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
                templateChoices.forEach { tpl ->
                    SelectableSheetRow(
                        label = tpl.name,
                        selected = sheetTemplateId == tpl.id,
                        onClick = {
                            sheetTemplateId = tpl.id
                        },
                    )
                }
                ToggleRow(strings.autoSpeakerLabel, sheetAutoLabel, {
                    sheetAutoLabel = it
                })
                Spacer(Modifier.height(8.dp))
                Text(
                    strings.recordingLanguage,
                    color = VelumInkSecondary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
                listOf(
                    "auto" to strings.automatic,
                    "pt-BR" to strings.languagePtBr,
                    "en" to strings.languageEn,
                ).forEach { (value, label) ->
                    SelectableSheetRow(
                        label = label,
                        selected = sheetLanguage == value,
                        onClick = {
                            sheetLanguage = value
                        },
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    strings.postActionLabel,
                    color = VelumInkSecondary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
                postActionChoices.forEach { (value, label) ->
                    SelectableSheetRow(
                        label = label,
                        selected = sheetPostAction == value,
                        onClick = {
                            sheetPostAction = value
                        },
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = sheetModelId,
                    onValueChange = {
                        sheetModelId = it
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    label = { Text(strings.settingsUi.modelForAutoFlow) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = sheetEndpointProfileId,
                    onValueChange = {
                        sheetEndpointProfileId = it
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    label = { Text(strings.settingsUi.endpointProfile) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                )
                DualActionRow(strings.cancel, strings.done, { editDo = false }, {
                    if (templateId != sheetTemplateId ||
                        autoLabel != sheetAutoLabel ||
                        language != sheetLanguage ||
                        postAction != sheetPostAction ||
                        modelId != sheetModelId ||
                        endpointProfileId != sheetEndpointProfileId) {
                        markDirty()
                    }
                    templateId = sheetTemplateId
                    autoLabel = sheetAutoLabel
                    language = sheetLanguage
                    postAction = sheetPostAction
                    modelId = sheetModelId
                    endpointProfileId = sheetEndpointProfileId
                    editDo = false
                })
            }
        }
    }

    if (showDiscard) {
        ModalBottomSheet(
            onDismissRequest = { showDiscard = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = VelumSurface,
        ) {
            Column(Modifier.padding(20.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(strings.unsavedChanges, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                    Icon(Icons.Outlined.Close, null, modifier = Modifier.clickable { showDiscard = false })
                }
                Spacer(Modifier.height(8.dp))
                Text(strings.unsavedChangesBody, color = VelumInkSecondary, fontSize = 14.sp)
                DualActionRow(strings.discard, strings.save, {
                    showDiscard = false
                    onBack()
                }, {
                    showDiscard = false
                    trySave { onBack() }
                })
            }
        }
    }

    setupMissing?.let { missing ->
        val message = when (missing) {
            AutoFlowTemplateSetup.ExportFolder -> strings.ux.autoFlowNeedExportFolder
            AutoFlowTemplateSetup.WebhookUrl -> strings.ux.autoFlowNeedWebhook
            AutoFlowTemplateSetup.SlackWebhook -> strings.added.destinations.autoFlowNeedSlack
            AutoFlowTemplateSetup.NotionDatabase -> strings.added.destinations.autoFlowNeedNotion
        }
        AlertDialog(
            onDismissRequest = { setupMissing = null },
            title = { Text(strings.postActionLabel) },
            text = { Text(message) },
            confirmButton = {
                TextButton(
                    onClick = {
                        setupMissing = null
                        onOpenIntegrations()
                    },
                ) { Text(strings.ux.autoFlowOpenIntegrations) }
            },
            dismissButton = {
                TextButton(onClick = { setupMissing = null }) { Text(strings.cancel) }
            },
        )
    }

    if (showDeleteConfirm && flow != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(strings.ux.confirmDeleteTitle) },
            text = { Text(strings.ux.confirmDeleteAutoFlowBody) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        scope.launch {
                            container.repository.deleteAutoflow(flow.id)
                            onBack()
                        }
                    },
                ) { Text(strings.delete) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text(strings.cancel) }
            },
        )
    }
}

@Composable
private fun SelectableSheetRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            color = if (selected) VelumInk else VelumInkSecondary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            fontSize = 16.sp,
        )
        Box(
            Modifier
                .size(22.dp)
                .clip(CircleShape)
                .border(1.5.dp, if (selected) VelumBlack else VelumDivider, CircleShape)
                .background(if (selected) VelumBlack else VelumSurface),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    Icons.Outlined.Check,
                    contentDescription = null,
                    tint = VelumOnBlack,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

private fun sourceFilterLabel(src: String, strings: Strings): String = when (src) {
    "note_pro" -> strings.ux.sourceNotePro
    "phone" -> strings.ux.sourcePhone
    "import" -> strings.ux.sourceImport
    "all" -> strings.everything
    else -> src
}
