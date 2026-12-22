// Devices accept updates signed with the private half of this key.
// Written by scripts/ota.py keygen.
#pragma once
#include <Arduino.h>

const char OTA_PUBLIC_KEY[] PROGMEM = R"KEY(-----BEGIN PUBLIC KEY-----
MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAk+jkmVZcWcOkv/6ofzg7
b548zQcy8ixOKemIX6PBWOmi6iH3DMeciy17A5FOTwYvkoRh5PaWe+pomBSb+3/c
6Hzzgr62dMsLPwJJtVRmaI5vkwaftgussdDy6/5PaGRU1XpBNR2oa1ZIaeZzu7pP
HGfPHIhz1f/arDz4sXSFB8xWDL2adBGHB1yZuhW4DG4znesaXMYWkhl9OT5/LX8E
oTIEY4THPiaWU7jrno/XmRW6flpbQgK/fnPDLgwVrmCSfTiE6XJ+LpQiP2K7pfGI
jbCNHptXekISrw8ZKZyRPXjUYJoJNb45nJ2qjRkxJtPexCQRcxwh2qDjmBSkrq/4
LwIDAQAB
-----END PUBLIC KEY-----
)KEY";
