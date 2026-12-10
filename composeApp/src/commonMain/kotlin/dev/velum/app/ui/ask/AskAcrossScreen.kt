package dev.velum.app.ui.ask

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.velum.ai.local.LocalModelKind
import dev.velum.ai.local.LocalModelStatus
import dev.velum.ai.pipeline.AskAcrossRecordings
import dev.velum.app.di.AppContainer
import dev.velum.app.i18n.LocalStrings
import dev.velum.app.platform.ChatGptOAuthLauncher
import dev.velum.app.ui.brand.VelumBrandIcons
import dev.velum.app.ui.components.AiProviderBrand
import dev.velum.app.ui.components.ChatGptSignInButton
import dev.velum.app.ui.components.OutlineButton
import dev.velum.app.ui.components.VelumCard
import dev.velum.app.ui.components.detectProviderBrand
import dev.velum.app.ui.components.providerBrandIcon
import dev.velum.app.ui.markdown.MarkdownPreview
import dev.velum.app.ui.motion.Motion
import dev.velum.app.ui.motion.PulsingDots
import dev.velum.app.ui.theme.VelumAccentSubtle
import dev.velum.app.ui.theme.VelumAiCyan
import dev.velum.app.ui.theme.VelumAiPurple
import dev.velum.app.ui.theme.VelumBg
import dev.velum.app.ui.theme.VelumBlack
import dev.velum.app.ui.theme.VelumDestructive
import dev.velum.app.ui.theme.VelumDivider
import dev.velum.app.ui.theme.VelumInk
import dev.velum.app.ui.theme.VelumInkSecondary
import dev.velum.app.ui.theme.VelumOnBlack
import dev.velum.app.ui.theme.VelumShapes
import dev.velum.app.ui.theme.VelumSurface
import dev.velum.app.ui.theme.velumType
import dev.velum.core.model.ComputeMode
import dev.velum.core.settings.ApiProtocolMode
import dev.velum.core.skills.AiSkillScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AskAcrossScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenCitation: (recordingId: String, offsetSeconds: Long) -> Unit,
    /** Optional pre-filled Q&A for marketing / screenshot fixtures. */
    previewAnswer: AskAcrossRecordings.Answer? = null,
    initialQuestion: String = "",
    onOpenApiSettings: (() -> Unit)? = null,
    onOpenModelManager: (() -> Unit)? = null,
    onManageSkills: (() -> Unit)? = null,
) {
    val strings = LocalStrings.current
    val scope = rememberCoroutineScope()
    val recordings by remember(container) { container.repository.observeRecordings() }.collectAsState(emptyList())
    val settings by container.settingsViewModel.settings.collectAsState()
    val allSkills by container.settingsRepository.aiSkills.collectAsState()
    val askSkills = remember(allSkills) { allSkills.filter { it.appliesTo(AiSkillScope.Ask) } }
    val settingsUi by container.settingsViewModel.ui.collectAsState()
    val chatGptSession by container.settingsViewModel.chatGptSession.collectAsState()
    val localModels by container.localModelManager.states.collectAsState()

    val readyLocalLlm = localModels.firstOrNull {
        it.spec.kind == LocalModelKind.Llm && it.status == LocalModelStatus.Ready
    }
    val activeProfile = settings.profiles.firstOrNull { it.id == settings.activeProfileId }
        ?: settings.profiles.firstOrNull()
    val hasCloudReady = (chatGptSession?.isSignedIn == true) || settings.hasApiKey
    val hasAnyAiReady = hasCloudReady || readyLocalLlm != null

    val providerPillLabel = when {
        chatGptSession?.isSignedIn == true && activeProfile?.protocol == ApiProtocolMode.ChatGptOAuth ->
            "ChatGPT · ${chatGptSession?.activeModel ?: settings.chatModel ?: "gpt-5-mini"}"
        settings.summaryMode == ComputeMode.Api && settings.hasApiKey && activeProfile != null ->
            "${activeProfile.name} · ${settings.chatModel ?: "API"}"
        readyLocalLlm != null -> "Local · ${readyLocalLlm.spec.displayName}"
        else -> "Set up AI"
    }

    val providerPillIcon = when {
        chatGptSession?.isSignedIn == true && activeProfile?.protocol == ApiProtocolMode.ChatGptOAuth ->
            providerBrandIcon(AiProviderBrand.OpenAi)
        settings.summaryMode == ComputeMode.Api && settings.hasApiKey && activeProfile != null ->
            providerBrandIcon(detectProviderBrand(activeProfile.protocol, activeProfile.baseUrl, activeProfile.name))
        readyLocalLlm != null -> providerBrandIcon(AiProviderBrand.Local)
        else -> VelumBrandIcons.VelumAi
    }

    var question by remember { mutableStateOf(initialQuestion) }
    var lastAsked by remember { mutableStateOf<String?>(if (previewAnswer != null) initialQuestion else null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var answer by remember { mutableStateOf(previewAnswer) }
    var askJob by remember { mutableStateOf<Job?>(null) }

    fun submitQuestion(prompt: String) {
        val trimmed = prompt.trim()
        if (busy || trimmed.isEmpty()) return
        question = ""
        lastAsked = trimmed
        busy = true
        error = null
        askJob = scope.launch {
            try {
                answer = container.askAcross.ask(trimmed)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (t: Exception) {
                error = t.message?.takeIf { it.isNotBlank() } ?: strings.ux.genericError
            } finally {
                busy = false
                askJob = null
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(VelumBg),
    ) {
        // Slim AI Assistant Top Bar with active provider pill (modeled on Vezuna's ChatTopBar)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 20.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = strings.ux.back,
                    tint = VelumInk,
                    modifier = Modifier.size(22.dp),
                )
            }
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(VelumAiPurple, VelumAiCyan))),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = VelumBrandIcons.VelumAi,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = strings.ux.askAcrossTitle,
                    style = MaterialTheme.typography.titleLarge,
                    color = VelumInk,
                    modifier = Modifier.semantics { heading() },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(VelumAccentSubtle)
                        .border(1.dp, VelumDivider, RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button) {
                            if (readyLocalLlm != null && !hasCloudReady) {
                                (onOpenModelManager ?: onOpenApiSettings)?.invoke()
                            } else {
                                (onOpenApiSettings ?: onOpenModelManager)?.invoke()
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = providerPillIcon,
                        contentDescription = null,
                        tint = VelumInk,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = providerPillLabel,
                        style = velumType().monoMeta,
                        color = VelumInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .animateContentSize(Motion.contentSizeSpec()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Quick Connect Card when no Cloud or Local LLM is configured yet
            if (!hasAnyAiReady && previewAnswer == null) {
                VelumCard {
                    Text(
                        "Connect AI for your recordings",
                        style = MaterialTheme.typography.titleMedium,
                        color = VelumInk,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Sign in with ChatGPT, bring your own OpenAI / Anthropic / Gemini key, or download an on-device model.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = VelumInkSecondary,
                    )
                    Spacer(Modifier.height(14.dp))
                    if (ChatGptOAuthLauncher.isSupported) {
                        ChatGptSignInButton(
                            onClick = { container.settingsViewModel.signInWithChatGpt() },
                            loading = settingsUi.chatGptSigningIn,
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (onOpenApiSettings != null) {
                            OutlineButton(
                                text = "BYOK API keys",
                                onClick = onOpenApiSettings,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (onOpenModelManager != null) {
                            OutlineButton(
                                text = "Local models",
                                onClick = onOpenModelManager,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            if (recordings.isEmpty() && previewAnswer == null) {
                VelumCard {
                    Text(
                        strings.ux.askAcrossLibraryEmpty,
                        style = MaterialTheme.typography.bodyMedium,
                        color = VelumInkSecondary,
                    )
                }
            } else if (answer == null && !busy) {
                // Starter Prompt Cards
                Text(
                    strings.ux.askAcrossHint,
                    style = MaterialTheme.typography.bodyMedium,
                    color = VelumInkSecondary,
                )
                val starters = listOf(
                    "Summarize key decisions from my latest recordings",
                    "List all action items and owners",
                    "Draft a follow-up email from the last meeting",
                    "What open questions still need answers?",
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    starters.forEach { starter ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(VelumShapes.Card)
                                .background(VelumSurface)
                                .border(1.dp, VelumDivider, VelumShapes.Card)
                                .clickable(role = Role.Button) { submitQuestion(starter) }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                        ) {
                            Text(
                                text = starter,
                                style = MaterialTheme.typography.bodyMedium,
                                color = VelumInk,
                            )
                        }
                    }
                }
            }

            // User bubble
            lastAsked?.takeIf { it.isNotBlank() }?.let { asked ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 4.dp))
                            .background(VelumBlack)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Text(
                            text = asked,
                            style = MaterialTheme.typography.bodyMedium,
                            color = VelumOnBlack,
                        )
                    }
                }
            }

            // Streaming / Generating Bubble with Vezuna PulsingDots
            if (busy) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp))
                        .background(VelumSurface)
                        .border(1.dp, VelumDivider, RoundedCornerShape(topStart = 4.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp))
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PulsingDots(color = VelumInk)
                    Text(
                        strings.generating,
                        style = MaterialTheme.typography.bodySmall,
                        color = VelumInkSecondary,
                    )
                }
            }

            error?.let {
                Text(
                    it,
                    color = VelumDestructive,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }

            // Assistant Answer Bubble + Citations
            answer?.let { current ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp))
                        .background(VelumSurface)
                        .border(1.dp, VelumDivider, RoundedCornerShape(topStart = 4.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp))
                        .padding(16.dp),
                ) {
                    Text(
                        strings.ux.askAcrossAnswer,
                        style = MaterialTheme.typography.labelSmall,
                        color = VelumInkSecondary,
                    )
                    Spacer(Modifier.height(8.dp))
                    MarkdownPreview(current.markdown)
                }
                if (current.citations.isNotEmpty()) {
                    Text(
                        strings.ux.askAcrossSources,
                        style = MaterialTheme.typography.titleSmall,
                        color = VelumInk,
                    )
                    current.citations.forEachIndexed { index, citation ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(VelumShapes.Card)
                                .background(VelumSurface)
                                .border(1.dp, VelumDivider, VelumShapes.Card)
                                .clickable(role = Role.Button) {
                                    onOpenCitation(citation.recordingId, citation.offsetSeconds)
                                }
                                .padding(14.dp),
                        ) {
                            Text(
                                "[${index + 1}] ${citation.title} · ${citation.timestampLabel}",
                                style = MaterialTheme.typography.titleSmall,
                                color = VelumInk,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                citation.snippet,
                                style = MaterialTheme.typography.bodySmall,
                                color = VelumInkSecondary,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }

        // Live toggleable AI Skills strip
        if (askSkills.isNotEmpty() || onManageSkills != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                askSkills.take(6).forEach { skill ->
                    val enabled = skill.enabled
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (enabled) VelumBlack else VelumSurface)
                            .border(1.dp, if (enabled) VelumBlack else VelumDivider, RoundedCornerShape(999.dp))
                            .clickable(role = Role.Button) {
                                container.settingsViewModel.runStorageAction {
                                    container.settingsRepository.toggleSkill(skill.id, !enabled)
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = VelumBrandIcons.VelumAi,
                            contentDescription = null,
                            tint = if (enabled) VelumOnBlack else VelumInkSecondary,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = skill.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (enabled) VelumOnBlack else VelumInk,
                            maxLines = 1,
                        )
                    }
                }
                if (onManageSkills != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(VelumAccentSubtle)
                            .border(1.dp, VelumDivider, RoundedCornerShape(999.dp))
                            .clickable(role = Role.Button, onClick = onManageSkills)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = "+ Skills",
                            style = MaterialTheme.typography.labelSmall,
                            color = VelumInk,
                        )
                    }
                }
            }
        }

        // Pill Composer Bar (modeled on Vezuna's 26dp-radius ChatComposerBar)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(VelumSurface)
                .border(1.dp, VelumDivider, RoundedCornerShape(26.dp))
                .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BasicTextField(
                value = question,
                onValueChange = { question = it },
                enabled = !busy,
                maxLines = 4,
                cursorBrush = SolidColor(VelumInk),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = VelumInk),
                modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                decorationBox = { inner ->
                    if (question.isEmpty()) {
                        Text(
                            strings.ux.askAcrossPlaceholder,
                            style = MaterialTheme.typography.bodyMedium,
                            color = VelumInkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                },
            )
            val canSend = question.isNotBlank() && !busy
            Box(
                modifier = Modifier
                    .defaultMinSize(44.dp, 44.dp)
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (busy || canSend) VelumBlack else VelumAccentSubtle)
                    .clickable(
                        enabled = busy || canSend,
                        role = Role.Button,
                    ) {
                        if (busy) {
                            askJob?.cancel()
                        } else {
                            submitQuestion(question)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (busy) Icons.Outlined.Stop else Icons.AutoMirrored.Outlined.Send,
                    contentDescription = if (busy) strings.cancel else strings.askAiSend,
                    tint = if (busy || canSend) VelumOnBlack else VelumInkSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
