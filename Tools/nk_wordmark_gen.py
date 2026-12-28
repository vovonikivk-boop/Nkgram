#!/usr/bin/env python3
"""NKgram: генератор векторного словарного логотипа (wordmark) из шрифта приложения.

Зачем: на экране чатов над рядом историй Telegram рисовал свой wordmark —
вектор `telegram_logo_2.xml` (ImageView в DialogStoriesCell). Это не строка,
поэтому переименование строк его не меняло: буквы «Telegram» запечены в pathData.
Скрипт вырезает контуры нужного текста из шрифта, который и так лежит в assets,
и пишет такой же vector drawable, только с надписью NKgram.

Пропорции специально повторяют оригинал: тот же viewport 269x61, та же высота
капители (42.24 юнита) и та же базовая линия (43), поэтому в кадре 90x22 dp
новый wordmark встаёт на место старого без правок разметки.

Запуск:  python Tools/nk_wordmark_gen.py
"""

import os
import sys

from fontTools.pens.boundsPen import BoundsPen
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FONT = os.path.join(ROOT, "TMessagesProj", "src", "main", "assets", "fonts", "rmedium.ttf")
OUT = os.path.join(ROOT, "TMessagesProj", "src", "main", "res", "drawable", "nkgram_wordmark.xml")

TEXT = "NKgram"

# Геометрия оригинала (telegram_logo_2.xml): viewport 269x61, капитель 0.76..43.
# Из него берём только масштаб: 20.408922 dp на 61 юнит.
DP_PER_UNIT = 20.408922 / 61.0
CAP_TOP = 0.76
BASELINE = 43.0
LEFT = 0.42


def num(value):
    """Компактное число без экспоненты — путь должен быть короче и точнее."""
    text = f"{value:.3f}".rstrip("0").rstrip(".")
    return text if text not in ("", "-0") else "0"


def glyph_bounds(glyph_set, name):
    pen = BoundsPen(glyph_set)
    glyph_set[name].draw(pen)
    return pen.bounds


def main():
    if not os.path.exists(FONT):
        sys.exit(f"нет шрифта: {FONT}")

    font = TTFont(FONT)
    glyph_set = font.getGlyphSet()
    cmap = font.getBestCmap()

    names = []
    for ch in TEXT:
        if ord(ch) not in cmap:
            sys.exit(f"в шрифте нет символа {ch!r}")
        names.append(cmap[ord(ch)])

    cap = glyph_bounds(glyph_set, cmap[ord("N")])
    if cap is None:
        sys.exit("не удалось измерить капитель буквы N")
    cap_height_units = cap[3] - cap[1]
    target_cap = BASELINE - CAP_TOP
    scale = target_cap / cap_height_units

    paths = []
    x = LEFT
    box = None
    for name in names:
        pen = SVGPathPen(glyph_set, ntos=num)
        # шрифт считает Y вверх, Android — вниз: переворачиваем и ставим на базовую линию
        transform = TransformPen(pen, (scale, 0, 0, -scale, x, BASELINE))
        bounds = BoundsPen(glyph_set)
        glyph_set[name].draw(transform)
        glyph_set[name].draw(TransformPen(bounds, (scale, 0, 0, -scale, x, BASELINE)))
        if bounds.bounds:
            b = bounds.bounds
            box = b if box is None else (min(box[0], b[0]), min(box[1], b[1]), max(box[2], b[2]), max(box[3], b[3]))
        data = pen.getCommands()
        if data:
            paths.append(data)
        x += glyph_set[name].width * scale

    if box is None:
        sys.exit("пустой контур")

    # viewport — сам контур надписи: лишних полей нет, размер в dp считается от него
    viewport_w = box[2] - box[0]
    viewport_h = box[3] - box[1]
    width_dp = viewport_w * DP_PER_UNIT
    height_dp = viewport_h * DP_PER_UNIT

    body = "\n".join(
        '        <path android:fillColor="#FFFFFFFF" android:fillType="nonZero"\n'
        f'            android:pathData="{data}"/>'
        for data in paths
    )
    # контуры считаются от левого края капители, а viewport — это сам bbox: сдвигаем
    group = (
        '    <group\n'
        f'        android:translateX="{num(round(-box[0], 3))}"\n'
        f'        android:translateY="{num(round(-box[1], 3))}">\n'
        f'{body}\n'
        '    </group>'
    )
    xml = (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        f'    android:width="{num(round(width_dp, 2))}dp"\n'
        f'    android:height="{num(round(height_dp, 2))}dp"\n'
        f'    android:viewportWidth="{num(round(viewport_w, 2))}"\n'
        f'    android:viewportHeight="{num(round(viewport_h, 2))}">\n'
        f'{group}\n'
        '</vector>\n'
    )

    with open(OUT, "w", encoding="utf-8", newline="\n") as fh:
        fh.write(xml)

    print(f"записано: {OUT}")
    print(f"глифов: {len(paths)}, viewport: {num(round(viewport_w, 2))}x{num(round(viewport_h, 2))}, "
          f"размер: {num(round(width_dp, 2))}x{num(round(height_dp, 2))} dp, масштаб: {scale:.4f}")


if __name__ == "__main__":
    main()
