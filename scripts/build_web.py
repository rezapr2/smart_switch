"""PlatformIO script: builds the setup page (web/) into the firmware."""
import glob
import os
import re
import shutil
import subprocess
import sys

Import("env")  # noqa: F821 (provided by PlatformIO)

WEB = os.path.join(env.subst("$PROJECT_DIR"), "web")  # noqa: F821
DIST = os.path.join(WEB, "dist")
HEADER = os.path.join(DIST, "web_page.h")


def is_up_to_date():
    if not os.path.exists(HEADER):
        return False
    sources = glob.glob(os.path.join(WEB, "src", "**"), recursive=True)
    sources += [os.path.join(WEB, name) for name in ("index.html", "vite.config.js", "package-lock.json")]
    return max(map(os.path.getmtime, sources)) < os.path.getmtime(HEADER)


def find_npm():
    npm = shutil.which("npm")
    if npm:
        return npm
    # Editors started from the desktop do not see a Node installed with nvm.
    found = glob.glob(os.path.expanduser("~/.nvm/versions/node/*/bin/npm"))
    found.sort(key=lambda path: [int(n) for n in re.findall(r"\d+", path.split("/node/")[1])])
    return found[-1] if found else None


def build():
    npm = find_npm()
    if not npm:
        sys.exit("Building the setup page needs Node.js: https://nodejs.org")
    run_env = dict(os.environ, PATH=os.path.dirname(npm) + os.pathsep + os.environ["PATH"])
    commands = [[npm, "run", "build"]]
    if not os.path.isdir(os.path.join(WEB, "node_modules")):
        commands.insert(0, [npm, "ci"])
    for command in commands:
        if subprocess.run(command, cwd=WEB, env=run_env).returncode:
            sys.exit("Could not build the setup page")


if {"buildfs", "uploadfs", "uploadfsota"} & set(COMMAND_LINE_TARGETS):  # noqa: F821
    sys.exit("The setup page is part of the firmware: use `upload`. "
             "Uploading a file system would erase the device's settings and schedules.")
if not env.IsCleanTarget() and not is_up_to_date():  # noqa: F821
    build()
env.Append(CPPPATH=[DIST])  # noqa: F821
