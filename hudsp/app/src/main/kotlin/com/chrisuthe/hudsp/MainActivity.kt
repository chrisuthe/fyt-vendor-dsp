package com.chrisuthe.hudsp

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.chrisuthe.hudsp.control.SyuIpcSoundControl
import com.chrisuthe.hudsp.core.Ak7738Bands
import com.chrisuthe.hudsp.core.measurement.SweepMeasurement
import com.chrisuthe.hudsp.core.model.CorrectionProfile
import com.chrisuthe.hudsp.feature.DspController
import com.chrisuthe.hudsp.feature.ImportOutcome
import com.chrisuthe.hudsp.feature.StageOutcome
import java.util.concurrent.Executors

/**
 * v1 UI: import a correction file (file picker, or Share/Open-with from a file manager) and apply
 * it system-wide; adjust balance/fade; enter/exit measurement mode; and a diagnostics section for
 * the on-device EQ-command verification (slot sweep + test curve). Plain Android Views, kept
 * minimal. All sound calls run on a background thread because binder calls block.
 */
class MainActivity : Activity() {

    private val io = Executors.newSingleThreadExecutor()
    private val sound by lazy { SyuIpcSoundControl(applicationContext) }
    private val dsp by lazy { DspController(applicationContext, sound) }

    private lateinit var status: TextView
    private lateinit var result: TextView
    private lateinit var reapplyButton: Button
    private lateinit var levelsLabel: TextView
    private lateinit var measureLabel: TextView
    private lateinit var slotLabel: TextView

