// I2C bus with a DS3231 clock on it, which runs once set.
#pragma once
#include <Arduino.h>
#include <time.h>
class WireStub {
 public:
  uint8_t reg[32] = {};
  uint8_t bad[7] = {};  // returned instead of the time, for the next `badReadings` readings
  int badReadings = 0;
  void begin() {}
  int status() { return 0; }
  void beginTransmission(int) { first_ = true; wrote_ = false; }
  void write(byte b) {
    if (first_) {
      pointer_ = b;
    } else {
      reg[pointer_++ % 32] = b;
      wrote_ = true;
    }
    first_ = false;
  }
  void endTransmission() { if (wrote_) start(); }
  void requestFrom(int, int) {
    refresh();
    memcpy(out_, reg, sizeof(out_));
    if (pointer_ == 0 && badReadings > 0) {
      badReadings--;
      memcpy(out_, bad, sizeof(bad));
    }
  }
  int read() { return out_[pointer_++ % 32]; }

  void start() {  // from the time in the registers
    tm t = {};
    t.tm_sec = bin(reg[0]); t.tm_min = bin(reg[1]); t.tm_hour = bin(reg[2]);
    t.tm_mday = bin(reg[4]); t.tm_mon = bin(reg[5]) - 1; t.tm_year = bin(reg[6]) + 100;
    running_ = t.tm_mon >= 0 && t.tm_mon < 12 && t.tm_mday >= 1;
    base_ = timegm(&t);
    startedAt_ = millis();
  }
  void refresh() {
    if (!running_) return;
    time_t now = base_ + (millis() - startedAt_) / 1000;
    tm t;
    gmtime_r(&now, &t);
    uint8_t v[] = {bcd(t.tm_sec), bcd(t.tm_min), bcd(t.tm_hour), 1, bcd(t.tm_mday), bcd(t.tm_mon + 1), bcd(t.tm_year - 100)};
    memcpy(reg, v, sizeof(v));
  }
  static uint8_t bcd(int v) { return v / 10 * 16 + v % 10; }
  static int bin(uint8_t v) { return v / 16 * 10 + v % 16; }

 private:
  uint8_t out_[32] = {}, pointer_ = 0;
  bool first_ = false, wrote_ = false, running_ = false;
  time_t base_ = 0;
  uint32_t startedAt_ = 0;
};
extern WireStub Wire;
