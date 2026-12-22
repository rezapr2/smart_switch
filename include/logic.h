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
  // The lower bound also rejects a device whose clock was never set.
  if (year < 2020 || year > 2099 || month < 1 || month > 12) return false;
  int limit = days[month - 1] + ((month == 2 && year % 4 == 0) ? 1 : 0);
  return day >= 1 && day <= limit && hour >= 0 && hour < 24 && minute >= 0 && minute < 60 &&
         second >= 0 && second < 60;
}

// The device clock is local wall-clock time, counted as if it were UTC. These convert between it and
// calendar fields (see DeviceTime on the phone).

constexpr uint32_t EPOCH_MIN = 1577836800;  // 2020-01-01 00:00:00
constexpr uint32_t EPOCH_MAX = 4102444799;  // 2099-12-31 23:59:59

inline bool isValidEpoch(uint32_t epoch) { return epoch >= EPOCH_MIN && epoch <= EPOCH_MAX; }

inline int64_t daysFromCivil(int year, int month, int day) {
  int y = year - (month <= 2);
  int64_t era = (y >= 0 ? y : y - 399) / 400;
  unsigned yoe = (unsigned)(y - era * 400);
  unsigned doy = (153 * (month + (month > 2 ? -3 : 9)) + 2) / 5 + day - 1;
  unsigned doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
  return era * 146097 + (int64_t)doe - 719468;
}

inline void civilFromDays(int64_t days, int &year, int &month, int &day) {
  days += 719468;
  int64_t era = (days >= 0 ? days : days - 146096) / 146097;
  unsigned doe = (unsigned)(days - era * 146097);
  unsigned yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
  int y = (int)yoe + (int)(era * 400);
  unsigned doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
  unsigned mp = (5 * doy + 2) / 153;
  day = (int)(doy - (153 * mp + 2) / 5 + 1);
  month = (int)(mp + (mp < 10 ? 3 : -9));
  year = y + (month <= 2);
}

// Returns false if the fields are not a valid date in the device's range.
inline bool dateTimeToEpoch(int year, int month, int day, int hour, int minute, int second,
                            uint32_t &out) {
  if (!isValidDateTime(year, month, day, hour, minute, second)) return false;
  out = (uint32_t)(daysFromCivil(year, month, day) * 86400 + hour * 3600 + minute * 60 + second);
  return true;
}

inline void epochToDateTime(uint32_t epoch, int &year, int &month, int &day, int &hour,
                            int &minute, int &second) {
  int64_t days = epoch / 86400;
  uint32_t secs = epoch % 86400;
  civilFromDays(days, year, month, day);
  hour = (int)(secs / 3600);
  minute = (int)(secs / 60 % 60);
  second = (int)(secs % 60);
}

// Time of day as HHMM (07:05 is 705), for schedules.
inline uint32_t epochToHhmm(uint32_t epoch) {
  uint32_t secs = epoch % 86400;
  return (secs / 3600) * 100 + (secs % 3600) / 60;
}

// Time zone offset from UTC in minutes, east positive: 210 for Iran, -300 for New York. No sign means
// east; the range covers UTC-12:00 to UTC+14:00.
constexpr int16_t TZ_UNKNOWN = 0x7fff;
constexpr int16_t TZ_MIN = -720;
constexpr int16_t TZ_MAX = 840;

inline bool parseTimezone(const char *s, int16_t &out) {
  if (!s || !*s) return false;
  bool negative = *s == '-';
  uint32_t minutes;
  if (!parseUint(negative ? s + 1 : s, (uint32_t)TZ_MAX, minutes)) return false;
  if (negative && minutes > (uint32_t)-TZ_MIN) return false;
  out = (int16_t)(negative ? -(int32_t)minutes : (int32_t)minutes);
  return true;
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

// The green Rev 1.1 touch panel (the "standard" build): four relays and four touch
// pads, each pad with a white and a blue LED, on two chained 74HC595s. Outputs are
// numbered by their place in the chain: 0-7 are QA-QH of U9, which the ESP8266
// feeds, and 8-15 those of U8. Traced on the board and checked by switching each
// output (2026-12-22). Pads count 1-4 from the left (or top).
constexpr int PANEL_RELAYS = 4;
// U9 Q1-Q7 feed the ULN2003, mostly two to a relay; they must all be switched together.
// Q0 is not connected.
constexpr uint16_t PANEL_RELAY_OUTPUTS[PANEL_RELAYS] = {1 << 7, 1 << 5 | 1 << 6, 1 << 3 | 1 << 4,
                                                        1 << 1 | 1 << 2};  // as bits
constexpr uint8_t PANEL_WHITE_OUTPUTS[PANEL_RELAYS] = {8, 10, 12, 14};  // lit while the relay is off
constexpr uint8_t PANEL_BLUE_OUTPUTS[PANEL_RELAYS] = {9, 11, 13, 15};   // lit while it is on

// Sets `outputs` (MAX_RELAYS of them, in chain order) for the panel's relays to be as given.
inline void panelOutputs(const bool *relays, bool *outputs) {
  for (int i = 0; i < MAX_RELAYS; i++) outputs[i] = false;
  for (int r = 0; r < PANEL_RELAYS; r++) {
    for (int i = 0; i < 16; i++)
      if (PANEL_RELAY_OUTPUTS[r] >> i & 1) outputs[i] = relays[r];
    outputs[PANEL_WHITE_OUTPUTS[r]] = !relays[r];
    outputs[PANEL_BLUE_OUTPUTS[r]] = relays[r];
  }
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

// Restarts after which the RTC memory is known to hold what was last written to it (not a power cut).
inline bool keepsRtc(uint32_t reason) {
  return reason == RESET_RESTART ||
         (reason >= RESET_HARDWARE_WATCHDOG && reason <= RESET_SOFTWARE_WATCHDOG);
}

// The device clock, kept in RTC memory across restarts and OTA updates. A power cut loses it.
struct ClockState {
  uint32_t magic;
  uint32_t epoch;  // local wall-clock time, counted as if UTC
  int32_t tz;      // minutes east of UTC, or TZ_UNKNOWN
  uint32_t check;
};
constexpr uint32_t CLOCK_MAGIC = 0x434C4B31;  // change along with the struct

inline void sealClock(ClockState &c) {
  c.magic = CLOCK_MAGIC;
  c.check = checksum(&c, offsetof(ClockState, check));
}

inline bool isClockIntact(const ClockState &c) {
  return c.magic == CLOCK_MAGIC && c.check == checksum(&c, offsetof(ClockState, check));
}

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

// A touch pad, debounced. update() is true once for each touch, however long. A pad
// already touched at start (or stuck, say by water) counts only once it is let go.
class TouchPad {
 public:
  bool update(bool touched, uint32_t now) {
    if (!started) {
      started = true;
      raw = stable = touched;
      changedAt = now;
      return false;
    }
    if (touched != raw) {
      raw = touched;
      changedAt = now;
    }
    if (raw == stable || now - changedAt < DEBOUNCE_MS) return false;
    stable = raw;
    return stable;
  }

  static constexpr uint32_t DEBOUNCE_MS = 30;

 private:
  bool started = false, raw = false, stable = false;
  uint32_t changedAt = 0;
};
