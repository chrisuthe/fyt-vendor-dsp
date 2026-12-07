package com.chrisuthe.hudsp.core.measurement

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sin

/**
 * Generator for an exponential (logarithmic) sine sweep — the measurement stimulus.
 *
 * A log sweep spends equal time per octave, so it puts roughly constant energy in each octave of the
 * capture (good SNR across the whole band, including the dense sub-470 Hz room-mode bands the AK7738
 * EQ cares about), and its harmonic distortion products fold into a separable part of the impulse
 * response. Raised-cosine fades at both ends suppress the start/stop click that would otherwise smear
 * the spectrum.
 *
 * Instantaneous frequency is `f0 * exp(t/T * ln(f1/f0))`, rising from [f0] to [f1] over [durationSec].
 */
internal object LogSweep {

    /** Returns the sweep samples in `[-1, 1]`, length `round(sampleRate * durationSec)`. */
    fun generate(
        sampleRate: Int,
        f0: Double = 20.0,
        f1: Double = 20_000.0,
        durationSec: Double = 12.0,
        fadeSec: Double = 0.02,
    ): DoubleArray {
        require(sampleRate > 0) { "sampleRate must be positive" }
        require(f0 > 0.0 && f1 > f0) { "require 0 < f0 < f1" }
        require(durationSec > 0.0) { "durationSec must be positive" }

        val n = Math.round(sampleRate * durationSec).toInt()
        val out = DoubleArray(n)
        val t = durationSec
        val k = ln(f1 / f0)
        val amp = 2.0 * PI * f0 * t / k
        for (i in 0 until n) {
            val tt = i.toDouble() / sampleRate
            out[i] = sin(amp * (exp(tt / t * k) - 1.0))
        }

        val fn = min((sampleRate * fadeSec).toInt(), n / 2).coerceAtLeast(1)
        for (i in 0 until fn) {
            val w = 0.5 * (1.0 - cos(PI * i / fn))
            out[i] *= w
            out[n - 1 - i] *= w
        }
        return out
    }

    /** Instantaneous frequency (Hz) of the sweep at sample [index], for test/inspection. */
    fun instantaneousHz(index: Int, sampleRate: Int, f0: Double, f1: Double, durationSec: Double): Double {
        val tt = index.toDouble() / sampleRate
        return f0 * exp(tt / durationSec * ln(f1 / f0))
    }
}
