#!/usr/bin/env bash
# tools/shot.sh SERIAL OUT.png : full-frame emulator screenshot through the emulator console
# (pico-cli capture / screencap return half-black frames on kj-alienware, see AGENTS.md)
ADB="${ADB:-$(command -v adb 2>/dev/null || ls "$HOME/Library/Android/sdk/platform-tools/adb" "$HOME/Android/Sdk/platform-tools/adb" "$HOME/Android/Sdk/platform-tools/adb.exe" 2>/dev/null | head -1)}"
tmp="$(mktemp -d)"
"$ADB" -s "$1" emu screenrecord screenshot "$tmp" >/dev/null
f="$(ls -t "$tmp"/*.png | head -1)"
mkdir -p "$(dirname "$2")"
mv "$f" "$2" && rm -rf "$tmp" && echo "$2"
