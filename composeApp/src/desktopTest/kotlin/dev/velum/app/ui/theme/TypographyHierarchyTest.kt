package dev.velum.app.ui.theme

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.velum.app.ui.motion.Motion
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class TypographyHierarchyTest {

    @Test
    fun typeScaleIsStrictlyMonotonicAndRespectsMinimumFloors() {
        val light = typographyFor(LightVelumColors, darkTheme = false)

        // Display -> Headline -> Title ladder
        assertTrue(light.displayLarge.fontSize > light.displayMedium.fontSize)
        assertTrue(light.displayMedium.fontSize > light.headlineLarge.fontSize)
        assertTrue(light.headlineLarge.fontSize > light.headlineMedium.fontSize)
        assertTrue(light.headlineMedium.fontSize > light.headlineSmall.fontSize)
        assertTrue(light.headlineSmall.fontSize > light.titleLarge.fontSize)
        assertTrue(light.titleLarge.fontSize > light.titleMedium.fontSize)
        assertTrue(light.titleMedium.fontSize > light.titleSmall.fontSize)

        // Body ladder & legibility floor (>= 13sp)
        assertTrue(light.bodyLarge.fontSize > light.bodyMedium.fontSize)
        assertTrue(light.bodyMedium.fontSize > light.bodySmall.fontSize)
        assertTrue(light.bodySmall.fontSize >= 13.sp)

        // Label ladder & legibility floor (>= 12sp)
        assertTrue(light.labelLarge.fontSize > light.labelMedium.fontSize)
        assertTrue(light.labelMedium.fontSize > light.labelSmall.fontSize)
        assertTrue(light.labelSmall.fontSize >= 12.sp)

        // Zero FontWeight.Thin anywhere in the scale
        val allStyles = listOf(
            light.displayLarge,
            light.displayMedium,
            light.headlineLarge,
            light.headlineMedium,
            light.headlineSmall,
            light.titleLarge,
            light.titleMedium,
            light.titleSmall,
            light.bodyLarge,
            light.bodyMedium,
            light.bodySmall,
            light.labelLarge,
            light.labelMedium,
            light.labelSmall,
        )
        allStyles.forEach { style ->
            assertNotEquals(FontWeight.Thin, style.fontWeight, "Scale must not use FontWeight.Thin")
            assertTrue(style.lineHeight >= style.fontSize, "Line height must be >= fontSize")
        }
    }

    @Test
    fun darkModeAppliesHalationCompensationOnBodyProse() {
        val light = typographyFor(LightVelumColors, darkTheme = false)
        val dark = typographyFor(DarkVelumColors, darkTheme = true)

        assertTrue(
            dark.bodyLarge.lineHeight > light.bodyLarge.lineHeight,
            "Dark bodyLarge should have looser line height to counter OLED halation",
        )
        assertTrue(
            dark.bodyMedium.lineHeight > light.bodyMedium.lineHeight,
            "Dark bodyMedium should have looser line height to counter OLED halation",
        )
        assertTrue(
            dark.bodyLarge.letterSpacing > light.bodyLarge.letterSpacing,
            "Dark bodyLarge should have slightly wider tracking",
        )
        assertTrue(
            dark.bodyMedium.letterSpacing > light.bodyMedium.letterSpacing,
            "Dark bodyMedium should have slightly wider tracking",
        )
    }

    @Test
    fun monospaceRolesEnableTabularNumerals() {
        val extra = extraTypographyFor(LightVelumColors)
        assertEquals("tnum", extra.monoMeta.fontFeatureSettings)
        assertEquals("tnum", extra.monoLabel.fontFeatureSettings)
        assertEquals("tnum", extra.monoTimer.fontFeatureSettings)
        assertTrue(extra.monoTimer.fontSize > extra.monoLabel.fontSize)
        assertTrue(extra.monoLabel.fontSize > extra.monoMeta.fontSize)
    }

    @Test
    fun bundledBrandFontsExistAndHaveValidTrueTypeHeaders() {
        val fontDir = listOf(
            File("src/commonMain/composeResources/font"),
            File("composeApp/src/commonMain/composeResources/font"),
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate composeResources/font directory from ${File(".").absolutePath}")

        val expectedFonts = listOf(
            "inter_tight_regular.ttf",
            "inter_tight_medium.ttf",
            "inter_tight_semibold.ttf",
            "inter_tight_bold.ttf",
            "ibm_plex_mono_regular.ttf",
            "ibm_plex_mono_medium.ttf",
            "instrument_serif_regular.ttf",
        )

        val ttfMagic = byteArrayOf(0x00, 0x01, 0x00, 0x00)
        for (name in expectedFonts) {
            val file = File(fontDir, name)
            assertTrue(file.isFile, "Missing bundled font: $name")
            assertTrue(file.length() > 10_000, "Font file unexpectedly small: $name (${file.length()} bytes)")
            val header = file.inputStream().use { stream ->
                ByteArray(4).also { buf -> assertEquals(4, stream.read(buf)) }
            }
            assertTrue(
                header.contentEquals(ttfMagic),
                "Font $name does not start with TrueType magic 00 01 00 00",
            )
        }
    }

    @Test
    fun noLegacyFontWeightThinInUiSources() {
        val uiDir = listOf(
            File("src/commonMain/kotlin/dev/velum/app/ui"),
            File("composeApp/src/commonMain/kotlin/dev/velum/app/ui"),
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate commonMain ui directory from ${File(".").absolutePath}")

        val offenders = uiDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.readText().contains("FontWeight.Thin") }
            .map { it.relativeTo(uiDir).path }
            .toList()

        assertTrue(
            offenders.isEmpty(),
            "Found legacy FontWeight.Thin in UI sources: $offenders",
        )
    }

    @Test
    fun motionTokensFollowKowalskiAsymmetricTiming() {
        assertTrue(Motion.ExitMs < Motion.OverlayMs, "Exit duration should be faster than enter")
        assertTrue(Motion.NavExitMs < Motion.NavMs, "Nav exit should be faster than nav enter")
        assertTrue(Motion.SheetMs < 300, "UI chrome motion must stay under 300ms")
        assertTrue(Motion.EnterScaleFrom >= 0.9f, "Enter scale must never collapse to 0")
        assertTrue(Motion.PressScale >= 0.95f, "Press feedback scale should stay subtle")
    }
}
