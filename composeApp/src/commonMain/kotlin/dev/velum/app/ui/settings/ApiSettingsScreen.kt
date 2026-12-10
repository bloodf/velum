package dev.velum.app.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.velum.app.di.AppContainer
import dev.velum.app.i18n.LocalStrings
import dev.velum.app.i18n.countText
import dev.velum.app.platform.ChatGptOAuthLauncher
import dev.velum.app.ui.components.AiProviderBrand
import dev.velum.app.ui.components.BlackButton
import dev.velum.app.ui.components.BrandedProviderPill
import dev.velum.app.ui.components.ChatGptSignInButton
import dev.velum.app.ui.components.ChevronRow
import dev.velum.app.ui.components.ModePill
import dev.velum.app.ui.components.OutlineActionButton
import dev.velum.app.ui.components.OutlineButton
import dev.velum.app.ui.components.ProviderBrandBadge
import dev.velum.app.ui.components.ScreenTopBar
import dev.velum.app.ui.components.SectionLabel
import dev.velum.app.ui.components.SettingsSkeleton
import dev.velum.app.ui.components.VelumCard
import dev.velum.app.ui.components.detectProviderBrand
import dev.velum.app.ui.motion.Motion
import dev.velum.app.ui.theme.VelumAccentSubtle
import dev.velum.app.ui.theme.VelumBg
import dev.velum.app.ui.theme.VelumBlack
import dev.velum.app.ui.theme.VelumDivider
import dev.velum.app.ui.theme.VelumInk
import dev.velum.app.ui.theme.VelumInkSecondary
import dev.velum.app.ui.theme.VelumOnBlack
import dev.velum.app.ui.theme.VelumOnWarningContainer
import dev.velum.app.ui.theme.VelumPositive
import dev.velum.app.ui.theme.VelumCaution
import dev.velum.app.ui.theme.VelumShapes
import dev.velum.app.ui.theme.VelumSurface
import dev.velum.app.ui.theme.velumType
import dev.velum.core.model.AiModelInfo
import dev.velum.core.settings.AiApiTask
import dev.velum.core.settings.ApiEndpointProfile
import dev.velum.core.settings.ApiModelResolver
import dev.velum.core.settings.ApiProtocolMode
import dev.velum.core.settings.ApiProviderPreset
import dev.velum.core.settings.SettingsRepository
import dev.velum.core.settings.TaskModelBinding

private data class ProviderSetupDraft(
    val existingProfileId: String?,
    val brand: AiProviderBrand,
    val name: String,
    val baseUrl: String,
    val protocol: ApiProtocolMode,
    val allowCustomProtocol: Boolean,
    val hasExistingKey: Boolean,
    val keyPlaceholder: String,
)

private fun isLocalEndpoint(url: String): Boolean {
    val lower = url.trim().lowercase()
    return lower.startsWith("http://localhost") ||
        lower.startsWith("http://127.0.0.1") ||
        lower.startsWith("http://10.0.2.2")
}

