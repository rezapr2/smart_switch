# Handoff — relays/LEDs never respond to firmware

Date: 2026-12-22. All of this work is committed; the latest state is at the end of this file.

> **Update (later the same day): the output stage is NOT dead and the device is reachable.**
> The board came back online at `192.168.100.123` already running `c57904f9`. A
> composed sweep over all candidate pin-role combinations made the relay box **click**, proving
> the U8/U9 74HC595 chain, U10 ULN2003, coils and power rails all work, and that the three
> serial lines are on GPIOs from `{0,2,4,5,12,13,14,15,16}` but not in the sketch's
> `SER=13 / SRCLK=14 / RCLK=12` assignment. See "Update — pin mapping sweep" at the end of
> this file for the exact experiment, current device state and the plan to identify each pin.

## The bug

Web/app toggles change firmware state (`/command?action=get_status` reflects them) but the
physical outputs never move: relay coils do not click, the LEDs in the four touch pads do not
change. The user also reports the four touch pads do nothing.

## What is confirmed working

| Area | Evidence |
| --- | --- |
| Web control app (`web/`) | 10 tests pass (`npm --prefix web test --silent`), `npm --prefix web run build` succeeds |
| Firmware HTTP API | `set_on&value=1` and `set_off&value=all` return `true`; `get_status` then shows the new relay state; no crash/restart |
| Relay state machine | `nextRelayToSwitch()` in `include/logic.h` is correct (offs first, one relay per `RELAY_STEP_MS` = 60 ms) |
| `writeRelays()` | Same bit order/latch sequence as the original sketch; shifts all 64 bits MSB-first |
| Builds | `pio run -e standard -e black` both succeed |

So the software path from HTTP request → `relays[]` → `relaysShown[]` → shift-out is intact.
Nothing in the firmware's relay logic explains the symptom; the fault is between the ESP pins and
the relay coils.

## Hardware facts (user-confirmed)

* Board: green `GOLDLATLAS 28-12-2020 Rev 1.1`, 2-layer, ESP-12F, four round touch pads with dual
  LEDs, P1/P3 4-pin headers, 2× 1000 µF caps + inductor + 8-pin IC (switching regulator, not a 7805).
* **U8 = 74HC595, U9 = 74HC595, U10 = ULN2003-class driver.** Central 16-pin chip is the touch IC
  ("TS04").
* Two 595s chained = **16 shift outputs**, of which some feed the ULN2003 that sinks the relay coils.
  The ULN2003 also carries the freewheeling diodes, so relay coils must be driven through it.

### Important consequence: the device config is wrong for this board

The live device had `cmp = 4` → `relayCount = 32`, but the hardware can only shift out 16 bits.
Relays 17–32 in the UI map to no output at all. `cmp` should be `2` on this board unless a third
595 exists off-board.

### Touch input is not implemented, so "touch does nothing" proves little

`src/main.cpp` only reads one button on `SW_Pin = GPIO3` (`digitalRead(SW_Pin) == LOW`). The four
touch pads are handled by the touch IC, which the firmware never reads. Touch being dead is
therefore expected with this firmware and is **not** evidence that the output stage is dead. What
does matter: the pad LEDs are driven by the 595s, so if those never change, the 595 path is dead.

## Current pin mapping (unchanged from the imported sketch)

```cpp
const int SER_Pin   = BLACK_BOARD ? 0 : 13;  // standard (green) = GPIO13, black = GPIO0
const int RCLK_Pin  = 12;                    // latch
const int SRCLK_Pin = 14;                    // shift clock
const int LED_Pin   = 2;                     // active low
const int SW_Pin    = 3;                     // button to ground
```

`git show HEAD:src/main.cpp` has the identical mapping, so this is not a regression introduced
during the refactor — the board has presumably never driven its outputs from this firmware.

## Ranked hypotheses

1. **Wrong GPIOs.** The sketch's 13/12/14 may belong to a different GoldAtlas revision. Untested
   candidates: 0, 4, 5, 15, 16 (and 2 is used for the status LED).
2. **Output enable / clear not asserted.** 595 `OE` (pin 13) must be low, `SRCLR` (pin 10) high. If
   `OE` is wired to a GPIO the firmware leaves high, outputs stay high-Z.
