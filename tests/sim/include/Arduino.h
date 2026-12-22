// Minimal Arduino/ESP8266 stand-ins for running the firmware on a computer.
#pragma once
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <algorithm>
#include <functional>
#include <string>

typedef uint8_t byte;
enum { LOW = 0, HIGH = 1, INPUT, OUTPUT, INPUT_PULLUP };
const int A0 = 17;
enum { SERIAL_8N1, SERIAL_TX_ONLY };
#define PROGMEM
#define pgm_read_byte(p) (*(const uint8_t *)(p))

class String {
 public:
  String(const char *s = "") : s_(s ? s : "") {}
  String(const std::string &s) : s_(s) {}
  explicit String(int v) : s_(std::to_string(v)) {}
  explicit String(unsigned v) : s_(std::to_string(v)) {}
  explicit String(unsigned long v) : s_(std::to_string(v)) {}
  const char *c_str() const { return s_.c_str(); }
  size_t length() const { return s_.length(); }
  bool operator==(const char *o) const { return s_ == o; }
  bool operator!=(const char *o) const { return s_ != o; }
  char operator[](size_t i) const { return s_[i]; }
  String &operator+=(const String &o) { s_ += o.s_; return *this; }
  String &operator+=(char c) { s_ += c; return *this; }
  String &operator+=(int v) { s_ += std::to_string(v); return *this; }
  bool concat(const char *o) { s_ += o; return true; }
  friend String operator+(const String &a, const String &b) { return String(a.s_ + b.s_); }
 private:
  std::string s_;
};

uint32_t millis();
void delay(unsigned ms);
void delayMicroseconds(unsigned);
void optimistic_yield(uint32_t);
void pinMode(int pin, int mode);
void digitalWrite(int pin, int value);
int digitalRead(int pin);
int analogRead(int pin);
void configTime(const char *tz, const char *server1, const char *server2 = nullptr, const char *server3 = nullptr);
bool getLocalTime(struct tm *info, uint32_t ms = 5000);

struct SerialStub {
  void begin(int, int, int) {}
  template <class... A> void printf(const char *f, A... a) { fprintf(stderr, f, a...); }
};
extern SerialStub Serial;

struct rst_info { uint32_t reason, exccause, epc1; };
struct EspStub {
  [[noreturn]] void restart();
  uint32_t getFreeHeap() { return 40000; }
  uint32_t getChipId() { return 123456; }
  // Memory that outlasts restarts, but not power cuts.
  bool rtcUserMemoryRead(uint32_t at, uint32_t *out, size_t size) {
    if (at * 4 < 128 || at * 4 + size > 512) abort();
    memcpy(out, rtcMemory + at * 4, size);
    return true;
  }
  bool rtcUserMemoryWrite(uint32_t at, uint32_t *data, size_t size) {
    if (at * 4 < 128 || at * 4 + size > 512) abort();
    memcpy(rtcMemory + at * 4, data, size);
    return true;
  }
  uint8_t rtcMemory[512];
  rst_info reset = {};
  rst_info *getResetInfoPtr() { return &reset; }
  String getResetReason() { return String(reset.reason == 0 ? "Power On" : reset.reason == 4 ? "Software/System restart" : "Exception"); }
  bool flashRead(uint32_t, uint32_t *out, size_t) {  // only used for the build id
    *out = (uint32_t)strtoul(getenv("SIM_BUILD") ?: "1", 0, 10);
    return true;
  }
};
extern EspStub ESP;

class IPAddress {
 public:
  IPAddress(int a = 0, int b = 0, int c = 0, int d = 0)
      : s_(std::to_string(a) + "." + std::to_string(b) + "." + std::to_string(c) + "." + std::to_string(d)) {}
  String toString() const { return s_; }
 private:
  std::string s_;
};
