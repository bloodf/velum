package dev.velum.app.ui.skills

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.velum.app.di.AppContainer
import dev.velum.app.i18n.LocalStrings
import dev.velum.app.platform.HapticKind
import dev.velum.app.platform.LocalHaptics
import dev.velum.app.ui.brand.VelumBrandIcons
import dev.velum.app.ui.components.BlackButton
import dev.velum.app.ui.components.EmptyState
import dev.velum.app.ui.components.ModePill
import dev.velum.app.ui.components.ScreenTopBar
import dev.velum.app.ui.components.SuggestionChip
import dev.velum.app.ui.components.VelumCard
import dev.velum.app.ui.motion.Motion
import dev.velum.app.ui.theme.VelumAccentSubtle
import dev.velum.app.ui.theme.VelumBg
import dev.velum.app.ui.theme.VelumBlack
import dev.velum.app.ui.theme.VelumDestructive
import dev.velum.app.ui.theme.VelumDivider
import dev.velum.app.ui.theme.VelumInk
import dev.velum.app.ui.theme.VelumInkSecondary
import dev.velum.app.ui.theme.VelumOnBlack
import dev.velum.app.ui.theme.VelumPositive
import dev.velum.app.ui.theme.VelumShapes
import dev.velum.app.ui.theme.VelumSurface
import dev.velum.app.ui.theme.velumType
import dev.velum.core.data.epochSecondsNow
import dev.velum.core.skills.AiSkill
import dev.velum.core.skills.AiSkillScope

