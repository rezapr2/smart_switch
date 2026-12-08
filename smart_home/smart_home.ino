#include <ESP8266WiFi.h>
#include <ArduinoJson.h>
#include <DNSServer.h>
#include "ESPAsyncTCP.h"
#include "ESPAsyncWebServer.h"

// Include the mDNS library
#include <ESP8266mDNS.h> 

// TaskScheduler Library
#include <TaskScheduler.h>

// SPIFFS Library
#include <FS.h>

//DataBase Library
#include "Arduino.h"
#include <EDB.h>
#define TABLE_SIZE 8192
#define RECORDS_TO_CREATE 10


// int Timer for light 5 min
int timerEN = 0;
#define TIMER_INTERVAL_MS       1000
#include "ESP8266TimerInterrupt.h"
volatile bool statusLed = false;
volatile uint32_t lastMillis = 0;
ESP8266Timer ITimer;



const char* db_name = "/db/scenario.db";
File dbFile;
struct ScenarioEvent {
  unsigned int rt; // RunTime ScenarioEvent (unix in type1 and hourminute in type2)
  short int tp; // ScenarioEvent Type (1 run once in future && 2 run reaptly)
  short int rp; // ScenarioEvent Repeat Type (0 once & 1 daily)
  char rl[64]; // ScenarioEvent Relays Status
}
scenarioEvent;

// RTC 
#include <Wire.h>
#include <Sodaq_DS3231.h> 
DateTime now; 
unsigned int currentunix;
unsigned short int currenttime;

// Used Pins 
const int SER_Pin = 13;   //pin 14 on the 75HC595 DS SER (Serial Input) // در بردهای مشکی 0 است
const int RCLK_Pin = 12;  //pin 12 on the 75HC595 RCLK (Register Clock / Latch)
const int SRCLK_Pin = 14; //pin 11 on the 75HC595 SRCLK (Shift Register Clock)
const int LED_Pin = 2; //pin to led (active on low)
const int SW_Pin = 3; //pin from swich key for custom commands

// Relay Variables
int RL_MDL = 1; // Relay Modules Count
int RL_NUM = 8; // Relays Count


// Global Config variables
struct Config
{
  char anm[64];
  char anp[64];
  char wnm[64];
  char wnp[64];
  char registers[64];
  int cmp;
};
bool timeconfig = false;
bool configed = false;
IPAddress local_IP(192, 168, 2, 1);
IPAddress gateway(192, 168, 2, 1);
IPAddress subnet(255, 255, 255, 0);
const char *configfile = "/system/config.txt";
Config config; // <- global configuration object

//Serial Output
#define DEBUG 1

// Create AsyncWebServer object on port 80
AsyncWebServer server(80);


// Reset Switch Varibles
unsigned long swnowMillis;
unsigned long pushedMillis;
byte currentButtonState;
long debouncing_time = 50; //Debouncing Time in Milliseconds
volatile unsigned long last_micros;
boolean previousState = HIGH;
 
// Checks if switch was pressed, run custom commands
ICACHE_RAM_ATTR void detectsSWpressed() {
  currentButtonState = digitalRead(SW_Pin);
  swnowMillis = millis();  //get the current "time" 
  if(((long)(micros() - last_micros) >= debouncing_time * 1000) && (currentButtonState != previousState)) {
    if (currentButtonState == LOW ){
        Serial.println("SW Pressed!!!");
        pushedMillis = swnowMillis;
    }
    else{
      if (swnowMillis - pushedMillis < 10000) 
      {
           Serial.println("Reset device");
           ESP.restart();
      }
      else{
           Serial.println("Restart Factory");
           ResetFactory();
      }
    } 
    previousState = currentButtonState;          // store switch state
    last_micros = micros();
  }
     
}

// The read and write handlers for using the SPIFFS Library
inline void writer (unsigned long address, const byte* data, unsigned int recsize) {
  dbFile.seek(address, SeekSet);
  dbFile.write(data, recsize);
  dbFile.flush();
}
inline void reader (unsigned long address, byte* data, unsigned int recsize) {
  dbFile.seek(address, SeekSet);
  dbFile.read(data, recsize);
}
EDB db(&writer, &reader);


