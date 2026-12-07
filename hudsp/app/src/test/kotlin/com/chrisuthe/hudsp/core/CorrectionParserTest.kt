package com.chrisuthe.hudsp.core

import com.chrisuthe.hudsp.core.model.Channels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CorrectionParserTest {

    private val validMono = """
        {
          "format": "headunit-correction/1",
          "name": "WK2 driver seat 2026-12-04",
          "channels": "mono",
          "overall_gain_db": -6.0,
          "curve": [[20, 2.5], [63, -3.0], [125, -5.0], [20000, -1.5]]
        }
    """.trimIndent()

    @Test
    fun parses_valid_mono_profile() {
        val profile = CorrectionParser.parse(validMono).getOrThrow()
        assertEquals("WK2 driver seat 2026-12-04", profile.name)
        assertEquals(Channels.MONO, profile.channels)
        assertEquals(4, profile.curve.size)
        assertEquals(20.0, profile.curve.first().freqHz, 1e-9)
        assertEquals(2.5, profile.curve.first().gainDb, 1e-9)
        assertEquals(20000.0, profile.curve.last().freqHz, 1e-9)
    }

    @Test
    fun reads_overall_gain_db() {
        val profile = CorrectionParser.parse(validMono).getOrThrow()
        assertEquals(-6.0, profile.overallGainDb, 1e-9)
    }

    @Test
    fun parses_stereo_channels() {
        val json = validMono.replace("\"mono\"", "\"stereo\"")
        val profile = CorrectionParser.parse(json).getOrThrow()
        assertEquals(Channels.STEREO, profile.channels)
    }

    @Test
    fun rejects_wrong_format_tag() {
        val json = validMono.replace("headunit-correction/1", "something-else/9")
        assertTrue(CorrectionParser.parse(json).isFailure)
    }

    @Test
    fun rejects_non_ascending_frequencies() {
        val json = validMono.replace("[[20, 2.5], [63, -3.0], [125, -5.0], [20000, -1.5]]",
            "[[63, -3.0], [20, 2.5], [20000, -1.5]]")
        assertTrue(CorrectionParser.parse(json).isFailure)
    }

    @Test
    fun rejects_non_json_input() {
        assertTrue(CorrectionParser.parse("not json at all {{{").isFailure)
    }

    @Test
    fun rejects_non_positive_frequency() {
        // 0 Hz / negative freq would make log10 produce NaN downstream and crash the fit.
        val zero = validMono.replace("[20, 2.5]", "[0, 2.5]")
        assertTrue(CorrectionParser.parse(zero).isFailure)
        val neg = validMono.replace("[20, 2.5]", "[-5, 2.5]")
        assertTrue(CorrectionParser.parse(neg).isFailure)
    }

    @Test
    fun rejects_empty_curve() {
        val json = validMono.replace("[[20, 2.5], [63, -3.0], [125, -5.0], [20000, -1.5]]", "[]")
        assertTrue(CorrectionParser.parse(json).isFailure)
    }

    @Test
    fun rejects_malformed_curve_point() {
        // A point that is not a [freq, gain] pair must be rejected, not crash.
        val json = validMono.replace("[20, 2.5]", "[20]")
        assertTrue(CorrectionParser.parse(json).isFailure)
    }
}
