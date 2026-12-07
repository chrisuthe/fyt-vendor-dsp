package com.chrisuthe.hudsp.control

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import com.syu.ipc.IRemoteModule
import com.syu.ipc.IRemoteToolkit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Thrown when a sound-module binder call cannot complete, so callers never apply half a curve silently. */
class SoundControlException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * v1, no-root [SoundControl]: drives the AK7738 DSP over the unguarded `com.syu.ms` IPC.
 *
 * Binds `com.syu.ms.toolkit`, resolves the sound module (index 4), and sends the stock EQ
 * client's own command codes (`FinalSound.C_*` / `U_*`) via `cmd`/`get`. Because the commands
 * travel the same path as the stock EQ app, changes persist and reload on boot with no root.
 *
 * Binder calls block, so every method except [isAvailable] must be called off the main thread.
 * A failed write throws [SoundControlException] rather than returning, so [feature.CorrectionApplier]
 * can report a partial apply instead of leaving the slot in an unknown state silently.
 *
 * NOTE: the command integers below are the stock client's constants and the (band, gain) /
 * save-slot argument shapes inferred from the server's `AudioDevice`. They are UNVERIFIED on the
 * target UIS7870sc until the on-device step of this task confirms an audible, read-back-correct
 * curve. Treat a surprising result there as a code/slot-mapping finding, not an access failure
 * (access was proven by the Task 1 gate).
 */
class SyuIpcSoundControl(private val context: Context) : SoundControl {

    private val bindLock = Any()

    @Volatile private var sound: IRemoteModule? = null
    @Volatile private var bindAttempted = false
    @Volatile private var connectLatch = CountDownLatch(1)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val toolkit = IRemoteToolkit.Stub.asInterface(service)
            sound = try {
                toolkit?.getRemoteModule(SOUND_MODULE)
            } catch (e: RemoteException) {
                Log.e(TAG, "getRemoteModule($SOUND_MODULE) failed", e)
                null
            }
            Log.i(TAG, "onServiceConnected: service=${service != null} toolkit=${toolkit != null} module=${sound != null}")
            connectLatch.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            sound = null
            connectLatch = CountDownLatch(1)
        }
    }

    /** The bound sound module, binding lazily and awaiting the connection; null on bind failure/timeout. */
    private fun module(): IRemoteModule? {
        sound?.let { return it }
        synchronized(bindLock) {
            if (!bindAttempted) {
                bindAttempted = true
                val intent = Intent(TOOLKIT_ACTION).setPackage(SYU_MS_PKG)
                val bound = context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
                Log.i(TAG, "bindService($TOOLKIT_ACTION pkg=$SYU_MS_PKG) returned $bound")
                if (!bound) {
                    connectLatch.countDown()
                }
            }
        }
        val connected = connectLatch.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        Log.i(TAG, "module(): latch connected=$connected sound=${sound != null}")
        return sound
    }

    private fun requireModule(): IRemoteModule =
        module() ?: throw SoundControlException("sound module not bound")

    override fun isAvailable(): Boolean {
        val m = module() ?: run { Log.i(TAG, "isAvailable: module not bound"); return false }
        // Reachability is proven once the sound-module binder resolves: the stock EQ client
        // drives the module without first reading a value back. The U_EQ_MODE read below is a
        // DIAGNOSTIC probe only — its code is unverified on this unit, and an on-device capture
        // showed it returning null against a fully reachable module. A null read is a code/slot
        // finding, not an access failure, so it must not gate availability.
        try {
            val obj = m.get(U_EQ_MODE, null, null, null)
            Log.i(TAG, "isAvailable: probe get(U_EQ_MODE=$U_EQ_MODE) -> obj=${obj != null} ints=${obj?.ints?.joinToString()}")
        } catch (e: RemoteException) {
            Log.i(TAG, "isAvailable: probe get(U_EQ_MODE) threw (non-fatal)", e)
        }
        return true
    }

    override fun readActiveEqMode(): Int {
        val obj = try {
            requireModule().get(U_EQ_MODE, null, null, null)
        } catch (e: RemoteException) {
            throw SoundControlException("readActiveEqMode failed", e)
        }
        return obj?.ints?.firstOrNull()
            ?: throw SoundControlException("readActiveEqMode returned no value")
    }

    override fun setActiveEqMode(slot: Int) = send(C_EQ_MODE, intArrayOf(slot), "setActiveEqMode")

    override fun setBandGains(slot: Int, stepIndices: List<Int>) {
        val m = requireModule()
        // Each C_EQ_GAIN write lands in the live custom buffer; the first write auto-enters
        // custom mode server-side. The slot is scoped at the save step, not per band.
        stepIndices.forEachIndexed { band, step ->
            try {
                m.cmd(C_EQ_GAIN, intArrayOf(band, step), null, null)
            } catch (e: RemoteException) {
                throw SoundControlException("setBandGains failed at band $band", e)
            }
        }
    }

    override fun saveCustomEq(slot: Int) = send(SAVE_EQ_CUSTOMIZED, intArrayOf(slot), "saveCustomEq")

    // ---- Layer 2 — speaker levels via balance/fade (the stock IPC mechanism). ----

    /**
     * Writes both axes. The stock command is parameterized by a field selector (FIELD_BAL /
     * FIELD_FADE) plus a value, so each axis is one send. The server persists on set (no save).
     * Arg shape UNVERIFIED on target: if the on-device step shows the command wants a single
     * [balance, fade] pair instead, collapse these two sends into one.
     */
    override fun setBalanceFade(balance: Int, fade: Int) {
        send(C_BAL_FADE, intArrayOf(FIELD_BAL, balance), "setBalanceFade(balance)")
        send(C_BAL_FADE, intArrayOf(FIELD_FADE, fade), "setBalanceFade(fade)")
    }

    // Independent per-channel trim is not a stock IPC command (the driver derives channel gains
    // from balance/fade). Reaching the 6-channel VOLUME_OFFSET table would need a STORE write plus
    // a module reload — an on-device spike deferred past v1. Not called by v1 feature code.
    override fun readSpeakerGains(): IntArray =
        throw SoundControlException("per-channel speaker gains not exposed by stock IPC (use balance/fade)")

    override fun setSpeakerGain(channel: Int, step: Int): Unit =
        throw SoundControlException("per-channel speaker gains not exposed by stock IPC (use balance/fade)")

    private fun send(code: Int, ints: IntArray, what: String) {
        try {
            requireModule().cmd(code, ints, null, null)
        } catch (e: RemoteException) {
            throw SoundControlException("$what failed", e)
        }
    }

    companion object {
        private const val TAG = "HUDSP.Sound"
        private const val SYU_MS_PKG = "com.syu.ms"
        private const val TOOLKIT_ACTION = "com.syu.ms.toolkit"
        private const val SOUND_MODULE = 4
        private const val BIND_TIMEOUT_MS = 5000L

        // FinalSound client->server command codes (UNVERIFIED on target until on-device step).
        private const val C_EQ_GAIN = 1
        private const val C_EQ_MODE = 2
        private const val C_BAL_FADE = 3
        private const val SAVE_EQ_CUSTOMIZED = 73

        // Balance/fade axis selectors (FinalSound.FIELD_BAL / FIELD_FADE).
        private const val FIELD_BAL = 0
        private const val FIELD_FADE = 1

        // FinalSound server->client read code.
        private const val U_EQ_MODE = 10

        /** EQ mode value that selects the custom (user) curve. */
        const val EQ_MODE_CUSTOM = 0
    }
}
