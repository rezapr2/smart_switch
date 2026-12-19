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

inline uint32_t checksum(const void *data, size_t size) {  // CRC-32
  uint32_t crc = 0xFFFFFFFF;
  for (const uint8_t *p = (const uint8_t *)data; size > 0; size--, p++) {
    crc ^= *p;
    for (int bit = 0; bit < 8; bit++) crc = (crc >> 1) ^ (crc & 1 ? 0xEDB88320 : 0);
  }
  return ~crc;
}

// The record checksum of EDB 2.0, for rescuing schedules from a damaged file.
inline uint16_t recordChecksum(const void *data, size_t size) {
  uint16_t crc = 0xFFFF;
  for (const uint8_t *p = (const uint8_t *)data; size > 0; size--, p++) {
    crc ^= (uint16_t)(*p << 8);
    for (int bit = 0; bit < 8; bit++) crc = (uint16_t)((crc << 1) ^ (crc & 0x8000 ? 0x1021 : 0));
  }
  return crc;
}

// Relays are switched one at a time, to spread the load on the power supply.
// Returns the next one to switch, those going off first, or -1.
inline int nextRelayToSwitch(const bool *wanted, const bool *shown) {
  int next = -1;
  for (int i = MAX_RELAYS - 1; i >= 0; i--)
    if (wanted[i] != shown[i] && (next < 0 || !wanted[i] || wanted[next])) next = i;
  return next;
}

// What the device remembers across restarts, but not power cuts, so that the
// relays stay as they are when it restarts.
struct RestartState {
  uint32_t magic;
  uint32_t wanted[2], shown[2];  // relays, as bits
  uint32_t autoOffLeft;          // ms until the auto-off relay switches off, or 0
  uint32_t restarts, crashes;    // since power on
  uint32_t recentCrashes;        // not yet followed by a minute without one
  uint32_t crashReason, crashCause, crashAddress;  // of the last crash
  uint32_t check;
};

constexpr uint32_t RESTART_MAGIC = 0x53573031;  // change along with the struct
constexpr uint32_t MAX_RECENT_CRASHES = 3;

inline void seal(RestartState &s) {
  s.magic = RESTART_MAGIC;
  s.check = checksum(&s, offsetof(RestartState, check));
}

inline bool isIntact(const RestartState &s) {
  return s.magic == RESTART_MAGIC && s.check == checksum(&s, offsetof(RestartState, check));
}

// Reset reasons, as reported by the ESP8266.
constexpr uint32_t RESET_HARDWARE_WATCHDOG = 1, RESET_SOFTWARE_WATCHDOG = 3, RESET_RESTART = 4;

// Updates the state for a start with the given cause. Returns whether to put the
// relays back as they were: not after a power cut, and not if the device keeps
// crashing, as switching them might be the reason.
inline bool resume(RestartState &s, uint32_t reason, uint32_t cause, uint32_t address) {
  bool crashed = reason >= RESET_HARDWARE_WATCHDOG && reason <= RESET_SOFTWARE_WATCHDOG;
  if (!isIntact(s) || !(crashed || reason == RESET_RESTART)) {
    s = RestartState{};
    return false;
  }
  s.restarts++;
  if (crashed) {
    s.crashes++;
    s.recentCrashes++;
    s.crashReason = reason;
    s.crashCause = cause;
    s.crashAddress = address;
  }
  return s.recentCrashes < MAX_RECENT_CRASHES;
}

// Decides whether to believe the clock chip. Electrical noise can garble a
// reading, so only believes one that agrees with the two before it.
class ClockFilter {
 public:
  // `epoch` is ignored unless the reading is `plausible`.
  bool add(bool plausible, uint32_t epoch, uint32_t now) {
    if (!plausible) {
      matches = 0;
      return false;
    }
    uint32_t elapsed = (now - anchorTime) / 1000;
    int64_t error = (int64_t)epoch - anchorEpoch - elapsed;
    int64_t tolerance = 2 + elapsed / 1000;
    if (matches > 0 && error >= -tolerance && error <= tolerance) {
      if (matches < NEEDED) matches++;
      if (elapsed > 3600 && isTrusted()) setAnchor(epoch, now);
    } else {
      matches = 1;
      setAnchor(epoch, now);
    }
    return isTrusted();
  }

