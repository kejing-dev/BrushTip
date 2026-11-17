#!/usr/bin/env bash
# tools/cmd.sh SERIAL 'command args' : send one debug command (AGENTS.md "Debug broadcast")
ADB="${ADB:-/c/Users/Admin/Android/Sdk/platform-tools/adb.exe}"
"$ADB" -s "$1" shell "am broadcast -a io.embodit.brushtip.DEBUG -p io.embodit.brushtip --es cmd '$2'" >/dev/null
