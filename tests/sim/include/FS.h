#pragma once
#include <Arduino.h>
#include <unistd.h>
#include <memory>
enum SeekMode { SeekSet = SEEK_SET };
void simYield();  // flash access lets web requests run, as on the device

class File {
 public:
  File() {}
  explicit File(FILE *f) : f_(f, [](FILE *p) { if (p) fclose(p); }) { if (!f) f_.reset(); }
  explicit operator bool() const { return (bool)f_; }
  bool seek(unsigned long p, SeekMode m) {  // SPIFFS stops at the end of the file
    size_t end = size();
    fseek(f_.get(), std::min((size_t)p, end), m);
    return p <= end;
  }
  size_t write(const uint8_t *d, size_t n) { simYield(); return fwrite(d, 1, n, f_.get()); }
  size_t write(uint8_t c) { return write(&c, 1); }
  size_t read(uint8_t *d, size_t n) { simYield(); return fread(d, 1, n, f_.get()); }
  int read() { return fgetc(f_.get()); }
  size_t readBytes(char *d, size_t n) { return fread(d, 1, n, f_.get()); }
  void flush() { fflush(f_.get()); }
  void close() { f_.reset(); }
  size_t size() {
    long p = ftell(f_.get());
    fseek(f_.get(), 0, SEEK_END);
    long s = ftell(f_.get());
    fseek(f_.get(), p, SEEK_SET);
    return s;
  }
 private:
  std::shared_ptr<FILE> f_;
};

struct SPIFFSConfig {
  bool autoFormat;
  explicit SPIFFSConfig(bool a) : autoFormat(a) {}
};

namespace fs {
class FS {
 public:
  bool autoFormat = true;
  void setConfig(const SPIFFSConfig &c) { autoFormat = c.autoFormat; }
  // A file called "unmountable" makes mounting fail until formatted.
  bool begin() { return access(real("unmountable").c_str(), F_OK) != 0 || (autoFormat && format()); }
  bool format() {
    std::string d = getenv("SIM_DIR");
    return system(("rm -rf '" + d + "'/_* '" + d + "/unmountable'").c_str()) == 0;
  }
  // SPIFFS has no directories, so neither does the stand-in.
  std::string real(const char *p) {
    std::string s = p;
    std::replace(s.begin(), s.end(), '/', '_');
    return std::string(getenv("SIM_DIR")) + "/" + s;
  }
  bool exists(const char *p) { return access(real(p).c_str(), F_OK) == 0; }
  bool remove(const char *p) { return ::remove(real(p).c_str()) == 0; }
  bool rename(const char *a, const char *b) { return !exists(b) && ::rename(real(a).c_str(), real(b).c_str()) == 0; }
  File open(const char *p, const char *m) { return File(fopen(real(p).c_str(), m)); }
};
}
extern fs::FS SPIFFS;
