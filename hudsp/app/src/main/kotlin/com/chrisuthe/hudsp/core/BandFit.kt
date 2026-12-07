package com.chrisuthe.hudsp.core

import com.chrisuthe.hudsp.core.model.CorrectionProfile
import com.chrisuthe.hudsp.core.model.CurvePoint
import kotlin.math.log10
import kotlin.math.roundToInt

/** The result of fitting a target curve to the 36-band graphic EQ. */
data class BandFitResult(
    /** One step index per band center, in EQ step domain: `[-10, 10]`, dB = step * 1.5. */
    val stepIndices: List<Int>,
    /** Band indices whose ideal gain exceeded +-15 dB and was clamped; surfaced to the user. */
    val clampedBands: List<Int>,
)

/**
 * Fits an imported [CorrectionProfile] curve onto the AK7738's fixed band centers, producing
 * quantized step indices ready to write over [com.chrisuthe.hudsp.control.SoundControl].
 *
 * Pure and table-independent: the caller supplies the center frequencies (the real 36 come from
 * [Ak7738Bands] in a later change; tests pass synthetic centers). Interpolation is linear in dB
 * over log10(frequency); centers outside the curve's range hold the nearest endpoint (never NaN
 * or wild extrapolation). The producer's `overall_gain_db` is a master trim that only attenuates
 * (positive values are clamped to 0, per the design). Gains are quantized to the nearest 1.5 dB
 * step and clamped to `[-10, 10]`; clamped band indices are reported, never applied silently.
 *
 * In v1 the interchange carries a single curve, so MONO and STEREO fit identically; per-channel
 * reduction would land here if a future format encodes separate L/R responses.
 */
object BandFit {

    private const val STEP_DB = 1.5
    private const val MIN_STEP = -10
    private const val MAX_STEP = 10

    fun fitToBands(profile: CorrectionProfile, centersHz: List<Double>): BandFitResult {
        val curve = profile.curve
        val masterTrim = profile.overallGainDb.coerceAtMost(0.0)

        val steps = ArrayList<Int>(centersHz.size)
        val clamped = ArrayList<Int>()
        for ((i, fc) in centersHz.withIndex()) {
            val gainDb = interpolate(curve, fc) + masterTrim
            val rawStep = (gainDb / STEP_DB).roundToInt()
            val step = rawStep.coerceIn(MIN_STEP, MAX_STEP)
            if (step != rawStep) clamped.add(i)
            steps.add(step)
        }
        return BandFitResult(steps, clamped)
    }

    /** Linear-in-dB interpolation over log10(frequency), holding endpoints outside the range. */
    private fun interpolate(curve: List<CurvePoint>, fc: Double): Double {
        val first = curve.first()
        val last = curve.last()
        if (fc <= first.freqHz) return first.gainDb
        if (fc >= last.freqHz) return last.gainDb
        for (i in 1 until curve.size) {
            val hi = curve[i]
            if (fc <= hi.freqHz) {
                val lo = curve[i - 1]
                val t = (log10(fc) - log10(lo.freqHz)) / (log10(hi.freqHz) - log10(lo.freqHz))
                return lo.gainDb + t * (hi.gainDb - lo.gainDb)
            }
        }
        return last.gainDb // unreachable: the fc >= last guard covers the tail
    }
}