// Callback methods prototypes
void runledCallback();
void runscenarioCallback();
void scenarioloopCallback();
void updateDdnsCallback();
void setregloopCallback();
void writeRegisters();
//Tasks
Scheduler runner;
Task runled(400, 10, &runledCallback, &runner,true);
Task runscenario(TASK_MINUTE, TASK_FOREVER , &runscenarioCallback, &runner,false);
Task updateDdns(TASK_MINUTE, TASK_FOREVER , &updateDdnsCallback, &runner,false);
Task scenarioloop(TASK_IMMEDIATE , 50, &scenarioloopCallback, &runner);
Task setregloop(TASK_IMMEDIATE , 50, &setregloopCallback, &runner, false, NULL , &writeRegisters);
void updateDdnsCallback(){
  if (DEBUG == 1)Serial.println("Update IP");
  
}
void runscenarioCallback() {
    if (DEBUG == 1)Serial.println("Run Scenario Callback");
    get_current_time();
    scenarioloop.restart();

}

void setregloopCallback() {
    int i = setregloop.getRunCounter() -1;
    if(scenarioEvent.rl[i] == '1'){
            setRegisterPin(i, 1);
            if (DEBUG == 1)Serial.println("set on");
    }
    if(scenarioEvent.rl[i] == '0'){
            setRegisterPin(i, 0);
    } 
}

void scenarioloopCallback() {
    if (DEBUG == 1)Serial.println("scenarioloopCallback");
    int i = scenarioloop.getRunCounter();


       
        EDB_Status result = db.readRec(i, EDB_REC scenarioEvent);
        if (result == EDB_OK)
        {
            if(scenarioEvent.tp == 1){
                if(currentunix >= scenarioEvent.rt){
                  Serial.println(F("run unix scenario"));
                  /* Copies contents of scenarioEvent.rl to config.registers */
                  setregloop.restart();
                  deleteOneRecord(i);
                }
            }
            if(scenarioEvent.tp == 2){
                if((currenttime >= scenarioEvent.rt) && (currenttime-scenarioEvent.rt <= 1)){
                  Serial.println(F("run time scenario"));
                  /* Copies contents of scenarioEvent.rl to config.registers */
                  setregloop.restart();
                  if(scenarioEvent.rp == 0){
                    deleteOneRecord(i);
                  }
                }
            }
            
        }
        else printError(result);

}

void runledCallback() {
    digitalWrite(LED_Pin, !(digitalRead(LED_Pin)));  //Invert Current State of LED  
    if (runled.isLastIteration()) {
        digitalWrite(LED_Pin, HIGH);
    }
}

void ICACHE_RAM_ATTR TimerHandler()
{
  static bool started = false;

  if (!started)
  {
    started = true;
  }
if(timerEN == 1){
  if(lastMillis == 0){
    timerEN = 0 ;
    setOutputsOn("8", LOW);
  }
  Serial.println(lastMillis);
  lastMillis = lastMillis - 1;
}
}


