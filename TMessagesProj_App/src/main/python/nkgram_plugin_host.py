# -*- coding: utf-8 -*-
"""NKgram Python plugin host (Chaquopy).

Plugins are *.py files placed into the app's files/plugins folder (internal)
or Android/data/org.nkgram.messenger/files/plugins (external).
Each plugin gets a global ``nk`` API object.
"""
import os
import traceback

try:
    from org.telegram.messenger import NkgramPluginBridge as _bridge
except Exception:
    _bridge = None


_plugins = []
_handlers = {}
_dirs = []
_profile_provider = None


class Nk:
    """API object injected into each plugin as global ``nk``."""

    def __init__(self, meta):
        self.meta = dict(meta)
        self.id = str(meta.get("id") or "")
        self._prefix = "nkplugin." + self.id + "."

    # ---- private plugin prefs ----
    def get(self, key, default=None):
        if _bridge is None:
            return default
        key = self._prefix + str(key)
        if isinstance(default, bool):
            return bool(_bridge.getBoolean(key, default))
        if isinstance(default, int):
            return int(_bridge.getInt(key, default))
        if isinstance(default, float):
            return float(_bridge.getFloat(key, default))
        return str(_bridge.getString(key, "" if default is None else str(default)))

    def set(self, key, value):
        if _bridge is None:
            return
        key = self._prefix + str(key)
        if isinstance(value, bool):
            _bridge.setBoolean(key, value)
        elif isinstance(value, int):
            _bridge.setInt(key, value)
        elif isinstance(value, float):
            _bridge.setFloat(key, value)
        else:
            _bridge.setString(key, str(value))

    # ---- direct main prefs (design settings of NKgram) ----
    def get_main(self, key, default=None):
        if _bridge is None:
            return default
        if isinstance(default, bool):
            return bool(_bridge.getMainBoolean(key, default))
        if isinstance(default, int):
            return int(_bridge.getInt(key, default))
        if isinstance(default, float):
            return float(_bridge.getFloat(key, default))
        return str(_bridge.getString(key, "" if default is None else str(default)))

    def set_main(self, key, value):
        if _bridge is None:
            return
        if isinstance(value, bool):
            _bridge.setMainBoolean(key, value)
        elif isinstance(value, int):
            _bridge.setMainInt(key, value)
        elif isinstance(value, float):
            _bridge.setMainFloat(key, value)
        else:
            _bridge.setMainString(key, str(value))

    # ---- actions ----
    def log(self, *args):
        msg = " ".join(str(a) for a in args)
        if _bridge is not None:
            _bridge.log(msg)

    def toast(self, text):
        if _bridge is not None:
            _bridge.toast(str(text))

    def open_url(self, url):
        if _bridge is not None:
            _bridge.openUrl(str(url))

    def refresh(self):
        if _bridge is not None:
            _bridge.refreshUi()

    def reload_config(self):
        """Reload main prefs into SharedConfig and refresh the UI."""
        if _bridge is not None:
            _bridge.reloadConfig()

    def apply_style(self):
        """Persist current SharedConfig design fields and refresh the UI."""
        if _bridge is not None:
            _bridge.applyStyle()

    def self_user_id(self):
        return int(_bridge.getSelfUserId()) if _bridge is not None else 0

    def device_model(self):
        if _bridge is not None:
            return str(_bridge.getDeviceModel())
        return ""

    def context(self):
        """Android application context (advanced usage via Java interop)."""
        if _bridge is not None:
            return _bridge.getContext()
        return None

    def set_profile_provider(self, callback):
        """Register a callable(user_id) -> list[str] shown under the profile bio."""
        global _profile_provider
        if callable(callback):
            _profile_provider = callback

    def on(self, event, callback):
        if callable(callback):
            _handlers.setdefault(str(event), []).append(callback)


def _meta_of(ns, path):
    meta = {
        "id": ns.get("PLUGIN_ID") or os.path.splitext(os.path.basename(path))[0],
        "name": ns.get("PLUGIN_NAME") or ns.get("PLUGIN_ID") or os.path.basename(path),
        "version": ns.get("PLUGIN_VERSION") or "1.0",
        "author": ns.get("PLUGIN_AUTHOR") or "",
        "description": ns.get("PLUGIN_DESCRIPTION") or "",
        "file": path,
    }
    return meta


def _load_dir(directory):
    global _plugins, _handlers
    if not directory or not os.path.isdir(directory):
        return
    for filename in sorted(os.listdir(directory)):
        if not filename.endswith(".py") or filename.startswith("_"):
            continue
        path = os.path.join(directory, filename)
        ns = {"__file__": path, "__name__": "nkgram_plugin." + os.path.splitext(filename)[0]}
        try:
            with open(path, "r", encoding="utf-8") as f:
                code = f.read()
            exec(compile(code, path, "exec"), ns)
            meta = _meta_of(ns, path)
            if not meta["id"]:
                continue
            api = Nk(meta)
            ns["nk"] = api
            on_load = ns.get("on_load")
            if callable(on_load):
                on_load()
            _plugins.append({"meta": meta, "ok": True, "error": ""})
        except Exception as e:
            traceback.print_exc()
            _plugins.append({"meta": {"id": os.path.splitext(filename)[0], "name": filename,
                                      "version": "", "author": "", "description": ""},
                             "ok": False, "error": str(e)})


def init(internal_dir, external_dir):
    global _dirs, _plugins, _handlers
    _dirs = [d for d in (internal_dir, external_dir) if d]
    return reload()


def reload():
    global _plugins, _handlers
    _plugins = []
    _handlers = {}
    for d in _dirs:
        _load_dir(d)
    return summary()


def summary():
    if not _plugins:
        return "плагинов нет"
    parts = []
    for p in _plugins:
        m = p["meta"]
        if p["ok"]:
            parts.append("%s %s" % (m.get("name") or m.get("id"), m.get("version") or ""))
        else:
            parts.append("%s — ошибка" % (m.get("id") or m.get("name")))
    ok = sum(1 for p in _plugins if p["ok"])
    return "плагинов: %d (ок: %d) — %s" % (len(_plugins), ok, "; ".join(parts))


def profile_extras(user_id):
    global _profile_provider
    if _profile_provider is None:
        return ""
    try:
        lines = _profile_provider(int(user_id)) or []
    except Exception:
        traceback.print_exc()
        return ""
    out = []
    for line in lines:
        if line is not None and str(line).strip():
            out.append(str(line))
    return "\n".join(out)


def dispatch(event, args):
    callbacks = list(_handlers.get(event, []))
    if not callbacks:
        return
    try:
        arg_list = list(args) if args is not None else []
    except Exception:
        arg_list = [args]
    for cb in callbacks:
        try:
            cb(*arg_list)
        except Exception:
            traceback.print_exc()
