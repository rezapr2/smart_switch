#pragma once
#include <Arduino.h>
#include <vector>
enum { WIFI_AP, WIFI_AP_STA, WL_DISCONNECTED, WL_CONNECTED };
enum { WIFI_SCAN_FAILED = -2, WIFI_SCAN_RUNNING = -1 };
enum { ENC_TYPE_CCMP = 4, ENC_TYPE_NONE = 7 };
struct WiFiStub {
  std::string apName, apPassword, staName;
  int attempts = 0, givenUp = 0, guests = 0;
  bool routerFound = false, searching = false;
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
  void begin(const char *name, const char *) { staName = name; attempts++; searching = true; }
  bool disconnect(bool, bool) { givenUp++; searching = false; return true; }
  int softAPgetStationNum() { return guests; }
  // Looking for networks takes a while, or fails if `scanFails`.
  struct Network { const char *name; int rssi, encryption; };
  std::vector<Network> networks = {
      {"Neighbour", -80, ENC_TYPE_CCMP}, {"Router", -70, ENC_TYPE_CCMP}, {"", -30, ENC_TYPE_CCMP},
      {"Router", -40, ENC_TYPE_CCMP},    {"مودم \"خانه\"", -50, ENC_TYPE_CCMP}, {"Cafe", -60, ENC_TYPE_NONE}};
  bool scanFails = false, scanStarted = false;
  int scans = 0;
  uint32_t scanStart = 0;
  int scanNetworks(bool) { scans++; scanStarted = true; scanStart = millis(); return WIFI_SCAN_RUNNING; }
  int scanComplete() {
    if (!scanStarted || scanFails) return WIFI_SCAN_FAILED;
    return millis() - scanStart < 300 ? WIFI_SCAN_RUNNING : (int)networks.size();
  }
  void scanDelete() { scanStarted = false; }
  String SSID(int i) { return String(networks.at(i).name); }
  int RSSI(int i) { return networks.at(i).rssi; }
  int encryptionType(int i) { return networks.at(i).encryption; }
  int status() { return routerFound && searching ? WL_CONNECTED : WL_DISCONNECTED; }
};
extern WiFiStub WiFi;
