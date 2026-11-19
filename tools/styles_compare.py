#!/usr/bin/env python3
"""Draw the four schools side by side (q3-4, profile B30) from the JSON written by the StylesCompareExport unit test.

    BRUSHTIP_STYLES_OUT=/tmp/styles.json ./gradlew testDebugUnitTest --tests '*StylesCompareExport*'
    python3 -I tools/styles_compare.py /tmp/styles.json out.png
"""
import json
import sys

from PIL import Image, ImageDraw, ImageFont

NAMES = [("yan", "颜体 Yan"), ("liu", "柳体 Liu"), ("ou", "欧体 Ou"), ("zhao", "赵体 Zhao")]
CELL, PAD, HEAD, SS = 360, 24, 64, 3


def font(size):
    for p in ("/System/Library/Fonts/PingFang.ttc", "/System/Library/Fonts/STHeiti Medium.ttc", "/System/Library/Fonts/Hiragino Sans GB.ttc"):
        try:
            return ImageFont.truetype(p, size)
        except OSError:
            pass
    return ImageFont.load_default()


def main():
    data = json.load(open(sys.argv[1], encoding="utf-8"))
    chars = list(data.keys())
    w, h = PAD + 4 * (CELL + PAD), HEAD + len(chars) * (CELL + PAD) + PAD
    img = Image.new("RGB", (w * SS, h * SS), "#f4efe4")
    d = ImageDraw.Draw(img)
    f = font(30 * SS)
    for c, (_, label) in enumerate(NAMES):
        d.text(((PAD + c * (CELL + PAD) + CELL / 2) * SS, HEAD / 2 * SS), label, fill="#1d1b19", font=f, anchor="mm")
    for r, ch in enumerate(chars):
        for c, (sid, _) in enumerate(NAMES):
            x0, y0 = PAD + c * (CELL + PAD), HEAD + r * (CELL + PAD)
            d.rectangle([x0 * SS, y0 * SS, (x0 + CELL) * SS, (y0 + CELL) * SS], fill="#fbf8f1", outline="#c2362b", width=2 * SS)
            for a, b in (((0, .5), (1, .5)), ((.5, 0), (.5, 1)), ((0, 0), (1, 1)), ((0, 1), (1, 0))):
                d.line([(x0 + a[0] * CELL) * SS, (y0 + a[1] * CELL) * SS, (x0 + b[0] * CELL) * SS, (y0 + b[1] * CELL) * SS], fill="#e8b8b0", width=SS)
            k = CELL * 0.86 / 1024.0
            ox, oy = x0 + CELL * 0.07, y0 + CELL * 0.07
            for poly in data[ch][sid]:
                # glyph units: y up, baseline at 900 - 1024
                d.polygon([((ox + p[0] * k) * SS, (oy + (900 - p[1]) * k) * SS) for p in poly], fill="#141414")
    img.resize((w, h), Image.LANCZOS).save(sys.argv[2])
    print(sys.argv[2], w, h)


if __name__ == "__main__":
    main()
