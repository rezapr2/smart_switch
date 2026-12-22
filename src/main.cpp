// Gold Atlas smart home relay controller (ESP8266). See README.md.

#include <Arduino.h>
#include <EEPROM.h>
#include <ESP8266WiFi.h>
#include <FS.h>
#include <time.h>

#include <BearSSLHelpers.h>
#include <Updater.h>

#include <ArduinoJson.h>
#include <EDB.h>
#include <ESPAsyncTCP.h>
#include <ESPAsyncWebServer.h>

#include <functional>
#include <memory>
#include <numeric>
#include <vector>

#include "logic.h"
#include "ota_key.h"
#include "web_page.h"  // generated from web/

#define DEBUG 1
#define LOG(...) do { if (DEBUG) Serial.printf(__VA_ARGS__); } while (0)

// ---- Board ------------------------------------------------------------------

// Set by the "black" environment in platformio.ini.
#ifndef BLACK_BOARD
#define BLACK_BOARD 0
#endif

#if BLACK_BOARD
#define BOARD_NAME "black"
#else
#define BOARD_NAME "standard"
#endif

// Set by the "standard" environment: the touch panel, with four relays and the
// LEDs of its touch pads on the shift registers (see panelOutputs in logic.h).
// Otherwise the relays come in modules of 8, as many as the settings say.
#ifndef TOUCH_PANEL
#define TOUCH_PANEL 0
#endif

// Measured on the Rev 1.1 board with a multimeter (2026-12-22):
// U9 pin 14 (serial data) -> GPIO16, U9 pin 11 (shift clock) -> GPIO13,
// U9 pin 12 (latch) -> GPIO14. The previous 13/12/14 assignment was wrong.
const int SER_Pin = BLACK_BOARD ? 0 : 16;  // 74HC595 pin 14: serial data
const int RCLK_Pin = 14;                   // 74HC595 pin 12: latch
const int SRCLK_Pin = 13;                  // 74HC595 pin 11: shift clock
const int LED_Pin = 2;                     // active low, where there is a status light
const int SW_Pin = 3;                      // button to ground (shared with serial RX)

#if TOUCH_PANEL
// Outputs of the touch chip (TS04), by pad: low while the pad is touched. Traced on the
// board (pad -> CSn -> OUTn -> GPIO) and, for pads 1 and 3, checked by touching (2026-12-22).
// GPIO0 and GPIO2 also choose how the ESP8266 starts, so must not be low at power-on.
const int TOUCH_PINS[PANEL_RELAYS] = {5, 2, 4, 0};
const bool HAS_STATUS_LED = false;  // its pin, GPIO2, is pad 2's
#else
const bool HAS_STATUS_LED = true;
#endif

// ---- Settings ---------------------------------------------------------------

const int AUTO_OFF_RELAY = 8;  // this relay, where there is one, switches itself off...
const uint32_t AUTO_OFF_MS = 5UL * 60UL * 1000UL;  // ...after this long

const uint32_t RELAY_STEP_MS = 60;  // between switching one relay and the next
const size_t MAX_REQUEST = 4096;    // bytes, other than for updates
const size_t MAX_NETWORKS = 20;     // listed on the setup page

const unsigned long MAX_SCHEDULES = 113;
const unsigned long TABLE_SIZE = EDB_HEADER_SPAN + MAX_SCHEDULES * (sizeof(ScenarioEvent) + 3);
const char *const DB_FILE = "/db/schedules.db";
const char *const DB_TEMP_FILE = "/db/schedules.new";
const char *const DAMAGED_DB_FILE = "/db/schedules.bad";
const char *const OLD_DB_FILE = "/db/scenario.db";  // from before EDB 2.0
const char *const CONFIG_FILE = "/system/config.txt";
const char *const CONFIG_TEMP_FILE = "/system/config.new";
const char *const TZ_FILE = "/system/tz.txt";
const char *const TZ_TEMP_FILE = "/system/tz.new";

// NTP gives UTC; the device clock is local time (see the clock section).
// configTime takes three servers at a time, so ntp.day.ir is always used and
// the others take turns (see updateNtp).
const char *const NTP_POSIX_TZ = "UTC0";
const char *const NTP_SERVERS[] = {"ntp.day.ir", "pool.ntp.org", "time.nist.gov", "time.google.com"};
constexpr uint8_t NTP_SERVER_COUNT = sizeof(NTP_SERVERS) / sizeof(NTP_SERVERS[0]);

const IPAddress AP_IP(192, 168, 2, 1);
const IPAddress AP_SUBNET(255, 255, 255, 0);

struct Config {
  char anm[33];  // access point name
  char anp[64];  // access point password
  char wnm[33];  // home Wi-Fi name, empty if unused
  char wnp[65];  // home Wi-Fi password
  char acp[64];  // API access password, empty = open API
  char mbl[21];  // owner's mobile number
  int cmp;       // total relay modules
};

// SPIFFS is kept, despite its deprecation, so that devices already installed
// keep their settings and schedules when updated.
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wdeprecated-declarations"
fs::FS &storage = SPIFFS;
#pragma GCC diagnostic pop

// ---- State ------------------------------------------------------------------
//
// Web handlers run between (and, when flash access yields, during) the steps of
// loop(), and must not block. They only validate, update plain variables and
// queue work; loop() does everything involving flash, I2C or restarts.

AsyncWebServer server(80);
Config config = {};
bool configured = false;
bool storageReady = false;

bool relays[MAX_RELAYS] = {};       // as they should be
bool relaysShown[MAX_RELAYS] = {};  // as they are: follows `relays` one at a time
int relayCount = TOUCH_PANEL ? PANEL_RELAYS : RELAYS_PER_MODULE;
RestartState restartState;
uint32_t uptime = 0;  // seconds
uint32_t lowestHeap = UINT32_MAX;
volatile bool autoOffArmed = false;
volatile uint32_t autoOffStart = 0;

// The clock is local wall-clock time, kept by millis() and in RTC memory across
// restarts and updates (not power cuts).
uint32_t clockEpoch = 0;      // local time at clockSyncedAt, as if UTC
uint32_t clockSyncedAt = 0;   // millis() when the clock showed clockEpoch
bool clockValid = false;
int16_t clockTz = TZ_UNKNOWN;  // minutes east of UTC, for NTP
bool ntpStarted = false;
uint32_t lastNtpCheck = 0;
bool setClockPending = false;
uint32_t setClockEpoch = 0;
int16_t setClockTz = TZ_UNKNOWN;
bool setClockTzGiven = false;
bool saveTzPending = false;

bool saveConfigPending = false;
Config configToSave;
uint32_t saveConfigAt = 0;

bool scanPending = false;  // until loop() has finished looking for Wi-Fi networks
String networksJson;       // those found last, empty if it never worked

Button button;
WifiRetry wifiRetry;

// ---- Schedule storage -------------------------------------------------------

File dbFile;
bool dbReady = false;
bool scheduleExists[MAX_SCHEDULES + 1] = {};  // by id, so handlers need not read flash
volatile bool storageBusy = false;  // loop() is using flash: handlers must not

struct StorageLock {
  StorageLock() { storageBusy = true; }
  ~StorageLock() { storageBusy = false; }
};

