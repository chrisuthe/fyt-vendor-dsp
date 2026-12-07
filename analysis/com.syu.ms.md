# com.syu.ms — manifest & IPC permission model (2026-12-04)

`com.syu.ms` is the single userspace HAL/command-bus for the whole head unit (DSP, CAN, amp,
radio, BT, TV…). This doc covers what the *other* analysis docs don't: the **recovered manifest**
and the **IPC permission model**. For the hardware wire protocols see:

- **AK7738 DSP** (register / CRAM / OFREG map, biquad formats, per-band CRAM addresses, live
  verification): [`../AK7738_DSP.md`](../AK7738_DSP.md)
- **CANbus** (`/dev/ttyS2` framing, hook points, LSPosed bridge): [`../CANBUS_INTERCEPT.md`](../CANBUS_INTERCEPT.md)

Source analysed: `apk/ms.apk` (classes.dex 8.1 MB + classes2.dex 7.1 MB; only native lib is
`libsyu_uinput.so` — the real `libjni_i2c` is a system lib, so all the valuable logic is in Java).
Decompiled Java at `decompiled/com.syu.ms/` (jadx; 3704 .java, 818 with JADX-warning markers).

> **Build caveat.** This APK's manifest meta-data says `client=SYU, ui_id=1, platform=C2,
> compile=2026-11-10`. The running unit is **uiid 2 / platform 6318**. So this is a *sibling
> build* — same protocol family, not guaranteed byte-identical to the on-device binary. Verify
> specifics against the live `/odm/.../ms.apk` (pull with root) before shipping anything.

## Manifest (recovered)

The jadx dump had **no** manifest (binary AXML). Recovered losslessly with a hand-written AXML
decoder (`scratchpad/axml.py`); saved as `decompiled/com.syu.ms/AndroidManifest.decoded.txt`
and raw `decompiled/com.syu.ms/AndroidManifest.xml.axml`.

- `sharedUserId=android.uid.system` (uid 1000). Holds `INJECT_EVENTS`, `DEVICE_POWER`, `REBOOT`,
  `MODIFY_AUDIO_SETTINGS`, `WRITE_SETTINGS`, `FORCE_STOP_PACKAGES`, `READ_LOGS`, etc.
- `application = app.App`; meta-data `client=SYU, ui_id=1, platform=C2, compile=2026-11-10 13:39`.

### IPC surface — TWO service entry points, NEITHER permission-guarded
`com.syu.ms` declares **no custom `<permission>`** and puts **no `android:permission`** on its
services.

**=> The command bus is NOT signature-gated.** A plain, non-platform, **non-root** app can bind
it and send commands — including to the sound module. A rewritten EQ app can therefore be an
**ordinary installable app**; it needs the platform key / an LSPosed hook / root *only* for the
raw-CRAM path (below), not for normal control. (Both services carry `<intent-filter>` and are
bound by the stock apps; confirm the `exported` default vs explicit against the live
`dumpsys package com.syu.ms` — the one open verify item.)

| Service | Action(s) | Role |
|---|---|---|
| `app.ToolkitService` | `com.syu.ms.toolkit` | generic `(module, command, params)` bus. What `com.syu.remote.Remote.getAutoTools(ctx, l, "com.syu.ms.toolkit", "com.syu.ms")` binds. |
| `app.ModuleService` | `com.syu.ms.{main, radio, bt, dvd, sound, ipod, tv, canbus, tpms, dvr, steer, customer, obd, test, can.up, amp}` | per-subsystem actions. Note dedicated **amp** (amplifier) and **steer** (steering wheel). |
| `share.ShareProvider` | `authorities=com.syu.ms.provider`, **exported=true** | content-provider surface. |
| `com.android.fmradio.FmService` | `IFmRadioService` | FM. |

Client template to copy for your own app: `decompiled/com.syu.eq/sources/com/syu/remote/Remote.java`
+ `.../jar/finl/FinalSound` (the module-4 / sound command constants).

## How this fits with the DSP/CAN docs (the control design)

The two findings are complementary and together settle the control strategy:

- **Keep-alive (see `AK7738_DSP.md`):** `com.syu.ms`'s `AudioDevice-thr` rewrites the AK7738 every
  few seconds, so *direct* CRAM writes only stick if you pause it — hence the LSPosed hook.
- **Unguarded IPC (here):** the `com.syu.ms.toolkit` bus takes commands from any app, so normal
  control (EQ presets, balance, sub, crossover via module `sound`) needs **no hook and no root**.

**Optimal design:** your EQ/DSP app drives the unguarded IPC for ordinary control; reserve the
LSPosed hook for the arbitrary-filter case where you bypass the stock quantized gain table
(`T6`, 1.5 dB steps) and write raw 24-bit/48-bit biquads straight to CRAM per `AK7738_DSP.md`.

The driver for this unit is `module/sound/C7738NOR7870` (base/opcode framing in `C7738.java`);
its EQ data tables (36 `Fc` freqs `J6`, per-band Q/width `Z6`, the 150-entry register init map
`E6`, sub/crossover `W6`, gain/attenuation curves) are decoded in `AK7738_DSP.md`.

## State persistence (survives reboot, no root)

`com.syu.ms` persists DSP state in a per-driver Android **SharedPreferences** file: class `o1.i0`
does `App.c().getSharedPreferences("<driver class>", 0)` (e.g. `C7738NOR7870`), keys =
`AudioDevice.STORE.ordinal()`, written with `edit().putInt/putString(...).commit()` (durable,
synchronous; `int[]`/`float[]` serialised to JSON strings). On init the driver reloads every
setting via `Y(STORE,default)` / `Z(STORE,default)` → `getInt/getString`.

Writer/loader (`module/sound/AudioDevice.java`): `G0(STORE,int)`→`i0.q`, `H0(STORE,int[])`→`i0.r`,
`I0(STORE)`→`i0.v` (remove); `Y`→`i0.h`, `Z`→`i0.i`. `STORE` is the enum of all settings
(`HPFFA/B`, `SBWLFREQ/SBWHFREQ`, `SUBWOOFON`, `P2BFGAIN/P2BRGAIN/P2BASSON`, `BAL_FADE`,
`VOLUME_OFFSET*`, `TYPE`, `EQ_CUSTOME_ONE..SEVEN`, …).

Two tiers, and the difference matters for a client:
- **Set = save** for crossover, sub, bass, balance/fade, volume offsets, and the active EQ **mode**:
  the command handler calls `G0()/H0()` → `commit()`. Reloads on boot automatically.
- **The graphic-EQ band curve is two-step.** Live `L(band,gain)` → `y0.h.s0(18,…)` updates the chip
  + RAM only (no SharedPreferences write). The durable write is the **save-custom** step
  `K0()`/`saveCustomEq` (the `cmd 72–73` family) → `i0.r(Q(slot).ordinal(), curve)` + flush. The
  first live edit auto-enters custom mode (`s0(72,1)`); the curve persists on save.

**For a non-root IPC client:** commands travel the same path as the stock EQ app, so changes
persist and reload on boot with no root. For an EQ *curve*, issue the save-custom command after
setting bands (exactly as the stock app does); every other setting needs no save step.
(For an LSPosed hook like `syubridge`: this is also the model to respect when deciding whether to
let `com.syu.ms` keep ownership of a value or to pin it — pinned raw-CRAM writes bypass this store
entirely, so they won't survive a reboot unless the hook re-applies them.)
