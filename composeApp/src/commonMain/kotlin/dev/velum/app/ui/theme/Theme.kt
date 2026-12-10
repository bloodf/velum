package dev.velum.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.velum.app.resources.Res
import dev.velum.app.resources.ibm_plex_mono_medium
import dev.velum.app.resources.ibm_plex_mono_regular
import dev.velum.app.resources.instrument_serif_regular
import dev.velum.app.resources.inter_tight_bold
import dev.velum.app.resources.inter_tight_medium
import dev.velum.app.resources.inter_tight_regular
import dev.velum.app.resources.inter_tight_semibold
import org.jetbrains.compose.resources.Font

data class VelumColors(
    val bg: Color,
    val surface: Color,
    val ink: Color,
    val inkSecondary: Color,
    val divider: Color,
    /** Filled primary control background (black in light, near-white in dark). */
    val black: Color,
    /** Label/icon on [black] — must stay ≥4.5:1 (WCAG AA). */
    val onBlack: Color,
    val surfaceVariant: Color,
    val disabledFill: Color,
    val onDisabled: Color,
    /** Soft warning / missing-model banner fill. */
    val warningContainer: Color,
    /** Title/body on [warningContainer] — ≥4.5:1. */
    val onWarningContainer: Color,
    val aiPurple: Color,
    val aiCyan: Color,
    /** Elevated card/pill surface subtle tint. */
    val surfaceElevated: Color = surface,
    /** Tonal pill fill for active badges/protocol chips. */
    val accentSubtle: Color = surfaceVariant,
    /** Destructive action & error ink (≥4.5:1 AA on bg and surface). */
    val destructive: Color = Color(0xFFC81E1E),
    /** Positive / connected / synced status ink (≥4.5:1 AA on bg and surface). */
    val positive: Color = Color(0xFF157347),
    /** Caution / advisory status ink (≥4.5:1 AA on bg and surface). */
    val caution: Color = Color(0xFF9A3412),
)

/** Light palette. Secondary ink ≥4.5:1 on white (#6C6C70 ≈ 5.3:1). */
val LightVelumColors = VelumColors(
    bg = Color(0xFFF9F9F9),
    surface = Color(0xFFFFFFFF),
    ink = Color(0xFF000000),
    inkSecondary = Color(0xFF6C6C70),
    divider = Color(0xFFE5E5EA),
    black = Color(0xFF000000),
    onBlack = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFF2F2F7),
    disabledFill = Color(0xFFC7C7CC),
    onDisabled = Color(0xFF3A3A3C),
    warningContainer = Color(0xFFFFF7ED),
    onWarningContainer = Color(0xFF9A3412),
    aiPurple = Color(0xFF8B5CF6),
    aiCyan = Color(0xFF22D3EE),
    surfaceElevated = Color(0xFFFFFFFF),
    accentSubtle = Color(0xFFEEEEF3),
    destructive = Color(0xFFC81E1E),
    positive = Color(0xFF157347),
    caution = Color(0xFF9A3412),
)

/** Dark surfaces: charcoal, not purple glow. Secondary ≥4.5:1 on #121212. */
val DarkVelumColors = VelumColors(
    bg = Color(0xFF121212),
    surface = Color(0xFF1C1C1E),
    ink = Color(0xFFF5F5F7),
    inkSecondary = Color(0xFFAEAEB2),
    divider = Color(0xFF38383A),
    black = Color(0xFFF5F5F7),
    onBlack = Color(0xFF121212),
    surfaceVariant = Color(0xFF2C2C2E),
    disabledFill = Color(0xFF3A3A3C),
    onDisabled = Color(0xFFE5E5EA),
    warningContainer = Color(0xFF3B2A1A),
    onWarningContainer = Color(0xFFFFB74A),
    aiPurple = Color(0xFFA78BFA),
    aiCyan = Color(0xFF67E8F9),
    surfaceElevated = Color(0xFF242426),
    accentSubtle = Color(0xFF2C2C30),
    destructive = Color(0xFFFF6961),
    positive = Color(0xFF4ADE80),
    caution = Color(0xFFFFB74A),
)

