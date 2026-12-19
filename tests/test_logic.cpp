// Unit tests for include/logic.h.
#include <stdio.h>
#include <stdlib.h>
#include <algorithm>
#include <string>
#include "../include/logic.h"

#define CHECK(x) do { if (!(x)) { printf("FAILED line %d: %s\n", __LINE__, #x); exit(1); } } while (0)

// A press of the given length, seen by polling every 10 ms, and what it led to.
static Button::Action press(Button &b, uint32_t &now, uint32_t held) {
  Button::Action result = Button::NONE;
  for (uint32_t end = now + held; now != end; now += 10) result = std::max(result, b.update(true, now));
  for (uint32_t end = now + 200; now != end; now += 10) result = std::max(result, b.update(false, now));
  return result;
}

static void idle(Button &b, uint32_t &now, uint32_t time) {
  for (uint32_t end = now + time; now != end; now += 10) CHECK(b.update(false, now) == Button::NONE);
}

static void testButton(uint32_t now) {
  Button b;
  idle(b, now, 100);
  for (uint32_t noise : {10, 40, 90, 500, 900}) CHECK(press(b, now, noise) == Button::NONE);
  CHECK(press(b, now, 1100) == Button::RESTART);
  CHECK(press(b, now, 9000) == Button::RESTART);
  // a long press asks for another one
  CHECK(!b.isErasing(now) && press(b, now, 11000) == Button::NONE && b.isErasing(now));
  CHECK(press(b, now, 500) == Button::NONE && b.isErasing(now));
  CHECK(press(b, now, 2000) == Button::ERASE);
  // but not for ever
  Button c;
  idle(c, now, 100);
  CHECK(press(c, now, 11000) == Button::NONE && c.isErasing(now));
  idle(c, now, 10500);
  CHECK(!c.isErasing(now) && press(c, now, 2000) == Button::RESTART);
  // stuck or wet
  CHECK(press(c, now, 40000) == Button::NONE && !c.isErasing(now));
  CHECK(press(c, now, 11000) == Button::NONE && press(c, now, 40000) == Button::NONE && !c.isErasing(now));
  // bouncing
  for (int i = 0; i < 1000; i++) CHECK(c.update(i % 4 < 2, now += 10) == Button::NONE);
  // held while starting
  Button d;
  CHECK(press(d, now, 5000) == Button::NONE && !d.isErasing(now));
}

static void testClockFilter(uint32_t now) {
  const uint32_t start = 1800000000;
  ClockFilter f;
  uint32_t t = start;
  auto next = [&](int64_t error = 0) { now += 1000; t++; return f.add(true, (uint32_t)(t + error), now); };
  CHECK(!next() && !next() && next());  // needs three that agree
  for (int i = 0; i < 100000; i++) CHECK(next());  // longer than a day
  for (int64_t error : {int64_t(-400000000), int64_t(-60), int64_t(60), int64_t(3600), int64_t(1200000000)}) {
    CHECK(!next(error));  // one bad reading
    CHECK(!next() && !next() && next());
    CHECK(!next(error) && !next(error * 2) && !next(error) && !next() && !next() && next());
  }
  CHECK(!f.add(false, 0, now) && !next() && !next() && next());
  // a clock that really was changed is believed after a moment
  t += 86400;
  CHECK(!next() && !next() && next());
  // or at once if the device changed it
  t -= 86400;
  f.trust(t, now);
  CHECK(next());
  // a clock that has stopped is not
  int believed = 0;
  for (int i = 0; i < 100; i++) believed += f.add(true, t, now += 1000);
  CHECK(believed < 60);
  // a slightly fast or slow one is
  ClockFilter drifting;
  for (int i = 0; i < 20000; i++) CHECK(drifting.add(true, start + i + i / 5000, now += 1000) || i < 2);
}

static void testWifiRetry(uint32_t now) {
  WifiRetry w;
  auto attemptsIn = [&](uint32_t time, bool connected, bool inUse) {
    int attempts = 0, givenUp = 0;
    for (uint32_t end = now + time; now != end; now += 100) {
      WifiRetry::Action a = w.update(connected, inUse, now);
      attempts += a == WifiRetry::CONNECT;
      givenUp += a == WifiRetry::GIVE_UP;
    }
    CHECK(abs(attempts - givenUp) <= 1);
    return attempts;
  };
  CHECK(attemptsIn(1000, false, true) == 1);          // at once when starting
  CHECK(attemptsIn(60 * 60000, false, false) <= 17);  // then rarely
  CHECK(attemptsIn(60 * 60000, false, true) <= 12);
  CHECK(attemptsIn(60000, true, false) == 0);         // not while connected
  CHECK(attemptsIn(1000, false, true) == 1);          // at once when the connection is lost
  CHECK(attemptsIn(290000, false, true) == 0);        // someone is using the device's own Wi-Fi
  CHECK(attemptsIn(60000, false, true) == 1);
}