private enum class SkillFilter(val label: String) {
    All("All"),
    Active("Active"),
    Custom("Custom"),
    Summary("Summaries"),
    Ask("Ask AI"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkillsScreen(
    container: AppContainer,
    onBack: () -> Unit,
) {
    val strings = LocalStrings.current
    val isPt = strings.localeTag.startsWith("pt", ignoreCase = true)
    val haptics = LocalHaptics.current
    val skills by container.settingsRepository.aiSkills.collectAsState()
    var filter by remember { mutableStateOf(SkillFilter.All) }
    var editingSkill by remember { mutableStateOf<AiSkill?>(null) }
    var showCreateSheet by remember { mutableStateOf(false) }
    var confirmDeleteSkill by remember { mutableStateOf<AiSkill?>(null) }

    val activeCount = skills.count { it.enabled }
    val filtered = remember(skills, filter) {
        when (filter) {
            SkillFilter.All -> skills
            SkillFilter.Active -> skills.filter { it.enabled }
            SkillFilter.Custom -> skills.filter { !it.builtin }
            SkillFilter.Summary -> skills.filter { it.appliesTo(AiSkillScope.Summary) }
            SkillFilter.Ask -> skills.filter { it.appliesTo(AiSkillScope.Ask) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VelumBg),
    ) {
        ScreenTopBar(
            title = if (isPt) "Skills de IA" else "AI Skills",
            onBack = onBack,
            trailing = {
                Row(
                    modifier = Modifier
                        .padding(end = 12.dp)
                        .defaultMinSize(minHeight = 40.dp)
                        .clip(VelumShapes.Pill)
                        .background(VelumBlack)
                        .clickable(role = Role.Button) {
                            haptics.perform(HapticKind.Light)
                            showCreateSheet = true
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = null,
                        tint = VelumOnBlack,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (isPt) "Nova skill" else "New skill",
                        color = VelumOnBlack,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            },
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .animateContentSize(Motion.contentSizeSpec()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            VelumCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(VelumShapes.Badge)
                            .background(VelumBlack),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = VelumBrandIcons.VelumAi,
                            contentDescription = null,
                            tint = VelumOnBlack,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (isPt) {
                                if (activeCount == 1) "1 skill ativa" else "$activeCount skills ativas"
                            } else {
                                if (activeCount == 1) "1 skill active" else "$activeCount skills active"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = VelumInk,
                        )
                        Text(
                            text = if (isPt) {
                                "Skills ativas aprimoram automaticamente os resumos e o Perguntar à IA."
                            } else {
                                "Enabled skills automatically shape recording summaries and Ask AI answers."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = VelumInkSecondary,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SkillFilter.entries.forEach { entry ->
                    ModePill(
                        label = entry.label,
                        selected = filter == entry,
                        onClick = { filter = entry },
                    )
                }
            }

            if (filtered.isEmpty()) {
                EmptyState(
                    title = if (filter == SkillFilter.Custom) "No custom skills yet" else "No matching skills",
                    subtitle = "Create a reusable AI skill with your own formatting rules, review checklist, or domain expertise.",
                    actionLabel = "Create skill",
                    onAction = { showCreateSheet = true },
                )
            } else {
                filtered.forEach { skill ->
                    SkillCard(
                        skill = skill,
                        onToggle = { enabled ->
                            haptics.perform(HapticKind.Selection)
                            container.settingsViewModel.runStorageAction {
                                container.settingsRepository.toggleSkill(skill.id, enabled)
                            }
                        },
                        onEdit = { editingSkill = skill },
                        onDuplicate = {
                            editingSkill = skill.copy(
                                id = "",
                                name = "${skill.name} (Copy)",
                                builtin = false,
                                enabled = true,
                            )
                        },
                        onDelete = if (!skill.builtin) {
                            { confirmDeleteSkill = skill }
                        } else {
                            null
                        },
                    )
                }
            }

            Spacer(Modifier.height(40.dp))
        }
    }

    if (showCreateSheet) {
        SkillEditorSheet(
            initial = null,
            onDismiss = { showCreateSheet = false },
            onSave = { name, desc, instructions, scope ->
                val newId = "skill-custom-${epochSecondsNow()}-${kotlin.random.Random.nextInt(1000, 9999)}"
                container.settingsViewModel.runStorageAction {
                    container.settingsRepository.upsertSkill(
                        AiSkill(
                            id = newId,
                            name = name,
                            description = desc,
                            instructions = instructions,
                            scope = scope,
                            enabled = true,
                            builtin = false,
                            updatedAtMs = epochSecondsNow() * 1000L,
                        ),
                    )
                }
                showCreateSheet = false
            },
        )
    }

    editingSkill?.let { target ->
        SkillEditorSheet(
            initial = target,
            onDismiss = { editingSkill = null },
            onSave = { name, desc, instructions, scope ->
                val resolvedId = target.id.ifBlank {
                    "skill-custom-${epochSecondsNow()}-${kotlin.random.Random.nextInt(1000, 9999)}"
                }
                container.settingsViewModel.runStorageAction {
                    container.settingsRepository.upsertSkill(
                        target.copy(
                            id = resolvedId,
                            name = name,
                            description = desc,
                            instructions = instructions,
                            scope = scope,
                            updatedAtMs = epochSecondsNow() * 1000L,
                        ),
                    )
                }
                editingSkill = null
            },
        )
    }

    confirmDeleteSkill?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDeleteSkill = null },
            title = { Text("Delete skill?") },
            text = { Text("Remove \"${target.name}\" from your AI skills?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = target.id
                        confirmDeleteSkill = null
                        container.settingsViewModel.runStorageAction {
                            container.settingsRepository.deleteSkill(id)
                        }
                    },
                ) { Text(strings.delete, color = VelumDestructive) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteSkill = null }) { Text(strings.cancel) }
            },
        )
    }
}

@Composable
private fun SkillCard(
    skill: AiSkill,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    val scopeLabel = when (skill.scope) {
        AiSkillScope.All -> "All AI"
        AiSkillScope.Summary -> "Summaries"
        AiSkillScope.Ask -> "Ask AI"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(VelumShapes.Card)
            .background(VelumSurface)
            .border(
                width = if (skill.enabled) 1.5.dp else 1.dp,
                color = if (skill.enabled) VelumBlack else VelumDivider,
                shape = VelumShapes.Card,
            )
            .padding(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = skill.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = VelumInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallTag(scopeLabel, accent = skill.enabled)
                    SmallTag(if (skill.builtin) "Starter" else "Custom", accent = false)
                }
            }
            Switch(
                checked = skill.enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = VelumOnBlack,
                    checkedTrackColor = VelumBlack,
                    uncheckedThumbColor = VelumInkSecondary,
                    uncheckedTrackColor = VelumAccentSubtle,
                ),
            )
        }
        if (skill.description.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = skill.description,
                style = MaterialTheme.typography.bodySmall,
                color = VelumInkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = skill.instructions,
            style = velumType().monoMeta,
            color = VelumInkSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SmallIconAction(Icons.Outlined.Edit, "Edit", onEdit)
            SmallIconAction(Icons.Outlined.ContentCopy, "Duplicate", onDuplicate)
            if (onDelete != null) {
                SmallIconAction(Icons.Outlined.DeleteOutline, "Delete", onDelete, tint = VelumDestructive)
            }
        }
    }
}

