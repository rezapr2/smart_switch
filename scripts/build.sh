#!/bin/bash
# Builds build/smart_home.ino.bin (firmware) and build/spiffs.bin (setup page).
#   scripts/build.sh            normal boards
#   scripts/build.sh --black    black boards
set -euo pipefail
cd "$(dirname "$0")/.."
CLI="${ARDUINO_CLI:-arduino-cli}"
FQBN="${FQBN:-esp8266:esp8266:nodemcuv2:eesz=4M2M}"
BLACK=0
if [ "${1:-}" = --black ]; then BLACK=1; fi

"$CLI" compile -b "$FQBN" --output-dir build \
  --build-property "compiler.cpp.extra_flags=-DBLACK_BOARD=$BLACK" smart_home

PROPERTIES="$("$CLI" compile -b "$FQBN" --show-properties=expanded smart_home)"
property() { sed -n "s/^$1=//p" <<<"$PROPERTIES" | head -1; }
START=$(property build.spiffs_start)
END=$(property build.spiffs_end)
find smart_home/data -name .DS_Store -delete
"$(property runtime.tools.mkspiffs.path)/mkspiffs" -c smart_home/data \
  -p "$(property build.spiffs_pagesize)" -b "$(property build.spiffs_blocksize)" \
  -s $((END - START)) build/spiffs.bin
echo "Flash build/smart_home.ino.bin at 0x0 and build/spiffs.bin at $START"