static void testRestartState() {
  RestartState s;
  memset(&s, 0xA5, sizeof(s));
  CHECK(!isIntact(s) && !resume(s, 4, 0, 0));  // first power on
  seal(s);
  CHECK(isIntact(s) && s.restarts == 0);
  for (uint32_t reason : {0, 5, 6, 7, 255}) {  // power cut, or not one of ours
    RestartState copy = s;
    CHECK(!resume(copy, reason, 0, 0) && copy.restarts == 0);
  }
  for (size_t i = 0; i < sizeof(s) * 8; i++) {  // any damage is noticed
    RestartState copy = s;
    ((uint8_t *)&copy)[i / 8] ^= 1 << i % 8;
    CHECK(!resume(copy, 4, 0, 0));
  }
  for (int i = 0; i < 10; i++) {
    CHECK(resume(s, 4, 0, 0));  // restarting on purpose is fine
    seal(s);
  }
  CHECK(resume(s, 2, 28, 0x1234));
  seal(s);
  CHECK(resume(s, 3, 0, 0));
  seal(s);
  CHECK(!resume(s, 1, 0, 0) && s.crashes == 3 && s.restarts == 13);  // keeps crashing
  s.recentCrashes = 0;
  seal(s);
  CHECK(resume(s, 2, 28, 0x1234) && s.crashReason == 2 && s.crashCause == 28 && s.crashAddress == 0x1234);
}

static void testRelayOrder() {
  bool wanted[MAX_RELAYS] = {}, shown[MAX_RELAYS] = {};
  CHECK(nextRelayToSwitch(wanted, shown) == -1);
  wanted[2] = wanted[63] = shown[5] = shown[40] = true;
  int order[4];
  for (int &i : order) {
    i = nextRelayToSwitch(wanted, shown);
    CHECK(i >= 0);
    shown[i] = wanted[i];
  }
  CHECK(order[0] == 5 && order[1] == 40 && order[2] == 2 && order[3] == 63);
  CHECK(nextRelayToSwitch(wanted, shown) == -1);
}

int main() {
  // Every minute of the day must have its own value: 1:11 and 11:01 used to collide.
  bool seen[2400] = {};
  for (int h = 0; h < 24; h++)
    for (int m = 0; m < 60; m++) {
      uint32_t t = toHhmm(h, m);
      CHECK(isValidHhmm(t) && !seen[t]);
      seen[t] = true;
    }
  CHECK(!isValidHhmm(2400) && !isValidHhmm(1260) && !isValidHhmm(UINT32_MAX));

  CHECK(parseRelayIndex("1", 8) == 0 && parseRelayIndex("8", 8) == 7);
  for (const char *bad : {"", "0", "9", "-1", "+1", " 1", "1x", "abc", "99999999999999999999999"})
    CHECK(parseRelayIndex(bad, 8) == -1);
  CHECK(clampModules(0) == 1 && clampModules(-5) == 1 && clampModules(3) == 3 && clampModules(9) == 8);

  ScenarioEvent e;
  std::string full(64, '1');
  CHECK(parseScenario("705", "2", "1", full.c_str(), e) && e.rl[63] == '1');
  CHECK(!parseScenario("705", "2", "1", (full + "1").c_str(), e));
  CHECK(!parseScenario("705", "2", "1", "", e));
  CHECK(!parseScenario("760", "2", "1", "1", e));
  CHECK(!parseScenario("705", "3", "1", "1", e) && !parseScenario("705", "0", "1", "1", e));
  CHECK(!parseScenario("705", "2", "2", "1", e) && !parseScenario("-1", "1", "0", "1", e));
  CHECK(parseScenario("705", "2", "", "1", e) && runsOnlyOnce(e));
  CHECK(isDue(e, 0, 705) && !isDue(e, 0, 704) && !isDue(e, 0, 706));
  CHECK(parseScenario("1800000000", "1", "1", "1", e) && runsOnlyOnce(e));
  CHECK(!isDue(e, 1799999999, 0) && isDue(e, 1800000000, 0) && isDue(e, 1800000001, 0));
  e.tp = 0;
  CHECK(!isDue(e, UINT32_MAX, 705));

  CHECK(isValidDateTime(2028, 2, 29, 23, 59, 59) && !isValidDateTime(2027, 2, 29, 0, 0, 0));
  CHECK(!isValidDateTime(2000, 1, 1, 0, 0, 0) && !isValidDateTime(2165, 165, 165, 165, 165, 165));

  CHECK(secretsMatch("password", "password"));
  for (const char *bad : {"", "passwor", "passwordd", "Password", "passwordpassword"})
    CHECK(!secretsMatch("password", bad));

  const char *host = "192.168.2.1";
  for (const char *ok : {"", "null", "file://", "capacitor://localhost", "http://localhost:8100",
                         "http://192.168.2.1", "http://192.168.2.1/index.html", "HTTP://192.168.2.1/"})
    CHECK(!isForeignWebPage(ok, host));
  for (const char *bad : {"http://evil.com", "https://evil.com/192.168.2.1", "http://192.168.2.1.evil.com",
                          "http://192.168.2.10", "http://localhost.evil.com", "http://192.168.2.1@evil.com"})
    CHECK(isForeignWebPage(bad, host));

  CHECK(checksum("123456789", 9) == 0xCBF43926);  // the standard check values
  CHECK(recordChecksum("123456789", 9) == 0x29B1);

  for (uint32_t now : {0u, 1000u, UINT32_MAX - 5000 + 1 - (UINT32_MAX - 4999) % 100}) {  // millis() wraps around
    testButton(now);
    testClockFilter(now);
    testWifiRetry(now);
  }
  testRestartState();
  testRelayOrder();

  puts("logic tests passed");
}
