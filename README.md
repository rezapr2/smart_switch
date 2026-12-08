# Smart Switch

Firmware for the Gold Atlas smart home controller: an ESP8266 that switches up to
64 relays through 74HC595 shift registers, by command or on a schedule.

| Path | Contents |
|---|---|
| `src/`, `include/` | Firmware, a [PlatformIO](https://platformio.org) project |
| `web/` | Setup page served by the device: a React app, in Persian |
| `scripts/` | Builds the setup page as part of the PlatformIO build |
| `tests/` | Tests that run the firmware on a computer, against simulated hardware |

## Build and flash

Needs PlatformIO (the VS Code extension or the command line) and, for the setup page,
[Node.js](https://nodejs.org) 20.19+, 22.12+ or newer.

```sh
pio run -t upload      # firmware
pio run -t uploadfs    # setup page: builds web/ first
pio device monitor
```

- **Black boards** use a different data pin: add `-e black`.
- `platformio.ini` assumes a 4 MB NodeMCU-style board. Change `board` and
  `board_build.ldscript` for another.
- **`uploadfs` erases the device's settings and schedules.** `upload` keeps them, and
  converts schedules saved by older firmware.

## Change the setup page

```sh
tests/run.sh serve                                     # a simulated device, in one terminal
cd web && DEVICE=http://127.0.0.1:8080 npm run dev     # the page, in another
```

Without `DEVICE`, the page uses a real device at `192.168.2.1`.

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

A schedule keeps its `id`. Once it is deleted, or a one-time schedule has run, a new
schedule may be given the same `id`.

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