  // The clock has just been set to this.
  void trust(uint32_t epoch, uint32_t now) {
    matches = NEEDED;
    setAnchor(epoch, now);
  }

 private:
  static constexpr int NEEDED = 3;
  bool isTrusted() const { return matches >= NEEDED; }
  void setAnchor(uint32_t epoch, uint32_t now) {
    anchorEpoch = epoch;
    anchorTime = now;
  }
  int matches = 0;
  uint32_t anchorEpoch = 0, anchorTime = 0;
};

// Decides when to try joining the home Wi-Fi. Each attempt disturbs the device's
// own Wi-Fi, which shares the radio, so failed ones are followed by longer pauses.
class WifiRetry {
 public:
  enum Action { NONE, CONNECT, GIVE_UP };

  Action update(bool connected, bool accessPointInUse, uint32_t now) {
    if (connected) {
      state = CONNECTED;
      failures = 0;
      return NONE;
    }
    if (state == TRYING) {
      if (now - since < ATTEMPT_MS) return NONE;
      state = WAITING;
      since = now;
      if (failures < MAX_FAILURES) failures++;
      return GIVE_UP;
    }
    if (state == WAITING && now - since < pause(accessPointInUse)) return NONE;
    state = TRYING;
    since = now;
    return CONNECT;
  }

  static constexpr uint32_t ATTEMPT_MS = 20000;
  static constexpr uint32_t LONGEST_PAUSE_MS = 300000;

 private:
  static constexpr int MAX_FAILURES = 5;
  uint32_t pause(bool accessPointInUse) const {
    static const uint32_t pauses[] = {0, 10000, 30000, 60000, 120000, LONGEST_PAUSE_MS};
    return accessPointInUse && failures > 0 ? LONGEST_PAUSE_MS : pauses[failures];
  }
  enum { IDLE, TRYING, WAITING, CONNECTED } state = IDLE;
  int failures = 0;
  uint32_t since = 0;
};

// The push button, debounced.
//   Pressed for 1 to 10 seconds: restart.
//   Pressed for 10 to 30 seconds, then again for 1 to 10 seconds: erase.
// Anything else is taken for noise, or a stuck or wet button.
class Button {
 public:
  enum Action { NONE, RESTART, ERASE };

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
    if (raw != stable && now - changedAt >= DEBOUNCE_MS) {
      stable = raw;
      if (!stable) return release(now);
      pressSeen = true;
      pressedAt = now;
    }
    if (armed && !stable && now - armedAt >= CONFIRM_MS) armed = false;
    return NONE;
  }

  // Whether letting go, or pressing again, leads towards erasing.
  bool isErasing(uint32_t now) const {
    return armed || (stable && pressSeen && isLong(now - pressedAt));
  }

  static constexpr uint32_t DEBOUNCE_MS = 50;
  static constexpr uint32_t PRESS_MS = 1000;
  static constexpr uint32_t LONG_PRESS_MS = 10000;
  static constexpr uint32_t STUCK_MS = 30000;
  static constexpr uint32_t CONFIRM_MS = 10000;

 private:
  static bool isLong(uint32_t held) { return held >= LONG_PRESS_MS && held < STUCK_MS; }

  Action release(uint32_t now) {
    if (!pressSeen) return NONE;
    pressSeen = false;
    uint32_t held = now - pressedAt;
    if (held >= PRESS_MS && held < LONG_PRESS_MS) return armed ? ERASE : RESTART;
    if (held >= LONG_PRESS_MS) {
      armed = isLong(held);
      armedAt = now;
    }
    return NONE;
  }

  bool started = false, raw = false, stable = false, pressSeen = false, armed = false;
  uint32_t changedAt = 0, pressedAt = 0, armedAt = 0;
};
