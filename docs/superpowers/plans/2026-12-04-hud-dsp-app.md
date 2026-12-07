# Head-unit DSP app (v1 minimal) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A standalone, no-root Android app that imports a target-curve room
correction onto the AK7738's 36-band graphic EQ and sets per-speaker output levels,
system-wide, over the `com.syu.ms` IPC.

**Architecture:** Pure, device-independent core (correction file parsing, curve→band
fitting, measurement logic) sits above a `SoundControl` interface. The v1 implementation
of that interface binds `com.syu.ms.sound` with no root. A rooted CRAM implementation is
the documented fallback and is **not** built in v1. The UI and glue sit above the core.

**Tech Stack:** Native Android, Kotlin. JVM unit tests (JUnit) for the core. On-device
verification over adb for the IPC layer. UI toolkit is the implementer's call (ViewModels
stay UI-agnostic). Single Gradle project rooted at `hudsp/` in this repo.

**Spec:** `docs/superpowers/specs/2026-12-04-dsp-app-design.md` (read it alongside this plan).

## Global Constraints

- **No root, no platform signature, no LSPosed hook in v1.** Ordinary installable APK.
- **EQ model:** 36 bands, **stereo-linked, gain-only** (fixed Fc/Q). Gain is quantized to
  21 steps: index `−10…+10`, dB = index × 1.5 → **±15 dB in 1.5 dB steps**.
- **Persistence:** the EQ band curve persists only after the **save-custom** command
  (`cmd 72–73` family); per-speaker trims and balance/fade persist on set.
- **One applier:** when this app's whole-system correction is active, MA's own room
  correction for the head-unit player is left flat (guidance only; the app has no MA link).
- **Target device:** FYT UIS7870sc, Android 13, platform **6318**. The decompiled APK is a
  sibling build (ui_id=1 / C2); every `sound`-module command integer and the speaker-channel
  count/order **must be confirmed on this unit** before being trusted.
- **Commits:** no AI/assistant self-reference and no `Co-Authored-By` lines (per CLAUDE.md).

## Review Focus

1. **Correction exceeding the table** — a curve asking for more than ±15 dB, or finer than
   1.5 dB, must clamp to the nearest step and **surface** what was clamped, never silently
   misapply. (Task 3)
2. **Curve not spanning 20 Hz–20 kHz** — band centers outside the supplied points must hold
   the nearest endpoint, never produce NaN or wild extrapolation. (Task 3)
3. **IPC failure mid-apply** — a command failing after some bands are written must not leave
   a half-applied curve silently; apply reports failure and the owned slot's state is known.
   (Task 5)
4. **Active EQ mode switched out from under us** — if the user picks a stock preset in the
   sound UI, the correction stops; the app detects the drift on foreground and offers
   re-apply. (Task 5)
5. **Malformed/hostile import file** — not JSON, wrong `format` tag, oversized, or non-UTF-8
   must be rejected with a message, never crash the app. (Task 2)

---

## File structure

- `hudsp/` — Gradle project root (settings, build files, `gradle.properties`).
- `hudsp/app/src/main/AndroidManifest.xml` — package `com.chrisuthe.hudsp`; the import
  share-target intent-filter; no special permissions.
