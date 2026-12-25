package io.github.currencortex.music.ui.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CurrentMusicTypographyTest {

    private fun couiSlotsOf(styles: io.github.suqi8.coui.kmp.theme.TextStyles): Map<String, TextStyle> = linkedMapOf(
        "displayL" to styles.displayL,
        "display" to styles.display,
        "displayM" to styles.displayM,
        "displayS" to styles.displayS,
        "displayXS" to styles.displayXS,
        "headlineL" to styles.headlineL,
        "headlineM" to styles.headlineM,
        "headlineS" to styles.headlineS,
        "headlineXS" to styles.headlineXS,
        "bodyXL" to styles.bodyXL,
        "bodyL" to styles.bodyL,
        "bodyM" to styles.bodyM,
        "bodyS" to styles.bodyS,
        "bodyXS" to styles.bodyXS,
        "buttonL" to styles.buttonL,
        "buttonM" to styles.buttonM,
        "buttonS" to styles.buttonS,
        "description" to styles.description,
        "caption" to styles.caption,
        "tag" to styles.tag,
    )

    @Test
    fun allCouiAndMusicTokensEnforceBaselineInvariantsAcrossProfilesAndThemes() {
        for (profile in FontOpticalProfile.entries) {
            for (isDark in listOf(false, true)) {
                val coui = buildCurrentMusicCouiTextStyles(null, profile, isDark)
                val music = buildCurrentMusicTypography(null, profile, isDark)

                val allCombined = couiSlotsOf(coui) + music.allTokens()
                assertEquals(20, couiSlotsOf(coui).size)
                assertEquals(37, music.allTokens().size)

                for ((name, style) in allCombined) {
                    val context = "[$profile dark=$isDark token=$name]"
                    assertTrue("$context fontSize must be >= 10sp, was ${style.fontSize}", style.fontSize.value >= 10f)
                    assertTrue("$context lineHeight must exceed fontSize", style.lineHeight.value > style.fontSize.value)
                    assertEquals(
                        "$context includeFontPadding must be false",
                        false,
                        style.platformStyle?.paragraphStyle?.includeFontPadding,
                    )
                    assertNotNull("$context lineHeightStyle must be non-null", style.lineHeightStyle)
                    assertTrue(
                        "$context letterSpacing must be specified",
                        style.letterSpacing.isEm,
                    )
                    val features = style.fontFeatureSettings.orEmpty()
                    assertTrue("$context must keep kerning enabled, was '$features'", features.contains("kern"))
                    if (profile.isWenkai && name != "codeInline") {
                        assertTrue("$context WenKai must enable chws, was '$features'", features.contains("chws"))
                    }
                }
            }
        }
    }

    @Test
    fun couiScaleIsMonotonicWithSizeTunedLeadingAndTracking() {
        val coui = buildCurrentMusicCouiTextStyles(null, FontOpticalProfile.OPPO_SANS_VAR, isDark = false)

        // Monotonic display, headline, and body tiers
        assertTrue(coui.displayL.fontSize.value > coui.display.fontSize.value)
        assertTrue(coui.display.fontSize.value > coui.displayM.fontSize.value)
        assertTrue(coui.displayM.fontSize.value > coui.displayS.fontSize.value)
        assertTrue(coui.displayS.fontSize.value > coui.displayXS.fontSize.value)
        assertTrue(coui.headlineL.fontSize.value > coui.headlineM.fontSize.value)
        assertTrue(coui.headlineM.fontSize.value > coui.headlineS.fontSize.value)
        assertTrue(coui.headlineS.fontSize.value > coui.headlineXS.fontSize.value)
        assertTrue(coui.bodyXL.fontSize.value > coui.bodyL.fontSize.value)
        assertTrue(coui.bodyL.fontSize.value > coui.bodyM.fontSize.value)
        assertTrue(coui.bodyM.fontSize.value > coui.bodyS.fontSize.value)
        assertTrue(coui.bodyS.fontSize.value > coui.bodyXS.fontSize.value)
        assertTrue(coui.bodyXS.fontSize.value > coui.caption.fontSize.value)
        assertTrue(coui.caption.fontSize.value >= 11f)
        assertTrue(coui.caption.fontSize.value > coui.tag.fontSize.value)

        // Size-tuned leading ratios (tight display -> medium headline -> generous CJK body)
        for (display in listOf(coui.displayL, coui.display, coui.displayM, coui.displayS, coui.displayXS)) {
            val ratio = display.lineHeight.value / display.fontSize.value
            assertTrue("Display ratio out of range: $ratio", ratio in 1.05f..1.28f)
            assertTrue("Display tracking must be negative: ${display.letterSpacing}", display.letterSpacing.value < 0f)
            assertEquals(LineBreak.Heading, display.lineBreak)
        }
        for (headline in listOf(coui.headlineL, coui.headlineM, coui.headlineS, coui.headlineXS)) {
            val ratio = headline.lineHeight.value / headline.fontSize.value
            assertTrue("Headline ratio out of range: $ratio", ratio in 1.25f..1.42f)
            assertTrue("Headline tracking must be negative: ${headline.letterSpacing}", headline.letterSpacing.value < 0f)
            assertEquals(LineBreak.Heading, headline.lineBreak)
        }
        for (body in listOf(coui.bodyXL, coui.bodyL, coui.bodyM, coui.bodyS, coui.description)) {
            val ratio = body.lineHeight.value / body.fontSize.value
            assertTrue("Body ratio out of range: $ratio", ratio in 1.40f..1.75f)
            assertEquals(LineBreak.Paragraph, body.lineBreak)
        }
        assertTrue("bodyL must provide >= 1.50x CJK reading leading", coui.bodyL.lineHeight.value / coui.bodyL.fontSize.value >= 1.50f)

        // Tag micro-badge positive tracking + tabular numerals
        assertTrue(coui.tag.letterSpacing.value >= 0.05f)
        assertTrue(coui.tag.fontFeatureSettings.orEmpty().contains("tnum"))
        assertTrue(coui.tag.fontFeatureSettings.orEmpty().contains("lnum"))
    }

    @Test
    fun musicSemanticScaleFollowsCuviiHierarchyLeadingAndTrackingLaws() {
        val typo = buildCurrentMusicTypography(null, FontOpticalProfile.OPPO_SANS_VAR, isDark = false)

        // Structural hierarchy monotonicity
        assertTrue(typo.heroDisplay.fontSize.value > typo.pageTitle.fontSize.value)
        assertTrue(typo.pageTitle.fontSize.value > typo.dialogTitle.fontSize.value)
        assertTrue(typo.dialogTitle.fontSize.value > typo.sectionTitle.fontSize.value)
        assertTrue(typo.sectionTitle.fontSize.value > typo.subsectionTitle.fontSize.value)
        assertTrue(typo.subsectionTitle.fontSize.value > typo.cardTitle.fontSize.value)

        // Music list & player hierarchy
        assertTrue(typo.playerTitle.fontSize.value > typo.playerArtist.fontSize.value)
        assertTrue(typo.playerHeaderTitle.fontSize.value > typo.playerHeaderArtist.fontSize.value)
        assertTrue(typo.trackTitle.fontSize.value > typo.trackTitleCompact.fontSize.value)
        assertTrue(typo.trackTitleCompact.fontSize.value > typo.trackSubtitle.fontSize.value)
        assertTrue(typo.miniPlayerTitle.fontSize.value > typo.miniPlayerSubtitle.fontSize.value)
        assertTrue(typo.wideHeaderLyric.fontSize.value > typo.wideHeaderMeta.fontSize.value)

        // Reading leading progression
        assertTrue(typo.bodyReading.lineHeight.value > typo.bodyPrimary.lineHeight.value)
        assertTrue(typo.bodyReading.lineHeight.value / typo.bodyReading.fontSize.value >= 1.70f)
        assertTrue(typo.bodyPrimary.lineHeight.value / typo.bodyPrimary.fontSize.value >= 1.55f)
        assertEquals(LineBreak.Paragraph, typo.bodyPrimary.lineBreak)
        assertEquals(LineBreak.Paragraph, typo.bodyReading.lineBreak)

        // Inverse size-to-tracking law
        for ((name, style) in typo.allTokens()) {
            if (style.fontSize.value >= 18f) {
                assertTrue("Token $name (${style.fontSize}) must use negative tracking", style.letterSpacing.value < 0f)
            }
        }
        assertTrue("badgeMicro tracking must be >= +0.06em", typo.badgeMicro.letterSpacing.value >= 0.06f)
        assertTrue("overline tracking must be >= +0.08em", typo.overline.letterSpacing.value >= 0.08f)

        // Inline monospace scaling (~0.85–0.88x of 15sp body)
        assertEquals(FontFamily.Monospace, typo.codeInline.fontFamily)
        val monoRatio = typo.codeInline.fontSize.value / typo.bodyPrimary.fontSize.value
        assertTrue("codeInline ratio should be in 0.84..0.88, was $monoRatio", monoRatio in 0.84f..0.88f)
    }

    @Test
    fun allNumericAndMicroBadgeTokensEnableTabularLiningFigures() {
        for (profile in FontOpticalProfile.entries) {
            val typo = buildCurrentMusicTypography(null, profile, isDark = false)
            for ((name, style) in typo.tabularTokens()) {
                val features = style.fontFeatureSettings.orEmpty()
                assertTrue("[$profile $name] missing tnum: '$features'", features.contains("tnum"))
                assertTrue("[$profile $name] missing lnum: '$features'", features.contains("lnum"))
            }
        }
    }

    @Test
    fun variableFontsCompensateDarkModeHalationWithOpticalWeightStepDown() {
        for (profile in listOf(FontOpticalProfile.OPPO_SANS_VAR, FontOpticalProfile.IMPORTED_VAR)) {
            val light = buildCurrentMusicTypography(null, profile, isDark = false)
            val dark = buildCurrentMusicTypography(null, profile, isDark = true)

            assertEquals(FontWeight(430), light.bodyPrimary.fontWeight)
            assertEquals(FontWeight(400), dark.bodyPrimary.fontWeight)
            assertTrue(dark.bodyPrimary.fontWeight!!.weight < light.bodyPrimary.fontWeight!!.weight)
            assertTrue(dark.trackTitle.fontWeight!!.weight < light.trackTitle.fontWeight!!.weight)
            assertTrue(dark.sectionTitle.fontWeight!!.weight < light.sectionTitle.fontWeight!!.weight)
            assertTrue(dark.heroDisplay.fontWeight!!.weight < light.heroDisplay.fontWeight!!.weight)
            assertTrue(dark.numericTimer.fontWeight!!.weight < light.numericTimer.fontWeight!!.weight)

            for ((name, lightStyle) in light.allTokens()) {
                val darkStyle = dark.allTokens().getValue(name)
                assertTrue(
                    "[$profile $name] dark weight (${darkStyle.fontWeight}) must never exceed light weight (${lightStyle.fontWeight})",
                    darkStyle.fontWeight!!.weight <= lightStyle.fontWeight!!.weight,
                )
            }
        }
    }

    @Test
    fun systemDarkModeOpensTrackingOnMicroTextForOledHalation() {
        val light = buildCurrentMusicTypography(null, FontOpticalProfile.SYSTEM, isDark = false)
        val dark = buildCurrentMusicTypography(null, FontOpticalProfile.SYSTEM, isDark = true)

        assertTrue(dark.trackSubtitle.letterSpacing.value > light.trackSubtitle.letterSpacing.value)
        assertTrue(dark.navLabel.letterSpacing.value > light.navLabel.letterSpacing.value)
        assertTrue(dark.badgeMicro.letterSpacing.value > light.badgeMicro.letterSpacing.value)
        // Larger tokens remain unaffected by the micro-text lift
        assertEquals(light.bodyPrimary.letterSpacing.value, dark.bodyPrimary.letterSpacing.value, 0.0001f)
    }

    @Test
    fun wenkaiProfilePreventsFauxBoldAndAppliesMicroOpticalFloorProtection() {
        val system = buildCurrentMusicTypography(null, FontOpticalProfile.SYSTEM, isDark = false)
        val wenkai = buildCurrentMusicTypography(null, FontOpticalProfile.WENKAI, isDark = false)

        for ((name, style) in wenkai.allTokens()) {
            if (name == "codeInline") continue
            assertTrue(
                "WenKai $name weight must cap at Medium (500), was ${style.fontWeight}",
                style.fontWeight!!.weight <= FontWeight.Medium.weight,
            )
            assertEquals("WenKai $name must disable faux synthesis", FontSynthesis.None, style.fontSynthesis)
        }

        // Micro tokens (<= 12sp) receive +0.5sp floor lift while preserving monotonicity
        assertEquals(system.badgeMicro.fontSize.value + 0.5f, wenkai.badgeMicro.fontSize.value, 0.001f)
        assertEquals(system.navLabel.fontSize.value + 0.5f, wenkai.navLabel.fontSize.value, 0.001f)
        assertEquals(system.trackSubtitle.fontSize.value + 0.5f, wenkai.trackSubtitle.fontSize.value, 0.001f)
        assertEquals(system.bodyCompact.fontSize.value, wenkai.bodyCompact.fontSize.value, 0.001f)
        assertTrue(wenkai.badgeMicro.fontSize.value < wenkai.navLabel.fontSize.value)
        assertTrue(wenkai.navLabel.fontSize.value < wenkai.trackSubtitle.fontSize.value)
        assertTrue(wenkai.trackSubtitle.fontSize.value < wenkai.bodyCompact.fontSize.value)
    }

    @Test
    fun importedStaticProfileEnablesWeightSynthesis() {
        val staticTypo = buildCurrentMusicTypography(null, FontOpticalProfile.IMPORTED_STATIC, isDark = false)
        assertEquals(FontSynthesis.Weight, staticTypo.sectionTitle.fontSynthesis)
        assertFalse(FontOpticalProfile.IMPORTED_STATIC.supportsVariableWeight)
        assertTrue(FontOpticalProfile.IMPORTED_STATIC.needsWeightSynthesis)
    }
}
