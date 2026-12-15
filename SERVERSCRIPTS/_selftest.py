# -*- coding: utf-8 -*-
"""Локальный самотест серверного кода NKgram OTA (app.py и копия внутри setup.sh).

Проверяет ровно тот контракт, который использует приложение, и не требует сервера:
Flask test_client + временный каталог вместо /opt/nkgram-ota.

    python _selftest.py
"""

import hashlib
import importlib.util
import io
import os
import pathlib
import shutil
import sqlite3
import sys
import tempfile
import threading
import time

ROOT = pathlib.Path(__file__).resolve().parent
PASSWORD = "test-password"
FAILS = []


def check(name, cond, extra=""):
    if cond:
        print("PASS  " + name)
    else:
        print("FAIL  " + name + ("  <<< " + str(extra) if extra != "" else ""))
        FAILS.append(name)


def fake_apk(size=4096):
    return b"PK\x03\x04" + b"\0" * size


def png_bytes(width=6, height=3):
    """Простой PNG RGBA без Pillow: нужен только для теста нормализации."""
    import struct
    import zlib

    raw = b""
    for _ in range(height):
        raw += b"\x00" + bytes([255, 0, 0, 255]) * width

    def chunk(tag, data):
        return (struct.pack(">I", len(data)) + tag + data
                + struct.pack(">I", zlib.crc32(tag + data) & 0xffffffff))

    header = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header)
            + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b""))


def png_size(data):
    import struct
    return struct.unpack(">II", data[16:24])


def load_module(path, app_dir, name):
    os.environ["NKGRAM_OTA_DIR"] = str(app_dir)
    os.environ["NKGRAM_OTA_PASSWORD"] = PASSWORD
    os.environ["NKGRAM_OTA_PUBLIC_BASE"] = "https://example.test/ota"
    os.environ.pop("NKGRAM_OTA_XACCEL", None)
    spec = importlib.util.spec_from_file_location(name, str(path))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    module.app.config["PROPAGATE_EXCEPTIONS"] = False
    return module


def publish(client, version_name="13.2.2", version_code="133", wave_size="10",
            wave_interval="60", delay="0", payload=None):
    data = {
        "version_name": version_name,
        "version_code": version_code,
        "description": "Что нового: тест «ёлка» 🎄",
        "wave_size": wave_size,
        "wave_interval_min": wave_interval,
        "first_wave_delay_min": delay,
        "apk": (io.BytesIO(payload if payload is not None else fake_apk()), "nkgram.apk"),
    }
    return client.post(
        "/api/admin/release",
        data=data,
        content_type="multipart/form-data",
        headers={"X-Admin-Password": PASSWORD},
    )


def update(client, device, vc):
    return client.get("/api/v1/update", query_string={"device": device, "vc": vc})


