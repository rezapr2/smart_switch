#pragma once
#include <FS.h>
#include <map>
#include <vector>
#define RESPONSE_TRY_AGAIN ((size_t)0xFFFFFFFF)
enum { HTTP_GET = 1, HTTP_POST = 2, HTTP_ANY = 3 };
typedef std::function<size_t(uint8_t *, size_t, size_t)> Filler;

struct AsyncWebServerResponse {
  int code;
  std::string type, body, headers;
  void addHeader(const char *name, const char *value) { headers += std::string(name) + ": " + value + "\r\n"; }
};

class AsyncWebServerRequest {
 public:
  int verb = 0, code = 0, sends = 0;
  std::string path, type, body, responseHeaders;
  std::map<std::string, String> args, headers;  // header names are lower case
  String address;
  Filler filler;
  std::function<void()> disconnected;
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
  const String &url() const { return address; }
  size_t contentLength() const { return atol(header("Content-Length").c_str()); }
  const String &contentType() const { return header("Content-Type"); }
  int method() const { return verb; }
  void onDisconnect(std::function<void()> f) { disconnected = f; }
  void send(int c, const char *t, const String &b) { code = c; type = t; body = b.c_str(); sends++; }
  void sendChunked(const char *t, Filler f) { code = 200; type = t; filler = f; sends++; }
  AsyncWebServerResponse *beginResponse(int c, const char *t, const uint8_t *d, size_t n) {
    return new AsyncWebServerResponse{c, t, std::string((const char *)d, n), ""};
  }
  AsyncWebServerResponse *beginResponse(int c, const char *t, const char *b) {
    return new AsyncWebServerResponse{c, t, b, ""};
  }
  void send(AsyncWebServerResponse *r) {
    send(r->code, r->type.c_str(), "");
    body = r->body;
    responseHeaders = r->headers;
    delete r;
  }
};
typedef std::function<void(AsyncWebServerRequest *)> Handler;

typedef std::function<void(AsyncWebServerRequest *, uint8_t *, size_t, size_t, size_t)> BodyHandler;

struct AsyncWebHandler {
  virtual ~AsyncWebHandler() {}
  virtual bool canHandle(AsyncWebServerRequest *) const = 0;
  virtual void handleRequest(AsyncWebServerRequest *) = 0;
};

class AsyncWebServer {
 public:
  std::vector<AsyncWebHandler *> handlers;
  void addHandler(AsyncWebHandler *h) { handlers.push_back(h); }
  struct Route { std::string path; int methods; Handler handler; BodyHandler body; };
  std::vector<Route> routes;
  Handler notFound;
  explicit AsyncWebServer(int) {}
  void on(const char *p, int m, Handler h, std::nullptr_t = nullptr, BodyHandler b = nullptr) {
    routes.push_back({p, m, h, b});
  }
  void onNotFound(Handler h) { notFound = h; }
  void begin() {}
};
