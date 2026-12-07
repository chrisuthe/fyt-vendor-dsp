package com.chrisuthe.hudsp.feature

import com.chrisuthe.hudsp.control.SoundControl
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeakerLevelsTest {

    private class FakeSound : SoundControl {
        var lastBalance: Int? = null
        var lastFade: Int? = null
        override fun isAvailable() = true
        override fun readActiveEqMode() = 0
        override fun setActiveEqMode(slot: Int) {}
        override fun setBandGains(slot: Int, stepIndices: List<Int>) {}
        override fun saveCustomEq(slot: Int) {}
        override fun readSpeakerGains() = IntArray(0)
        override fun setSpeakerGain(channel: Int, step: Int) {}
        override fun setBalanceFade(balance: Int, fade: Int) { lastBalance = balance; lastFade = fade }
    }

    @Test
    fun set_balance_writes_balance_with_current_fade() {
        val sound = FakeSound()
        val levels = SpeakerLevels(sound)
        levels.setFade(3)
        levels.setBalance(-2)
        assertEquals(-2, sound.lastBalance) // both axes written together
        assertEquals(3, sound.lastFade)
    }

    @Test
    fun set_fade_writes_fade_with_current_balance() {
        val sound = FakeSound()
        val levels = SpeakerLevels(sound)
        levels.setBalance(5)
        levels.setFade(-4)
        assertEquals(5, sound.lastBalance)
        assertEquals(-4, sound.lastFade)
    }

    @Test
    fun state_reflects_last_values() {
        val levels = SpeakerLevels(FakeSound())
        levels.setBalance(7)
        levels.setFade(-1)
        assertEquals(7, levels.balance)
        assertEquals(-1, levels.fade)
    }
}
