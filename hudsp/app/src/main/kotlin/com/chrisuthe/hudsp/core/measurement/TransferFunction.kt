package com.chrisuthe.hudsp.core.measurement

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Derives the in-cabin magnitude response from a measurement: the frequency-domain transfer function
 * `H = Y / X` of the captured signal [Y] over the known stimulus [X], sampled at a set of band
 * centers.
 *
 * Using `H = Y / X` directly (rather than Farina inverse-filter deconvolution) keeps the result free
 * of any sweep-normalization constant: for a linear system `y = x * h`, `FFT(y) / FFT(x) = H` exactly
 * at every bin that carries stimulus energy — and a full-band log sweep carries energy everywhere in
 * `[f0, f1]`. Low-energy bins are regularized with a tiny epsilon so out-of-band noise can't blow up.
 *
 * The result is *relative*: it describes shape, not absolute SPL. [BandMagnitude.gainDb] at each
 * center is the fractional-octave average of `20·log10|H|` around that center, which is what a
 * correction step inverts and hands to `BandFit`.
 */
internal object TransferFunction {

    data class BandMagnitude(val freqHz: Double, val gainDb: Double)

    /**
     * @param octaveFraction 3.0 means 1/3-octave averaging around each center.
     */
    fun magnitudeAtBands(
        stimulus: DoubleArray,
        capture: DoubleArray,
        sampleRate: Int,
        centersHz: List<Double>,
        octaveFraction: Double = 6.0,
    ): List<BandMagnitude> {
        require(sampleRate > 0) { "sampleRate must be positive" }
        val n = Fft.nextPow2(max(stimulus.size, capture.size))
        val xr = DoubleArray(n); val xi = DoubleArray(n)
        val yr = DoubleArray(n); val yi = DoubleArray(n)
        stimulus.copyInto(xr)
        capture.copyInto(yr)
        Fft.transform(xr, xi, inverse = false)
        Fft.transform(yr, yi, inverse = false)

        val half = n / 2
        var maxXpow = 0.0
        for (b in 0 until half) {
            val p = xr[b] * xr[b] + xi[b] * xi[b]
            if (p > maxXpow) maxXpow = p
        }
        val eps = (if (maxXpow > 0.0) maxXpow else 1.0) * 1e-12

        val magDb = DoubleArray(half)
        for (b in 0 until half) {
            val xpow = xr[b] * xr[b] + xi[b] * xi[b] + eps
            // H = Y * conj(X) / |X|^2
            val hr = (yr[b] * xr[b] + yi[b] * xi[b]) / xpow
            val hi = (yi[b] * xr[b] - yr[b] * xi[b]) / xpow
            val mag = sqrt(hr * hr + hi * hi)
            magDb[b] = 20.0 * log10(max(mag, 1e-12))
        }

        val binHz = sampleRate.toDouble() / n
        val edge = 2.0.pow(1.0 / (2.0 * octaveFraction))
        return centersHz.map { fc ->
            val b0 = max(1, floor((fc / edge) / binHz).toInt())
            val b1 = minOf(half - 1, ceil((fc * edge) / binHz).toInt())
            val gain = if (b1 >= b0) {
                var sum = 0.0
                for (b in b0..b1) sum += magDb[b]
                sum / (b1 - b0 + 1)
            } else {
                val b = (fc / binHz).toInt().coerceIn(1, half - 1)
                magDb[b]
            }
            BandMagnitude(fc, gain)
        }
    }
}
