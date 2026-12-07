# Head-unit DSP app — design (v1 minimal)

Date: 2026-12-04
Status: design, pending approval. **Nothing is built until this doc is approved.**
Target device: FYT/SYU UIS7870sc, Android 13, platform 6318 (Jeep WK2). Rooted, but v1 is **no-root**.

## Intent and why

The head unit plays many sources — Music Assistant, FM radio, Bluetooth, navigation
prompts — through one amplifier and one set of car speakers. Only Music Assistant can
correct the audio it sends: MA applies a full convolution (impulse-response) room
correction **server-side, per player, to its own stream**. Everything else reaches the
speakers uncorrected.

This app brings a room correction into the head unit and applies it to **all** audio by
driving the car's own DSP (an AKM AK7738 behind the `com.syu.ms` command bus), without
root. It also gives careful manual control of the things a room correction measured at
the seat cannot know — the per-speaker levels of the individual drivers.

**Why now:** MA is gaining a room-correction/evaluation feature (measurement-based,
produces a convolution IR). We will modify MA — a separate, later task — to also export a
portable *target curve* this app can import. v1 does not block on that: it imports a
neutral curve file that a person can also produce today from REW or by hand.

## What a correction here is, and is not

MA's correction is a **stereo curve measured at the listening seat** — it corrects
magnitude *and* phase/time at full resolution, for the MA stream only. This app cannot
reproduce that no-root. What it can do:

- **Magnitude only.** The AK7738's no-root path is a graphic EQ (gain per band). No phase
  or time-domain correction. This captures tonal balance — the dominant audible benefit,
  and the part that matters for radio/BT/nav — and discards the phase/impulse correction.
- **Per-speaker integration** (levels) that MA structurally *cannot* produce, because MA
  sees a 2-channel player, not the car's individual drivers.

The two are complementary, not redundant. MA alone is the tonal half at the seat; this app
adds the driver-level half and extends the tonal half to every source.

## Goals (v1)

1. Import a correction as a neutral **target-curve file** and apply it to the global
   graphic EQ over the no-root IPC, persisting across reboot.
2. Set **per-speaker output levels** carefully, persisting across reboot.
3. A **measurement mode** that flattens the imported EQ (Layer 1) while leaving the
   per-speaker levels (Layer 2) in place, so MA/REW measures the room, not a stale
   correction.
4. Ship as an ordinary installable APK — no root, no platform signature, no LSPosed hook.

## Non-goals (v1, deliberately deferred)

- Time alignment / per-channel delay (`DLY_MIXER_*`), crossovers (`FREQ_CUT_*`,
  `FILTER_*`, `HPF*`), subwoofer integration (`SUBWOOF_*`). The hardware exposes all of
  these; they are v2+.
- The root CRAM path (arbitrary biquads / finer EQ via direct `/dev/i2c-4` + keep-alive
  hook). Noted as a future fidelity tier; not v1.
- The MA-side export modification. Separate follow-on task, defined by the format below.
- Any per-speaker EQ (the no-root EQ bank is stereo-linked and global; not possible).

## Anti-goals (failure even if it "works")

- Fighting the stock stack. The app must use the same IPC and the same persistence path
  as the stock EQ app, so `com.syu.ms`'s periodic re-writes carry our values, not revert
  them. A design that needs the keep-alive paused has failed the no-root goal.
- Silent breakage: writing values that don't survive a reboot, or that the stock sound UI then
  shows wrong. The app owns the `EQ_CUSTOME` slot it writes and the trims it sets, and
  leaves the rest alone.
- Baking a correction into a measurement loop (measuring with Layer 1 active, then
  correcting again — compounding error each pass).

## Constraints (verified against the decompiled stock app)

From `AK7738_DSP.md` and `analysis/com.syu.ms.md` in this repo:

- **No caller gate found, but not proven for an unprivileged app.** `com.syu.ms` declares
  no custom permission and puts none on `app.ToolkitService` (action `com.syu.ms.toolkit`)
  or `app.ModuleService` (`com.syu.ms.sound`). Both `onBind` methods return the binder
  with **no caller check** (`ToolkitService` → `g.K2()`; `ModuleService` → the per-module
  binder keyed only off the action string, `sound`=4), and `getCallingUid` /
  `checkSignatures` / `enforce*` appear nowhere in the app's own code (only in decompiled
  framework stubs). **However**, the one known client, `com.syu.eq`, is itself a
  platform app (`sharedUserId="android.uid.system"`), so its ability to drive the bus does
  not prove an ordinary app can — a binder can still refuse unprivileged callers without
  any of the standard check names. **This is the one assumption that can sink the no-root
  approach, so it is build step zero** (see Risks). Also confirm `exported` default/explicit
  via `dumpsys package com.syu.ms` on the unit.
- **Layer 1 EQ:** 36-band global graphic EQ (`C7738NOR7870.P6`), **stereo-linked**, gain
  per band only (fixed Fc and Q). Fc distribution is dense in the low end — **17 bands
  below ~470 Hz** (band 3 = 36 Hz), 48-bit double-precision there; 19 mid/high bands
  (24-bit). No-root gain is quantized by `T6` to **21 steps: −10…+10 × 1.5 = ±15 dB in
  1.5 dB steps**.
