// Stand-in for the ESP8266 core's updater, with the same checks in the same order.
#pragma once
#include <Arduino.h>
#include <vector>

class UpdaterHashClass {
 public:
  virtual ~UpdaterHashClass() {}
  virtual void begin() = 0;
  virtual void add(const void *data, uint32_t size) = 0;
  virtual void end() = 0;
};

class UpdaterVerifyClass {
 public:
  virtual ~UpdaterVerifyClass() {}
  virtual uint32_t length() = 0;
  virtual bool verify(UpdaterHashClass *hash, const void *signature, uint32_t size) = 0;
};

class UpdaterClass {
 public:
  void installSignature(UpdaterHashClass *h, UpdaterVerifyClass *v) { hash_ = h; verify_ = v; }
  void runAsync(bool) {}
  void clearError() { error_ = ""; }
  bool hasError() { return !error_.empty(); }
  bool isRunning() { return size_ > 0; }
  bool isFinished() { return data_.size() == size_; }
  String getErrorString() const { return error_.empty() ? "No Error" : error_; }

  bool begin(size_t size) {
    if (size_ > 0) return false;
    error_ = size == 0 ? "Bad Size Given" : size > 1500000 ? "Not Enough Space" : "";
    if (hasError()) return false;
    size_ = size;
    return true;
  }
  size_t write(const uint8_t *data, size_t n) {
    if (hasError() || !isRunning()) return 0;
    if (data_.size() + n > size_) { error_ = "Not Enough Space"; return 0; }
    data_.insert(data_.end(), data, data + n);
    return n;
  }
  bool end() {
    bool ok = install();
    data_.clear();
    size_ = 0;
    return ok;
  }

 private:
  bool install() {
    if (size_ == 0) return false;
    if (data_.empty()) error_ = "No data supplied";
    if (hasError() || !isFinished()) return false;
    if (!verify_) { fprintf(stderr, "FATAL: installing without checking the signature\n"); abort(); }
    uint32_t stored = 0, expected = verify_->length();
    if (size_ >= 4) memcpy(&stored, &data_[size_ - 4], 4);
    error_ = "Signature verification failed";
    if (stored != expected || size_ < expected + 4) return false;
    size_t size = size_ - expected - 4;
    hash_->begin();
    for (size_t i = 0; i < size; i += 128) hash_->add(&data_[i], std::min((size_t)128, size - i));
    hash_->end();
    if (!verify_->verify(hash_, &data_[size], expected)) return false;
    error_ = size && data_[0] == 0xE9 ? "" : "Magic byte is wrong, not 0xE9";
    if (hasError()) return false;
    uint32_t build = 0;
    if (size >= 4120) memcpy(&build, &data_[4116], 4);
    setenv("SIM_BUILD", std::to_string(build).c_str(), 1);  // what the device runs once restarted
    return true;
  }

  std::vector<uint8_t> data_;
  size_t size_ = 0;
  std::string error_;
  UpdaterHashClass *hash_ = nullptr;
  UpdaterVerifyClass *verify_ = nullptr;
};
extern UpdaterClass Update;
