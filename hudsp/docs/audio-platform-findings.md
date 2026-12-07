# HUD DSP — Audio platform findings (UIS7870sc / AK7738)

Investigation on the Jeep WK2 head unit (`uis7870sc_2h10`, Android 13), 2026-12-07.
Sources: on-device `getprop`, `/proc/asound`, `dumpsys audio`, pulled `/vendor/etc/*.xml`;
offline disassembly of `com.syu.ms` and `com.syu.eq`; AK7738 datasheet.

> Status key: **[confirmed]** = seen directly in config/disasm/datasheet · **[inferred]** =
> strong deduction, not yet directly proven · **[needs-device]** = requires the unit back online.

---

## TL;DR — the three questions

1. **Mic sweep tool** — the measurement path is *clean*: capturing via `VOICE_RECOGNITION` /
   `UNPROCESSED` gets **no** framework AEC/NS/AGC (see §3). The built-in mic does 48 kHz/16-bit,
   but has a known **bass rolloff below ~1 kHz** baked into the HAL mic profile — any sweep result
   must account for it. The offline DSP core (log-sweep + deconvolution → magnitude response) is
   being built now; the acoustic loop runs on-device when you're back.

2. **Echo cancellation** — **[confirmed]** only ONE pre-processor exists, Unisoc AEC
   (`libsprdvoiceprocessing.so`), and it is bound to **`voice_communication` only**. No `ns`/`agc`
   effects are even registered. The AK7738's own hardware echo-cancel is on the *hands-free/phone*
   path, not the measurement mic. So measurement is unaffected — as long as we don't open the mic
   as a VoIP/communication source.

3. **AK chip / DAC headroom** — **[confirmed]** the AK7738 has **two 32-bit DACs and SRCs good to
   192 kHz**, but the Android chain feeds it **48 kHz / 24-bit** (`persist.vendor.audio.hifi_enabled
   = false`, and the audio-policy `primary output` is capped at 48 kHz). So we are **not** using the
   high end of the DAC. "Unlocking" it is plausible but non-trivial and touches the whole I2S chain
   (see §2.3 + §5) — investigation only so far; no changes made.

---

## 1. Audio architecture

```
 Android media  ─┐
 (MA, SendSpin,  │   Unisoc "whale" audio HAL (libsprdaudiohalv7)
  system, etc.)  │        │
                 └──►  SoC VBC/DSP  ──►  SC2730 codec (ALSA card 0 "sprdphonesc2730")
                                              │  built-in mic ADC ◄── cabin mic(s)
                                              ▼
                                      I2S / TDM out  (ALSA card 1 "alli2s")
                                              │
                                              ▼
                              ┌─────────────────────────────────┐
                              │  AK7738  (external, I2C-controlled) │
                              │  2× DSP + Sub-DSP, 5ch ADC/4ch DAC  │  ◄── com.syu.ms via
                              │  graphic EQ · balance/fade · AEC    │      libjni_i2c / libjni_toolkit
                              └─────────────────────────────────┘
                                              │ AOUT1/2 (32-bit DACs)
                                              ▼
                                        power amp ──► cabin speakers
```

Key facts **[confirmed]**:
- `ro.hardware.audio.primary = whale`, `ro.vendor.audio.whale_hal = true` — Unisoc Spreadtrum stack.
- ALSA cards: `0 sprdphonesc2730` (SC2730 PMIC/codec), `1 alli2s` (I2S/TDM bridge). **The AK7738 is
  not an ALSA card** — it lives *downstream on the I2S bus* and is controlled out-of-band over I2C.
- `persist.sys.syu.audio = 7738` — the SYU firmware's own marker for the AK7738.
- This is **why the EQ is system-wide**: the AK7738 processes whatever the SoC streams over I2S,
  independent of Android's per-app routing. hudsp's whole no-root premise rests on `com.syu.ms`
  owning the I2C control channel to this chip.
- The **measurement mic does not pass through the AK7738** — it goes mic → SC2730 ADC → Android.
  So a captured sweep hears the AK7738's *output* (its EQ + the room), which is exactly what we want
  to correct.

---

## 2. AK7738 capabilities vs. current usage