void dbWrite(unsigned long address, const byte *data, unsigned int size) {
  if (!dbFile.seek(address, SeekSet)) return;
  dbFile.write(data, size);
  dbFile.flush();
}

void dbRead(unsigned long address, byte *data, unsigned int size) {
  memset(data, 0, size);
  if (dbFile.seek(address, SeekSet)) dbFile.read(data, size);
}

EDB db(&dbWrite, &dbRead);

enum ScheduleAction : uint8_t { SCHEDULE_ADD, SCHEDULE_UPDATE, SCHEDULE_DELETE, SCHEDULE_CLEAR };

struct ScheduleChange {
  ScheduleAction action;
  unsigned long id;
  ScenarioEvent event;
};

const uint8_t MAX_CHANGES = 8;
ScheduleChange changes[MAX_CHANGES];
volatile uint8_t changeCount = 0;

bool addSchedule(ScenarioEvent &event) {
  unsigned long id;
  if (db.appendRec(EDB_REC event, &id) != EDB_OK) return false;
  scheduleExists[id] = true;
  return true;
}

void deleteSchedule(unsigned long id) {
  db.deleteRec(id);
  scheduleExists[id] = false;
}

bool useDatabaseFile() {
  if (dbFile.size() < TABLE_SIZE || db.open(0) != EDB_OK ||
      db.recSize() != sizeof(ScenarioEvent) || db.limit() != MAX_SCHEDULES)
    return false;
  for (unsigned long id = 1; id <= MAX_SCHEDULES; id++) scheduleExists[id] = db.isLive(id);
  return true;
}

// The file gets its full size at once: EDB leaves gaps as it adds records, and
// SPIFFS cannot write past the end of a file.
bool createDatabaseFile(const char *path) {
  dbFile = storage.open(path, "w+");
  if (!dbFile) return false;
  const uint8_t zeros[64] = {};
  for (size_t left = TABLE_SIZE; left > 0;) {
    size_t count = std::min(left, sizeof(zeros));
    if (dbFile.write(zeros, count) != count) return false;
    left -= count;
  }
  return db.create(0, TABLE_SIZE, sizeof(ScenarioEvent)) == EDB_OK;
}

// Copies the schedules of the previous firmware. Returns false if they were
// readable but could not be stored.
bool importOldSchedules() {
  struct {
    uint8_t flag, padding[3];
    uint32_t count, recordSize, tableSize;
  } header;
  File file = storage.open(OLD_DB_FILE, "r");
  if (!file) return true;
  bool ok = true;
  if (file.read((uint8_t *)&header, sizeof(header)) == sizeof(header) && header.flag == EDB_FLAG &&
      header.recordSize == sizeof(ScenarioEvent) && header.count <= MAX_SCHEDULES) {
    for (uint32_t i = 0; i < header.count && ok; i++) {
      ScenarioEvent event;
      if (file.read((uint8_t *)&event, sizeof(event)) != sizeof(event)) break;
      ok = addSchedule(event);
    }
  }
  file.close();
  return ok;
}

// Copies whatever can still be read from a damaged database file.
bool rescueSchedules(const char *path) {
  struct __attribute__((packed)) {
    uint8_t status;
    ScenarioEvent event;
    uint16_t check;
  } slot;
  static_assert(sizeof(slot) == sizeof(ScenarioEvent) + 3, "must match EDB's layout");
  File file = storage.open(path, "r");
  if (!file) return false;
  bool ok = true;
  for (unsigned long i = 0; i < MAX_SCHEDULES && ok; i++) {
    if (!file.seek(EDB_HEADER_SPAN + i * sizeof(slot), SeekSet)) break;
    if (file.read((uint8_t *)&slot, sizeof(slot)) != sizeof(slot)) break;
    if (slot.status != EDB_SLOT_LIVE) continue;
    if (recordChecksum(&slot, offsetof(decltype(slot), check)) != slot.check) continue;
    ScenarioEvent event = slot.event;
    ok = addSchedule(event);
  }
  file.close();
  return ok;
}

// Puts a new database in place, which takes its real name once complete, so that
// losing power midway starts over.
bool replaceDatabase(const std::function<bool()> &fill) {
  memset(scheduleExists, 0, sizeof(scheduleExists));
  bool ok = createDatabaseFile(DB_TEMP_FILE) && fill();
  if (dbFile) dbFile.close();
  if (!ok) return false;
  if (storage.exists(DB_FILE)) {
    storage.remove(DAMAGED_DB_FILE);
    storage.rename(DB_FILE, DAMAGED_DB_FILE);
  }
  if (!storage.rename(DB_TEMP_FILE, DB_FILE)) return false;
  storage.remove(DAMAGED_DB_FILE);
  storage.remove(OLD_DB_FILE);
  return true;
}

// Returns false if there can be no schedules: the device still works without.
// Nothing is erased unless it has been copied first.
bool openDatabase() {
  if (storage.exists(DB_FILE)) {
    dbFile = storage.open(DB_FILE, "r+");
    if (!dbFile) return false;
    if (useDatabaseFile()) return true;
    LOG("The schedules are damaged, rescuing them\n");
    dbFile.close();
  }
  bool replaced = replaceDatabase([]() {
    if (storage.exists(DB_FILE)) return rescueSchedules(DB_FILE);
    if (storage.exists(DAMAGED_DB_FILE)) return rescueSchedules(DAMAGED_DB_FILE);  // interrupted
    return importOldSchedules();
  });
  if (!replaced) return false;
  dbFile = storage.open(DB_FILE, "r+");
  return dbFile && useDatabaseFile();
}

// Starts a new file, as EDB only marks the records of a cleared one as unused: they
// would come back if the file were damaged and rescued.
void clearSchedules() {
  dbFile.close();
  storage.remove(DB_FILE);
  storage.remove(DAMAGED_DB_FILE);
  dbReady = openDatabase();
}

void applyScheduleChanges() {
  while (changeCount > 0) {
    ScheduleChange change = changes[0];
    if (dbReady) {
      StorageLock lock;
      switch (change.action) {
        case SCHEDULE_ADD: addSchedule(change.event); break;
        case SCHEDULE_UPDATE: db.updateRec(change.id, EDB_REC change.event); break;
        case SCHEDULE_DELETE: deleteSchedule(change.id); break;
        case SCHEDULE_CLEAR: clearSchedules(); break;
      }
    }
    // Handlers may have queued more at the end during the flash access.
    for (uint8_t i = 1; i < changeCount; i++) changes[i - 1] = changes[i];
    changeCount = changeCount - 1;
  }
}

void setRelay(int index, bool on);
uint32_t deviceEpoch();

// Evaluates every schedule once per clock minute.
void runSchedules() {
  static uint32_t lastMinute = 0;
  if (!dbReady || !clockValid) return;
  uint32_t epoch = deviceEpoch();
  if (epoch / 60 == lastMinute) return;
  lastMinute = epoch / 60;
  uint32_t hhmm = epochToHhmm(epoch);

  StorageLock lock;
  for (unsigned long id = 1; id <= MAX_SCHEDULES; id++) {
    ScenarioEvent event;
    if (!scheduleExists[id] || db.readRec(id, EDB_REC event) != EDB_OK) continue;
    if (!isDue(event, epoch, hhmm)) continue;
    LOG("Running schedule %lu\n", id);
    for (int i = 0; i < relayCount; i++) {
      if (event.rl[i] == '\0') break;
      if (event.rl[i] == '1') setRelay(i, true);
      if (event.rl[i] == '0') setRelay(i, false);
    }
    if (runsOnlyOnce(event)) deleteSchedule(id);
  }
}

