package com.chrisuthe.hudsp.feature

import com.chrisuthe.hudsp.control.SoundControl

/**
 * Layer 2 — speaker levels, the way the stock AK7738 hardware exposes them over no-root IPC:
 * balance (left/right) and fade (front/rear). The driver derives the per-channel gains from
 * these; there is no independent 6-channel trim command in the stock IPC vocabulary (that would
 * need a VOLUME_OFFSET STORE write plus a module reload, deferred past v1).
 *
 * Both axes are written together on any change, and the server persists them on set (no save
 * step). State mirrors the last values written.
 */
class SpeakerLevels(private val sound: SoundControl) {

    var balance: Int = 0
        private set
    var fade: Int = 0
        private set

    fun setBalance(value: Int) {
        balance = value
        push()
    }

    fun setFade(value: Int) {
        fade = value
        push()
    }

    private fun push() = sound.setBalanceFade(balance, fade)
}
