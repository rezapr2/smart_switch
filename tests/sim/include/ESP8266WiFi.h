#pragma once
#include <Arduino.h>
enum { WIFI_AP, WIFI_AP_STA, WL_DISCONNECTED, WL_CONNECTED };
struct WiFiStub {
  std::string apName, apPassword, staName;
  void persistent(bool) {}
  void mode(int) {}
  void softAPConfig(IPAddress, IPAddress, IPAddress) {}
  bool softAP(const String &name, const String &password = "") {
    size_t n = password.length();
    if (name.length() < 1 || name.length() > 32 || (n && (n < 8 || n > 64))) return false;
    apName = name.c_str();
    apPassword = password.c_str();
    return true;
  }
  IPAddress softAPIP() { return IPAddress(192, 168, 2, 1); }
  IPAddress localIP() { return IPAddress(); }
  void setAutoReconnect(bool) {}
  void begin(const char *name, const char *) { staName = name; }
  int status() { return WL_DISCONNECTED; }
};
extern WiFiStub WiFi;