// ---- Relays -----------------------------------------------------------------

void setRelay(int index, bool on) {
  if (index < 0 || index >= relayCount) return;
  relays[index] = on;
  if (index == AUTO_OFF_RELAY - 1) {
    autoOffArmed = on;
    autoOffStart = millis();
  }
}

// In words, after the 128 bytes that the bootloader uses for updates.
const uint32_t RESTART_STATE_ADDRESS = 32;

bool diagHold = false;  // temporary output diagnostics; cleared by /diag?action=release

// Always shifts out every possible output, so none is left stale. The last one
// shifted out ends up first in the chain.
void writeRelays() {
  if (diagHold) return;
#if TOUCH_PANEL
  bool outputs[MAX_RELAYS];
  panelOutputs(relaysShown, outputs);  // the pad LEDs follow the relays as they switch
#else
  const bool *outputs = relaysShown;
#endif
  digitalWrite(RCLK_Pin, LOW);
  for (int i = MAX_RELAYS - 1; i >= 0; i--) {
    digitalWrite(SRCLK_Pin, LOW);
    digitalWrite(SER_Pin, outputs[i] ? HIGH : LOW);
    delayMicroseconds(1);
    digitalWrite(SRCLK_Pin, HIGH);
    delayMicroseconds(1);
  }
  digitalWrite(RCLK_Pin, HIGH);
  digitalWrite(SER_Pin, HIGH);  // on black boards this pin must be high for a restart to succeed
}

void saveRestartState() {
  memset(restartState.wanted, 0, sizeof(restartState.wanted));
  memset(restartState.shown, 0, sizeof(restartState.shown));
  for (int i = 0; i < MAX_RELAYS; i++) {
    restartState.wanted[i / 32] |= (uint32_t)relays[i] << i % 32;
    restartState.shown[i / 32] |= (uint32_t)relaysShown[i] << i % 32;
  }
  uint32_t elapsed = millis() - autoOffStart;
  restartState.autoOffLeft = autoOffArmed && elapsed < AUTO_OFF_MS ? AUTO_OFF_MS - elapsed : 0;
  seal(restartState);
  ESP.rtcUserMemoryWrite(RESTART_STATE_ADDRESS, (uint32_t *)&restartState, sizeof(restartState));
}

// The shift registers hold their outputs while the device restarts, so writing the
// same again goes unnoticed.
void resumeRelays() {
  ESP.rtcUserMemoryRead(RESTART_STATE_ADDRESS, (uint32_t *)&restartState, sizeof(restartState));
  const rst_info *reset = ESP.getResetInfoPtr();
  if (resume(restartState, reset->reason, reset->exccause, reset->epc1)) {
    for (int i = 0; i < MAX_RELAYS; i++) {
      relays[i] = restartState.wanted[i / 32] >> i % 32 & 1;
      relaysShown[i] = restartState.shown[i / 32] >> i % 32 & 1;
    }
    if (relays[AUTO_OFF_RELAY - 1]) {
      autoOffArmed = true;
      autoOffStart = millis() - (AUTO_OFF_MS - restartState.autoOffLeft);
    }
  }
  writeRelays();
  saveRestartState();
}

void updateRelays() {
  static uint32_t lastStep = 0, lastWrite = 0;
  uint32_t now = millis();
  if (autoOffArmed && now - autoOffStart >= AUTO_OFF_MS) setRelay(AUTO_OFF_RELAY - 1, false);

  int next = now - lastStep >= RELAY_STEP_MS ? nextRelayToSwitch(relays, relaysShown) : -1;
  if (next >= 0) {
    relaysShown[next] = relays[next];
    lastStep = now;
  } else if (now - lastWrite < 1000) {
    return;
  }
  // Also rewritten every second, in case electrical noise has changed an output.
  writeRelays();
  saveRestartState();
  lastWrite = now;
}

#if TOUCH_PANEL
TouchPad touchPads[PANEL_RELAYS];

// Each touch switches its pad's relay over.
void checkTouchPads() {
  for (int i = 0; i < PANEL_RELAYS; i++) {
    if (!touchPads[i].update(digitalRead(TOUCH_PINS[i]) == LOW, millis())) continue;
    LOG("Pad %d touched\n", i + 1);
    setRelay(i, !relays[i]);
  }
}
#endif

// ---- Clock ------------------------------------------------------------------
//
// There is no clock chip: the time comes from the phone (set_datetime) or from
// NTP when the home Wi-Fi has internet, and runs on millis() in between.

uint32_t deviceEpoch() {
  return clockValid ? clockEpoch + (millis() - clockSyncedAt) / 1000 : 0;
}

// In words, after the 128 bytes that the bootloader uses for updates.
const uint32_t CLOCK_STATE_ADDRESS = 48;

void saveClockState() {
  ClockState state = {};
  state.epoch = clockValid ? clockEpoch : 0;
  state.tz = clockTz;
  sealClock(state);
  ESP.rtcUserMemoryWrite(CLOCK_STATE_ADDRESS, (uint32_t *)&state, sizeof(state));
}

void clearClockState() {
  ClockState state;
  memset(&state, 0, sizeof(state));
  ESP.rtcUserMemoryWrite(CLOCK_STATE_ADDRESS, (uint32_t *)&state, sizeof(state));
}

void setClock(uint32_t epoch, uint32_t now) {
  clockEpoch = epoch;
  clockSyncedAt = now;
  clockValid = isValidEpoch(epoch);
  saveClockState();
}

// The time zone from the phone is kept in the file system so NTP still knows it
// after a power cut.
void saveTzFile() {
  if (!storageReady) return;
  StorageLock lock;
  char text[16];
  int length = snprintf(text, sizeof(text), "%d", (int)clockTz);
  File file = storage.open(TZ_TEMP_FILE, "w");
  if (!file) return;
  bool ok = file.write((const uint8_t *)text, length) == (size_t)length;
  file.close();
  if (ok) {
    storage.remove(TZ_FILE);
    ok = storage.rename(TZ_TEMP_FILE, TZ_FILE);
  }
  if (!ok) storage.remove(TZ_TEMP_FILE);
}

void loadClock() {
  if (storageReady) {
    File file = storage.open(TZ_FILE, "r");
    if (file) {
      char text[16] = {};
      size_t length = file.read((uint8_t *)text, sizeof(text) - 1);
      file.close();
      while (length > 0 && (text[length - 1] == '\n' || text[length - 1] == '\r' || text[length - 1] == ' '))
        text[--length] = '\0';
      int16_t tz;
      if (parseTimezone(text, tz)) clockTz = tz;
    }
  }
  if (!keepsRtc(ESP.getResetInfoPtr()->reason)) return;
  ClockState state = {};
  ESP.rtcUserMemoryRead(CLOCK_STATE_ADDRESS, (uint32_t *)&state, sizeof(state));
  if (!isClockIntact(state)) return;
  if (state.tz >= TZ_MIN && state.tz <= TZ_MAX) clockTz = (int16_t)state.tz;
  if (!isValidEpoch(state.epoch)) return;
  clockEpoch = state.epoch;
  clockSyncedAt = millis();
  clockValid = true;
}

