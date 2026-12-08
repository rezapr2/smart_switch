# Smart Switch

Firmware for the Gold Atlas smart home controller: an ESP8266 that switches up to
64 relays through 74HC595 shift registers, by command or on a schedule.

| Path | Contents |
|---|---|
| `smart_home/` | Firmware. `logic.h` holds the parts that do not depend on hardware |
| `smart_home/data/dist/` | Setup page served by the device (Persian, no build step) |
| `scripts/` | Install the toolchain, build |
| `tests/` | Tests that run the firmware on a computer, against simulated hardware |

## Build and flash

Needs [arduino-cli](https://arduino.github.io/arduino-cli/) and, for the setup page, [esptool](https://github.com/espressif/esptool).

```sh
scripts/setup.sh           # once: installs the tested core and library versions
scripts/build.sh           # or: scripts/build.sh --black
arduino-cli upload -b esp8266:esp8266:nodemcuv2:eesz=4M2M -p PORT --input-dir build smart_home
esptool.py --port PORT write_flash 0x200000 build/spiffs.bin
```

- **Black boards** use a different data pin: build with `--black`.
- The default is a 4 MB board with a 2 MB file system. For another board, set `FQBN`
  when building, and use the address that `build.sh` prints.
- **Flashing `spiffs.bin` erases the device's settings and schedules.** The firmware
  on its own keeps them.

## Set up a device

1. Connect to the open Wi-Fi network `GoldAtlas_…` and open <http://192.168.2.1>.
2. Choose the device's own Wi-Fi name and password, the home Wi-Fi (optional), the
   total number of relay modules, and an access password.

**Button:** a short press restarts the device. Holding it for 10 seconds and letting
go erases all settings and schedules.

## API

Send the access password with every request, as an `X-Access-Key` header or a `key`
parameter. Without it the reply is `401`. Devices set up without an access password,
or with older firmware, need none.

Parameters go in the query string or a form body. Commands reply `true`; errors reply
with a 4xx or 5xx status. `503` means busy: try again.

### `/command`

| `action` | Parameters | Result |
|---|---|---|
| `set_on`, `set_off` | `value`: relay number from 1, or `all` | Switches relays |
| `get_status` | | JSON: relay states, clock, Wi-Fi, free memory |
| `get_device_time` | `type`: `unix` or `date` | Time, or `year/month/day-hour:minute` |
| `set_datetime` | `year` `month` `day` `hour` `minute` `second` | Sets the clock |

Relay 8 switches itself off 5 minutes after being switched on in any way.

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

An `id` is a position in the list, so it changes when an earlier schedule is deleted or
a one-time schedule runs. Fetch the list again before using one.

### Other

| Path | Result |
|---|---|
| `/config` | `1` if the device has been set up, otherwise `0` |
| `/heap` | Free memory in bytes |
| `POST /configsave` | Saves the setup page. Once set up, needs the access password |

## Tests

```sh
tests/run.sh
```

## Limitations

- Traffic is unencrypted HTTP: do not expose the device to the internet.
- There is no remote access.
- Relays are off after a restart.
