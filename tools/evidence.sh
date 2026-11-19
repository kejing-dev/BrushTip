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
V="$B/${VERDIR:-v020}"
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
tools/shot.sh "$S" "$B/default-view.png" >/dev/null; sleep 3; tools/shot.sh "$S" "$B/first-screen.png" >/dev/null; cp "$B/default-view.png" "$V/S01-welcome.png"
pass() { # one language: every state
  L="$1"; c "lang $L"; sleep 4
  c 'tab copybook'; shot "$L-S07-copybook"
  c 'set 8'; shot "$L-S07-duobao"; c 'set 11'; shot "$L-S07-jiucheng"; c 'set 7'; shot "$L-S07-thousand"; c 'set 0'; shot "$L-S07-basics"
  c 'set 14'; shot "$L-S07b-mine"; c 'set 4'; sleep 2
  c schools; shot "$L-S07c-schools"; c 'school yan'; sleep 2
  c 'watch 永 yan'; shot "$L-S21-watch-start" 14
  c 'wseek 2 0.6'; shot "$L-S21-seek-stroke2"
  c 'curves on'; c 'numbers on'; shot "$L-S21-curves-numbers"
  for v in top side close desk; do c "wview $v"; shot "$L-S21-view-$v" 9; done
  c 'wspeed 0.25'; c wplay; shot "$L-S21-slow-playing" 10; c 'wspeed 1'
  c 'wseal 1'; shot "$L-S21-sealed" 12
  c works; shot "$L-S22-works"; c worksback; sleep 3
  c write; shot "$L-S09-from-watch" 9
  c 'item 永 2'; shot "$L-S09-yong-stroke2" 9
  c 'more on'; shot "$L-S09m-more"; c 'more off'
  c done; shot "$L-S10-done"
  c 'anychar 福'; shot "$L-S11-to-S09-fu"
  c import; shot "$L-S12-import"; c importuse; shot "$L-S20-trace"
  c 'tab settings'; shot "$L-S13-settings"
  for sb in a b c d s l h; do c "sub $sb"; shot "$L-S13$sb"; done
  c 'sub none'; sleep 3; c clear; shot "$L-S14-clear-confirm"; c no; sleep 3
  c 'goto S18'; shot "$L-S18-permission"; c 'tab copybook'; sleep 3
}
c nodesk; shot S16-virtual-desk
c continue; shot S21-after-look 14
pass zh
for sc in yan liu ou zhao; do c "school $sc"; sleep 2; c 'item 十 2'; sleep 3; c 'freeze on'; shot "S09-shi-$sc" 7; c 'freeze off'; c "watch 永 $sc"; sleep 10; c 'wview top'; c 'wseal 0'; shot "S21-yong-$sc" 14; c 'wview desk'; done
c 'school yan'; sleep 2
pass en
c 'tab settings'; sleep 2; tools/shot.sh "$S" "$B/settings-firstscreen.png" >/dev/null
c clear; sleep 6; tools/shot.sh "$S" "$B/newgame-confirm.png" >/dev/null; c no; sleep 3
c 'fit'; sleep 2
"$ADB" -s "$S" logcat -d -s BrushTip:* | grep -E "FIT |OVERFLOW" | tail -40 > "$V/fit.txt"
echo "ANR lines: $("$ADB" -s "$S" logcat -d -b crash,main | grep -cE 'ANR in io.embodit.brushtip|FATAL EXCEPTION')"
echo "shots: $(ls "$V" | wc -l)"