3. **5V rail dead.** The buck converter (8-pin IC + inductor + 2× 1000 µF) feeds the ULN2003 and
   the relay coils; if it is dead the 595s may still shift but nothing clicks. Measure at ULN pin 9.
4. **Relay board not connected / coils unpowered** through P1/P3.
5. Config mismatch above (`cmp = 4` vs 16 outputs).

## Diagnostics already in the firmware (temporary, must be removed before release)

`GET /diag` (needs the `X-Access-Key` header):

| Request | Effect |
| --- | --- |
| `/diag?action=read` | JSON of `digitalRead` for pins 0,2,3,4,5,12,13,14,15,16 |
| `/diag?action=shift&data=13&latch=12&clock=14&bits=1010…&delay_us=1` | Bit-bangs an arbitrary pin triple, sets `diagHold` |
| `/diag?action=release` | Clears `diagHold` and rewrites the real relay state |

`diagHold` freezes normal output writes while set — always `release` after testing, otherwise the
relays appear stuck even though state changes.

## Blockers hit

* **Device offline.** PC is on `7kfb` (`192.168.100.89`); a full ARP + ping sweep of
  `192.168.100.0/24` finds only the router and this PC. Last known device address was
  `192.168.100.123`. `ZRHOME` (`192.168.1.69`) is the fallback network.
* **No Wi-Fi scanning.** `netsh wlan show networks` is refused: machine-level Location is `Deny`
  and the shell is not elevated, so the board's own AP cannot be discovered from here.
* **Serial upload fails.** `COM6` (CH340) does enumerate now, but
  `pio run -e standard -t upload --upload-port COM6` ends in esptool
  `Failed to connect to ESP8266: Timed out waiting for packet header`: the board has no working
  auto-reset/bootloader entry. The user flashes manually.
* **OTA impossible.** The private key matching `include/ota_key.h` is missing
  (`~/.smart_switch/ota_private.pem`, `SMART_SWITCH_SIGNING_KEY`).
* **Simulator suite** (`tests/run.sh`) needs a host C++ compiler that is not installed.

## Build state

| Env | Build ID | Notes |
| --- | --- | --- |
| `standard` | `c57904f9` | `.pio/build/standard/firmware.bin` read back from the live device; SHA-256 `c45d00d04200d2bc14d1f172540ce3322b75950ed542ef4be43129a92b3ece58`. This is what the device is running now. |
| `standard` (local rebuild) | rebuilt after adding `/diag?action=broadcast` | `.pio/build/standard/firmware.bin` was overwritten by `pio run -e standard` with the broadcast endpoint; **not flashed** (upload fails). Device still runs the `c57904f9` build above. |
| `black` | `4481b93a` | `.pio/build/black/firmware.bin` (stale, predates the broadcast edit) |

Config on the live device: `cmp = 4` → 32 relays, access password `0904517$`, up to 32 relays in
UI while the two 74HC595s only give 16 outputs.

## Next steps

> Superseded by the "Update — pin mapping sweep" section at the end, which has the current state
> and plan. Kept for the original reasoning.

1. Get the device back on `7kfb` (or any reachable network) and record its IP; confirm the running
   build via `GET /update`.
2. Flash `c57904f9` over USB (serial flashing needs the board plugged in; OTA is unavailable).
3. `/diag?action=read` with a pad pressed and released — compare levels to find which pins the touch
   IC drives, and which pins idle floating.
4. Sweep candidate triples with `/diag?action=shift` (all-ones bits, ~2 s per triple, log a
   timestamp per attempt) and have the user report the time a relay clicked. Prefer likely
   combinations first: data 13/clock 14/latch 12, then data 0, 4, 5, 15, 16.
5. If no triple works, a "broadcast" diagnostic is the next tool: hold every candidate pin high,
   pulse each candidate 16×, then repeat with all pins low. Because the data line is held at 1 (or
   0), any pin that is really `SRCLK` fills the register and any pin that is really `RCLK` latches
   it, so all outputs should flip regardless of the mapping. It has not been implemented yet.
