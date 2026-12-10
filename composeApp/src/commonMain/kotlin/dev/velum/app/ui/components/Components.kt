package dev.velum.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.velum.app.platform.HapticKind
import dev.velum.app.platform.LocalHaptics
import dev.velum.app.ui.motion.Motion
import dev.velum.app.ui.motion.ShimmerBox
import dev.velum.app.ui.theme.VelumAccentSubtle
import dev.velum.app.ui.theme.VelumAiCyan
import dev.velum.app.ui.theme.VelumAiPurple
import dev.velum.app.ui.theme.VelumBlack
import dev.velum.app.ui.theme.VelumDisabledFill
import dev.velum.app.ui.theme.VelumDivider
import dev.velum.app.ui.theme.VelumInk
import dev.velum.app.ui.theme.VelumInkSecondary
import dev.velum.app.ui.theme.VelumOnBlack
import dev.velum.app.ui.theme.VelumOnDisabled
import dev.velum.app.ui.theme.VelumShapes
import dev.velum.app.ui.theme.VelumSurface

@Composable
fun BlackButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val fill by animateColorAsState(
        targetValue = if (enabled) VelumBlack else VelumDisabledFill,
        animationSpec = Motion.tweenOut(Motion.ToggleMs),
        label = "blackButtonFill",
    )
    val label by animateColorAsState(
        targetValue = if (enabled) VelumOnBlack else VelumOnDisabled,
        animationSpec = Motion.tweenOut(Motion.ToggleMs),
        label = "blackButtonLabel",
    )
    val haptics = LocalHaptics.current
    // Plain clickable + clearAndSetSemantics — pressableScale's trailing
    // graphicsLayer splits the a11y node under R8 so Skip/hub rows vanish
    // from UiAutomator (#106 device walk).
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(VelumShapes.Control)
            .background(fill)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    haptics.perform(HapticKind.Light)
                    onClick()
                },
            )
            .clearAndSetSemantics {
                contentDescription = text
                role = Role.Button
                if (enabled) {
                    onClick {
                        onClick()
                        true
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = label,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
fun OutlineButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: ImageVector? = null,
    enabled: Boolean = true,
    /** Non-null marks a choice in a single-select group: true draws the active style and sets semantics `selected`. */
    selected: Boolean? = null,
) {
    val haptics = LocalHaptics.current
    val borderColor by animateColorAsState(
        targetValue = if (selected == true) VelumInk else VelumDivider,
        animationSpec = Motion.tweenOut(Motion.ToggleMs),
        label = "outlineBorder",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(VelumShapes.Control)
            .border(
                if (selected == true) 2.dp else 1.dp,
                borderColor,
                VelumShapes.Control,
            )
            .background(VelumSurface)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    haptics.perform(HapticKind.Light)
                    onClick()
                },
            )
            .clearAndSetSemantics {
                contentDescription = text
                role = Role.Button
                if (selected != null) this.selected = selected
                if (enabled) {
                    onClick {
                        onClick()
                        true
                    }
                }
            }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (leading != null) {
            Icon(
                leading,
                contentDescription = null,
                tint = if (enabled) VelumInk else VelumInkSecondary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            color = if (enabled) VelumInk else VelumInkSecondary,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** Elevated editorial card container with subtle hairline border. */
@Composable
fun VelumCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(VelumShapes.Card)
            .background(VelumSurface)
            .border(1.dp, VelumDivider, VelumShapes.Card)
            .padding(16.dp),
        content = content,
    )
}

/** Smoothly animated selectable pill (a11y-safe: no trailing graphicsLayer after clickable). */
@Composable
fun ModePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg by animateColorAsState(
        targetValue = if (selected) VelumBlack else VelumAccentSubtle,
        animationSpec = Motion.tweenOut(Motion.ToggleMs),
        label = "modePillBg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) VelumOnBlack else VelumInk,
        animationSpec = Motion.tweenOut(Motion.ToggleMs),
        label = "modePillFg",
    )
    val border by animateColorAsState(
        targetValue = if (selected) VelumBlack else VelumDivider,
        animationSpec = Motion.tweenOut(Motion.ToggleMs),
        label = "modePillBorder",
    )
    val haptics = LocalHaptics.current
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 44.dp)
            .clip(VelumShapes.Pill)
            .background(bg)
            .border(1.dp, border, VelumShapes.Pill)
            .clickable(role = Role.RadioButton) {
                haptics.perform(HapticKind.Selection)
                onClick()
            }
            .semantics { this.selected = selected }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun ChevronRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    value: String? = null,
    valueColor: Color = VelumInkSecondary,
    titleColor: Color = VelumInk,
    showDivider: Boolean = true,
) {
    val haptics = LocalHaptics.current
    Column(modifier = modifier.fillMaxWidth()) {
        // Match HeaderIcon / TabIcon: one a11y node with CD + ACTION_CLICK.
        // pressableScale graphicsLayer after clickable hid hub row text from
        // UiAutomator on the device walk (#106).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clickable(role = Role.Button, onClick = {
                    haptics.perform(HapticKind.Light)
                    onClick()
                })
                .clearAndSetSemantics {
                    contentDescription = title
                    role = Role.Button
                    onClick {
                        onClick()
                        true
                    }
                }
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(icon, null, tint = VelumInk, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(14.dp))
            }
            Text(
                text = title,
                color = titleColor,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
                modifier = Modifier.weight(1f),
            )
            if (value != null) {
                Text(
                    text = value,
                    color = valueColor,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.width(6.dp))
            }
            Icon(
                Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                null,
                tint = VelumInkSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = if (icon != null) 56.dp else 20.dp),
                thickness = 0.5.dp,
                color = VelumDivider,
            )
        }
    }
}