/** OpenAI-compatible & Anthropic-compatible BYO APIs (official + custom endpoints) — no Velum account. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ApiSettingsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onAiProcessing: () -> Unit = {},
    onModelManager: () -> Unit = {},
) {
    val strings = LocalStrings.current
    val viewModel = container.settingsViewModel
    val settings by viewModel.settings.collectAsState()
    val ui by viewModel.ui.collectAsState()
    val chatGptSession by viewModel.chatGptSession.collectAsState()
    val loadState by container.settingsRepository.loadState.collectAsState()
    var confirmClearAllKeys by remember { mutableStateOf(false) }
    if (loadState != dev.velum.core.settings.SettingsLoadState.Ready) {
        Column(Modifier.fillMaxSize().background(VelumBg)) {
            ScreenTopBar(strings.aiProvider, onBack = onBack)
            if (loadState == dev.velum.core.settings.SettingsLoadState.Unavailable) {
                Text(strings.ux.secureStorageUnavailable, modifier = Modifier.padding(20.dp), color = VelumInk)
                OutlineButton(strings.ux.retryProcessing, { viewModel.reloadSettings() }, Modifier.padding(20.dp))
            } else {
                SettingsSkeleton()
            }
        }
        return
    }

    val profiles = settings.profiles.ifEmpty {
        listOf(
            ApiEndpointProfile(
                id = ApiModelResolver.DEFAULT_PROFILE_ID,
                name = ApiModelResolver.DEFAULT_PROFILE_NAME,
                baseUrl = settings.baseUrl,
            ),
        )
    }
    val activeId = settings.activeProfileId ?: profiles.first().id
    var selectedProfileId by remember(activeId) { mutableStateOf(activeId) }
    val selectedProfile = profiles.firstOrNull { it.id == selectedProfileId } ?: profiles.first()
    var activeDraft by remember { mutableStateOf<ProviderSetupDraft?>(null) }
    var modelQuery by remember { mutableStateOf("") }

    fun openPresetDraft(preset: ApiProviderPreset, brand: AiProviderBrand, keyHint: String) {
        val isCustom = preset == ApiProviderPreset.CustomOpenAi || preset == ApiProviderPreset.CustomAnthropic
        val matchingExisting = if (isCustom) {
            null
        } else {
            profiles.firstOrNull { p ->
                p.protocol != ApiProtocolMode.ChatGptOAuth &&
                    detectProviderBrand(p.protocol, p.baseUrl, p.name) == brand
            }
        }
        activeDraft = if (matchingExisting != null) {
            ProviderSetupDraft(
                existingProfileId = matchingExisting.id,
                brand = brand,
                name = matchingExisting.name,
                baseUrl = matchingExisting.baseUrl,
                protocol = matchingExisting.protocol,
                allowCustomProtocol = false,
                hasExistingKey = matchingExisting.id in settings.configuredProfileIds,
                keyPlaceholder = keyHint,
            )
        } else {
            ProviderSetupDraft(
                existingProfileId = null,
                brand = brand,
                name = preset.defaultName,
                baseUrl = preset.defaultBaseUrl,
                protocol = preset.protocol,
                allowCustomProtocol = isCustom,
                hasExistingKey = false,
                keyPlaceholder = keyHint,
            )
        }
    }

    fun openEditDraft(profile: ApiEndpointProfile) {
        val brand = detectProviderBrand(profile.protocol, profile.baseUrl, profile.name)
        val keyHint = when (brand) {
            AiProviderBrand.OpenAi -> "sk-..."
            AiProviderBrand.Anthropic -> "sk-ant-..."
            AiProviderBrand.Gemini -> "AIza..."
            else -> "API key"
        }
        activeDraft = ProviderSetupDraft(
            existingProfileId = profile.id,
            brand = brand,
            name = profile.name,
            baseUrl = profile.baseUrl,
            protocol = profile.protocol,
            allowCustomProtocol = brand == AiProviderBrand.Custom || profile.id == ApiModelResolver.DEFAULT_PROFILE_ID,
            hasExistingKey = profile.id in settings.configuredProfileIds,
            keyPlaceholder = keyHint,
        )
    }

    fun taskLabel(task: AiApiTask): String = when (task) {
        AiApiTask.Transcription -> strings.settingsUi.modelForTranscription
        AiApiTask.Diarization -> strings.settingsUi.modelForDiarization
        AiApiTask.Summary -> strings.settingsUi.modelForSummaries
        AiApiTask.Ask -> strings.settingsUi.modelForAsk
        AiApiTask.AutoTitle -> strings.settingsUi.modelForAutoTitle
        AiApiTask.Translation -> strings.settingsUi.modelForTranslation
        AiApiTask.AutoFlow -> strings.settingsUi.modelForAutoFlow
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(VelumBg)
    ) {
        ScreenTopBar(strings.aiProvider, onBack = onBack)
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(Modifier.height(8.dp))
            ChevronRow(strings.aiProcessing, onAiProcessing)
            ChevronRow(strings.modelManager, onModelManager, showDivider = false)
            Spacer(Modifier.height(16.dp))
            if (ChatGptOAuthLauncher.isSupported) {
                SectionLabel("Sign in with ChatGPT")
                VelumCard(modifier = Modifier.padding(horizontal = 20.dp)) {
                    val activeSession = chatGptSession
                    if (activeSession?.isSignedIn == true) {
                        Text(
                            text = activeSession.email ?: activeSession.displayName ?: "ChatGPT Connected",
                            style = MaterialTheme.typography.titleMedium,
                            color = VelumInk,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Connected · ${activeSession.activeModel ?: settings.chatModel ?: "gpt-5-mini"}",
                            style = velumType().monoMeta,
                            color = VelumPositive,
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            BlackButton(
                                text = strings.refreshModels,
                                onClick = { viewModel.refreshModels(dev.velum.core.integrations.ChatGptOAuth.PROFILE_ID) },
                                modifier = Modifier.weight(1f),
                                enabled = !ui.refreshing,
                            )
                            OutlineButton(
                                text = "Sign out",
                                onClick = { viewModel.signOutChatGpt() },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    } else {
                        Text(
                            "Use your ChatGPT subscription directly — no API key copy-paste required.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = VelumInkSecondary,
                        )
                        Spacer(Modifier.height(12.dp))
                        ChatGptSignInButton(
                            onClick = { viewModel.signInWithChatGpt() },
                            loading = ui.chatGptSigningIn,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            Text(
                strings.settingsUi.apiHint,
                color = VelumInkSecondary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            Spacer(Modifier.height(16.dp))
            SectionLabel(strings.settingsUi.endpointProfiles)
            profiles.forEach { profile ->
                val selected = profile.id == selectedProfileId
                val cardBorder by animateColorAsState(
                    targetValue = if (selected) VelumBlack else VelumDivider,
                    animationSpec = Motion.tweenOut(Motion.ToggleMs),
                    label = "profileBorder",
                )
                val protocolBadge = when (profile.protocol) {
                    ApiProtocolMode.ChatGptOAuth -> "ChatGPT OAuth"
                    ApiProtocolMode.AnthropicCompatible -> "Anthropic API"
                    ApiProtocolMode.OpenAiCompatible -> if (profile.baseUrl.contains("generativelanguage.googleapis.com")) "Gemini API" else "OpenAI API"
                }
                val brand = detectProviderBrand(profile.protocol, profile.baseUrl, profile.name)
                val isOAuth = profile.protocol == ApiProtocolMode.ChatGptOAuth
                val isConfigured = if (isOAuth) {
                    chatGptSession?.isSignedIn == true
                } else {
                    profile.id in settings.configuredProfileIds
                }
                val statusLabel = when {
                    isOAuth && isConfigured -> "Connected"
                    isConfigured -> "Key saved"
                    isLocalEndpoint(profile.baseUrl) -> "Local"
                    else -> "Needs key"
                }
                val statusColor = if (isConfigured || isLocalEndpoint(profile.baseUrl)) VelumPositive else VelumCaution
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) VelumSurface else VelumBg)
                        .border(if (selected) 1.5.dp else 1.dp, cardBorder, RoundedCornerShape(12.dp))
                        .clickable {
                            selectedProfileId = profile.id
                            viewModel.setActiveProfile(profile.id)
                        }
                        .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ProviderBrandBadge(brand = brand)
                    Column(Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(profile.name, style = MaterialTheme.typography.titleMedium, color = VelumInk)
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(VelumAccentSubtle)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    protocolBadge,
                                    color = VelumInkSecondary,
                                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.2.sp),
                                )
                            }
                        }
                        Text(profile.baseUrl, style = velumType().monoMeta, maxLines = 1)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = statusLabel,
                            color = statusColor,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    if (selected) {
                        Icon(Icons.Outlined.Check, contentDescription = null, tint = VelumInk, modifier = Modifier.size(18.dp))
                    }
                    if (!isOAuth) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.Button) { openEditDraft(profile) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Outlined.Edit,
                                contentDescription = strings.edit,
                                tint = VelumInkSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            SectionLabel("Configure a provider")
            Text(
                "Tap a provider to enter its API key or endpoint URL. Profiles are only saved once you confirm.",
                color = VelumInkSecondary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BrandedProviderPill(AiProviderBrand.OpenAi, "OpenAI", onClick = {
                    openPresetDraft(ApiProviderPreset.OpenAi, AiProviderBrand.OpenAi, "sk-...")
                })
                BrandedProviderPill(AiProviderBrand.Anthropic, "Anthropic", onClick = {
                    openPresetDraft(ApiProviderPreset.Anthropic, AiProviderBrand.Anthropic, "sk-ant-...")
                })
                BrandedProviderPill(AiProviderBrand.Gemini, "Gemini", onClick = {
                    openPresetDraft(ApiProviderPreset.Gemini, AiProviderBrand.Gemini, "AIza...")
                })
                BrandedProviderPill(AiProviderBrand.Custom, "Custom OpenAI", onClick = {
                    openPresetDraft(ApiProviderPreset.CustomOpenAi, AiProviderBrand.Custom, "sk-... (optional for localhost)")
                })
                BrandedProviderPill(AiProviderBrand.Custom, "Custom Anthropic", onClick = {
                    openPresetDraft(ApiProviderPreset.CustomAnthropic, AiProviderBrand.Custom, "sk-ant-...")
                })
            }
            Spacer(Modifier.height(20.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(strings.refreshModels, style = MaterialTheme.typography.titleMedium, color = VelumInk)
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, VelumDivider, RoundedCornerShape(10.dp))
                        .clickable(enabled = !ui.refreshing) { viewModel.refreshModels(selectedProfile.id) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (ui.refreshing) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Outlined.Refresh, contentDescription = strings.refreshModels, tint = VelumInk)
                    }
                }
            }
            when {
                ui.message?.startsWith("loaded:") == true -> {
                    val count = ui.message!!.removePrefix("loaded:")
                    Text(
                        countText(count.toIntOrNull() ?: 0, strings.settingsUi.modelsLoadedFormatOne, strings.settingsUi.modelsLoadedFormat),
                        color = VelumInk,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .padding(20.dp, 8.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                ui.error != null -> {
                    val mapped = modelsRefreshErrorText(ui.errorStatus, strings)
                    Text(
                        mapped,
                        color = VelumOnWarningContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .padding(20.dp, 8.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            var showAdvancedRouting by remember { mutableStateOf(false) }
            val isPt = strings.localeTag.startsWith("pt", ignoreCase = true)
            Text(
                strings.settingsUi.diarizationApiLocalOnly,
                color = VelumInkSecondary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            Spacer(Modifier.height(8.dp))
            OutlineButton(
                text = if (showAdvancedRouting) {
                    if (isPt) "Ocultar roteamento avançado por tarefa" else "Hide per-task model routing"
                } else {
                    if (isPt) "Avançado: escolher modelos por tarefa" else "Advanced: models by task"
                },
                onClick = { showAdvancedRouting = !showAdvancedRouting },
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            if (showAdvancedRouting) {
                Spacer(Modifier.height(12.dp))
                SectionLabel(strings.settingsUi.modelsByTask)
                if (settings.cachedModelsByProfile.values.any { it.isNotEmpty() }) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = modelQuery,
                        onValueChange = { modelQuery = it },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                        label = { Text(strings.settingsUi.modelSearchHint) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                    )
                }
                AiApiTask.entries.forEach { task ->
                    TaskBindingEditor(
                        task = task,
                        title = taskLabel(task),
                        binding = settings.taskBindings[task.name] ?: TaskModelBinding(),
                        profiles = profiles,
                        fallbackProfileId = selectedProfile.id,
                        modelsByProfile = settings.cachedModelsByProfile,
                        modelQuery = modelQuery,
                        onBind = viewModel::setTaskBinding,
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            OutlineActionButton(
                text = "Clear all API keys & sessions",
                onClick = { confirmClearAllKeys = true },
                destructive = true,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            Spacer(Modifier.height(40.dp))
        }
    }

    activeDraft?.let { draft ->
        ProviderSetupSheet(
            draft = draft,
            onDismiss = { activeDraft = null },
            onSave = { name, url, proto, key ->
                viewModel.saveProviderProfile(
                    existingProfileId = draft.existingProfileId,
                    name = name,
                    baseUrl = url,
                    protocol = proto,
                    apiKey = key.takeIf { it.isNotBlank() },
                    autoActivateAndFetch = true,
                ) { savedId ->
                    selectedProfileId = savedId
                }
                activeDraft = null
            },
            onClearKey = if (draft.existingProfileId != null && draft.hasExistingKey) {
                {
                    viewModel.setProfileApiKey(draft.existingProfileId, "")
                    activeDraft = null
                }
            } else {
                null
            },
            onDelete = if (draft.existingProfileId != null && draft.existingProfileId != ApiModelResolver.DEFAULT_PROFILE_ID) {
                {
                    viewModel.deleteProfile(draft.existingProfileId)
                    selectedProfileId = ApiModelResolver.DEFAULT_PROFILE_ID
                    activeDraft = null
                }
            } else {
                null
            },
        )
    }

    if (confirmClearAllKeys) {
        AlertDialog(
            onDismissRequest = { confirmClearAllKeys = false },
            title = { Text("Clear all AI keys?") },
            text = { Text("Removes every saved BYOK API key and signs out of ChatGPT on this device.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearAllKeys = false
                        viewModel.clearAllApiKeys()
                    },
                ) { Text("Clear all") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAllKeys = false }) { Text(strings.cancel) }
            },
        )
    }
}

@Composable
internal fun TaskBindingEditor(
    task: AiApiTask,
    title: String,
    binding: TaskModelBinding,
    profiles: List<ApiEndpointProfile>,
    fallbackProfileId: String,
    modelsByProfile: Map<String, List<AiModelInfo>>,
    modelQuery: String,
    onBind: (AiApiTask, TaskModelBinding) -> Unit,
) {
    val strings = LocalStrings.current
    val selectedModel = binding.modelId
    val boundProfileId = binding.profileId ?: fallbackProfileId
    val filteredModels = profileModelChoices(modelsByProfile, boundProfileId, modelQuery)
    var manual by remember(task.name, boundProfileId, selectedModel) { mutableStateOf(selectedModel.orEmpty()) }
    Spacer(Modifier.height(12.dp))
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = VelumInk,
        modifier = Modifier.padding(horizontal = 20.dp),
    )
    ChevronRow(
        strings.settingsUi.endpointProfile,
        {
            val idx = profiles.indexOfFirst { it.id == boundProfileId }.coerceAtLeast(0)
            val next = profiles[(idx + 1) % profiles.size]
            onBind(task, binding.copy(profileId = next.id))
        },
        value = profiles.firstOrNull { it.id == boundProfileId }?.name
            ?: profiles.firstOrNull()?.name.orEmpty(),
    )
    if (filteredModels.isNotEmpty()) {
        TaskModelPicker(
            title = strings.settingsUi.modelManualId,
            selectedId = selectedModel,
            models = filteredModels,
            onSelect = { modelId ->
                onBind(task, binding.copy(profileId = boundProfileId, modelId = modelId))
            },
        )
    } else {
        ManualModelField(
            label = title,
            value = manual,
            onValueChange = { manual = it },
            onSave = {
                onBind(
                    task,
                    binding.copy(
                        profileId = boundProfileId,
                        modelId = manual.trim().ifBlank { null },
                    ),
                )
            },
        )
    }
}

internal fun profileModelChoices(
    modelsByProfile: Map<String, List<AiModelInfo>>,
    profileId: String,
    query: String,
): List<AiModelInfo> {
    val q = query.trim()
    return modelsByProfile[profileId].orEmpty().filter {
        q.isEmpty() || it.id.contains(q, ignoreCase = true) ||
            it.ownedBy?.contains(q, ignoreCase = true) == true
    }
}

@Composable
internal fun TaskModelPicker(
    title: String,
    selectedId: String?,
    models: List<AiModelInfo>,
    onSelect: (String) -> Unit,
) {
    Column(Modifier.padding(bottom = 12.dp)) {
        SectionLabel(title)
        models.take(24).forEach { model ->
            val selected = model.id == selectedId
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) VelumSurface else VelumBg)
                    .border(1.dp, if (selected) VelumBlack else VelumDivider, RoundedCornerShape(10.dp))
                    .selectable(selected = selected, role = Role.RadioButton) { onSelect(model.id) }
                    .heightIn(min = 48.dp)
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(model.id, style = velumType().monoLabel, color = VelumInk)
                    model.ownedBy?.let { Text(it, color = VelumInkSecondary, style = MaterialTheme.typography.bodySmall) }
                }
                Box(
                    Modifier
                        .size(20.dp)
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
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ManualModelField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    onSave: () -> Unit,
) {
    val strings = LocalStrings.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
        label = { Text(label) },
        singleLine = true,
        shape = RoundedCornerShape(10.dp),
    )
    BlackButton(
        strings.save,
        onSave,
        Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        enabled = value.isNotBlank(),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProviderSetupSheet(
    draft: ProviderSetupDraft,
    onDismiss: () -> Unit,
    onSave: (name: String, baseUrl: String, protocol: ApiProtocolMode, apiKey: String) -> Unit,
    onClearKey: (() -> Unit)?,
    onDelete: (() -> Unit)?,
) {
    val strings = LocalStrings.current
    var name by remember(draft) { mutableStateOf(draft.name) }
    var baseUrl by remember(draft) { mutableStateOf(draft.baseUrl) }
    var protocol by remember(draft) { mutableStateOf(draft.protocol) }
    var apiKey by remember(draft) { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var showEndpointFields by remember(draft) { mutableStateOf(draft.allowCustomProtocol) }
    val isPt = strings.localeTag.startsWith("pt", ignoreCase = true)

    val isNew = draft.existingProfileId == null
    val localEndpoint = isLocalEndpoint(baseUrl)
    val canSave = baseUrl.isNotBlank() && (!isNew || apiKey.isNotBlank() || localEndpoint)
    val saveLabel = when {
        apiKey.isNotBlank() -> if (isPt) "Conectar e buscar modelos" else "Connect & fetch models"
        isNew && localEndpoint -> if (isPt) "Salvar endpoint local" else "Save local endpoint"
        else -> strings.save
    }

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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ProviderBrandBadge(brand = draft.brand)
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (isNew) "Connect ${draft.name}" else "Edit ${draft.name}",
                        style = MaterialTheme.typography.titleLarge,
                        color = VelumInk,
                    )
                    Text(
                        text = if (draft.hasExistingKey) "API key saved securely on device" else "Stored only in this device's secure vault",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (draft.hasExistingKey) VelumPositive else VelumInkSecondary,
                    )
                }
            }

            if (showEndpointFields) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(strings.settingsUi.profileName) },
                    singleLine = true,
                    shape = VelumShapes.Input,
                )

                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(strings.baseUrl) },
                    singleLine = true,
                    shape = VelumShapes.Input,
                )
            } else {
                TextButton(onClick = { showEndpointFields = true }) {
                    Text(
                        if (isPt) "Personalizar nome ou URL do endpoint" else "Customize profile name or endpoint URL",
                        color = VelumInkSecondary,
                    )
                }
            }

            if (draft.allowCustomProtocol) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ModePill(
                        label = "OpenAI API",
                        selected = protocol == ApiProtocolMode.OpenAiCompatible,
                        onClick = { protocol = ApiProtocolMode.OpenAiCompatible },
                        modifier = Modifier.weight(1f),
                    )
                    ModePill(
                        label = "Anthropic API",
                        selected = protocol == ApiProtocolMode.AnthropicCompatible,
                        onClick = { protocol = ApiProtocolMode.AnthropicCompatible },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                modifier = Modifier.fillMaxWidth(),
                label = {
                    Text(
                        if (draft.hasExistingKey) "${strings.apiKey} (leave blank to keep saved)" else strings.apiKey,
                    )
                },
                placeholder = { Text(draft.keyPlaceholder, color = VelumInkSecondary) },
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clickable(role = Role.Button) { showKey = !showKey }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (showKey) strings.settingsUi.hide else strings.settingsUi.show,
                            style = MaterialTheme.typography.labelMedium,
                            color = VelumInkSecondary,
                        )
                    }
                },
                shape = VelumShapes.Input,
            )

            if (isNew && apiKey.isBlank() && !localEndpoint) {
                Text(
                    "Enter an API key to save this provider profile.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VelumInkSecondary,
                )
            }

            BlackButton(
                text = saveLabel,
                onClick = { onSave(name, baseUrl, protocol, apiKey) },
                enabled = canSave,
            )

            if (onClearKey != null || onDelete != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (onClearKey != null) {
                        OutlineButton(
                            text = "Clear key",
                            onClick = onClearKey,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (onDelete != null) {
                        OutlineActionButton(
                            text = strings.settingsUi.deleteProfile,
                            onClick = onDelete,
                            destructive = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Localized text for a failed model refresh; the raw error (English, or a provider's) is never shown. */
internal fun modelsRefreshErrorText(errorStatus: Int?, strings: dev.velum.app.i18n.Strings): String = when (errorStatus) {
    401, 403 -> strings.settingsUi.modelsErrorUnauthorized
    404 -> strings.settingsUi.modelsErrorNotFound
    -1 -> strings.settingsUi.modelsErrorBadUrl
    dev.velum.app.ui.MISSING_API_KEY_STATUS -> strings.added.processingFailedApiKey
    else -> strings.settingsUi.modelsErrorGeneric
}