6. If even that fails, it is electrical: measure 595 VCC/GND (pins 16/8), `OE` (13), `SRCLR` (10),
   ULN2003 COM (pin 9) and the 5 V rail at `C70`/`C71`; check the P1/P3 relay wiring.
7. After the fix: set `cmp = 2`, rebuild `standard` **and** `black`, re-run `npm --prefix web test`
   and `npm --prefix web run build`, add a regression test for the corrected pin mapping, remove the
   `/diag` endpoint, and return every saved Wi-Fi profile to automatic connection mode.

## Working-tree inventory (all uncommitted)

* Modified: `README.md`, `include/logic.h`, `platformio.ini`, `src/main.cpp`, `tests/run.sh`,
  `tests/sim/sim.cpp`, `tests/sim/include/Arduino.h`, `tests/test_device.py`, `tests/test_logic.cpp`,
  `web/src/App.jsx`, `web/src/styles.css`, `web/vite.config.js`, plus five Android files under
  `android/app/src/`.
* Deleted: `tests/sim/include/Wire.h`.
* New: `web/src/Controller.jsx`, `web/src/control.js`, `web/src/control.test.js`, `web/src/device.js`.
* Untracked and must be left alone: `artifacts/`, `board.jpg`, `board1.jpg`.

## Update — pin mapping sweep (later on 2026-12-22)

### Device is back and already on the latest build

* ARP shows `192.168.100.123` with Espressif MAC `ec:fa:bc:da:0a:3c` (`.89` is this PC).
* `GET /config` → `1`; `GET /update` → `{"board":"standard","build":"c57904f9","updating":false}`.
* `get_status`: 32 relays all `0`, `uptime` ~4000 s, `restart_reason: Power On`, heap ~35 KB.
* `GET /diag?action=read` baseline: `{"0":1,"2":1,"3":1,"4":1,"5":1,"12":1,"13":1,"14":1,"15":0,"16":0}`
  (note: `read` does not set pin modes, so most of these are just the internal pulls).
* The user had flashed `c57904f9` while the board was offline. Flashing still has to be manual:
  `pio run -e standard -t upload --upload-port COM6` fails with esptool
  `Failed to connect to ESP8266: Timed out waiting for packet header` (no auto-reset).
  Because of that the new `/diag?action=broadcast` endpoint added to `src/main.cpp` during this
  session is **not on the device** — it exists only in the local rebuild.

### The experiment that produced clicks

The existing `/diag?action=shift` endpoint was enough to emulate a broadcast without new firmware.
`shift(data=D&clock=C&latch=L&bits=…)` does: set D,C,L as outputs → drive L low → 64× (C low,
D=bit, C high) → L high → D high. So every pin it touches ends HIGH, and with `bits=111…1` the
data pin stays HIGH while the clock pulses and the latch rises at the end. Each call takes ~50 ms.

1. Phase 1: three all-ones calls `(data,clock,latch)` = `(0,2,4)`, `(5,12,13)`, `(14,15,16)` make
   all nine candidate pins outputs driven HIGH, so the real SER pin is held HIGH too.
2. Sweep: for data pin `D0 ∈ {2,13}`, for every ordered pair `(C, L)` from the nine pins with
   `C≠L`, `C,D0≠L`: call `shift(data=D0, clock=C, latch=L, bits='1'*64)`.
   When `C` is the real SRCLK and `L` is the real RCLK, 64 ones are shifted into the chain and
   latched → all 595 outputs go high → the ULN2003 turns the relay coils on.
   This does **not** depend on knowing the SER pin.
3. Cycles alternated that ON-sweep with the same sweep using `bits='0'*64`, 14 cycles between
   15:54 and 15:55, logging each phase to `%TEMP%\sweep.log`. It was stopped with
   `%TEMP%\sweep.stop`.

**The user heard relay clicks.** Conclusions:

* U8/U9 74HC595 chain, U10 ULN2003, coils and the 5 V rail all work.
* The three serial lines are on GPIOs in `{0,2,4,5,12,13,14,15,16}` — all ESP8266 usable pins.
* The sketch's mapping (`SER=13`, `SRCLK=14`, `RCLK=12`) is **not** the real one; that is why
  web/touch never moved anything. This is hypothesis 1 confirmed and hypotheses 2/3 ruled out
  for the relay path (pad LEDs still to be checked).