### 2.1 What the chip is (datasheet)
"Multi DSP with 5ch ADC + 4ch DAC + 8ch SRC":
- 24-bit stereo ADC (+mic amps), 24-bit stereo ADC (+input selector), 1 mono ADC.
- **Two 32-bit stereo DACs** (AOUT1L/R, AOUT2L/R).
- **4 stereo sample-rate converters, up to 192 kHz.**
- 2 DSP cores + 1 Sub-DSP, 2560 steps/fs @ 48 kHz, RAM-based/programmable.
- The two DSPs can run at **different but synchronized** sample rates → music + hands-free AEC
  simultaneously. (This is the chip's headline feature and explains the AEC role.)
- Control: I2C (400 kHz / 1 MHz) or SPI. 6 serial audio ports (I2S/TDM).

### 2.2 What `com.syu.ms` actually drives
The EQ/room-correction is a **DSP program** loaded into the AK7738; `com.syu.ms` exposes a
**36-band stereo-linked graphic EQ**, gain-only (fixed Fc/Q), plus balance/fade. **[confirmed]**
from the driver table + the stock EQ client:
- 36 fixed centers (Hz), from `C7738NOR7870.J6`: `20 24 29 36 45 53 65 80 100 120 140 170 210 260
  320 390 470 570 700 850 1000 1300 1600 1900 2300 2800 3400 4100 5000 6100 7500 9000 11000 14000
  17000 20000` — 17 bands below 470 Hz (dense room-mode control).
- Per-band gain: step domain **[-10, +10] × 1.5 dB = ±15 dB**.
- Command vocabulary (decompile-verified against `com.syu.eq` `FinalSound`, see §4):
  `C_EQ_GAIN=1 (band, step)`, `C_EQ_MODE=2`, `C_BAL_FADE=3 (field, value)`, `SAVE_EQ_CUSTOMIZED=73`.
- The chip also exposes (via other `C_*` codes, not yet used by hudsp): subwoofer HPF/gain
  (`C_HPF_FREQ=29`, `C_HPF_GAIN=41`), per-band center/Q/type (`C_EQ_CF=15`, `C_EQ_Q=16`,
  `C_EQ_TYPE=35`), loudness (`C_LOUD=5`), surround, high-pitch. So there is **more of the chip's DSP
  reachable over the same IPC** than the current EQ+balance/fade uses.

### 2.3 DAC headroom — are we using the high end?  **No.**
| Stage | Current | Chip/HAL ceiling |
|---|---|---|
| Android `primary output` mixPort | **48 kHz / PCM_8_24 (24-bit)** [confirmed, policy XML] | — |
| Speaker devicePort (policy) | 48 kHz / 24-bit [confirmed] | — |
| Speaker device *advertised* in `dumpsys` | — | **96 kHz / 32-bit & FLOAT** [confirmed] |
| `hifi_enabled` | **false** [confirmed] | — |
| AK7738 DAC (silicon) | fed 48 kHz / 24-bit | **192 kHz / 32-bit** [datasheet] |

So the AK7738's 32-bit/192 kHz DACs are being fed a 48 kHz/24-bit I2S stream. The hardware
*advertises* a 96 kHz/32-bit speaker path (seen in `dumpsys`), but the audio policy never routes
normal playback through it — `hifi_enabled=false` plus the 48 kHz `primary output` cap. Note it is
at least **24-bit, not 16-bit**, so the current path is not as poor as feared.

"Unlocking" higher rates would require, in order of increasing risk (all **[needs-device]** /
**investigation-only**, nothing changed):
1. `setprop persist.vendor.audio.hifi_enabled true` (+ reboot) — cheap to try, easy to revert.
2. A 96/192 kHz direct/deep-buffer mixPort + route for Speaker in
   `primary_audio_policy_configuration.xml` (vendor partition edit — needs remount/root, reversible
   with a backup).
3. The AK7738's own I2S-in + DSP program must accept the higher rate. Its SRCs can upsample, but
   that adds no real resolution; genuine hi-res needs source→SoC→I2S→AK7738 all at the higher fs,
   and the SYU DSP program re-clocked. This is the part most likely to need the `.so`/register
   analysis (§6) and possibly a different DSP image — the real work, and the real risk.

**Recommendation:** try (1) alone first and re-measure; it's one property and a reboot. Treat (2)/(3)
as a separate, backed-up experiment. Do not pursue on a daily-driver without a recovery plan.

---

## 3. Echo cancellation & the mic path

**[confirmed]** from `/vendor/etc/audio_effects.xml`:
```
libraries:  audio_pre_processing -> libsprdvoiceprocessing.so
effects:    aec (uuid a4a00091-9087-426b-9d60-af3a70f6a20a)   [only pre-proc effect registered]
preprocess: <stream type="voice_communication"><apply effect="aec"/></stream>
```
- **Only AEC, only on `voice_communication`.** No `ns`/`agc` effects are registered at all.
- `MIC`, `VOICE_RECOGNITION`, `CAMCORDER`, `UNPROCESSED` sources get **no framework pre-processing**.
- Caveats **[inferred]**: `audio_config.xml` shows HAL-side NR "available" at 48 k/44.1 k, plus
  `audio_dualmic_supported=1` and `audio_zoom_supported=1` (beamforming). These are HAL/DSP features
  that *may* engage; request `MediaRecorder.AudioSource.UNPROCESSED` and **verify empirically** with
  a pink-noise capture before trusting the mic as flat.
- Mic HAL profile documents a real response: MainMic `0.1→1.0` from 200 Hz→1 kHz (bass rolloff) and
  some HF rolloff. The mic itself colors the low end — the band the AK7738's 17 sub-470 Hz bands care
  most about. A sweep needs either a mic calibration file or an awareness that <~400 Hz is
  mic-attenuated.
- The AK7738 hardware AEC is on the hands-free/phone chain (its second DSP domain), not the
  measurement mic. Not a factor for measurement.

**Net:** open the mic as `UNPROCESSED` (fallback `VOICE_RECOGNITION`), 48 kHz mono, and we get a
clean capture. Never open it as a communication/VoIP source during measurement.

---

## 4. Decompile verification (command vocabulary)

jadx stalls on these obfuscated FYT apks; `dexdump` works. `com.syu.eq` is un-obfuscated and its
`FinalSound` class gives the authoritative codes — all of which hudsp already uses correctly:

| hudsp constant | value | `FinalSound` | note |
|---|---|---|---|
| `C_EQ_GAIN` | 1 | ✓ | `cmd(1, band, step)` → `int[]{band, step}` (arg packing verified) |
| `C_EQ_MODE` | 2 | ✓ | |
| `C_BAL_FADE` | 3 | ✓ | `FIELD_BAL=0`, `FIELD_FADE=1` ✓ |
| `SAVE_EQ_CUSTOMIZED` | 73 | ✓ | |
| `U_EQ_MODE` | 10 | ✓ | **read** code; distinct from write. `U_EQ_GAIN=9`, `U_BAL_FADE=8` |

`com.syu.ms` is obfuscated (`module/sound/AudioDevice`, single-letter members); its per-band write
loops 36×, matching the 36-band model. The exact AK7738 register config is **not** in the Java — it's
in `libjni_toolkit.so` / `libjni_i2c.so` (platform libs), pending §6.

---

## 5. Measurement (sweep) tool — design

Goal: play a known stimulus, capture via the cabin mic, derive the in-cabin magnitude response, and
map it onto the 36 AK7738 bands (which `BandFit.fitToBands` already does).

Pipeline:
1. **Stimulus**: logarithmic (exponential) sine sweep, 20 Hz→20 kHz, ~10–15 s, with pre/post silence.
   Log sweep gives constant SNR per octave and lets harmonic distortion be separated in the IR.
2. **Playback**: through the normal output (so the AK7738's current EQ is in the loop) at a safe,
   fixed level. On-device via `AudioTrack`.
3. **Capture**: `AudioRecord`, `UNPROCESSED` (fallback `VOICE_RECOGNITION`), 48 kHz mono, started
   before playback, stopped after the tail.
4. **Analysis** (pure, offline-testable): deconvolve the capture with the sweep's inverse filter →
   impulse response → FFT magnitude → smooth to fractional-octave → sample at the 36 band centers →
   invert (target minus measured, with mic-response compensation) → feed `BandFit`.
5. **Output**: per-band suggested gains + a magnitude plot; never auto-apply (same confirm-before-
   apply discipline as import).

Built now (offline, unit-tested): the sweep generator + deconvolution/FFT magnitude core.
Deferred to on-device (needs the unit + ears + safe SPL): the `AudioTrack`/`AudioRecord` glue, level
calibration, and mic-response compensation tuning.

---

## 6. Open items (need the unit online)

> **Status (2026-12-07):** most of this list is resolved in §8 below — `hifi_enabled` (§8.5),
> the in-cabin mic checks and mic isolation (§8.6–8.11). The AK7738 is **not** on any Android
> I2C bus (§8.1), so the `i2cdetect`/`i2cget` item is moot. What remains genuinely open is the
> sample-rate lever (§8.4) and confirming a live stream's actual rate. Kept below for history.

- Pull `libjni_toolkit.so` / `libjni_i2c.so` (and `libsyu_jni.so`) → confirm the AK7738 I2C register
  init, the I2S/DSP sample rate it's clocked at, and whether a higher rate is settable without a new
  DSP image. (`adb pull` queued.)
- `i2cdetect`/`i2cget` the AK7738 (find its bus/addr) to read its live register state (root).
- Empirical mic check: capture pink noise via `UNPROCESSED` and confirm no NR/beamforming coloration.
- Try `hifi_enabled=true` + reboot, re-measure the output format actually presented.
- Confirm music actually plays at 48 k (not resampled from 44.1 k) via a live-stream `dumpsys`.

## 7. Risks (for any DAC "unlock")
- Vendor-partition edits need remount/root and a backup; a bad audio policy can mute or break boot
  audio. Keep a copy of every XML before editing (already pulled to scratchpad).
- Re-clocking the AK7738 DSP program is the genuine unknown; wrong clocking can silence or distort
  all audio. This is not a daily-driver change without a tested revert.
- None of §2.3/§7 has been attempted — this document is investigation only.

---

## 8. Device-confirmed addendum — 2026-12-07

Probed the live head unit (`uis7870sc_2h10_nosec`, Android 13) and pulled the SYU native libs.
Several items above move from *[inferred]* / *[needs-device]* to **[confirmed]**.

### 8.1 The AK7738 is behind the MCU, not on any Android bus — [confirmed]
- Every Android I2C bus (`/sys/bus/i2c/devices/`) holds only sensors, touch controllers, cameras,
  video ICs (`nxp685x`, `ch7026`) and a flash driver (`ocp8137`). **No audio codec, no AK7738.**
- ALSA exposes only card 0 `sprdphone-sc2730` (companion codec) and card 1 `all-i2s` (I2S/TDM out).
  The AK7738 sits *downstream of the I2S out* and is invisible to ALSA.
- `ro.fyt.mcu_type=1`, `ro.fyt.platform=6318`, `ro.syu.sound_field.wholecar=true`,
  `persist.sys.syu.audio=7738`, and the `/dev/ttyS*` links together confirm the AK7738 is owned by
  the **FYT MCU** over serial. Control path: app → `com.syu.ms` → `JniToolkit` → **`/dev/QST`** →
  kernel → MCU → AK7738.
- **Consequence for a DAC "unlock":** you cannot reach the AK7738's registers over I2C from Android.
  The MCU firmware owns its clocking, SRC and DAC-rate config. `libjni_i2c.so` is a *generic* I2C
  JNI helper (`JniI2c.open(path)` + `ioctl`), used for other peripherals — not the audio path.

### 8.2 The rate lever is an Android system property — [confirmed at binary level]
- `libsyu_jni.so` exposes `jni_exe_cmd_set_audio_sample_rate` (plus `audio_state`, `sound_mix`, and
  `sound_effect_ic_reset` — "sound-effect IC" is the SYU name for the AK7738 / EQ domain).
- Its imported symbols are **only** libc + log + `property_get`/`property_set` — there are **no
  `AudioSystem`/`AudioTrack` C++ imports**, despite `libaudioclient.so`/`libmedia.so` in NEEDED.
  So the rate path acts through `property_set` + `ioctl`/`write` + `system()`, **not** the
  AudioFlinger client API.
- `persist.vendor.audio.hifi_enabled` is still **`false`** on the live unit. This property, settable
  from adb and reversible, is almost certainly what the SYU "HiFi" path toggles.

### 8.3 Measurement tool status — [built + unit-tested]
- Pure DSP core (`core/measurement/`): `Fft`, `LogSweep`, `TransferFunction` — green under
  `:app:testDebugUnitTest` (flat-gain recovery to 0.2 dB; RBJ-peaking shape tracking).
- Correction: §5 describes an inverse-filter/IR method; the implementation instead uses the
  normalization-free transfer function `H = Y·conj(X)/|X|²` (magnitude only), which is **exactly
  invariant to playback/capture latency** — so no sample-accurate sync is needed.
- On-device glue (`SweepMeasurement.kt`) + a "Run sweep (12 s)" button + runtime `RECORD_AUDIO`
  are wired into `MainActivity`. `UNPROCESSED` mic source (fallback `VOICE_RECOGNITION` → `MIC`).
  Not yet run acoustically — needs a chosen mic position; the math is fully proven off-device.
- No `tinycap`/`tinyplay` on the unit (only `tinymix`), so a headless ALSA capture isn't available;
  a real sweep runs through the app.

### 8.4 Remaining experiments (user-gated; reversible)

> **Status (2026-12-07):** the hifi and in-cabin-sweep items are done (§8.5, §8.6). The
> sample-rate disassembly below is the one piece still open.

- ~~`setprop persist.vendor.audio.hifi_enabled true` + reboot~~ — done, §8.5 (speaker already
  96k/32-bit; the property changes nothing on the speaker path).
- ~~Disassemble `jni_exe_cmd_set_audio_sample_rate`~~ — done, §8.12.
- ~~Run the in-cabin sweep with a fixed mic position~~ — done, §8.6 (and dual/single-mic
  comparison, §8.9–8.11).

### 8.5 hifi_enabled experiment result — [confirmed, 2026-12-07]
Ran the experiment: captured the baseline, `setprop persist.vendor.audio.hifi_enabled true`
(root), rebooted, re-captured.

- **The speaker output was already 96000 Hz / PCM_32_BIT stereo with hifi_enabled=false** — not
  48 kHz/24-bit as §2 inferred from a prior dumpsys. The live `AudioOut_D` MIXER thread routes
  `AUDIO_DEVICE_OUT_SPEAKER` at 96k/32-bit (HAL `config:2 96000 960 4`).
- **Flipping hifi_enabled true + reboot changed nothing** on the speaker path: still 96k/32-bit.
  So this property does **not** gate the speaker DAC rate. It likely controls a different output
  (hi-res source-following during playback, or a USB/headphone path).
- The HAL audio-control dump reports `support_24bits:0` while carrying a 32-bit container — the
  effective bit depth the MCU/AK7738 uses downstream is not observable from Android.
- **Corrected takeaway:** Android already presents 96 kHz/32-bit to the I2S→AK7738 link. Whether the
  AK7738 clocks its DAC at 96k or downsamples internally is MCU-firmware territory. The remaining
  worthwhile test is to measure the speaker thread *while a known 96 kHz/24-bit stream plays*, to see
  if the HAL follows the source rate (`follow_session_sample_rate`) — this needs active playback.

### 8.6 First real in-cabin sweep — [measured, 2026-12-07]
Ran the sweep headlessly over adb (`am start ... --ez run_sweep true`) at media volume 22/36,
captured on the internal mic (`UNPROCESSED`, 648000 samples = 13.5 s). Full pipeline works on
hardware. Response relative to the mean:

```
  20-53 Hz : -22 to -33 dB   (deep cut)
  65 Hz    : -5.8 dB
  80-140 Hz: +14 to +22 dB    (broad low-mid hump, peak ~100-140 Hz)
  170-7500 Hz: +6 to +18 dB   (elevated, gently tapering)
  9k-17k Hz: -34 to -35 dB    (cliff)
  20k Hz   : +3.9 dB           (band-edge noise, discard)
```

**Critical caveat:** this is speaker x room x cabin x **the internal mic's own response**. The
head unit mic is a voice MEMS capsule, not a measurement mic. The sub-65 Hz and >8 kHz cliffs are
overwhelmingly the mic's band limits (tweeters do not fall -35 dB at 9 kHz; voice capsules do), and
a voice-band AA/analog filter in the capture chain. **Usable band ~80 Hz-7.5 kHz**, and even there
the mic coloration is baked in. Not usable for correction as-is without mic-response compensation or
an external measurement mic. Confirms the acoustic + capture + DSP chain works end to end.

### 8.7 Microphone topology — two cabin mics, one app-reachable — [confirmed, 2026-12-07]
`audio_config.xml` declares `main_mic`, `aux_mic`, `SubMic2` with dual-mic/zoom support, and the
audio policy exposes two built-in cabin mic ports. `AudioManager.getDevices(INPUTS)` returns:

```
id=5  BUILTIN_MIC  addr='bottom'   (MainMic, type 0x80000004)  <- live
id=6  BUILTIN_MIC  addr='back'     (AuxMic,  type 0x80000080)
id=9  FM_TUNER
id=11 REMOTE_SUBMIX (addr '0')     device-audio capture path (persist.sys.audio.source=true)
```

- **The app can only capture the `bottom` mic.** `AudioRecord.setPreferredDevice(id=6 back)` was
  silently overridden — `routedDevice` came back as `id=5 bottom`. So mic selection is governed by
  the FYT HAL `mic_switch` (seen as `mic_switch:0x13` in the flinger audio-control dump), not by
  Android. The `back`/aux input (a likely home for a retrofit's factory overhead mic) is not
  reachable from the app without flipping that HAL switch, which is not exposed as a public ALSA
  control (card-0 `tinymix` access in this build shows only the all-i2s card).
- Repeatability: two sweeps on the bottom mic agreed within ~1-3 dB per band — the method is stable.
- Card 1 (all-i2s) `fs=96000` confirms the I2S link to the AK7738 runs at 96 kHz (byte_per_chan=2).
- **Open:** to use the aux/back mic, find how `mic_switch` is selected (SYU IPC command, an odm
  audio_param, or a HAL control). The headless sweep now supports `--es mic <id|main|back>` and
  reports the routed device, so a comparison is one command away once the switch can be moved.

### 8.8 The "mic switch" mechanism — HAL usecase→mic mapping — [confirmed, 2026-12-07]
Traced `mic_switch:0x13` through the whale HAL (`/vendor/lib/hw/audio.primary.whale.so`) and the
vendor audio params. It is **not an app-settable toggle**; it is a HAL usecase→mic mapping.

- The HAL has `platform_get_mic_switch` / `platform_set_mic_switch` / `micswitch_to_device`, and
  logs `UPDATE_PARAM_CODEC_INPUT:%s mic_switch:%d` and `set_codec_record_param ... mic_select:0x%x`.
  The physical mics are `MainMic`, `AuxMic`, `SubMic2` (`audio_config.xml` `mic_config
  main_mic=1 aux_mic=1 SubMic2=1`, `audio_dualmic_supported=1`).
- `/odm/etc/audio_params/sprd/audioparam_config.xml` maps each `stream\device\usecase` to a mic set.
  For every normal app record usecase the set is **both** mics:
  ```
  Music\Handsfree\Record          InDevice="MainMic,AuxMic"
  Music\Handsfree\UnprocessRecord InDevice="MainMic,AuxMic"
  Music\Handsfree\VoiceRecognition Path="Music\ApMainMic,AuxMic"
  ```
  Single-mic paths exist only for loopback usecases (`Loopback\Handset -> AuxMic`,
  `Loopback\Headset3P -> MainMic`), which an app's `AudioRecord` cannot invoke.
- **Consequence:** the sweep's mono capture already goes through both cabin mics combined (the
  dual-mic array), which is why `setPreferredDevice(back)` had no effect — there is no per-mic
  selection for music capture. Android's `bottom`/`back` device labels do not map 1:1 to the HAL's
  MainMic/AuxMic for these usecases.
- The SC2730 (ALSA card index is boot-order-dependent — was card 0, became card 1 after a reboot)
  exposes only Unisoc VBC digital muxes (`VBC_MUX_ADC*`, `VBC_MUX_AUDRCD01`), no analog main/aux
  mic kcontrol — the analog selection is register-level inside the HAL, not a tinymix control.
- **To isolate one physical mic** (e.g. to compare the factory overhead mic against the faceplate
  mic) would require editing `audioparam_config.xml` to point a record usecase at a single `InDevice`
  (remount /odm, reboot) — a reversible but real vendor-partition change. Not attempted.

### 8.9 Stereo dual-mic capture duplicates one mic (device-confirmed 2026-12-07)

To isolate the aux/cabin mic without a vendor-partition edit, the sweep tool was given a
stereo capture path: `channels = 2` with the mask `CHANNEL_IN_FRONT | CHANNEL_IN_BACK`
(the policy's `AUDIO_CHANNEL_IN_FRONT_BACK`, which the Built-In Mic profile advertises).
Plain `CHANNEL_IN_STEREO` initializes but `startRecording()` fails on this HAL; the
FRONT|BACK mask starts cleanly.

Result of the in-cabin stereo sweep: **CH0 and CH1 are bit-identical at every one of the
36 AK7738 band centers** (`d=+0.0` across the whole 20 Hz–20 kHz range). The HAL feeds the
*same* mono mic stream into both channels — it does not deliver MainMic and AuxMic as
separate channels. A genuine second transducer a few inches away would differ by fractions
of a dB from acoustic path and mic-to-mic variation; exact zero means software duplication.

This is the same wall as the `setPreferredDevice(back)` override (§8.7) from a second angle:
the music-record mic SET is bound per-usecase in the vendor XML (§8.8), below any Android
capture-API lever (source, device, channel mask). Isolating a single mic therefore requires
editing `/odm/etc/audio_params/sprd/audioparam_config.xml` (§8.8), not app-side capture config.

### 8.10 Vendor InDevice edit: effective but not full mic isolation (device-confirmed 2026-12-07)

Per the plan, the vendor record-mic set was edited directly to try to isolate the cabin
(aux) mic, since no app-side lever reaches it (§8.8, §8.9).

**How `/odm` is modified.** `/odm` is EROFS (read-only) with a read-only overlayfs on top:
`overlay-overlay on /odm type overlay (ro, lowerdir=/elable:/odm)`. There is no rw remount of
EROFS, but the overlay lists `/elable` *before* `/odm`, so a file at the mirror path under
`/elable` shadows the vendor file. `/elable` is ext4 and remounts rw. The override:

```
mount -o remount,rw /elable
mkdir -p /elable/etc/audio_params/sprd
cp <edited>.xml /elable/etc/audio_params/sprd/audioparam_config.xml
chmod 644 ; chown root:root ; chcon u:object_r:vendor_configs_file:s0
reboot   # the overlay re-reads /elable at mount time
```

Reverting is one `rm` of that `/elable` file + reboot; the vendor original returns
byte-for-byte (verified by md5). No vendor partition is ever written.

**The edit.** On the four `Music\Handsfree\*` capture usecases, `InDevice="MainMic,AuxMic"`
was changed to `InDevice="AuxMic"`, leaving `Path="Music\MainMic,AuxMic"` untouched.

**Result — the HAL honored it, partially.** During the re-sweep the HAL logged
`UPDATE_PARAM_CODEC_INPUT:Music\Handsfree\UnprocessRecord mic_switch:3` — down from the
`mic_switch:0x13` of the stock dual-mic config (§8.8). The captured response changed
measurably versus the dual-mic baseline (low end moved 2–7 dB: 20 Hz −30.4 vs −23.7 dB,
24 Hz −36.3 vs −29.5 dB), which is well beyond this method's run-to-run noise and in sharp
contrast to the stereo run's bit-identical channels (§8.9).

**But not full physical isolation.** The ALSA/vbc route was still `mainmic_auxmic2`
(`device_route_apply_path ... mainmic_auxmic2`, `in_device_name:mainmic`), i.e. both physical
mics are still summed into the capture. `mic_switch` is a *downstream DSP mic-weighting
parameter*, derived from `InDevice`; the physical input route is bound by the usecase's `Path`
attribute (the vbc mixer-path definition), which this edit deliberately left alone. So:

- `InDevice` → `mic_switch` (DSP weighting) — moved, and it changes the capture.
- `Path` → ALSA/vbc route (`mainmic_auxmic2`, which transducers are summed) — unchanged.

True single-transducer capture would require editing the route/mixer-path definition (a
different, deeper file), not `InDevice`. For room correction this is likely unnecessary: a
dual-mic spatial average is a reasonable — arguably preferable — in-cabin measurement. The
measurement tool and the full mic-selection mechanism are now characterized end to end.

### 8.11 Route edit achieves true single-mic (AuxMic) isolation (device-confirmed 2026-12-07)

Following §8.10, the physical mic route — not the DSP `mic_switch` — was edited to isolate the
cabin (aux) mic. The route is defined in `/odm/etc/audio_route.xml` as named bundles of ALSA
kcontrol writes the HAL applies on path-enter.

**Structure.** For the built-in-mic capture there are three relevant route elements in the
`vbc-iis-mux` section, keyed by Android device mask:

- `main_mic`  `device="0x80000004"` — MainMic only (MIC1)
- `aux_mic2`  `device="0x80000080"` — AuxMic only (MIC3)
- `mainmic_auxmic2` `device="0x80000084"` — both (MIC1 **and** MIC3)

The HAL selects `mainmic_auxmic2` for the Handsfree music capture and ignores `InDevice`
(§8.10), so the single-mic route elements are never chosen. The audio-device layer
(`only_auxmic2` vs `mainmic_auxmic2`) is byte-identical for both, so transducer selection lives
entirely in the `vbc-iis-mux` codec controls.

**The edit.** The `<on>` block of the `vbc-iis-mux mainmic_auxmic2` element was rewritten to the
vendor's own `aux_mic2` control set — dropping `ADC_1 Mixer MIC1PGA_1 Switch` and `Mic Function`
(MainMic/MIC1), keeping `ADC_3 Mixer MIC3PGA_3 Switch` + `Aux Mic2 Function` (AuxMic/MIC3), and
`ADC LRCLK Select`/`ADC1 LRCLK Select` set to `normal` (vs `invert` for the dual interleave). The
`hfp-mainmic_auxmic2` phone-call route (device `0x8000008c`) shares the same stock `<on>` block
and was left untouched. `audioparam_config.xml` was left stock (InDevice `MainMic,AuxMic`,
`mic_switch:0x13`) so the route edit was tested in isolation.

**Result — confirmed at the hardware mixer.** After installing via the `/elable` overlay (§8.10)
and rebooting, the re-sweep's HAL log showed, on `apply path (1: vbc-iis-mux: mainmic_auxmic2)`:

```
mixer_ctl[ADC_3 Mixer MIC3PGA_3 Switch] = 1
mixer_ctl[Aux Mic2 Function] = 1
```

and **no** `ADC_1 Mixer MIC1PGA_1 Switch = 1` / `Mic Function = 1` (the stock dual config sets
both). MainMic's ADC physically never comes up — genuine single-transducer (AuxMic) capture,
which the `InDevice`/`mic_switch` edit alone could not achieve (§8.10). Android still labels the
input `mainmic`/`addr=bottom` (the usecase identity is unchanged); only the codec capture changed.
The measured curve stays close to the dual-mic sum (same transducer, same cabin — e.g. 20 Hz
−27.3 dB route-isolated vs −23.7 dB dual); the proof of isolation is the mixer log, not the delta.

**Takeaway.** Mic selection on this HAL has two independent layers: `audioparam_config.xml`
`InDevice` → DSP `mic_switch` weighting (§8.10), and `audio_route.xml` → the ALSA/vbc mixer route
that enables the physical codec ADCs (this section). To capture one transducer, edit the route's
`<on>` kcontrols. Both edits are overlay-only (`/elable`) and fully reversible; the vendor
`audio_route.xml` was restored byte-for-byte (md5 verified). For room correction a dual-mic
spatial average remains a reasonable default; single-mic capture is now available when wanted.

### 8.12 The `set_audio_sample_rate` path, disassembled — [confirmed, 2026-12-07]

Resolves the §8.4 disassembly item. `libsyu_jni.so` (aarch64) was disassembled with the NDK
`llvm-objdump`/`llvm-nm` (NDK 28.2.13676358).

`jni_exe_cmd_set_audio_sample_rate` is at `0x20050`. It is a **thin JNI shim**, not the place the
rate is defined:

1. It null-checks its argument, logs an entry line
   (`__android_log_print(INFO, "syu_jni", "%s:%d->entry", func, line)`), reads the caller's value
   through the JNIEnv, and
2. forwards to the generic SYU command dispatcher (`cmdtest`, `0x1a4c0`), which is the path to the
   MCU over `/dev/QST`.

Confirmed by string/symbol search: `libsyu_jni.so` contains **no sample-rate property string and no
rate literals** (`48000`/`96000`/an accepted-rate list) anywhere near this function — only the
symbol name itself and the unrelated `sys.media.audio.status`. So the accepted rates and the actual
effect live **MCU-side**, reached as a command; this JNI entry only carries the value across. The
rate lever exposed through `com.syu.ms` is therefore an **MCU command, not a `setprop`** — refining
§8.2's framing (§8.2's inference that the shim works via `property_set`/`ioctl`/`write` rather than
the AudioFlinger client API still holds; this just identifies the specific transport as the MCU
command dispatcher).

The **Android-side** rate is governed separately by the whale HAL (`audio.primary.whale.so`):
`profile_is_sample_rate_valid` / `profile_get_sample_rate_strs` validate against the audio-policy
**profiles** (the `/vendor/etc/*audio_policy_configuration*.xml` we pulled), and there is a distinct
**HiFi offload output path** — a full set of stream ops (`start_hifi_output_stream`, `out_hifi_write`,
`set_hifi_config`/`restore_hifi_config`, `hifi_kcontrol_set`), not a mere flag. The
`persist.vendor.audio.hifi_enabled` property (§8.5) gates *that* offload path, which is why toggling
it changed nothing on the **speaker**: the speaker runs through the normal primary/`all-i2s` path to
the AK7738, never the HAL's HiFi offload stream.

**Net:** there is no single magic property or hardcoded rate table to flip. Two independent
mechanisms exist — (a) the `com.syu.ms` MCU command (`set_audio_sample_rate` → `/dev/QST` → MCU →
AK7738), whose accepted values are MCU-firmware-defined and not in any Android binary, and (b) the
HAL's profile-driven rates plus the HiFi offload path. Combined with §8.1 (AK7738 off-bus) and §8.5
(speaker already 96 k/32-bit), the DAC "unlock" question is closed: the output is already at the
codec's practical ceiling, and the only remaining rate control is an opaque MCU command.
