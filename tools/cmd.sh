#!/usr/bin/env bash
# tools/cmd.sh SERIAL 'command args' : send one debug command (AGENTS.md "Debug broadcast")
ADB="${ADB:-$(command -v adb 2>/dev/null || ls "$HOME/Library/Android/sdk/platform-tools/adb" "$HOME/Android/Sdk/platform-tools/adb" "$HOME/Android/Sdk/platform-tools/adb.exe" 2>/dev/null | head -1)}"
"$ADB" -s "$1" shell "am broadcast -a io.embodit.brushtip.DEBUG -p io.embodit.brushtip --es cmd '$2'" >/dev/null