void setup()
{
  // put your setup code here, to run once:
  Serial.begin(115200);
  delay(10);

  
  
  pinMode(SER_Pin, OUTPUT);
  pinMode(RCLK_Pin, OUTPUT);
  pinMode(SRCLK_Pin, OUTPUT);
  pinMode(LED_Pin, OUTPUT);
  digitalWrite(LED_Pin, LOW);

  //reset all register pins
  clearRegisters();
  writeRegisters();


  // PIR Motion Sensor mode INPUT_PULLUP
  pinMode(SW_Pin, INPUT_PULLUP);
  // Set motionSensor pin as interrupt, assign interrupt function and set RISING mode
  attachInterrupt(digitalPinToInterrupt(SW_Pin), detectsSWpressed, CHANGE);

  if (SPIFFS.begin() == false)
  {
    if (DEBUG == 1)Serial.println("Failed file mount system");
  }
  else
  {
    if (DEBUG == 1)Serial.println("file system was mounted successfully");
    FSInfo fs_info;
    if (DEBUG == 1)SPIFFS.info(fs_info);
    if (DEBUG == 1)printf("SPIFFS: %lu of %lu bytes used.\n",
                            fs_info.usedBytes, fs_info.totalBytes);

    String str = "";
    Dir dir = SPIFFS.openDir("/");
    while (dir.next())
    {
      str += dir.fileName();
      str += " / ";
      str += dir.fileSize();
      str += "\r\n";
    }
    if (DEBUG == 1)Serial.print(str);

    //SPIFFS.remove(configfile);

    if (SPIFFS.exists(configfile))
    {
      configed = true;
      //file exists, reading and loading
      if (DEBUG == 1)Serial.println("reading config file");
      loadConfiguration(configfile, config);

      RL_MDL = config.cmp;
      RL_NUM = RL_MDL * 8;

      // Dump config file
      Serial.println(F("Print config file..."));
      printFile(configfile);
      if (DEBUG == 1)Serial.println(config.anm);
      if (DEBUG == 1)Serial.println(config.anp);
      if (String(config.wnm) == "no") {
        if (DEBUG == 1)Serial.println("wifi modem not set yet");
      }
      else {
        if (DEBUG == 1)Serial.println("wifi modem set");
        if (DEBUG == 1)Serial.println(String(config.wnm));
        WiFi.mode(WIFI_AP_STA);
        WiFi.begin(config.wnm, config.wnp);
        if (WiFi.waitForConnectResult() != WL_CONNECTED) {
          Serial.println(F("WiFi Failed!"));
        } else {
          Serial.println(F("WiFi Connected!"));
          
          updateDdns.enable();
          Serial.printf("\nSTA: %s (dns: %s / %s)\n",
                WiFi.localIP().toString().c_str(),
                WiFi.dnsIP(0).toString().c_str(),
                WiFi.dnsIP(1).toString().c_str());
        }
      }


    }
    else
    {
      configed = false;
      if (DEBUG == 1)
        Serial.println(F("Without config file"));
      String ssid = "GoldAtlas_" + String(ESP.getChipId());
      strlcpy(config.anm,   // <- destination
              ssid.c_str(), // <- source
              sizeof(config.anm));
      WiFi.mode(WIFI_AP);
    }

    if (SPIFFS.exists(db_name)) {

        dbFile = SPIFFS.open(db_name, "r+");

        if (dbFile) {
            Serial.print("Opening current table... ");
            EDB_Status result = db.open(0);
            if (result == EDB_OK) {
                Serial.println("DONE");
                if(db.count() > 0){
                  scenarioloop.setIterations(db.count());
                  runscenario.enable();
                }
            } else {
                Serial.println("ERROR");
                Serial.println("Did not find database in the file " + String(db_name));
                Serial.print("Creating new table... ");
                db.create(0, TABLE_SIZE, (unsigned int)sizeof(scenarioEvent));
                Serial.println("DONE");
                return;
            }
        } else {
            Serial.println("Could not open file " + String(db_name));
            return;
        }
    } else {
        Serial.print("Creating table... ");
        // create table at with starting address 0
        dbFile = SPIFFS.open(db_name, "w+");
        db.create(0, TABLE_SIZE, (unsigned int)sizeof(scenarioEvent));
        Serial.println("DONE");
    }

  }
  if (DEBUG == 1)Serial.println(config.anm);
  if (DEBUG == 1)Serial.println(config.anp);
  WiFi.softAPConfig(local_IP, gateway, subnet);
  WiFi.softAP(config.anm, config.anp);
  delay(500); // Without delay I've seen the IP address blank
  Serial.println(F("AP IP address: "));
  Serial.println(WiFi.softAPIP());

  // Route for root / web page
  server.on("/", HTTP_ANY, [](AsyncWebServerRequest * request) {
    Serial.println(F("Handle root"));
    request->send(200, "text/html", "<!DOCTYPE html><html class='no-js'><head><meta charset='utf-8'><meta http-equiv='X-UA-Compatible' content='IE=edge'><title>Gold Atlas</title><meta name='viewport' content='width=device-width, initial-scale=1'></head><body><section id='root'></section><script type='text/javascript' src='main.js'></script></body></html>");
  });
  // respond to GET requests on URL /heap
  server.on("/heap", HTTP_GET, [](AsyncWebServerRequest * request) {
    request->send(200, "text/plain", String(ESP.getFreeHeap()));
  });
  // respond to GET requests on Config
  server.on("/config", HTTP_GET, [](AsyncWebServerRequest * request) {
    request->send(200, "application/json", String(configed));
  });
  // respond to command requests
  server.on("/command", HTTP_ANY, [](AsyncWebServerRequest * request) {

    Serial.println(F("Handle Command"));
    // Validate parameters
    if (!request->hasArg("action")  || request->arg("action") == NULL ) {
      request->send(400, "text/plain", "400: Invalid Request");         // The request is invalid, so send HTTP status 400
      return;
    }
    // Get the parameters: pin and value
    String action = request->arg("action");
    String value = request->arg("value");
    if (action == "set_on") {
      if (value == "all") {
        if (DEBUG == 1)Serial.println("onrelay all");
        highRegisters();
      }else{
        if (DEBUG == 1)Serial.println("onrelay" + value);
        setOutputsOn(value, HIGH);
        if(value == "8"){
          timerEN = 1;
          if (ITimer.attachInterruptInterval(TIMER_INTERVAL_MS * 1000, TimerHandler)){
          lastMillis = 300;
          }
        }
      }
      request->send(200, "text/plain", "true");
    }
    else if (action == "set_off") {
      if (value == "all") {
        clearRegisters();
      }
      else {
        setOutputsOn(value, LOW);
        if(value == "8"){
          timerEN = 0;
          if (ITimer.attachInterruptInterval(TIMER_INTERVAL_MS * 1000, TimerHandler)){
          lastMillis = 0;
          }
        }
      }
      request->send(200, "text/plain", "true");
      if (DEBUG == 1)Serial.println("offrelay");
    }
    else if(action == "get_device_time") {
      String type = request->arg("type");
      String devicetime = "";
      now = rtc.now();
        if (type == "unix") {
            devicetime = String(now.getEpoch());
            request->send(200, "application/json", devicetime);   // send unixtime
        }
        if (type == "date") {
            devicetime = String(now.year())+"/"+String(now.month())+"/"+String(now.date())+"-"+String(now.hour())+":"+String(now.minute());
            request->send(200, "application/json", devicetime);   // send unixtime

        }
      if (DEBUG == 1)Serial.println("Run get_device_time ");
      if (DEBUG == 1)Serial.print(devicetime);
    }
    else if (action == "set_datetime") {
        String year = request->arg("year");
        String month = request->arg("month");
        String day = request->arg("day");
        String hour = request->arg("hour");
        String minute = request->arg("minute"); 
        String second = request->arg("second"); 
        if (DEBUG == 1)Serial.println("set date time");
        setDateTime(year.toInt(),month.toInt(),day.toInt(),hour.toInt(),minute.toInt(),second.toInt());
        request->send(200, "text/plain", "true");
  }
    request->send(200, "text/plain", "not do any commadnd");         // The request is invalid, so send HTTP status 400
    return;
  });
  server.on("/db", HTTP_ANY, [](AsyncWebServerRequest * request) {
      Serial.println(F("Handle DB Command"));
      // Validate parameters
      if (!request->hasArg("action")  || request->arg("action") == NULL ) {
        request->send(400, "text/plain", "400: Invalid Request");         // The request is invalid, so send HTTP status 400
        return;
      }

      // Get the parameters: pin and value
    String action = request->arg("action");
    if (action == "appendScenario") {
      scenarioEvent.rt = request->arg("rt").toInt();
      scenarioEvent.tp = request->arg("tp").toInt(); 
      scenarioEvent.rp = request->arg("rp").toInt(); 
      strcpy(scenarioEvent.rl, request->arg("rl").c_str()); 
      appendScenario();
    }
    else if (action == "recordLimit") {
      recordLimit();
    }
    else if (action == "deleteOneRecord") {
      // deleteOneRecord(id);
    }
    else if (action == "deleteAll") {
      deleteAll();
    }
    else if (action == "countRecords") {
      countRecords();
    }
    else if (action == "selectAll") {
      selectAll();
    }
    else if (action == "selectRec") {
      //selectRec(id);
    }
    else if (action == "updateOneRecord") {
      //updateOneRecord(id);
    }
    else if (action == "insertOneRecord") {
      //insertOneRecord(id);
    }
    
    request->send(200, "text/plain", "true");


  });


  // Get config data and save them to config file
  server.on("/configsave", HTTP_ANY, [](AsyncWebServerRequest * request) {
    const char *configfile = "/system/config.txt";

    int paramsNr = request->params();

    SPIFFS.remove(configfile);

    // Open file for writing
    File file = SPIFFS.open(configfile, "w");
    if (!file)
    {
      Serial.println(F("Failed to create file"));
      return;
    }

    StaticJsonDocument<256> doc;

    Serial.println(paramsNr);

    for (int i = 0; i < paramsNr; i++)
    {
      // Set the values in the document
      AsyncWebParameter *p = request->getParam(i);
      Serial.print("Param name: ");
      Serial.println(p->name());
      Serial.print("Param value: ");
      Serial.println(p->value());
      Serial.println("------");
      doc[p->name()] = p->value();
    }

    // Serialize JSON to file
    if (serializeJson(doc, file) == 0)
    {
      Serial.println(F("Failed to write to file"));
    }

    // Close the file
    file.close();
    request->send(200, "text/plain", "config file created");

    Serial.println("Rebooting...");
    delay(100);
    ESP.restart();
  });

  // Server with different default file
  server.serveStatic("/", SPIFFS, "/dist/").setDefaultFile("index.html");
  server.begin();
  Wire.begin();
  rtc.begin();
  setregloop.setIterations(RL_NUM);
  runner.startNow();  // set point-in-time for scheduling start

}
// Loads the configuration from a file
void loadConfiguration(const char *filename, Config &config)
{
  // Open file for reading
  File file = SPIFFS.open(filename, "r");

  // Allocate a temporary JsonDocument
  // Don't forget to change the capacity to match your requirements.
  // Use arduinojson.org/v6/assistant to compute the capacity.
  StaticJsonDocument<512> doc;

  // Deserialize the JSON document
  DeserializationError error = deserializeJson(doc, file);
  if (error)
    Serial.println(F("Failed to read file, using default configuration"));

  // Copy values from the JsonDocument to the Config
  strlcpy(config.anm,                 // <- destination
          doc["anm"] | "no", // <- source
          sizeof(config.anm));        // <- destination's capacity
  // Copy values from the JsonDocument to the Config
  strlcpy(config.anp,                 // <- destination
          doc["anp"] | "no", // <- source
          sizeof(config.anp));
  // Copy values from the JsonDocument to the Config
  strlcpy(config.wnm,                 // <- destination
          doc["wnm"] | "no", // <- source
          sizeof(config.wnm));

  // Copy values from the JsonDocument to the Config
  strlcpy(config.wnp,                 // <- destination
          doc["wnp"] | "no", // <- source
          sizeof(config.wnp));

  config.cmp = doc["cmp"];

  // Close the file (Curiously, File's destructor doesn't close the file)
  file.close();
}

