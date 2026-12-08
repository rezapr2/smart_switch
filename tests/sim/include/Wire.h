// I2C bus with a DS3231 clock on it. Its time stands still unless set.
#pragma once
#include <Arduino.h>
struct WireStub {
  uint8_t reg[32] = {}, pointer = 0;
  bool first = false;
  void begin() {}
  void beginTransmission(int) { first = true; }
  void write(byte b) {
    if (first) pointer = b; else reg[pointer++ % 32] = b;
    first = false;
  }
  void endTransmission() {}
  void requestFrom(int, int) {}
  int read() { return reg[pointer++ % 32]; }
};
extern WireStub Wire;
