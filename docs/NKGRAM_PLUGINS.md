# NKgram Python plugins — руководство и промпт для ИИ

Ты пишешь Python-плагины для Android-клиента **NKgram** (пакет `org.nkgram.messenger`).
Плагин — это один `.py`-файл, который кладётся в папку:

```
/sdcard/Android/data/org.nkgram.messenger/files/plugins/<имя>.py
```

(внутренняя папка `files/plugins` тоже поддерживается). Имя файла — латиницей, `.py`,
без `_` в начале. Каждый файл = один плагин. Плагины загружаются при старте приложения
и перезагружаются кнопкой «Перезагрузить» в NKgram → Плагины (Python).

## 1. Обязательная структура файла

```python
PLUGIN_ID = "my_plugin"          # уникальный id: латиница, цифры, _
PLUGIN_NAME = "My Plugin"        # имя для людей
PLUGIN_VERSION = "1.0"
PLUGIN_AUTHOR = "author"
PLUGIN_DESCRIPTION = "Что делает плагин"

def on_load():
    # вызывается после загрузки; глобальный объект nk уже доступен
    nk.log("plugin loaded")
```

- `PLUGIN_ID` обязателен и уникален (от него зависят ключи настроек плагина).
- `on_load()` необязателен, но именно в нём регистрируй события и применяй настройки.
- Всё, что выполняется на верхнем уровне файла, должно быть безопасным: `nk`
  доступен только внутри `on_load`, обработчиков и функций, вызванных после загрузки.
- Импортируй только стандартную библиотеку Python и модули, встроенные в приложение.
  Внешние пакеты (pip) в сборке не подключены — не используй `requests`, `numpy` и т.п.
  Для HTTP есть `urllib.request`, для JSON — `json`, для файлов — `open` и
  `os.environ["HOME"]` (не пиши в текущую директорию).

## 2. Объект `nk` — единственный API плагина

### Свои настройки (хранятся отдельно для каждого плагина)
```python
value = nk.get("enabled", True)        # bool/int/float/str — тип по default
nk.set("enabled", False)
```
Реальные ключи получают префикс `nkplugin.<PLUGIN_ID>.` — не конфликтуют с NKgram.

### Настройки NKgram (дизайн, эффекты и т.п.)
```python
nk.set_main("nkgram_material3", True)           # записать pref
nk.set_main("nkgram_card_radius", 20)           # int
nk.set_main("nkgram_glass", True)               # bool
nk.reload_config()                              # перечитать prefs в SharedConfig + обновить UI
```
`set_main` пишет в `mainconfig`; `reload_config()` применяет изменения NKgram без
перезапуска (часть тем/цветов может примениться после перезапуска приложения).
Основные ключи дизайна: `nkgram_material3`, `nkgram_m3_dynamic`, `nkgram_m3_palette`,
`nkgram_m3_surface_tint`, `nkgram_m3_contrast`, `nkgram_glass`, `nkgram_glass_intensity`,
`nkgram_liquid_glass_everywhere`, `nkgram_card_radius`, `nkgram_pill_radius`,
`nkgram_list_row_height`, `nkgram_glass_alpha`, `nkgram_glass_all_popups`,
`nkgram_fireflies`, `nkgram_fireflies_count`, `nkgram_motion_blur`,
`nkgram_spring_animations`, `nkgram_wallpaper_parallax`, `nkgram_avatar_shape`,
`nkgram_round_video_shape`, `nkgram_profile_redesign`, `nkgram_chats_redesign`,
`nkgram_chat_redesign`, `nkgram_quick_peek`, `nkgram_save_deleted`, `nkgram_clean_ui`,
`nkgram_clean_no_animations`, `nkgram_bubbles`, `nkgram_anim_gradient`, `nkgram_theme`
(точные имена и допустимые значения смотри в `SharedConfig.java`).

### События
```python
def on_message_sent(peer_id):
    nk.log("message to", peer_id)

def on_load():
    nk.on("message_sent", on_message_sent)   # аргумент — id получателя (long), может быть <0 для чатов
```
Другие события могут появиться позже; регистрируй только те, что описаны здесь.