// Prints the content of a file to the Serial
void printFile(const char *filename)
{
  // Open file for reading
  File file = SPIFFS.open(filename, "r");
  if (!file)
  {
    Serial.println(F("Failed to read file"));
    return;
  }

  // Extract each characters by one by one
  while (file.available())
  {
    Serial.print((char)file.read());
  }
  Serial.println();

  // Close the file
  file.close();
}

void ResetFactory()
{
  SPIFFS.remove(configfile);
  SPIFFS.remove(configfile);
  ESP.restart();
}


// Shift Register Output Status
//set all register pins to LOW
void clearRegisters() {
  for (int i = RL_NUM - 1; i >=  0; i--) {
    config.registers[i] = LOW;
  }
  writeRegisters();
}

//set all register pins to HIGH
void highRegisters() {
  for (int i = RL_NUM - 1; i >=  0; i--) {
    config.registers[i] = HIGH;
  }
  writeRegisters();
}

//Set and display registers
//Only call AFTER all values are set how you would like (slow otherwise)
void writeRegisters() {

  digitalWrite(RCLK_Pin, LOW);
  delay(100);
  for (int i = RL_NUM - 1; i >=  0; i--) {
    digitalWrite(SRCLK_Pin, LOW);

    int val = config.registers[i];

    digitalWrite(SER_Pin, val);
    digitalWrite(SRCLK_Pin, HIGH);

  }
  digitalWrite(RCLK_Pin, HIGH);

}

