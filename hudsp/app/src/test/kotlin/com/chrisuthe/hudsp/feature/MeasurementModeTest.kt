package com.chrisuthe.hudsp.feature

import com.chrisuthe.hudsp.control.ProfileStore
import com.chrisuthe.hudsp.control.SoundControl
import com.chrisuthe.hudsp.core.model.Channels
import com.chrisuthe.hudsp.core.model.CorrectionProfile
import com.chrisuthe.hudsp.core.model.CurvePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeasurementModeTest {

    private val slot = 0

    private val lastProfile = CorrectionProfile(
        "last", Channels.MONO, 0.0,
        listOf(CurvePoint(20.0, 12.0), CurvePoint(20000.0, 12.0)), // non-flat -> restore is visible
    )

    private class FakeSound : SoundControl {
        var lastBandGains: List<Int>? = null
        var speakerWrites = 0
        var activeMode = -1
        var failNextBandWrite = false
        val saveCalls = mutableListOf<Int>()
        override fun isAvailable() = true
        override fun readActiveEqMode() = activeMode
        override fun setActiveEqMode(slot: Int) { activeMode = slot }
        override fun setBandGains(slot: Int, stepIndices: List<Int>) {
            if (failNextBandWrite) { failNextBandWrite = false; throw RuntimeException("boom") }
            lastBandGains = stepIndices
        }
        override fun saveCustomEq(slot: Int) { saveCalls += slot }
        override fun readSpeakerGains() = IntArray(0)
        override fun setSpeakerGain(channel: Int, step: Int) { speakerWrites++ }
        override fun setBalanceFade(balance: Int, fade: Int) { speakerWrites++ }
    }

    private class FakeStore(private val last: CorrectionProfile?) : ProfileStore {
        override fun record(slot: Int, profile: CorrectionProfile) {}
        override fun ownedSlot() = 0
        override fun lastProfile() = last
    }

    private fun mode(sound: FakeSound, store: ProfileStore) =
        MeasurementMode(sound, store, CorrectionApplier(sound, store, slot), slot)

    @Test
    fun enter_writes_flat_curve_to_owned_slot_and_saves() {
        val sound = FakeSound()
        mode(sound, FakeStore(lastProfile)).enter()
        assertEquals(List(36) { 0 }, sound.lastBandGains)
        assertEquals(listOf(slot), sound.saveCalls)
        assertEquals(slot, sound.activeMode)
    }

    @Test
    fun enter_leaves_speaker_gains_untouched() {
        val sound = FakeSound()
        mode(sound, FakeStore(lastProfile)).enter()
        assertEquals(0, sound.speakerWrites)
    }

    @Test
    fun exit_restores_last_profile() {
        val sound = FakeSound()
        val m = mode(sound, FakeStore(lastProfile))
        m.enter()
        m.exit()
        // After restore, the bands are the fit of the non-flat last profile, not the flat curve.
        assertTrue("expected restored non-flat bands", sound.lastBandGains!!.any { it != 0 })
    }

    @Test
    fun exit_reports_failed_restore() {
        val sound = FakeSound()
        val m = mode(sound, FakeStore(lastProfile))
        m.enter()
        sound.failNextBandWrite = true // the restore apply will fail
        val r = m.exit()
        assertNotNull("exit must return the restore result", r)
        assertFalse("a failed restore must not report success", r!!.success)
    }

    @Test
    fun isActive_reflects_state() {
        val m = mode(FakeSound(), FakeStore(lastProfile))
        assertFalse(m.isActive())
        m.enter()
        assertTrue(m.isActive())
        m.exit()
        assertFalse(m.isActive())
    }
}