- **Layer 1 persistence is two-step.** Setting a band live (`L(band,gain)`) updates the
  chip + RAM only. The durable write is the **save-custom** step (`K0`/`saveCustomEq`,
  the `cmd 72–73` family → `i0.r(slot.ordinal(), curve)` + flush). The app must issue
  save-custom after writing the bands.
- **Layer 2 trims:** 6 independent per-channel output gains
  (`C7738NOR7870.y8 = {443,433,360,353,544,497}`; FL, FR, RL, RR, and two more — order to
  be confirmed on this unit). Persisted via `SPEAKER_GAINS` / `VOLUME_OFFSET` STORE keys,
  which commit on set (`G0/H0 → commit`). `BAL_FADE` is the balance/fade axis.
- **Reboot survival, no root:** both layers reload on boot because they travel the same
  SharedPreferences-backed `STORE` path the stock app uses (`o1.i0`).
- **Build caveat:** the decompiled APK is a sibling build (ui_id=1 / C2), the unit is
  uiid 2 / 6318. Command constants and channel order must be confirmed against the live
  `/odm/.../ms.apk` and on-device behaviour before shipping.

## Approaches considered

**App home — standalone vs. a feature of the MA KMP client.**
Chosen: **standalone app** in this repo. The alternative (fold it into `mobile-app`, the
MA client) is cheaper because that app already holds the MA connection, but it welds
vendor-specific proprietary-IPC code into a clean cross-platform OHF client that would
never accept it upstream, and couples the two. Standalone keeps the `com.syu.ms` code
where it belongs.

**Correction representation — IR vs PEQ list vs target curve.**
Chosen: **target magnitude curve** (freq→dB points + overall gain). MA's native IR is
unusable no-root. A PEQ list is also fine but the app would have to evaluate its combined
response to get band gains anyway. A magnitude curve is exactly what a graphic EQ
consumes: sample at the 36 Fc, quantize. It is also producer-agnostic (MA, REW, hand).

