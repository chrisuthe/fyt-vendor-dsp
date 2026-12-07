package com.chrisuthe.hudsp.core

import com.chrisuthe.hudsp.core.model.Channels
import com.chrisuthe.hudsp.core.model.CorrectionProfile
import com.chrisuthe.hudsp.core.model.CurvePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BandFitTest {

    private fun profile(
        curve: List<Pair<Double, Double>>,
        overallGainDb: Double = 0.0,
        channels: Channels = Channels.MONO,
    ) = CorrectionProfile(
        name = "t",
        channels = channels,
        overallGainDb = overallGainDb,
        curve = curve.map { CurvePoint(it.first, it.second) },
    )

    @Test
    fun interpolates_between_points() {
        // Linear in dB over log10(freq): the log-midpoint of [100,1000] is 10^2.5,
        // where a 0->6 dB ramp reads 3.0 dB -> step round(3.0/1.5)=2.
        // (A linear-in-frequency interp would give ~1.44 dB -> step 1, so this distinguishes them.)
        val logMid = Math.pow(10.0, 2.5)
        val fit = BandFit.fitToBands(profile(listOf(100.0 to 0.0, 1000.0 to 6.0)), listOf(logMid))
        assertEquals(listOf(2), fit.stepIndices)
    }

    @Test
    fun quantizes_to_1p5_db_steps() {
        // 4.0 dB / 1.5 = 2.667 -> nearest step 3 (= +4.5 dB). Rule: Kotlin roundToInt (nearest).
        val fit = BandFit.fitToBands(profile(listOf(100.0 to 4.0, 1000.0 to 4.0)), listOf(300.0))
        assertEquals(listOf(3), fit.stepIndices)
    }

    @Test
    fun clamps_beyond_plus_minus_15db() {
        // 20 dB ask -> step round(13.33)=13 -> clamped to +10; the band index is surfaced.
        val fit = BandFit.fitToBands(profile(listOf(100.0 to 20.0, 1000.0 to 20.0)), listOf(300.0))
        assertEquals(listOf(10), fit.stepIndices)
        assertEquals(listOf(0), fit.clampedBands)
    }

    @Test
    fun holds_endpoint_outside_curve_range() {
        // Centers below the first / above the last curve point hold the nearest endpoint; no NaN.
        val fit = BandFit.fitToBands(
            profile(listOf(100.0 to 2.0, 1000.0 to -4.0)),
            listOf(50.0, 5000.0),
        )
        assertEquals(listOf(1, -3), fit.stepIndices) // round(2/1.5)=1 ; round(-4/1.5)=-3
        assertTrue(fit.clampedBands.isEmpty())
    }

    @Test
    fun applies_overall_gain_as_offset() {
        // Flat 0 dB curve with -3 dB master trim -> -3 dB at every band -> step round(-2.0)=-2.
        val fit = BandFit.fitToBands(
            profile(listOf(100.0 to 0.0, 1000.0 to 0.0), overallGainDb = -3.0),
            listOf(300.0),
        )
        assertEquals(listOf(-2), fit.stepIndices)
    }

    @Test
    fun clamps_positive_overall_gain_to_zero() {
        // Spec: overall_gain_db is a master trim that never raises above 0.
        val fit = BandFit.fitToBands(
            profile(listOf(100.0 to 0.0, 1000.0 to 0.0), overallGainDb = 6.0),
            listOf(300.0),
        )
        assertEquals(listOf(0), fit.stepIndices)
    }
}
