#!/usr/bin/env bash
# tools/blank.sh SERIAL OUT.md : fresh install state, then every window page in Chinese and English, each measured with
# the debug `blank` command (QA whitespace measure: outer blank <= 25 % of the window height, inner band <= 20 %).
# Writes a markdown table to OUT.md. Run from the project root after the build.
set -u
S="$1"; OUT="$2"
ADB="${ADB:-$(command -v adb 2>/dev/null || ls "$HOME/Library/Android/sdk/platform-tools/adb" "$HOME/Android/Sdk/platform-tools/adb" "$HOME/Android/Sdk/platform-tools/adb.exe" 2>/dev/null | head -1)}"
c() { tools/cmd.sh "$S" "$1"; }
m() { sleep "${1:-5}"; c blank; }
"$ADB" -s "$S" install -r app/build/outputs/apk/debug/app-debug.apk | tail -1
"$ADB" -s "$S" shell pm clear io.embodit.brushtip >/dev/null
"$ADB" -s "$S" logcat -c
# stream the app log to a file: a long run overflows the ring buffer (factory lesson 2026-11-05)
LOG="${OUT%.md}.log"; "$ADB" -s "$S" logcat -v time -s BrushTip:* > "$LOG" 2>/dev/null &
LP=$!
for try in 1 2 3; do
  "$ADB" -s "$S" shell am force-stop io.embodit.brushtip
  "$ADB" -s "$S" shell monkey -p io.embodit.brushtip -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
  for i in $(seq 1 30); do "$ADB" -s "$S" logcat -d -s BrushTip:* | grep -q "TRACK head ready" && break; sleep 2; done
  "$ADB" -s "$S" logcat -d -s BrushTip:* | grep -q "TRACK head ready" && break
done
sleep 20
for lang in zh en; do
  c "lang $lang"; c 'goto S01'; m 6
  c nodesk; m; c continue; m 12; c 'curves on'; m; c 'curves off'; c 'wseal 1'; m 10; c works; m; c worksback
  c 'tab copybook'; m; c 'set 1'; m; c 'set 0'; m; c 'set 7'; m; c 'set 8'; m; c 'set 13'; m; c 'set 14'; m; c schools; m; c 'school yan'
  c 'goto S11'; m
  c 'item 一'; m 7; c 'item 永 2'; m 7; c 'item 福'; m 7; c 'item 0'; m 7
  c 'more on'; m; c 'more off'
  c done; m; c 'goto S10b'; m
  c 'anychar 书'; sleep 3; c 'goto S11'; m
  c import; m; c importuse; m
  c 'tab settings'; m; for sb in a b c d s h l; do c "sub $sb"; m; done; c 'sub none'
  c clear; m; c no; c exit; m; c no
  c 'goto S15'; m; c 'goto S17'; m; c 'goto S18'; m; c 'goto S16'; m
  c 'goto S03'; m; c 'goto S04'; m; c 'goto S02'; m 3
  # S17 needs a real (anchored) frame: align one on a synthetic desk, then lose tracking
  c start; sleep 3; c desk; sleep 3; c drop; sleep 3; c corners; c confirm; sleep 6; c 'item 永'; sleep 4
  c 'tracking lost'; m 7; c 'tracking ok'; sleep 3
done
{
  echo "| 页面 | 语言 | 外沿空白 | 内部最大空带 | 结论 |"
  echo "|---|---|---|---|---|"
  grep -oE "BLANK [^ ]+ lang=[A-Z]+ outer=[0-9.]+% band=[0-9.]+%" "$LOG" | uniq | \
    awk '{split($3,l,"="); split($4,o,"="); split($5,b,"="); ov=o[2]+0; bv=b[2]+0; ok=(ov<=25 && bv<=20)?"✓":"✗"; printf "| %s | %s | %s | %s | %s |\n", $2, l[2], o[2], b[2], ok}'
} > "$OUT"
kill $LP 2>/dev/null
cat "$OUT"