//set an individual pin HIGH or LOW
void setRegisterPin(int index, int value) {
  config.registers[index] = value;
}

//set an individual pin HIGH or LOW
void setOutputsOn(String input, int value) {
  setRegisterPin(input.toInt() - 1, value);
  writeRegisters();
}

// RTC Functions 
void setDateTime(int year,int month,int day,int hour,int minute,int second){
      DateTime dt(year, month, day, hour, minute, second, 0);
      rtc.setDateTime(dt);
      timeconfig = true;

}

void get_current_time(){
      now = rtc.now();
      currentunix = now.getEpoch();
      currenttime = (String(now.hour())+String(now.minute())).toInt();
}

// DB utility functions
void recordLimit()
{
    Serial.print("Record Limit: ");
    Serial.println(db.limit());
}

void deleteOneRecord(int recno)
{
    Serial.print("Deleting recno: ");
    Serial.println(recno);
    db.deleteRec(recno);
    if(db.count() > 0){
      scenarioloop.setIterations(db.count());
    }
    else if(db.count() == 0){
      runscenario.disable();
    }
}

void deleteAll()
{
    Serial.print("Truncating table... ");
    db.clear();
    Serial.println("DONE");
    runscenario.disable();
}

void countRecords()
{
    Serial.print("Record Count: ");
    Serial.println(db.count());
}

