"""PlatformIO script: makes `upload` send the firmware over Wi-Fi."""
import os
import sys

Import("env")  # noqa: F821 (provided by PlatformIO)

host = env.subst("$UPLOAD_PORT").strip('"')  # noqa: F821
if "upload" in COMMAND_LINE_TARGETS and not host:  # noqa: F821
    sys.exit("Add --upload-port with the device's address, such as --upload-port 192.168.2.1")

env.Replace(  # noqa: F821
    UPLOAD_PORT="",  # given an address, PlatformIO would switch to its own upload method
    OTA_HOST=host,
    OTA_BOARD=env.GetProjectOption("custom_board"),  # noqa: F821
    OTA_SCRIPT=os.path.join(env.subst("$PROJECT_DIR"), "scripts", "ota.py"),  # noqa: F821
    UPLOADCMD='"$PYTHONEXE" "$OTA_SCRIPT" upload "$OTA_HOST" "$OTA_BOARD" "$SOURCE"',
)