@Composable
private fun SmallTag(text: String, accent: Boolean) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (accent) VelumPositive.copy(alpha = 0.14f) else VelumAccentSubtle)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (accent) VelumPositive else VelumInkSecondary,
        )
    }
}

@Composable
private fun SmallIconAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: androidx.compose.ui.graphics.Color = VelumInkSecondary,
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SkillEditorSheet(
    initial: AiSkill?,
    onDismiss: () -> Unit,
    onSave: (name: String, description: String, instructions: String, scope: AiSkillScope) -> Unit,
) {
    val strings = LocalStrings.current
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var description by remember(initial) { mutableStateOf(initial?.description.orEmpty()) }
    var instructions by remember(initial) { mutableStateOf(initial?.instructions.orEmpty()) }
    var scope by remember(initial) { mutableStateOf(initial?.scope ?: AiSkillScope.All) }

    val quickSnippets = listOf(
        "Executive TL;DR" to "Lead with a 3-bullet Executive TL;DR before details.",
        "Action table" to "Include a Markdown table of Action Items with columns: Task | Owner | Due.",
        "Risk radar" to "List unresolved disagreements, risks, and missing information.",
        "Cite timestamps" to "Always reference exact speaker names and timestamps when quoting decisions.",
    )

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
            Text(
                text = if (initial == null || initial.id.isBlank()) "Create AI skill" else "Edit AI skill",
                style = MaterialTheme.typography.titleLarge,
                color = VelumInk,
            )

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Skill name") },
                placeholder = { Text("e.g., Product Spec Reviewer", color = VelumInkSecondary) },
                singleLine = true,
                shape = VelumShapes.Input,
            )

            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Short description (optional)") },
                placeholder = { Text("What this skill does", color = VelumInkSecondary) },
                singleLine = true,
                shape = VelumShapes.Input,
            )

            Text(
                text = "Apply to",
                style = MaterialTheme.typography.labelMedium,
                color = VelumInkSecondary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ModePill(
                    label = "All AI",
                    selected = scope == AiSkillScope.All,
                    onClick = { scope = AiSkillScope.All },
                    modifier = Modifier.weight(1f),
                )
                ModePill(
                    label = "Summaries",
                    selected = scope == AiSkillScope.Summary,
                    onClick = { scope = AiSkillScope.Summary },
                    modifier = Modifier.weight(1f),
                )
                ModePill(
                    label = "Ask AI",
                    selected = scope == AiSkillScope.Ask,
                    onClick = { scope = AiSkillScope.Ask },
                    modifier = Modifier.weight(1f),
                )
            }

            OutlinedTextField(
                value = instructions,
                onValueChange = { instructions = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp),
                label = { Text("Skill instructions") },
                placeholder = {
                    Text(
                        "Write clear rules the AI must follow when this skill is enabled...",
                        color = VelumInkSecondary,
                    )
                },
                shape = VelumShapes.Input,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                quickSnippets.forEach { (label, snippet) ->
                    SuggestionChip("+ $label") {
                        instructions = if (instructions.isBlank()) snippet else "$instructions\n$snippet"
                    }
                }
            }

            BlackButton(
                text = strings.save,
                onClick = { onSave(name.trim(), description.trim(), instructions.trim(), scope) },
                enabled = name.isNotBlank() && instructions.isNotBlank(),
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
