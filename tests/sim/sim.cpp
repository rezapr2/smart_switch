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
WireStub Wire;
fs::FS SPIFFS;

static char **args;
static int listener = -1;
static uint32_t skipped = 0;
static bool buttonDown = false, inHandler = false, running = false;
static int pins[20];
static std::string chain(64, '1'), outputs(64, '1');  // power-on state: worst case

static uint64_t realMs() {
  timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return t.tv_sec * 1000ULL + t.tv_nsec / 1000000;
}
uint32_t millis() { return (uint32_t)realMs() + skipped; }
void delayMicroseconds(unsigned) {}
void pinMode(int, int) {}
int digitalRead(int pin) { return pin == SW_Pin ? (buttonDown ? LOW : HIGH) : pins[pin]; }
void digitalWrite(int pin, int value) {
  bool rising = value && !pins[pin];
  pins[pin] = value;
  if (pin == SRCLK_Pin && rising) chain = std::string(1, pins[SER_Pin] ? '1' : '0') + chain.substr(0, 63);
  if (pin == RCLK_Pin && rising) outputs = chain;
}
void EspStub::restart() {
  setenv("SIM_RESTARTS", std::to_string(atoi(getenv("SIM_RESTARTS") ?: "0") + 1).c_str(), 1);
  setenv("SIM_OUTPUTS", outputs.c_str(), 1);
  std::string clock;
  for (int i = 0; i < 7; i++) clock += std::to_string(Wire.reg[i]) + " ";
  setenv("SIM_CLOCK", clock.c_str(), 1);
  close(listener);
  execv(args[0], args);
  abort();
}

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
static uint8_t bcd(int v) { return v / 10 * 16 + v % 10; }

static void control(AsyncWebServerRequest &r) {
  if (r.arg("skip").length()) skipped += atol(r.arg("skip").c_str());
  if (r.arg("button").length()) buttonDown = r.arg("button") == "1";
  if (r.arg("clock").length()) {
    int y, mo, d, h, m, s;
    if (sscanf(r.arg("clock").c_str(), "%d-%d-%d %d:%d:%d", &y, &mo, &d, &h, &m, &s) == 6) {
      uint8_t v[] = {bcd(s), bcd(m), bcd(h), 1, bcd(d), bcd(mo), bcd(y - 2000)};
      memcpy(Wire.reg, v, sizeof(v));
    }
    skipped += 1000;  // make the firmware read it now
  }
  r.send(200, "application/json", String("{\"outputs\":\"" + outputs + "\",\"ap\":\"" + WiFi.apName +
         "\",\"ap_password\":\"" + WiFi.apPassword + "\",\"sta\":\"" + WiFi.staName + "\",\"restarts\":" +
         (getenv("SIM_RESTARTS") ?: "0") + "}"));
}

static void dispatch(AsyncWebServerRequest &r) {
  if (r.path == "/__sim") return control(r);
  for (auto &route : server.routes)
    if (route.path == r.path && (route.methods & r.method)) return route.handler(&r);
  if (server.files.filter(&r) && r.path.find("..") == std::string::npos) {
    std::string name = r.path == "/" ? "/index.html" : r.path, extension = name.substr(name.find_last_of("./"));
    const char *type = extension == ".html" ? "text/html" : extension == ".js" ? "text/javascript"
                     : extension == ".css" ? "text/css" : "font/woff2";
    for (const char *suffix : {"", ".gz"}) {
      std::ifstream f(std::string(getenv("SIM_WWW")) + name + suffix, std::ios::binary);
      std::stringstream body;
      if (!f || !(body << f.rdbuf())) continue;
      r.send(200, type, "");
      r.body = body.str();
      if (*suffix) r.encoding = "Content-Encoding: gzip\r\n";
      return;
    }
  }
  server.notFound(&r);
}

static std::vector<std::pair<int, AsyncWebServerRequest>> streaming;

static void finish(int fd, const AsyncWebServerRequest &r) {
  std::string out = "HTTP/1.1 " + std::to_string(r.code) + " x\r\nContent-Type: " + r.type +
                    "\r\n" + r.encoding + "Connection: close\r\nContent-Length: " + std::to_string(r.body.size()) + "\r\n\r\n" + r.body;
  for (size_t at = 0; at < out.size();) {
    ssize_t n = write(fd, out.data() + at, out.size() - at);
    if (n <= 0) break;
    at += n;
  }
  close(fd);
}

static void serveClient(int fd) {
  timeval limit = {2, 0};
  setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &limit, sizeof(limit));
  std::string in;
  size_t end, length = 0;
  char buf[4096];
  while ((end = in.find("\r\n\r\n")) == std::string::npos || in.size() < end + 4 + length) {
    ssize_t n = read(fd, buf, sizeof(buf));
    if (n <= 0) { close(fd); return; }
    in.append(buf, n);
    end = in.find("\r\n\r\n");
    size_t h = strcasestr(in.c_str(), "\r\ncontent-length:") - in.c_str();
    if (end != std::string::npos && h < end) length = atoi(in.c_str() + h + 17);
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
  r.method = method == "POST" ? HTTP_POST : HTTP_GET;
  r.path = url.substr(0, url.find('?'));
  if (url.find('?') != std::string::npos) parseArgs(url.substr(url.find('?') + 1), r);
  if (length) parseArgs(in.substr(end + 4), r);

  dispatch(r);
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
  std::istringstream clock(getenv("SIM_CLOCK") ?: "");
  for (int i = 0, v; i < 7 && clock >> v; i++) Wire.reg[i] = v;
  setup();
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
  for (;;) loop();
}
