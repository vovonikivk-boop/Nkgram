"""NKgram: генерация иконок приложения из одного исходника.

Положите квадратную картинку в корень репозитория под именем ``logo2.jpg``
(или передайте путь аргументом) и запустите::

    python Tools/nk_icon_gen.py

Скрипт раскладывает mipmap-ресурсы для всех плотностей:

* ``nk_logo2_background.png`` — фон адаптивной иконки (108 dp), картинка целиком: рисунок задуман как фон «в край», а логотип и так в центре;
* ``nk_logo2_foreground.png`` — прозрачный верхний слой (108 dp): весь рисунок
  живёт в фоне, поэтому маска лаунчера его не сжимает;
* ``nk_logo2_launcher.png`` — обычная иконка для Android ниже 8.0 (48 dp);
* ``nk_logo2_launcher_round.png`` — она же в круге для ``android:roundIcon``.

Исходник обрезается по центру до квадрата, так что пропорции не ломаются.
После генерации остаётся только собрать APK.
"""

import os
import sys

from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "TMessagesProj", "src", "main", "res")
PREFIX = "nk_logo2"

DENSITIES = {
    "mdpi": 1.0,
    "hdpi": 1.5,
    "xhdpi": 2.0,
    "xxhdpi": 3.0,
    "xxxhdpi": 4.0,
}

# 108 dp — стандартный размер слоя адаптивной иконки, 48 dp — обычной.
ADAPTIVE_DP = 108
LEGACY_DP = 48


def load_square(path):
    image = Image.open(path).convert("RGBA")
    width, height = image.size
    side = min(width, height)
    left = (width - side) // 2
    top = (height - side) // 2
    return image.crop((left, top, left + side, top + side))


def resize(image, size):
    # LANCZOS: без мыла на мелких плотностях и без лесенки на крупных
    return image.resize((size, size), Image.LANCZOS)


def round_icon(image):
    size = image.size[0]
    mask = Image.new("L", (size, size), 0)
    draw = ImageDraw.Draw(mask)
    draw.ellipse((0, 0, size - 1, size - 1), fill=255)
    result = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    result.paste(image, (0, 0), mask)
    return result


def save(image, density, name):
    folder = os.path.join(RES, "mipmap-" + density)
    os.makedirs(folder, exist_ok=True)
    path = os.path.join(folder, name)
    image.save(path, "PNG", optimize=True)
    return path


def main():
    source = sys.argv[1] if len(sys.argv) > 1 else os.path.join(ROOT, "logo2.jpg")
    if not os.path.exists(source):
        print("Нет исходника: " + source)
        return 1

    art = load_square(source)
    written = 0

    for density, scale in DENSITIES.items():
        adaptive_size = int(round(ADAPTIVE_DP * scale))
        adaptive = resize(art, adaptive_size)
        legacy = resize(art, int(round(LEGACY_DP * scale)))

        save(adaptive, density, PREFIX + "_background.png")
        # Верхний слой адаптивной иконки пустой: рисунок целиком в фоне, чтобы
        # лаунчер не уменьшал его до safe zone и не резал самолётик.
        empty = Image.new("RGBA", adaptive.size, (0, 0, 0, 0))
        save(empty, density, PREFIX + "_foreground.png")
        save(legacy, density, PREFIX + "_launcher.png")
        save(round_icon(legacy), density, PREFIX + "_launcher_round.png")
        written += 4

    print("Готово: %d файлов в %s" % (written, RES))
    return 0


if __name__ == "__main__":
    sys.exit(main())
