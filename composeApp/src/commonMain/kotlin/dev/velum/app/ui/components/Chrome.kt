package dev.velum.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.velum.app.i18n.LocalStrings
import dev.velum.app.ui.motion.Motion
import dev.velum.app.ui.motion.pressableScale
import dev.velum.app.ui.theme.VelumBlack
import dev.velum.app.ui.theme.VelumDestructive
import dev.velum.app.ui.theme.VelumDivider
import dev.velum.app.ui.theme.VelumInk
import dev.velum.app.ui.theme.VelumInkSecondary
import dev.velum.app.ui.theme.VelumOnBlack
import dev.velum.app.ui.theme.VelumShapes
import dev.velum.app.ui.theme.VelumSurface

@Composable
fun ScreenTopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    val strings = LocalStrings.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            onBack != null -> {
                val backCd = strings.ux.back
                // CD + onClick on one a11y node (Icon CD null) — #106.
                Box(
                    Modifier
                        .defaultMinSize(48.dp, 48.dp)
                        .clickable(onClick = onBack)
                        .clearAndSetSemantics {
                            contentDescription = backCd
                            onClick {
                                onBack()
                                true
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = null,
                        tint = VelumInk,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            onClose != null -> {
                val closeCd = strings.close
                Box(
                    Modifier
                        .defaultMinSize(48.dp, 48.dp)
                        .clickable(onClick = onClose)
                        .clearAndSetSemantics {
                            contentDescription = closeCd
                            onClick {
                                onClose()
                                true
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = null,
                        tint = VelumInk,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            else -> Spacer(Modifier.width(48.dp))
        }
        Text(
            text = title,
            color = VelumInk,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Box(modifier = Modifier.width(48.dp), contentAlignment = Alignment.CenterEnd) {
            trailing?.invoke()
        }
    }
}

@Composable
fun SectionLabel(text: String) {
    Text(
        text = text.uppercase(),
        color = VelumInkSecondary,
        style = MaterialTheme.typography.labelSmall,
        modifier = Modifier
            .padding(horizontal = 20.dp, vertical = 10.dp)
            .semantics { heading() },
    )
}

@Composable
fun SuggestionChip(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 44.dp)
            .border(1.dp, VelumDivider, VelumShapes.Pill)
            .clip(VelumShapes.Pill)
            .pressableScale(haptic = false, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = VelumInk, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun OutlineActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
) {
    val border = if (destructive) VelumDestructive else VelumDivider
    val tint = if (destructive) VelumDestructive else VelumInk
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(VelumShapes.Control)
            .border(1.dp, border, VelumShapes.Control)
            .background(VelumSurface)
            .pressableScale(haptic = true, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = tint, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun DualActionRow(
    left: String,
    right: String,
    onLeft: () -> Unit,
    onRight: () -> Unit,
    rightEnabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlineButton(left, onLeft, modifier = Modifier.weight(1f))
        BlackButton(right, onRight, modifier = Modifier.weight(1f), enabled = rightEnabled)
    }
}

@Composable
fun MetaRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = VelumInkSecondary, style = MaterialTheme.typography.bodyMedium)
        Text(value, color = VelumInk, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun EmptyState(
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val reduce = Motion.reduceMotion()
    val progress = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!reduce) {
            progress.animateTo(1f, tween(Motion.OverlayMs, easing = Motion.EaseOut))
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = progress.value
                val s = Motion.EnterScaleFrom + (1f - Motion.EnterScaleFrom) * progress.value
                scaleX = s
                scaleY = s
            }
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, color = VelumInk, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            subtitle,
            color = VelumInkSecondary,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(20.dp))
            OutlineActionButton(actionLabel, onAction)
        }
    }
}

@Composable
fun SmallEditPill(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 44.dp)
            .clip(VelumShapes.Badge)
            .background(VelumBlack)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = VelumOnBlack, style = MaterialTheme.typography.labelSmall)
    }
}
