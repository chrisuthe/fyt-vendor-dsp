package com.chrisuthe.hudsp.feature

import com.chrisuthe.hudsp.control.ProfileStore
import com.chrisuthe.hudsp.control.SoundControl
import com.chrisuthe.hudsp.core.model.Channels
import com.chrisuthe.hudsp.core.model.CorrectionProfile
import com.chrisuthe.hudsp.core.model.CurvePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CorrectionApplierTest {

    private val slot = 0

    private fun profile(curve: List<Pair<Double, Double>>, overallGainDb: Double = 0.0) =
        CorrectionProfile("p", Channels.MONO, overallGainDb, curve.map { CurvePoint(it.first, it.second) })

    private val flat = profile(listOf(20.0 to 0.0, 20000.0 to 0.0))

    private class FakeSound(var activeMode: Int = 0, private val throwOn: String? = null) : SoundControl {
        val calls = mutableListOf<String>()
        override fun isAvailable() = true
        override fun readActiveEqMode(): Int = activeMode
        override fun setActiveEqMode(slot: Int) { maybeThrow("setActiveEqMode"); calls += "setActiveEqMode"; activeMode = slot }
        override fun setBandGains(slot: Int, stepIndices: List<Int>) { maybeThrow("setBandGains"); calls += "setBandGains" }
        override fun saveCustomEq(slot: Int) { maybeThrow("saveCustomEq"); calls += "saveCustomEq" }
        override fun readSpeakerGains() = IntArray(0)
        override fun setSpeakerGain(channel: Int, step: Int) {}
        override fun setBalanceFade(balance: Int, fade: Int) {}
        private fun maybeThrow(m: String) { if (m == throwOn) throw RuntimeException("boom in $m") }
    }

    private class FakeStore : ProfileStore {
        var slot: Int? = null
        var profile: CorrectionProfile? = null
        override fun record(slot: Int, profile: CorrectionProfile) { this.slot = slot; this.profile = profile }
        override fun ownedSlot() = slot
        override fun lastProfile() = profile
    }

    @Test
    fun apply_writes_fit_then_saves_then_sets_mode_in_order() {
        val sound = FakeSound()
        val r = CorrectionApplier(sound, FakeStore(), slot).apply(flat)
        assertTrue(r.success)
        assertEquals(listOf("setBandGains", "saveCustomEq", "setActiveEqMode"), sound.calls)
    }

    @Test
    fun apply_records_owned_slot_and_profile_in_store() {
        val store = FakeStore()
        CorrectionApplier(FakeSound(), store, slot).apply(flat)
        assertEquals(slot, store.ownedSlot())
        assertEquals(flat, store.lastProfile())
    }

    @Test
    fun apply_reports_failure_when_a_command_throws() {
        val store = FakeStore()
        val r = CorrectionApplier(FakeSound(throwOn = "saveCustomEq"), store, slot).apply(flat)
        assertFalse(r.success)                 // surfaced, not silent
        assertNull("must not record a profile on a failed apply", store.lastProfile())
    }

    @Test
    fun activeModeDrifted_true_when_mode_not_owned_slot() {
        val sound = FakeSound(activeMode = slot)
        val applier = CorrectionApplier(sound, FakeStore(), slot)
        assertFalse(applier.activeModeDrifted())
        sound.activeMode = 1 // user picked a stock preset
        assertTrue(applier.activeModeDrifted())
    }

    @Test
    fun apply_fails_gracefully_on_fit_time_error() {
        // A profile whose curve starts at 0 Hz makes BandFit's log10 interpolation produce NaN,
        // which roundToInt rejects by throwing. apply() must catch that and report failure, never
        // let the throw escape and crash the process.
        val bad = profile(listOf(0.0 to 0.0, 20000.0 to 0.0))
        val r = CorrectionApplier(FakeSound(), FakeStore(), slot).apply(bad)
        assertFalse(r.success)
    }

    @Test
    fun apply_surfaces_clamped_bands() {
        // A +20 dB curve exceeds +-15 dB at every band -> clamped list non-empty.
        val r = CorrectionApplier(FakeSound(), FakeStore(), slot)
            .apply(profile(listOf(20.0 to 20.0, 20000.0 to 20.0)))
        assertTrue(r.success)
        assertTrue(r.clampedBands.isNotEmpty())
    }
}
