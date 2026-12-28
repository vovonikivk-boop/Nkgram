# NKgram demo plugin: shows a toast and logs to logcat on every app start.
PLUGIN_ID = "hello_nkgram"
PLUGIN_NAME = "Hello NKgram"
PLUGIN_VERSION = "1.0"
PLUGIN_AUTHOR = "NKgram"
PLUGIN_DESCRIPTION = "Демо-плагин: приветствие и лог"


def on_load():
    try:
        nk.log("Hello from plugin", PLUGIN_ID, PLUGIN_VERSION)
        nk.toast("Hello from NKgram plugin!")
    except Exception as e:
        nk.log("hello plugin error:", e)
