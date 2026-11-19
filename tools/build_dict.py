#!/usr/bin/env python
"""Build app/src/main/assets/dict/chars.json: pinyin and a short English gloss for every bundled character.

Source: Make Me a Hanzi dictionary.txt (skishore/makemeahanzi), derived from Unihan and CJKlib. Its COPYING file puts
dictionary.txt under the GNU Lesser General Public License, version 3 or (at your option) any later version; the
licence text ships unmodified as app/src/main/assets/licenses/MAKEMEAHANZI-LGPL.txt (+ GPL-3.0.txt, which the LGPL
incorporates). The output is a modified version of that data under the same licence; its `_conversion` field is the
modification notice.

    python -I tools/build_dict.py --dictionary <path to dictionary.txt>

For every character of assets/strokes/glyphs.json: {"p": first pinyin reading, "d": first sense of the definition,
cut to at most --max characters}. The one-line Chinese / English meanings of the lesson characters are not from this
file: they are written by hand in assets/dict/lesson-gloss.json.
"""
import argparse
import datetime
import io
import json
import os

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
GLYPHS = os.path.join(ROOT, "app", "src", "main", "assets", "strokes", "glyphs.json")
OUT = os.path.join(ROOT, "app", "src", "main", "assets", "dict", "chars.json")


def short_gloss(definition, limit):
    """First sense (up to the first ';'), then whole comma-separated parts while they fit, else cut at a word."""
    sense = (definition or "").split(";")[0].strip()
    if len(sense) <= limit:
        return sense
    out = ""
    for part in sense.split(","):
        nxt = (out + ", " if out else "") + part.strip()
        if len(nxt) > limit:
            break
        out = nxt
    if out:
        return out
    cut = sense[:limit - 1]
    if " " in cut:
        cut = cut[:cut.rindex(" ")]
    return cut.rstrip(" ,") + "…"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dictionary", required=True)
    ap.add_argument("--max", type=int, default=40)
    a = ap.parse_args()
    with io.open(GLYPHS, encoding="utf-8") as f:
        wanted = list(json.load(f)["chars"].keys())
    entries = {}
    with io.open(a.dictionary, encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            o = json.loads(line)
            entries[o["character"]] = o
    chars = {}
    missing = []
    for ch in sorted(wanted):
        o = entries.get(ch)
        pinyin = (o or {}).get("pinyin") or []
        if not pinyin:
            missing.append(ch)
            continue
        chars[ch] = {"p": pinyin[0], "d": short_gloss(o.get("definition"), a.max)}
    out = {
        "_source": "Make Me a Hanzi dictionary.txt (github.com/skishore/makemeahanzi), derived from Unihan "
                   "(unicode.org/charts/unihan.html) and CJKlib (github.com/cburgmer/cjklib).",
        "_license": "GNU Lesser General Public License, version 3 or any later version (see "
                    "assets/licenses/MAKEMEAHANZI-COPYING.txt, MAKEMEAHANZI-LGPL.txt and GPL-3.0.txt). "
                    "This derived data is under the same license.",
        "_conversion": "Modified: converted from Make Me a Hanzi dictionary.txt on %s by tools/build_dict.py. Kept only "
                       "the characters of assets/strokes/glyphs.json; per character only the first pinyin reading "
                       "('p') and the first sense of the English definition, shortened to at most %d characters ('d'). "
                       "Decomposition, etymology, radical and stroke matches removed."
                       % (datetime.date.today().isoformat(), a.max),
        "chars": chars,
    }
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with io.open(OUT, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False, separators=(",", ":"))
    print("wrote %s: %d of %d characters, %d bytes" % (OUT, len(chars), len(wanted), os.path.getsize(OUT)))
    if missing:
        print("no pinyin in the dictionary for: " + "".join(missing))


if __name__ == "__main__":
    main()
