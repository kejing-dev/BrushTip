#!/usr/bin/env python
"""Build app/src/main/assets/strokes/glyphs.json: the stroke skeletons (medians) Brush Tip ships.

Source (design `content.source`): Make Me a Hanzi graphics.txt (skishore/makemeahanzi), derived from Arphic PL
KaitiM GB / UKai, Arphic Public License. Only each stroke's median is kept; the outlines are regenerated per school
in the app (domain/Schools.kt), so no font outline is shipped.

    python -I tools/build_strokes.py --graphics <path to graphics.txt> [--chars <file with characters>]
    python -I tools/build_strokes.py --sample <apps/brush-tip/sample.html>   # the gate-B sample's 27 lesson glyphs

Without --chars every character of the GB2312 level-1 range that graphics.txt covers is kept (design `content.coverage`).
The output's `_conversion` field is the modification notice the Arphic Public License asks for (design N4).
"""
import argparse
import datetime
import io
import json
import os

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
OUT = os.path.join(ROOT, "app", "src", "main", "assets", "strokes", "glyphs.json")
LESSON = "一十人主地小口" + "一二三十工" + "人大天口中" + "山水日月木" + "永小心火文" + "春安和乐福"


def gb2312_level1():
    out = []
    for hi in range(0xB0, 0xD8):
        for lo in range(0xA1, 0xFF):
            if hi == 0xD7 and lo > 0xF9:
                break
            try:
                out.append(bytes([hi, lo]).decode("gb2312"))
            except UnicodeDecodeError:
                pass
    return out


def from_graphics(path, wanted):
    got = {}
    with io.open(path, encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            o = json.loads(line)
            ch = o["character"]
            if ch in wanted:
                got[ch] = o["medians"]
    return got


def from_sample(path):
    s = io.open(path, encoding="utf-8").read()
    i = s.find("window.GLYPHS=") + len("window.GLYPHS=")
    d, _ = json.JSONDecoder().raw_decode(s[i:])
    return {ch: g["medians"] for ch, g in d.items()}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--graphics")
    ap.add_argument("--sample")
    ap.add_argument("--chars")
    a = ap.parse_args()
    if a.graphics:
        wanted = set(io.open(a.chars, encoding="utf-8").read()) if a.chars else set(gb2312_level1())
        wanted |= set(LESSON)
        meds = from_graphics(a.graphics, wanted)
        src = "Make Me a Hanzi graphics.txt"
    elif a.sample:
        meds = from_sample(a.sample)
        src = "the gate-B sample (apps/brush-tip/sample.html), whose glyph data was taken from Make Me a Hanzi graphics.txt"
    else:
        ap.error("--graphics or --sample")
    missing = [c for c in dict.fromkeys(LESSON) if c not in meds]
    if missing:
        raise SystemExit("lesson characters missing: " + "".join(missing))
    out = {
        "_conversion": "Converted from %s on %s by tools/build_strokes.py: only the 'medians' arrays are kept "
                       "(stroke outlines removed; the app regenerates outlines per calligraphy school). "
                       "Original data: Make Me a Hanzi (github.com/skishore/makemeahanzi), derived from Arphic PL "
                       "KaitiM GB and UKai." % (src, datetime.date.today().isoformat()),
        "_license": "Arphic Public License (see assets/licenses/ARPHICPL.TXT). This derived data is under the same license.",
        "chars": {ch: meds[ch] for ch in sorted(meds)},
    }
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with io.open(OUT, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False, separators=(",", ":"))
    print("wrote %s: %d characters, %d bytes" % (OUT, len(meds), os.path.getsize(OUT)))


if __name__ == "__main__":
    main()
