#!/bin/bash
# Builds and runs all tests. Needs a C++ compiler, Python 3 and the Arduino
# libraries installed by scripts/setup.sh.
set -euo pipefail
cd "$(dirname "$0")"
LIBS="${ARDUINO_LIBS:-$(${ARDUINO_CLI:-arduino-cli} config get directories.user)/libraries}"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
CXX="${CXX:-c++}"
FLAGS=(-std=c++17 -g -O1 -fsanitize=address,undefined -fno-sanitize-recover=all)

"$CXX" "${FLAGS[@]}" -Wall -Wextra test_logic.cpp -o "$OUT/logic"
"$OUT/logic"

"$CXX" "${FLAGS[@]}" -Wno-format-security -DARDUINOJSON_ENABLE_ARDUINO_STRING=1 -Isim/include \
  -I"$LIBS/EDB" -I"$LIBS/Sodaq_DS3231/src" -I"$LIBS/ArduinoJson/src" \
  sim/sim.cpp "$LIBS/EDB/EDB.cpp" "$LIBS/Sodaq_DS3231/src/Sodaq_DS3231.cpp" -o "$OUT/sim"
python3 test_device.py "$OUT/sim" "$@"