bool readNtpUtc(uint32_t &epoch) {
  struct tm time;
  if (!getLocalTime(&time, 0)) return false;
  return dateTimeToEpoch(time.tm_year + 1900, time.tm_mon + 1, time.tm_mday, time.tm_hour, time.tm_min,
                         time.tm_sec, epoch);
}

void updateNtp(uint32_t now) {
  if (WiFi.status() != WL_CONNECTED) {
    ntpStarted = false;
    return;
  }
  if (!ntpStarted) {
    // The SDK holds at most three servers: keep ntp.day.ir and rotate the other two.
    static uint8_t ntpRotation = 0;
    const uint8_t first = 1 + ntpRotation % (NTP_SERVER_COUNT - 1);
    const uint8_t second = 1 + (ntpRotation + 1) % (NTP_SERVER_COUNT - 1);
    ntpRotation = (ntpRotation + 1) % (NTP_SERVER_COUNT - 1);
    configTime(NTP_POSIX_TZ, NTP_SERVERS[0], NTP_SERVERS[first], NTP_SERVERS[second]);
    ntpStarted = true;
    lastNtpCheck = now - 1000;  // ask on this pass
  }
  if (clockTz == TZ_UNKNOWN || now - lastNtpCheck < 1000) return;
  lastNtpCheck = now;
  uint32_t utc;
  if (!readNtpUtc(utc)) return;
  int64_t local = (int64_t)utc + (int64_t)clockTz * 60;
  if (local < EPOCH_MIN || local > EPOCH_MAX) return;
  int64_t difference = local - (int64_t)deviceEpoch();
  if (!clockValid || difference >= 2 || difference <= -2) setClock((uint32_t)local, now);
}

void updateClock() {
  uint32_t now = millis();
  if (setClockPending) {
    setClockPending = false;
    if (setClockTzGiven && setClockTz != clockTz) {
      clockTz = setClockTz;
      saveTzPending = true;
    }
    setClock(setClockEpoch, now);
  }
  if (clockValid) {
    uint32_t elapsed = now - clockSyncedAt;
    if (elapsed >= 1000) {
      uint32_t seconds = elapsed / 1000;
      clockEpoch += seconds;
      clockSyncedAt += seconds * 1000;
      if (!isValidEpoch(clockEpoch)) clockValid = false;
      saveClockState();
    }
  }
  updateNtp(now);
  if (saveTzPending) {
    saveTzPending = false;
    saveTzFile();
  }
}

// ---- Configuration ----------------------------------------------------------

bool hasLength(const char *s, size_t min, size_t max) {
  size_t length = strlen(s);
  return length >= min && length <= max;
}

bool readConfigFile(const char *path) {
  File file = storage.open(path, "r");
  if (!file) return false;
  JsonDocument doc;
  DeserializationError error = deserializeJson(doc, file);
  file.close();
  if (error) return false;

  Config c = {};
  strlcpy(c.anm, doc["anm"] | "", sizeof(c.anm));
  strlcpy(c.anp, doc["anp"] | "", sizeof(c.anp));
  strlcpy(c.wnm, doc["wnm"] | "", sizeof(c.wnm));
  strlcpy(c.wnp, doc["wnp"] | "", sizeof(c.wnp));
  strlcpy(c.acp, doc["acp"] | "", sizeof(c.acp));
  strlcpy(c.mbl, doc["mbl"] | "", sizeof(c.mbl));
  c.cmp = clampModules(doc["cmp"].as<long>());  // a string in older files
  if (strcmp(c.wnm, "no") == 0) c.wnm[0] = '\0';

  // Without a usable access point the device would be unreachable.
  if (!hasLength(c.anm, 1, 32) || !hasLength(c.anp, 8, 63)) return false;
  config = c;
  return true;
}

// Writes a new file before replacing the old one, so that losing power midway
// leaves one of the two readable.
bool writeConfigFile(const Config &c) {
  StorageLock lock;
  JsonDocument doc;
  doc["anm"] = c.anm;
  doc["anp"] = c.anp;
  if (c.wnm[0]) {
    doc["wnm"] = c.wnm;
    doc["wnp"] = c.wnp;
  }
  doc["acp"] = c.acp;
  doc["mbl"] = c.mbl;
  doc["cmp"] = c.cmp;

  File file = storage.open(CONFIG_TEMP_FILE, "w");
  if (!file) return false;
  size_t expected = measureJson(doc);
  size_t written = serializeJson(doc, file);
  file.close();
  if (written != expected) return false;
  storage.remove(CONFIG_FILE);
  return storage.rename(CONFIG_TEMP_FILE, CONFIG_FILE);
}

// A second copy of the settings, outside the file system in case that is damaged.
struct ConfigBackup {
  uint32_t magic;
  Config config;
  uint32_t check;
};
const uint32_t BACKUP_MAGIC = 0x53430000 + sizeof(Config);

bool readConfigBackup(Config &c) {
  ConfigBackup backup;
  EEPROM.begin(sizeof(backup));
  EEPROM.get(0, backup);
  EEPROM.end();
  if (backup.magic != BACKUP_MAGIC || backup.check != checksum(&backup.config, sizeof(Config))) return false;
  c = backup.config;
  return true;
}

bool writeConfigBackup(const ConfigBackup &backup) {
  StorageLock lock;
  EEPROM.begin(sizeof(backup));
  EEPROM.put(0, backup);
  return EEPROM.end();
}

bool writeConfigBackup(const Config &c) {
  return writeConfigBackup(ConfigBackup{BACKUP_MAGIC, c, checksum(&c, sizeof(c))});
}

// Formats the file system only on a device that has nothing to lose.
bool mountStorage(bool mayFormat) {
  storage.setConfig(SPIFFSConfig(false));  // by default, begin() formats after any failure
  for (int attempt = 0; attempt < 3; attempt++) {
    if (storage.begin()) return true;
    delay(100);
  }
  return mayFormat && storage.format() && storage.begin();
}

void loadConfig() {
  Config backup;
  bool hasBackup = readConfigBackup(backup);
  storageReady = mountStorage(!hasBackup);
  if (!storageReady) LOG("Could not mount the file system\n");

  if (storageReady && (readConfigFile(CONFIG_FILE) || readConfigFile(CONFIG_TEMP_FILE))) {
    configured = true;
    if (!hasBackup || memcmp(&backup, &config, sizeof(config)) != 0) writeConfigBackup(config);
  } else if (hasBackup) {
    LOG("Using the backup of the settings\n");
    configured = true;
    config = backup;
    if (storageReady) writeConfigFile(config);
  }
  if (configured && !TOUCH_PANEL) relayCount = config.cmp * RELAYS_PER_MODULE;  // the panel ignores cmp
}

void saveConfigIfRequested() {
  if (!saveConfigPending || millis() - saveConfigAt < 1500) return;  // let the reply go out
  saveConfigPending = false;
  bool saved = !storageReady || writeConfigFile(configToSave);
  if (saved) saved = writeConfigBackup(configToSave) || storageReady;
  if (!saved) {
    LOG("Could not save the configuration\n");
    return;
  }
  LOG("Configuration saved, restarting\n");
  ESP.restart();
}

