# AKM AK7738 Hardware DSP — Register, CRAM & OFREG Map

Decoded from `decompiled/com.syu.ms/module/sound/C7738NOR7870.java` and verified live on the rooted WK2 FYT UIS7870SC (`uis7870sc_2h10_nosec`, `eng.ls.20261024.103808`, Magisk v31.1) on 2026-12-04.

## 1. Hardware Transport & Live Verification

- **Linux I2C Bus:** `/dev/i2c-4` (owned by `system:system`, `0660`; accessible directly as `uid=0` root)
- **7-bit I2C Slave Address:** `0x1C` (`C7738NOR7870.o9 = 28`)
- **Verified Silicon Device ID:** Reading `[0x40, 0x01, 0x00]` (1 byte via `I2C_RDWR`) returns **`0x38`** (AK7738).
- **Important Caution:** Do **not** run `i2cdetect` full-bus scans on `sprd-i2c` (`/dev/i2c-4` or `/dev/i2c-0`) — probing unmapped addresses can wedge the `sprd-i2c` controller (`transfer timeout`) until reboot. Always address `0x1C` directly using multi-byte `I2C_RDWR` transactions.
- **CRAM Readability:** While the DSP is running, CRAM is write-only through the glitchless shadow buffer; attempting to read CRAM returns `EIO`.

## 2. Wire Protocol (`C7738NOR7870.f2` / `g2` / `h2`)

All CRAM/OFREG values are packed as **24-bit big-endian words** (`3 bytes` per word: `(w >> 16) & 0xFF`, `(w >> 8) & 0xFF`, `w & 0xFF`).

| Operation | DSP Core | Write Header (3 bytes) | Commit Command (3 bytes) | Notes |
|---|---|---|---|---|
| **Single-word CRAM (gain / switch)** | DSP1 | `[0x80, addr_hi, addr_lo]` | `[0xA4, 0x00, 0x00]` | 1 × 24-bit word |
| **Single-word CRAM (gain / switch)** | DSP2 | `[0x80, addr_hi, addr_lo]` | `[0xA5, 0x00, 0x00]` | 1 × 24-bit word |
| **Double-precision Biquad CRAM** | DSP1 | `[0x89, addr_hi, addr_lo]` | `[0xA4, 0x00, 0x00]` | 10 × 24-bit words (5 × 48-bit coeffs) |
| **Single-precision Biquad CRAM** | DSP2 | `[0x84, addr_hi, addr_lo]` | `[0xA5, 0x00, 0x00]` | 5 × 24-bit words (5 × 24-bit coeffs) |
| **OFREG (Delay RAM) write** | DSP1 | `[0x90, reg_hi, reg_lo]` | `[0xA2, 0x00, 0x00]` | 1 × 24-bit word |
| **OFREG (Delay RAM) write** | DSP2 | `[0x90, reg_hi, reg_lo]` | `[0xA3, 0x00, 0x00]` | 1 × 24-bit word |
| **Control Register write** | — | `[0xC0, reg_hi, reg_lo]` | *(none)* | 1 byte (`h2`) |
| **Control Register read** | — | `[0x40, reg_hi, reg_lo]` | *(none)* | Read 1 byte (`U1` / `S1`) |

## 3. Fixed-Point Coefficient Formats (`C7738NOR7870$l` & `$e`)

- **Biquad single-precision (DSP2, 5 words):** `[b0, b1, b2, a1, a2]`
  - Signed 24-bit **Q2.22** (`intBits = 1`, `scale = 2^(23 - 1) = 2^22 = 4,194,304`), clamped to `[-8388608, 8388607]`, two's complement 24-bit.
- **Biquad double-precision (DSP1, 10 words):** `[b0_hi, b0_lo, b1_hi, b1_lo, b2_hi, b2_lo, a1_hi, a1_lo, a2_hi, a2_lo]`
  - 48-bit fixed-point split into high 24 bits (`Y8.b(val, 1)`) and low 24 bits (`Y8.c(val, 1)`).
  - Used for low-frequency bass/low-mid bands (20 Hz – 470 Hz at 48 kHz sample rate) to avoid quantization noise.
