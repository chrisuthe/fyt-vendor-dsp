package com.chrisuthe.hudsp.feature

import android.content.Context
import com.chrisuthe.hudsp.control.SharedPrefsProfileStore
import com.chrisuthe.hudsp.control.SoundControl
import com.chrisuthe.hudsp.control.SyuIpcSoundControl
import com.chrisuthe.hudsp.core.CorrectionParser
import com.chrisuthe.hudsp.core.ImportBoundary
import com.chrisuthe.hudsp.core.model.CorrectionProfile

/** The outcome of an import, for the UI to render. */
sealed interface ImportOutcome {
    data class Applied(val clampedBands: List<Int>) : ImportOutcome
    data class Failed(val message: String) : ImportOutcome
}

/**
 * UI-agnostic wiring of the whole v1 flow: import file -> decode -> parse -> apply, plus
 * drift re-apply, speaker levels, and measurement mode. All methods make blocking binder calls
 * and must be invoked off the main thread.
 */
class DspController(
    context: Context,
    private val sound: SoundControl = SyuIpcSoundControl(context.applicationContext),
) {
    private val store = SharedPrefsProfileStore(context.applicationContext)
    private val applier = CorrectionApplier(sound, store)

    val speakerLevels = SpeakerLevels(sound)
    val measurement = MeasurementMode(sound, store, applier)

    fun isAvailable(): Boolean = sound.isAvailable()

    fun importAndApply(bytes: ByteArray): ImportOutcome {
        val json = ImportBoundary.decode(bytes)
            .getOrElse { return ImportOutcome.Failed(it.message ?: "could not read file") }
        val profile = CorrectionParser.parse(json)
            .getOrElse { return ImportOutcome.Failed(it.message ?: "invalid correction file") }
        val result = applier.apply(profile)
        return if (result.success) ImportOutcome.Applied(result.clampedBands)
        else ImportOutcome.Failed(result.error ?: "could not apply correction")
    }

    /**
     * Decode and validate an import WITHOUT applying it, for the confirm-before-apply prompt used
     * on externally-supplied files (VIEW/SEND intents). Apply the result with [applyStaged].
     */
    fun stage(bytes: ByteArray): StageOutcome = ImportStager.stage(bytes)

    /** Apply a profile the user has confirmed (from [stage]). */
    fun applyStaged(profile: CorrectionProfile): ImportOutcome {
        val result = applier.apply(profile)
        return if (result.success) ImportOutcome.Applied(result.clampedBands)
        else ImportOutcome.Failed(result.error ?: "could not apply correction")
    }

    /** True if a stock preset was selected and our correction is no longer active. */
    fun drifted(): Boolean = runCatching { applier.activeModeDrifted() }.getOrDefault(false)

    /** Re-apply the last imported profile (after drift); null if nothing has been applied. */
    fun reapply(): ImportOutcome? {
        val last = store.lastProfile() ?: return null
        val result = applier.apply(last)
        return if (result.success) ImportOutcome.Applied(result.clampedBands)
        else ImportOutcome.Failed(result.error ?: "could not re-apply correction")
    }
}