void factoryReset() {
  LOG("Factory reset\n");
  writeConfigBackup(ConfigBackup{});
  clearClockState();
  clockValid = false;
  clockTz = TZ_UNKNOWN;
  setClockPending = false;
  saveTzPending = false;
  StorageLock lock;
  if (dbFile) dbFile.close();
  if (storageReady) {
    for (const char *file : {CONFIG_FILE, CONFIG_TEMP_FILE, DB_FILE, DB_TEMP_FILE, DAMAGED_DB_FILE, OLD_DB_FILE, TZ_FILE,
                             TZ_TEMP_FILE})
      storage.remove(file);
  } else {
    storage.format();
  }
  memset(relays, 0, sizeof(relays));
  saveRestartState();
  ESP.restart();
}

void checkButton() {
  switch (button.update(digitalRead(SW_Pin) == LOW, millis())) {
    case Button::RESTART: ESP.restart(); break;
    case Button::ERASE: factoryReset(); break;
    case Button::NONE: break;
  }
}

// ---- Firmware updates -------------------------------------------------------
//
// handleUpdateBody() stores an upload in spare flash as it arrives; loop() then
// checks its signature and, if good, restarts into it.

enum class UpdateState : uint8_t { IDLE, RECEIVING, CHECKING };

UpdateState updateState = UpdateState::IDLE;
AsyncWebServerRequest *updateRequest = nullptr;  // the upload in progress
uint32_t updateReceivedAt = 0;
String updateError;
uint32_t buildId = 0;

// The build tool stores a checksum of the firmware at this address within it.
const uint32_t BUILD_ID_ADDRESS = 4096 + 16 + 4;

// Signatures also cover the board's name, so that firmware for one kind of board
// is refused by the others. scripts/ota.py signs the same way.
class BoardHash : public BearSSL::HashSHA256 {
 public:
  void begin() override {
    static const char prefix[] = "smart-switch " BOARD_NAME "\n";
    HashSHA256::begin();
    HashSHA256::add(prefix, sizeof(prefix) - 1);
  }
  void add(const void *data, uint32_t size) override {
    HashSHA256::add(data, size);
    optimistic_yield(10000);  // a whole firmware takes a while
  }
};

void abandonUpdate(const String &error) {
  updateError = error;
  updateRequest = nullptr;
  updateState = UpdateState::IDLE;
  Update.end();  // incomplete, so this only discards it
  LOG("Update failed: %s\n", error.c_str());
}

void checkUpdate() {
  if (updateState != UpdateState::CHECKING || millis() - updateReceivedAt < 500) return;
  BearSSL::PublicKey key(OTA_PUBLIC_KEY);
  BoardHash hash;
  BearSSL::SigningVerifier verifier(&key);
  Update.runAsync(false);
  Update.installSignature(&hash, &verifier);
  bool ok = Update.end();
  Update.installSignature(nullptr, nullptr);
  if (ok) {
    LOG("Update accepted, restarting\n");
    ESP.restart();
  }
  abandonUpdate(Update.getErrorString());
}

// ---- Web API ----------------------------------------------------------------

void reply(AsyncWebServerRequest *request, int code, const String &text) {
  request->send(code, "text/plain", text);
}

bool isFromForeignWebPage(AsyncWebServerRequest *request) {
  const String &host = request->host();
  return isForeignWebPage(request->header("Origin").c_str(), host.c_str()) ||
         isForeignWebPage(request->header("Referer").c_str(), host.c_str());
}

bool hasAccessPassword(AsyncWebServerRequest *request) {
  return secretsMatch(config.acp, request->header("X-Access-Key").c_str()) ||
         secretsMatch(config.acp, request->arg("key").c_str());
}

// Replies and returns false if the request must not be carried out.
bool authorize(AsyncWebServerRequest *request) {
  if (config.acp[0]) {
    if (hasAccessPassword(request)) return true;
    reply(request, 401, "401: Access password required");
    return false;
  }
  if (isFromForeignWebPage(request)) {
    reply(request, 403, "403: Forbidden");
    return false;
  }
  return true;
}

void sendStatus(AsyncWebServerRequest *request) {
  char states[MAX_RELAYS + 1];
  for (int i = 0; i < relayCount; i++) states[i] = relays[i] ? '1' : '0';
  states[relayCount] = '\0';
  uint32_t elapsed = millis() - autoOffStart;

  JsonDocument doc;
  doc["relays"] = states;
  doc["count"] = relayCount;
  doc["auto_off"] = autoOffArmed && elapsed < AUTO_OFF_MS ? (AUTO_OFF_MS - elapsed) / 1000 : 0;
  doc["time"] = deviceEpoch();
  doc["time_valid"] = clockValid;
  doc["wifi"] = WiFi.status() == WL_CONNECTED;
  doc["ip"] = WiFi.localIP().toString();
  doc["heap"] = ESP.getFreeHeap();
  doc["heap_low"] = lowestHeap;
  doc["uptime"] = uptime;
  doc["restart_reason"] = ESP.getResetReason();
  doc["restarts"] = restartState.restarts;
  doc["crashes"] = restartState.crashes;
  if (restartState.crashes) {
    char crash[48];
    snprintf(crash, sizeof(crash), "reason %lu, exception %lu at 0x%08lx", (unsigned long)restartState.crashReason,
             (unsigned long)restartState.crashCause, (unsigned long)restartState.crashAddress);
    doc["last_crash"] = crash;
  }
  doc["storage_ok"] = storageReady && dbReady;
  String json;
  serializeJson(doc, json);
  request->send(200, "application/json", json);
}

void handleSetRelay(AsyncWebServerRequest *request, bool on) {
  const String &value = request->arg("value");
  LOG("Set relay %s %s\n", value.c_str(), on ? "on" : "off");
  if (value == "all") {
    for (int i = 0; i < relayCount; i++) setRelay(i, on);
  } else {
    int index = parseRelayIndex(value.c_str(), relayCount);
    if (index < 0) return reply(request, 400, "400: Invalid relay");
    setRelay(index, on);
  }
  reply(request, 200, "true");
}

void handleGetTime(AsyncWebServerRequest *request) {
  const String &type = request->arg("type");
  uint32_t epoch = deviceEpoch();
  if (type == "unix") {
    request->send(200, "application/json", String(epoch));
  } else if (type == "date") {
    int year, month, day, hour, minute, second;
    epochToDateTime(epoch, year, month, day, hour, minute, second);
    char text[32];
    snprintf(text, sizeof(text), "%d/%d/%d-%d:%d", year, month, day, hour, minute);
    request->send(200, "application/json", text);
  } else {
    reply(request, 400, "400: Invalid type");
  }
}

