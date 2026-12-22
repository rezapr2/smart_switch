# Smart Switch

Firmware for the Gold Atlas smart home controller: an ESP8266 that switches relays
through 74HC595 shift registers, by command or on a schedule. The standard build is
for the touch panel: 4 relays, and 4 touch pads that glow white while their relay is
off and blue while it is on. Black boards take up to 64 relays, in modules of 8.

| Path | Contents |
|---|---|
| `src/`, `include/` | Firmware, a [PlatformIO](https://platformio.org) project |
| `web/` | Setup and control page served by the device: a React app, in Persian |
| `scripts/` | Used by PlatformIO: building the setup page, updating over Wi-Fi |
| `tests/` | Tests that run the firmware on a computer, against simulated hardware |
| `android/` | Android app to control the switches: see [Android app](#android-app) |

## Build and flash

Needs PlatformIO (the VS Code extension or the command line) and
[Node.js](https://nodejs.org) 20.19+, 22.12+ or newer.

```sh
pio run -t upload      # by cable; keeps the device's settings and schedules
pio device monitor
```

- **The touch panel** (green, Rev 1.1) is the default, `-e standard`. Its first shift
  register drives the relays, mostly with two outputs each; the second a white and a blue
  LED for each pad (`panelOutputs` in `include/logic.h`). Touching a pad switches its relay
  over; the touch chip's outputs are `TOUCH_PINS` in `src/main.cpp`.
- **Black boards** use a different data pin and relay modules: add `-e black`.
- `platformio.ini` assumes a 4 MB NodeMCU-style board. Change `board` and
  `board_build.ldscript` for another.
- The setup page is part of the firmware. Schedules saved by older firmware are converted.

## Update over Wi-Fi

```sh
pio run -e ota -t upload --upload-port ADDRESS          # black boards: -e ota_black
```

`ADDRESS` is the device's IP address: `192.168.2.1` on its own Wi-Fi, or the one your
router gave it (`ip` in `get_status`). It asks for the device's access password, unless
`SMART_SWITCH_KEY` is set to it. The device restarts; its relays stay as they are.

Before the first time, on each device:

1. Update it by cable, then switch it off and on. Until then it refuses updates
   ("Invalid bootstrapping state").
2. Make sure it was set up with an access password. Without one, updates are off.

**Try new firmware on one device first.** A device checks that an update is intact and
meant for it, but cannot undo one that does not work: that takes a cable.

### Signing key

Devices only accept firmware signed with the private key that matches
`include/ota_key.h`. It is read from `~/.smart_switch/ota_private.pem`, or the file named
by `SMART_SWITCH_SIGNING_KEY`. Keep it secret, and **back it up: without it, devices can
only be updated by cable**. Signing needs `openssl`; on Windows the one that comes with Git
for Windows is used.

For your own copy of this project, create a key with `python3 scripts/ota.py keygen`.

## Change the web page

```sh
tests/run.sh serve                                     # a simulated device, in one terminal
cd web && DEVICE=http://127.0.0.1:8080 npm run dev     # the page, in another
```

Without `DEVICE`, the page uses a real device at `192.168.2.1`.

## Set up a device

1. Connect to the open Wi-Fi network `GoldAtlas_…` and open <http://192.168.2.1>.
2. Choose the device's own Wi-Fi name and password, the home Wi-Fi (optional;
   pick it from the list, or type the name of a hidden one), the total number of relay modules
   (not asked on the touch panel), and an access password.

**Button:**

- Restart: hold for 1 to 10 seconds.
- Erase all settings and schedules: hold for 10 seconds until the light blinks fast, let
  go, then within 10 seconds hold again for 2 seconds. The touch panel has no status light
  (its pin reads pad 2): hold for 10 to 30 seconds, then the same.

Shorter presses, and a button stuck for 30 seconds or more, do nothing.

## Control from a browser

After setup, open the device's address in a browser: <http://192.168.2.1> on its
own Wi-Fi, or the address your router gave it (`ip` in `get_status`). Enter the
access password, then switch individual relays or all of them and see their
state. The page also keeps the device's clock in step with the browser, so
schedules run; schedules themselves are managed from the Android app or the API.

## Restarts and faults

- **Relays** stay as they are when the device restarts, crashes or is updated. After a
  power cut, or three crashes within a minute of starting, they are off. They are switched
  one at a time, 60 ms apart.
- **Settings** are kept in two places, and repaired from the other if one is damaged.
  **Schedules** are rescued from a damaged file as far as possible. The device never
  erases its storage by itself; erasing with the button also repairs it.
- **Home Wi-Fi** that cannot be reached is tried less and less often, at least every
  5 minutes, as trying disturbs the device's own Wi-Fi.
- **The clock** is kept in the controller through restarts and updates, but not power cuts. It
  syncs from an internet time server (NTP) when the home Wi-Fi has internet, and the app
  also sets it from the phone. Schedules run only while the clock is valid.

`get_status` tells what has been going on:

| Field | Meaning |
|---|---|
| `uptime` | Seconds since the last restart |
| `restart_reason` | Cause of the last restart |
| `restarts`, `crashes` | How many since the last power cut |
| `last_crash` | Details, if there was one |
| `heap`, `heap_low` | Free memory in bytes, now and at its lowest |
| `storage_ok` | `false` if schedules cannot be read or saved |
| `time_valid` | `false` if the clock is not set (for example until it syncs after a power cut) |

## API

Send the access password with every request, as an `X-Access-Key` header or a `key`
parameter. Without it the reply is `401`. Devices set up without an access password,
or with older firmware, need none.

A request can also name the device it is meant for, by its chip ID in an `X-Chip-Id`
header. Any other device replies `412` and does nothing, even without the password. The app
sends it, so that a device which has taken over another's address is never switched by
mistake. The chip ID is `chip_id` in `get_status`, and the number in the setup Wi-Fi's
name `GoldAtlas_…`.

Parameters go in the query string or a form body. Commands reply `true`; errors reply
with a 4xx or 5xx status. `503` means busy: try again. Requests are limited to 4 KB.

### `/command`

| `action` | Parameters | Result |
|---|---|---|
| `set_on`, `set_off` | `value`: relay number from 1, or `all` | Switches relays |
| `get_status` | | JSON: relay states, clock, Wi-Fi, chip ID, free memory; `modules` is false where the number of relays is fixed (the touch panel) |
| `get_device_time` | `type`: `unix` or `date` | Time, or `year/month/day-hour:minute` |
| `set_datetime` | `year` `month` `day` `hour` `minute` `second`, optional `tz` | Sets the clock (local time) |

The device clock is local wall-clock time, reported as a Unix time as if it were UTC (see
`DeviceTime` in the app). `tz` is the offset from UTC in minutes east, from `-720` to `840`
(for example `210` for Iran, `-300` for New York). It is saved so NTP can turn UTC into local
time; NTP sync only works once a time zone is known.

On boards with relay modules, relay 8 switches itself off 5 minutes after being switched on in any way.

### `/db`: schedules

| `action` | Parameters | Result |
|---|---|---|
| `appendScenario` | `rt` `tp` `rp` `rl` | Adds a schedule |
| `updateOneRecord` | `id` `rt` `tp` `rp` `rl` | Replaces a schedule |
| `deleteOneRecord` | `id` | Deletes a schedule |
| `deleteAll` | | Deletes all schedules |
| `selectAll` | | JSON list of schedules |
| `selectRec` | `id` | One schedule as JSON |
| `countRecords`, `recordLimit` | | Number of schedules, and the maximum |

| Field | Meaning |
|---|---|
| `tp` | `1`: once, at a date and time. `2`: at a time of day |
| `rt` | For `tp=1`, Unix time. For `tp=2`, hour × 100 + minute: 07:05 is `705`, 00:15 is `15` |
| `rp` | For `tp=2`. `1`: every day. `0`: once |
| `rl` | One character per relay: `1` on, `0` off, anything else unchanged |

A schedule keeps its `id`. Once it is deleted, or a one-time schedule has run, a new
schedule may be given the same `id`.

### Other

| Path | Result |
|---|---|
| `/config` | `1` if the device has been set up, otherwise `0`. Needs no password; the `X-Chip-Id` header of the reply is the chip ID, for finding devices |
| `/networks` | Until the device is set up, JSON list of the Wi-Fi networks in reach. `202` while searching: ask again. `refresh=1` searches anew |
| `/heap` | Free memory in bytes |
| `GET /update` | JSON: board type, firmware build, and progress of an update |
| `POST /update` | Takes signed firmware as the request body: see `scripts/ota.py` |
| `POST /configsave` | Saves the setup page. Once set up, needs the access password |

## Android app

`android/` is an app for phones on the same Wi-Fi as the controllers. It switches relays, runs scenes, takes voice
commands, sets off-timers and schedules (kept by the controller), and sets the controller's clock (with its time
zone) automatically when the clock is not set or is off. Switch names, rooms and scenes are kept on the phone;
access passwords stay out of its backups.

The app knows each controller by its chip ID, from the first time it answers (with firmware that reports `chip_id`). When a
controller stops answering at its address, or another one answers there, the app searches the phone's Wi-Fi network
for it, as long as the phone is on the same network as the controller's last address. When it finds the controller,
it keeps the new address. It searches again after 30 seconds, then waits twice as long each time, up to 5 minutes,
until it finds the controller.

Needs Android Studio, or a JDK 17+ and the Android SDK:

```sh
cd android
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest lint
```

To try it in the emulator against a simulated device, run `tests/run.sh serve` and add a controller at `10.0.2.2:8080`.
Release builds are signed with `android/keystore.properties` if it exists (see `android/app/build.gradle.kts`).

## Tests

```sh
tests/run.sh
```

## Limitations

- Traffic, including the access password, is unencrypted HTTP: do not expose the device
  to the internet.
- There is no remote access, so updating needs to be on the same network.
