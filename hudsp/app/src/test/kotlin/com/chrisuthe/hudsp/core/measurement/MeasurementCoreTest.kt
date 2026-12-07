package com.chrisuthe.hudsp.core.measurement

import com.chrisuthe.hudsp.core.Ak7738Bands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class MeasurementCoreTest {

    // ---- Fft ----

    @Test
    fun fft_puts_a_pure_tone_in_its_bin() {
        val n = 1024
        val k = 37
        val re = DoubleArray(n) { cos(2 * PI * k * it / n) }
        val im = DoubleArray(n)
        Fft.transform(re, im, inverse = false)
        var peak = -1
        var peakMag = -1.0
        for (b in 0 until n / 2) {
            val m = hypot(re[b], im[b])
            if (m > peakMag) { peakMag = m; peak = b }
        }
        assertEquals("tone should land in bin k", k, peak)
    }

    @Test
    fun fft_inverse_round_trips() {
        val n = 2048
        val re = DoubleArray(n) { sin(0.013 * it) + 0.5 * cos(0.07 * it) }
        val im = DoubleArray(n)
        val orig = re.copyOf()
        Fft.transform(re, im, inverse = false)
        Fft.transform(re, im, inverse = true)
        for (i in 0 until n) {
            assertEquals(orig[i], re[i], 1e-9)
            assertEquals(0.0, im[i], 1e-9)
        }
    }

    // ---- LogSweep ----

    @Test
    fun sweep_has_expected_length_bounds_and_faded_ends() {
        val fs = 48_000
        val sweep = LogSweep.generate(fs, f0 = 18.0, f1 = 22_000.0, durationSec = 1.0, fadeSec = 0.01)
        assertEquals(48_000, sweep.size)
        for (s in sweep) assertTrue("sample in range", s in -1.0..1.0)
        assertTrue("start faded to ~0", abs(sweep.first()) < 1e-3)
        assertTrue("end faded to ~0", abs(sweep.last()) < 1e-3)
    }

    @Test
    fun sweep_frequency_rises_from_f0_to_f1() {
        val fs = 48_000
        val f0 = 20.0
        val f1 = 20_000.0
        val dur = 2.0
        assertEquals(f0, LogSweep.instantaneousHz(0, fs, f0, f1, dur), 0.01)
        assertEquals(f1, LogSweep.instantaneousHz((fs * dur).toInt(), fs, f0, f1, dur), 1.0)
        // Monotonic increase.
        val mid = LogSweep.instantaneousHz((fs * dur / 2).toInt(), fs, f0, f1, dur)
        assertTrue(mid > f0 && mid < f1)
    }

    // ---- TransferFunction ----

    @Test
    fun flat_gain_is_recovered_at_every_band() {
        val fs = 48_000
        val stimulus = LogSweep.generate(fs, f0 = 18.0, f1 = 22_000.0, durationSec = 1.0, fadeSec = 0.01)
        val gain = 0.5
        val capture = DoubleArray(stimulus.size) { stimulus[it] * gain }

        val bands = TransferFunction.magnitudeAtBands(stimulus, capture, fs, Ak7738Bands.centersHz)
        val expectedDb = 20.0 * kotlin.math.log10(gain) // ~ -6.02
        assertEquals(Ak7738Bands.centersHz.size, bands.size)
        for (b in bands) {
            assertEquals("band ${b.freqHz} Hz", expectedDb, b.gainDb, 0.2)
        }
    }

    @Test
    fun a_peaking_filter_shows_up_at_its_center_band() {
        val fs = 48_000
        val stimulus = LogSweep.generate(fs, f0 = 18.0, f1 = 22_000.0, durationSec = 2.0, fadeSec = 0.01)
        // RBJ peaking EQ: +10 dB, Q=1, centered at 1 kHz — a real spectral bump the pipeline must track.
        val capture = peakingBiquad(stimulus, fs, centerHz = 1000.0, gainDb = 10.0, q = 1.0)

        val bands = TransferFunction.magnitudeAtBands(stimulus, capture, fs, Ak7738Bands.centersHz)
        fun at(fc: Double) = bands.first { it.freqHz == fc }.gainDb
        val peak = at(1000.0)
        val low = at(100.0)
        val high = at(6100.0)
        assertTrue("peak ($peak dB) well above 100 Hz ($low dB)", peak - low > 4.0)
        assertTrue("peak ($peak dB) well above 6.1 kHz ($high dB)", peak - high > 4.0)
        assertTrue("peak boost is in the right ballpark", peak - low in 5.0..14.0)
    }

    /** Direct-Form-I RBJ peaking EQ, applied in time domain, for the shape-tracking test. */
    private fun peakingBiquad(x: DoubleArray, fs: Int, centerHz: Double, gainDb: Double, q: Double): DoubleArray {
        val a = Math.pow(10.0, gainDb / 40.0)
        val w0 = 2 * PI * centerHz / fs
        val alpha = sin(w0) / (2 * q)
        val cw = cos(w0)
        val b0 = 1 + alpha * a
        val b1 = -2 * cw
        val b2 = 1 - alpha * a
        val a0 = 1 + alpha / a
        val a1 = -2 * cw
        val a2 = 1 - alpha / a
        val nb0 = b0 / a0; val nb1 = b1 / a0; val nb2 = b2 / a0
        val na1 = a1 / a0; val na2 = a2 / a0
        val y = DoubleArray(x.size)
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        for (i in x.indices) {
            val xi = x[i]
            val yi = nb0 * xi + nb1 * x1 + nb2 * x2 - na1 * y1 - na2 * y2
            y[i] = yi
            x2 = x1; x1 = xi; y2 = y1; y1 = yi
        }
        return y
    }
}