void handleSetTime(AsyncWebServerRequest *request) {
  uint32_t year, month, day, hour, minute, second = 0;
  bool ok = parseUint(request->arg("year").c_str(), 2099, year) &&
            parseUint(request->arg("month").c_str(), 12, month) &&
            parseUint(request->arg("day").c_str(), 31, day) &&
            parseUint(request->arg("hour").c_str(), 23, hour) &&
            parseUint(request->arg("minute").c_str(), 59, minute);
  if (ok && request->arg("second").length())
    ok = parseUint(request->arg("second").c_str(), 59, second);
  if (ok && year < 100) year += 2000;
  int16_t tz = TZ_UNKNOWN;
  const String &tzArg = request->arg("tz");
  bool tzGiven = tzArg.length() > 0;
  if (ok && tzGiven) ok = parseTimezone(tzArg.c_str(), tz);
  uint32_t epoch;
  if (!ok || !dateTimeToEpoch(year, month, day, hour, minute, second, epoch))
    return reply(request, 400, "400: Invalid date or time");
  setClockEpoch = epoch;
  setClockTz = tz;
  setClockTzGiven = tzGiven;
  setClockPending = true;
  reply(request, 200, "true");
}

void handleCommand(AsyncWebServerRequest *request) {
  if (!authorize(request)) return;
  const String &action = request->arg("action");
  if (action == "set_on") handleSetRelay(request, true);
  else if (action == "set_off") handleSetRelay(request, false);
  else if (action == "get_status") sendStatus(request);
  else if (action == "get_device_time") handleGetTime(request);
  else if (action == "set_datetime") handleSetTime(request);
  else reply(request, 400, "400: Invalid Request");
}

bool diagPinAllowed(int pin) {
  return pin == 0 || pin == 2 || pin == 4 || pin == 5 || pin == 12 || pin == 13 || pin == 14 || pin == 15 || pin == 16;
}

int parseDiagPin(const String &text, int fallback) {
  if (!text.length()) return fallback;
  uint32_t pin;
  if (!parseUint(text.c_str(), 16, pin) || !diagPinAllowed((int)pin)) return -1;
  return (int)pin;
}

// Temporary diagnostics for finding the shift register wiring or power problem.
void handleDiag(AsyncWebServerRequest *request) {
  if (!authorize(request)) return;
  const String &action = request->arg("action");
  if (action == "read") {
    // With tx=1, TX (GPIO1) is made an input first: no more log output until a restart.
    if (request->arg("tx") == "1") pinMode(1, INPUT_PULLUP);
    static const int pins[] = {0, 1, 2, 3, 4, 5, 9, 10, 12, 13, 14, 15, 16};
    char json[256];
    size_t n = snprintf(json, sizeof(json), "{");
    for (int pin : pins)
      if (n < sizeof(json) - 1)
        n += snprintf(json + n, sizeof(json) - n, "%s\"%d\":%d", pin == 0 ? "" : ",", pin, digitalRead(pin));
    if (n < sizeof(json) - 1) snprintf(json + n, sizeof(json) - n, ",\"a0\":%d}", analogRead(A0));
    request->send(200, "application/json", json);
    return;
  }
  if (action == "broadcast") {
    // Temporary: drives every candidate pin so the shift register fills and latches
    // without knowing which pin is data, clock or latch.
    static const int pins[] = {0, 2, 4, 5, 12, 13, 14, 15, 16};
    bool level = request->arg("level") != "0";
    diagHold = true;
    for (int pin : pins) {
      pinMode(pin, OUTPUT);
      digitalWrite(pin, level ? HIGH : LOW);
    }
    delay(5);
    for (int pass = 0; pass < 3; pass++)
      for (int pin : pins)
        for (int k = 0; k < 16; k++) {
          digitalWrite(pin, level ? LOW : HIGH);
          delayMicroseconds(2);
          digitalWrite(pin, level ? HIGH : LOW);
          delayMicroseconds(2);
        }
    reply(request, 200, "true");
    return;
  }
  if (action == "release") {
    diagHold = false;
    for (int pin : {0, 4, 5, 12, 13, 14, 15, 16})
      if (pin != SER_Pin && pin != RCLK_Pin && pin != SRCLK_Pin) pinMode(pin, INPUT);
    pinMode(SER_Pin, OUTPUT);
    pinMode(RCLK_Pin, OUTPUT);
    pinMode(SRCLK_Pin, OUTPUT);
    writeRelays();
    reply(request, 200, "true");
    return;
  }
  if (action == "setcmp") {
    // Temporary: correct the saved relay-module count without the setup wizard.
    uint32_t modules;
    const String &value = request->arg("value");
    if (!parseUint(value.c_str(), MAX_MODULES, modules) || modules < 1)
      return reply(request, 400, "400: Invalid count");
    configToSave = config;
    configToSave.cmp = (int)modules;
    saveConfigAt = millis();
    saveConfigPending = true;
    reply(request, 200, "true");
    return;
  }
  if (action == "shift") {
    int dataPin = parseDiagPin(request->arg("data"), SER_Pin);
    int latchPin = parseDiagPin(request->arg("latch"), RCLK_Pin);
    int clockPin = parseDiagPin(request->arg("clock"), SRCLK_Pin);
    if (dataPin < 0 || latchPin < 0 || clockPin < 0 ||
        dataPin == latchPin || dataPin == clockPin || latchPin == clockPin)
      return reply(request, 400, "400: Invalid pin");
    uint32_t delayUs = 1;
    if (request->arg("delay_us").length() && !parseUint(request->arg("delay_us").c_str(), 1000, delayUs))
      return reply(request, 400, "400: Invalid delay");
    const String &bits = request->arg("bits");
    if (bits.length() > MAX_RELAYS) return reply(request, 400, "400: Too many bits");
    diagHold = true;
    pinMode(dataPin, OUTPUT);
    pinMode(latchPin, OUTPUT);
    pinMode(clockPin, OUTPUT);
    digitalWrite(latchPin, LOW);
    for (int i = MAX_RELAYS - 1; i >= 0; i--) {
      bool on = i < (int)bits.length() && bits[i] == '1';
      digitalWrite(clockPin, LOW);
      digitalWrite(dataPin, on ? HIGH : LOW);
      delayMicroseconds(delayUs);
      digitalWrite(clockPin, HIGH);
      delayMicroseconds(delayUs);
    }
    digitalWrite(latchPin, HIGH);
    digitalWrite(dataPin, HIGH);
    reply(request, 200, "true");
    return;
  }
  reply(request, 400, "400: Invalid Request");
}

String scheduleToJson(unsigned long id, const ScenarioEvent &event) {
  char relaysText[MAX_RELAYS + 1];
  int n = 0;
  for (; n < MAX_RELAYS && event.rl[n]; n++)
    relaysText[n] = event.rl[n] == '0' || event.rl[n] == '1' ? event.rl[n] : 'x';
  relaysText[n] = '\0';
  char json[160];
  snprintf(json, sizeof(json), "{\"id\":%lu,\"rt\":%lu,\"tp\":%d,\"rp\":%d,\"rl\":\"%s\"}", id,
           (unsigned long)event.rt, event.tp, event.rp, relaysText);
  return json;
}

