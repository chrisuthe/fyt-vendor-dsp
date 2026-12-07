package com.chrisuthe.hudsp.feature

import com.chrisuthe.hudsp.control.ProfileStore
import com.chrisuthe.hudsp.control.SoundControl
import com.chrisuthe.hudsp.core.Ak7738Bands
import com.chrisuthe.hudsp.core.BandFit
import com.chrisuthe.hudsp.core.model.CorrectionProfile

/** Outcome of applying a correction: whether it took, and which bands were clamped to +-15 dB. */
data class ApplyResult(
    val success: Boolean,
    val clampedBands: List<Int>,
    val error: String? = null,
)

/**
 * Applies a parsed [CorrectionProfile] to the graphic EQ (Layer 1) and tracks the owned slot.
 *
 * Order matters: fit the curve, write the 36 band gains, persist them with save-custom, then make
 * the owned slot the active mode (the keep-alive re-applies whatever mode is active, so activating
 * our slot is what makes the correction stick). Each step is checked; if any sound command fails,
 * [apply] reports failure and does not record a profile, so a partial write is never mistaken for a
 * clean apply (design Review Focus #3).
 *
 * [activeModeDrifted] lets the UI detect, on foreground, that the user picked a stock preset and the
 * correction is no longer active (Review Focus #4); there is no background watcher.
 */
class CorrectionApplier(
    private val sound: SoundControl,
    private val store: ProfileStore,
    private val ownedSlot: Int = DEFAULT_SLOT,
) {

    fun apply(profile: CorrectionProfile): ApplyResult {
        // The fit is inside the try as well: a malformed profile that slips past parsing (e.g. a
        // non-positive curve frequency, or a corrupt stored profile) can make the fit throw, and
        // that must surface as a failed apply, never escape as an uncaught crash.
        return try {
            val fit = BandFit.fitToBands(profile, Ak7738Bands.centersHz)
            sound.setBandGains(ownedSlot, fit.stepIndices)
            sound.saveCustomEq(ownedSlot)
            sound.setActiveEqMode(ownedSlot)
            store.record(ownedSlot, profile)
            ApplyResult(success = true, clampedBands = fit.clampedBands)
        } catch (t: Throwable) {
            ApplyResult(success = false, clampedBands = emptyList(), error = t.message ?: t.toString())
        }
    }

    /** True if the active EQ mode is no longer the slot we own (a stock preset was selected). */
    fun activeModeDrifted(): Boolean = sound.readActiveEqMode() != ownedSlot

    companion object {
        /** The EQ slot this app owns in v1 (confirmed/adjusted during on-device verification). */
        const val DEFAULT_SLOT = 0
    }
}