    private var balance = 0
    private var fade = 0
    private var slot = 0
    private var pendingMicSel: String? = null
    private var pendingStereo = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        status = text(16f)
        result = text(13f)
        reapplyButton = button("Re-apply correction") { reapply() }.also { it.visibility = View.GONE }
        levelsLabel = text(14f)
        measureLabel = text(13f)
        slotLabel = text(14f)
        updateLevelsLabel(); updateSlotLabel()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)

            addView(status)
            addView(heading("Import"))
            addView(button("Import correction file") { pickFile() })
            addView(result)
            addView(reapplyButton)

            addView(heading("Speaker levels (balance / fade)"))
            addView(levelsLabel)
            addView(button("Balance L") { adjustBalance(-1) })
            addView(button("Balance R") { adjustBalance(+1) })
            addView(button("Fade front") { adjustFade(-1) })
            addView(button("Fade rear") { adjustFade(+1) })

            addView(heading("Measurement mode"))
            measureLabel.text = "Set speaker levels first. Measuring flattens the EQ but keeps " +
                "levels. Keep Music Assistant's per-player room correction OFF while this " +
                "app's system-wide correction is active."
            addView(measureLabel)
            addView(button("Enter (flatten EQ)") { enterMeasure() })
            addView(button("Exit (restore correction)") { exitMeasure() })

            addView(heading("Acoustic sweep (mic)"))
            addView(text(13f).apply {
                text = "Plays a 12 s log sweep through the speakers and measures the cabin with " +
                    "the mic, then reports the in-cabin response at the 36 EQ bands (relative dB, " +
                    "shape not absolute level). Enter measurement mode first so the sweep measures " +
                    "the raw system, not the current correction. Park it quiet."
            })
            addView(button("Run sweep (12 s)") { startSweep(null) })

            addView(heading("Diagnostics (on-device EQ check)"))
            addView(slotLabel)
            addView(button("slot -") { changeSlot(-1) })
            addView(button("slot +") { changeSlot(+1) })
            addView(button("Check available") { checkAvailable() })
            addView(button("Apply bass-cut TEST curve") { diagTestCurve() })
            addView(button("Read active mode") { diagReadMode() })
            addView(button("Flatten slot") { diagFlat() })
        }
        setContentView(ScrollView(this).apply { addView(root) })

        checkAvailable()
        handleIncoming(intent)
        maybeAutoSweep(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleIncoming(intent)
        maybeAutoSweep(intent)
    }

    /**
     * Headless triggers:
     *   am start -n .../.MainActivity --ez list_mics true          # log input devices
     *   am start -n .../.MainActivity --ez run_sweep true --es mic back   # sweep on a chosen mic
     * `mic` accepts "main"/"back", a numeric AudioDeviceInfo id, or is omitted for the default.
     */
    private fun maybeAutoSweep(intent: Intent?) {
        if (intent?.getBooleanExtra("list_mics", false) == true) io.execute { listMics() }
        if (intent?.getBooleanExtra("run_sweep", false) == true) {
            startSweep(intent.getStringExtra("mic"), intent.getBooleanExtra("stereo", false))
        }
    }

    private fun listMics() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val inputs = am.getDevices(AudioManager.GET_DEVICES_INPUTS)
        Log.i("SWEEP", "----MICS BEGIN---- count=${inputs.size}")
        inputs.forEach { d ->
            Log.i("SWEEP", "mic id=${d.id} type=${micTypeName(d.type)} addr='${d.address}' product='${d.productName}'")
        }
        Log.i("SWEEP", "----MICS END----")
        setResult("Input devices: " + inputs.joinToString(", ") { "${micTypeName(it.type)}#${it.id}" })
    }

    private fun micTypeName(type: Int) = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "BUILTIN_MIC"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "BT_SCO"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "WIRED_HEADSET"
        AudioDeviceInfo.TYPE_USB_DEVICE -> "USB_DEVICE"
        AudioDeviceInfo.TYPE_FM_TUNER -> "FM_TUNER"
        AudioDeviceInfo.TYPE_TELEPHONY -> "TELEPHONY"
        else -> "type$type"
    }

    /** Resolve a mic selector to an input device: "main"/"back", a numeric id, or null for default. */
    private fun resolveInput(sel: String?): AudioDeviceInfo? {
        if (sel == null) return null
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val inputs = am.getDevices(AudioManager.GET_DEVICES_INPUTS)
        sel.toIntOrNull()?.let { id -> return inputs.firstOrNull { it.id == id } }
        val builtins = inputs.filter { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }.sortedBy { it.id }
        return when (sel.lowercase()) {
            "main" -> builtins.firstOrNull()
            "back", "aux" -> builtins.getOrNull(1) ?: builtins.firstOrNull()
            else -> null
        }
    }

    override fun onResume() {
        super.onResume()
        // Detect drift (user picked a stock preset) and offer re-apply.
        io.execute {
            val drifted = dsp.drifted()
            runOnUiThread { reapplyButton.visibility = if (drifted) View.VISIBLE else View.GONE }
        }
    }

    // ---- Import ----

    private fun pickFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
        startActivityForResult(intent, REQ_IMPORT)
    }

    @Deprecated("startActivityForResult is fine for this minimal app")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_IMPORT && resultCode == RESULT_OK) {
            data?.data?.let { importUri(it) }
        }
    }

    private fun handleIncoming(intent: Intent?) {
        intent ?: return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        }
        // Externally-supplied files are staged and confirmed, never auto-applied: another app
        // must not be able to change the system EQ just by firing an intent at this activity.
        uri?.let { stageUri(it) }
    }

    private fun importUri(uri: Uri) {
        setResult("Importing…")
        io.execute {
            val bytes = try {
                contentResolver.openInputStream(uri)?.use { it.readBytes() }
            } catch (t: Throwable) {
                null
            }
            if (bytes == null) {
                setResult("Could not read the file.")
                return@execute
            }
            renderOutcome(dsp.importAndApply(bytes))
        }
    }

    /** The external-intent path: read, validate, and ask before applying (no auto-apply). */
    private fun stageUri(uri: Uri) {
        setResult("Reading…")
        io.execute {
            val bytes = try {
                contentResolver.openInputStream(uri)?.use { it.readBytes() }
            } catch (t: Throwable) {
                null
            }
            if (bytes == null) {
                setResult("Could not read the file.")
                return@execute
            }
            when (val outcome = dsp.stage(bytes)) {
                is StageOutcome.Failed -> setResult("Import failed: ${outcome.message}")
                is StageOutcome.Staged -> runOnUiThread { confirmApply(outcome.profile, outcome.summary) }
            }
        }
    }

    private fun confirmApply(profile: CorrectionProfile, summary: String) {
        AlertDialog.Builder(this)
            .setTitle("Apply this correction?")
            .setMessage(summary)
            .setPositiveButton("Apply") { _, _ ->
                setResult("Importing…")
                io.execute { renderOutcome(dsp.applyStaged(profile)) }
            }
            .setNegativeButton("Cancel") { _, _ -> setResult("Import cancelled.") }
            .show()
    }

    private fun reapply() = io.execute {
        dsp.reapply()?.let { renderOutcome(it) } ?: setResult("Nothing imported yet.")
    }

    private fun renderOutcome(outcome: ImportOutcome) = when (outcome) {
        is ImportOutcome.Applied -> {
            val warn = if (outcome.clampedBands.isEmpty()) ""
            else "\n⚠ ${outcome.clampedBands.size} band(s) exceeded ±15 dB and were clamped."
            setResult("Correction applied.$warn")
            runOnUiThread { reapplyButton.visibility = View.GONE }
        }
        is ImportOutcome.Failed -> setResult("Import failed: ${outcome.message}")
    }

    // ---- Levels ----

    private fun adjustBalance(d: Int) {
        balance = (balance + d).coerceIn(-10, 10); updateLevelsLabel()
        io.execute { runCatching { dsp.speakerLevels.setBalance(balance) } }
    }

    private fun adjustFade(d: Int) {
        fade = (fade + d).coerceIn(-10, 10); updateLevelsLabel()
        io.execute { runCatching { dsp.speakerLevels.setFade(fade) } }
    }

    private fun updateLevelsLabel() {
        levelsLabel.text = "Balance: $balance   Fade: $fade"
    }

    // ---- Measurement ----

    private fun enterMeasure() = io.execute {
        runCatching { dsp.measurement.enter() }
            .onSuccess { setResult("Measurement mode: EQ flattened. Run your measurement, then Exit.") }
            .onFailure { setResult("Could not enter measurement mode: ${it.message}") }
    }

    private fun exitMeasure() = io.execute {
        runCatching { dsp.measurement.exit() }
            .onSuccess { r ->
                when {
                    r == null -> setResult("Measurement mode off (no saved correction to restore).")
                    r.success -> setResult("Measurement mode off: correction restored.")
                    else -> setResult("Measurement off, but restoring the correction failed: ${r.error}")
                }
            }
            .onFailure { setResult("Could not exit measurement mode: ${it.message}") }
    }

    // ---- Acoustic sweep ----

    private fun startSweep(micSel: String?, stereo: Boolean = false) {
        pendingMicSel = micSel
        pendingStereo = stereo
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            runSweep()
        } else {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }
    }

    @Deprecated("onRequestPermissionsResult is fine for this minimal app")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) runSweep()
            else setResult("Microphone permission denied — cannot run the sweep.")
        }
    }

    private fun runSweep() = io.execute {
        val input = resolveInput(pendingMicSel)
        val tag = pendingMicSel?.let { " [$it -> ${input?.id ?: "default"}]" } ?: ""
        setResult("Sweeping…$tag${if (pendingStereo) " stereo" else ""} (12 s) — keep the cabin quiet.")
        when (val r = SweepMeasurement().measure(Ak7738Bands.centersHz, input, pendingStereo)) {
            is SweepMeasurement.MeasurementResult.Error ->
                setResult("Sweep failed: ${r.reason}${r.cause?.let { " (${it.message})" } ?: ""}")
            is SweepMeasurement.MeasurementResult.Success -> {
                val text = renderSweep(r)
                setResult(text)
                emitSweep(text)
            }
        }
    }

    /** Make the result reachable over adb: each line to logcat (tag SWEEP) and a file in filesDir. */
    private fun emitSweep(text: String) {
        Log.i("SWEEP", "----BEGIN----")
        text.lines().forEach { Log.i("SWEEP", it) }
        Log.i("SWEEP", "----END----")
        runCatching { java.io.File(filesDir, "sweep-last.txt").writeText(text) }
    }

    private fun renderSweep(r: SweepMeasurement.MeasurementResult.Success): String {
        val header = "Sweep done (mic: ${r.micSource}, ${r.capturedSamples} samples)"
        return if (r.bands2 != null) {
            header + "\nCH0 (MainMic) vs CH1 (AuxMic), each relative to its own mean:\n" +
                renderPaired(r.bands, r.bands2)
        } else {
            "$header\nRelative to mean response:\n" + renderBands(r.bands)
        }
    }

    private fun renderBands(bands: List<SweepMeasurement.Band>): String {
        val ref = bands.map { it.gainDb }.average()
        return bands.joinToString("\n") { b ->
            val rel = b.gainDb - ref
            "%6s Hz  %+5.1f dB  %s".format(fHz(b.freqHz), rel, bar(rel))
        }
    }

    private fun renderPaired(a: List<SweepMeasurement.Band>, b: List<SweepMeasurement.Band>): String {
        val refA = a.map { it.gainDb }.average()
        val refB = b.map { it.gainDb }.average()
        return a.indices.joinToString("\n") { i ->
            val ra = a[i].gainDb - refA
            val rb = b[i].gainDb - refB
            "%6s Hz  CH0 %+5.1f  CH1 %+5.1f  d=%+5.1f".format(fHz(a[i].freqHz), ra, rb, rb - ra)
        }
    }

    private fun fHz(f: Double) = if (f >= 1000) "${(f / 1000)}k" else "${f.toInt()}"

    /** A tiny text bar so the response shape is visible without a chart: each char ≈ 1.5 dB. */
    private fun bar(db: Double): String {
        val n = (db / 1.5).toInt().coerceIn(-12, 12)
        return if (n >= 0) "+".repeat(n) else "-".repeat(-n)
    }

    // ---- Diagnostics (on-device verification harness) ----

    private fun changeSlot(d: Int) { slot = ((slot + d) % 8 + 8) % 8; updateSlotLabel() }
    private fun updateSlotLabel() { slotLabel.text = "Diagnostic slot: $slot" }

    private fun checkAvailable() = io.execute {
        val ok = runCatching { dsp.isAvailable() }.getOrDefault(false)
        runOnUiThread { status.text = if (ok) "Sound module: connected" else "Sound module: NOT reachable" }
    }

    private fun diagTestCurve() = io.execute {
        // Unmistakable: the 17 low bands (<=470 Hz) cut to -15 dB, the rest flat, on the chosen slot.
        runCatching {
            val steps = List(36) { band -> if (band <= 16) -10 else 0 }
            sound.setBandGains(slot, steps)
            sound.saveCustomEq(slot)
            sound.setActiveEqMode(slot)
            "test curve applied @ slot $slot; active mode now = ${sound.readActiveEqMode()}"
        }.onSuccess { setResult(it) }.onFailure { setResult("test curve failed: ${it.message}") }
    }

    private fun diagReadMode() = io.execute {
        runCatching { sound.readActiveEqMode() }
            .onSuccess { setResult("active EQ mode = $it") }
            .onFailure { setResult("read mode failed: ${it.message}") }
    }

    private fun diagFlat() = io.execute {
        runCatching {
            sound.setBandGains(slot, List(36) { 0 })
            sound.saveCustomEq(slot)
            sound.setActiveEqMode(slot)
        }.onSuccess { setResult("flattened @ slot $slot") }
            .onFailure { setResult("flatten failed: ${it.message}") }
    }

    // ---- helpers ----

    private fun heading(t: String) = text(15f).apply { text = "\n$t"; setPadding(0, 16, 0, 4) }
    private fun text(size: Float) = TextView(this).apply { textSize = size; setTextIsSelectable(true) }
    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; setOnClickListener { onClick() }
    }

    private fun setResult(s: String) {
        // The full message can echo file-derived parser detail; log it only in debug builds (the
        // on-device verification harness is a debug build). Release logs a static category.
        if (BuildConfig.DEBUG) Log.e("HUDSP", s) else Log.e("HUDSP", "result updated")
        runOnUiThread { result.text = s }
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdownNow()
    }

    private companion object {
        const val REQ_IMPORT = 1
        const val REQ_MIC = 2
    }
}
