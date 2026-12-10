package dev.velum.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.velum.ai.engine.AiTask
import dev.velum.ai.engine.ModeResolution
import dev.velum.ai.engine.resolveLocalSelection
import dev.velum.app.di.AppContainer
import dev.velum.app.i18n.LocalStrings
import dev.velum.app.ui.brand.VelumBrandIcons
import dev.velum.app.ui.components.BlackButton
import dev.velum.app.ui.components.ChevronRow
import dev.velum.app.ui.components.LocalModelMissingDialog
import dev.velum.app.ui.components.OutlineButton
import dev.velum.app.ui.components.ScreenTopBar
import dev.velum.app.ui.components.SectionLabel
import dev.velum.app.ui.components.SettingsSkeleton
import dev.velum.app.ui.components.VelumCard
import dev.velum.app.ui.theme.VelumBg
import dev.velum.app.ui.theme.VelumBlack
import dev.velum.app.ui.theme.VelumCaution
import dev.velum.app.ui.theme.VelumDivider
import dev.velum.app.ui.theme.VelumInk
import dev.velum.app.ui.theme.VelumInkSecondary
import dev.velum.app.ui.theme.VelumOnBlack
import dev.velum.app.ui.theme.VelumOnWarningContainer
import dev.velum.app.ui.theme.VelumPositive
import dev.velum.app.ui.theme.VelumSurface
import dev.velum.app.ui.theme.VelumWarningContainer
import dev.velum.app.ui.theme.velumType
import dev.velum.core.db.Template
import dev.velum.core.model.ComputeMode
import dev.velum.core.settings.ApiProtocolMode
import dev.velum.core.templates.BuiltinTemplateCatalog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal data class LangOption(val code: String, val label: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiProcessingScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onModelManager: () -> Unit,
    onApiSettings: () -> Unit = {},
    onTemplates: () -> Unit = {},
    onSkills: () -> Unit = {},
) {
    val strings = LocalStrings.current
    val settings by container.settingsRepository.settings.collectAsState()
    val prefs by container.settingsRepository.preferences.collectAsState()
    val aiSkills by container.settingsRepository.aiSkills.collectAsState()
    val chatGptSession by container.settingsViewModel.chatGptSession.collectAsState()
    val modelStates by container.localModelManager.states.collectAsState()
    val modelsInitialized by container.localModelManager.initialized.collectAsState()
    var pickAudio by remember { mutableStateOf(false) }
    var pickOutput by remember { mutableStateOf(false) }
    var pickTemplate by remember { mutableStateOf(false) }
    var availableTemplates by remember { mutableStateOf<List<Template>>(emptyList()) }
    var modelPrompt by remember { mutableStateOf<ModeResolution.NeedLocalModel?>(null) }
    val selectionScope = rememberCoroutineScope()

    LaunchedEffect(container) {
        availableTemplates = runCatching {
            val all = container.repository.observeTemplates().first()
            val mine = all.filter { it.builtin == 0L }
            val featured = all.filter { it.builtin == 1L && it.featured == 1L }.take(12)
            (mine + featured).distinctBy { it.id }
        }.getOrDefault(emptyList())
    }

    val activeSkillsCount = aiSkills.count { it.enabled }
    val activeProfile = settings.profiles.firstOrNull { it.id == settings.activeProfileId } ?: settings.profiles.firstOrNull()
    val cloudReady = (activeProfile?.protocol == ApiProtocolMode.ChatGptOAuth && chatGptSession?.isSignedIn == true) ||
        (activeProfile != null && activeProfile.id in settings.configuredProfileIds) ||
        settings.hasApiKey
    val defaultTemplateLabel = remember(prefs.defaultTemplateId, availableTemplates, strings.localeTag) {
        if (prefs.defaultTemplateId.isBlank()) {
            "Automatic (Meeting)"
        } else {
            availableTemplates.firstOrNull { it.id == prefs.defaultTemplateId }?.name
                ?: BuiltinTemplateCatalog.get(prefs.defaultTemplateId)?.let {
                    if (strings.localeTag.lowercase().startsWith("pt")) it.namePtBr else it.nameEn
                }
                ?: prefs.defaultTemplateId
        }
    }

    /** Switching a task to Local: wait for model verification, then save it or offer the missing model. */
    fun selectLocal(task: AiTask, save: () -> Unit) {
        selectionScope.launch {
            when (val r = resolveLocalSelection(task, { container.settingsRepository.settings.value }, container.localModelManager)) {
                is ModeResolution.NeedLocalModel -> modelPrompt = r
                ModeResolution.Initializing -> Unit // resolveLocalSelection waits, so this is not returned
                is ModeResolution.Proceed -> save()
            }
        }
    }

    val languages = listOf(
        LangOption("auto", strings.languageAuto),
        LangOption("pt-BR", strings.languagePtBr),
        LangOption("en", strings.languageEn),
    )

    fun labelFor(code: String): String =
        languages.firstOrNull { it.code == code }?.label ?: code

    val missingLocal = remember(settings, modelStates, modelsInitialized) {
        listOf(AiTask.Transcription, AiTask.Diarization, AiTask.Summary).mapNotNull { task ->
            when (val r = container.aiRouter.resolveModeOrPrompt(task, container.localModelManager)) {
                is ModeResolution.NeedLocalModel -> r
                ModeResolution.Initializing -> null
                is ModeResolution.Proceed -> null
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(VelumBg)
    ) {
        ScreenTopBar(strings.aiProcessing, onBack = onBack)
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                strings.aiProcessingHint,
                color = VelumInkSecondary,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            val isPt = strings.localeTag.startsWith("pt", ignoreCase = true)
            Spacer(Modifier.height(8.dp))
            // 1-Tap Automagic Mode Presets
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val isAuto = settings.transcriptionMode == ComputeMode.Local &&
                    settings.summaryMode == (if (cloudReady) ComputeMode.Api else ComputeMode.Local)
                val isPrivate = settings.transcriptionMode == ComputeMode.Local && settings.summaryMode == ComputeMode.Local
                val isCloudFast = settings.summaryMode == ComputeMode.Api
                ModeChip(
                    label = if (isPt) "Auto" else "Auto",
                    selected = isAuto,
                    onClick = {
                        container.settingsViewModel.runStorageAction {
                            container.settingsRepository.setTranscriptionMode(ComputeMode.Local)
                            container.settingsRepository.setSummaryMode(if (cloudReady) ComputeMode.Api else ComputeMode.Local)
                            container.settingsRepository.setAsrSizeTier("auto")
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                ModeChip(
                    label = if (isPt) "100% Local" else "100% Local",
                    selected = isPrivate,
                    onClick = {
                        selectLocal(AiTask.Summary) {
                            container.settingsViewModel.runStorageAction {
                                container.settingsRepository.setTranscriptionMode(ComputeMode.Local)
                                container.settingsRepository.setSummaryMode(ComputeMode.Local)
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                ModeChip(
                    label = if (isPt) "Nuvem" else "Cloud",
                    selected = isCloudFast && !isAuto,
                    onClick = {
                        if (!cloudReady) {
                            onApiSettings()
                        } else {
                            container.settingsViewModel.runStorageAction {
                                container.settingsRepository.setSummaryMode(ComputeMode.Api)
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(10.dp))
            AiPipelineOverviewCard(
                transcriptionReady = settings.transcriptionMode == ComputeMode.Api && cloudReady ||
                    (settings.transcriptionMode == ComputeMode.Local && missingLocal.none { it.task == AiTask.Transcription }),
                transcriptionDetail = if (settings.transcriptionMode == ComputeMode.Api) {
                    "${activeProfile?.name ?: "API"} · ${settings.transcriptionModel ?: "whisper-1"}"
                } else {
                    "On-device · ${settings.asrSizeTier}"
                },
                diarizationReady = missingLocal.none { it.task == AiTask.Diarization },
                diarizationDetail = "On-device speakers",
                summaryReady = (settings.summaryMode == ComputeMode.Api && cloudReady) ||
                    (settings.summaryMode == ComputeMode.Local && missingLocal.none { it.task == AiTask.Summary }),
                summaryDetail = if (settings.summaryMode == ComputeMode.Api) {
                    "${activeProfile?.name ?: "API"} · ${settings.chatModel ?: "Auto"}"
                } else {
                    "On-device LLM"
                },
                templateLabel = defaultTemplateLabel,
                activeSkillsCount = activeSkillsCount,
                onApiSettings = onApiSettings,
                onTemplates = { pickTemplate = true },
                onSkills = onSkills,
            )
            Spacer(Modifier.height(8.dp))
            if (!modelsInitialized) {
                SettingsSkeleton()
            }
            if (missingLocal.isNotEmpty()) {
                val first = missingLocal.first()
                Column(
                    Modifier
                        .padding(horizontal = 20.dp, vertical = 8.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(VelumWarningContainer)
                        .padding(12.dp),
                ) {
                    Text(
                        strings.localModelMissingTitle,
                        fontWeight = FontWeight.SemiBold,
                        color = VelumOnWarningContainer,
                        fontSize = 14.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        strings.localModelMissingBody.replace("%s", first.displayName),
                        color = VelumOnWarningContainer,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BlackButton(
                            strings.downloadModel,
                            onModelManager,
                            Modifier.weight(1f),
                        )
                        OutlineButton(
                            strings.switchToApi,
                            {
                                container.settingsViewModel.runStorageAction {
                                    container.settingsRepository.setTranscriptionMode(ComputeMode.Api)
                                    // Diarization has no remote contract — stay Local.
                                    container.settingsRepository.setSummaryMode(ComputeMode.Api)
                                }
                            },
                            Modifier.weight(1f),
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            SectionLabel(strings.taskTranscription)
            ModePicker(
                selected = settings.transcriptionMode,
                onSelect = { mode ->
                    val save = { container.settingsViewModel.runStorageAction { container.settingsRepository.setTranscriptionMode(mode) } }
                    if (mode == ComputeMode.Local) selectLocal(AiTask.Transcription) { save() } else save()
                },
            )
            Spacer(Modifier.height(16.dp))
            SectionLabel(strings.taskDiarization)
            // API diarization has no remote contract — Local only.
            LaunchedEffect(settings.diarizationMode) {
                if (settings.diarizationMode == ComputeMode.Api) {
                    container.settingsViewModel.handleStorageFailure {
                        container.settingsRepository.setDiarizationMode(ComputeMode.Local)
                    }
                }
            }
            ModePicker(
                selected = ComputeMode.Local,
                onSelect = { mode ->
                    if (mode != ComputeMode.Local) return@ModePicker
                    selectLocal(AiTask.Diarization) {
                        container.settingsViewModel.runStorageAction { container.settingsRepository.setDiarizationMode(ComputeMode.Local) }
                    }
                },
                allowApi = false,
            )
            Spacer(Modifier.height(16.dp))
            SectionLabel(strings.taskSummaries)
            ModePicker(
                selected = settings.summaryMode,
                onSelect = { mode ->
                    val save = { container.settingsViewModel.runStorageAction { container.settingsRepository.setSummaryMode(mode) } }
                    if (mode == ComputeMode.Local) selectLocal(AiTask.Summary) { save() } else save()
                },
            )
            Spacer(Modifier.height(20.dp))
            SectionLabel(strings.ux.asrSizeSection)
            Text(
                strings.ux.asrSizeHint,
                color = VelumInkSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            AsrTierPicker(
                selected = settings.asrSizeTier,
                onSelect = { tier ->
                    container.settingsViewModel.runStorageAction { container.settingsRepository.setAsrSizeTier(tier) }
                },
            )
            Spacer(Modifier.height(16.dp))
            SectionLabel("Workflow & Intelligence")
            ChevronRow(
                title = "Default summary template",
                onClick = { pickTemplate = true },
                value = defaultTemplateLabel,
                icon = Icons.AutoMirrored.Outlined.LibraryBooks,
            )
            ChevronRow(
                title = "AI Skills",
                onClick = onSkills,
                value = if (activeSkillsCount == 0) "Off" else "$activeSkillsCount active",
                icon = VelumBrandIcons.VelumAi,
            )
            ChevronRow(
                title = strings.templatesCommunity,
                onClick = onTemplates,
                value = null,
                showDivider = false,
            )
            Spacer(Modifier.height(16.dp))
            ChevronRow(
                strings.audioLanguage,
                { pickAudio = true },
                value = labelFor(settings.audioLanguage),
            )
            ChevronRow(
                strings.outputLanguage,
                { pickOutput = true },
                value = labelFor(settings.outputLanguage),
                showDivider = false,
            )
            Spacer(Modifier.height(12.dp))
            ChevronRow(
                strings.modelManager,
                onModelManager,
                value = null,
                showDivider = false,
            )
            Text(
                strings.modelManagerHint,
                color = VelumInkSecondary,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            Spacer(Modifier.height(40.dp))
        }
    }

    if (pickTemplate) {
        DefaultTemplatePickerSheet(
            templates = availableTemplates,
            selectedId = prefs.defaultTemplateId,
            onSelect = { id ->
                container.settingsViewModel.runStorageAction {
                    container.settingsRepository.setDefaultTemplateId(id)
                }
                pickTemplate = false
            },
            onManageTemplates = {
                pickTemplate = false
                onTemplates()
            },
            onDismiss = { pickTemplate = false },
        )
    }
    if (pickAudio) {
        LanguagePickerSheet(
            title = strings.audioLanguage,
            options = languages,
            selected = settings.audioLanguage,
            onSelect = { code ->
                container.settingsViewModel.runStorageAction { container.settingsRepository.setAudioLanguage(code) }
                pickAudio = false
            },
            onDismiss = { pickAudio = false },
        )
    }
    if (pickOutput) {
        LanguagePickerSheet(
            title = strings.outputLanguage,
            options = languages,
            selected = settings.outputLanguage,
            onSelect = { code ->
                container.settingsViewModel.runStorageAction { container.settingsRepository.setOutputLanguage(code) }
                pickOutput = false
            },
            onDismiss = { pickOutput = false },
        )
    }
    modelPrompt?.let { need ->
        LocalModelMissingDialog(
            modelDisplayName = need.displayName,
            onDownload = {
                modelPrompt = null
                onModelManager()
            },
            // No API diarization contract: that prompt only offers the local download.
            onSwitchToApi = if (need.task == AiTask.Diarization) null else {
                {
                    container.settingsViewModel.runStorageAction {
                        when (need.task) {
                            AiTask.Transcription ->
                                container.settingsRepository.setTranscriptionMode(ComputeMode.Api)
                            AiTask.Summary ->
                                container.settingsRepository.setSummaryMode(ComputeMode.Api)
                            AiTask.Diarization -> Unit
                        }
                        modelPrompt = null
                    }
                }
            },
            onDismiss = { modelPrompt = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LanguagePickerSheet(
    title: String,
    options: List<LangOption>,
    selected: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = VelumSurface,
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, color = VelumInk)
            Spacer(Modifier.height(12.dp))
            options.forEach { opt ->
                Text(
                    opt.label,
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(selected = opt.code == selected, role = Role.RadioButton) { onSelect(opt.code) }
                        .heightIn(min = 48.dp)
                        .padding(vertical = 14.dp),
                    color = if (opt.code == selected) VelumInk else VelumInkSecondary,
                    fontWeight = if (opt.code == selected) FontWeight.SemiBold else FontWeight.Normal,
                    fontSize = 16.sp,
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ModePicker(
    selected: ComputeMode,
    onSelect: (ComputeMode) -> Unit,
    allowApi: Boolean = true,
) {
    val strings = LocalStrings.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ModeChip(
            label = strings.computeLocal,
            selected = selected == ComputeMode.Local,
            onClick = { onSelect(ComputeMode.Local) },
            modifier = Modifier.weight(1f),
        )
        if (allowApi) {
            ModeChip(
                label = strings.computeApi,
                selected = selected == ComputeMode.Api,
                onClick = { onSelect(ComputeMode.Api) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ModeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .height(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) VelumBlack else VelumSurface)
            .border(1.dp, if (selected) VelumBlack else VelumDivider, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) VelumOnBlack else VelumInk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
        )
    }
}

@Composable
private fun AsrTierPicker(
    selected: String,
    onSelect: (String) -> Unit,
) {
    val strings = LocalStrings.current
    val options = listOf(
        "auto" to strings.ux.asrTierAuto,
        "tiny" to strings.ux.asrTierTiny,
        "standard" to strings.ux.asrTierStandard,
        "quality" to strings.ux.asrTierQuality,
    )
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { (id, label) ->
            ModeChip(
                label = label,
                selected = selected.equals(id, ignoreCase = true),
                onClick = { onSelect(id) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun AiPipelineOverviewCard(
    transcriptionReady: Boolean,
    transcriptionDetail: String,
    diarizationReady: Boolean,
    diarizationDetail: String,
    summaryReady: Boolean,
    summaryDetail: String,
    templateLabel: String,
    activeSkillsCount: Int,
    onApiSettings: () -> Unit,
    onTemplates: () -> Unit,
    onSkills: () -> Unit,
) {
    VelumCard(modifier = Modifier.padding(horizontal = 20.dp)) {
        Text(
            text = "Active AI Pipeline",
            style = MaterialTheme.typography.titleMedium,
            color = VelumInk,
        )
        Spacer(Modifier.height(10.dp))
        PipelineStageRow("1. Transcribe", transcriptionDetail, transcriptionReady, onApiSettings)
        PipelineStageRow("2. Diarize", diarizationDetail, diarizationReady, null)
        PipelineStageRow("3. Summarize", "$summaryDetail · $templateLabel", summaryReady, onTemplates)
        PipelineStageRow(
            "4. Skills & Ask",
            if (activeSkillsCount == 0) "No skills active" else "$activeSkillsCount active skill(s) applied",
            summaryReady,
            onSkills,
        )
    }
}

@Composable
private fun PipelineStageRow(
    stage: String,
    detail: String,
    ready: Boolean,
    onClick: (() -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (ready) VelumPositive else VelumCaution),
        )
        Text(
            text = stage,
            style = MaterialTheme.typography.labelMedium,
            color = VelumInk,
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = detail,
            style = velumType().monoMeta,
            color = VelumInkSecondary,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DefaultTemplatePickerSheet(
    templates: List<Template>,
    selectedId: String,
    onSelect: (String) -> Unit,
    onManageTemplates: () -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalStrings.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = VelumSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Default summary template",
                style = MaterialTheme.typography.titleLarge,
                color = VelumInk,
            )
            Text(
                text = "Used automatically whenever a new recording is summarized without an AutoFlow override.",
                style = MaterialTheme.typography.bodySmall,
                color = VelumInkSecondary,
            )
            Spacer(Modifier.height(4.dp))
            TemplateOptionRow(
                title = "Automatic (Meeting)",
                subtitle = "Velum default",
                selected = selectedId.isBlank(),
                onClick = { onSelect("") },
            )
            templates.forEach { tpl ->
                TemplateOptionRow(
                    title = tpl.name,
                    subtitle = if (tpl.builtin == 0L) "Custom template" else tpl.category,
                    selected = selectedId == tpl.id,
                    onClick = { onSelect(tpl.id) },
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlineButton(
                text = "Browse or create templates",
                onClick = onManageTemplates,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun TemplateOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) VelumBg else VelumSurface)
            .border(1.dp, if (selected) VelumBlack else VelumDivider, RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = VelumInk)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = VelumInkSecondary)
        }
        if (selected) {
            Icon(Icons.Outlined.Check, contentDescription = null, tint = VelumInk, modifier = Modifier.size(18.dp))
        }
    }
}
