// Runs src/main.cpp unchanged, with its web server on 127.0.0.1:$SIM_PORT and
// its flash in $SIM_DIR. /__sim reports and controls the simulated hardware.
#include <arpa/inet.h>
#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <sys/socket.h>
#include <time.h>
#include <fstream>
#include <sstream>

#include <Arduino.h>
#include "../../src/main.cpp"

SerialStub Serial;
EspStub ESP;
WiFiStub WiFi;
UpdaterClass Update;
EEPROMStub EEPROM;
fs::FS SPIFFS;

static char **args;
static int listener = -1;
static uint32_t skipped = 0;
static bool buttonDown = false, inHandler = false, running = false;
static int pins[20];
static std::string chain(64, '1'), outputs(64, '1');  // power-on state: worst case
static int switched = 0, mostAtOnce = 0;               // outputs changed since starting
static bool noisy = false;

// Simulated NTP server: set with /__sim?ntp=YYYY-MM-DD HH:MM:SS (UTC).
static bool ntpConfigured = false, ntpSet = false;
static uint32_t ntpBase = 0, ntpAt = 0;
static int ntpCalls = 0;
static std::string ntpTz, ntpServers;

static uint64_t realMs() {
  timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return t.tv_sec * 1000ULL + t.tv_nsec / 1000000;
}
uint32_t millis() { return (uint32_t)realMs() + skipped; }

void configTime(const char *tz, const char *server1, const char *server2, const char *server3) {
  ntpConfigured = true;
  ntpTz = tz ? tz : "";
  ntpServers = std::string(server1 ? server1 : "") + " " + (server2 ? server2 : "") + " " +
               (server3 ? server3 : "");
  ntpCalls++;
}
bool getLocalTime(struct tm *info, uint32_t) {
  if (!ntpConfigured || !ntpSet || WiFi.status() != WL_CONNECTED) return false;
  uint32_t epoch = ntpBase + (millis() - ntpAt) / 1000;
  int y, mo, d, h, m, s;
  epochToDateTime(epoch, y, mo, d, h, m, s);
  memset(info, 0, sizeof(*info));
  info->tm_year = y - 1900;
  info->tm_mon = mo - 1;
  info->tm_mday = d;
  info->tm_hour = h;
  info->tm_min = m;
  info->tm_sec = s;
  return true;
}
void delayMicroseconds(unsigned) {}
void optimistic_yield(uint32_t) { simYield(); }
void pinMode(int pin, int mode) {
  if (mode == INPUT_PULLUP) pins[pin] = HIGH;  // until /__sim?pin= says otherwise
}
int digitalRead(int pin) { return pin == SW_Pin ? (buttonDown ? LOW : HIGH) : pins[pin]; }
int analogRead(int) { return 0; }
void digitalWrite(int pin, int value) {
  bool rising = value && !pins[pin];
  pins[pin] = value;
  if (pin == SRCLK_Pin && rising) chain = std::string(1, pins[SER_Pin] ? '1' : '0') + chain.substr(0, 63);
  if (pin == RCLK_Pin && rising) {
    int changed = 0;
    for (int i = 0; i < 64; i++) changed += outputs[i] != chain[i];
    outputs = chain;
    switched += changed;
    if (!noisy) mostAtOnce = std::max(mostAtOnce, changed);
    noisy = false;
  }
}
static std::string hex(const uint8_t *data, size_t size) {
  std::string out;
  for (char part[3]; size > 0; size--, data++) {
    snprintf(part, sizeof(part), "%02x", *data);
    out += part;
  }
  return out;
}

[[noreturn]] static void startAgain(int reason) {
  setenv("SIM_REASON", std::to_string(reason).c_str(), 1);
  setenv("SIM_RTC", hex(ESP.rtcMemory, sizeof(ESP.rtcMemory)).c_str(), 1);
  setenv("SIM_RESTARTS", std::to_string(atoi(getenv("SIM_RESTARTS") ?: "0") + 1).c_str(), 1);
  setenv("SIM_OUTPUTS", outputs.c_str(), 1);
  close(listener);
  execv(args[0], args);
  abort();
}
void EspStub::restart() { startAgain(4); }

