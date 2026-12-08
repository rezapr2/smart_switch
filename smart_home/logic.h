// Hardware-independent logic. Compiled into the firmware and, unchanged, into
// the tests under tests/.
#pragma once

#include <ctype.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>
#include <strings.h>

constexpr int RELAYS_PER_MODULE = 8;
constexpr int MAX_MODULES = 8;
constexpr int MAX_RELAYS = RELAYS_PER_MODULE * MAX_MODULES;

// Stored on flash as-is: changing this layout invalidates saved schedules.
struct ScenarioEvent {
  uint32_t rt;          // tp 1: Unix time. tp 2: time of day as HHMM (07:05 = 705)
  int16_t tp;           // 1 = once at a date and time, 2 = at a time of day
  int16_t rp;           // tp 2 only: 0 = once, 1 = every day
  char rl[MAX_RELAYS];  // one char per relay: '1' on, '0' off, anything else unchanged.
                        // NUL-terminated only when shorter than the array.
};
static_assert(sizeof(ScenarioEvent) == 72, "ScenarioEvent is a storage format");

constexpr int16_t SCENARIO_DISABLED = 0;
constexpr int16_t SCENARIO_ONCE = 1;
constexpr int16_t SCENARIO_TIME_OF_DAY = 2;

// Accepts plain decimal digits only: no sign, spaces or trailing text.
inline bool parseUint(const char *s, uint32_t max, uint32_t &out) {
  if (!s || !*s) return false;
  uint64_t value = 0;
  for (; *s; s++) {
    if (*s < '0' || *s > '9') return false;
    value = value * 10 + (uint64_t)(*s - '0');
    if (value > max) return false;
  }
  out = (uint32_t)value;
  return true;
}

inline int clampModules(long modules) {
  if (modules < 1) return 1;
  if (modules > MAX_MODULES) return MAX_MODULES;
  return (int)modules;
}

// Converts a relay number from a request (1..relayCount) to an index, or -1.
inline int parseRelayIndex(const char *s, int relayCount) {
  uint32_t number;
  if (!parseUint(s, (uint32_t)relayCount, number) || number < 1) return -1;
  return (int)number - 1;
}

inline uint32_t toHhmm(int hour, int minute) { return (uint32_t)(hour * 100 + minute); }

inline bool isValidHhmm(uint32_t hhmm) { return hhmm / 100 < 24 && hhmm % 100 < 60; }

inline bool isValidDateTime(int year, int month, int day, int hour, int minute, int second) {
  static const uint8_t days[] = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
  // The lower bound also rejects a clock that lost power and fell back to 2000.
  if (year < 2020 || year > 2099 || month < 1 || month > 12) return false;
  int limit = days[month - 1] + ((month == 2 && year % 4 == 0) ? 1 : 0);
  return day >= 1 && day <= limit && hour >= 0 && hour < 24 && minute >= 0 && minute < 60 &&
         second >= 0 && second < 60;
}

// Builds a schedule from request text. Returns false if any field is invalid.
inline bool parseScenario(const char *rt, const char *tp, const char *rp, const char *rl,
                          ScenarioEvent &out) {
  uint32_t time, type, repeat = 0;
  if (!parseUint(rt, UINT32_MAX, time) || !parseUint(tp, 2, type) || type < 1) return false;
  if (rp && *rp && !parseUint(rp, 1, repeat)) return false;
  if (type == SCENARIO_TIME_OF_DAY && !isValidHhmm(time)) return false;
  size_t length = rl ? strlen(rl) : 0;
  if (length < 1 || length > MAX_RELAYS) return false;

  memset(&out, 0, sizeof(out));
  out.rt = time;
  out.tp = (int16_t)type;
  out.rp = (int16_t)repeat;
  memcpy(out.rl, rl, length);
  return true;
}

inline bool isDue(const ScenarioEvent &ev, uint32_t epoch, uint32_t hhmm) {
  if (ev.tp == SCENARIO_ONCE) return epoch >= ev.rt;
  if (ev.tp == SCENARIO_TIME_OF_DAY) return hhmm == ev.rt;
  return false;
}

inline bool runsOnlyOnce(const ScenarioEvent &ev) {
  return ev.tp == SCENARIO_ONCE || ev.rp == 0;
}

// Compares without stopping at the first difference, so timing reveals nothing.
inline bool secretsMatch(const char *expected, const char *given) {
  size_t expectedLength = strlen(expected), givenLength = strlen(given);
  uint8_t difference = expectedLength == givenLength ? 0 : 1;
  for (size_t i = 0; i < givenLength; i++)
    difference |= (uint8_t)(given[i] ^ expected[expectedLength ? i % expectedLength : 0]);
  return difference == 0;
}

// True if `url` (an Origin or Referer header) is a web page served by another
// host. Native and hybrid apps send no header, "null", file:// or localhost.
inline bool isForeignWebPage(const char *url, const char *host) {
  const char *start;
  if (strncasecmp(url, "http://", 7) == 0) start = url + 7;
  else if (strncasecmp(url, "https://", 8) == 0) start = url + 8;
  else return false;
  size_t length = strcspn(start, "/?#");
  if (length == strlen(host) && strncasecmp(start, host, length) == 0) return false;
  size_t nameLength = strcspn(start, ":/?#");
  bool isLocal = (nameLength == 9 && strncasecmp(start, "localhost", 9) == 0) ||
                 (nameLength == 9 && strncmp(start, "127.0.0.1", 9) == 0);
  return !isLocal;
}

// Debounced push button. Reports an action when a press it has seen is released.
class Button {
 public:
  enum Action { NONE, SHORT_PRESS, LONG_PRESS };

  Action update(bool down, uint32_t now) {
    if (!started) {
      started = true;
      raw = stable = down;  // held during boot: that release is ignored
      changedAt = now;
      return NONE;
    }
    if (down != raw) {
      raw = down;
      changedAt = now;
    }
    if (raw == stable || now - changedAt < DEBOUNCE_MS) return NONE;
    stable = raw;
    if (stable) {
      pressSeen = true;
      pressedAt = now;
      return NONE;
    }
    if (!pressSeen) return NONE;
    pressSeen = false;
    return now - pressedAt >= LONG_PRESS_MS ? LONG_PRESS : SHORT_PRESS;
  }

  static constexpr uint32_t DEBOUNCE_MS = 50;
  static constexpr uint32_t LONG_PRESS_MS = 10000;

 private:
  bool started = false, raw = false, stable = false, pressSeen = false;
  uint32_t changedAt = 0, pressedAt = 0;
};