* `cmp = 4` (32 relays) remains wrong for 16 outputs; set it to 2 when fixing.

### Device state left behind by the sweep

* `diagHold = true` on the device → loop's `writeRelays()` is suppressed. Clear with
  `GET /diag?action=release` (the old release only clears `diagHold` and rewrites the relay
  state on the sketch pins; only the unflashed local build also restores pin modes).
* Pins `0,2,4,5,12,13,14,15,16` were left configured as outputs (a reboot resets modes).
* The 595 registers were last driven with ones latches, so the relays are most likely **latched
  ON**. Note 74HC595 has no guaranteed power-on reset; verify whether a power cycle clears them.
* A deterministic OFF needs SER+SRCLK+RCLK known (`shift(data=SER, clock=SRCLK, latch=RCLK,
  bits='0'*64)`).

### Plan to find each pin (timed listening rounds)

1. **Baseline OFF**: confirm the current relay state; power-cycle the panel and check the relays
   clear (if not, use the zero-latch trick above once pins are known).
2. **SRCLK**: from OFF, test one clock candidate per timed slot: for each `C`, run the ON-sweep
   over all `L` (~6 s of calls), then pause ~15 s. Only the real SRCLK slot clicks ON, and it
   stays latched ON afterwards. User replies the moment they hear it; the slot active at reply
   time names the pin.
3. **RCLK**: from ON with `C = SRCLK` known, test one latch candidate `L` per slot: for all `D0`
   call `shift(data=D0, clock=SRCLK, latch=L, bits='0'*64)`. For `L = RCLK` and `D0 = SER` zeros
   are shifted and latched → OFF click; only that slot clicks.
4. **SER**: re-latch ON with `(data=any, clock=SRCLK, latch=RCLK, bits='1'*64)`, then test one
   data candidate `D0` per slot with `shift(data=D0, clock=SRCLK, latch=RCLK, bits='0'*64)`;
   only `D0 = SER` turns the relays OFF.
5. Update `SER_Pin`/`RCLK_Pin`/`SRCLK_Pin` (and the `BLACK_BOARD` variant if it also changes),
   remove `/diag` + broadcast, set `cmp = 2` on the device, rebuild `standard` and `black`,
   flash, verify with web toggles and the pad LEDs, rerun web tests/build, restore all Wi-Fi
   profiles to auto, update README.

### Multimeter pin check (preferred by the user over timed listening)

The user proposed finding the pins with a multimeter and the PCB; agreed, it is faster and
gives the exact roles in one pass. Procedure handed to the user:

* Power the panel off and wait for the 5 V caps to discharge; use continuity (or the lowest
  ohm range) with everything unpowered.
* 74HC595 control pins: 14 = DS/SER (data), 11 = SHCP/SRCLK, 12 = STCP/RCLK, 9 = QH'
  (serial out to the next chip), 13 = OE, 10 = MR, 16 = VCC, 8 = GND.
* U8 (back, next to P1): pin-1 dimple is top-left in `board1.jpg`; pins 1..8 run down the
  left side and 16..9 down the right side. So pin 14 = right side 3rd from top, pin 11 =
  right side 6th from top, pin 12 = right side 5th from top, pin 16 = top-right, pin 8 =
  bottom-left, pin 9 = bottom-right.
* U9 (front, left of U10): pin-1 dimple is bottom-right in `board.jpg` (rotated 180° vs U8);
  pins 1..8 run bottom-to-top on the right side, pins 9..16 run top-to-bottom on the left
  side. So pin 14 = left side 6th from top, pin 11 = left side 3rd from top, pin 12 = left
  side 4th from top, pin 9 = top-left, pin 16 = bottom-left, pin 8 = top-right.
* ESP-12F on the back (`board1.jpg`, antenna up): left side top-to-bottom = 1 RST, 2 ADC,
  3 EN, 4 GPIO16, 5 GPIO14, 6 GPIO12, 7 GPIO13, 8 VCC; right side top-to-bottom = 22
  TXD/GPIO1, 21 RXD/GPIO3, 20 GPIO5, 19 GPIO4, 18 GPIO0, 17 GPIO2, 16 GPIO15, 15 GND.
  Candidate pads are left #4..#7 (GPIO16, 14, 12, 13) and right #3..#7 (GPIO5, 4, 0, 2, 15).
