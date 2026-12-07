# FYT CANbus Interception & Raw Frame Control (`com.syu.ms`)

Decoded from `decompiled/com.syu.ms/` (`z/k.java`, `z/i.java`, `k0/st.java`, `k0/mt.java`, `k0/ec.java`) and verified against live `/proc/<pid>/fd` on the rooted WK2 FYT UIS7870SC (`2026-12-04`).

## 1. Transport Layer

- **Serial device:** `com.syu.ms` opens **`/dev/ttyS2`** for MCU + CANbox communication.
- **Frame format (`z.k.b`):**
  ```
  0x88  0x55  <len_hi>  <len_lo>  <payload[0..len-1]>  <xor_checksum>
  ```
  where `xor_checksum = len_hi ^ len_lo ^ payload[0] ^ ... ^ payload[len-1]`.
- **CANbox passthrough command:** `0xE3` (`227`). Outbound CANbox frames are sent via `z.k.s(227, ...)`.

## 2. Key Hook Points Inside `com.syu.ms`

| Target | Role | What Hooking It Gives You |
|---|---|---|
| `k0.ec.U2(byte[] data, int start, int length)` | WK2 (base 374 / PA family) incoming CANbox frame parser | Sniff every raw CANbox frame in real time; drop or rewrite frames before `com.syu.ms` acts on them (suppress stock HVAC popups, remap SWC keys, filter amp/door/climate events). |
| `z.i.b(byte[] data)` | Raw MCU serial RX parser (`/dev/ttyS2`) | Intercept raw `0x88 0x55 ...` MCU + CANbox packets regardless of active CANbox handler. |
| `z.k.s(int... bytes)` | MCU serial TX (`227, ...` for CANbox) | Call directly from inside `com.syu.ms` to inject arbitrary raw CANbox frames with `com.syu.ms` handling framing, XOR checksum, and `/dev/ttyS2` locking. |
| `k0.st.N2(int cmd, int[] ints, float[] floats, String[] strs)` | Module 7 (`CANBUS`) Binder IPC command handler | Intercept/extend commands sent by `com.syu.canbus`, `com.syu.air`, or `wk2-climate`. |

## 3. Live-Verified Setup (Vector + `SyuBridge`, 2026-12-04)

- **Framework:** Magisk v31.1 (Zygisk enabled) + **Vector v2.2** (`id=zygisk_vector`, JingMatrix's LSPosed fork), managed headlessly via `/data/adb/modules/zygisk_vector/cli`.
- **Module:** [`syubridge/`](syubridge/) (`com.chrisuthe.syubridge`), built via `./syubridge/build.sh`, enabled and scoped to `com.syu.ms/0`:
  ```bash
  adb -s <head-unit-ip>:5555 install -r syubridge/syubridge.apk
  adb -s <head-unit-ip>:5555 shell "su -c '/data/adb/modules/zygisk_vector/cli modules enable com.chrisuthe.syubridge && /data/adb/modules/zygisk_vector/cli scope set com.chrisuthe.syubridge com.syu.ms/0 && killall com.syu.ms'"
  ```
- **Loopback Bridge (`127.0.0.1:7870` inside `com.syu.ms`):**
  - `echo ping | nc 127.0.0.1 7870` → `PONG syubridge active sendMethod=true`
  - `echo rx | nc 127.0.0.1 7870` → dumps recent `MCU_RX[...]` (`z.i.b`) and `CAN_RX[...]` (`k0.ec.U2`) frames
  - `echo 'tx 227 144 4 48 0 0 0' | nc 127.0.0.1 7870` → invokes `z.k.s(227, 144, 4, 48, 0, 0, 0)` (harmless CANbox version status query)
- **Live WK2 Frames Verified:**
  ```text
  MCU_RX[88 55 00 0E E9 2E 5A 09 01 40 00 00 B3 40 04 80 01 E3 4E]
  CAN_RX[5A 09 01 40 00 00 B3 40 04 80 01]
  CAN_RX[60 10 00 00 00 00 00 01 00 00 00 00 00 00 00 00 00 00]
  CAN_RX[4D 04 FF EF 00 00]
  ```

## 4. Next Planned Extensions (Unified `SyuBridge`)

1. **CANbus:** Add frame filter/suppress/rewrite rules in `k0.ec.U2` and a streaming endpoint for `wk2-climate`.
2. **AK7738 DSP (see [`AK7738_DSP.md`](AK7738_DSP.md)):** Hook `module.sound.C7738NOR7870` (`I1`, `m2`, `q2`, `b2`, `R1`) to prevent `com.syu.ms` from overwriting custom EQ/crossover/delay/trim registers, and expose REW biquad / OFREG delay / Q3.21 trim writes over `/dev/i2c-4` (`0x1C`).
