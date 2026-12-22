#!/usr/bin/env python3
"""Signs firmware and sends it to a device over the network.

  ota.py keygen                          create the signing key, once
  ota.py upload HOST BOARD FIRMWARE.BIN  update a device

Normally run by PlatformIO: see "Update over Wi-Fi" in README.md.

The private key is read from $SMART_SWITCH_SIGNING_KEY, by default
~/.smart_switch/ota_private.pem. The device's access password is read from
$SMART_SWITCH_KEY, or asked for.
"""
import getpass
import http.client
import json
import os
import shutil
import struct
import subprocess
import sys
import time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PRIVATE_KEY = os.path.expanduser(os.environ.get("SMART_SWITCH_SIGNING_KEY") or "~/.smart_switch/ota_private.pem")
PUBLIC_KEY_HEADER = os.environ.get("SMART_SWITCH_KEY_HEADER") or os.path.join(ROOT, "include", "ota_key.h")

BUILD_ID_OFFSET = 4096 + 16 + 4  # as in src/main.cpp
CHUNK = 4096
RESTART_SECONDS = 90


class Failure(Exception):
    pass


def find_openssl():
    """The openssl program. On Windows only a real .exe will do (Python cannot start
    a batch file by name, and some programs put an openssl.cmd of their own on the
    PATH), so failing one on the PATH, the copy that comes with Git is used."""
    if os.name != "nt":
        return shutil.which("openssl")
    found = shutil.which("openssl.exe")
    git = shutil.which("git")
    folder = os.path.dirname(git) if git else os.path.join(os.environ.get("ProgramFiles", ""), "Git", "cmd")
    while not found and os.path.dirname(folder) != folder:
        candidate = os.path.join(folder, "usr", "bin", "openssl.exe")
        if os.path.isfile(candidate):
            found = candidate
        folder = os.path.dirname(folder)
    return found


def openssl(*args, data=None):
    program = find_openssl()
    if not program:
        raise Failure("This needs the openssl command (on Windows, installing Git for Windows provides it)")
    result = subprocess.run([program, *args], input=data, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if result.returncode:
        raise Failure("openssl: " + result.stderr.decode(errors="replace").strip())
    return result.stdout


def public_key():
    # As in include/ota_key.h: the openssl of Windows ends lines with \r\n.
    return openssl("rsa", "-in", PRIVATE_KEY, "-pubout").decode().replace("\r\n", "\n").strip()


def keygen():
    if os.path.exists(PRIVATE_KEY):
        raise Failure(f"{PRIVATE_KEY} already exists. Devices only accept updates signed with the key "
                      "they were built with, so replacing it would mean updating them all by cable.")
    key = openssl("genrsa", "2048")
    os.makedirs(os.path.dirname(PRIVATE_KEY), mode=0o700, exist_ok=True)
    with os.fdopen(os.open(PRIVATE_KEY, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "wb") as f:
        f.write(key)
    with open(PUBLIC_KEY_HEADER, "w", newline="\n") as f:  # as openssl writes the key: see load_firmware
        f.write("// Devices accept updates signed with the private half of this key.\n"
                "// Written by scripts/ota.py keygen.\n"
                "#pragma once\n#include <Arduino.h>\n\n"
                f'const char OTA_PUBLIC_KEY[] PROGMEM = R"KEY({public_key()}\n)KEY";\n')
    print(f"Private key: {PRIVATE_KEY}\nBack it up and keep it secret. "
          "Without it, devices can only be updated by cable.")


def sign(firmware, board):
    signature = openssl("dgst", "-sha256", "-sign", PRIVATE_KEY, data=f"smart-switch {board}\n".encode() + firmware)
    return firmware + signature + struct.pack("<I", len(signature))


def load_firmware(path):
    with open(path, "rb") as f:
        firmware = f.read()
    if len(firmware) <= BUILD_ID_OFFSET + 4 or firmware[0] != 0xE9:
        raise Failure(f"{path} is not a firmware file")
    if not os.path.exists(PRIVATE_KEY):
        raise Failure(f"The signing key is missing: {PRIVATE_KEY}")
    # Otherwise the device would refuse every later update made with this key.
    if public_key().encode() not in firmware:
        raise Failure(f"This firmware was built for another signing key than {PRIVATE_KEY}")
    return firmware


class Device:
    def __init__(self, host, password):
        self.host = host
        self.password = password

    def request(self, method, size=0, chunks=(), timeout=10):
        connection = http.client.HTTPConnection(self.host, timeout=timeout)
        try:
            connection.putrequest(method, "/update")
            connection.putheader("X-Access-Key", self.password)
            if method == "POST":
                connection.putheader("Content-Type", "application/octet-stream")
                connection.putheader("Content-Length", str(size))
            connection.endheaders()
            for chunk in chunks:
                connection.send(chunk)
            response = connection.getresponse()
            return response.status, response.read().decode(errors="replace")
        finally:
            connection.close()

    def status(self):
        code, text = self.request("GET")
        if code == 401:
            raise Failure("Wrong access password")
        if code == 404:
            raise Failure("This device's firmware cannot update over Wi-Fi yet: update it by cable once")
        if code != 200:
            raise Failure(text)
        return json.loads(text)


def with_progress(data):
    shown = -1
    for start in range(0, len(data), CHUNK):
        yield data[start:start + CHUNK]
        percent = min(100, (start + CHUNK) * 100 // len(data)) // 10 * 10
        if percent != shown:
            shown = percent
            print(f"Sending... {percent}%", flush=True)


def ask_password():
    password = os.environ.get("SMART_SWITCH_KEY")
    if password:
        return password
    try:
        return getpass.getpass("Access password of the device: ")
    except (EOFError, OSError):
        raise Failure("Set SMART_SWITCH_KEY to the access password of the device")


def upload(host, board, path):
    firmware = load_firmware(path)
    build = "%08x" % struct.unpack_from("<I", firmware, BUILD_ID_OFFSET)
    device = Device(host, ask_password())

    try:
        status = device.status()
    except (OSError, http.client.HTTPException) as error:
        raise Failure(f"Cannot reach a device at {host}: {error}")
    if status["board"] != board:
        raise Failure(f"This firmware is for {board} boards, and the device is a {status['board']} one")
    if status["updating"]:
        raise Failure("The device is already updating")
    if status["build"] == build:
        print("The device already runs this firmware")
        return

    data = sign(firmware, board)
    try:
        code, text = device.request("POST", len(data), with_progress(data), timeout=60)
    except (OSError, http.client.HTTPException) as error:
        raise Failure(f"The connection was lost while sending: {error}. The device keeps its current firmware.")
    if code != 202:
        raise Failure(f"The device refused the firmware: {text}")

    print("Installing...", flush=True)
    deadline = time.time() + RESTART_SECONDS
    while time.time() < deadline:
        time.sleep(1)
        try:
            status = device.status()
        except (OSError, http.client.HTTPException, ValueError):
            continue  # restarting
        if status["build"] == build:
            print("Updated. The device is running the new firmware.")
            return
        if status["error"]:
            raise Failure(f"The device refused the firmware: {status['error']}")
    raise Failure(f"The device has not come back with the new firmware within {RESTART_SECONDS} seconds. "
                  "Check that it is on, and that this computer is still on its network.")


def main(args):
    try:
        if args == ["keygen"]:
            keygen()
        elif len(args) == 4 and args[0] == "upload":
            upload(*args[1:])
        else:
            sys.exit(__doc__)
    except Failure as failure:
        sys.exit(f"Error: {failure}")


if __name__ == "__main__":
    main(sys.argv[1:])