val LocalVelumColors = staticCompositionLocalOf { LightVelumColors }

/**
 * Active palette bridge so existing Velum* call sites follow [VelumTheme].
 *
 * Invariant: one live [VelumTheme] per process. The bridge is a single global value; two live
 * compositions with different palettes would overwrite each other and recompose forever.
 */
internal object VelumTokenBridge {
    // Snapshot state so Velum* getters are observed by Compose and recompose on theme change.
    var current: VelumColors by mutableStateOf(LightVelumColors)
}

val VelumBg: Color get() = VelumTokenBridge.current.bg
val VelumSurface: Color get() = VelumTokenBridge.current.surface
val VelumInk: Color get() = VelumTokenBridge.current.ink
val VelumInkSecondary: Color get() = VelumTokenBridge.current.inkSecondary
val VelumDivider: Color get() = VelumTokenBridge.current.divider
val VelumBlack: Color get() = VelumTokenBridge.current.black
val VelumOnBlack: Color get() = VelumTokenBridge.current.onBlack
val VelumDisabledFill: Color get() = VelumTokenBridge.current.disabledFill
val VelumOnDisabled: Color get() = VelumTokenBridge.current.onDisabled
val VelumWarningContainer: Color get() = VelumTokenBridge.current.warningContainer
val VelumOnWarningContainer: Color get() = VelumTokenBridge.current.onWarningContainer
val VelumAiPurple: Color get() = VelumTokenBridge.current.aiPurple
val VelumAiCyan: Color get() = VelumTokenBridge.current.aiCyan
val VelumSurfaceElevated: Color get() = VelumTokenBridge.current.surfaceElevated
val VelumAccentSubtle: Color get() = VelumTokenBridge.current.accentSubtle
val VelumDestructive: Color get() = VelumTokenBridge.current.destructive
val VelumPositive: Color get() = VelumTokenBridge.current.positive
val VelumCaution: Color get() = VelumTokenBridge.current.caution
val VelumSurfaceVariant: Color get() = VelumTokenBridge.current.surfaceVariant

/** Shape Consistency Lock: standardized corner-radius scale across all controls and surfaces. */
object VelumShapes {
    val Badge = RoundedCornerShape(8.dp)
    val Input = RoundedCornerShape(10.dp)
    val Control = RoundedCornerShape(12.dp)
    val Card = RoundedCornerShape(16.dp)
    val Pill = RoundedCornerShape(20.dp)
    val Sheet = RoundedCornerShape(20.dp)
}

@Composable
@ReadOnlyComposable
fun velumColors(): VelumColors = LocalVelumColors.current

private val lightScheme = lightColorScheme(
    primary = LightVelumColors.black,
    onPrimary = LightVelumColors.onBlack,
    primaryContainer = LightVelumColors.surfaceVariant,
    onPrimaryContainer = LightVelumColors.ink,
    secondary = LightVelumColors.inkSecondary,
    onSecondary = LightVelumColors.onBlack,
    secondaryContainer = LightVelumColors.surfaceVariant,
    onSecondaryContainer = LightVelumColors.ink,
    background = LightVelumColors.bg,
    onBackground = LightVelumColors.ink,
    surface = LightVelumColors.surface,
    onSurface = LightVelumColors.ink,
    onSurfaceVariant = LightVelumColors.inkSecondary,
    outline = LightVelumColors.divider,
    surfaceVariant = LightVelumColors.surfaceVariant,
    error = LightVelumColors.destructive,
    onError = Color.White,
    errorContainer = LightVelumColors.warningContainer,
    onErrorContainer = LightVelumColors.onWarningContainer,
)