@Composable
fun ToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    description: String? = null,
    showDivider: Boolean = true,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {}
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = title,
                    color = VelumInk,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
                )
                if (description != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = description,
                        color = VelumInkSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = VelumOnBlack,
                    checkedTrackColor = VelumBlack,
                    uncheckedThumbColor = VelumSurface,
                    uncheckedTrackColor = VelumDivider,
                    uncheckedBorderColor = Color.Transparent,
                ),
            )
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 20.dp),
                thickness = 0.5.dp,
                color = VelumDivider,
            )
        }
    }
}

@Composable
fun DisplayTitle(
    text: String,
    modifier: Modifier = Modifier,
    trailing: @Composable (RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.displayMedium.copy(color = VelumInk),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f, fill = false)
                .semantics { heading() },
        )
        if (trailing != null) trailing()
    }
}

@Composable
fun AiGlowFooter(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(120.dp)
            .background(
                Brush.verticalGradient(
                    listOf(Color.Transparent, VelumAiPurple.copy(alpha = 0.18f), VelumAiCyan.copy(alpha = 0.28f)),
                ),
            ),
    )
}

@Composable
fun ThinDivider(startIndent: Int = 20) {
    HorizontalDivider(
        modifier = Modifier.padding(start = startIndent.dp),
        thickness = 0.5.dp,
        color = VelumDivider,
    )
}

/** Layout-matched skeleton loader for settings and configuration screens (replaces bare spinners). */
@Composable
fun SettingsSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ShimmerBox(
            baseColor = VelumDivider,
            modifier = Modifier.fillMaxWidth(0.45f).height(14.dp),
            cornerRadius = 6.dp,
        )
        VelumCard {
            ShimmerBox(
                baseColor = VelumDivider,
                modifier = Modifier.fillMaxWidth(0.65f).height(16.dp),
                cornerRadius = 6.dp,
            )
            Spacer(Modifier.height(10.dp))
            ShimmerBox(
                baseColor = VelumDivider,
                modifier = Modifier.fillMaxWidth(0.9f).height(12.dp),
                cornerRadius = 6.dp,
            )
            Spacer(Modifier.height(14.dp))
            ShimmerBox(
                baseColor = VelumDivider,
                modifier = Modifier.fillMaxWidth().height(44.dp),
                cornerRadius = 12.dp,
            )
        }
        repeat(3) {
            ShimmerBox(
                baseColor = VelumDivider,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                cornerRadius = 12.dp,
            )
        }
    }
}
