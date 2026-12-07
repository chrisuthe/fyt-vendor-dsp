package com.chrisuthe.hudsp.core.model

/** One point on an imported target curve: a frequency and the gain the producer wants there. */
data class CurvePoint(val freqHz: Double, val gainDb: Double)

/** Whether the imported curve is a single (stereo-linked) response or separate L/R. */
enum class Channels { MONO, STEREO }

/**
 * A parsed, validated `headunit-correction/1` profile. The curve is non-empty and strictly
 * ascending in frequency; [overallGainDb] is the producer's recommended master trim (applied
 * by the band fit, never raising above 0). Device-independent; holds no hardware step values.
 */
data class CorrectionProfile(
    val name: String,
    val channels: Channels,
    val overallGainDb: Double,
    val curve: List<CurvePoint>,
)
