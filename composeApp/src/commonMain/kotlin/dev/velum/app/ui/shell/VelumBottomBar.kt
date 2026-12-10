package dev.velum.app.ui.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import dev.velum.app.i18n.LocalStrings
import dev.velum.app.platform.HapticKind
import dev.velum.app.platform.LocalHaptics
import dev.velum.app.platform.supportsBackdropBlur
import dev.velum.app.ui.brand.VelumBrandIcons
import dev.velum.app.ui.motion.Motion
import dev.velum.app.ui.motion.PulsingStatusDot
import dev.velum.app.ui.theme.VelumAccentSubtle
import dev.velum.app.ui.theme.VelumAiCyan
import dev.velum.app.ui.theme.VelumAiPurple
import dev.velum.app.ui.theme.VelumBg
import dev.velum.app.ui.theme.VelumBlack
import dev.velum.app.ui.theme.VelumDestructive
import dev.velum.app.ui.theme.VelumInk
import dev.velum.app.ui.theme.VelumInkSecondary
import dev.velum.app.ui.theme.VelumOnBlack
import dev.velum.app.ui.theme.VelumSurface

enum class ShellTab { Files, Ai, Explore, Settings }

/**
 * Floating frosted glass dock with a raised center AI Orb button (modeled on Vezuna's floating dock).
 * 5 symmetrical slots: Files | Record | [Raised AI Orb] | Explore | Settings.
 * Keeps every tab R8-safe (plain clickable + clearAndSetSemantics, never trailing graphicsLayer after clickable).
 */
