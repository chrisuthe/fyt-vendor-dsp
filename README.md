# fyt-vendor-dsp

DSP room-correction app and audio/CAN reverse-engineering for FYT / SYU aftermarket Android
head units on the Unisoc **UIS7870** (`ums9620`) platform — the kind fitted to a **Jeep Grand
Cherokee WK2** (Phoenix Automotive 13.6" vertical unit). Everything here was verified on live
hardware; where something is inferred rather than proven, it says so.

Part of the [WK2 / 7870 head-unit projects](https://github.com/chrisuthe/7870-Projects). This
is the **shareable** slice of a larger vendor reverse-engineering effort: the deeper material —
decompiled vendor APKs, device images, partition backups, and raw dumps — is proprietary and
stays private.

## What's here

| Path | What |
|---|---|
| [`hudsp/`](hudsp/) | **HUD DSP** — an Android app (Kotlin) that drives the head unit's **AK7738** DSP for speaker room correction: log-sweep measurement, transfer-function analysis, and biquad band-fitting over the chip's 36 PEQ band centers, applied through the vendor's SYU IPC bus. No root required. |
| [`hudsp/docs/audio-platform-findings.md`](hudsp/docs/audio-platform-findings.md) | The audio-platform investigation: the AK7738 I²S feed, the Android audio HAL path, mic selection (route vs. DSP weighting), sample-rate levers, and what the speaker path actually runs at. |
| [`AK7738_DSP.md`](AK7738_DSP.md) | AK7738 register / CRAM / OFREG map: the I²C wire protocol, Q2.22 / 48-bit biquad formats, global and per-zone PEQ biquads, sample-accurate output delays, and output trims. |
| [`CANBUS_INTERCEPT.md`](CANBUS_INTERCEPT.md) | CAN-bus interception: the `/dev/ttyS2` `0x88 0x55` MCU framing and a live LSPosed hook for raw frame TX/RX. |
| [`syubridge/`](syubridge/) | An LSPosed / Xposed module (`com.chrisuthe.syubridge`) that hooks the vendor `com.syu.ms` service to intercept and inject CAN frames. |
| [`scripts/`](scripts/) | Analysis tooling: dex-reading helpers for the vendor service, CAN-bus id/button mapping, and the AK7738 probe. |
| [`analysis/com.syu.ms.md`](analysis/com.syu.ms.md) | The SYU broker's recovered manifest and IPC permission model (the unguarded `toolkit` bus), cross-linked to the protocol docs above. |
| [`docs/`](docs/) | Design doc and build plan for the HUD DSP app. |

## How the pieces fit

The vendor's `com.syu.ms` service exposes an unguarded `IRemoteToolkit` IPC bus — reachable from
an ordinary third-party app with no root, no special permissions, and no system signature. `hudsp`
rides that bus to read and write the AK7738's correction registers; `syubridge` hooks the same
service in-process for CAN-frame work. The findings doc and `AK7738_DSP.md` are the protocol
reference the app was built from.

Rooting the platform (not required for `hudsp`) unlocks direct `/dev/i2c-4` access to the AK7738
for lower-level work; those methods, and the vendor binaries they were learned from, live in the
private repo.

## Build

`hudsp` is a standard Gradle Android project:

```bash
cd hudsp
./gradlew :app:assembleDebug
./gradlew :app:test        # unit tests for the measurement + correction core
```

The CAN scripts are run as `python -I scripts/<name>.py <apk> [base]` and expect a dex-reading
helper on the path; see each script's header.

## Scope & privacy

Public here: source, protocol docs, analysis, and tooling. **Not** here, by design: decompiled
vendor code, vendor APKs, OTA payloads, boot/partition images, and any device-identifying dumps.
Private LAN addresses in the examples have been replaced with placeholders — set them to your own.
