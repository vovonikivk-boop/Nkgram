#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Служебный скрипт разработчика: вставляет актуальный app.py внутрь
nkgram-ota-setup.sh (между heredoc-маркерами).

Запуск из папки SERVERSCRIPTS:
    python _rebuild-setup.py

Нужен, чтобы серверный скрипт и app.py не разъезжались.
"""

import pathlib

ROOT = pathlib.Path(__file__).resolve().parent
APP = ROOT / "app.py"
SETUP = ROOT / "nkgram-ota-setup.sh"
BEGIN = "<<'NKGRAM_PY_EOF'\n"
END = "\nNKGRAM_PY_EOF\n"


def main():
    app_code = APP.read_text(encoding="utf-8")
    if "\nNKGRAM_PY_EOF\n" in app_code:
        raise SystemExit("app.py содержит маркер heredoc — переименуйте маркер")

    script = SETUP.read_text(encoding="utf-8")
    start = script.find(BEGIN)
    if start < 0:
        raise SystemExit("в setup-скрипте не найден heredoc-маркер")
    start += len(BEGIN)
    end = script.find(END, start)
    if end < 0:
        raise SystemExit("в setup-скрипте не найден конец heredoc")

    updated = script[:start] + app_code + script[end:]
    SETUP.write_text(updated, encoding="utf-8", newline="\n")
    print("ok: app.py вставлен в setup ({} строк)".format(updated.count("\n")))


if __name__ == "__main__":
    main()