### Профиль: строки под описанием
Плагин может добавить свои строки под био в профиле пользователя:
```python
def profile_provider(user_id):
    return [
        "ID: " + str(user_id),
        "Устройство: " + nk.device_model(),   # для себя; для других данных нет
    ]

def on_load():
    nk.set_profile_provider(profile_provider)
```
`profile_provider(user_id)` вызывается при отрисовке профиля и должен быстро
возвращать список строк (или пустой список). Если у пользователя нет био, строки
плагина всё равно показываются в блоке «О себе».
Помни: Telegram API не отдаёт дату регистрации и устройство *других* пользователей —
не выдумывай их; для себя доступны `nk.self_user_id()` и `nk.device_model()`.

### Действия
```python
nk.log("текст в logcat (тег NKPlugin)")
nk.toast("короткое сообщение на экране")
nk.open_url("https://t.me/nkzqgram")
nk.refresh()          # обновить UI (updateInterfaces)
nk.apply_style()      # сохранить текущие поля SharedConfig в prefs
nk.reload_config()    # перечитать prefs -> SharedConfig (дизайн-плагины)
nk.self_user_id()     # id текущего аккаунта (long)
nk.device_model()     # производитель/модель/версия Android
nk.context()          # Android Context приложения (для продвинутых плагинов)
```

## 3. Ограничения (важно для генерации кода)

- Плагин выполняется в процессе приложения и имеет доступ ко всем API объекта `nk`.
  Через `nk.context()` и Java-interop Chaquopy технически можно обращаться к Android
  и классам приложения (например, `from org.telegram.messenger import SharedConfig`),
  но это нестабильный продвинутый режим: такие вызовы могут сломаться при обновлении
  приложения. Базовые задачи (дизайн, профиль, события) делай через `nk`.
  Своих экранов/кнопок в настройках и перехвата входящих сообщений пока нет.
- Не блокируй потоки: `on_load` и обработчики должны выполняться быстро (сеть — только
  через фоновый `threading.Thread`).
- Исключения в плагине не должны ронять приложение — оборачивай свою логику в try/except.
- Не используй приватные/недокументированные API и не пытайся обходить ограничения
  Telegram-сервера. «Премиум-функции» реализуй как собственные возможности плагина
  через его настройки и события, а не как подделку серверной подписки.

## 4. Готовые примеры

### Дизайн: включить Liquid Glass и поменять скругления
```python
PLUGIN_ID = "liquid_design"
PLUGIN_NAME = "Liquid Design"
PLUGIN_VERSION = "1.0"
PLUGIN_DESCRIPTION = "Включает Liquid Glass и меняет геометрию карточек"

def on_load():
    nk.set_main("nkgram_material3", True)
    nk.set_main("nkgram_liquid_glass_everywhere", True)
    nk.set_main("nkgram_glass", True)
    nk.set_main("nkgram_card_radius", 22)
    nk.set_main("nkgram_pill_radius", 26)
    nk.reload_config()
    nk.toast("Liquid Design applied")
```

### Функция-помощник: тост и ссылка при нажатии (через событие)
```python
PLUGIN_ID = "notifier"
PLUGIN_NAME = "Notifier"
PLUGIN_VERSION = "1.0"
PLUGIN_DESCRIPTION = "Напоминает в лог о каждом отправленном сообщении"

def on_message_sent(peer_id):
    nk.log("sent ->", peer_id)

def on_load():
    nk.on("message_sent", on_message_sent)
```

## 5. Чек-лист перед выдачей плагина
- [ ] Есть `PLUGIN_ID`, `PLUGIN_NAME`, `PLUGIN_VERSION`.
- [ ] Нет использования pip-пакетов; Java-классы — только если без них никак.
- [ ] Вся логика в `on_load`/обработчиках, верхний уровень — только константы и def.
- [ ] Ошибки обёрнуты в try/except, нет бесконечных циклов и блокирующих вызовов.
- [ ] Файл сохранён в UTF-8 и положен в `files/plugins/<plugin_id>.py`.