static std::string decode(const std::string &s) {
  std::string out;
  for (size_t i = 0; i < s.size(); i++) {
    if (s[i] == '+') out += ' ';
    else if (s[i] == '%' && i + 2 < s.size()) { out += (char)strtol(s.substr(i + 1, 2).c_str(), 0, 16); i += 2; }
    else out += s[i];
  }
  return out;
}
static void parseArgs(const std::string &s, AsyncWebServerRequest &r) {
  std::istringstream in(s);
  for (std::string p; std::getline(in, p, '&');) {
    size_t e = p.find('=');
    if (e != std::string::npos) r.args[decode(p.substr(0, e))] = String(decode(p.substr(e + 1)));
  }
}
static bool parseUtc(const char *text, uint32_t &epoch) {
  int y, mo, d, h, m, s;
  if (sscanf(text, "%d-%d-%d %d:%d:%d", &y, &mo, &d, &h, &m, &s) != 6) return false;
  if (mo < 1 || mo > 12 || d < 1 || d > 31 || h < 0 || h > 23 || m < 0 || m > 59 || s < 0 || s > 59) return false;
  epoch = (uint32_t)(daysFromCivil(y, mo, d) * 86400 + h * 3600 + m * 60 + s);
  return true;
}

static bool crashRequested = false;

static void control(AsyncWebServerRequest &r) {
  if (r.arg("skip").length()) skipped += atol(r.arg("skip").c_str());
  if (r.arg("button").length()) buttonDown = r.arg("button") == "1";
  if (r.arg("pin").length()) pins[atoi(r.arg("pin").c_str()) % 20] = r.arg("level") == "1";  // an input
  if (r.arg("ntp").length() && parseUtc(r.arg("ntp").c_str(), ntpBase)) {
    ntpSet = true;
    ntpAt = millis();
  }
  if (r.arg("ntp_off") == "1") ntpSet = false;
  if (r.arg("noise").length()) {  // flips an output
    int i = atoi(r.arg("noise").c_str());
    outputs[i] = outputs[i] == '1' ? '0' : '1';
    noisy = true;
  }
  if (r.arg("router").length()) WiFi.routerFound = r.arg("router") == "1";
  if (r.arg("scan_fails").length()) WiFi.scanFails = r.arg("scan_fails") == "1";
  if (r.arg("guests").length()) WiFi.guests = atoi(r.arg("guests").c_str());
  crashRequested = r.arg("crash") == "1";
  r.send(200, "application/json", String("{\"outputs\":\"" + outputs + "\",\"ap\":\"" + WiFi.apName +
         "\",\"ap_password\":\"" + WiFi.apPassword + "\",\"sta\":\"" + WiFi.staName + "\",\"restarts\":" +
         (getenv("SIM_RESTARTS") ?: "0") + ",\"switched\":" + std::to_string(switched) + ",\"most_at_once\":" +
         std::to_string(mostAtOnce) + ",\"attempts\":" + std::to_string(WiFi.attempts) + ",\"given_up\":" +
         std::to_string(WiFi.givenUp) + ",\"scans\":" + std::to_string(WiFi.scans) + ",\"ntp_calls\":" +
         std::to_string(ntpCalls) + ",\"ntp_tz\":\"" + ntpTz + "\",\"ntp_servers\":\"" + ntpServers + "\"}"));
}

static AsyncWebServer::Route *findRoute(const AsyncWebServerRequest &r) {
  for (auto &route : server.routes)
    if (route.path == r.path && (route.methods & r.verb)) return &route;
  return nullptr;
}

static std::vector<std::pair<int, AsyncWebServerRequest>> streaming;

static void finish(int fd, const AsyncWebServerRequest &r) {
  std::string out = "HTTP/1.1 " + std::to_string(r.code) + " x\r\nContent-Type: " + r.type +
                    "\r\n" + r.responseHeaders + "Connection: close\r\nContent-Length: " + std::to_string(r.body.size()) + "\r\n\r\n" + r.body;
  for (size_t at = 0; at < out.size();) {
    ssize_t n = write(fd, out.data() + at, out.size() - at);
    if (n <= 0) break;
    at += n;
  }
  if (r.disconnected) r.disconnected();
  close(fd);
}