void selectAll()
{
    for (int recno = 1; recno <= db.count(); recno++)
    {
        EDB_Status result = db.readRec(recno, EDB_REC scenarioEvent);
        if (result == EDB_OK)
        {
            Serial.print(F("Recno: "));
            Serial.print(recno);
            Serial.print(F(" Run time: "));
            Serial.println(scenarioEvent.rt);
            Serial.print(F(" scenario type: "));
            Serial.println(scenarioEvent.tp);
            Serial.print(F(" scenario relays status: "));
            Serial.println(scenarioEvent.rl);
            Serial.print(F(" scenario repeat: "));
            Serial.println(scenarioEvent.rp);
        }
        else printError(result);
    }
}

void selectRec(int recno)
{
    
        EDB_Status result = db.readRec(recno, EDB_REC scenarioEvent);
        if (result == EDB_OK)
        {
            Serial.print("Recno: ");
            Serial.print(recno);
            Serial.print(" ID: ");
            Serial.print(" Run time: ");
            Serial.println(scenarioEvent.rt);
        }
        else printError(result);
    
}

void updateOneRecord(int recno)
{
    Serial.print("Updating record at recno: ");
    Serial.print(recno);
    Serial.print("... ");
    scenarioEvent.rt = 4321;
    EDB_Status result = db.updateRec(recno, EDB_REC scenarioEvent);
    if (result != EDB_OK) printError(result);
    Serial.println("DONE");
}

void insertOneRecord(int recno)
{
    Serial.print("Inserting record at recno: ");
    Serial.print(recno);
    Serial.print("... ");
    scenarioEvent.rt = random(1, 125);
    EDB_Status result = db.insertRec(recno, EDB_REC scenarioEvent);
    if (result != EDB_OK) printError(result);
    Serial.println("DONE");
}

void appendScenario()
{
    Serial.print("Appending Scenario... ");
    EDB_Status result = db.appendRec(EDB_REC scenarioEvent);
    if (result != EDB_OK) printError(result);
    Serial.println("DONE");
    if(db.count() > 0){
      scenarioloop.setIterations(db.count());
    }
    runscenario.enable();
    
}

void printError(EDB_Status err)
{
    Serial.print("ERROR: ");
    switch (err)
    {
        case EDB_OUT_OF_RANGE:
            Serial.println("Recno out of range");
            break;
        case EDB_TABLE_FULL:
            Serial.println("Table full");
            break;
        case EDB_OK:
        default:
            Serial.println("OK");
            break;
    }
}

void loop()
{   
  runner.execute();
}
