#!/bin/bash
# Builds and runs all tests: needs PlatformIO, Node.js, Python 3 and a C++ compiler.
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

"$CXX" "${FLAGS[@]}" -Wno-format-security -DARDUINOJSON_ENABLE_ARDUINO_STRING=1 -Itests/sim/include -Iinclude \
  -I"$LIBS/EDB" -I"$LIBS/Sodaq_DS3231/src" -I"$LIBS/ArduinoJson/src" \
  tests/sim/sim.cpp "$LIBS/EDB/EDB.cpp" "$LIBS/Sodaq_DS3231/src/Sodaq_DS3231.cpp" -o "$OUT/sim"

if [ "${1:-}" = serve ]; then
  echo "Simulated device at http://127.0.0.1:${2:-8080} (Ctrl-C to stop)"
  mkdir "$OUT/flash"
  SIM_DIR="$OUT/flash" SIM_PORT="${2:-8080}" SIM_WWW=data/dist "$OUT/sim"
  exit
fi

npm --prefix web test --silent
"$CXX" "${FLAGS[@]}" -Wall -Wextra tests/test_logic.cpp -o "$OUT/logic"
"$OUT/logic"
python3 tests/test_device.py "$OUT/sim" "$@"