@Composable
fun VelumBottomBar(
    selected: ShellTab,
    fabOpen: Boolean,
    onFiles: () -> Unit,
    onExplore: () -> Unit,
    onFab: () -> Unit,
    onAi: () -> Unit = {},
    onSettings: () -> Unit = {},
    isRecording: Boolean = false,
    backdropLayer: GraphicsLayer? = null,
) {
    val strings = LocalStrings.current
    val haptics = LocalHaptics.current
    val reduce = Motion.reduceMotion()
    val isDark = VelumBg.luminance() < 0.25f
    val blurEnabled = supportsBackdropBlur() && backdropLayer != null
    val pillShape = RoundedCornerShape(28.dp)

    val glassFill = when {
        isDark && blurEnabled -> VelumSurface.copy(alpha = 0.62f)
        isDark -> VelumSurface.copy(alpha = 0.94f)
        blurEnabled -> VelumSurface.copy(alpha = 0.64f)
        else -> VelumSurface.copy(alpha = 0.94f)
    }
    val glassSheen = Brush.verticalGradient(
        colors = if (isDark) {
            listOf(Color.White.copy(alpha = 0.12f), Color.White.copy(alpha = 0.02f))
        } else {
            listOf(Color.White.copy(alpha = 0.62f), Color.White.copy(alpha = 0.10f))
        },
    )
    val glassBorder = Brush.verticalGradient(
        colors = if (isDark) {
            listOf(Color.White.copy(alpha = 0.26f), Color.White.copy(alpha = 0.08f))
        } else {
            listOf(Color.White.copy(alpha = 0.88f), Color.Black.copy(alpha = 0.12f))
        },
    )

    val selectedSlotIndex = when {
        fabOpen -> 1
        selected == ShellTab.Files -> 0
        selected == ShellTab.Explore -> 3
        selected == ShellTab.Settings -> 4
        else -> -1 // Center AI Orb is active
    }
    var pillOffsetInRoot by remember { mutableStateOf(Offset.Zero) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.5f to VelumBg.copy(alpha = 0.22f),
                    1.0f to VelumBg.copy(alpha = 0.62f),
                ),
            )
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
        ) {
            // Frosted Glass Capsule (padded top = 12.dp so the center AI Orb rises cleanly above it)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    .height(64.dp)
                    .shadow(
                        elevation = if (isDark) 10.dp else 8.dp,
                        shape = pillShape,
                        ambientColor = Color.Black.copy(alpha = 0.18f),
                        spotColor = Color.Black.copy(alpha = 0.20f),
                    )
                    .clip(pillShape)
                    .onGloballyPositioned { coords ->
                        pillOffsetInRoot = coords.positionInRoot()
                    },
            ) {
                if (blurEnabled && backdropLayer != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(VelumBg)
                            .blur(22.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
                            .drawBehind {
                                drawContext.canvas.save()
                                drawContext.canvas.translate(-pillOffsetInRoot.x, -pillOffsetInRoot.y)
                                drawLayer(backdropLayer)
                                drawContext.canvas.restore()
                            },
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(glassFill)
                        .background(glassSheen)
                        .border(1.dp, glassBorder, pillShape),
                )

                // Sliding spring active-tab pill indicator
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 6.dp),
                ) {
                    val slotWidth = maxWidth / 5f
                    val indicatorAlpha by animateFloatAsState(
                        targetValue = if (selectedSlotIndex >= 0) 1f else 0f,
                        animationSpec = if (reduce) tween(0) else tween(160, easing = Motion.EaseOut),
                        label = "dockIndicatorAlpha",
                    )
                    val targetSlot = selectedSlotIndex.coerceAtLeast(0)
                    val indicatorOffset by animateDpAsState(
                        targetValue = slotWidth * targetSlot,
                        animationSpec = if (reduce) tween(0) else spring(dampingRatio = 0.82f, stiffness = 460f),
                        label = "dockIndicatorOffset",
                    )
                    if (indicatorAlpha > 0.01f) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .offset(x = indicatorOffset)
                                .width(slotWidth)
                                .height(50.dp)
                                .padding(horizontal = 4.dp)
                                .graphicsLayer { alpha = indicatorAlpha }
                                .clip(RoundedCornerShape(22.dp))
                                .background(VelumAccentSubtle.copy(alpha = if (isDark) 0.9f else 0.85f)),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TabIcon(
                            selected = selected == ShellTab.Files && !fabOpen,
                            filled = Icons.Filled.Folder,
                            outlined = Icons.Outlined.Folder,
                            contentDescription = strings.allFiles,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onClick = {
                                haptics.perform(HapticKind.Selection)
                                onFiles()
                            },
                        )
                        RecordTabIcon(
                            active = fabOpen,
                            isRecording = isRecording,
                            contentDescription = if (fabOpen) strings.close else strings.create,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onClick = {
                                haptics.perform(HapticKind.Light)
                                onFab()
                            },
                        )
                        // Center slot reserved for the raised AI Orb protruding above the pill
                        Spacer(Modifier.weight(1f))
                        TabIcon(
                            selected = selected == ShellTab.Explore && !fabOpen,
                            filled = Icons.Filled.Apps,
                            outlined = Icons.Outlined.Apps,
                            contentDescription = strings.explore,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onClick = {
                                haptics.perform(HapticKind.Selection)
                                onExplore()
                            },
                        )
                        TabIcon(
                            selected = selected == ShellTab.Settings && !fabOpen,
                            filled = Icons.Filled.Settings,
                            outlined = Icons.Outlined.Settings,
                            contentDescription = strings.settings,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onClick = {
                                haptics.perform(HapticKind.Selection)
                                onSettings()
                            },
                        )
                    }
                }
            }

            // Raised Center AI Orb Button (protrudes 12dp above the frosted capsule)
            val aiSelected = selected == ShellTab.Ai && !fabOpen
            val aiScale by animateFloatAsState(
                targetValue = if (aiSelected) 1.07f else 1f,
                animationSpec = if (reduce) tween(0) else spring(dampingRatio = 0.70f, stiffness = 420f),
                label = "aiOrbScale",
            )
            val orbGradient = when {
                aiSelected -> Brush.linearGradient(listOf(VelumAiPurple, VelumAiCyan))
                isDark -> Brush.verticalGradient(listOf(Color(0xFFF5F5F7), Color(0xFFDADAE0)))
                else -> Brush.verticalGradient(listOf(Color(0xFF141416), Color(0xFF2C2C32)))
            }
            val orbIconTint = when {
                aiSelected -> Color.White
                isDark -> Color(0xFF121212)
                else -> Color.White
            }
            val orbRingColor = when {
                aiSelected && isDark -> Color.White
                aiSelected -> VelumBlack
                else -> VelumBg
            }

            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .size(58.dp)
                    .graphicsLayer {
                        scaleX = aiScale
                        scaleY = aiScale
                    },
                shape = CircleShape,
                color = Color.Transparent,
                border = BorderStroke(2.5.dp, orbRingColor),
                shadowElevation = if (aiSelected) 10.dp else 7.dp,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(orbGradient)
                        .clickable(
                            role = Role.Tab,
                            onClick = {
                                haptics.perform(HapticKind.Light)
                                onAi()
                            },
                        )
                        .clearAndSetSemantics {
                            contentDescription = strings.askAi
                            this.selected = aiSelected
                            role = Role.Tab
                            onClick {
                                onAi()
                                true
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = VelumBrandIcons.VelumAi,
                        contentDescription = null,
                        tint = orbIconTint,
                        modifier = Modifier.size(if (aiSelected) 28.dp else 26.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TabIcon(
    selected: Boolean,
    filled: ImageVector,
    outlined: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val reduce = Motion.reduceMotion()
    val tint by animateColorAsState(
        targetValue = if (selected) VelumInk else VelumInkSecondary,
        animationSpec = if (reduce) tween(0) else tween(160, easing = Motion.EaseOut),
        label = "tabTint",
    )
    val scale by animateFloatAsState(
        targetValue = if (selected) 1.07f else 1f,
        animationSpec = if (reduce) tween(0) else spring(dampingRatio = 0.72f, stiffness = 460f),
        label = "tabScale",
    )
    val lift by animateDpAsState(
        targetValue = if (selected) (-1).dp else 0.dp,
        animationSpec = if (reduce) tween(0) else spring(dampingRatio = 0.78f, stiffness = 460f),
        label = "tabLift",
    )
    // Match HeaderIcon: CD + plain clickable on the Box (Icon CD null).
    // No trailing graphicsLayer after clickable so R8 never splits semantics nodes (#106).
    Box(
        modifier = modifier
            .defaultMinSize(48.dp, 48.dp)
            .clickable(role = Role.Tab, onClick = onClick)
            .clearAndSetSemantics {
                this.contentDescription = contentDescription
                this.selected = selected
                role = Role.Tab
                onClick {
                    onClick()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (selected) filled else outlined,
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .offset(y = lift)
                .size(24.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
        )
    }
}

@Composable
private fun RecordTabIcon(
    active: Boolean,
    isRecording: Boolean,
    contentDescription: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val tint by animateColorAsState(
        targetValue = when {
            isRecording -> VelumDestructive
            active -> VelumInk
            else -> VelumInkSecondary
        },
        animationSpec = Motion.tweenOut(Motion.ToggleMs),
        label = "recordTabTint",
    )
    Box(
        modifier = modifier
            .defaultMinSize(48.dp, 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                this.contentDescription = contentDescription
                role = Role.Button
                onClick {
                    onClick()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            Icon(
                imageVector = if (active) Icons.Outlined.Close else Icons.Outlined.Mic,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(24.dp),
            )
            if (isRecording && !active) {
                PulsingStatusDot(
                    color = VelumDestructive,
                    size = 7.dp,
                    modifier = Modifier.offset(x = 3.dp, y = (-2).dp),
                )
            }
        }
    }
}