static void serveClient(int fd) {
  timeval limit = {2, 0};
  setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &limit, sizeof(limit));
  std::string in;
  size_t end;
  char buf[4096];
  while ((end = in.find("\r\n\r\n")) == std::string::npos) {
    ssize_t n = read(fd, buf, sizeof(buf));
    if (n <= 0) { close(fd); return; }
    in.append(buf, n);
  }
  AsyncWebServerRequest r;
  std::istringstream head(in.substr(0, end));
  std::string method, url, line;
  head >> method >> url;
  std::getline(head, line);
  while (std::getline(head, line)) {
    size_t c = line.find(':');
    std::string name = line.substr(0, c), value = line.substr(c + 1);
    std::transform(name.begin(), name.end(), name.begin(), ::tolower);
    value.erase(0, value.find_first_not_of(' '));
    while (!value.empty() && value.back() == '\r') value.pop_back();
    r.headers[name] = String(value);
  }
  r.verb = method == "POST" ? HTTP_POST : HTTP_GET;
  r.path = url.substr(0, url.find('?'));
  r.address = String(r.path);
  if (url.find('?') != std::string::npos) parseArgs(url.substr(url.find('?') + 1), r);

  AsyncWebServer::Route *route = findRoute(r);
  AsyncWebHandler *first = nullptr;
  for (auto *h : server.handlers)
    if (!first && h->canHandle(&r)) first = h;
  bool raw = route && route->body && !strstr(r.header("Content-Type").c_str(), "urlencoded");
  size_t length = atoi(r.header("Content-Length").c_str()), received = 0;
  std::string part = in.substr(end + 4), form;
  while (received < length) {
    if (part.empty()) {
      ssize_t n = read(fd, buf, sizeof(buf));
      if (n <= 0) {
        if (r.disconnected) r.disconnected();
        close(fd);
        return;
      }
      part.assign(buf, n);
    }
    if (first) ;  // such handlers leave the body unread
    else if (raw) route->body(&r, (uint8_t *)&part[0], part.size(), received, length);
    else form += part;
    received += part.size();
    part.clear();
  }
  parseArgs(form, r);

  if (r.path == "/__sim") control(r);
  else if (first) first->handleRequest(&r);
  else if (route) route->handler(&r);
  else server.notFound(&r);
  if (r.sends != 1) {
    fprintf(stderr, "FATAL: %d replies to %s\n", r.sends, url.c_str());
    abort();
  }
  if (r.filler) streaming.push_back({fd, r});
  else finish(fd, r);
}

// Continues replies that are produced in parts, a few parts at a time.
static void stream() {
  for (size_t i = 0; i < streaming.size(); i++) {
    AsyncWebServerRequest &r = streaming[i].second;
    for (int parts = 0; parts < 3; parts++) {
      uint8_t part[50];
      size_t n = r.filler(part, sizeof(part), r.body.size());
      if (n == RESPONSE_TRY_AGAIN) break;
      if (n > sizeof(part)) { fprintf(stderr, "FATAL: bad part\n"); abort(); }
      if (n == 0) {
        finish(streaming[i].first, r);
        streaming.erase(streaming.begin() + i--);
        break;
      }
      r.body.append((char *)part, n);
    }
  }
}

void simYield() {
  if (inHandler || !running) return;
  inHandler = true;
  stream();
  pollfd p = {listener, POLLIN, 0};
  if (poll(&p, 1, 0) > 0) serveClient(accept(listener, 0, 0));
  inHandler = false;
}
void delay(unsigned ms) {
  simYield();
  usleep(ms * 1000);
}

int main(int, char **argv) {
  args = argv;
  signal(SIGPIPE, SIG_IGN);
  if (getenv("SIM_OUTPUTS")) chain = outputs = getenv("SIM_OUTPUTS");
  ESP.reset.reason = atoi(getenv("SIM_REASON") ?: "0");
  if (ESP.reset.reason != 4) ESP.reset.exccause = 28, ESP.reset.epc1 = 0x40201234;
  const char *rtcText = getenv("SIM_RTC");
  for (size_t i = 0; i < sizeof(ESP.rtcMemory); i++) {
    unsigned byteValue = rand();  // after a power cut
    if (rtcText) sscanf(rtcText + i * 2, "%2x", &byteValue);
    ESP.rtcMemory[i] = byteValue;
  }
  setup();
  mostAtOnce = 0;  // switching everything off after a power cut does not count
  listener = socket(AF_INET, SOCK_STREAM, 0);
  int yes = 1;
  setsockopt(listener, SOL_SOCKET, SO_REUSEADDR, &yes, sizeof(yes));
  fcntl(listener, F_SETFD, FD_CLOEXEC);
  sockaddr_in a = {};
  a.sin_family = AF_INET;
  a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
  a.sin_port = htons(atoi(getenv("SIM_PORT")));
  if (bind(listener, (sockaddr *)&a, sizeof(a)) || listen(listener, 64)) { perror("listen"); return 1; }
  running = true;
  for (;;) {
    loop();
    if (crashRequested) startAgain(2);
  }
}
