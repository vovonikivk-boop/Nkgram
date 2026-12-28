#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
NKgram OTA server.

Один файл, без внешних зависимостей кроме Flask.
Хранит релизы и устройства в SQLite, раздаёт APK через nginx (X-Accel-Redirect).

Переменные окружения:
    NKGRAM_OTA_DIR          каталог с ota.sqlite3 и apks/   (по умолчанию /opt/nkgram-ota)
    NKGRAM_OTA_PUBLIC_BASE  публичный префикс API            (по умолчанию https://bynkzq.ru/ota)
    NKGRAM_OTA_PASSWORD     пароль админ-API                 (обязательно задать!)
    NKGRAM_OTA_XACCEL       1 — раздавать APK через nginx    (по умолчанию 1)

Публичный API (без пароля, только чтение статуса волны):
    GET  /api/v1/ping
    GET  /api/v1/update?device=<id>&vc=<versionCode>
    GET  /api/v1/manifest
    GET  /api/v1/apk/<release_id>/<name>
    GET  /api/v1/image/<release_id>/<name>   постер релиза (картинка в окне обновления)
    GET  /api/v1/badges[?v=<версия>]    значки: список + привязки username -> значок
    GET  /api/v1/badge/<id>/<file>.png  картинка значка (PNG, уже нормализованная)
    POST /api/v1/crash                  отчёт о вылете от новой сборки (JSON, без пароля)
    GET  /api/v1/crash/comment?device=  комментарий админа к вылету этого устройства
    POST /api/v1/crash/seen             отметка «комментарий прочитан»

ВАЖНО: эндпоинты вылетов добавлены рядом и никак не меняют формат
/api/v1/update и /api/v1/manifest. Старые сборки про них не знают и
обновляются ровно как раньше — совместимость не трогаем.

Отчёт о вылете: клиент пишет JSON на диск в обработчике падения и досылает
его при следующем запуске. Сервер хранит последние MAX_CRASHES_KEPT строк,
ограничивает частоту с одного устройства и раздаёт комментарии админа.

Каждый релиз подписан HMAC-SHA256 (NKGRAM_OTA_SIGN_KEY): подпись покрывает
version_code, version_name, размер, MD5 и SHA-256 сертификата подписи APK.
Приложение проверяет её до того, как показать обновление, поэтому подменить
ответ сервера или подсунуть APK, подписанный другим ключом, не получится.

Админ-API (заголовок X-Admin-Password):
    POST /api/admin/release                     multipart: apk + поля
    GET  /api/admin/status
    GET  /api/admin/releases
    POST /api/admin/release/<id>/active         {"active": true|false}
    POST /api/admin/release/<id>/delete

Значки (админ-API):
    GET  /api/admin/badges                      список значков + кому выдан
    POST /api/admin/badges                      multipart: name, description, icon
    POST /api/admin/badges/assign               {"username": "...", "badge_id": 1}
    POST /api/admin/badges/unassign             {"username": "..."}
    POST /api/admin/badge/<id>/delete

Логи вылетов (админ-API):
    GET  /api/admin/crashes[?limit=100]        последние отчёты: ник, причина, стек
    POST /api/admin/crash/comment              {"id": 1, "comment": "..."} (пусто — убрать)
    POST /api/admin/crash/<id>/delete
    POST /api/admin/crashes/clear
"""

import hashlib
import zipfile
import re
import ast
import hmac
import io
import os
import sqlite3
import time
import uuid
from functools import wraps

from flask import Flask, g, jsonify, request, send_file

# --------------------------------------------------------------------------
# Конфигурация
# --------------------------------------------------------------------------

APP_DIR = os.environ.get("NKGRAM_OTA_DIR", "/opt/nkgram-ota")
DB_PATH = os.path.join(APP_DIR, "ota.sqlite3")
APK_DIR = os.path.join(APP_DIR, "apks")
BADGE_DIR = os.path.join(APP_DIR, "badges")
IMAGE_DIR = os.path.join(APP_DIR, "images")

PUBLIC_BASE = (os.environ.get("NKGRAM_OTA_PUBLIC_BASE") or "https://bynkzq.ru/ota").rstrip("/")
ADMIN_PASSWORD = os.environ.get("NKGRAM_OTA_PASSWORD") or ""
USE_XACCEL = os.environ.get("NKGRAM_OTA_XACCEL", "1") == "1"

MAX_APK_BYTES = 400 * 1024 * 1024
MAX_DESCRIPTION = 4000

# --- постер релиза (показывается в окне обновления) ------------------------
# Картинка необязательна: релиз без неё работает как раньше, а старые клиенты
# просто игнорируют лишнее поле в манифесте.
MAX_RELEASE_IMAGE_BYTES = 8 * 1024 * 1024
IMAGE_MAX_WIDTH = 1080

# --- значки (кастомные бейджи рядом с ником) -------------------------------
# Картинка значка всегда приводится к квадрату BADGE_ICON_SIZE пикселей в PNG
# с прозрачностью: клиент рисует её рядом с ником в любом размере и плотности
# экрана, поэтому «сырой» формат загруженного файла никого не волнует.
MAX_BADGE_BYTES = 4 * 1024 * 1024
BADGE_ICON_SIZE = 128
MAX_BADGE_NAME = 48
MAX_BADGE_DESCRIPTION = 400
MAX_USERNAME_LEN = 32
BADGE_VERSION_KEY = "badges_version"

# --- отчёты о вылетах (логи крашей) ---------------------------------------
# Строки присылает только новая сборка: старые версии про этот API не знают.
# Храним последние MAX_CRASHES_KEPT отчётов, чтобы база не росла бесконечно,
# и не даём одному устройству залить больше CRASH_RATE_LIMIT отчётов в час
# (зацикленный краш на запуске иначе засыпал бы таблицу).
MAX_CRASH_REASON = 400
MAX_CRASH_STACK = 12000
MAX_CRASH_COMMENT = 2000
MAX_CRASHES_KEPT = 2000
CRASH_RATE_LIMIT = 10

# --------------------------------------------------------------------------
# Подпись манифеста релиза
# --------------------------------------------------------------------------
# Ключ должен совпадать с BuildVars.NKGRAM_OTA_SIGN_KEY в приложении.
# Меняйте его только вместе с новой сборкой клиента: старые клиенты перестанут
# принимать обновления (это осознанная защита, а не ошибка).
SIGN_KEY_HEX = (os.environ.get("NKGRAM_OTA_SIGN_KEY") or "").strip()
SIGN_KEY_ID = os.environ.get("NKGRAM_OTA_SIGN_KEY_ID") or "nkgram-v1"
MANIFEST_VERSION = "nkgram-ota-v1"


def _sign_key():
    """Ключ из hex; если задали не-hex — используем строку как есть."""
    compact = _normalized_sign_key()
    try:
        return bytes.fromhex(compact)
    except ValueError:
        return SIGN_KEY_HEX.encode("utf-8")


def release_manifest(version_code, version_name, apk_size, md5, apk_signer):
    """Канонический манифест релиза.

    Формат обязан совпадать с NkgramOtaSignature.canonical() в приложении:
    каждая строка через ``\\n``, без завершающего перевода строки, md5 и
    отпечаток сертификата — в нижнем регистре.
    """
    return "\n".join([
        MANIFEST_VERSION,
        str(int(version_code)),
        (version_name or "").strip(),
        str(int(apk_size)),
        (md5 or "").strip().lower(),
        (apk_signer or "").strip().lower(),
    ])


def release_signature(version_code, version_name, apk_size, md5, apk_signer):
    payload = release_manifest(version_code, version_name, apk_size, md5, apk_signer).encode("utf-8")
    return hmac.new(_sign_key(), payload, hashlib.sha256).hexdigest()


def normalize_signer(raw):
    """SHA-256 сертификата APK: 64 hex-символа или пустая строка."""
    value = (raw or "").strip().lower()
    if not value:
        return ""
    if len(value) != 64 or any(ch not in "0123456789abcdef" for ch in value):
        raise ValueError("apk_signer must be a sha256 hex string")
    return value


def _normalized_sign_key():
    """Ключ без пробелов: bytes.fromhex в Python их игнорирует, а сравнение
    с клиентом должно быть однозначным."""
    return "".join(SIGN_KEY_HEX.split())

app = Flask(__name__)
app.config["MAX_CONTENT_LENGTH"] = MAX_APK_BYTES
try:
    # Кириллица в JSON как есть, а не \uXXXX (просто для читаемых логов).
    app.json.ensure_ascii = False
except Exception:
    pass

# --------------------------------------------------------------------------
# База данных
# --------------------------------------------------------------------------

SCHEMA = """
CREATE TABLE IF NOT EXISTS releases (
    id                INTEGER PRIMARY KEY AUTOINCREMENT,
    version_name      TEXT    NOT NULL,
    version_code      INTEGER NOT NULL,
    description       TEXT    NOT NULL DEFAULT '',
    image_name        TEXT    NOT NULL DEFAULT '',
    apk_name          TEXT    NOT NULL,
    apk_size          INTEGER NOT NULL DEFAULT 0,
    md5               TEXT    NOT NULL DEFAULT '',
    apk_signer        TEXT    NOT NULL DEFAULT '',
    signature         TEXT    NOT NULL DEFAULT '',
    wave_size         INTEGER NOT NULL DEFAULT 10,
    wave_interval_min INTEGER NOT NULL DEFAULT 60,
    first_wave_at     INTEGER NOT NULL DEFAULT 0,
    created_at        INTEGER NOT NULL,
    active            INTEGER NOT NULL DEFAULT 1
);

CREATE TABLE IF NOT EXISTS devices (
    device_id    TEXT PRIMARY KEY,
    version_code INTEGER NOT NULL DEFAULT 0,
    first_seen   INTEGER NOT NULL,
    last_seen    INTEGER NOT NULL,
    user_agent   TEXT
);

CREATE TABLE IF NOT EXISTS release_devices (
    release_id  INTEGER NOT NULL,
    device_id   TEXT    NOT NULL,
    wave        INTEGER NOT NULL,
    assigned_at INTEGER NOT NULL,
    PRIMARY KEY (release_id, device_id)
);

CREATE INDEX IF NOT EXISTS idx_release_devices_release ON release_devices (release_id);

-- Значки: сами картинки лежат в badges/, в базе — только метаданные.
CREATE TABLE IF NOT EXISTS badges (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    name        TEXT    NOT NULL,
    description TEXT    NOT NULL DEFAULT '',
    file_name   TEXT    NOT NULL,
    width       INTEGER NOT NULL DEFAULT 0,
    height      INTEGER NOT NULL DEFAULT 0,
    size_bytes  INTEGER NOT NULL DEFAULT 0,
    created_at  INTEGER NOT NULL,
    updated_at  INTEGER NOT NULL,
    active      INTEGER NOT NULL DEFAULT 1
);

-- Кому какой значок выдан. username — как в Telegram, в нижнем регистре.
CREATE TABLE IF NOT EXISTS badge_assignments (
    username    TEXT PRIMARY KEY,
    badge_id    INTEGER NOT NULL,
    assigned_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_badge_assignments_badge ON badge_assignments (badge_id);

-- Служебные значения (версия списка значков для кэша клиентов).
CREATE TABLE IF NOT EXISTS meta (
    key   TEXT PRIMARY KEY,
    value TEXT NOT NULL DEFAULT ''
);

-- Отчёты о вылетах приложения. username — для админки («кто упал»),
-- device_id — чтобы показать комментарий именно этому устройству.
-- comment_seen сбрасывается при каждом новом комментарии.
CREATE TABLE IF NOT EXISTS crashes (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    device_id    TEXT    NOT NULL,
    username     TEXT    NOT NULL DEFAULT '',
    user_id      INTEGER NOT NULL DEFAULT 0,
    reason       TEXT    NOT NULL DEFAULT '',
    stack        TEXT    NOT NULL DEFAULT '',
    thread_name  TEXT    NOT NULL DEFAULT '',
    version_name TEXT    NOT NULL DEFAULT '',
    version_code INTEGER NOT NULL DEFAULT 0,
    brand        TEXT    NOT NULL DEFAULT '',
    model        TEXT    NOT NULL DEFAULT '',
    sdk          INTEGER NOT NULL DEFAULT 0,
    client_time  INTEGER NOT NULL DEFAULT 0,
    created_at   INTEGER NOT NULL,
    comment      TEXT    NOT NULL DEFAULT '',
    comment_at   INTEGER NOT NULL DEFAULT 0,
    comment_seen INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_crashes_device ON crashes (device_id);
CREATE INDEX IF NOT EXISTS idx_crashes_pending ON crashes (device_id, comment_seen);

-- NKgram plugin store: ZIP archives with Python plugins.
CREATE TABLE IF NOT EXISTS plugins (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    slug        TEXT    NOT NULL DEFAULT '',
    name        TEXT    NOT NULL DEFAULT '',
    version     TEXT    NOT NULL DEFAULT '',
    author      TEXT    NOT NULL DEFAULT '',
    description TEXT    NOT NULL DEFAULT '',
    filename    TEXT    NOT NULL DEFAULT '',
    size        INTEGER NOT NULL DEFAULT 0,
    sha256      TEXT    NOT NULL DEFAULT '',
    downloads   INTEGER NOT NULL DEFAULT 0,
    created_at  INTEGER NOT NULL DEFAULT 0
);


-- NKgram streak ("flame"). Device token is issued by /api/v1/device.
CREATE TABLE IF NOT EXISTS nk_devices (
    device_id  TEXT PRIMARY KEY,
    token      TEXT NOT NULL,
    created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS nk_users (
    user_id   INTEGER PRIMARY KEY,
    last_seen INTEGER NOT NULL DEFAULT 0,
    opted_out INTEGER NOT NULL DEFAULT 1
);
CREATE TABLE IF NOT EXISTS nk_streaks (
    a        INTEGER NOT NULL,
    b        INTEGER NOT NULL,
    count    INTEGER NOT NULL DEFAULT 0,
    last_day TEXT    NOT NULL DEFAULT '',
    PRIMARY KEY (a, b)
);
CREATE TABLE IF NOT EXISTS nk_streak_activity (
    user_id   INTEGER NOT NULL,
    friend_id INTEGER NOT NULL,
    day       TEXT    NOT NULL,
    PRIMARY KEY (user_id, friend_id, day)
);

"""


def cleanup_stale_uploads(max_age=3600, directory=None):
    """Убрать .upload-* от прерванных загрузок.

    Временный файл пишется рядом с целевым, и если воркер/соединение умерли между
    началом загрузки и os.replace(), файл остался бы мусором.
    Файлы моложе часа не трогаем: их может писать другой воркер прямо сейчас.
    """
    target = directory or APK_DIR
    try:
        names = os.listdir(target)
    except OSError:
        return
    now = time.time()
    for name in names:
        if not name.startswith(".upload-"):
            continue
        path = os.path.join(target, name)
        try:
            if now - os.path.getmtime(path) > max_age:
                os.remove(path)
        except OSError:
            pass


def migrate_columns(conn):
    """Добавить недостающие колонки в базу, созданную до их появления.

    CREATE TABLE IF NOT EXISTS не трогает существующую таблицу, поэтому без
    этой миграции старый ota.sqlite3 остался бы без apk_signer/signature и
    сервер падал бы на SELECT *.

    Важно: gunicorn поднимает несколько воркеров одновременно, и каждый при
    импорте приложения запускает init_db(). Между PRAGMA и ALTER соседний
    процесс может успеть добавить ту же колонку — это не ошибка, а нормальная
    гонка: ловим ошибку duplicate column и идём дальше. Без этого сервис падал
    с «duplicate column name: image_name» и не стартовал вообще.
    """
    existing = {row[1] for row in conn.execute("PRAGMA table_info(releases)")}
    for name, ddl in (
        ("apk_signer", "ALTER TABLE releases ADD COLUMN apk_signer TEXT NOT NULL DEFAULT ''"),
        ("signature", "ALTER TABLE releases ADD COLUMN signature TEXT NOT NULL DEFAULT ''"),
        ("image_name", "ALTER TABLE releases ADD COLUMN image_name TEXT NOT NULL DEFAULT ''"),
    ):
        if name in existing:
            continue
        try:
            conn.execute(ddl)
            conn.commit()
            existing.add(name)
        except sqlite3.OperationalError as error:
            if "duplicate column" not in str(error).lower():
                raise
            # Колонку уже добавил другой воркер — просто фиксируем это.
            existing.add(name)


def init_db():
    os.makedirs(APK_DIR, exist_ok=True)
    os.makedirs(PLUGIN_DIR, exist_ok=True)
    os.makedirs(BADGE_DIR, exist_ok=True)
    os.makedirs(IMAGE_DIR, exist_ok=True)
    cleanup_stale_uploads()
    cleanup_stale_uploads(directory=BADGE_DIR)
    cleanup_stale_uploads(directory=IMAGE_DIR)
    conn = sqlite3.connect(DB_PATH, timeout=30)
    try:
        conn.executescript(SCHEMA)
        migrate_columns(conn)
        conn.commit()
    finally:
        conn.close()


def db():
    if "db" not in g:
        conn = sqlite3.connect(DB_PATH, timeout=30)
        conn.row_factory = sqlite3.Row
        conn.execute("PRAGMA journal_mode=WAL")
        conn.execute("PRAGMA busy_timeout=30000")
        g.db = conn
    return g.db


@app.teardown_appcontext
def close_db(_exception):
    conn = g.pop("db", None)
    if conn is not None:
        conn.close()


# --------------------------------------------------------------------------
# Вспомогательное
# --------------------------------------------------------------------------


def admin_required(handler):
    @wraps(handler)
    def wrapper(*args, **kwargs):
        # Сравниваем байты: hmac.compare_digest бросает TypeError на не-ASCII
        # строках, а в заголовке легко получить именно их — вышло бы 500 вместо 401.
        if not ADMIN_PASSWORD:
            return _error("admin password is not configured (set NKGRAM_OTA_PASSWORD)", 503)
        supplied = (request.headers.get("X-Admin-Password") or "").encode(
            "utf-8", "surrogateescape"
        )
        expected = ADMIN_PASSWORD.encode("utf-8", "surrogateescape")
        if not hmac.compare_digest(supplied, expected):
            return _error("unauthorized", 401)
        return handler(*args, **kwargs)

    return wrapper


def _error(message, status=400):
    return jsonify(ok=False, error=message), status


def _int_arg(raw, default, minimum, maximum):
    try:
        value = int(str(raw).strip())
    except (TypeError, ValueError):
        return default
    return max(minimum, min(maximum, value))


def apk_url(release):
    # ВАЖНО: путь должен совпадать с route ниже — /api/v1/apk/<id>/<name>.
    return "{}/api/v1/apk/{}/{}".format(PUBLIC_BASE, release["id"], release["apk_name"])


def apk_path(release):
    return os.path.join(APK_DIR, release["apk_name"])


def release_image_url(release):
    """Публичный URL постера релиза; пустая строка — картинки нет.

    Клиент показывает картинку над кнопкой загрузки. Старые версии приложения
    это поле просто не читают, поэтому добавление ничего у них не ломает.
    """
    try:
        name = (release["image_name"] or "").strip()
    except (IndexError, KeyError, TypeError):
        return ""
    if not name:
        return ""
    return "{}/api/v1/image/{}/{}".format(PUBLIC_BASE, release["id"], name)


def release_image_path(release):
    try:
        name = (release["image_name"] or "").strip()
    except (IndexError, KeyError, TypeError):
        return None
    if not name:
        return None
    return os.path.join(IMAGE_DIR, name)


def wave_start(release, wave):
    return int(release["first_wave_at"]) + int(wave) * int(release["wave_interval_min"]) * 60


def latest_release(conn):
    # Тот же релиз, который раздаётся в /api/v1/update и /api/v1/manifest:
    # сначала по version_code, а не по времени загрузки.
    return conn.execute(
        "SELECT * FROM releases ORDER BY version_code DESC, created_at DESC, id DESC LIMIT 1"
    ).fetchone()


def release_payload(release):
    return {
        "id": release["id"],
        "version_name": release["version_name"],
        "version_code": release["version_code"],
        "description": release["description"],
        "size": release["apk_size"],
        "md5": release["md5"],
        "apk_signer": release["apk_signer"],
        "signature": release["signature"],
        "sign_key_id": SIGN_KEY_ID,
        "manifest_version": MANIFEST_VERSION,
        "wave_size": release["wave_size"],
        "wave_interval_min": release["wave_interval_min"],
        "first_wave_at": release["first_wave_at"],
        "created_at": release["created_at"],
        "active": release["active"],
        "url": apk_url(release),
        "image": release_image_url(release),
    }


def count_eligible(conn, release, now):
    if release is None:
        return 0
    rows = conn.execute(
        "SELECT wave FROM release_devices WHERE release_id=?", (release["id"],)
    ).fetchall()
    return sum(1 for row in rows if now >= wave_start(release, row["wave"]))


# --------------------------------------------------------------------------
# Значки: служебное
# --------------------------------------------------------------------------


class PillowMissing(RuntimeError):
    """Pillow не установлен — без него нельзя нормализовать картинку значка."""


def badges_version(conn):
    """Версия списка значков: растёт при любом изменении.

    Клиент присылает свою версию и получает короткий ответ «не изменилось»,
    поэтому список не качается заново на каждый запуск приложения.
    """
    row = conn.execute("SELECT value FROM meta WHERE key = ?", (BADGE_VERSION_KEY,)).fetchone()
    if row is None:
        return 0
    try:
        return int(row["value"])
    except (TypeError, ValueError, IndexError):
        return 0


def bump_badges_version(conn):
    version = badges_version(conn) + 1
    conn.execute(
        "INSERT INTO meta (key, value) VALUES (?, ?) "
        "ON CONFLICT(key) DO UPDATE SET value = excluded.value",
        (BADGE_VERSION_KEY, str(version)),
    )
    return version


def normalize_username(raw):
    """username из админки -> канонический вид (нижний регистр, без @ и ссылок).

    Возвращает пустую строку, если это не похоже на username Telegram:
    привязка «примерно такого» имени к случайному человеку хуже, чем отказ.
    """
    value = (raw or "").strip().lower()
    for prefix in ("https://", "http://", "www."):
        if value.startswith(prefix):
            value = value[len(prefix):]
    for prefix in ("t.me/", "telegram.me/", "telegram.dog/"):
        if value.startswith(prefix):
            value = value[len(prefix):]
    value = value.strip("/").lstrip("@").strip()
    if not value or len(value) > MAX_USERNAME_LEN:
        return ""
    for ch in value:
        if ord(ch) > 127 or not (ch.isalnum() or ch == "_"):
            return ""
    return value


def badge_payload(badge):
    return {
        "id": badge["id"],
        "name": badge["name"],
        "description": badge["description"],
        "size": max(int(badge["width"] or 0), int(badge["height"] or 0)),
        "updated_at": badge["updated_at"],
        "url": "{}/api/v1/badge/{}/{}".format(PUBLIC_BASE, badge["id"], badge["file_name"]),
    }


def normalize_badge_image(upload):
    """Любая картинка -> квадратный PNG с прозрачностью (BADGE_ICON_SIZE px).

    Клиенту не нужно угадывать формат: формат, размер и прозрачные поля
    приводит сервер. Возвращает (png_bytes, width, height).
    """
    if upload is None or not upload.filename:
        raise ValueError("icon file is required")
    raw = upload.stream.read(MAX_BADGE_BYTES + 1)
    if not raw:
        raise ValueError("файл значка пустой")
    if len(raw) > MAX_BADGE_BYTES:
        raise ValueError("значок больше 4 МиБ")

    try:
        from PIL import Image
    except ImportError as error:  # pragma: no cover - зависит от окружения
        raise PillowMissing(str(error))

    try:
        with Image.open(io.BytesIO(raw)) as source:
            source.seek(0)  # у GIF берём первый кадр
            image = source.convert("RGBA")
    except Exception:
        raise ValueError("не удалось прочитать изображение")

    # Убираем прозрачные поля: значок должен занимать весь квадрат.
    bbox = image.getbbox()
    if bbox:
        image = image.crop(bbox)
    if image.width <= 0 or image.height <= 0:
        raise ValueError("пустое изображение")

    size = BADGE_ICON_SIZE
    scale = min(float(size) / image.width, float(size) / image.height)
    target = (max(1, int(round(image.width * scale))), max(1, int(round(image.height * scale))))
    if target != (image.width, image.height):
        image = image.resize(target, Image.LANCZOS)

    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    canvas.paste(image, ((size - target[0]) // 2, (size - target[1]) // 2), image)
    out = io.BytesIO()
    canvas.save(out, "PNG", optimize=True)
    return out.getvalue(), size, size


def badge_file_path(badge):
    return os.path.join(BADGE_DIR, badge["file_name"])


def normalize_release_image(upload):
    """Постер релиза -> JPEG/PNG не шире IMAGE_MAX_WIDTH.

    Клиент рисует его над кнопкой загрузки, поэтому важен не исходный формат,
    а предсказуемый размер: картинку качают по мобильной сети.
    Возвращает (bytes, ext, mime, width, height).
    """
    if upload is None or not upload.filename:
        raise ValueError("image file is required")
    raw = upload.stream.read(MAX_RELEASE_IMAGE_BYTES + 1)
    if not raw:
        raise ValueError("файл картинки пустой")
    if len(raw) > MAX_RELEASE_IMAGE_BYTES:
        raise ValueError("картинка больше 8 МиБ")

    try:
        from PIL import Image
    except ImportError as error:  # pragma: no cover - зависит от окружения
        raise PillowMissing(str(error))

    try:
        with Image.open(io.BytesIO(raw)) as source:
            source.seek(0)  # у GIF берём первый кадр
            has_alpha = source.mode in ("RGBA", "LA") or (
                source.mode == "P" and "transparency" in source.info
            )
            image = source.convert("RGBA" if has_alpha else "RGB")
    except Exception:
        raise ValueError("не удалось прочитать картинку")

    if image.width <= 0 or image.height <= 0:
        raise ValueError("пустая картинка")

    if image.width > IMAGE_MAX_WIDTH:
        height = max(1, int(round(image.height * IMAGE_MAX_WIDTH / float(image.width))))
        image = image.resize((IMAGE_MAX_WIDTH, height), Image.LANCZOS)

    out = io.BytesIO()
    if has_alpha:
        image.save(out, "PNG", optimize=True)
        return out.getvalue(), "png", "image/png", image.width, image.height
    image.save(out, "JPEG", quality=88, optimize=True, progressive=True)
    return out.getvalue(), "jpg", "image/jpeg", image.width, image.height


def store_release_image(data, ext, seed):
    """Кладёт байты постера в images/ и возвращает имя файла.

    Имя уникально для каждой загрузки: новая картинка — новый URL, поэтому
    клиенты могут кешировать её «навсегда» и не увидят старую версию.
    """
    file_name = "release-{}-{}.{}".format(seed, uuid.uuid4().hex[:10], ext)
    tmp_path = os.path.join(IMAGE_DIR, ".upload-{}".format(uuid.uuid4().hex))
    final_path = os.path.join(IMAGE_DIR, file_name)
    try:
        with open(tmp_path, "wb") as out:
            out.write(data)
        # nginx (www-data) тоже может отдавать файлы — пусть читает.
        try:
            os.chmod(tmp_path, 0o644)
        except OSError:
            pass
        os.replace(tmp_path, final_path)
    except Exception:
        _safe_remove(tmp_path)
        raise
    return file_name


# --------------------------------------------------------------------------
# Публичный API
# --------------------------------------------------------------------------


@app.route("/api/v1/ping")
def api_ping():
    return jsonify(
        ok=True,
        service="nkgram-ota",
        time=int(time.time()),
        sign_key_id=SIGN_KEY_ID,
        manifest_version=MANIFEST_VERSION,
    )


@app.route("/api/v1/update")
def api_update():
    """
    Главный эндпоинт приложения.

    Устройство присылает свой анонимный id и установленный versionCode.
    Сервер:
      * записывает устройство (для статистики волн);
      * находит активный релиз новее установленного;
      * при первом обращении закрепляет устройство за волной
        (10 человек на волну, порядок — по времени первого обращения);
      * сообщает, наступило ли время этой волны.
    """
    device = (request.args.get("device") or "").strip()[:64]
    if len(device) < 8:
        return _error("bad device id", 400)
    vc = _int_arg(request.args.get("vc"), 0, 0, 2_000_000_000)
    now = int(time.time())

    conn = db()
    conn.execute(
        "INSERT INTO devices (device_id, version_code, first_seen, last_seen, user_agent) "
        "VALUES (?, ?, ?, ?, ?) "
        "ON CONFLICT(device_id) DO UPDATE SET "
        "  version_code = excluded.version_code, "
        "  last_seen = excluded.last_seen",
        (device, vc, now, now, (request.headers.get("User-Agent") or "")[:200]),
    )
    conn.commit()

    release = conn.execute(
        "SELECT * FROM releases WHERE active = 1 AND version_code > ? "
        "ORDER BY version_code DESC LIMIT 1",
        (vc,),
    ).fetchone()
    if release is None:
        response = jsonify(ok=True, update=False)
        response.headers["Cache-Control"] = "no-store"
        return response

    row = conn.execute(
        "SELECT wave FROM release_devices WHERE release_id = ? AND device_id = ?",
        (release["id"], device),
    ).fetchone()
    if row is None:
        assigned = conn.execute(
            "SELECT COUNT(*) AS c FROM release_devices WHERE release_id = ?",
            (release["id"],),
        ).fetchone()["c"]
        wave = assigned // max(1, int(release["wave_size"]))
        conn.execute(
            "INSERT OR IGNORE INTO release_devices (release_id, device_id, wave, assigned_at) "
            "VALUES (?, ?, ?, ?)",
            (release["id"], device, wave, now),
        )
        conn.commit()
    else:
        wave = int(row["wave"])

    total = conn.execute(
        "SELECT COUNT(*) AS c FROM release_devices WHERE release_id = ?",
        (release["id"],),
    ).fetchone()["c"]

    start = wave_start(release, wave)
    eligible = bool(now >= start and vc < int(release["version_code"]))

    payload = {
        "ok": True,
        "update": True,
        "eligible": eligible,
        "version_name": release["version_name"],
        "version_code": release["version_code"],
        "description": release["description"],
        "url": apk_url(release),
        "image": release_image_url(release),
        "size": release["apk_size"],
        "md5": release["md5"],
        "apk_signer": release["apk_signer"],
        "signature": release["signature"],
        "sign_key_id": SIGN_KEY_ID,
        "wave": wave,
        "wave_at": start,
        "wave_size": release["wave_size"],
        "devices": total,
    }
    response = jsonify(payload)
    response.headers["Cache-Control"] = "no-store"
    return response


@app.route("/api/v1/manifest")
def api_manifest():
    """Актуальный релиз без волн и без привязки к устройству.

    Нужен, чтобы приложение могло сверить свою версию и подпись с сервером
    и честно сказать «обновление не требуется», не дожидаясь своей волны.
    """
    conn = db()
    release = conn.execute(
        "SELECT * FROM releases WHERE active = 1 ORDER BY version_code DESC LIMIT 1"
    ).fetchone()
    if release is None:
        response = jsonify(ok=True, update=False, sign_key_id=SIGN_KEY_ID)
        response.headers["Cache-Control"] = "no-store"
        return response
    payload = release_payload(release)
    payload.update(ok=True, update=True)
    payload.pop("wave_size", None)
    payload.pop("wave_interval_min", None)
    payload.pop("first_wave_at", None)
    response = jsonify(payload)
    response.headers["Cache-Control"] = "no-store"
    return response


@app.route("/api/v1/apk/<int:release_id>/<path:name>")
def api_apk(release_id, name):
    conn = db()
    release = conn.execute(
        "SELECT * FROM releases WHERE id = ?", (release_id,)
    ).fetchone()
    if release is None or release["apk_name"] != name:
        return _error("not found", 404)
    path = apk_path(release)
    if not os.path.isfile(path):
        return _error("apk missing", 404)

    if USE_XACCEL:
        # nginx отдаст файл сам: location /ota-files/ { internal; alias .../apks/; }
        response = app.response_class(status=200)
        response.headers["X-Accel-Redirect"] = "/ota-files/" + release["apk_name"]
        response.headers["Content-Type"] = "application/vnd.android.package-archive"
        response.headers["Content-Disposition"] = 'attachment; filename="{}"'.format(
            release["apk_name"]
        )
        return response

    return send_file(
        path,
        mimetype="application/vnd.android.package-archive",
        as_attachment=True,
        download_name=release["apk_name"],
        conditional=True,
    )


@app.route("/api/v1/image/<int:release_id>/<path:name>")
def api_release_image(release_id, name):
    """Постер релиза (картинка в окне обновления).

    Путь в ответе /api/v1/update совпадает с этим route. Имя файла уникально
    на каждую загрузку, поэтому кэш можно держать «вечным».
    """
    conn = db()
    release = conn.execute("SELECT * FROM releases WHERE id = ?", (release_id,)).fetchone()
    if release is None or not release["image_name"] or release["image_name"] != name:
        return _error("not found", 404)
    path = os.path.join(IMAGE_DIR, release["image_name"])
    if not os.path.isfile(path):
        return _error("image missing", 404)
    response = send_file(path, conditional=True)
    response.headers["Cache-Control"] = "public, max-age=31536000, immutable"
    return response


# --------------------------------------------------------------------------
# Значки: публичный API
# --------------------------------------------------------------------------


@app.route("/api/v1/badges")
def api_badges():
    """Список значков и привязок username -> значок.

    ?v=<версия> — клиент уже имеет такую версию, полный список не нужен.
    Старые версии приложения этот адрес не знают и работают как раньше.
    """
    conn = db()
    version = badges_version(conn)
    payload = {"ok": True, "version": version}
    wanted = request.args.get("v")
    if wanted is not None:
        try:
            if int(wanted) == version:
                payload["unchanged"] = True
                response = jsonify(payload)
                response.headers["Cache-Control"] = "no-store"
                return response
        except (TypeError, ValueError):
            pass

    badges = conn.execute("SELECT * FROM badges WHERE active = 1 ORDER BY id").fetchall()
    users = {}
    for row in conn.execute("SELECT username, badge_id FROM badge_assignments").fetchall():
        users[row["username"]] = row["badge_id"]
    payload["badges"] = [badge_payload(badge) for badge in badges]
    payload["users"] = users
    response = jsonify(payload)
    response.headers["Cache-Control"] = "no-store"
    return response


@app.route("/api/v1/badge/<int:badge_id>/<path:name>")
def api_badge_image(badge_id, name):
    conn = db()
    badge = conn.execute("SELECT * FROM badges WHERE id = ?", (badge_id,)).fetchone()
    if badge is None or badge["file_name"] != name:
        return _error("not found", 404)
    path = badge_file_path(badge)
    if not os.path.isfile(path):
        return _error("badge missing", 404)
    # Имя файла содержит случайный суффикс и не меняется — кэш можно держать долго.
    response = send_file(path, mimetype="image/png", conditional=True, max_age=604800)
    response.headers["Cache-Control"] = "public, max-age=604800"
    return response


# --------------------------------------------------------------------------
# Отчёты о вылетах: публичный API
# --------------------------------------------------------------------------
# Новые сборки пишут отчёт в обработчике падения и досылают его при
# следующем запуске. Формат тела — JSON из NkgramCrashReporter. Поля кроме
# device необязательны: старый клиент их не пришлёт, новый пришлёт всё.


def crash_payload(row):
    """Отчёт для админки. Стек отдаём целиком: без него причина бесполезна."""
    return {
        "id": row["id"],
        "device": row["device_id"],
        "username": row["username"],
        "user_id": row["user_id"],
        "reason": row["reason"],
        "stack": row["stack"],
        "thread": row["thread_name"],
        "version_name": row["version_name"],
        "version_code": row["version_code"],
        "brand": row["brand"],
        "model": row["model"],
        "sdk": row["sdk"],
        "client_time": row["client_time"],
        "created_at": row["created_at"],
        "comment": row["comment"],
        "comment_at": row["comment_at"],
        "comment_seen": bool(row["comment_seen"]),
    }


@app.route("/api/v1/crash", methods=["POST"])
def api_crash():
    """Приём отчёта о вылете. Пароль не нужен: это делает само приложение.

    Защита от мусора: минимум 8 символов device, обязательно reason или
    stack, не больше CRASH_RATE_LIMIT отчётов с устройства в час и
    MAX_CRASHES_KEPT строк в таблице (старые вытесняются).
    """
    body = request.get_json(silent=True) or {}
    device = str(body.get("device") or "").strip()[:64]
    if len(device) < 8:
        return _error("bad device id", 400)

    reason = str(body.get("reason") or "").strip()[:MAX_CRASH_REASON]
    stack = str(body.get("stack") or "")[:MAX_CRASH_STACK]
    if not reason and not stack:
        return _error("empty crash report")

    now = int(time.time())
    conn = db()
    recent = conn.execute(
        "SELECT COUNT(*) AS c FROM crashes WHERE device_id = ? AND created_at > ?",
        (device, now - 3600),
    ).fetchone()["c"]
    if recent >= CRASH_RATE_LIMIT:
        # Не ошибка: клиент не должен считать отчёт «недоставленным» и ретраить.
        return jsonify(ok=True, id=0, throttled=True)

    username = normalize_username(body.get("username"))
    cursor = conn.execute(
        "INSERT INTO crashes ("
        "  device_id, username, user_id, reason, stack, thread_name,"
        "  version_name, version_code, brand, model, sdk, client_time, created_at"
        ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        (
            device,
            username,
            _int_arg(body.get("user_id"), 0, 0, 9_000_000_000_000),
            reason,
            stack,
            str(body.get("thread") or "")[:120],
            str(body.get("version_name") or "")[:40],
            _int_arg(body.get("version_code"), 0, 0, 2_000_000_000),
            str(body.get("brand") or "")[:40],
            str(body.get("model") or "")[:60],
            _int_arg(body.get("sdk"), 0, 0, 100),
            _int_arg(body.get("time"), 0, 0, 2_000_000_000),
            now,
        ),
    )
    # Держим таблицу компактной: всё, что старше MAX_CRASHES_KEPT, удаляем.
    conn.execute(
        "DELETE FROM crashes WHERE id <= (SELECT MAX(id) FROM crashes) - ?",
        (MAX_CRASHES_KEPT,),
    )
    conn.commit()
    return jsonify(ok=True, id=cursor.lastrowid)


@app.route("/api/v1/crash/comment")
def api_crash_comment():
    """Комментарий админа к вылету этого устройства, если он ещё не прочитан."""
    device = (request.args.get("device") or "").strip()[:64]
    if len(device) < 8:
        return _error("bad device id", 400)
    row = db().execute(
        "SELECT id, comment, comment_at FROM crashes "
        "WHERE device_id = ? AND comment <> '' AND comment_seen = 0 "
        "ORDER BY comment_at DESC, id DESC LIMIT 1",
        (device,),
    ).fetchone()
    if row is None:
        response = jsonify(ok=True, id=0, comment="")
        response.headers["Cache-Control"] = "no-store"
        return response
    response = jsonify(
        ok=True,
        id=row["id"],
        comment=row["comment"],
        comment_at=row["comment_at"],
    )
    response.headers["Cache-Control"] = "no-store"
    return response


@app.route("/api/v1/crash/seen", methods=["POST"])
def api_crash_seen():
    """Отметка «комментарий прочитан»: нажата кнопка «Понятно».

    device обязателен: без него любой мог бы погасить чужой комментарий,
    зная только номер отчёта.
    """
    body = request.get_json(silent=True) or request.form or {}
    device = str(body.get("device") or "").strip()[:64]
    crash_id = _int_arg(body.get("id"), 0, 0, 2_000_000_000)
    if len(device) < 8 or crash_id <= 0:
        return _error("bad request")
    conn = db()
    conn.execute(
        "UPDATE crashes SET comment_seen = 1 WHERE id = ? AND device_id = ?",
        (crash_id, device),
    )
    conn.commit()
    return jsonify(ok=True)



# --------------------------------------------------------------------------
# Админ-API
# --------------------------------------------------------------------------


@app.route("/api/admin/release", methods=["POST"])
@admin_required
def admin_create_release():
    version_name = (request.form.get("version_name") or "").strip()[:64]
    version_code = _int_arg(request.form.get("version_code"), 0, 0, 2_000_000_000)
    description = (request.form.get("description") or "").strip()[:MAX_DESCRIPTION]
    try:
        apk_signer = normalize_signer(request.form.get("apk_signer"))
    except ValueError as error:
        return _error(str(error))
    wave_size = _int_arg(request.form.get("wave_size"), 10, 1, 500)
    wave_interval = _int_arg(request.form.get("wave_interval_min"), 60, 1, 10080)
    delay = _int_arg(request.form.get("first_wave_delay_min"), 0, 0, 43200)

    if not version_name:
        return _error("version_name is required")
    if version_code <= 0:
        return _error("version_code is required")

    upload = request.files.get("apk")
    if upload is None or not upload.filename:
        return _error("apk file is required")

    stamp = int(time.time())
    apk_name = "nkgram-{}-{}-{}.apk".format(version_code, stamp, uuid.uuid4().hex[:8])
    tmp_path = os.path.join(APK_DIR, ".upload-{}".format(uuid.uuid4().hex))
    digest = hashlib.md5()
    size = 0

    try:
        with open(tmp_path, "wb") as out:
            while True:
                chunk = upload.stream.read(1024 * 1024)
                if not chunk:
                    break
                size += len(chunk)
                if size > MAX_APK_BYTES:
                    raise ValueError("APK is too large")
                digest.update(chunk)
                out.write(chunk)
        if size < 1024:
            raise ValueError("APK looks empty")

        with open(tmp_path, "rb") as check:
            magic = check.read(2)
        if magic != b"PK":
            raise ValueError("this is not an APK (no ZIP header)")

        os.replace(tmp_path, os.path.join(APK_DIR, apk_name))
        # nginx (www-data) отдаёт файл через X-Accel-Redirect — ему нужно чтение.
        try:
            os.chmod(os.path.join(APK_DIR, apk_name), 0o644)
        except OSError:
            pass
    except ValueError as error:
        _safe_remove(tmp_path)
        return _error(str(error))
    except Exception:
        _safe_remove(tmp_path)
        raise

    final_path = os.path.join(APK_DIR, apk_name)
    now = int(time.time())
    md5_hex = digest.hexdigest()

    # Постер релиза — необязателен: старые админ-скрипты его не присылают,
    # и релиз должен загружаться ровно как раньше (старые клиенты поле игнорируют).
    image_name = ""
    image_upload = (
        request.files.get("image")
        or request.files.get("poster")
        or request.files.get("file")
    )
    if image_upload is not None and image_upload.filename:
        try:
            image_data, image_ext, _image_mime, _image_w, _image_h = normalize_release_image(image_upload)
        except PillowMissing:
            _safe_remove(final_path)
            return _error("на сервере не установлен Pillow: pip install pillow", 503)
        except ValueError as error:
            _safe_remove(final_path)
            return _error(str(error))
        try:
            image_name = store_release_image(image_data, image_ext, version_code)
        except Exception:
            _safe_remove(final_path)
            raise
    # Подпись считается на сервере: клиент доверяет только ей, а не полям,
    # которые прислала админ-панель.
    signature = release_signature(version_code, version_name, size, md5_hex, apk_signer)
    conn = None
    try:
        conn = db()
        conn.execute("UPDATE releases SET active = 0 WHERE version_code = ?", (version_code,))
        cursor = conn.execute(
            "INSERT INTO releases (version_name, version_code, description, image_name, apk_name, "
            "apk_size, md5, apk_signer, signature, wave_size, wave_interval_min, first_wave_at, "
            "created_at, active) "
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1)",
            (
                version_name,
                version_code,
                description,
                image_name,
                apk_name,
                size,
                md5_hex,
                apk_signer,
                signature,
                wave_size,
                wave_interval,
                now + delay * 60,
                now,
            ),
        )
        conn.commit()
        release_id = cursor.lastrowid
    except Exception:
        # APK уже лежит в apks/: если релиз не записался в базу, файл там лишний.
        if conn is not None:
            try:
                conn.rollback()
            except Exception:
                pass
        _safe_remove(final_path)
        if image_name:
            _safe_remove(os.path.join(IMAGE_DIR, image_name))
        raise

    return jsonify(
        ok=True,
        id=release_id,
        apk_name=apk_name,
        size=size,
        md5=md5_hex,
        apk_signer=apk_signer,
        signature=signature,
        sign_key_id=SIGN_KEY_ID,
        url="{}/api/v1/apk/{}/{}".format(PUBLIC_BASE, release_id, apk_name),
        image=("{}/api/v1/image/{}/{}".format(PUBLIC_BASE, release_id, image_name) if image_name else ""),
        image_name=image_name,
    )


@app.route("/api/admin/status")
@admin_required
def admin_status():
    conn = db()
    release = latest_release(conn)
    now = int(time.time())
    devices = conn.execute("SELECT COUNT(*) AS c FROM devices").fetchone()["c"]
    eligible = count_eligible(conn, release, now)
    assigned = 0
    if release is not None:
        assigned = conn.execute(
            "SELECT COUNT(*) AS c FROM release_devices WHERE release_id = ?",
            (release["id"],),
        ).fetchone()["c"]
    payload = {
        "ok": True,
        "release": release_payload(release) if release is not None else None,
        "devices": devices,
        "assigned": assigned,
        "eligible": eligible,
        "now": now,
    }
    return jsonify(payload)


@app.route("/api/admin/releases")
@admin_required
def admin_releases():
    conn = db()
    rows = conn.execute("SELECT * FROM releases ORDER BY created_at DESC, id DESC").fetchall()
    return jsonify(ok=True, releases=[release_payload(row) for row in rows])


@app.route("/api/admin/release/<int:release_id>/active", methods=["POST"])
@admin_required
def admin_set_active(release_id):
    body = request.get_json(silent=True) or request.form or {}
    raw = body.get("active", True)
    if isinstance(raw, str):
        active = raw.strip().lower() in ("1", "true", "yes", "on")
    else:
        active = bool(raw)

    conn = db()
    release = conn.execute("SELECT * FROM releases WHERE id = ?", (release_id,)).fetchone()
    if release is None:
        return _error("release not found", 404)
    conn.execute("UPDATE releases SET active = ? WHERE id = ?", (1 if active else 0, release_id))
    conn.commit()
    return jsonify(ok=True, id=release_id, active=1 if active else 0)


@app.route("/api/admin/release/<int:release_id>/delete", methods=["POST"])
@admin_required
def admin_delete_release(release_id):
    conn = db()
    release = conn.execute("SELECT * FROM releases WHERE id = ?", (release_id,)).fetchone()
    if release is None:
        return _error("release not found", 404)
    conn.execute("DELETE FROM release_devices WHERE release_id = ?", (release_id,))
    conn.execute("DELETE FROM releases WHERE id = ?", (release_id,))
    conn.commit()
    _safe_remove(apk_path(release))
    image_path = release_image_path(release)
    if image_path:
        _safe_remove(image_path)
    return jsonify(ok=True, id=release_id)


@app.route("/api/admin/release/<int:release_id>/image", methods=["POST"])
@admin_required
def admin_set_release_image(release_id):
    """Прикрепить или заменить картинку уже загруженного релиза.

    Админка загружает файл в поле ``image`` (или ``poster``/``file``) —
    клиент увидит постер над кнопкой загрузки.
    """
    conn = db()
    release = conn.execute("SELECT * FROM releases WHERE id = ?", (release_id,)).fetchone()
    if release is None:
        return _error("release not found", 404)

    upload = (
        request.files.get("image")
        or request.files.get("poster")
        or request.files.get("file")
    )
    try:
        data, ext, _mime, width, height = normalize_release_image(upload)
    except PillowMissing:
        return _error("на сервере не установлен Pillow: pip install pillow", 503)
    except ValueError as error:
        return _error(str(error))

    file_name = store_release_image(data, ext, release_id)
    old_name = (release["image_name"] or "").strip()
    conn.execute("UPDATE releases SET image_name = ? WHERE id = ?", (file_name, release_id))
    conn.commit()
    # Старый файл больше не нужен: URL стал другим, клиенты перекачают картинку.
    if old_name and old_name != file_name:
        _safe_remove(os.path.join(IMAGE_DIR, old_name))

    return jsonify(
        ok=True,
        id=release_id,
        image_name=file_name,
        image="{}/api/v1/image/{}/{}".format(PUBLIC_BASE, release_id, file_name),
        width=width,
        height=height,
        size=len(data),
    )


@app.route("/api/admin/release/<int:release_id>/image/delete", methods=["POST"])
@admin_required
def admin_delete_release_image(release_id):
    """Убрать картинку у релиза (окно обновления останется без постера)."""
    conn = db()
    release = conn.execute("SELECT * FROM releases WHERE id = ?", (release_id,)).fetchone()
    if release is None:
        return _error("release not found", 404)
    old_name = (release["image_name"] or "").strip()
    conn.execute("UPDATE releases SET image_name = '' WHERE id = ?", (release_id,))
    conn.commit()
    if old_name:
        _safe_remove(os.path.join(IMAGE_DIR, old_name))
    return jsonify(ok=True, id=release_id)


@app.route("/api/admin/badge/<int:badge_id>/delete", methods=["POST"])
@admin_required
def admin_delete_badge(badge_id):
    conn = db()
    badge = conn.execute("SELECT * FROM badges WHERE id = ?", (badge_id,)).fetchone()
    if badge is None:
        return _error("badge not found", 404)
    conn.execute("DELETE FROM badge_assignments WHERE badge_id = ?", (badge_id,))
    conn.execute("DELETE FROM badges WHERE id = ?", (badge_id,))
    bump_badges_version(conn)
    conn.commit()
    _safe_remove(badge_file_path(badge))
    return jsonify(ok=True, id=badge_id, version=badges_version(conn))


@app.route("/api/admin/badges")
@admin_required
def admin_badges():
    conn = db()
    badges = conn.execute("SELECT * FROM badges ORDER BY id").fetchall()
    assignments = conn.execute(
        "SELECT a.username, a.badge_id, a.assigned_at, b.name AS badge_name "
        "FROM badge_assignments a LEFT JOIN badges b ON b.id = a.badge_id "
        "ORDER BY a.assigned_at DESC, a.username"
    ).fetchall()
    return jsonify(
        ok=True,
        version=badges_version(conn),
        icon_size=BADGE_ICON_SIZE,
        badges=[badge_payload(badge) for badge in badges],
        assignments=[
            {
                "username": row["username"],
                "badge_id": row["badge_id"],
                "badge_name": row["badge_name"] or "",
                "assigned_at": row["assigned_at"],
            }
            for row in assignments
        ],
    )


@app.route("/api/admin/badges", methods=["POST"])
@admin_required
def admin_create_badge():
    """Загрузка нового значка: имя, описание и картинка в любом формате."""
    name = (request.form.get("name") or "").strip()[:MAX_BADGE_NAME]
    description = (request.form.get("description") or "").strip()[:MAX_BADGE_DESCRIPTION]
    upload = (
        request.files.get("icon")
        or request.files.get("file")
        or request.files.get("image")
    )
    if not name:
        return _error("name is required")
    if upload is None or not upload.filename:
        return _error("icon file is required")

    try:
        data, width, height = normalize_badge_image(upload)
    except PillowMissing:
        return _error("на сервере не установлен Pillow: pip install pillow", 503)
    except ValueError as error:
        return _error(str(error))

    file_name = "badge-{}-{}.png".format(int(time.time()), uuid.uuid4().hex[:8])
    tmp_path = os.path.join(BADGE_DIR, ".upload-{}".format(uuid.uuid4().hex))
    final_path = os.path.join(BADGE_DIR, file_name)
    try:
        with open(tmp_path, "wb") as out:
            out.write(data)
        # nginx (www-data) тоже может отдавать файлы — пусть читает.
        try:
            os.chmod(tmp_path, 0o644)
        except OSError:
            pass
        os.replace(tmp_path, final_path)
    except Exception:
        _safe_remove(tmp_path)
        raise

    now = int(time.time())
    conn = db()
    try:
        cursor = conn.execute(
            "INSERT INTO badges (name, description, file_name, width, height, size_bytes, "
            "created_at, updated_at, active) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1)",
            (name, description, file_name, width, height, len(data), now, now),
        )
        bump_badges_version(conn)
        conn.commit()
        badge_id = cursor.lastrowid
    except Exception:
        try:
            conn.rollback()
        except Exception:
            pass
        _safe_remove(final_path)
        raise

    badge = conn.execute("SELECT * FROM badges WHERE id = ?", (badge_id,)).fetchone()
    return jsonify(ok=True, id=badge_id, badge=badge_payload(badge),
                   version=badges_version(conn))


@app.route("/api/admin/badges/assign", methods=["POST"])
@admin_required
def admin_assign_badge():
    """Выдать значок по username. badge_id = 0 — снять значок."""
    body = request.get_json(silent=True) or request.form or {}
    username = normalize_username(body.get("username"))
    if not username:
        return _error("username is required: a-z, 0-9, _ (до 32 символов)")
    badge_id = _int_arg(body.get("badge_id"), 0, 0, 2 ** 31 - 1)

    conn = db()
    if badge_id <= 0:
        conn.execute("DELETE FROM badge_assignments WHERE username = ?", (username,))
    else:
        badge = conn.execute(
            "SELECT * FROM badges WHERE id = ? AND active = 1", (badge_id,)
        ).fetchone()
        if badge is None:
            return _error("badge not found", 404)
        conn.execute(
            "INSERT INTO badge_assignments (username, badge_id, assigned_at) VALUES (?, ?, ?) "
            "ON CONFLICT(username) DO UPDATE SET badge_id = excluded.badge_id, "
            "assigned_at = excluded.assigned_at",
            (username, badge_id, int(time.time())),
        )
    bump_badges_version(conn)
    conn.commit()
    return jsonify(ok=True, username=username, badge_id=badge_id,
                   version=badges_version(conn))


@app.route("/api/admin/badges/unassign", methods=["POST"])
@admin_required
def admin_unassign_badge():
    body = request.get_json(silent=True) or request.form or {}
    username = normalize_username(body.get("username"))
    if not username:
        return _error("username is required")
    conn = db()
    conn.execute("DELETE FROM badge_assignments WHERE username = ?", (username,))
    bump_badges_version(conn)
    conn.commit()
    return jsonify(ok=True, username=username, version=badges_version(conn))


# --------------------------------------------------------------------------
# Логи вылетов (админ-API)
# --------------------------------------------------------------------------


@app.route("/api/admin/crashes")
@admin_required
def admin_crashes():
    """Последние отчёты о вылетах: по строке на вылет для списка в админке."""
    limit = _int_arg(request.args.get("limit"), 100, 1, 500)
    conn = db()
    rows = conn.execute(
        "SELECT * FROM crashes ORDER BY id DESC LIMIT ?", (limit,)
    ).fetchall()
    total = conn.execute("SELECT COUNT(*) AS c FROM crashes").fetchone()["c"]
    return jsonify(ok=True, total=total, crashes=[crash_payload(row) for row in rows])


@app.route("/api/admin/crash/comment", methods=["POST"])
@admin_required
def admin_crash_comment():
    """Комментарий к вылету. Пустая строка — убрать комментарий.

    При новом комментарии comment_seen сбрасывается в 0: человек увидит
    текст при следующем запуске, даже если предыдущий уже прочитал.
    """
    body = request.get_json(silent=True) or request.form or {}
    crash_id = _int_arg(body.get("id"), 0, 0, 2_000_000_000)
    comment = str(body.get("comment") or "").strip()[:MAX_CRASH_COMMENT]
    if crash_id <= 0:
        return _error("id is required")
    conn = db()
    row = conn.execute("SELECT id FROM crashes WHERE id = ?", (crash_id,)).fetchone()
    if row is None:
        return _error("crash not found", 404)
    conn.execute(
        "UPDATE crashes SET comment = ?, comment_at = ?, comment_seen = 0 WHERE id = ?",
        (comment, int(time.time()) if comment else 0, crash_id),
    )
    conn.commit()
    return jsonify(ok=True, id=crash_id, comment=comment)


@app.route("/api/admin/crash/<int:crash_id>/delete", methods=["POST"])
@admin_required
def admin_delete_crash(crash_id):
    conn = db()
    conn.execute("DELETE FROM crashes WHERE id = ?", (crash_id,))
    conn.commit()
    return jsonify(ok=True, id=crash_id)


@app.route("/api/admin/crashes/clear", methods=["POST"])
@admin_required
def admin_clear_crashes():
    conn = db()
    conn.execute("DELETE FROM crashes")
    conn.commit()
    return jsonify(ok=True)


# --------------------------------------------------------------------------
# Служебное
# --------------------------------------------------------------------------


def _safe_remove(path):
    try:
        os.remove(path)
    except OSError:
        pass


@app.errorhandler(404)
def handle_404(_error_value):
    if request.path.startswith("/api/"):
        return _error("not found", 404)
    return "NKgram OTA", 404


@app.errorhandler(413)
def handle_413(_error_value):
    return _error("file is too large", 413)


@app.errorhandler(500)
def handle_500(_error_value):
    if request.path.startswith("/api/"):
        return _error("internal error", 500)
    return "NKgram OTA", 500


@app.route("/")
def index():
    # Ничего лишнего: старые страницы на сервере больше не нужны.
    return "NKgram OTA", 200


# ============================ NKgram streak (flame) ============================

NK_STREAK_ACTIVE_TTL = 7 * 24 * 3600


def _nk_day_utc(offset_days=0):
    return time.strftime("%Y-%m-%d", time.gmtime(time.time() + offset_days * 86400))


def _nk_device_token(device_id):
    return hashlib.sha256(("nkgram-streak:" + device_id).encode("utf-8")).hexdigest()[:32]


def _nk_auth(conn):
    device = (request.headers.get("X-NK-Device") or "").strip()[:64]
    token = (request.headers.get("X-NK-Token") or "").strip()
    if len(device) < 4 or not token:
        return None
    row = conn.execute("SELECT token FROM nk_devices WHERE device_id = ?", (device,)).fetchone()
    if row is None or row["token"] != token:
        return None
    return device


def _nk_touch_user(conn, user_id, opted_out):
    now = int(time.time())
    conn.execute(
        "INSERT INTO nk_users (user_id, last_seen, opted_out) VALUES (?, ?, ?) "
        "ON CONFLICT(user_id) DO UPDATE SET last_seen = excluded.last_seen, opted_out = excluded.opted_out",
        (user_id, now, 1 if opted_out else 0),
    )


def _nk_touch_user_keep_optout(conn, user_id):
    now = int(time.time())
    conn.execute(
        "INSERT INTO nk_users (user_id, last_seen, opted_out) VALUES (?, ?, 0) "
        "ON CONFLICT(user_id) DO UPDATE SET last_seen = excluded.last_seen",
        (user_id, now),
    )


def _nk_status(conn, user_id, friend_id, today=None, yesterday=None):
    now = int(time.time())
    if today is None:
        today = _nk_day_utc()
    if yesterday is None:
        yesterday = _nk_day_utc(-1)
    frow = conn.execute("SELECT last_seen, opted_out FROM nk_users WHERE user_id = ?", (friend_id,)).fetchone()
    has_nkgram = bool(frow) and not int(frow["opted_out"]) and (now - int(frow["last_seen"]) <= NK_STREAK_ACTIVE_TTL)
    a, b = (user_id, friend_id) if user_id < friend_id else (friend_id, user_id)
    srow = conn.execute("SELECT count, last_day FROM nk_streaks WHERE a = ? AND b = ?", (a, b)).fetchone()
    count = 0
    extended = False
    if srow is not None:
        last_day = srow["last_day"]
        if last_day == today:
            count = int(srow["count"])
            extended = True
        elif last_day == yesterday:
            count = int(srow["count"])
    if not has_nkgram:
        extended = False
    return {"nkgram": bool(has_nkgram), "count": count, "extended_today": bool(extended)}


def _nk_recompute(conn, user_id, friend_id, today, yesterday):
    a, b = (user_id, friend_id) if user_id < friend_id else (friend_id, user_id)
    both = conn.execute(
        "SELECT COUNT(*) AS c FROM nk_streak_activity WHERE day = ? AND "
        "((user_id = ? AND friend_id = ?) OR (user_id = ? AND friend_id = ?))",
        (today, a, b, b, a),
    ).fetchone()["c"]
    if int(both) < 2:
        return
    srow = conn.execute("SELECT count, last_day FROM nk_streaks WHERE a = ? AND b = ?", (a, b)).fetchone()
    if srow is None:
        conn.execute("INSERT INTO nk_streaks (a, b, count, last_day) VALUES (?, ?, 1, ?)", (a, b, today))
    elif srow["last_day"] != today:
        new_count = int(srow["count"]) + 1 if srow["last_day"] == yesterday else 1
        conn.execute("UPDATE nk_streaks SET count = ?, last_day = ? WHERE a = ? AND b = ?", (new_count, today, a, b))


@app.route("/api/v1/device", methods=["POST"])
def api_device():
    body = request.get_json(silent=True) or {}
    device = str(body.get("device") or "").strip()[:64]
    if len(device) < 4:
        return _error("bad device id", 400)
    token = _nk_device_token(device)
    conn = db()
    conn.execute(
        "INSERT INTO nk_devices (device_id, token, created_at) VALUES (?, ?, ?) "
        "ON CONFLICT(device_id) DO UPDATE SET token = excluded.token",
        (device, token, int(time.time())),
    )
    conn.commit()
    return jsonify(ok=True, token=token)


@app.route("/api/v1/streak/sync", methods=["POST"])
def api_streak_sync():
    body = request.get_json(silent=True) or {}
    conn = db()
    if _nk_auth(conn) is None:
        return _error("unauthorized", 401)
    user_id = _int_arg(body.get("user_id"), 0, 0, 9_000_000_000_000)
    if user_id <= 0:
        return _error("bad user id", 400)
    _nk_touch_user(conn, user_id, bool(body.get("opt_out")))
    today = _nk_day_utc()
    yesterday = _nk_day_utc(-1)
    statuses = {}
    friend_ids = body.get("friend_ids") or []
    if isinstance(friend_ids, list):
        for raw in friend_ids[:300]:
            fid = _int_arg(raw, 0, 0, 9_000_000_000_000)
            if fid <= 0 or fid == user_id:
                continue
            _nk_recompute(conn, user_id, fid, today, yesterday)
            statuses[str(fid)] = _nk_status(conn, user_id, fid, today, yesterday)
    conn.commit()
    return jsonify(ok=True, day=today, statuses=statuses)


@app.route("/api/v1/streak/activity", methods=["POST"])
def api_streak_activity():
    body = request.get_json(silent=True) or {}
    conn = db()
    if _nk_auth(conn) is None:
        return _error("unauthorized", 401)
    user_id = _int_arg(body.get("user_id"), 0, 0, 9_000_000_000_000)
    friend_id = _int_arg(body.get("friend_id"), 0, 0, 9_000_000_000_000)
    if user_id <= 0 or friend_id <= 0 or friend_id == user_id:
        return _error("bad ids", 400)
    _nk_touch_user_keep_optout(conn, user_id)
    today = _nk_day_utc()
    yesterday = _nk_day_utc(-1)
    conn.execute(
        "INSERT OR IGNORE INTO nk_streak_activity (user_id, friend_id, day) VALUES (?, ?, ?)",
        (user_id, friend_id, today),
    )
    _nk_recompute(conn, user_id, friend_id, today, yesterday)
    conn.commit()
    return jsonify(ok=True, status=_nk_status(conn, user_id, friend_id, today, yesterday))



# ============================ NKgram plugin store ============================

PLUGIN_DIR = os.path.join(APP_DIR, "plugins")
PLUGIN_MAX_ZIP = 5 * 1024 * 1024
PLUGIN_MAX_FILES = 60
PLUGIN_MAX_FILE = 512 * 1024


def _plugin_meta_from_source(source):
    try:
        tree = ast.parse(source)
    except Exception:
        return {}
    out = {}
    keys = ("PLUGIN_ID", "PLUGIN_NAME", "PLUGIN_VERSION", "PLUGIN_AUTHOR", "PLUGIN_DESCRIPTION")
    for node in tree.body:
        if isinstance(node, ast.Assign) and len(node.targets) == 1 and isinstance(node.targets[0], ast.Name):
            name = node.targets[0].id
            if name in keys:
                try:
                    val = ast.literal_eval(node.value)
                except Exception:
                    continue
                if isinstance(val, str):
                    out[name] = val.strip()
    return out


def _plugin_payload(row):
    return {
        "id": row["id"], "slug": row["slug"], "name": row["name"], "version": row["version"],
        "author": row["author"], "description": row["description"],
        "size": row["size"], "sha256": row["sha256"], "downloads": row["downloads"],
        "created_at": row["created_at"],
        "download_path": "/api/v1/plugins/%d/download" % row["id"],
    }


@app.route("/api/v1/plugins", methods=["GET"])
def api_plugins_list():
    conn = db()
    rows = conn.execute(
        "SELECT * FROM plugins ORDER BY id DESC LIMIT 300"
    ).fetchall()
    return jsonify(ok=True, plugins=[_plugin_payload(r) for r in rows])


@app.route("/api/v1/plugins/upload", methods=["POST"])
def api_plugins_upload():
    f = request.files.get("file")
    if f is None:
        return _error("no file", 400)
    data = f.read(PLUGIN_MAX_ZIP + 1)
    if len(data) > PLUGIN_MAX_ZIP:
        return _error("plugin zip is too large", 413)
    try:
        z = zipfile.ZipFile(io.BytesIO(data))
    except Exception:
        return _error("bad zip", 400)
    try:
        infos = [i for i in z.infolist() if not i.is_dir()]
        if not infos or len(infos) > PLUGIN_MAX_FILES:
            return _error("bad zip contents", 400)
        files = {}
        for info in infos:
            name = os.path.basename(info.filename)
            if not name or name.startswith(".") or not name.endswith(".py"):
                continue
            if not re.match(r"^[A-Za-z0-9_.\-]+$", name):
                return _error("bad file name", 400)
            if info.file_size > PLUGIN_MAX_FILE:
                return _error("plugin file is too large", 413)
            files[name] = z.read(info)
        if not files:
            return _error("zip has no .py plugin files", 400)
        meta = None
        for name, content in files.items():
            try:
                text = content.decode("utf-8-sig")
            except Exception:
                continue
            m = _plugin_meta_from_source(text)
            if m.get("PLUGIN_ID"):
                meta = m
                break
        if meta is None:
            return _error("no PLUGIN_ID found in plugin files", 400)
    finally:
        z.close()

    pid = re.sub(r"[^A-Za-z0-9_.\-]+", "_", meta["PLUGIN_ID"])[:48] or "plugin"
    name = (meta.get("PLUGIN_NAME") or pid)[:80]
    version = (meta.get("PLUGIN_VERSION") or "1.0")[:32]
    author = (meta.get("PLUGIN_AUTHOR") or "")[:64]
    desc = (meta.get("PLUGIN_DESCRIPTION") or "")[:600]
    filename = uuid.uuid4().hex + ".zip"
    os.makedirs(PLUGIN_DIR, exist_ok=True)
    tmp = os.path.join(PLUGIN_DIR, "." + filename + ".part")
    with open(tmp, "wb") as out:
        out.write(data)
    os.replace(tmp, os.path.join(PLUGIN_DIR, filename))
    conn = db()
    cur = conn.execute(
        "INSERT INTO plugins (slug, name, version, author, description, filename, size, sha256, created_at) "
        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
        (pid, name, version, author, desc, filename, len(data),
         hashlib.sha256(data).hexdigest(), int(time.time())),
    )
    conn.commit()
    row = conn.execute("SELECT * FROM plugins WHERE id = ?", (cur.lastrowid,)).fetchone()
    return jsonify(ok=True, plugin=_plugin_payload(row))


@app.route("/api/v1/plugins/<int:plugin_id>/download")
def api_plugins_download(plugin_id):
    conn = db()
    row = conn.execute("SELECT * FROM plugins WHERE id = ?", (plugin_id,)).fetchone()
    if row is None:
        return _error("plugin not found", 404)
    path = os.path.join(PLUGIN_DIR, row["filename"])
    if not os.path.isfile(path):
        return _error("plugin file missing", 404)
    conn.execute("UPDATE plugins SET downloads = downloads + 1 WHERE id = ?", (plugin_id,))
    conn.commit()
    return send_file(path, mimetype="application/zip", as_attachment=True, download_name=row["filename"])


@app.route("/api/admin/plugins/<int:plugin_id>/delete", methods=["POST"])
@admin_required
def admin_plugin_delete(plugin_id):
    conn = db()
    row = conn.execute("SELECT filename FROM plugins WHERE id = ?", (plugin_id,)).fetchone()
    if row is None:
        return _error("plugin not found", 404)
    try:
        os.remove(os.path.join(PLUGIN_DIR, row["filename"]))
    except OSError:
        pass
    conn.execute("DELETE FROM plugins WHERE id = ?", (plugin_id,))
    conn.commit()
    return jsonify(ok=True)


PLUGINS_PAGE = """<!doctype html>
<html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>NKgram — плагины</title>
<style>
:root{color-scheme:dark}body{margin:0;background:#0c111d;color:#e7ecf7;font:16px/1.5 -apple-system,Segoe UI,Roboto,sans-serif}
.wrap{max-width:760px;margin:0 auto;padding:28px 18px}h1{font-size:30px;margin:0 0 6px}
.sub{color:#93a3c4;margin-bottom:22px}
.card{background:#141c2e;border:1px solid #22304d;border-radius:18px;padding:18px;margin-bottom:16px}
input[type=file]{width:100%;margin:10px 0}button{background:#4d8bff;color:#fff;border:0;border-radius:12px;padding:11px 18px;font:inherit;font-weight:600;cursor:pointer}
button:disabled{opacity:.5}button.install{background:#263a63}.p{display:flex;gap:14px;justify-content:space-between;align-items:flex-start}
.p h3{margin:0;font-size:18px}.meta{color:#8fa1c4;font-size:13px;margin-top:2px}.desc{color:#c3cee3;font-size:14px;margin-top:8px;white-space:pre-wrap}
.err{color:#ff7b7b}.ok{color:#6ee7a0}.tag{display:inline-block;background:#1d2c4a;border-radius:8px;padding:1px 8px;font-size:12px;color:#9fc0ff;margin-left:6px}
</style></head><body><div class="wrap">
<h1>Плагины NKgram</h1><div class="sub">ZIP с Python-плагинами (.py). Плагины выполняются в клиенте NKgram — используйте на свой риск.</div>
<div class="card"><form id="f"><b>Загрузить плагин</b><div class="meta">ZIP до 5 МБ, только *.py файлы, у главного плагина должен быть PLUGIN_ID.</div>
<input type="file" id="file" accept=".zip,application/zip" required><button id="send" type="submit">Опубликовать</button> <span id="msg"></span></form></div>
<div id="list"></div>
</div><script>
const esc=s=>String(s||'').replace(/[&<>"]/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]));
async function load(){try{const r=await fetch('api/v1/plugins');const j=await r.json();const l=document.getElementById('list');
if(!j.plugins.length){l.innerHTML='<div class="card">Пока нет плагинов.</div>';return}
l.innerHTML=j.plugins.map(p=>`<div class="card"><div class="p"><div><h3>${esc(p.name)}<span class="tag">v${esc(p.version)}</span></h3><div class="meta">${esc(p.author||'—')} · скачиваний: ${p.downloads}</div><div class="desc">${esc(p.description)}</div></div><button class="install" onclick="dl(${p.id})">Скачать</button></div></div>`).join('')}catch(e){document.getElementById('list').innerHTML='<div class="card err">Ошибка загрузки каталога</div>'}}
function dl(id){location.href='api/v1/plugins/'+id+'/download'}
document.getElementById('f').onsubmit=async e=>{e.preventDefault();const b=document.getElementById('send'),m=document.getElementById('msg'),f=document.getElementById('file');m.textContent='';m.className='';
b.disabled=true;try{const fd=new FormData();fd.append('file',f.files[0]);const r=await fetch('api/v1/plugins/upload',{method:'POST',body:fd});const j=await r.json();
if(!j.ok)throw new Error(j.error||'ошибка');m.textContent='Опубликовано';m.className='ok';e.target.reset();load()}catch(err){m.textContent=err.message;m.className='err'}finally{b.disabled=false}};
load();
</script></body></html>"""


@app.route("/plugins")
def plugins_page():
    return PLUGINS_PAGE, 200, {"Content-Type": "text/html; charset=utf-8"}



init_db()


if __name__ == "__main__":
    app.run(host="127.0.0.1", port=8099, debug=False)