- **Linear Gain (`C7738NOR7870$e.a(gainDb)`):**
  - `linear = (gainDb <= -145.0) ? 0.0 : pow(10.0, min(gainDb, 12.0) / 20.0)`
  - Signed 24-bit **Q3.21** (`intBits = 2`, `scale = 2^(23 - 2) = 2^21 = 2,097,152`).

## 4. Global Parametric EQ Bank — 36 Biquads (Stereo-Linked)

Defined by `C7738NOR7870.P6` (sample rate 48 kHz). Note that stock `com.syu.ms` quantizes gain to a 21-step lookup table (`T6`: `-10..+10`, scaled `×1.5` = `1.5 dB` steps); writing CRAM directly over I2C bypasses this completely and allows arbitrary floating-point gain, Q, frequency, and filter types (peaking, shelf, notch, all-pass).

### DSP1 Low/Low-Mid Bands (`0..16`, 48-bit double-precision, 10 CRAM words each, `0x89` + `0xA4`)
| Band | Default Fc (Hz) | CRAM Addr |
|---:|---:|---:|
| 0 | 20 | `65` (`0x0041`) |
| 1 | 24 | `75` (`0x004B`) |
| 2 | 29 | `85` (`0x0055`) |
| 3 | 36 | `95` (`0x005F`) |
| 4 | 44 | `105` (`0x0069`) |
| 5 | 54 | `115` (`0x0073`) |
| 6 | 66 | `125` (`0x007D`) |
| 7 | 81 | `135` (`0x0087`) |
| 8 | 100 | `145` (`0x0091`) |
| 9 | 120 | `155` (`0x009B`) |
| 10 | 140 | `165` (`0x00A5`) |
| 11 | 170 | `175` (`0x00AF`) |
| 12 | 210 | `185` (`0x00B9`) |
| 13 | 260 | `195` (`0x00C3`) |
| 14 | 320 | `205` (`0x00CD`) |
| 15 | 390 | `215` (`0x00D7`) |
| 16 | 470 | `225` (`0x00E1`) |

### DSP2 Mid/High Bands (`17..35`, 24-bit single-precision, 5 CRAM words each, `0x84` + `0xA5`)
| Band | Default Fc (Hz) | CRAM Addr |
|---:|---:|---:|
| 17 | 570 | `235` (`0x00EB`) |
| 18 | 700 | `240` (`0x00F0`) |
| 19 | 850 | `245` (`0x00F5`) |
| 20 | 1000 | `250` (`0x00FA`) |
| 21 | 1260 | `255` (`0x00FF`) |
| 22 | 1540 | `260` (`0x0104`) |
| 23 | 1900 | `265` (`0x0109`) |
| 24 | 2300 | `270` (`0x010E`) |
| 25 | 2800 | `275` (`0x0113`) |
| 26 | 3400 | `280` (`0x0118`) |
| 27 | 4100 | `285` (`0x011D`) |
| 28 | 5000 | `290` (`0x0122`) |
| 29 | 6100 | `295` (`0x0127`) |
| 30 | 7500 | `300` (`0x012C`) |
| 31 | 9000 | `305` (`0x0131`) |
| 32 | 11000 | `310` (`0x0136`) |
| 33 | 14000 | `315` (`0x013B`) |
| 34 | 17000 | `320` (`0x0140`) |
| 35 | 20000 | `325` (`0x0145`) |

## 5. Per-Zone Crossover / Extra PEQ Banks — 32 Additional Biquads (DSP2 `0x84` + `0xA5`)

Defined by `C7738NOR7870.L7 = {504, 524, 390, 410, 313, 333, 457, 477}` (used by `q2`).
Each of the 4 speaker zones has **8 cascaded 5-word biquads** (4 in the HPF bank + 4 in the LPF bank). Any slots not needed for crossover slopes can be repurposed for **per-zone parametric EQ** (bringing total hardware biquads to **68**).

