package com.chrisuthe.hudsp.control

import android.content.Context
import com.chrisuthe.hudsp.core.model.CorrectionProfile
import com.google.gson.Gson

/**
 * App-owned record of what correction is applied: the EQ slot the app writes to, and the last
 * profile applied (so measurement mode can restore it). Separate from the hardware — this is the
 * app's own memory, not a device read. An interface so the pure feature logic is testable with a
 * fake.
 */
interface ProfileStore {
    /** Record the slot the app owns and the profile applied to it. */
    fun record(slot: Int, profile: CorrectionProfile)

    /** The slot the app owns, or null if nothing has been applied yet. */
    fun ownedSlot(): Int?

    /** The last profile applied, or null if none. */
    fun lastProfile(): CorrectionProfile?
}

/** [ProfileStore] backed by SharedPreferences; the profile is stored as JSON via Gson. */
class SharedPrefsProfileStore(context: Context) : ProfileStore {

    private val prefs = context.getSharedPreferences("hudsp_profile", Context.MODE_PRIVATE)
    private val gson = Gson()

    override fun record(slot: Int, profile: CorrectionProfile) {
        prefs.edit()
            .putInt(KEY_SLOT, slot)
            .putString(KEY_PROFILE, gson.toJson(profile))
            .apply()
    }

    override fun ownedSlot(): Int? = if (prefs.contains(KEY_SLOT)) prefs.getInt(KEY_SLOT, 0) else null

    override fun lastProfile(): CorrectionProfile? =
        prefs.getString(KEY_PROFILE, null)?.let {
            runCatching { gson.fromJson(it, CorrectionProfile::class.java) }.getOrNull()
        }

    private companion object {
        const val KEY_SLOT = "owned_slot"
        const val KEY_PROFILE = "last_profile"
    }
}
