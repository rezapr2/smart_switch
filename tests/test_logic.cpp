// Unit tests for smart_home/logic.h.
#include <stdio.h>
#include <stdlib.h>
#include <string>
#include "../smart_home/logic.h"

#define CHECK(x) do { if (!(x)) { printf("FAILED line %d: %s\n", __LINE__, #x); exit(1); } } while (0)

static Button::Action press(uint32_t start, uint32_t held) {
  Button b;
  b.update(false, start);
  b.update(true, start + 100);
  b.update(true, start + 151);
  b.update(false, start + 151 + held);
  return b.update(false, start + 151 + held + 51);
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
  e.tp = SCENARIO_DISABLED;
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

  CHECK(press(0, 500) == Button::SHORT_PRESS);
  CHECK(press(0, 9000) == Button::SHORT_PRESS);
  CHECK(press(0, 10000) == Button::LONG_PRESS);
  CHECK(press(UINT32_MAX - 5000, 10000) == Button::LONG_PRESS);  // millis() wraps around
  Button bounce;
  for (uint32_t t = 0; t < 400; t += 20) CHECK(bounce.update(t % 40 == 0, t) == Button::NONE);
  Button held;
  held.update(true, 0);
  held.update(false, 20000);
  CHECK(held.update(false, 20100) == Button::NONE);

  puts("logic tests passed");
}