**Transport — file import vs live MA pull vs app-to-app handoff.**
Chosen: **file import** (file picker + an Android share-target intent, matching "bring in
room correction data from external applications"). Live MA pull would need the standalone
app to carry MA server address + credentials, duplicating connection logic and coupling
to MA's readiness; a handoff from the MA client couples the two apps. File import keeps
v1 decoupled and testable now, before MA's export exists.

**Applier tier — no-root IPC vs root CRAM.**
Chosen: **no-root IPC** for v1 (the stated requirement). Root CRAM (arbitrary biquads via
direct I2C with the keep-alive handled) is a documented future tier, but AK7738_DSP.md's
own verdict is to leave fine EQ/convolution to software (MA) and use the chip for
delays/crossovers/trims — so root mostly buys those, not MA-grade convolution.

## The design (decided parts)

### Interchange format: `headunit-correction/1`

A small JSON file the app imports. Illustrative:

```json
{
  "format": "headunit-correction/1",
  "name": "WK2 driver seat 2026-12-04",
  "channels": "mono",
  "overall_gain_db": -6.0,
  "curve": [[20, 2.5], [31.5, 1.0], [63, -3.0], [125, -5.0], [20000, -1.5]]
}
```

- `curve`: ascending `[frequency_hz, gain_db]` points. Sparse is fine; the app
  interpolates. A `mono` curve applies to the stereo-linked EQ directly. A `stereo` curve
  (separate L/R, what REW produces from independent speaker measurements) is reduced for
  the stereo-linked EQ: the app averages L/R for the band gains and *may* derive a
  broadband L/R difference into the Layer-2 trims (builder's call for v1; averaging alone
  is acceptable).
- `overall_gain_db`: headroom/attenuation the producer recommends; the app treats it as a
  master trim (never raises above 0).
- Importers/converters (REW frequency-response `.txt` → this format) are a small utility,
  not blocking v1.

### Layer 1 — tonal import → graphic EQ

1. Parse and validate the file.
2. For each of the 36 band center frequencies (`P6`/`J6`), interpolate the target curve
   to that Fc. (Interpolation in dB vs. frequency; linear-in-log-frequency is the default,
   builder may refine.)
3. Subtract so the quietest correction sits sensibly within headroom, apply
   `overall_gain_db`, then **quantize to the nearest 1.5 dB step and clamp to ±15 dB**.
   Surface clipping/clamping to the user ("this correction exceeds what the EQ can
   apply"), don't fail silently.
4. Write the 36 band gains to a dedicated `EQ_CUSTOME` slot over `com.syu.ms.sound` IPC.
5. Issue **save-custom** (`cmd 72–73`) so it persists and reloads on boot.
6. **Set the active EQ mode to the owned custom slot** over the same IPC, so the
   correction is not just stored but active. (Selecting a mode is ordinary IPC, not a
   forbidden re-apply daemon.)
7. Record, in the app's own storage, which slot it owns and the source curve, so a
   re-import overwrites cleanly and the user can see what's applied.

**Active-mode behaviour (design decision for #3).** The keep-alive re-applies whatever the
*active* EQ mode points at. The app owns both the slot and sets the active mode to it. If
the user manually selects a stock preset in the sound UI (or an event changes the mode),
the slot data survives but the correction stops applying. v1 does **not** run a background
watcher to fight that (that would drift toward a daemon); instead, when the app is next
foregrounded it detects the active mode has drifted off its slot and offers a one-tap
re-apply. Manual override by the user is treated as intentional.

### Layer 2 — per-speaker levels

- Expose the available per-channel output trims (`SPEAKER_GAINS`) and balance/fade
  (`BAL_FADE`) with a careful UI: labelled by position, fine steps, read current values
  first, write on change (commits/persists on set). Confirm channel count and order on
  this unit before labelling.
- v1 scope is levels only. No delay/crossover/sub UI.

### Measurement mode

A single control that writes a flat (0 dB) curve to the owned `EQ_CUSTOME` slot (+ save)
and leaves Layer 2 untouched, with a clear "measuring" state and a one-tap restore of the
last imported curve. Workflow the UI should guide: set Layer 2 first, enter measurement
mode, measure with MA/REW, import the resulting curve. The measurement-mode guidance also
reminds the user to disable MA's own room correction for the head-unit player first (see
Coexistence).

### Coexistence with Music Assistant (resolves review #4)

The 36-band EQ is global and un-bypassable per source, so it corrects the MA stream too.
MA already corrects its own stream with full convolution. On the MA path specifically these
are **redundant, not complementary** — MA audio would be corrected twice. The agreed rule
(one applier): when whole-system correction is active on the AK7738, **MA's per-player room
correction for the head-unit player is left off / flat**, so MA audio is corrected once, by
the AK7738, exactly like every other source. The app cannot change MA's settings (no MA
connection), so it surfaces this as guidance, and measurement mode states it explicitly.
(The "complementary" framing above is correct *across sources* — the app extends tonal
correction to FM/BT/nav and adds per-speaker levels — but not on the MA path, where the
AK7738 simply takes over the tonal job.)

### IPC mechanics

- Bind the toolkit bus via the `com.syu.remote.Remote.getAutoTools(ctx, listener,
  "com.syu.ms.toolkit", "com.syu.ms")` pattern; send `sound`-module commands.
- Command template and sound command constants: copy from
  `decompiled/com.syu.eq/.../com/syu/remote/Remote.java` and `.../jar/finl/FinalSound`;
  the band-set, save-custom, and speaker-gain command integers are extracted from
  `C7738NOR7870` / `AudioDevice` during implementation.
- Handle the bus not being bound yet (service connect is async) and the stock sound UI
  being open at the same time.

### Platform / how it's made (my calls)

- Native **Android app, Kotlin**, single installable APK, targeting the unit's Android 13.
  It must bind an Android service on the head unit, so it is a native Android app, not KMP
  or web.
- No dependency on Compose is required; UI toolkit is the builder's call.
- Lives in this repo (`fyt-vendor`), `dsp-app` branch, as its own module/project directory.

## What's left to the builder

- Extract the exact `sound`-module command integers (band set, save-custom slot write,
  `SPEAKER_GAINS` set, `BAL_FADE`) from the decompiled driver, and confirm them against the
  live `6318` `ms.apk` and on-device behaviour.
- Confirm per-channel trim **count and order** on this unit (the `y8` table is from the
  sibling build).
- Confirm the `exported` attribute on the two services via `dumpsys package com.syu.ms`.
- Choose the curve interpolation and the stereo→mono reduction specifics within the bounds
  above.
- Pick which `EQ_CUSTOME` slot the app owns (one the stock UI won't routinely stomp).
- Confirm on-device that the global EQ bank affects **all** speaker-bound sources — FM,
  BT media, BT phone-call, navigation/TTS prompts — not only the main media bus (review
  #2). Expected true (the AK7738 is the amp's output DSP, so everything reaching the car
  speakers passes through it), but ducked/separately-routed prompts or call audio are a
  known variable to verify.

## Risks and the first step

1. **No-root bind (review #1) — build step zero, go/no-go.** Before any app work, a
   throwaway spike binds `com.syu.ms.sound` from an ordinary (non-system-signed) app and
   reads one value back; ideally writes a band and reads it back. If it succeeds, the
   no-root architecture holds. If the binder refuses an unprivileged caller, the fallback
   is the **root CRAM-via-hook path** (the device is rooted) — "no-root where possible"
   rather than strictly no-root. This is a `yes`-able throwaway spike; it is not the v1
   build.
2. **All-sources routing (review #2).** As above — confirmed empirically early; if some
   key source bypasses the EQ node, the "all audio" scope is reframed, not the whole app.

## Resolution of the builder-check

- #1 bindability → de-risked by static analysis (no gate found), finalised by the step-zero
  spike; root is the documented fallback.
- #2 all-sources routing → verify-on-device item (above).
- #3 active-mode ownership → decided: app owns slot **and** sets active mode; no background
  watcher; foreground re-apply on drift.
- #4 MA double-correction → the agreed one-applier rule, now stated in Coexistence and in
  measurement-mode guidance.
