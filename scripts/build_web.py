"""PlatformIO script: builds the setup page before the file system image."""
import glob
import os
import re
import shutil
import subprocess
import sys

Import("env")  # noqa: F821 (provided by PlatformIO)

WEB = os.path.join(env.subst("$PROJECT_DIR"), "web")  # noqa: F821
DATA = env.subst("$PROJECT_DATA_DIR")  # noqa: F821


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
    path = os.path.dirname(npm) + os.pathsep + os.environ["PATH"]
    run_env = dict(os.environ, PATH=path)
    if not os.path.isdir(os.path.join(WEB, "node_modules")):
        subprocess.run([npm, "ci"], cwd=WEB, env=run_env, check=True)
    subprocess.run([npm, "run", "build"], cwd=WEB, env=run_env, check=True)
    for folder, _, files in os.walk(DATA):
        if ".DS_Store" in files:
            os.remove(os.path.join(folder, ".DS_Store"))


if {"buildfs", "uploadfs", "uploadfsota"} & set(COMMAND_LINE_TARGETS):  # noqa: F821
    build()