private val darkScheme = darkColorScheme(
    primary = DarkVelumColors.black,
    onPrimary = DarkVelumColors.onBlack,
    primaryContainer = DarkVelumColors.surfaceVariant,
    onPrimaryContainer = DarkVelumColors.ink,
    secondary = DarkVelumColors.inkSecondary,
    onSecondary = DarkVelumColors.onBlack,
    secondaryContainer = DarkVelumColors.surfaceVariant,
    onSecondaryContainer = DarkVelumColors.ink,
    background = DarkVelumColors.bg,
    onBackground = DarkVelumColors.ink,
    surface = DarkVelumColors.surface,
    onSurface = DarkVelumColors.ink,
    onSurfaceVariant = DarkVelumColors.inkSecondary,
    outline = DarkVelumColors.divider,
    surfaceVariant = DarkVelumColors.surfaceVariant,
    error = DarkVelumColors.destructive,
    onError = Color(0xFF121212),
    errorContainer = DarkVelumColors.warningContainer,
    onErrorContainer = DarkVelumColors.onWarningContainer,
)

data class VelumFonts(
    val sans: FontFamily,
    val mono: FontFamily,
    val serif: FontFamily,
)

internal val DefaultVelumFonts = VelumFonts(
    sans = FontFamily.SansSerif,
    mono = FontFamily.Monospace,
    serif = FontFamily.Serif,
)

@Composable
fun rememberVelumFonts(): VelumFonts {
    val sansRegular = Font(Res.font.inter_tight_regular, FontWeight.Normal)
    val sansMedium = Font(Res.font.inter_tight_medium, FontWeight.Medium)
    val sansSemiBold = Font(Res.font.inter_tight_semibold, FontWeight.SemiBold)
    val sansBold = Font(Res.font.inter_tight_bold, FontWeight.Bold)
    val monoRegular = Font(Res.font.ibm_plex_mono_regular, FontWeight.Normal)
    val monoMedium = Font(Res.font.ibm_plex_mono_medium, FontWeight.Medium)
    val serifRegular = Font(Res.font.instrument_serif_regular, FontWeight.Normal)
    return remember(
        sansRegular,
        sansMedium,
        sansSemiBold,
        sansBold,
        monoRegular,
        monoMedium,
        serifRegular,
    ) {
        VelumFonts(
            sans = FontFamily(sansRegular, sansMedium, sansSemiBold, sansBold),
            mono = FontFamily(monoRegular, monoMedium),
            serif = FontFamily(serifRegular),
        )
    }
}

data class VelumExtraTypography(
    val monoMeta: TextStyle,
    val monoLabel: TextStyle,
    val monoTimer: TextStyle,
    val editorialQuote: TextStyle,
)

internal fun extraTypographyFor(
    c: VelumColors,
    fonts: VelumFonts = DefaultVelumFonts,
): VelumExtraTypography = VelumExtraTypography(
    monoMeta = TextStyle(
        fontFamily = fonts.mono,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = "tnum",
        color = c.inkSecondary,
    ),
    monoLabel = TextStyle(
        fontFamily = fonts.mono,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = "tnum",
        color = c.ink,
    ),
    monoTimer = TextStyle(
        fontFamily = fonts.mono,
        fontWeight = FontWeight.Medium,
        fontSize = 24.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp,
        fontFeatureSettings = "tnum",
        color = c.ink,
    ),
    editorialQuote = TextStyle(
        fontFamily = fonts.serif,
        fontWeight = FontWeight.Normal,
        fontSize = 20.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.sp,
        color = c.ink,
    ),
)

val LocalVelumType = staticCompositionLocalOf {
    extraTypographyFor(LightVelumColors, DefaultVelumFonts)
}

@Composable
@ReadOnlyComposable
fun velumType(): VelumExtraTypography = LocalVelumType.current