// Streams the list: a full table would not fit in memory.
void sendAllSchedules(AsyncWebServerRequest *request) {
  struct Progress {
    unsigned long next = 1;
    bool any = false;
    String text = "[";
    size_t sent = 0;
    bool finished = false;
  };
  auto progress = std::make_shared<Progress>();
  request->sendChunked("application/json", [progress](uint8_t *buffer, size_t size, size_t) -> size_t {
    Progress &p = *progress;
    size_t filled = 0;
    while (filled < size) {
      if (p.sent == p.text.length()) {
        if (p.finished) break;
        if (storageBusy) return filled ? filled : RESPONSE_TRY_AGAIN;
        p.text = "";
        p.sent = 0;
        if (p.next > MAX_SCHEDULES) {
          p.text = "]";
          p.finished = true;
          continue;
        }
        unsigned long id = p.next++;
        ScenarioEvent event;
        if (!scheduleExists[id] || db.readRec(id, EDB_REC event) != EDB_OK) continue;
        if (p.any) p.text = ",";
        p.text += scheduleToJson(id, event);
        p.any = true;
      }
      size_t count = std::min(size - filled, (size_t)p.text.length() - p.sent);
      memcpy(buffer + filled, p.text.c_str() + p.sent, count);
      filled += count;
      p.sent += count;
    }
    return filled;
  });
}

void handleDb(AsyncWebServerRequest *request) {
  if (!authorize(request)) return;
  if (!dbReady || changeCount >= MAX_CHANGES) return reply(request, 503, "503: Busy, try again");

  const String &action = request->arg("action");
  if (action == "selectAll") return sendAllSchedules(request);
  if (action == "countRecords") return reply(request, 200, String(db.count()));
  if (action == "recordLimit") return reply(request, 200, String(MAX_SCHEDULES));

  ScheduleChange change = {};
  bool needsId = false, needsEvent = false;
  if (action == "appendScenario") {
    change.action = SCHEDULE_ADD;
    needsEvent = true;
  } else if (action == "updateOneRecord") {
    change.action = SCHEDULE_UPDATE;
    needsId = needsEvent = true;
  } else if (action == "deleteOneRecord") {
    change.action = SCHEDULE_DELETE;
    needsId = true;
  } else if (action == "deleteAll") {
    change.action = SCHEDULE_CLEAR;
  } else if (action == "selectRec") {
    needsId = true;
  } else {
    return reply(request, 400, "400: Invalid Request");
  }

  if (needsId) {
    uint32_t id;
    if (!parseUint(request->arg("id").c_str(), MAX_SCHEDULES, id) || !scheduleExists[id])
      return reply(request, 404, "404: No such schedule");
    change.id = id;
  }
  if (action == "selectRec") {
    if (storageBusy) return reply(request, 503, "503: Busy, try again");
    if (db.readRec(change.id, EDB_REC change.event) != EDB_OK)
      return reply(request, 404, "404: No such schedule");
    return request->send(200, "application/json", scheduleToJson(change.id, change.event));
  }
  if (needsEvent &&
      !parseScenario(request->arg("rt").c_str(), request->arg("tp").c_str(),
                     request->arg("rp").c_str(), request->arg("rl").c_str(), change.event))
    return reply(request, 400, "400: Invalid schedule");
  if (change.action == SCHEDULE_ADD && db.count() + changeCount >= MAX_SCHEDULES)
    return reply(request, 409, "409: Too many schedules");

  changes[changeCount] = change;
  changeCount = changeCount + 1;
  reply(request, 200, "true");
}

// Copies a form field. Returns false if it does not fit the length limits.
bool readField(AsyncWebServerRequest *request, const char *name, char *out, size_t min, size_t max) {
  const String &value = request->arg(name);
  if (value.length() < min || value.length() > max) return false;
  strlcpy(out, value.c_str(), max + 1);
  return true;
}

void handleConfigSave(AsyncWebServerRequest *request) {
  if (configured && !(config.acp[0] && hasAccessPassword(request)))
    return reply(request, 403, "403: Already configured");
  if (isFromForeignWebPage(request)) return reply(request, 403, "403: Forbidden");
  if (saveConfigPending) return reply(request, 503, "503: Already saving");

  Config c = {};
  uint32_t modules = 1;
  const String &cmp = request->arg("cmp");
  const char *invalid = nullptr;
  if (!readField(request, "anm", c.anm, 1, 32)) invalid = "anm";
  else if (!readField(request, "anp", c.anp, 8, 63)) invalid = "anp";
  else if (!readField(request, "wnm", c.wnm, 0, 32)) invalid = "wnm";
  else if (!readField(request, "wnp", c.wnp, 0, 64)) invalid = "wnp";
  else if (!readField(request, "mbl", c.mbl, 0, 20)) invalid = "mbl";
  else if (cmp.length() && (!parseUint(cmp.c_str(), MAX_MODULES, modules) || modules < 1)) invalid = "cmp";
  else if (!readField(request, "acp", c.acp, request->arg("open") == "1" ? 0 : 8, 63)) invalid = "acp";
  if (invalid) return reply(request, 400, String("invalid:") + invalid);

  if (request->arg("open") == "1") c.acp[0] = '\0';
  c.cmp = (int)modules;
  configToSave = c;
  saveConfigAt = millis();
  saveConfigPending = true;
  reply(request, 200, "true");
}

// Lists the Wi-Fi networks in reach, for the setup page. Replies 202 while still looking.
void handleNetworks(AsyncWebServerRequest *request) {
  if (configured) return reply(request, 403, "403: Already configured");
  if (isFromForeignWebPage(request)) return reply(request, 403, "403: Forbidden");
  if (!networksJson.length() || request->arg("refresh") == "1") scanPending = true;
  if (scanPending) return reply(request, 202, "202: Searching");
  request->send(200, "application/json", networksJson);
}

bool authorizeUpdate(AsyncWebServerRequest *request) {
  if (config.acp[0]) return authorize(request);
  reply(request, 403, "403: Updates need a device with an access password");
  return false;
}

void handleUpdateBody(AsyncWebServerRequest *request, uint8_t *data, size_t size, size_t index, size_t total) {
  if (index == 0 && updateState == UpdateState::IDLE && config.acp[0] && hasAccessPassword(request)) {
    LOG("Receiving an update of %u bytes\n", (unsigned)total);
    updateState = UpdateState::RECEIVING;
    updateRequest = request;
    updateError = "";
    request->onDisconnect([request]() {
      if (request == updateRequest) abandonUpdate("Upload interrupted");
    });
    Update.runAsync(true);
    Update.clearError();
    Update.begin(total);
  }
  if (request == updateRequest) Update.write(data, size);  // does nothing after an error
}

// Called at the end of an upload. Refused ones get their reply here as well.
void handleUpdate(AsyncWebServerRequest *request) {
  if (!authorizeUpdate(request)) return;
  if (request != updateRequest) {
    if (updateState != UpdateState::IDLE) return reply(request, 503, "503: Already updating");
    return reply(request, 400, "400: No firmware received");
  }
  if (Update.hasError() || !Update.isRunning() || !Update.isFinished()) {
    abandonUpdate(Update.hasError() ? Update.getErrorString() : String("Incomplete upload"));
    return reply(request, 400, "400: " + updateError);
  }
  updateRequest = nullptr;
  updateReceivedAt = millis();
  updateState = UpdateState::CHECKING;
  reply(request, 202, "true");
}

void handleUpdateStatus(AsyncWebServerRequest *request) {
  if (!authorizeUpdate(request)) return;
  char build[9];
  snprintf(build, sizeof(build), "%08lx", (unsigned long)buildId);
  JsonDocument doc;
  doc["board"] = BOARD_NAME;
  doc["build"] = build;
  doc["updating"] = updateState != UpdateState::IDLE;
  doc["error"] = updateError.c_str();
  String json;
  serializeJson(doc, json);
  request->send(200, "application/json", json);
}