* Verify orientation first with beeps: 595 pin 8 ↔ GND, 595 pin 16 ↔ 3.3 V (ESP pad 8 VCC).
* Find which ESP pad beeps to U8/U9 pin 14 (data), pin 11 (shift clock), pin 12 (latch);
  also check U8 pin 9 ↔ U9 pin 14 and whether U8/U9 pins 11 and 12 are tied together
  (cascade with shared clocks). Use ohms if a series resistor stops the continuity beep.
* Awaiting the three GPIO numbers from the user, then update `src/main.cpp` pins, rebuild
  `standard`/`black`, and record the result here.

### Multimeter result and pin fix (16:45–16:55)

User measured continuity from the 74HC595 pins to the ESP-12F pads:

| 74HC595 signal | Chip pin | ESP8266 GPIO |
|---|---|---|
| Serial data (DS/SER) | U9 pin 14 | **GPIO16** |
| Shift clock (SHCP/SRCLK) | U9 pin 11 | **GPIO13** |
| Latch (STCP/RCLK) | U9 pin 12 | **GPIO14** |

Also reported: U8 pin 11 ↔ U9 pin 11 does not beep, U8 pin 12 ↔ U9 pin 12 does not
beep, and U8 pin 9 ↔ U9 pin 14 does not beep. So U8 is not simply on the same copper as
U9's clock/latch, and the cascade was not detected in the direction tested. Possibilities:
U8's clock/latch reach the same GPIOs through separate series resistors (continuity
threshold too low), or U8 (pad LEDs) has its own lines; if cascaded the untested direction
is U9 pin 9 → U8 pin 14. To be settled when checking the pad LEDs; the relay stage only
needs U9's three pins.

`src/main.cpp` is updated to:

```cpp
const int SER_Pin = BLACK_BOARD ? 0 : 16;  // 74HC595 pin 14: serial data
const int RCLK_Pin = 14;                   // 74HC595 pin 12: latch
const int SRCLK_Pin = 13;                  // 74HC595 pin 11: shift clock
```

Built both environments (with the temporary `/diag` endpoint still present):

| Env | Build ID | SHA-256 | Notes |
|---|---|---|---|
| `standard` | `44e75a75` | `2f011e47b02067d1dc447160483ed283f5507f3eecf7f9084490281d04526a3e` | **not yet flashed**; device still runs `c57904f9` |
| `black` | `92257a1c` | `6ef0a0b4721a6e170b2addf277dd4e89f2863538e77722082f452b6da9132aee` | black keeps SER=0, gets the new RCLK/SRCLK 14/13 |

Live verification on the old `c57904f9` firmware through the temporary `/diag?action=shift`
endpoint (data=16, clock=13, latch=14) was run at 16:51:33–16:51:48: zeros → ones → zeros →
ones → zeros, 3 s apart (`%TEMP%\pin_test.log`). Awaiting user confirmation of relay clicks
(especially at 16:51:36/39/42/45). If clicks match, the mapping is confirmed before flashing.

After flashing `44e75a75`, the remaining work is: verify web toggles move relays and pad LEDs,
figure out U8/LED chain and actual relay count (`cmp`: current device config is 4 = 32 relays,
default is 1 = 8 relays; hardware has two 16-bit 595s, only U9 drives relays via U10), remove
`/diag` + broadcast, rerun web tests/build, update README, restore all Wi-Fi profiles to auto.

### Cascade and relay count (17:00)

