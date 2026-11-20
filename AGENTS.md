# Brush Tip (笔锋课) · agent notes

PICO OS 6 Full Space app (Stage **Mixed**, passthrough), Spatial SDK BOM 6.1.9, package `io.embodit.brushtip`, v0.2.0.
A life-size ghost brush writes regular-script strokes on the user's real paper; the user follows with a real brush.
Design package: `spatial-app-factory/apps/brush-tip/design-package.json` (+ `prd.html`, `sample.html`). The container
(Full Space · Stage · Mixed) is an architecture decision; do not change it.

Skeleton: the factory's Stage-Mixed + one-system-window + level-gate + plates reference app; the paper alignment is the
factory's paper-tracing reference (design `referenceRepo`). De-shelled: new git history, no reference-app names left.

## Build / run

macOS (kj-mbp-m5, from v0.1.2): `local.properties` with `sdk.dir=$HOME/Library/Android/sdk` (not in git).

```bash
export JAVA_HOME=~/.pico/primer-cli/jdk/jdk-21.0.13+9/Contents/Home
./gradlew --no-daemon testDebugUnitTest assembleDebug
adb -s <serial> install -r app/build/outputs/apk/debug/app-debug.apk
adb -s <serial> shell monkey -p io.embodit.brushtip -c android.intent.category.LAUNCHER 1
```

