#pragma once
#include <FS.h>
#include <map>
#include <vector>
#define RESPONSE_TRY_AGAIN ((size_t)0xFFFFFFFF)
enum { HTTP_GET = 1, HTTP_POST = 2, HTTP_ANY = 3 };
typedef std::function<size_t(uint8_t *, size_t, size_t)> Filler;

class AsyncWebServerRequest {
 public:
  int method = 0, code = 0, sends = 0;
  std::string path, type, body, encoding;
  std::map<std::string, String> args, headers;  // header names are lower case
  Filler filler;
  const String &get(const std::map<std::string, String> &m, std::string k) const {
    static const String empty;
    auto i = m.find(k);
    return i == m.end() ? empty : i->second;
  }
  const String &arg(const char *n) const { return get(args, n); }
  const String &header(const char *n) const {
    std::string k = n;
    std::transform(k.begin(), k.end(), k.begin(), ::tolower);
    return get(headers, k);
  }
  const String &host() const { return header("host"); }
  void send(int c, const char *t, const String &b) { code = c; type = t; body = b.c_str(); sends++; }
  void sendChunked(const char *t, Filler f) { code = 200; type = t; filler = f; sends++; }
};
typedef std::function<void(AsyncWebServerRequest *)> Handler;

struct StaticStub {
  std::function<bool(AsyncWebServerRequest *)> filter;
  StaticStub &setDefaultFile(const char *) { return *this; }
  StaticStub &setFilter(std::function<bool(AsyncWebServerRequest *)> f) { filter = f; return *this; }
};
class AsyncWebServer {
 public:
  struct Route { std::string path; int methods; Handler handler; };
  std::vector<Route> routes;
  Handler notFound;
  StaticStub files;
  explicit AsyncWebServer(int) {}
  void on(const char *p, int m, Handler h) { routes.push_back({p, m, h}); }
  StaticStub &serveStatic(const char *, fs::FS &, const char *) { return files; }
  void onNotFound(Handler h) { notFound = h; }
  void begin() {}
};
