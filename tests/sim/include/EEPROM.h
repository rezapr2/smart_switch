#pragma once
#include <Arduino.h>
#include <fstream>
#include <vector>
class EEPROMStub {
 public:
  void begin(size_t size) {
    data_.assign(size, 0xFF);
    std::ifstream(path(), std::ios::binary).read((char *)data_.data(), size);
  }
  template <class T> void get(int at, T &value) { memcpy(&value, &data_[at], sizeof(T)); }
  template <class T> void put(int at, const T &value) { memcpy(&data_[at], &value, sizeof(T)); dirty_ = true; }
  bool end() {
    if (dirty_) std::ofstream(path(), std::ios::binary).write((char *)data_.data(), data_.size());
    dirty_ = false;
    return true;
  }
 private:
  std::string path() { return std::string(getenv("SIM_DIR")) + "/eeprom"; }
  std::vector<uint8_t> data_;
  bool dirty_ = false;
};
extern EEPROMStub EEPROM;
