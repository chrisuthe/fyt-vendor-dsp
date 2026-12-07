package com.chrisuthe.hudsp.feature

import com.chrisuthe.hudsp.control.ProfileStore
import com.chrisuthe.hudsp.control.SoundControl

/**
 * Flattens Layer 1 (the graphic EQ) for taking a measurement, leaving Layer 2 (per-speaker
 * trims / balance / fade) untouched, then restores the last applied correction on exit.
 *
 * A room measurement must capture the system's own response, so the EQ correction is removed
 * while measuring; the physical speaker levels stay, because they are part of what is being
 * measured. [enter] writes 36 flat bands to the owned slot and activates it; [exit] re-applies
 * the stored last profile through [CorrectionApplier].
 */
class MeasurementMode(
    private val sound: SoundControl,
    private val store: ProfileStore,
    private val applier: CorrectionApplier,
    private val ownedSlot: Int = CorrectionApplier.DEFAULT_SLOT,
) {
    private var active = false

    fun isActive(): Boolean = active

    fun enter() {
        sound.setBandGains(ownedSlot, List(36) { 0 })
        sound.saveCustomEq(ownedSlot)
        sound.setActiveEqMode(ownedSlot)
        active = true
    }

    /**
     * Restores the last applied correction. Returns the apply result so the caller can tell the
     * user whether the correction actually came back (a failed restore leaves the EQ flat), or
     * null if nothing was ever applied. Measurement mode is marked inactive either way.
     */
    fun exit(): ApplyResult? {
        val result = store.lastProfile()?.let { applier.apply(it) }
        active = false
        return result
    }
}