* User confirmed **U9 pin 9 (QH') ↔ U8 pin 14 (DS) beeps** → the two 595s are cascaded:
  `ESP GPIO16 → U9 pin 14`, `U9 pin 9 → U8 pin 14`, shared clocks/latch on GPIO13/14
  (U8's pin 11/12 probably reach them through series resistors, hence no direct pin-to-pin
  beep). 16-bit chain: bits 1–8 remain in U9, bits 9–16 remain in U8.
* **The box has 4 relays.** U9 drives the relay stage through U10 (ULN2003-class, 16-pin,
  7 channels); only 4 outputs are used. U8 (8 outputs) is most likely the 8 touch-pad LEDs
  (2 per pad), to be confirmed by toggling bits 9–16 after flashing. The firmware's model is
  modules of 8 relays (`RELAYS_PER_MODULE = 8`), so the right saved value is `cmp = 1`
  (8 UI rows; 4 physical relays). Current saved `cmp = 4` (32 rows) is wrong for this box.
* To change `cmp` without the setup wizard, a temporary authenticated
  `/diag?action=setcmp&value=1` action was added to `handleDiag()`: it copies the in-RAM
  config to `configToSave`, sets `cmp`, and lets `saveConfigIfRequested()` save and restart.
  It will be removed together with the rest of `/diag` once settings are verified.
* Rebuilt:
  - `standard` build **`609b251d`**, SHA-256
    `4e88f7fa669372c60962208db2c9dae10f69516078adda178595a99926211ba6`, `.pio/build/standard/firmware.bin`
    — supersedes `44e75a75`, **awaiting manual USB flash**.
  - `black` build `f52b3e0c`, SHA-256
    `7c087be18a15ecc7423ce8c687a8b35b96bdd503369912312b5abea2b779b950`.
* After flash: verify `/update` shows `609b251d`; call
  `GET /diag?action=setcmp&value=1` with `X-Access-Key` (device saves and restarts); then
  use `/diag?action=shift&data=16&clock=13&latch=14` one-hot patterns to map bits 1–8 to
  the four relay toggles and bits 9–16 to the pad LEDs before removing `/diag`.

### Relays and pad LEDs mapped, 4-relay/8-LED build (17:30–17:55)

The user flashed `609b251d`: relays respond. Mapped the 16 outputs on the live device through
the normal API (app switch *k* = chain output *k−1*, `cmp` was still 4), with the user watching:

| Outputs (chain order) | Drives |
|---|---|
| 0 (U9 Q0) | nothing |
| 7 (U9 Q7) | relay 1 (ULN IN1+IN2) |
| 5, 6 (U9 Q5, Q6) | relay 2 (ULN IN3, IN4) |
| 3, 4 (U9 Q3, Q4) | relay 3 (ULN IN5, IN6) |
| 1, 2 (U9 Q1, Q2) | relay 4 (ULN IN7) |
| 8, 10, 12, 14 (U8) | white LED of pads 1–4 (pads counted left to right / top to bottom) |
| 9, 11, 13, 15 (U8) | blue LED of pads 1–4 |

LEDs are active high. The user wants **white = relay off, blue = relay on**. The relay rows were
traced on the PCB by the user (after the first guess, relays = outputs 4–7, was flashed as
`7e93b47b`), then confirmed with `/diag?action=shift`: driving each relay's outputs with its pad
blue clicked the traced relay, all four. All outputs of a relay are switched together (they may share
a ULN input, so driving them differently would make them fight). An earlier answer that outputs 0–3
never clicked was wrong.

Code: `TOUCH_PANEL=1` (set by `[env:standard]` in `platformio.ini`, so also `ota`) makes the
relay count a fixed 4 (`cmp` ignored) and `writeRelays()` shift `panelOutputs()` instead of the
relay array; the LEDs follow `relaysShown`. Black builds and the simulator keep 8-relay modules.
`/diag?action=release` no longer turns GPIO16 (now SER) into an input. Tests added
(`testPanelOutputs`, `TouchPanelTest` against a second simulator built by `run.sh`) but **not run**:
no host compiler here; `test_logic.cpp` only syntax-checked with the xtensa g++.

| Env | Build ID | SHA-256 |
|---|---|---|
| `standard` | `7e93b47b` | `3c9c8caeb2d95b9624cc87948685bfc9d55f5d360361015d92cab87ac71c97ce` — flashed; relays on outputs 4–7, **wrong** |
| `standard` | `f798a0c6` | `ce1ef6c8fb1113d72d2397259a101d2cf3631a63f18b6fd2e0d13a53e2fd6d2b` — traced relay outputs; **flashed and verified** (user: relay *k* clicks and pad *k* turns blue, others white) |
| `black` | `e6704da9` | `0623fcd9e160cdada05e5c9ad7bc16330ac43f01a1d0fd0c24c4688c0115fd8b` |

Open: black pins are 0/14/13 since this session's pin change, unverified (the original sketch
had 0/12/14); touch pads still not read (TS04 outputs → probably among GPIO 0/4/5/12/15, find
with `/diag?action=read` while touching); setup page still asks for relay modules; remove
`/diag` once touch is done.