- `core/model/Correction.kt` — `CorrectionProfile`, `CurvePoint`, `Channels`.
- `core/CorrectionParser.kt` — parse + validate the `headunit-correction/1` file.
- `core/BandFit.kt` — `fitToBands(...)`; interpolation + quantization; pure.
- `core/Ak7738Bands.kt` — the 36 fixed center frequencies (from the driver).
- `control/SoundControl.kt` — the transport interface (EQ + trims + mode).
- `control/SyuIpcSoundControl.kt` — v1 no-root implementation (binds `com.syu.ms.sound`).
- `control/ProfileStore.kt` — app-owned persistence: owned slot + last profile.
- `feature/CorrectionApplier.kt` — Layer 1 apply + drift detection.
- `feature/SpeakerLevels.kt` — Layer 2 trims + balance/fade.
- `feature/MeasurementMode.kt` — flatten Layer 1, keep Layer 2, restore.
- `ui/...` — import screen, levels screen, measurement control (toolkit implementer's call).
- Tests under `core/src/test/...` (JVM); on-device checks noted per task.

---

### Task 1: Project skeleton + no-root bind go/no-go (GATE)

**Files:**
- Create: `hudsp/` Gradle project, `hudsp/app/src/main/AndroidManifest.xml`
- Create: `control/SoundControl.kt` (interface, EQ+trim+mode signatures), `control/SyuIpcSoundControl.kt`

**Interfaces:**
- Produces: `interface SoundControl` with `fun isAvailable(): Boolean`,
  `fun readActiveEqMode(): Int`, `fun setActiveEqMode(slot: Int)`,
  `fun setBandGains(slot: Int, stepIndices: List<Int>)`, `fun saveCustomEq(slot: Int)`,
  `fun readSpeakerGains(): IntArray`, `fun setSpeakerGain(channel: Int, step: Int)`,
  `fun setBalanceFade(balance: Int, fade: Int)`.
- Produces: `class SyuIpcSoundControl` implementing it by binding `com.syu.ms.sound` via the
  `com.syu.remote.Remote.getAutoTools(ctx, listener, "com.syu.ms.toolkit", "com.syu.ms")`
  pattern (template: `decompiled/com.syu.eq/.../com/syu/remote/Remote.java`).

This is the spike from the spec ("build step zero"). v1 implements only `isAvailable()` and
one read here; the rest of the methods are stubbed and filled in Task 4/6.

- [ ] **Step 1:** Scaffold the Gradle project (package `com.chrisuthe.hudsp`, minSdk 31,
  target 34), an empty launcher activity, and a "Bind test" button.
- [ ] **Step 2:** Implement `SyuIpcSoundControl.isAvailable()`: bind the `sound` module and,
  on connect, read one benign value (e.g. the current active EQ mode). Return true on a
  successful round-trip, false on bind failure/timeout.
- [ ] **Step 3 (on-device):** `adb install` on the unit; also run
  `adb shell dumpsys package com.syu.ms` and confirm the two services' `exported` state.
- [ ] **Step 4 (on-device, GATE):** Tap "Bind test". Expected PASS: a value comes back. If
  it FAILS (binder refuses the unprivileged caller), **stop and re-plan the root/CRAM track**
  — do not continue to Task 2 on the no-root assumption.
- [ ] **Step 5:** Commit.

### Task 2: Correction file parser (`headunit-correction/1`)

**Files:**
- Create: `core/model/Correction.kt`, `core/CorrectionParser.kt`
- Test: `core/src/test/CorrectionParserTest.kt`

**Interfaces:**
- Produces: `data class CurvePoint(val freqHz: Double, val gainDb: Double)`;
  `enum class Channels { MONO, STEREO }`;
  `data class CorrectionProfile(val name: String, val channels: Channels, val overallGainDb: Double, val curve: List<CurvePoint>)`;
  `object CorrectionParser { fun parse(json: String): Result<CorrectionProfile> }`.

- [ ] **Step 1: Write failing tests.** `parses_valid_mono_profile` (format tag
  `headunit-correction/1`, ascending curve, returns the profile);
  `rejects_wrong_format_tag`; `rejects_non_ascending_frequencies`;
  `rejects_non_json_input`; `parses_stereo_channels`; `reads_overall_gain_db`.
  (Covers Review Focus #5.)
- [ ] **Step 2:** Run tests; expect FAIL (types not defined).
- [ ] **Step 3:** Implement the model and `parse` (validate `format`, non-empty ascending
  `curve`, `channels`, numeric `overall_gain_db`; return `Result.failure` with a message on
  any violation, never throw).
- [ ] **Step 4:** Run tests; expect PASS.
- [ ] **Step 5:** Commit.

### Task 3: Curve → 36-band fit (pure)

**Files:**
- Create: `core/BandFit.kt`
- Test: `core/src/test/BandFitTest.kt`

**Interfaces:**
- Consumes: `CorrectionProfile` (Task 2).
- Produces: `data class BandFitResult(val stepIndices: List<Int>, val clampedBands: List<Int>)`;
  `object BandFit { fun fitToBands(profile: CorrectionProfile, centersHz: List<Double>): BandFitResult }`.
  `stepIndices` are in the EQ step domain (`−10…+10`, dB = step × 1.5), one per center.

- [ ] **Step 1: Write failing tests** (synthetic centers, so the test is table-independent):
  `interpolates_between_points` (point curve → expected dB at a center between two points,
  linear in log-frequency); `quantizes_to_1p5_db_steps` (e.g. +4.0 dB → step 3 = +4.5, or
  per the chosen rounding — assert the exact rule); `clamps_beyond_plus_minus_15db` (a +20 dB
  ask → step +10, and its index appears in `clampedBands`) (Review Focus #1);
  `holds_endpoint_outside_curve_range` (center below the lowest curve freq → lowest point's
  gain; no NaN) (Review Focus #2); `applies_overall_gain_as_offset`.
- [ ] **Step 2:** Run tests; expect FAIL.
- [ ] **Step 3:** Implement `fitToBands`: interpolate the curve (linear in dB over
  log10(freq)) at each center, add `overallGainDb`, quantize to nearest step
  (`round(gainDb / 1.5)`), clamp to `[-10, 10]`, record clamped indices. For `STEREO`,
  average L/R per center (v1 reduction).
- [ ] **Step 4:** Run tests; expect PASS.
- [ ] **Step 5:** Commit.

### Task 4: AK7738 band table + no-root EQ writes (on-device)

**Files:**
- Create: `core/Ak7738Bands.kt`
- Modify: `control/SyuIpcSoundControl.kt` (implement `setBandGains`, `saveCustomEq`,
  `readActiveEqMode`, `setActiveEqMode`)

**Interfaces:**
- Consumes: `SoundControl` (Task 1), `BandFit` (Task 3).
- Produces: `object Ak7738Bands { val centersHz: List<Double> /* 36, ascending */ }`.

- [ ] **Step 1:** Populate `Ak7738Bands.centersHz` from the driver's 36-band table
  (`C7738NOR7870.P6`/`J6`; `AK7738_DSP.md` lists them, 17 bands below ~470 Hz). Assert in a
  unit test that it has 36 ascending entries.
- [ ] **Step 2:** Extract the exact `sound`-module command integers for set-band
  (`AudioDevice.L(band, gain)` path), save-custom (`K0`/`saveCustomEq`, `cmd 72–73`), and
  read/set active EQ mode, from `C7738NOR7870` / `FinalSound`. Implement the four methods.
- [ ] **Step 3 (on-device):** Apply a steep, obvious test fit (e.g. big low-shelf cut) to a
  chosen slot, save-custom, set active mode to that slot. Confirm by ear and by reading the
  bands back that the curve took and matches the step indices. Then switch the source to FM
  and to a Bluetooth stream and confirm the same curve audibly applies to each (spec risk #2,
  all-sources routing); if any speaker-bound source bypasses the EQ, record it.
- [ ] **Step 4 (on-device):** Reboot the unit; confirm the curve is still applied (persisted
  path).
- [ ] **Step 5:** Commit.

### Task 5: Layer 1 apply + owned-slot persistence + mode-drift

**Files:**
- Create: `control/ProfileStore.kt`, `feature/CorrectionApplier.kt`
- Test: `core/src/test/CorrectionApplierTest.kt` (with a fake `SoundControl`)

**Interfaces:**
- Consumes: `SoundControl`, `BandFit`, `Ak7738Bands`, `CorrectionProfile`.
- Produces: `class CorrectionApplier(sound: SoundControl, store: ProfileStore)` with
  `fun apply(profile: CorrectionProfile): ApplyResult` and
  `fun activeModeDrifted(): Boolean`. `ApplyResult` carries success/failure and the
  clamped-band list.

- [ ] **Step 1: Write failing tests** against a fake `SoundControl`:
  `apply_writes_fit_then_saves_then_sets_mode_in_order`;
  `apply_records_owned_slot_and_profile_in_store`;
  `apply_reports_failure_when_a_command_throws` (no silent partial — surfaces failure)
  (Review Focus #3); `activeModeDrifted_true_when_mode_not_owned_slot` (Review Focus #4);
  `apply_surfaces_clamped_bands`.
- [ ] **Step 2:** Run tests; expect FAIL.
- [ ] **Step 3:** Implement `apply` (fit → `setBandGains(ownedSlot, …)` → `saveCustomEq` →
  `setActiveEqMode`, each checked; persist slot+profile) and `activeModeDrifted`
  (`readActiveEqMode() != ownedSlot`). On foreground, the UI calls `activeModeDrifted` and
  offers re-apply (no background watcher).
- [ ] **Step 4:** Run tests; expect PASS.
- [ ] **Step 5 (on-device):** Import a real profile, confirm it applies; switch to a stock
  preset in the sound UI, reopen the app, confirm drift is detected and re-apply restores it.
- [ ] **Step 6:** Commit.

### Task 6: Layer 2 — per-speaker levels (on-device)

**Files:**
- Modify: `control/SyuIpcSoundControl.kt` (`readSpeakerGains`, `setSpeakerGain`, `setBalanceFade`)
- Create: `feature/SpeakerLevels.kt`
- Test: `core/src/test/SpeakerLevelsTest.kt` (fake `SoundControl`)

**Interfaces:**
- Consumes: `SoundControl`.
- Produces: `class SpeakerLevels(sound: SoundControl)` exposing the per-channel trims and
  balance/fade as state, with setters that write through and persist on set.

- [ ] **Step 1 (on-device):** Confirm the per-channel trim **count and order** on this unit
  (the `y8 = {443,433,360,353,544,497}` table is from the sibling build); map each index to a
  physical position.
- [ ] **Step 2: Write failing tests** against a fake: `set_speaker_gain_writes_channel`;
  `read_speaker_gains_returns_all_channels`; `set_balance_fade_writes_both_axes`.
- [ ] **Step 3:** Implement the three `SoundControl` methods (exact `SPEAKER_GAINS` /
  `BAL_FADE` command ints extracted from the driver) and `SpeakerLevels`.
- [ ] **Step 4:** Run unit tests; expect PASS.
- [ ] **Step 5 (on-device):** Adjust one channel, confirm by ear it changes the right
  speaker; reboot and confirm it persisted.
- [ ] **Step 6:** Commit.

### Task 7: Measurement mode

**Files:**
- Create: `feature/MeasurementMode.kt`
- Test: `core/src/test/MeasurementModeTest.kt` (fake `SoundControl` + `ProfileStore`)

**Interfaces:**
- Consumes: `SoundControl`, `ProfileStore`, `CorrectionApplier`.
- Produces: `class MeasurementMode(...)` with `fun enter()`, `fun exit()`, `fun isActive()`.

- [ ] **Step 1: Write failing tests:** `enter_writes_flat_curve_to_owned_slot_and_saves`;
  `enter_leaves_speaker_gains_untouched`; `exit_restores_last_profile`;
  `isActive_reflects_state`.
- [ ] **Step 2:** Run tests; expect FAIL.
- [ ] **Step 3:** Implement: `enter` writes 36 zero step-indices to the owned slot +
  save-custom + set active mode, never touches trims; `exit` re-applies the stored last
  profile via `CorrectionApplier`.
- [ ] **Step 4:** Run tests; expect PASS.
- [ ] **Step 5:** Commit.

### Task 8: Import UI, share-target, and glue

**Files:**
- Modify: `AndroidManifest.xml` (share-target + file `VIEW` intent-filter for the correction
  file), add the screens.
- Create: `ui/...` (import screen, levels screen, measurement control), a ViewModel wiring
  `CorrectionParser` → `CorrectionApplier`, `SpeakerLevels`, `MeasurementMode`.

**Interfaces:**
- Consumes: everything above.

- [ ] **Step 1:** Wire a file picker and an `ACTION_SEND` / `ACTION_VIEW` intent handler for
  the correction file → `CorrectionParser.parse` → on success `CorrectionApplier.apply`.
- [ ] **Step 2:** Show parse errors and the clamped-bands warning to the user; show a
  "re-apply" prompt when `activeModeDrifted()`.
- [ ] **Step 3:** Speaker-levels screen bound to `SpeakerLevels`; measurement-mode control
  bound to `MeasurementMode`, with on-screen guidance to set levels first and to leave MA's
  per-player room correction flat during/after whole-system correction.
- [ ] **Step 4 (on-device):** End-to-end: share a profile from a file manager → applied;
  adjust levels; run measurement mode and restore.
- [ ] **Step 5:** Commit.

---

## Notes for the executor

- Tasks 2, 3, 7 and the pure parts of 5/6 are JVM-unit-testable with no device. Tasks 1, 4,
  the on-device steps of 5/6, and 8 need the unit reachable over adb and a human to confirm
  audible changes.
- If Task 1 is a no-go, everything above `SoundControl` (Tasks 2, 3, 7, and the pure logic of
  5/6) still stands; only `SyuIpcSoundControl` is replaced by a rooted-CRAM implementation,
  which is a separate plan.