internal fun typographyFor(
    c: VelumColors,
    darkTheme: Boolean,
    fonts: VelumFonts = DefaultVelumFonts,
): Typography {
    // Dark-mode halation compensation: light ink on charcoal benefits from slightly looser
    // leading (+1sp) and tracking (+0.15sp) on reading prose.
    val bodyTracking = if (darkTheme) 0.15.sp else 0.sp
    val bodyLargeLeading = if (darkTheme) 25.sp else 24.sp
    val bodyMediumLeading = if (darkTheme) 22.sp else 21.sp

    return Typography(
        displayLarge = TextStyle(
            fontFamily = fonts.sans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 32.sp,
            lineHeight = 38.sp,
            letterSpacing = (-0.6).sp,
            color = c.ink,
        ),
        displayMedium = TextStyle(
            fontFamily = fonts.sans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 28.sp,
            lineHeight = 34.sp,
            letterSpacing = (-0.5).sp,
            color = c.ink,
        ),
        headlineLarge = TextStyle(
            fontFamily = fonts.sans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 24.sp,
            lineHeight = 30.sp,
            letterSpacing = (-0.4).sp,
            color = c.ink,
        ),
        headlineMedium = TextStyle(
            fontFamily = fonts.sans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 22.sp,
            lineHeight = 28.sp,
            letterSpacing = (-0.3).sp,
            color = c.ink,
        ),
        headlineSmall = TextStyle(
            fontFamily = fonts.sans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 20.sp,
            lineHeight = 26.sp,
            letterSpacing = (-0.2).sp,
            color = c.ink,
        ),
        titleLarge = TextStyle(
            fontFamily = fonts.sans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 18.sp,
            lineHeight = 24.sp,
            letterSpacing = (-0.2).sp,
            color = c.ink,
        ),
        titleMedium = TextStyle(
            fontFamily = fonts.sans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            lineHeight = 22.sp,
            letterSpacing = (-0.1).sp,
            color = c.ink,
        ),
        titleSmall = TextStyle(
            fontFamily = fonts.sans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            letterSpacing = 0.sp,
            color = c.ink,
        ),
        bodyLarge = TextStyle(
            fontFamily = fonts.sans,
            fontWeight = FontWeight.Normal,
            fontSize = 16.sp,
            lineHeight = bodyLargeLeading,
            letterSpacing = bodyTracking,
            color = c.ink,
        ),
        bodyMedium = TextStyle(
            fontFamily = fonts.sans,
            fontWeight = FontWeight.Normal,
            fontSize = 14.sp,
            lineHeight = bodyMediumLeading,
            letterSpacing = bodyTracking,
            color = c.inkSecondary,
        ),
        bodySmall = TextStyle(
            fontFamily = fonts.sans,
            fontWeight = FontWeight.Normal,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            letterSpacing = 0.1.sp,
            color = c.inkSecondary,
        ),
        labelLarge = TextStyle(
            fontFamily = fonts.sans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            letterSpacing = 0.sp,
        ),
        labelMedium = TextStyle(
            fontFamily = fonts.sans,
            fontWeight = FontWeight.Medium,
            fontSize = 13.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.15.sp,
        ),
        labelSmall = TextStyle(
            fontFamily = fonts.sans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.8.sp,
            color = c.inkSecondary,
        ),
    )
}

val AiGradientBrush: Brush
    get() {
        val c = VelumTokenBridge.current
        return Brush.horizontalGradient(listOf(c.aiPurple, c.aiCyan))
    }

@Composable
fun VelumTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkVelumColors else LightVelumColors
    val fonts = rememberVelumFonts()
    val extraType = remember(palette, fonts) { extraTypographyFor(palette, fonts) }
    val typography = remember(palette, darkTheme, fonts) { typographyFor(palette, darkTheme, fonts) }
    // Intentional write during composition: children composed later in this pass read the new
    // palette in the same frame (an effect would lag one frame, #118). Safe because nothing reads
    // Velum* tokens before VelumTheme in the tree (no backwards write), the guard keeps it to one
    // write per flip, and a discarded composition rolls the write back with its snapshot.
    if (VelumTokenBridge.current != palette) VelumTokenBridge.current = palette
    CompositionLocalProvider(
        LocalVelumColors provides palette,
        LocalVelumType provides extraType,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) darkScheme else lightScheme,
            typography = typography,
            content = content,
        )
    }
}
