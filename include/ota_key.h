// Devices accept updates signed with the private half of this key.
// Written by scripts/ota.py keygen.
#pragma once
#include <Arduino.h>

const char OTA_PUBLIC_KEY[] PROGMEM = R"KEY(-----BEGIN PUBLIC KEY-----
MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAlcZQuePCr4/qtyz0v0aT
QdFV3EKbe2/LEaH/Qq8H+NxR2gt3L9jsmxQ1s9pjBfIbA1qddOpML43kjNuCkagf
5PM1yl4/iI17K/Z9bQmTWZZZSBxJx/uIeEENgHgPZnovW+PVPsvo02vpa1rc7Y6N
zPe9oftUfVa0razpfgMBSFx3xLFMl8vC2cfM/LEzBuvGcbLSwAxwTaqJmpG8rzUj
2SGA2h23QKDYKj+Wo73/6b4NajpnzrVP5Xs9qCIvBkME1HPnCvAyHG2Bj4BmBchq
4oKPwcPthM9JAPYafXJINfl186TEgicboLhYFyM4gj8MiSwzzJlIFdSjVe1X5loR
UwIDAQAB
-----END PUBLIC KEY-----
)KEY";
