#!/bin/bash
# Installs the exact ESP8266 core and library versions this project is tested with.
# Needs arduino-cli: https://arduino.github.io/arduino-cli/
set -euo pipefail
CLI="${ARDUINO_CLI:-arduino-cli}"
URL=https://arduino.esp8266.com/stable/package_esp8266com_index.json

"$CLI" core update-index --additional-urls "$URL"
"$CLI" core install esp8266:esp8266@3.1.2 --additional-urls "$URL"
"$CLI" lib update-index
"$CLI" lib install --no-deps \
  "ArduinoJson@7.4.3" \
  "EDB@1.0.7" \
  "ESP Async TCP@2.0.0" \
  "ESP Async WebServer@3.12.1" \
  "Sodaq_DS3231@1.2.2"