Windows (kj-alienware, Git Bash): same, with `JAVA_HOME="/c/Users/Admin/.pico/primer-cli/jdk/jdk-21.0.12.1+1"` and
`JAVA_TOOL_OPTIONS="-Djavax.net.ssl.trustStoreType=WINDOWS-ROOT"`. The tools/*.sh scripts find adb on PATH or in the
platform's SDK folder (override with `ADB=`); `tools/evidence.sh` writes into `$FACTORY/apps/brush-tip/build`.

The serial is whatever production emulator the factory lends you (`bin/emu_borrow.py borrow brush-tip`).

Launch with monkey **before** sending debug broadcasts: a broadcast to a stopped app starts the process without the
Stage (no scene, no head pose).

Screenshots: `tools/shot.sh <serial> <out.png>` (emulator console screenshot). `pico-cli capture screenshot` and
`screencap` return half-black frames on this machine. The emulator renders 1-2 fps: wait 6-8 s after a command before
a shot.

## Code map

- `domain/` (pure Kotlin, unit-tested): `Schools.kt` the four schools' outline generator (port of the sample's
  school1/2.js), `StrokePath.kt` median + outline width per 0.25 mm (poc1.js `buildStroke`), `Motion.kt` stroke
  timetables / player / ink coverage / brush pose (poc1.js `program`, poc3.js), `BrushGeometry.kt` the 26 x 16 deforming
  tip (poc2.js), `Paper.kt` alignment + cell grid, `Lessons.kt` sets, classifier corrections, stroke names / mnemonics.
- `ui/BtController.kt` the 19-state machine (design `states[]`, ids S00..S20), `ui/scene/BtScene.kt` the ECS frame
  loop (player, brush mesh, ink ribbon, overlays, plates, gestures), `ui/components/Pages.kt` every window page.
- Watch mode (v0.2, folded in from Ink Down): `domain/Performer.kt` + `PerformerPlayer.kt` the 120 Hz stroke timeline and
  its player, `domain/ink/` the ink canvas and works index, `domain/WatchSession.kt` timeline + player + canvas stepped
  together (ink-epoch contract, sliced re-deposit, seal, one save request per sheet; also `WatchState` / `WatchCmd` /
  `WatchFlow`), `domain/WatchViews.kt` the four views as pure maths + `ScrubAxis` + `WatchNumbers`,
  `ui/scene/WatchScene.kt` (owned by BtScene, stepped from `render`; sheet tiles `InkPaperView`, solid `BrushView`,
  `assets/models/inkstone.glb` + `brushRest.glb`, scrub collider `watch:grab`), `ui/components/WatchPages.kt` (S21, S22,
  the Watch plate = third attachment `watchPlate`), strings in `values*/strings_watch.xml`.
  Threads: play head, brush pose and view transform in the frame loop; ink deposit on `bt-ink` (one job at a time,
  `WatchSession.deposit(epoch, head, max)`); tile textures on `bt-textures`; timeline / canvas build and the work's
  snapshot + PNG on coroutine dispatchers. The emulator camera cannot look down at the desk: use `wview top`, or
  `deskheight 14` for a desk shot (do not repeat it after a relaunch: the pref is kept and the slab adds up).
  Mode switch: `Prefs.mode` (WATCH default / WRITE, the one used last); `Ev.OpenIn(item, mode)` is [跟着写 ›] / [看示范].
- Data: `app/src/main/assets/strokes/glyphs.json` (medians only) built by `tools/build_strokes.py`; licence notes in
  the file's `_conversion` / `_license` fields.

## Debug broadcast (debug builds)

```bash
adb -s emulator-5554 shell "am broadcast -a io.embodit.brushtip.DEBUG -p io.embodit.brushtip --es cmd 'item 永 2'"
tools/cmd.sh emulator-5554 'item 永 2'
```

Every command goes through the same events as the window / plate keys. Each line logs `CMD <name> -> <state line>`.

| command | does | precondition |
|---|---|---|
| `goto <S00..S22 \| S07b S07c S09m S10b S13a S13b S13c S13d S14 S14b>` | jump to a state (sub-screens via their own events) | app launched |
| `start` | S01 [我有纸和笔，开始] → S02 (plane detection on, 5 s to virtual desk) | S01 |
| `desk [belowEyesM]` | injects a TABLE plane 0.5 m ahead, 0.42 m below the eyes → S03 if in S02 | head ready |
| `nodesk` | [直接用虚拟桌] → S16 | any |
| `look` | S01 [先看看（虚拟纸）] → S16; `continue` then opens Watch on 永 (S21) | S01 |
| `havereal` | 设置·纸 [我有真纸] (same event as the key) → S02 / S03, or S18 without Spatial Data | settings paper |
| `drop` | the drop tap 0.45 m ahead on the desk → S04 | S03 + `desk` |
| `preset a4\|28\|34\|custom` | paper size chip | S03 / S04 |
| `corner i dx dy` | drags corner i (1..4) by dx, dy paper mm | S04 / S19 |
| `corners` | marks all four corners placed where they are | S04 |
| `stick v ms` | thumbstick x = v for ms (turns the frame) | S04 / S19 |
| `lift d` | height tweak ± d mm | S04 / S19 |
| `confirm` | [对好了] → S06 → S07 (anchor saved) | S04 / S19 |
| `continue` | S16 [继续] → S07 (or returnTo) | S16 |
| `deskheight d` / `deskturn deg` / `desktome` | virtual desk adjust / [移到我面前] (head sample) | S16 |
| `set n` | copybook set row n (0..13 = the 14 sets of `Lessons.SETS`, 8..13 the stele sets which also switch the school; 14 = 我的 / S07b) | S07 |
| `schools` / `school yan\|liu\|ou\|zhao` | S07c / pick a school | S07 |
| `item <char\|0..7\|id> [stroke]` | open an item in Write along (0..7 = the 8 basic strokes) → S09, optionally at stroke n | frame ready |
| `play` `pause` `next` `prev` `stroke n` `replay` | practice controls | S09 |
| `more on\|off` | S09m | S09 |
| `speed slow\|normal\|fast` · `outline [on\|off]` · `autoplay [on\|off]` · `mute on\|off` | S09m switches | any |
| `done` | [写完了] → S10 (practice cell moves on; full sheet → S10b) | S09 |
| `again` / `nextitem` / `paperback` / `compare [on\|off]` | S10 keys | S10 |
| `anychar <字>` / `today` | S11 → S09 | frame ready |
| `import` / `scale d` / `grid on\|off` / `importuse` | S12 with a sample page → S20 | frame ready |
| `tracking lost\|ok` | S17 tracking lost / recovered | real paper frame |
| `tab practice\|copybook\|settings` · `sub a\|b\|c\|d\|h\|l\|none` | TabBar / settings sub-pages (h = 怎么操作, l = 许可原文, s = 字帖出处) | — |
| `clear` / `exit` / `yes` / `no` | S14 / S14b and their keys | settings |
| `hand left\|right` · `lang zh\|en\|system` · `cell mm` · `opacity n` · `advance pinch\|dwell` · `volume mute\|low\|mid\|high` | settings | — |
| `perm deny\|grant\|real` | stands in for the system's Spatial Data answer (q3-1: `perm deny`, `goto S01`, `start` -> S18; `perm grant` -> the 1 s poll moves on to S02 by itself) | — |
| `back` | what BACK / controller B does (D60, `BackRule`): one step back, a closed window reopens, never exits; a real key: `adb shell input keyevent 4` / `97` | — |
| `recall` | [叫回面前] (close → level gate → reopen) | — |
| `freeze [on\|off]` | holds the ghost brush on the current frame (D36 short-lived states) | S09 |
| `panel` | the panel key on the desk: open ↔ hide the main window (minimise keeps where it was dragged; a closed window opens fresh) | head ready |
| `probe [window\|strokePlate\|hintPlate]` | control bounds in panel px (for `adb shell input tap X Y`) | — |
| `fit [reset]` | overflow summary (`OVERFLOW` lines) | — |
| `blank` | QA whitespace measure of the current page: `BLANK <page> lang= outer=% band=%` (outer ≤ 25 %, inner band ≤ 20 %); `tools/blank.sh SERIAL OUT.md` measures every page in zh and en | — |
| `dump` | state, window, brush (phase, s, pressure, tilt, sink), phase durations, ink, plates, planes; in Watch also `DUMP watch` (phase, stroke, seg, frame index / total, ink load, ink pixels, tile uploads, worst batch ms, view, first-use timings) | — |
| `watch [字\|0..7\|id] [yan\|liu\|ou\|zhao]` | the item in Watch mode → S21 (same event as [看示范]; no frame yet = the virtual desk is placed first) | head ready |
| `write` | [跟着写 ›]: the same item in Write along → S09 | S21 |
| `wplay` `wpause` `wreplay` `wnext` `wprev` | the Watch plate's transport keys | S21, `WATCH ready` logged |
| `wspeed 1\|0.5\|0.25` (no value = next) · `wview desk\|top\|side\|close` (no value = next) | the plate's speed / view keys | S21 |
| `wseek <stroke 1..n> <0..1>` | jumps into that stroke and pauses | S21, ready |
| `wscrub <stroke 1..n> <0..1>` | the same through scrubBegin / scrubBy / scrubEnd (what a drag on the brush does) | S21, ready |
| `wseal <0..1>` | jumps into the seal part and pauses (1 = sealed: tick, the sheet is saved) | S21, ready |
| `curves [on\|off]` · `numbers [on\|off]` | the two S21 switches | S21 |
| `works` · `worksback` · `work next\|prev\|export\|delete` | S22 and its keys (`work delete` twice = asked, then deleted) | S21 / S22 |

## Screenshot list (design `states[].qaCapture`)

`tools/evidence.sh <serial>` runs the list below on a fresh install into `spatial-app-factory/apps/brush-tip/build/$VERDIR` (default `v011`).
If a stale system "isn't responding" dialog is on screen (it survives the process), reboot the emulator first.

Path to every state from a fresh install (`pm clear`, launch, wait for S01):

- S01: launch. S16: `nodesk`. S07: `nodesk`, `continue`. S07b: `set 6`. S07c: `schools`.
- S02 / S03 / S04 / S06: `start`, `desk`, (S03) `drop`, (S04) `corner 1 3 -2`, `stick 0.8 600`, `confirm` (S06 lasts 0.8 s).
- S09: `item 永 2` (横折钩); slow + pause: `speed slow`, wait, `pause`; outline off: `outline off`; left hand: `hand left`.
- Four schools on 十: `school liu`, `item 十 2`, wait ~1.5 s, `freeze on`; repeat for yan / ou / zhao.
- S09m: `more on`. S10: `done`. S10b: `goto S10b`. S11: `anychar 福`. S12 / S20: `import`, `scale 50`, `importuse`.
- S13 / S13a-d / 怎么操作: `tab settings`, `sub a` … `sub h`. S14 / S14b: `clear` / `exit`.
- S21 (Watch): `nodesk`, `continue`, `watch 永` (or S01 [先看看] → S16 `continue`); wait for `WATCH ready` in the log
  before transport commands. Seal + saved work: `wseal 1`. Views: `wview top|side|close|desk`. S22: `works`.
- S15: after `confirm`, force-stop and relaunch (anchor restore). S17: real frame + `tracking lost`. S18: `goto S18`.

## Spatial Data permission (v0.1.2, D58)

The manifest asks for `com.picovr.permission.SPATIAL_DATA` (plane detection). Entering any desk / paper screen
(S02 / S03 / S04 / S19) without it goes to S18, which shows the system prompt; ON_RESUME re-checks and carries on to
the screen the user was going to. After two refusals [授权] becomes [去系统设置]. A system that does not define the
permission (the emulator image so far) counts as granted. Log prefix `PERM`.

## Logs

Tag `BrushTip`. Prefixes: `STATE UI ITEM STROKE BRUSH ALIGN ANCHOR PLANE DESK WINDOW GATE FRAME DIAG CMD DUMP TAP DRAG
SOUND OVERFLOW PERM PROGRESS WATCH WORKS`. `DIAG t=1s/3s/5s` lines give the window, paper and plates' world positions relative to the head.

## v0.2.0 notes

- Schools: `School.st` (`Structure`) is each school's own 结体, applied after the strokes are cut and classified, so
  stroke kinds never change with it. `tools/styles_compare.py` + the `StylesCompareExport` test draw the side-by-side
  sheet (`BRUSHTIP_STYLES_OUT=x.json ./gradlew testDebugUnitTest --tests '*StylesCompareExport*'`, then
  `python tools/styles_compare.py x.json out.png`; needs Pillow).
- Pinyin + meanings: `Content.dict` (`domain/CharInfo.kt`), assets `dict/chars.json` (Make Me a Hanzi dictionary.txt,
  LGPL 3+, built by `tools/build_dict.py`) and `dict/lesson-gloss.json` (own words). `charLine()` in Pages.kt.
- Language: the key in the settings home title row (`lang_switch`) flips zh / en; `lang zh|en|system` in the debug bus.
- Permission page (S18): `PermPoll` looks once a second while the page shows (no ON_RESUME in Full / Shared Space).
- `tools/evidence.sh SERIAL` takes the whole screenshot list in zh and en into `apps/brush-tip/build/v020`;
  `tools/blank.sh SERIAL OUT.md` measures the whitespace of every page.

## v0.2.1 notes (gate C: no head-pitch gate)

- The main window opens at once when the Stage starts; nothing waits for a level head (`LevelGate` deleted, profile D10
  re-offence: no UI may show / hide on head pitch, direction or dwell).
- Panel key: a fourth attachment `panelKey` (`PanelToggle` in domain, `stepKeyPlate` in BtScene). On the paper frame it
  sits outside the far corner away from the writing hand (Watch: the near corner, so the Watch plate never hides it);
  without a frame, 0.55 m ahead and 0.31 m down, moved back in front only if > 70° off the head's yaw. Label
  [打开面板 / 收起面板]. Hide = `minimizeWindowContainer` (comes back where it was dragged), open from ON_STOP =
  `restoreWindowContainer`, from closed (×) = `openWindowContainer`. Debug: `panel` (same call). Accessibility node
  name = the key's label, so `pico-cli interact act --text 收起面板 --action click` presses it for real.
- The plates' [叫回面板] keys are gone (one key does it); settings [叫回面前] and BACK-reopens stay.
- The window is moved with the system caption bar (dot under the window → middle handle), no own drag bar (D21).
