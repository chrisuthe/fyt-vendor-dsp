package com.chrisuthe.hudsp.core.measurement

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log

/**
 * Drives a full-range acoustic sweep measurement on the device: plays an exponential sine sweep out
 * of the car speakers (via [AudioTrack]) while recording the cabin with the microphone (via
 * [AudioRecord]), then derives the in-cabin magnitude response at the AK7738 EQ band centers.
 *
 * ### Why this needs no sample-accurate sync
 * The whole acoustic + buffer latency between the `AudioTrack` write and the `AudioRecord` read is
 * an unknown delay `τ`. We only ever take the *magnitude* `|H| = |Y/X|`, and a pure delay is a
 * linear-phase factor `e^{-jωτ}` that disappears under `|·|`. So playback and capture are simply
 * started back-to-back on two threads; the capture only has to *contain* the whole sweep plus a
 * reverb-tail guard.
 *
 * ### Microphone source
 * We prefer [MediaRecorder.AudioSource.UNPROCESSED] so the Unisoc HAL/framework does not apply AEC,
 * noise-suppression or AGC to the capture (those would colour the measurement — see
 * `docs/audio-platform-findings.md`). We fall back to `VOICE_RECOGNITION` then `MIC` on devices
 * that reject `UNPROCESSED`, and the chosen source is reported back so the caller can caveat the
 * result.
 *
 * The caller must hold `android.permission.RECORD_AUDIO`; without it [measure] returns
 * [MeasurementResult.Error]. [measure] blocks for ~[durationSec] + [tailGuardSec]; call it off the
 * main thread.
 */
