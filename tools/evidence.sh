#!/usr/bin/env bash
# tools/evidence.sh SERIAL : fresh install state + every state screenshot of AGENTS.md "Screenshot list" into
# spatial-app-factory/apps/brush-tip/build/v010, plus the ui_gates evidence files (default view, settings first screen,
# progress-losing confirm). Run from the project root after the final build.
set -u
S="$1"
ADB="${ADB:-$(command -v adb 2>/dev/null || ls "$HOME/Library/Android/sdk/platform-tools/adb" "$HOME/Android/Sdk/platform-tools/adb" "$HOME/Android/Sdk/platform-tools/adb.exe" 2>/dev/null | head -1)}"
# the factory checkout: next to the project (Windows) or FACTORY=<path> (kj-mbp-m5: ~/Desktop/Spatial Apps/spatial-app-factory)
FACTORY="${FACTORY:-$( [ -d "../spatial-app-factory" ] && echo ../spatial-app-factory || echo "$HOME/Desktop/Spatial Apps/spatial-app-factory")}"
B="$FACTORY/apps/brush-tip/build"
V="$B/${VERDIR:-v012}"
rm -rf "$V"; mkdir -p "$V"
until [ "$("$ADB" -s "$S" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do sleep 5; done
sleep 30
"$ADB" -s "$S" install -r app/build/outputs/apk/debug/app-debug.apk | tail -1
"$ADB" -s "$S" shell pm clear io.embodit.brushtip >/dev/null
"$ADB" -s "$S" logcat -c
# launch until the Stage really runs (a broadcast or a swallowed monkey event starts the process without it)
for try in 1 2 3; do
  "$ADB" -s "$S" shell am force-stop io.embodit.brushtip
  "$ADB" -s "$S" shell monkey -p io.embodit.brushtip -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
  for i in $(seq 1 30); do "$ADB" -s "$S" logcat -d -s BrushTip:* | grep -q "TRACK head ready" && break; sleep 2; done
  "$ADB" -s "$S" logcat -d -s BrushTip:* | grep -q "TRACK head ready" && break
done
end=$((SECONDS+60)); until [ $SECONDS -ge $end ]; do sleep 5; done
shot() { sleep "${2:-8}"; tools/shot.sh "$S" "$V/$1.png" >/dev/null; }
c() { tools/cmd.sh "$S" "$1"; }
tools/shot.sh "$S" "$B/default-view.png" >/dev/null; cp "$B/default-view.png" "$V/S01-welcome.png"
c nodesk; shot S16-virtual-desk
c continue; shot S07-copybook
c 'set 6'; shot S07b-mine
c schools; shot S07c-schools
for sc in yan liu ou zhao; do c "school $sc"; sleep 2; c 'item 十 2'; sleep 3; c 'freeze on'; shot "S09-shi-$sc" 7; c 'freeze off'; done
c 'school yan'; sleep 2; c 'item 永 2'; shot S09-yong-stroke2 9
c 'more on'; shot S09m-more; c 'more off'
c done; shot S10-done
c 'anychar 福'; shot S11-to-S09-fu
c import; shot S12-import; c importuse; shot S20-trace
c 'tab settings'; shot S13-settings; cp "$V/S13-settings.png" "$B/settings-firstscreen.png"
for sb in a b c d h; do c "sub $sb"; shot "S13$sb"; done
c 'sub none'; sleep 3; c clear; shot S14-clear-confirm; cp "$V/S14-clear-confirm.png" "$B/newgame-confirm.png"
c no; sleep 3; c 'goto S18'; shot S18-permission
echo "ANR lines: $("$ADB" -s "$S" logcat -d | grep -cE 'ANR in')"
echo "shots: $(ls "$V" | wc -l)"
