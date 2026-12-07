package com.chrisuthe.hudsp.feature

import com.chrisuthe.hudsp.core.CorrectionParser
import com.chrisuthe.hudsp.core.ImportBoundary
import com.chrisuthe.hudsp.core.model.CorrectionProfile
import java.util.Locale
import kotlin.math.roundToInt

/** A decoded, validated import awaiting the user's confirmation, or a rejection. */
sealed interface StageOutcome {
    data class Staged(val profile: CorrectionProfile, val summary: String) : StageOutcome
    data class Failed(val message: String) : StageOutcome
}

/**
 * Decodes and validates an imported correction WITHOUT applying it, producing a short summary for
 * a confirmation prompt.
 *
 * Profiles that arrive from another app (a VIEW or SEND intent) are staged, never auto-applied:
 * the stager depends only on [ImportBoundary] and [CorrectionParser] and holds no
 * [com.chrisuthe.hudsp.control.SoundControl], so a staged import structurally cannot touch the DSP
 * until the user taps Apply. This closes the drive-by path where any app could silently change the
 * system-wide EQ by firing an intent at the exported activity.
 */
object ImportStager {

    fun stage(bytes: ByteArray): StageOutcome {
        val json = ImportBoundary.decode(bytes)
            .getOrElse { return StageOutcome.Failed(it.message ?: "could not read file") }
        val profile = CorrectionParser.parse(json)
            .getOrElse { return StageOutcome.Failed(it.message ?: "invalid correction file") }
        return StageOutcome.Staged(profile, summarize(profile))
    }

    /** A one-line description of what the user is about to apply, for the confirmation prompt. */
    fun summarize(profile: CorrectionProfile): String {
        val lo = profile.curve.first().freqHz.roundToInt()
        val hi = profile.curve.last().freqHz.roundToInt()
        val gain = String.format(Locale.US, "%+.1f", profile.overallGainDb)
        val channels = profile.channels.name.lowercase(Locale.US)
        return "\"${profile.name}\": $channels, ${profile.curve.size} points, $lo-$hi Hz, " +
            "overall gain $gain dB"
    }
}
