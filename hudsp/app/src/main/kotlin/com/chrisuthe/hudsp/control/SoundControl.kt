package com.chrisuthe.hudsp.control

/**
 * The transport seam between the pure correction core and the car's sound hardware.
 *
 * The v1 implementation ([SyuIpcSoundControl], built in Task 4) drives the AK7738 DSP over
 * the unguarded `com.syu.ms` IPC with no root. A rooted-CRAM implementation is the documented
 * fallback and is not built in v1. Everything above this interface (parsing, band fitting,
 * apply orchestration, measurement mode) is device-independent and JVM-unit-testable against a
 * fake implementation of this interface.
 *
 * EQ model: 36 bands, stereo-linked, gain-only (fixed Fc/Q). A band gain is a quantized step
 * index in `[-10, 10]`, where dB = index * 1.5 (so +-15 dB in 1.5 dB steps). The band curve
 * persists only after [saveCustomEq]; per-speaker trims and balance/fade persist on set.
 */
interface SoundControl {

    /** True once the sound module is bound and a benign read round-trips. */
    fun isAvailable(): Boolean

    /** The slot/index the hardware currently has active (a stock preset or our custom slot). */
    fun readActiveEqMode(): Int

    /** Make [slot] the active EQ mode. */
    fun setActiveEqMode(slot: Int)

    /**
     * Write all 36 band gains for [slot] as step indices (one per band, ascending by the
     * [Ak7738Bands] center order). Does not persist until [saveCustomEq].
     */
    fun setBandGains(slot: Int, stepIndices: List<Int>)

    /** Persist the custom band curve written to [slot] (the `cmd 72-73` save-custom family). */
    fun saveCustomEq(slot: Int)

    /** The current per-speaker output trims, one entry per physical channel. */
    fun readSpeakerGains(): IntArray

    /** Set one speaker [channel]'s output trim to [step]. Persists on set. */
    fun setSpeakerGain(channel: Int, step: Int)

    /** Set the balance (L/R) and fade (front/rear) axes. Persists on set. */
    fun setBalanceFade(balance: Int, fade: Int)
}
