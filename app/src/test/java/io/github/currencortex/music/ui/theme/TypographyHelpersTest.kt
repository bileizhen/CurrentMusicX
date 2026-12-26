package io.github.currencortex.music.ui.theme

import android.graphics.Typeface
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TypographyHelpersTest {

    @Test
    fun lyricsTypographyMetricsClampsAndPreservesVisualHierarchyAcrossRange() {
        assertEquals(22f, LyricsTypographyMetrics.primarySizeSp(10f), 0.001f)
        assertEquals(40f, LyricsTypographyMetrics.primarySizeSp(64f), 0.001f)

        // Leading ratio tightens slightly for very large lyric sizes (>= 36sp)
        assertEquals(1.26f, LyricsTypographyMetrics.primaryLineHeightRatio(30f), 0.001f)
        assertEquals(1.22f, LyricsTypographyMetrics.primaryLineHeightRatio(36f), 0.001f)

        // Size-tuned negative tracking
        assertEquals(0f, LyricsTypographyMetrics.primaryLetterSpacingEm(22f), 0.0001f)
        assertEquals(-0.01f, LyricsTypographyMetrics.primaryLetterSpacingEm(25f), 0.0001f)
        assertEquals(-0.015f, LyricsTypographyMetrics.primaryLetterSpacingEm(30f), 0.0001f)

        for (size in 22..40 step 2) {
            val base = size.toFloat()
            val primary = LyricsTypographyMetrics.primarySizeSp(base)
            val bg = LyricsTypographyMetrics.backgroundVocalSizeSp(base)
            val trans = LyricsTypographyMetrics.translationSizeSp(base)
            val roman = LyricsTypographyMetrics.romanizationSizeSp(base)

            assertTrue("Primary > backgroundVocal at $base", primary > bg)
            assertTrue("backgroundVocal > translation at $base", bg > trans)
            assertTrue("translation > romanization at $base", trans > roman)
            assertTrue("translation stays within 13..20sp at $base", trans in 13f..20f)
            assertTrue("romanization stays within 11.5..17sp at $base", roman in 11.5f..17f)
        }
    }

    @Test
    fun lyricsStylesEnforceNoFontPaddingBalancedWrapAndWenkaiSynthesisSafety() {
        val wenkaiDefault = LyricsTypographyMetrics.primaryTextStyle(
            baseSizeSp = 30f,
            weight = FontWeight.SemiBold,
            isWenkai = true,
        )
        assertEquals(FontWeight.Medium, wenkaiDefault.fontWeight)
        assertEquals(FontSynthesis.None, wenkaiDefault.fontSynthesis)
        assertEquals(LineBreak.Heading, wenkaiDefault.lineBreak)
        assertEquals(false, wenkaiDefault.platformStyle?.paragraphStyle?.includeFontPadding)
        assertTrue(wenkaiDefault.fontFeatureSettings.orEmpty().contains("chws"))

        // Explicit > 600 user override still honors user preference on WenKai
        val wenkaiHeavy = LyricsTypographyMetrics.primaryTextStyle(
            baseSizeSp = 30f,
            weight = FontWeight.Bold,
            isWenkai = true,
        )
        assertEquals(FontWeight.Bold, wenkaiHeavy.fontWeight)
        assertEquals(FontSynthesis.Weight, wenkaiHeavy.fontSynthesis)

        // Translation never exceeds primary weight
        val trans = LyricsTypographyMetrics.translationTextStyle(30f, primaryWeight = FontWeight.Normal)
        assertEquals(FontWeight.Normal, trans.fontWeight)
        assertEquals(LineBreak.Paragraph, trans.lineBreak)
        assertEquals(false, trans.platformStyle?.paragraphStyle?.includeFontPadding)

        // Desktop lyrics subtitle and regular-weight island artist respect >= 11sp legibility floor
        assertEquals(11f, LyricsTypographyMetrics.desktopSubtitleSizeSp(12f), 0.001f)
        assertTrue(LyricsTypographyMetrics.desktopSubtitleSizeSp(24f) > 11f)
        assertTrue(LyricsTypographyMetrics.desktopIslandTitleStyle().fontSize.value >= 11f)
        assertTrue(LyricsTypographyMetrics.desktopIslandArtistStyle().fontSize.value >= 11f)
        assertEquals(false, LyricsTypographyMetrics.coverPreviewStyle().platformStyle?.paragraphStyle?.includeFontPadding)
    }

    @Test
    fun musicTextFormatHandlesNbspUnitsSeparatorsTitlePeriodAndMinus() {
        assertEquals("42\u00A0首", MusicTextFormat.valueWithUnit(42, "首"))
        assertEquals("320\u00A0kbps", MusicTextFormat.valueWithUnit(320, "kbps"))
        assertEquals("96\u00A0kHz", MusicTextFormat.valueWithUnit(96, "kHz"))
        assertEquals("100", MusicTextFormat.valueWithUnit(100, "  "))

        assertEquals("周杰伦 · 七里香", MusicTextFormat.joinMetadata("周杰伦", "", null, "  七里香 "))
        assertEquals("FLAC · 24\u00A0bit / 96\u00A0kHz", MusicTextFormat.formatAudioSpec("FLAC", 24, 96.0))
        assertEquals("MP3 · 320\u00A0kbps", MusicTextFormat.formatAudioSpec("MP3", bitrateKbps = 320))
        assertEquals("Hi-Res · 24\u00A0bit / 44.1\u00A0kHz", MusicTextFormat.formatAudioSpec("Hi-Res", 24, 44.1))

        // Strip trailing full-width Chinese period for optical centering, preserve other punctuation
        assertEquals("播放设置", MusicTextFormat.stripTrailingTitlePeriod("播放设置。"))
        assertEquals("播放设置", MusicTextFormat.stripTrailingTitlePeriod("播放设置。。 "))
        assertEquals("确认退出？", MusicTextFormat.stripTrailingTitlePeriod("确认退出？"))
        assertEquals("CurrentMusic v1.3.8", MusicTextFormat.stripTrailingTitlePeriod("CurrentMusic v1.3.8"))
        assertEquals("正在加载…", MusicTextFormat.stripTrailingTitlePeriod("正在加载…"))

        // True typographic minus on remaining durations
        assertEquals("\u22123:45", MusicTextFormat.formatRemainingTime("3:45"))
        assertEquals("\u22123:45", MusicTextFormat.formatRemainingTime("-3:45"))
        assertEquals("\u22123:45", MusicTextFormat.formatRemainingTime("\u22123:45"))
        assertEquals("0:00", MusicTextFormat.formatRemainingTime("0:00"))
    }

    @Test
    fun canvasTypographyRolesEnforceTrackingTabularAndInlineMonoRules() {
        assertTrue(CanvasTextRole.POSTER_OVERLINE.spec.letterSpacingEm >= 0.08f)
        assertTrue(CanvasTextRole.WALL_BADGE.spec.letterSpacingEm >= 0.05f)
        assertTrue(CanvasTextRole.POSTER_TITLE.spec.letterSpacingEm < 0f)
        assertTrue(CanvasTextRole.POSTER_BRAND.spec.letterSpacingEm < 0f)
        assertTrue(CanvasTextRole.POSTER_LYRIC.spec.letterSpacingEm < 0f)
        assertTrue(CanvasTextRole.WALL_HERO.spec.letterSpacingEm < 0f)
        assertTrue(CanvasTextRole.SPINE_DISPLAY.spec.letterSpacingEm < 0f)

        assertTrue(CanvasTextRole.POSTER_MONO.spec.monospace)
        assertTrue(CanvasTextRole.POSTER_MONO.spec.fontFeatureSettings.contains("tnum"))
        assertTrue(CanvasTextRole.NUMERIC_STAT.spec.fontFeatureSettings.contains("tnum"))
        assertEquals(22.1f, CanvasTypography.inlineMonoSizePx(26f), 0.01f)

        assertEquals("tnum, lnum, kern, chws", buildCanvasFeatureString("kern", tabularNumbers = true, wenkaiPunctuation = true))
        assertEquals("tnum, lnum, kern", buildCanvasFeatureString("tnum, lnum, kern", tabularNumbers = true))
    }

    @Test
    fun preApi28CanvasTypefacePreservesMediumAndSemiboldHierarchyForCustomFonts() {
        // Custom base retains custom family and steps up to BOLD from weight 500+
        assertEquals(Typeface.NORMAL, CanvasTypography.preApi28Style(400, hasCustomBase = true))
        assertEquals(Typeface.NORMAL, CanvasTypography.preApi28Style(450, hasCustomBase = true))
        assertEquals(Typeface.BOLD, CanvasTypography.preApi28Style(500, hasCustomBase = true))
        assertEquals(Typeface.BOLD, CanvasTypography.preApi28Style(550, hasCustomBase = true))
        assertEquals(Typeface.BOLD, CanvasTypography.preApi28Style(600, hasCustomBase = true))
        assertEquals(Typeface.BOLD, CanvasTypography.preApi28Style(649, hasCustomBase = true))
        assertEquals(Typeface.BOLD, CanvasTypography.preApi28Style(700, hasCustomBase = true))
        assertFalse(CanvasTypography.usesPreApi28SystemMedium(500, hasCustomBase = true))
        assertFalse(CanvasTypography.usesPreApi28SystemMedium(600, hasCustomBase = true))

        // System base (null) keeps sans-serif-medium for 500..649 and BOLD for >= 650
        assertFalse(CanvasTypography.usesPreApi28SystemMedium(400, hasCustomBase = false))
        assertTrue(CanvasTypography.usesPreApi28SystemMedium(500, hasCustomBase = false))
        assertTrue(CanvasTypography.usesPreApi28SystemMedium(600, hasCustomBase = false))
        assertTrue(CanvasTypography.usesPreApi28SystemMedium(649, hasCustomBase = false))
        assertFalse(CanvasTypography.usesPreApi28SystemMedium(650, hasCustomBase = false))
        assertEquals(Typeface.NORMAL, CanvasTypography.preApi28Style(600, hasCustomBase = false))
        assertEquals(Typeface.BOLD, CanvasTypography.preApi28Style(650, hasCustomBase = false))

        // Monospace uses BOLD from 600+
        assertEquals(Typeface.NORMAL, CanvasTypography.preApi28Style(500, hasCustomBase = true, monospace = true))
        assertEquals(Typeface.BOLD, CanvasTypography.preApi28Style(600, hasCustomBase = true, monospace = true))
        assertFalse(CanvasTypography.usesPreApi28SystemMedium(500, hasCustomBase = false, monospace = true))
    }

    @Test
    fun sfntVariableWeightAxisDetectorHandlesSyntheticAndBundledFonts() {
        assertFalse(hasVariableWeightAxis(ByteArray(0)))
        assertFalse(hasVariableWeightAxis(byteArrayOf(1, 2, 3, 4)))
        assertFalse(hasVariableWeightAxis(syntheticSfnt(axes = emptyList())))
        assertFalse(hasVariableWeightAxis(syntheticSfnt(axes = listOf(Triple("wdth", 75f, 125f)))))
        assertTrue(hasVariableWeightAxis(syntheticSfnt(axes = listOf(Triple("wght", 100f, 700f)))))
        assertTrue(hasVariableWeightAxis(syntheticSfnt(axes = listOf(Triple("wdth", 75f, 125f), Triple("wght", 200f, 800f)))))
        assertTrue(hasVariableWeightAxis(syntheticTtcfWithSingleFont(syntheticSfnt(axes = listOf(Triple("wght", 100f, 900f))))))

        // Verify directly against real bundled font assets when accessible from workspace
        val fontDir = listOf(File("src/main/res/font"), File("app/src/main/res/font")).firstOrNull { it.isDirectory }
        if (fontDir != null) {
            val oppoSans = File(fontDir, "oppo_sans_regular.ttf")
            val wenkai = File(fontDir, "lxgw_wenkai_regular.ttf")
            if (oppoSans.isFile) assertTrue("oppo_sans_regular.ttf must be detected as variable wght", hasVariableWeightAxis(oppoSans))
            if (wenkai.isFile) assertFalse("lxgw_wenkai_regular.ttf must be detected as static", hasVariableWeightAxis(wenkai))
        }
    }

    private fun syntheticSfnt(axes: List<Triple<String, Float, Float>>): ByteArray {
        val hasFvar = axes.isNotEmpty()
        val numTables = if (hasFvar) 1 else 0
        val tableDirSize = 12 + numTables * 16
        val fvarSize = if (hasFvar) 16 + axes.size * 20 else 0
        val buf = ByteBuffer.allocate(tableDirSize + fvarSize).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0x00010000) // TrueType sfntVersion
        buf.putShort(numTables.toShort())
        buf.putShort(0); buf.putShort(0); buf.putShort(0)
        if (hasFvar) {
            buf.put("fvar".toByteArray(Charsets.US_ASCII))
            buf.putInt(0) // checksum
            buf.putInt(tableDirSize) // offset
            buf.putInt(fvarSize) // length
            // fvar header
            buf.putShort(1); buf.putShort(0) // major/minor version
            buf.putShort(16) // axesArrayOffset
            buf.putShort(2) // reserved
            buf.putShort(axes.size.toShort()) // axisCount
            buf.putShort(20) // axisSize
            buf.putShort(0); buf.putShort(0) // instanceCount, instanceSize
            for ((tag, minVal, maxVal) in axes) {
                buf.put(tag.toByteArray(Charsets.US_ASCII))
                buf.putInt((minVal * 65536f).toInt())
                buf.putInt((((minVal + maxVal) / 2f) * 65536f).toInt())
                buf.putInt((maxVal * 65536f).toInt())
                buf.putShort(0); buf.putShort(0) // flags, axisNameID
            }
        }
        return buf.array()
    }

    private fun syntheticTtcfWithSingleFont(innerFont: ByteArray): ByteArray {
        val headerSize = 16
        val out = ByteBuffer.allocate(headerSize + innerFont.size).order(ByteOrder.BIG_ENDIAN)
        out.put("ttcf".toByteArray(Charsets.US_ASCII))
        out.putShort(1); out.putShort(0) // version 1.0
        out.putInt(1) // numFonts
        out.putInt(headerSize) // first font offset
        // Patch fvar table offset inside embedded sfnt relative to TTC file start
        val patched = innerFont.copyOf()
        val numTables = ((patched[4].toInt() and 0xFF) shl 8) or (patched[5].toInt() and 0xFF)
        if (numTables > 0) {
            val offsetBuf = ByteBuffer.wrap(patched, 12 + 8, 4).order(ByteOrder.BIG_ENDIAN)
            offsetBuf.putInt(offsetBuf.getInt(12 + 8) + headerSize)
        }
        out.put(patched)
        return out.array()
    }
}