class SweepMeasurement(
    private val sampleRate: Int = 48_000,
    private val durationSec: Double = 12.0,
    private val f0: Double = 20.0,
    private val f1: Double = 20_000.0,
    /** Playback amplitude in `[0,1]`. Below 1.0 to leave DAC/amp headroom and avoid clipping. */
    private val playbackLevel: Double = 0.5,
    /** Extra capture time after the sweep ends, for I/O latency plus the room's reverb tail. */
    private val tailGuardSec: Double = 1.5,
) {

    /** A measured point: [gainDb] is relative magnitude (shape, not absolute SPL) at [freqHz]. */
    data class Band(val freqHz: Double, val gainDb: Double)

    sealed interface MeasurementResult {
        data class Success(
            val bands: List<Band>,
            val micSource: String,
            val capturedSamples: Int,
            /** Second channel's response when captured in stereo (dual-mic); null for mono. */
            val bands2: List<Band>? = null,
        ) : MeasurementResult

        data class Error(val reason: String, val cause: Throwable? = null) : MeasurementResult
    }

    /**
     * Runs one sweep-and-capture cycle and returns the magnitude response at [centersHz].
     *
     * [preferredInput] optionally pins the capture to a specific input (e.g. the back/aux mic); when
     * null the system picks the default. The actually-routed device is reported in [micSource].
     */
    fun measure(
        centersHz: List<Double>,
        preferredInput: AudioDeviceInfo? = null,
        stereo: Boolean = false,
    ): MeasurementResult {
        val channels = if (stereo) 2 else 1
        // Dual-mic wants the explicit FRONT|BACK mask (the policy's AUDIO_CHANNEL_IN_FRONT_BACK);
        // plain CHANNEL_IN_STEREO initializes but fails to start on this HAL.
        val channelMask = if (stereo) {
            AudioFormat.CHANNEL_IN_FRONT or AudioFormat.CHANNEL_IN_BACK
        } else {
            AudioFormat.CHANNEL_IN_MONO
        }
        val stimulus = LogSweep.generate(sampleRate, f0, f1, durationSec)
        val pcmOut = toPcm16(stimulus, playbackLevel)

        val record = try {
            openRecord(channelMask).also { r -> preferredInput?.let { r.setPreferredDevice(it) } }
        } catch (e: Exception) {
            return MeasurementResult.Error("Could not open AudioRecord", e)
        }
        val track = try {
            openTrack(pcmOut.size)
        } catch (e: Exception) {
            record.release()
            return MeasurementResult.Error("Could not open AudioTrack", e)
        }

        val captureFrames = ((durationSec + tailGuardSec) * sampleRate).toInt()

        return try {
            // Start the mic first so the very front of the sweep is captured.
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                return MeasurementResult.Error("AudioRecord failed to start")
            }

            var capturePcm = ShortArray(0)
            val captureThread = Thread { capturePcm = readAll(record, captureFrames * channels) }
            val playbackThread = Thread { writeAll(track, pcmOut) }
            captureThread.start()
            playbackThread.start()
            playbackThread.join()
            captureThread.join()

            fun bandsOf(samples: DoubleArray) =
                TransferFunction.magnitudeAtBands(stimulus, samples, sampleRate, centersHz)
                    .map { Band(it.freqHz, it.gainDb) }
            val src = "${describeSource()} / ${describeRouted(record)}"
            if (channels == 2) {
                val frames = capturePcm.size / 2
                val ch0 = DoubleArray(frames) { capturePcm[it * 2] / 32768.0 }
                val ch1 = DoubleArray(frames) { capturePcm[it * 2 + 1] / 32768.0 }
                MeasurementResult.Success(bandsOf(ch0), "$src stereo", capturePcm.size, bandsOf(ch1))
            } else {
                MeasurementResult.Success(bandsOf(toDouble(capturePcm)), src, capturePcm.size)
            }
        } catch (e: Exception) {
            Log.e(TAG, "measure failed", e)
            MeasurementResult.Error("Measurement failed", e)
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
            runCatching { record.stop() }
            runCatching { record.release() }
        }
    }

    @SuppressLint("MissingPermission") // Caller must hold RECORD_AUDIO; surfaced as Error if absent.
    private fun openRecord(channelMask: Int): AudioRecord {
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            channelMask,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(sampleRate * 2 * 2) // >= ~1 s (allow for 2 channels) so no overrun.

        for (source in MIC_SOURCES) {
            val r = runCatching {
                AudioRecord(source, sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT, minBuf)
            }.getOrNull()
            if (r != null && r.state == AudioRecord.STATE_INITIALIZED) {
                lastSource = source
                return r
            }
            r?.release()
        }
        error("No usable microphone source initialized")
    }

    private fun openTrack(sizeSamples: Int): AudioTrack {
        val minOut = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes((sizeSamples * 2).coerceAtMost(minOut * 4))
            .build()
        check(track.state == AudioTrack.STATE_INITIALIZED) { "AudioTrack not initialized" }
        return track
    }

    private fun writeAll(track: AudioTrack, pcm: ShortArray): Int {
        track.play()
        var off = 0
        while (off < pcm.size) {
            val n = track.write(pcm, off, pcm.size - off, AudioTrack.WRITE_BLOCKING)
            if (n <= 0) break
            off += n
        }
        return off
    }

    private fun readAll(record: AudioRecord, frames: Int): ShortArray {
        val out = ShortArray(frames)
        var off = 0
        while (off < frames) {
            val n = record.read(out, off, frames - off)
            if (n <= 0) break
            off += n
        }
        return if (off == frames) out else out.copyOf(off)
    }

    private fun toPcm16(samples: DoubleArray, level: Double): ShortArray {
        val g = level.coerceIn(0.0, 1.0) * Short.MAX_VALUE
        return ShortArray(samples.size) { (samples[it] * g).toInt().coerceIn(-32768, 32767).toShort() }
    }

    private fun toDouble(pcm: ShortArray): DoubleArray =
        DoubleArray(pcm.size) { pcm[it] / 32768.0 }

    private var lastSource: Int = -1

    private fun describeRouted(record: AudioRecord): String {
        val d = record.routedDevice ?: return "routed=unknown"
        val type = when (d.type) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "BUILTIN_MIC"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "BT_SCO"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "WIRED_HEADSET"
            else -> "type${d.type}"
        }
        val addr = d.address.ifEmpty { "(no addr)" }
        return "routed=$type id=${d.id} addr=$addr"
    }

    private fun describeSource(): String = when (lastSource) {
        MediaRecorder.AudioSource.UNPROCESSED -> "UNPROCESSED"
        MediaRecorder.AudioSource.VOICE_RECOGNITION -> "VOICE_RECOGNITION"
        MediaRecorder.AudioSource.MIC -> "MIC"
        else -> "source=$lastSource"
    }

    private companion object {
        const val TAG = "HUDSP.Sweep"
        val MIC_SOURCES = intArrayOf(
            MediaRecorder.AudioSource.UNPROCESSED,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
        )
    }
}