| Zone | HPF Bank Base (4 biquads) | LPF Bank Base (4 biquads) | Total Biquads |
|---|---:|---:|---:|
| **Front (FL+FR)** | `504` (`504, 509, 514, 519`) | `524` (`524, 529, 534, 539`) | 8 |
| **Rear (RL+RR)** | `390` (`390, 395, 400, 405`) | `410` (`410, 415, 420, 425`) | 8 |
| **Subwoofer** | `313` (`313, 318, 323, 328`) | `333` (`333, 338, 343, 348`) | 8 |
| **Center** | `457` (`457, 462, 467, 472`) | `477` (`477, 482, 487, 492`) | 8 |

## 6. Per-Channel Time Alignment (Delays) — 6 Independent Channels (DSP2 OFREG `0x90` + `0xA3`)

Defined by `C7738NOR7870.b2` & `F2`.
At 48 kHz, **1 sample = 0.02083 ms (~7.14 mm)**. Formula: `ofreg_value = base - delay_samples`.
(Stock UI scales `0..100` to `0..384` samples = `0..8.0 ms`; hardware ring buffers allow up to ~575 samples = `12.0 ms` per channel.)

| Channel | IPC Mask | `b2` Index | OFREG Addr | Base (`0 ms`) |
|---|---|---:|---:|---:|
| **Front Left (FL)** | `0x00011000` | 0 | `5` | `1727` (`0x06BF`) |
| **Front Right (FR)** | `0x00012000` | 1 | `7` | `2303` (`0x08FF`) |
| **Rear Left (RL)** | `0x00021000` | 2 | `1` | `575` (`0x023F`) |
| **Rear Right (RR)** | `0x00022000` | 3 | `3` | `1151` (`0x047F`) |
| **Center (C)** | `0x00010000` | 4 | `11` | `3455` (`0x0D7F`) |
| **Subwoofer (SUB)** | `0x00020000` | 5 | `9` | `2879` (`0x0B3F`) |

## 7. Per-Channel Output Gains (Trims) — 6 Independent Channels (DSP2 CRAM `0x80` + `0xA5`)

Defined by `C7738NOR7870.y8 = {443, 433, 360, 353, 544, 497}` (used by `R1`, Q3.21 linear gain via `e.a(gainDb)`):

| Channel | Index | CRAM Addr |
|---|---:|---:|
| **Front Left (FL)** | 0 | `443` (`0x01BB`) |
| **Front Right (FR)** | 1 | `433` (`0x01B1`) |
| **Rear Left (RL)** | 2 | `360` (`0x0168`) |
| **Rear Right (RR)** | 3 | `353` (`0x0161`) |
| **Center (C)** | 4 | `544` (`0x0220`) |
| **Subwoofer (SUB)** | 5 | `497` (`0x01F1`) |

## 8. Notes on `com.syu.ms` Coexistence & Custom PRAM

- **`com.syu.ms` overwrites:** `com.syu.ms` uploads the AK7738 PRAM/CRAM/OFREG at boot and re-writes EQ/crossover/delay/gain registers on wake or UI changes. To keep custom direct-I2C settings persistent without killing `com.syu.ms` (which also handles volume, radio, BT calls, and CANbus), use either an **LSPosed hook** on `C7738NOR7870` (`I1`/`m2`/`q2`/`b2`/`R1`) or a boot/wake re-apply daemon.
- **Custom AK7738 PRAM:** Uploading custom PRAM over `/dev/i2c-4` has no signature gate, but AKM's AK7738 ISA and DSP Studio compiler are NDA-locked. For >68 bands, independent Left/Right PEQ, or **FIR impulse response convolution (REW `.wav`)**, run **JamesDSP (Magisk)** or **Music Assistant DSP** in Android/server software and use the AK7738 strictly for hardware 6-channel delays, crossovers, and trims.
- **Root preservation (2026-12-04):** Disabled OEM OTA/store packages via `su -c pm disable`:
  - `com.syu.systemupdate`
  - `android.rockchip.update.service`
  - `com.syu.market`
  - `com.syu.protocolupdate`