### Touch pads (21:04–21:30)

Found with `/diag?action=read` polled ~13×/s while the user touched pads, then confirmed live
(a pad lit blue while its pin was active):

| Pad | TS04 (traced by the user) | ESP pin | Seen |
|---|---|---|---|
| 1 | CS1 (pin 4) → OUT1 | GPIO5 | yes: low while touched (momentary, ~0.2–0.7 s per touch) |
| 2 | CS4 (pin 9) → OUT4 | GPIO2 | could not be: GPIO2 was driven high as the status LED |
| 3 | CS2 (pin 5) → OUT2 | GPIO4 | yes |
| 4 | CS3 (pin 6) → OUT3 | GPIO0 | **never**: GPIO0 stayed high in 4 tests, last one 645 reads while pad 4 was held |

The user's list paired pads with OUT pins row by row (pad 1 → OUT4 → GPIO2 …); read as
CS*n* → OUT*n* inside the chip it matches the two pads measured, so that reading is used. Pad 4 is
a hardware question: measure TS04 OUT3 and GPIO0 while holding pad 4 (OUT3 stays high → chip
does not sense pad 4; OUT3 low but GPIO0 high → the link to GPIO0 is open).

Code: `TouchPad` (`logic.h`, debounced, one toggle per touch, ignores a pad touched or stuck at
start until released); `TOUCH_PINS = {5, 2, 4, 0}` and `checkTouchPads()` in `main.cpp`
(standard build only). The panel has no status LED (`HAS_STATUS_LED = false`): GPIO2 is an input,
so the boot blink and the fast "erase armed" blink are gone there. `/diag?action=read` now also reports GPIO1, 9, 10 and `"a0"`
(`analogRead`); with `tx=1` it first makes GPIO1 an input (no log output until restart).
Simulator: stubs gained `INPUT`, `A0`/`analogRead`, `String !=`/`[]` (the `/diag` code had broken
its compile); `pinMode(INPUT_PULLUP)` sets a pin high; `/__sim?pin=N&level=0|1` sets an input.
`main.cpp` against the sim headers passes `xtensa g++ -fsyntax-only` in both variants; the
suite itself still not run (no host compiler).

| Env | Build ID | SHA-256 |
|---|---|---|
| `standard` | `0d592e14` | `e569b17c1cf35b3fb2b2ab4c27db859e04aa72950ffce30e658ddc564dbffcd5` — pads 1 & 3 only; superseded, never flashed |
| `standard` | `f3844ae4` | `205779562058608ed7fba313c9773e508468c0463f14c01eb3853e54bdb9e00c` — all 4 pads, no status LED; **flashed**: user reports pads 1–3 switch their relay and LED, pad 4 not (as expected) |
| `black` | `e9215d5d` | `b2a88ef7bfe5269f48b83ede2cb51cd93395b41e9b792ab0d26390286d7de7d5` |

Committed and pushed as `1948e78`.

### `/diag` removed

The temporary `/diag` endpoint (read, broadcast, release, setcmp, shift) and its `diagHold` are
gone, with the simulator's `analogRead`/`A0` stubs that only it used. Without it, pad 4 can still
be checked from outside: a touch that reaches GPIO0 switches relay 4 (`get_status`).

| Env | Build ID | SHA-256 |
|---|---|---|
| `standard` | `12585771` | `656719d69a4df2a13ca85c5948d19a6217a9a7e0d4c05ce7ac5368f13806cbc9` — **awaiting manual USB flash**; the device still runs `f3844ae4` with `/diag` |
| `black` | `08668d7e` | `8bdcba6e9c53fc619414d38ee4108d860cea70981d92b5fc8a881bc8cfab2d17` |

