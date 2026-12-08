// Checks RSA signatures with the openssl command.
#pragma once
#include <Updater.h>
#include <fstream>

namespace BearSSL {
struct PublicKey {
  std::string pem;
  explicit PublicKey(const char *p) : pem(p) {}
};

class HashSHA256 : public UpdaterHashClass {
 public:
  std::string data;
  void begin() override { data.clear(); }
  void add(const void *d, uint32_t n) override { data.append((const char *)d, n); }
  void end() override {}
};

class SigningVerifier : public UpdaterVerifyClass {
 public:
  explicit SigningVerifier(PublicKey *key) : key_(key) {}
  uint32_t length() override { return 256; }
  bool verify(UpdaterHashClass *hash, const void *signature, uint32_t size) override {
    std::string base = std::string(getenv("SIM_DIR")) + "/verify";
    std::ofstream(base + ".pem") << key_->pem;
    std::ofstream(base + ".sig", std::ios::binary).write((const char *)signature, size);
    std::ofstream(base + ".bin", std::ios::binary) << static_cast<HashSHA256 *>(hash)->data;
    return system(("openssl dgst -sha256 -verify '" + base + ".pem' -signature '" + base + ".sig' '" +
                   base + ".bin' > /dev/null 2>&1").c_str()) == 0;
  }
 private:
  PublicKey *key_;
};
}