void handleOther(AsyncWebServerRequest *request) {
  const String &url = request->url();
  for (const WebFile &file : WEB_FILES) {
    if (request->method() != HTTP_GET || !(url == file.path)) continue;
    AsyncWebServerResponse *response = request->beginResponse(200, file.type, file.data, file.size);
    if (file.gzip) response->addHeader("Content-Encoding", "gzip");
    response->addHeader("Cache-Control", "no-cache");
    return request->send(response);
  }
  reply(request, 404, "404: Not found");
}

// Refuses large requests without storing them: they could use up the memory.
class LargeRequestHandler : public AsyncWebHandler {
 public:
  bool canHandle(AsyncWebServerRequest *request) const override {
    bool isUpdate = request->url() == "/update" && request->contentType() == "application/octet-stream";
    return request->contentLength() > MAX_REQUEST && !isUpdate;
  }
  void handleRequest(AsyncWebServerRequest *request) override {
    reply(request, 413, "413: Request too large");
  }
};

void startServer() {
  server.addHandler(new LargeRequestHandler());  // first, to see every request
  server.on("/config", HTTP_GET, [](AsyncWebServerRequest *request) {
    request->send(200, "application/json", configured ? "1" : "0");
  });
  server.on("/configsave", HTTP_POST, handleConfigSave);
  server.on("/networks", HTTP_GET, handleNetworks);
  server.on("/command", HTTP_ANY, handleCommand);
  server.on("/diag", HTTP_ANY, handleDiag);
  server.on("/db", HTTP_ANY, handleDb);
  server.on("/heap", HTTP_GET, [](AsyncWebServerRequest *request) {
    if (authorize(request)) reply(request, 200, String(ESP.getFreeHeap()));
  });
  server.on("/update", HTTP_GET, handleUpdateStatus);
  server.on("/update", HTTP_POST, handleUpdate, nullptr, handleUpdateBody);
  server.onNotFound(handleOther);
  server.begin();
}

// ---- Main -------------------------------------------------------------------

void startWifi() {
  bool joinHomeWifi = configured && config.wnm[0];
  WiFi.persistent(false);
  WiFi.mode(joinHomeWifi ? WIFI_AP_STA : WIFI_AP);
  WiFi.softAPConfig(AP_IP, AP_IP, AP_SUBNET);
  bool started;
  if (configured) {
    started = WiFi.softAP(config.anm, config.anp);
  } else {
    started = WiFi.softAP("GoldAtlas_" + String(ESP.getChipId()));  // open, for setup
  }
  LOG("Access point %s at %s\n", started ? "started" : "FAILED", WiFi.softAPIP().toString().c_str());
  if (joinHomeWifi) {
    WiFi.setAutoReconnect(false);  // see updateWifi()
  }
}

void updateWifi() {
  if (!configured || !config.wnm[0]) return;
  bool connected = WiFi.status() == WL_CONNECTED;
  switch (wifiRetry.update(connected, WiFi.softAPgetStationNum() > 0, millis())) {
    case WifiRetry::CONNECT: WiFi.begin(config.wnm, config.wnp); break;  // in the background
    case WifiRetry::GIVE_UP: WiFi.disconnect(false, false); break;       // stops it from searching
    case WifiRetry::NONE: break;
  }
}

// Keeps the results of a scan: strongest first, and each name once, as several
// access points can share one.
void storeNetworks(int count) {
  std::vector<int> order(count);
  std::iota(order.begin(), order.end(), 0);
  std::sort(order.begin(), order.end(), [](int a, int b) { return WiFi.RSSI(a) > WiFi.RSSI(b); });

  JsonDocument doc;
  JsonArray list = doc.to<JsonArray>();
  for (int i : order) {
    if (list.size() >= MAX_NETWORKS) break;
    String name = WiFi.SSID(i);
    bool skip = !name.length();  // hidden
    for (JsonObject other : list) skip = skip || strcmp(other["name"] | "", name.c_str()) == 0;
    if (skip) continue;
    JsonObject network = list.add<JsonObject>();
    network["name"] = name.c_str();
    network["open"] = WiFi.encryptionType(i) == ENC_TYPE_NONE;
  }
  String json;
  serializeJson(doc, json);
  networksJson = json;
}

void scanNetworksIfRequested() {
  static bool scanning = false;
  if (!scanPending) return;
  if (!scanning) {
    scanning = true;
    WiFi.scanNetworks(true);  // in the background
    return;
  }
  int count = WiFi.scanComplete();
  if (count == WIFI_SCAN_RUNNING) return;
  if (count >= 0) storeNetworks(count);
  else LOG("Could not look for Wi-Fi networks\n");
  WiFi.scanDelete();
  scanning = false;
  scanPending = false;
}

void updateStatistics() {
  static uint32_t last = 0;
  lowestHeap = std::min(lowestHeap, (uint32_t)ESP.getFreeHeap());
  if (millis() - last < 1000) return;
  last += 1000;
  if (++uptime == 60) restartState.recentCrashes = 0;
}

void updateLed() {
  if (!HAS_STATUS_LED) return;
  static bool started = false;
  bool on = false;
  if (button.isErasing(millis())) {
    on = millis() / 100 % 2;
  } else if (!started) {
    on = millis() / 400 % 2 == 0;
    started = millis() > 4000;
  }
  digitalWrite(LED_Pin, on ? LOW : HIGH);
}

void setup() {
  digitalWrite(RCLK_Pin, LOW);
  pinMode(SER_Pin, OUTPUT);
  pinMode(RCLK_Pin, OUTPUT);
  pinMode(SRCLK_Pin, OUTPUT);
  resumeRelays();  // before anything slow

  Serial.begin(115200, SERIAL_8N1, SERIAL_TX_ONLY);  // RX is the button pin
  if (HAS_STATUS_LED) {
    pinMode(LED_Pin, OUTPUT);
    digitalWrite(LED_Pin, LOW);
  }
  pinMode(SW_Pin, INPUT_PULLUP);
#if TOUCH_PANEL
  for (int pin : TOUCH_PINS) pinMode(pin, INPUT_PULLUP);
#endif

  loadConfig();
  for (int i = relayCount; i < MAX_RELAYS; i++) relays[i] = false;
  if (AUTO_OFF_RELAY > relayCount) autoOffArmed = false;  // its timer may have come through a restart
  dbReady = storageReady && openDatabase();
  if (!dbReady) LOG("Could not open the schedules\n");
  LOG("\n%s, %d relays, %lu schedules\n", configured ? "Configured" : "Not configured", relayCount,
      dbReady ? db.count() : 0UL);

  ESP.flashRead(BUILD_ID_ADDRESS, &buildId, sizeof(buildId));
  loadClock();
  startWifi();
  startServer();
}

void loop() {
  checkButton();
#if TOUCH_PANEL
  checkTouchPads();
#endif
  updateClock();
  applyScheduleChanges();
  runSchedules();
  updateRelays();
  saveConfigIfRequested();
  checkUpdate();
  updateWifi();
  scanNetworksIfRequested();
  updateStatistics();
  updateLed();
  delay(2);
}