def run(path):
    print("\n=== " + str(path) + " ===")
    app_dir = pathlib.Path(tempfile.mkdtemp(prefix="nkota-"))
    try:
        mod = load_module(path, app_dir, "nkota_under_test_" + str(int(time.time() * 1000)))
        client = mod.app.test_client()
        apks = pathlib.Path(mod.APK_DIR)

        # --- публичный ping -------------------------------------------------
        r = client.get("/api/v1/ping")
        check("ping 200 + ok", r.status_code == 200 and r.get_json().get("ok") is True, r.data[:200])

        # --- валидация device ----------------------------------------------
        r = client.get("/api/v1/update", query_string={"device": "short", "vc": 1})
        check("короткий device -> 400", r.status_code == 400, r.status_code)

        # --- нет релиза -----------------------------------------------------
        r = update(client, "0123456789abcdef", 5)
        body = r.get_json() or {}
        check("без релиза update=false", r.status_code == 200 and body.get("update") is False, body)

        # --- админка без пароля / с мусорным паролем ------------------------
        r = client.post("/api/admin/release", data={"version_name": "x", "version_code": "1"})
        check("без пароля -> 401", r.status_code == 401, r.status_code)

        mojibake = "пароль".encode("utf-8").decode("latin-1")  # не-ASCII в заголовке
        r = client.get("/api/admin/status", headers={"X-Admin-Password": mojibake})
        check("не-ASCII пароль -> 401 (а не 500)", r.status_code == 401, r.status_code)

        # --- публикация релиза ---------------------------------------------
        payload = fake_apk()
        r = publish(client, payload=payload)
        body = r.get_json() or {}
        check("публикация -> ok/id", r.status_code == 200 and body.get("ok") and body.get("id", 0) > 0, body)
        release_id = body.get("id", 0)
        apk_name = body.get("apk_name", "")
        check("md5 совпадает", body.get("md5") == hashlib.md5(payload).hexdigest(), body.get("md5"))
        check("url абсолютный", body.get("url") == "https://example.test/ota/api/v1/apk/%d/%s" % (release_id, apk_name), body.get("url"))
        check("файл APK на диске", (apks / apk_name).is_file(), apk_name)

        # --- волны ----------------------------------------------------------
        waves = []
        for i in range(12):
            r = update(client, "device-%015d" % i, 100)
            waves.append(r.get_json() or {})
        first = waves[0]
        check("поля ответа для клиента", all(
            k in first for k in ("ok", "update", "eligible", "version_name", "version_code",
                                 "description", "url", "size", "md5", "wave", "wave_at",
                                 "wave_size", "devices")), sorted(first.keys()))
        check("кириллица в описании доехала", "ёлка" in (first.get("description") or ""), first.get("description"))
        check("1-я волна: 10 устройств в wave 0", [w["wave"] for w in waves[:10]] == [0] * 10, [w["wave"] for w in waves[:10]])
        check("11-е и 12-е устройство -> wave 1", [w["wave"] for w in waves[10:]] == [1, 1], [w["wave"] for w in waves[10:]])
        check("wave 0 доступна сразу", all(w["eligible"] for w in waves[:10]), [w["eligible"] for w in waves[:10]])
        check("wave 1 ещё не началась", not any(w["eligible"] for w in waves[10:]), [w["eligible"] for w in waves[10:]])
        wave_at = waves[10]["wave_at"] - waves[0]["wave_at"]
        check("интервал волны = 60 мин", wave_at == 3600, wave_at)

        # устройство, у которого уже стоит эта версия, обновление не получает
        r = update(client, "device-%015d" % 0, 133)
        check("актуальная версия -> update=false", (r.get_json() or {}).get("update") is False, r.get_json())

        # --- отдача APK ------------------------------------------------------
        r = client.get("/api/v1/apk/%d/%s" % (release_id, apk_name))
        check("APK: X-Accel-Redirect", r.status_code == 200 and r.headers.get("X-Accel-Redirect") == "/ota-files/" + apk_name,
              (r.status_code, r.headers.get("X-Accel-Redirect")))
        r = client.get("/api/v1/apk/%d/wrong.apk" % release_id)
        check("APK: чужое имя -> 404", r.status_code == 404, r.status_code)
        r = client.get("/api/v1/apk/999/%s" % apk_name)
        check("APK: чужой релиз -> 404", r.status_code == 404, r.status_code)

        # --- статус ----------------------------------------------------------
        r = client.get("/api/admin/status", headers={"X-Admin-Password": PASSWORD})
        st = r.get_json() or {}
        rel = st.get("release") or {}
        check("status: релиз на месте", rel.get("id") == release_id and rel.get("version_name") == "13.2.2", rel)
        check("status: устройства/волны", st.get("assigned") == 12 and st.get("eligible") == 10, st)

        # --- остановка рассылки ---------------------------------------------
        r = client.post("/api/admin/release/%d/active" % release_id, json={"active": False},
                        headers={"X-Admin-Password": PASSWORD})
        check("active=false -> 200", r.status_code == 200 and (r.get_json() or {}).get("active") == 0, r.data[:200])
        r = update(client, "device-new-00000001", 100)
        check("остановленный релиз не предлагается", (r.get_json() or {}).get("update") is False, r.get_json())
        client.post("/api/admin/release/%d/active" % release_id, json={"active": True},
                    headers={"X-Admin-Password": PASSWORD})

        # --- значки (кастомные бейджи) --------------------------------------
        r = client.get("/api/v1/badges")
        body = r.get_json() or {}
        check("значки: пустой список", r.status_code == 200 and body.get("ok") is True
              and body.get("badges") == [] and body.get("users") == {}, body)

        r = client.post("/api/admin/badges", data={"name": "x"},
                        content_type="multipart/form-data")
        check("значки: без пароля -> 401", r.status_code == 401, r.status_code)

        r = client.post(
            "/api/admin/badges",
            data={"name": "Ромб", "description": "Значок основателя NKgram",
                  "icon": (io.BytesIO(png_bytes()), "badge.png")},
            content_type="multipart/form-data",
            headers={"X-Admin-Password": PASSWORD},
        )
        created = r.get_json() or {}
        check("значки: загрузка -> ok/id", r.status_code == 200 and created.get("id", 0) > 0, created)
        badge_id = created.get("id", 0)
        files = sorted(pathlib.Path(mod.BADGE_DIR).glob("*.png"))
        check("значки: файл на диске", len(files) == 1, [p.name for p in files])
        check("значки: картинка нормализована в 128x128",
              bool(files) and png_size(files[0].read_bytes()) == (128, 128),
              bool(files) and png_size(files[0].read_bytes()))

        r = client.get("/api/v1/badges")
        body = r.get_json() or {}
        badges = body.get("badges") or []
        version = body.get("version", 0)
        check("значки: есть в публичном списке", len(badges) == 1 and badges[0].get("name") == "Ромб", badges)
        check("значки: описание доехало", bool(badges) and "NKgram" in (badges[0].get("description") or ""), badges)
        check("значки: url абсолютный",
              bool(badges) and str(badges[0].get("url", "")).startswith("https://example.test/ota/api/v1/badge/"),
              badges and badges[0].get("url"))

        r = client.get("/api/v1/badge/%d/%s" % (badge_id, files[0].name))
        check("значки: картинка отдаётся PNG",
              r.status_code == 200 and r.headers.get("Content-Type") == "image/png"
              and r.data[:8] == b"\x89PNG\r\n\x1a\n",
              (r.status_code, r.headers.get("Content-Type")))
        r = client.get("/api/v1/badge/%d/wrong.png" % badge_id)
        check("значки: чужое имя картинки -> 404", r.status_code == 404, r.status_code)

        r = client.post("/api/admin/badges/assign", json={"username": "@Durov", "badge_id": badge_id},
                        headers={"X-Admin-Password": PASSWORD})
        check("значки: назначение -> 200", r.status_code == 200, r.data[:200])
        r = client.get("/api/v1/badges")
        body = r.get_json() or {}
        check("значки: привязка в нижнем регистре",
              (body.get("users") or {}).get("durov") == badge_id, body.get("users"))
        check("значки: версия выросла", body.get("version", 0) > version, (version, body.get("version")))

        r = client.get("/api/v1/badges", query_string={"v": body.get("version")})
        check("значки: ответ по версии без списка",
              (r.get_json() or {}).get("unchanged") is True, r.data[:120])

        r = client.post("/api/admin/badges/assign", json={"username": "t.me/Durov", "badge_id": badge_id},
                        headers={"X-Admin-Password": PASSWORD})
        check("значки: ссылка t.me принимается", r.status_code == 200, r.data[:120])

        r = client.post("/api/admin/badges/assign", json={"username": "", "badge_id": badge_id},
                        headers={"X-Admin-Password": PASSWORD})
        check("значки: пустой username -> 400", r.status_code == 400, r.status_code)
        r = client.post("/api/admin/badges/assign", json={"username": "плохое", "badge_id": badge_id},
                        headers={"X-Admin-Password": PASSWORD})
        check("значки: кириллица в username -> 400", r.status_code == 400, r.status_code)
        r = client.post("/api/admin/badges/assign", json={"username": "durov", "badge_id": 9999},
                        headers={"X-Admin-Password": PASSWORD})
        check("значки: неизвестный badge_id -> 404", r.status_code == 404, r.status_code)

        r = client.get("/api/admin/badges", headers={"X-Admin-Password": PASSWORD})
        body = r.get_json() or {}
        assigned = body.get("assignments") or []
        check("значки: админ-список знает кому выдан",
              len(assigned) == 1 and assigned[0].get("username") == "durov", assigned)

        r = client.post("/api/admin/badges",
                        data={"name": "Плохой", "icon": (io.BytesIO(b"not an image"), "x.png")},
                        content_type="multipart/form-data",
                        headers={"X-Admin-Password": PASSWORD})
        check("значки: не картинка -> 400", r.status_code == 400, (r.status_code, r.data[:120]))

        r = client.post("/api/admin/badges/unassign", json={"username": "durov"},
                        headers={"X-Admin-Password": PASSWORD})
        r2 = client.get("/api/v1/badges")
        check("значки: снятие работает",
              r.status_code == 200 and not ((r2.get_json() or {}).get("users") or {}), r2.data[:200])

        badge_file = files[0]
        r = client.post("/api/admin/badge/%d/delete" % badge_id, json={},
                        headers={"X-Admin-Password": PASSWORD})
        check("значки: удаление убирает файл",
              r.status_code == 200 and not badge_file.exists(), r.status_code)

        # --- логи вылетов (краши) --------------------------------------------
        crash_device = "device-crash-000001"
        r = client.post("/api/v1/crash", json={"device": "short", "reason": "java.lang.RuntimeException: x"})
        check("краш: короткий device -> 400", r.status_code == 400, r.status_code)

        r = client.post("/api/v1/crash", json={
            "device": crash_device,
            "username": "@Durov",
            "user_id": 777000,
            "reason": "java.lang.NullPointerException: Attempt to invoke virtual method",
            "stack": "java.lang.NullPointerException\n  at org.telegram.ui.Foo.bar(Foo.java:1)",
            "thread": "main",
            "version_name": "13.2.2",
            "version_code": 133,
            "brand": "Google",
            "model": "Pixel",
            "sdk": 34,
            "time": int(time.time()),
        })
        posted = r.get_json() or {}
        crash_id = posted.get("id", 0)
        check("краш: отчёт принят", r.status_code == 200 and crash_id > 0, (r.status_code, posted))

        r = client.get("/api/admin/crashes", headers={"X-Admin-Password": PASSWORD})
        body = r.get_json() or {}
        rows = body.get("crashes") or []
        check("краш: виден в админ-списке", len(rows) == 1 and rows[0].get("id") == crash_id, rows)
        check("краш: ник в нижнем регистре", (rows[0].get("username") if rows else None) == "durov", rows)
        check("краш: причина сохранена",
              bool(rows) and "NullPointerException" in (rows[0].get("reason") or ""), rows)
        check("краш: стек сохранён", bool(rows) and "Foo.bar" in (rows[0].get("stack") or ""), rows)

        r = client.get("/api/v1/crash/comment", query_string={"device": crash_device})
        check("краш: без комментария — пусто",
              (r.get_json() or {}).get("id") == 0, r.data[:200])

        r = client.post("/api/admin/crash/comment",
                        json={"id": crash_id, "comment": "Починим в 13.2.3, обновитесь"},
                        headers={"X-Admin-Password": PASSWORD})
        check("краш: комментарий сохранён", r.status_code == 200, (r.status_code, r.data[:120]))

        r = client.get("/api/v1/crash/comment", query_string={"device": crash_device})
        got = r.get_json() or {}
        check("краш: комментарий доезжает до устройства",
              got.get("id") == crash_id and "13.2.3" in (got.get("comment") or ""), got)

        r = client.post("/api/v1/crash/seen", json={"device": "someone-else-0001", "id": crash_id})
        r2 = client.get("/api/v1/crash/comment", query_string={"device": crash_device})
        check("краш: чужой device не гасит комментарий",
              (r2.get_json() or {}).get("id") == crash_id, r2.data[:200])

        r = client.post("/api/v1/crash/seen", json={"device": crash_device, "id": crash_id})
        r2 = client.get("/api/v1/crash/comment", query_string={"device": crash_device})
        check("краш: «Понятно» убирает комментарий",
              r.status_code == 200 and (r2.get_json() or {}).get("id") == 0, r2.data[:200])

        # Новый комментарий должен снова показаться, даже если старый прочли.
        client.post("/api/admin/crash/comment", json={"id": crash_id, "comment": "Второй комментарий"},
                    headers={"X-Admin-Password": PASSWORD})
        r = client.get("/api/v1/crash/comment", query_string={"device": crash_device})
        check("краш: новый комментарий показывается снова",
              (r.get_json() or {}).get("id") == crash_id, r.data[:200])

        # Частота: зацикленный краш не должен заваливать таблицу.
        flood_device = "device-flood-000001"
        accepted = 0
        for _ in range(mod.CRASH_RATE_LIMIT + 3):
            r = client.post("/api/v1/crash", json={"device": flood_device, "reason": "flood"})
            if (r.get_json() or {}).get("id", 0) > 0:
                accepted += 1
        check("краш: лимит частоты работает", accepted == mod.CRASH_RATE_LIMIT, accepted)

        r = client.post("/api/admin/crash/%d/delete" % crash_id, json={},
                        headers={"X-Admin-Password": PASSWORD})
        rows = ((client.get("/api/admin/crashes", headers={"X-Admin-Password": PASSWORD})
                 .get_json() or {}).get("crashes") or [])
        check("краш: удаление работает",
              r.status_code == 200 and all(row.get("id") != crash_id for row in rows), rows)

        r = client.post("/api/admin/crashes/clear", json={}, headers={"X-Admin-Password": PASSWORD})
        total = (client.get("/api/admin/crashes", headers={"X-Admin-Password": PASSWORD})
                 .get_json() or {}).get("total")
        check("краш: очистка всего", r.status_code == 200 and total == 0, (r.status_code, total))

        # Старые клиенты про краши не знают: обновление обязано остаться рабочим.
        r = update(client, "device-legacy-0000001", 100)
        legacy = r.get_json() or {}
        check("совместимость: /api/v1/update не изменился",
              r.status_code == 200 and legacy.get("ok") is True and "update" in legacy, legacy)

        # --- картинка релиза (постер в окне обновления) ----------------------
        images = pathlib.Path(mod.IMAGE_DIR)
        r = update(client, "device-poster-0000001", 100)
        check("постер: у релиза без картинки image пустой",
              (r.get_json() or {}).get("image") == "", (r.get_json() or {}).get("image"))

        r = client.post(
            "/api/admin/release/%d/image" % release_id,
            data={"image": (io.BytesIO(png_bytes(48, 24)), "poster.png")},
            content_type="multipart/form-data",
            headers={"X-Admin-Password": PASSWORD},
        )
        posted = r.get_json() or {}
        poster_url = posted.get("image") or ""
        check("постер: загрузка -> ok + абсолютный url",
              r.status_code == 200 and poster_url.startswith("https://example.test/ota/api/v1/image/"),
              (r.status_code, posted))
        poster_files = sorted(images.glob("*.png"))
        check("постер: файл на диске", len(poster_files) == 1, [p.name for p in poster_files])

        r = update(client, "device-poster-0000001", 100)
        payload = r.get_json() or {}
        check("постер: url приехал в /api/v1/update", payload.get("image") == poster_url, payload.get("image"))
        # Старые клиенты поле image не читают — остальное обязано остаться прежним.
        check("постер: подпись и версия рядом с картинкой не пострадали",
              bool(payload.get("signature")) and payload.get("version_code") == 133, payload)

        r = client.get(poster_url.replace("https://example.test/ota", ""))
        check("постер: отдаётся PNG",
              r.status_code == 200 and r.headers.get("Content-Type") == "image/png",
              (r.status_code, r.headers.get("Content-Type")))
        check("постер: кэш «навсегда»",
              "immutable" in (r.headers.get("Cache-Control") or ""), r.headers.get("Cache-Control"))

        r = client.get("/api/v1/image/%d/wrong.png" % release_id)
        check("постер: чужое имя -> 404", r.status_code == 404, r.status_code)

        old_file = poster_files[0] if poster_files else None
        r = client.post(
            "/api/admin/release/%d/image" % release_id,
            data={"image": (io.BytesIO(png_bytes(32, 32)), "new.png")},
            content_type="multipart/form-data",
            headers={"X-Admin-Password": PASSWORD},
        )
        replaced = r.get_json() or {}
        check("постер: замена даёт новый url",
              bool(replaced.get("image")) and replaced.get("image") != poster_url, replaced)
        check("постер: старый файл удалён",
              old_file is not None and not old_file.exists(),
              old_file.name if old_file else "no file")

        r = client.post("/api/admin/release/%d/image/delete" % release_id, json={},
                        headers={"X-Admin-Password": PASSWORD})
        check("постер: удаление -> 200", r.status_code == 200, r.status_code)
        r = update(client, "device-poster-0000001", 100)
        check("постер: после удаления image пустой",
              (r.get_json() or {}).get("image") == "", (r.get_json() or {}).get("image"))
        check("постер: файлов не осталось", list(images.glob("*.png")) == [],
              [p.name for p in images.glob("*.png")])

        # --- гонка воркеров при миграции (ровно этот баг ронял сервис) -------
        legacy_dir = pathlib.Path(tempfile.mkdtemp(prefix="nkota-legacy-"))
        try:
            legacy_db = legacy_dir / "ota.sqlite3"
            seed = sqlite3.connect(str(legacy_db))
            # Схема ДО появления apk_signer/signature/image_name — как у старой базы.
            seed.executescript(
                "CREATE TABLE releases (\n"
                "    id INTEGER PRIMARY KEY AUTOINCREMENT,\n"
                "    version_name TEXT NOT NULL,\n"
                "    version_code INTEGER NOT NULL,\n"
                "    description TEXT NOT NULL DEFAULT '',\n"
                "    apk_name TEXT NOT NULL,\n"
                "    apk_size INTEGER NOT NULL DEFAULT 0,\n"
                "    md5 TEXT NOT NULL DEFAULT '',\n"
                "    wave_size INTEGER NOT NULL DEFAULT 10,\n"
                "    wave_interval_min INTEGER NOT NULL DEFAULT 60,\n"
                "    first_wave_at INTEGER NOT NULL DEFAULT 0,\n"
                "    created_at INTEGER NOT NULL,\n"
                "    active INTEGER NOT NULL DEFAULT 1\n"
                ");"
            )
            seed.commit()
            seed.close()

            errors = []

            def migrate_once():
                try:
                    mod.migrate_columns(sqlite3.connect(str(legacy_db), timeout=30))
                except Exception as exc:  # noqa: BLE001 - хотим увидеть любую ошибку
                    errors.append(exc)

            # Несколько воркеров стартуют одновременно — как gunicorn на сервере.
            threads = [threading.Thread(target=migrate_once) for _ in range(4)]
            for thread in threads:
                thread.start()
            for thread in threads:
                thread.join()
            check("миграция: параллельные воркеры не роняют старт", not errors, errors)

            after = sqlite3.connect(str(legacy_db))
            columns = {row[1] for row in after.execute("PRAGMA table_info(releases)")}
            after.close()
            check("миграция: колонки появились один раз",
                  {"apk_signer", "signature", "image_name"} <= columns, columns)
        finally:
            shutil.rmtree(legacy_dir, ignore_errors=True)

        # --- мусор от прерванных загрузок ------------------------------------
        stale = apks / ".upload-stale"
        stale.write_bytes(b"x" * 16)
        old = time.time() - 7200
        os.utime(stale, (old, old))
        fresh = apks / ".upload-fresh"
        fresh.write_bytes(b"y")
        mod.init_db()
        check("старый .upload-* удалён", not stale.exists())
        check("свежий .upload-* не тронут", fresh.exists())
        fresh.unlink()

        # --- откат при сбое базы ---------------------------------------------
        original_db = mod.db
        mod.db = lambda: (_ for _ in ()).throw(RuntimeError("db down"))
        r = publish(client, version_name="13.2.3", version_code="134", payload=fake_apk(8192))
        mod.db = original_db
        check("сбой БД -> 500", r.status_code == 500, r.status_code)
        leftovers = [p.name for p in apks.iterdir() if "-134-" in p.name]
        check("сбой БД: APK не остался мусором", leftovers == [], leftovers)

        # --- удаление релиза -------------------------------------------------
        r = client.post("/api/admin/release/%d/delete" % release_id, json={},
                        headers={"X-Admin-Password": PASSWORD})
        check("delete -> 200", r.status_code == 200, r.status_code)
        check("delete: APK удалён", not (apks / apk_name).exists())
        r = update(client, "device-%015d" % 0, 100)
        check("после delete релизов нет", (r.get_json() or {}).get("update") is False, r.get_json())

        # --- лимит размера / не-APK ------------------------------------------
        r = publish(client, version_name="13.2.4", version_code="135", payload=b"not a zip at all" * 100)
        check("не-APK отклонён", r.status_code == 400, (r.status_code, r.data[:120]))
        r = publish(client, version_name="13.2.5", version_code="136", payload=b"PK\x03\x04")
        check("слишком маленький APK отклонён", r.status_code == 400, (r.status_code, r.data[:120]))
    finally:
        shutil.rmtree(app_dir, ignore_errors=True)


def main():
    run(ROOT / "app.py")

    # Та же копия, что лежит внутри setup-скрипта — она и поедет на сервер.
    setup = (ROOT / "nkgram-ota-setup.sh").read_text(encoding="utf-8")
    begin = "<<'NKGRAM_PY_EOF'\n"
    start = setup.find(begin) + len(begin)
    end = setup.find("\nNKGRAM_PY_EOF\n", start)
    embedded = setup[start:end]
    tmp = pathlib.Path(tempfile.mkdtemp(prefix="nkota-emb-")) / "app.py"
    tmp.write_text(embedded + "\n", encoding="utf-8")
    try:
        run(tmp)
    finally:
        shutil.rmtree(tmp.parent, ignore_errors=True)

    print()
    if FAILS:
        print("ПРОВАЛЕНО: %d" % len(FAILS))
        for item in FAILS:
            print("  - " + item)
        return 1
    print("ВСЁ ЗЕЛЁНОЕ")
    return 0


if __name__ == "__main__":
    sys.exit(main())
