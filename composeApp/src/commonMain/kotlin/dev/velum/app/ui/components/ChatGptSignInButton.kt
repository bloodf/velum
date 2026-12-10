package dev.velum.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.velum.app.platform.HapticKind
import dev.velum.app.platform.LocalHaptics
import androidx.compose.ui.graphics.vector.ImageVector
import dev.velum.app.ui.brand.VelumBrandIcons
import dev.velum.app.ui.theme.VelumAccentSubtle
import dev.velum.app.ui.theme.VelumBg
import dev.velum.app.ui.theme.VelumBlack
import dev.velum.app.ui.theme.VelumDivider
import dev.velum.app.ui.theme.VelumInk
import dev.velum.app.ui.theme.VelumOnBlack
import dev.velum.app.ui.theme.VelumShapes
import dev.velum.core.settings.ApiProtocolMode

enum class AiProviderBrand {
    OpenAi,
    Anthropic,
    Gemini,
    Custom,
    Local,
}

fun providerBrandIcon(brand: AiProviderBrand): ImageVector = when (brand) {
    AiProviderBrand.OpenAi -> VelumBrandIcons.ChatGptMark
    AiProviderBrand.Anthropic -> VelumBrandIcons.ClaudeMark
    AiProviderBrand.Gemini -> VelumBrandIcons.GeminiMark
    AiProviderBrand.Custom, AiProviderBrand.Local -> VelumBrandIcons.Chip
}

fun detectProviderBrand(
    protocol: ApiProtocolMode,
    baseUrl: String,
    name: String = "",
): AiProviderBrand {
    val url = baseUrl.lowercase()
    val lowerName = name.lowercase()
    return when {
        protocol == ApiProtocolMode.ChatGptOAuth -> AiProviderBrand.OpenAi
        protocol == ApiProtocolMode.AnthropicCompatible && (url.contains("anthropic.com") || lowerName.contains("anthropic") || lowerName.contains("claude")) ->
            AiProviderBrand.Anthropic
        url.contains("generativelanguage.googleapis.com") || lowerName.contains("gemini") ->
            AiProviderBrand.Gemini
        url.contains("api.openai.com") || lowerName == "openai" || lowerName == "chatgpt" ->
            AiProviderBrand.OpenAi
        else -> AiProviderBrand.Custom
    }
}

/** High-contrast brand badge container & icon tint (matching Vezuna's providerBrandColors). */
fun providerBrandAccent(brand: AiProviderBrand, isDark: Boolean): Pair<Color, Color> = when (brand) {
    AiProviderBrand.OpenAi -> if (isDark) Color(0xFFFFFFFF) to Color(0xFF000000) else Color(0xFF000000) to Color(0xFFFFFFFF)
    AiProviderBrand.Gemini -> if (isDark) Color(0xFF8AB4F8) to Color(0xFF0B1E3D) else Color(0xFF1A73E8) to Color(0xFFFFFFFF)
    AiProviderBrand.Anthropic -> if (isDark) Color(0xFFE89275) to Color(0xFF2A1208) else Color(0xFFD97757) to Color(0xFFFFFFFF)
    AiProviderBrand.Custom, AiProviderBrand.Local -> if (isDark) Color(0xFF2C2C30) to Color(0xFFF5F5F7) else Color(0xFFEEEEF3) to Color(0xFF000000)
}

/**
 * Official monochrome pill Sign in with ChatGPT button using the real OpenAI blossom knot mark.
 * R8-safe: single clickable semantics node, no trailing graphicsLayer after clickable.
 */
@Composable
fun ChatGptSignInButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    enabled: Boolean = true,
    label: String = "Continue with ChatGPT",
) {
    val haptics = LocalHaptics.current
    val pill = RoundedCornerShape(999.dp)
    val effectiveEnabled = enabled && !loading
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .clip(pill)
            .background(if (effectiveEnabled) VelumBlack else VelumBlack.copy(alpha = 0.55f))
            .border(1.dp, VelumDivider.copy(alpha = 0.35f), pill)
            .clickable(
                enabled = effectiveEnabled,
                role = Role.Button,
                onClick = {
                    haptics.perform(HapticKind.Light)
                    onClick()
                },
            )
            .clearAndSetSemantics {
                contentDescription = label
                role = Role.Button
                if (effectiveEnabled) {
                    onClick {
                        onClick()
                        true
                    }
                }
            }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = VelumOnBlack,
            )
        } else {
            Icon(
                imageVector = VelumBrandIcons.ChatGptMark,
                contentDescription = null,
                tint = VelumOnBlack,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = if (loading) "Signing in…" else label,
            color = VelumOnBlack,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** Branded BYOK provider quick-add pill with official brand mark & high-contrast icon badge. */
@Composable
fun BrandedProviderPill(
    brand: AiProviderBrand,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    val isDark = VelumBg.luminance() < 0.25f
    val (badgeBg, badgeFg) = providerBrandAccent(brand, isDark)
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 44.dp)
            .clip(VelumShapes.Pill)
            .background(VelumAccentSubtle)
            .border(1.dp, VelumDivider, VelumShapes.Pill)
            .clickable(role = Role.Button) {
                haptics.perform(HapticKind.Selection)
                onClick()
            }
            .padding(start = 8.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(badgeBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = providerBrandIcon(brand),
                contentDescription = null,
                tint = badgeFg,
                modifier = Modifier.size(15.dp),
            )
        }
        Text(
            text = label,
            color = VelumInk,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 32dp rounded provider brand badge for endpoint profile cards. */
@Composable
fun ProviderBrandBadge(
    brand: AiProviderBrand,
    modifier: Modifier = Modifier,
) {
    val isDark = VelumBg.luminance() < 0.25f
    val (badgeBg, badgeFg) = providerBrandAccent(brand, isDark)
    Box(
        modifier = modifier
            .size(34.dp)
            .clip(VelumShapes.Badge)
            .background(badgeBg),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = providerBrandIcon(brand),
            contentDescription = null,
            tint = badgeFg,
            modifier = Modifier.size(18.dp),
        )
    }
}
