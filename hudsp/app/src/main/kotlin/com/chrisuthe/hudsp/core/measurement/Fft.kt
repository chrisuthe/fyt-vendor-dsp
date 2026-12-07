package com.chrisuthe.hudsp.core.measurement

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * In-place iterative radix-2 Cooley-Tukey FFT over parallel real/imaginary arrays.
 *
 * Pure Kotlin, no Android or external dependency, so the whole measurement pipeline is unit-testable
 * off-device. Arrays must be a power-of-two length ([nextPow2] pads inputs for callers). The inverse
 * transform divides by N, so `transform(x, inverse=false)` then `transform(x, inverse=true)` is the
 * identity (within floating error).
 */
internal object Fft {

    fun transform(re: DoubleArray, im: DoubleArray, inverse: Boolean) {
        val n = re.size
        require(n == im.size) { "re/im length mismatch" }
        require(n > 0 && (n and (n - 1)) == 0) { "size must be a power of two, was $n" }

        // Bit-reversal permutation.
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }

        // Butterfly stages.
        var len = 2
        while (len <= n) {
            val ang = (if (inverse) 2.0 else -2.0) * PI / len
            val wr = cos(ang)
            val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cwr = 1.0
                var cwi = 0.0
                val half = len / 2
                for (k in 0 until half) {
                    val ar = re[i + k]
                    val ai = im[i + k]
                    val br = re[i + k + half] * cwr - im[i + k + half] * cwi
                    val bi = re[i + k + half] * cwi + im[i + k + half] * cwr
                    re[i + k] = ar + br
                    im[i + k] = ai + bi
                    re[i + k + half] = ar - br
                    im[i + k + half] = ai - bi
                    val ncwr = cwr * wr - cwi * wi
                    cwi = cwr * wi + cwi * wr
                    cwr = ncwr
                }
                i += len
            }
            len = len shl 1
        }

        if (inverse) {
            val inv = 1.0 / n
            for (i in 0 until n) {
                re[i] *= inv
                im[i] *= inv
            }
        }
    }

    /** Smallest power of two >= [v] (minimum 1). */
    fun nextPow2(v: Int): Int {
        var p = 1
        while (p < v) p = p shl 1
        return p
    }
}
