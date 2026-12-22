#!/bin/bash
# Builds and runs all tests: needs PlatformIO, Node.js, Python 3, OpenSSL and
# a C++ compiler.
#   tests/run.sh               run the tests
#   tests/run.sh serve [port]  run a simulated device, on port 8080 by default
set -euo pipefail
cd "$(dirname "$0")/.."
PIO="$(command -v pio || echo "$HOME/.platformio/penv/bin/pio")"
CXX="${CXX:-c++}"
FLAGS=(-std=c++17 -g -O1 -fsanitize=address,undefined -fno-sanitize-recover=all)
LIBS=.pio/libdeps/standard
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT

"$PIO" pkg install -s -e standard
[ -d web/node_modules ] || npm --prefix web ci
npm --prefix web run -s build -- --logLevel warn

# The simulated device accepts updates signed with this key instead of the real one.
export SMART_SWITCH_SIGNING_KEY="$OUT/key/ota_private.pem"
mkdir "$OUT/include"
SMART_SWITCH_KEY_HEADER="$OUT/include/ota_key.h" python3 scripts/ota.py keygen > /dev/null

build_sim() {  # the simulated device; the arguments go to the compiler
  "$CXX" "${FLAGS[@]}" -Wno-format-security -DARDUINOJSON_ENABLE_ARDUINO_STRING=1 -I"$OUT/include" -Itests/sim/include -Iinclude -Iweb/dist \
    -I"$LIBS/EDB" -I"$LIBS/ArduinoJson/src" \
    tests/sim/sim.cpp "$LIBS/EDB/EDB.cpp" "$@"
}
build_sim -o "$OUT/sim"  # relay modules, as on black boards

if [ "${1:-}" = serve ]; then
  echo "Simulated device at http://127.0.0.1:${2:-8080} (Ctrl-C to stop)"
  mkdir "$OUT/flash"
  SIM_DIR="$OUT/flash" SIM_PORT="${2:-8080}" "$OUT/sim"
  exit
fi

build_sim -DTOUCH_PANEL=1 -o "$OUT/sim_panel"  # as the standard build

npm --prefix web test --silent
"$CXX" "${FLAGS[@]}" -Wall -Wextra tests/test_logic.cpp -o "$OUT/logic"
"$OUT/logic"
SIM_PANEL="$OUT/sim_panel" python3 tests/test_device.py "$OUT/sim" "$@"