Next: pad 4 waits on the hardware check above (no firmware change needed once GPIO0 goes low on
touch). Then: drop the module question from the setup page for the panel, verify black-board pins.

### Setup page and Wi-Fi updates

* **Setup page:** `get_status` has `"modules"` (false on the touch panel); the wizard asks for
  the module count only when it is not false (`hasModules()` in `web/src/api.js`, tested in
  `api.test.js`; web tests 11/11 pass).
* **Wi-Fi updates were broken three ways**, all fixed or worked around:
  1. The private key for the committed `include/ota_key.h` was lost (searched the disks and
     git history). A new pair was made with `ota.py keygen`: private key at
     `C:\Users\rezap\.smart_switch\ota_private.pem` (back it up), new public key in
     `include/ota_key.h`. Devices built with the old key take updates by cable only.
  2. `ota.py` ran `openssl` by name: from PowerShell Python cannot start it, and the PATH has
     `D:\ServBay\bin\openssl.cmd`, a ServBay script that is not OpenSSL and waits for a key
     press. `find_openssl()` now takes a real `openssl.exe`, else Git for Windows' copy.
  3. Git's native `openssl.exe` writes CRLF, so the "firmware built for another key" check
     failed from Git Bash; `keygen` also wrote the header with CRLF. Both normalised to LF.
* Checked: both builds embed the new key and their signatures verify; `pio run -e ota -t upload`
  from PowerShell uploaded fully to the panel, which refused it only for its old key
  ("Signature verification failed") and kept running `f3844ae4`.

| Env | Build ID | SHA-256 |
|---|---|---|
| `standard` | `a3096a63` | `f49d99811e8a6b131129f3d2bafb379d880c8d7f236e2dd30a33f25f8d86a50a` — new key, no `/diag`, setup page change; **needs one last USB flash, then a power cycle** |
| `black` | `605353c4` | `8029801e647178d98d8eacaa06864820f535a4ef7eecaf26f02844d2e6a91914` |

After that flash, test a real Wi-Fi update by re-sending the same image (the CLI skips an
identical build, so call `ota.sign` + `Device.request` directly), then use
`pio run -e ota -t upload --upload-port 192.168.100.123` for every later change.

**Verified after the USB flash:** the panel runs `a3096a63` (no `/diag`, `"modules": false`).
Re-sending that image over Wi-Fi with the new key was accepted (202), installed, and the panel
came back after ~15 s ("Software/System restart", no crashes). Wi-Fi updates work from here on.

### Finding a controller again by chip ID

With several controllers, a router restart can give them new addresses, or swap two of them.
Now the firmware reports `chip_id` in `get_status` and an `X-Chip-Id` header on `/config`,
which needs no password. It refuses with `412` any request whose `X-Chip-Id` names another
chip, before checking the password. The app saves each controller's chip ID on first contact
and sends it with every request. When a controller is unreachable, or another one answers at
its address, the app searches the phone's /24 for it by chip ID and saves the new address.
It only searches when the controller's last address is on that /24, never on other networks.
Searches repeat after 30 s, doubling to 5 min.

Checked: app unit tests 29/29 (new: `onlyTheControllerMeantActs`, `findsControllersByChipId`,
`searchesOnlyTheNetworkControllersWereOn`, `HomeTest`), lint, `assembleDebug`; `pio run -e
standard -e black`; `main.cpp` against the sim headers with `xtensa g++ -fsyntax-only` in both
variants. The new simulator test `test_chip_id_tells_devices_apart` is written but **not run**
(no host compiler, as before).

| Env | Build ID | SHA-256 |
|---|---|---|
| `standard` | `64a99974` | `71744b7fd5edd07932e06126981aa31512e021f41be89be02579be14d130f881` — **flashed** over Wi-Fi |
| `black` | `91c28daf` | `b16ed3633a5bf61301281b7fad5c94a09ff26ff2e001d9de90a10374e7912703` |

**Verified on the panel** (`192.168.100.123`, updated over Wi-Fi by the user): `/config`
replies `1` with `X-Chip-Id: 14289468`. `get_status` naming chip `99999999` gets `412` without
a password; naming `14289468`, or no chip, gets `401` (no password was sent). The app has not
yet been tried against it.
