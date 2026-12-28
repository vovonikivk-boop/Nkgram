package org.telegram.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.NkgramPlugins;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Components.LayoutHelper;

/** NKgram: отдельный экран магазина Python-плагинов. */
public class NKgramPluginStoreActivity extends NKgramSettingsBase {

    private static final String PROMPT = "# NKgram Python plugins — руководство и промпт для ИИ\n\nТы пишешь Python-плагины для Android-клиента **NKgram** (пакет `org.nkgram.messenger`).\nПлагин — это один `.py`-файл, который кладётся в папку:\n\n```\n/sdcard/Android/data/org.nkgram.messenger/files/plugins/<имя>.py\n```\n\n(внутренняя папка `files/plugins` тоже поддерживается). Имя файла — латиницей, `.py`,\nбез `_` в начале. Каждый файл = один плагин. Плагины загружаются при старте приложения\nи перезагружаются кнопкой «Перезагрузить» в NKgram → Плагины (Python).\n\n## 1. Обязательная структура файла\n\n```python\nPLUGIN_ID = \"my_plugin\"          # уникальный id: латиница, цифры, _\nPLUGIN_NAME = \"My Plugin\"        # имя для людей\nPLUGIN_VERSION = \"1.0\"\nPLUGIN_AUTHOR = \"author\"\nPLUGIN_DESCRIPTION = \"Что делает плагин\"\n\ndef on_load():\n    # вызывается после загрузки; глобальный объект nk уже доступен\n    nk.log(\"plugin loaded\")\n```\n\n- `PLUGIN_ID` обязателен и уникален (от него зависят ключи настроек плагина).\n- `on_load()` необязателен, но именно в нём регистрируй события и применяй настройки.\n- Всё, что выполняется на верхнем уровне файла, должно быть безопасным: `nk`\n  доступен только внутри `on_load`, обработчиков и функций, вызванных после загрузки.\n- Импортируй только стандартную библиотеку Python и модули, встроенные в приложение.\n  Внешние пакеты (pip) в сборке не подключены — не используй `requests`, `numpy` и т.п.\n  Для HTTP есть `urllib.request`, для JSON — `json`, для файлов — `open` и\n  `os.environ[\"HOME\"]` (не пиши в текущую директорию).\n\n## 2. Объект `nk` — единственный API плагина\n\n### Свои настройки (хранятся отдельно для каждого плагина)\n```python\nvalue = nk.get(\"enabled\", True)        # bool/int/float/str — тип по default\nnk.set(\"enabled\", False)\n```\nРеальные ключи получают префикс `nkplugin.<PLUGIN_ID>.` — не конфликтуют с NKgram.\n\n### Настройки NKgram (дизайн, эффекты и т.п.)\n```python\nnk.set_main(\"nkgram_material3\", True)           # записать pref\nnk.set_main(\"nkgram_card_radius\", 20)           # int\nnk.set_main(\"nkgram_glass\", True)               # bool\nnk.reload_config()                              # перечитать prefs в SharedConfig + обновить UI\n```\n`set_main` пишет в `mainconfig`; `reload_config()` применяет изменения NKgram без\nперезапуска (часть тем/цветов может примениться после перезапуска приложения).\nОсновные ключи дизайна: `nkgram_material3`, `nkgram_m3_dynamic`, `nkgram_m3_palette`,\n`nkgram_m3_surface_tint`, `nkgram_m3_contrast`, `nkgram_glass`, `nkgram_glass_intensity`,\n`nkgram_liquid_glass_everywhere`, `nkgram_card_radius`, `nkgram_pill_radius`,\n`nkgram_list_row_height`, `nkgram_glass_alpha`, `nkgram_glass_all_popups`,\n`nkgram_fireflies`, `nkgram_fireflies_count`, `nkgram_motion_blur`,\n`nkgram_spring_animations`, `nkgram_wallpaper_parallax`, `nkgram_avatar_shape`,\n`nkgram_round_video_shape`, `nkgram_profile_redesign`, `nkgram_chats_redesign`,\n`nkgram_chat_redesign`, `nkgram_quick_peek`, `nkgram_save_deleted`, `nkgram_clean_ui`,\n`nkgram_clean_no_animations`, `nkgram_bubbles`, `nkgram_anim_gradient`, `nkgram_theme`\n(точные имена и допустимые значения смотри в `SharedConfig.java`).\n\n### События\n```python\ndef on_message_sent(peer_id):\n    nk.log(\"message to\", peer_id)\n\ndef on_load():\n    nk.on(\"message_sent\", on_message_sent)   # аргумент — id получателя (long), может быть <0 для чатов\n```\nДругие события могут появиться позже; регистрируй только те, что описаны здесь.\n\n### Профиль: строки под описанием\nПлагин может добавить свои строки под био в профиле пользователя:\n```python\ndef profile_provider(user_id):\n    return [\n        \"ID: \" + str(user_id),\n        \"Устройство: \" + nk.device_model(),   # для себя; для других данных нет\n    ]\n\ndef on_load():\n    nk.set_profile_provider(profile_provider)\n```\n`profile_provider(user_id)` вызывается при отрисовке профиля и должен быстро\nвозвращать список строк (или пустой список). Если у пользователя нет био, строки\nплагина всё равно показываются в блоке «О себе».\nПомни: Telegram API не отдаёт дату регистрации и устройство *других* пользователей —\nне выдумывай их; для себя доступны `nk.self_user_id()` и `nk.device_model()`.\n\n### Действия\n```python\nnk.log(\"текст в logcat (тег NKPlugin)\")\nnk.toast(\"короткое сообщение на экране\")\nnk.open_url(\"https://t.me/nkzqgram\")\nnk.refresh()          # обновить UI (updateInterfaces)\nnk.apply_style()      # сохранить текущие поля SharedConfig в prefs\nnk.reload_config()    # перечитать prefs -> SharedConfig (дизайн-плагины)\nnk.self_user_id()     # id текущего аккаунта (long)\nnk.device_model()     # производитель/модель/версия Android\nnk.context()          # Android Context приложения (для продвинутых плагинов)\n```\n\n## 3. Ограничения (важно для генерации кода)\n\n- Плагин выполняется в процессе приложения и имеет доступ ко всем API объекта `nk`.\n  Через `nk.context()` и Java-interop Chaquopy технически можно обращаться к Android\n  и классам приложения (например, `from org.telegram.messenger import SharedConfig`),\n  но это нестабильный продвинутый режим: такие вызовы могут сломаться при обновлении\n  приложения. Базовые задачи (дизайн, профиль, события) делай через `nk`.\n  Своих экранов/кнопок в настройках и перехвата входящих сообщений пока нет.\n- Не блокируй потоки: `on_load` и обработчики должны выполняться быстро (сеть — только\n  через фоновый `threading.Thread`).\n- Исключения в плагине не должны ронять приложение — оборачивай свою логику в try/except.\n- Не используй приватные/недокументированные API и не пытайся обходить ограничения\n  Telegram-сервера. «Премиум-функции» реализуй как собственные возможности плагина\n  через его настройки и события, а не как подделку серверной подписки.\n\n## 4. Готовые примеры\n\n### Дизайн: включить Liquid Glass и поменять скругления\n```python\nPLUGIN_ID = \"liquid_design\"\nPLUGIN_NAME = \"Liquid Design\"\nPLUGIN_VERSION = \"1.0\"\nPLUGIN_DESCRIPTION = \"Включает Liquid Glass и меняет геометрию карточек\"\n\ndef on_load():\n    nk.set_main(\"nkgram_material3\", True)\n    nk.set_main(\"nkgram_liquid_glass_everywhere\", True)\n    nk.set_main(\"nkgram_glass\", True)\n    nk.set_main(\"nkgram_card_radius\", 22)\n    nk.set_main(\"nkgram_pill_radius\", 26)\n    nk.reload_config()\n    nk.toast(\"Liquid Design applied\")\n```\n\n### Функция-помощник: тост и ссылка при нажатии (через событие)\n```python\nPLUGIN_ID = \"notifier\"\nPLUGIN_NAME = \"Notifier\"\nPLUGIN_VERSION = \"1.0\"\nPLUGIN_DESCRIPTION = \"Напоминает в лог о каждом отправленном сообщении\"\n\ndef on_message_sent(peer_id):\n    nk.log(\"sent ->\", peer_id)\n\ndef on_load():\n    nk.on(\"message_sent\", on_message_sent)\n```\n\n## 5. Чек-лист перед выдачей плагина\n- [ ] Есть `PLUGIN_ID`, `PLUGIN_NAME`, `PLUGIN_VERSION`.\n- [ ] Нет использования pip-пакетов; Java-классы — только если без них никак.\n- [ ] Вся логика в `on_load`/обработчиках, верхний уровень — только константы и def.\n- [ ] Ошибки обёрнуты в try/except, нет бесконечных циклов и блокирующих вызовов.\n- [ ] Файл сохранён в UTF-8 и положен в `files/plugins/<plugin_id>.py`.\n";

    private LinearLayout catalog;
    private TextView status;

    @Override
    public View createView(Context context) {
        buildSettingsView(context, "Магазин плагинов");

        addHeader("Что такое плагины");
        addInfo("Плагины — это Python-файлы, которые расширяют NKgram: дизайн, эффекты, собственные функции. "
                + "Установка из каталога скачивает ZIP и кладёт .py в папку плагинов. "
                + "Плагин выполняется с правами приложения, поэтому скачивайте только проверенные.");

        addNavigationCell(R.drawable.nk_m3_info, "Веб-магазин и загрузка плагинов",
                "bynkzq.ru/ota/plugins — опубликовать свой ZIP",
                () -> {
                    if (getParentActivity() != null) {
                        org.telegram.messenger.browser.Browser.openUrl(getParentActivity(), "https://bynkzq.ru/ota/plugins");
                    }
                });
        addNavigationCell(R.drawable.nk_m3_info, "Информация для разработчиков",
                "Промпт для нейросетей: как написать плагин",
                this::showPrompt);

        addHeader("Каталог");
        status = new TextView(context);
        status.setTextSize(14);
        status.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(8), AndroidUtilities.dp(16), AndroidUtilities.dp(8));
        status.setText("Загрузка каталога...");
        status.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        cards.addView(status, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        catalog = new LinearLayout(context);
        catalog.setOrientation(LinearLayout.VERTICAL);
        cards.addView(catalog, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        loadCatalog();
        return fragmentView;
    }


    private java.util.HashSet<String> installedPluginIds() {
        final java.util.HashSet<String> ids = new java.util.HashSet<>();
        if (getParentActivity() == null) {
            return ids;
        }
        final java.util.List<java.io.File> dirs = new java.util.ArrayList<>();
        final java.io.File ext = getParentActivity().getExternalFilesDir("plugins");
        if (ext != null) {
            dirs.add(ext);
        }
        dirs.add(new java.io.File(getParentActivity().getFilesDir(), "plugins"));
        for (final java.io.File dir : dirs) {
            final java.io.File[] files = dir.listFiles();
            if (files == null) {
                continue;
            }
            for (final java.io.File f : files) {
                if (!f.getName().endsWith(".py")) {
                    continue;
                }
                try {
                    final String text = new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
                    final java.util.regex.Matcher m = java.util.regex.Pattern.compile("PLUGIN_ID\\s*=\\s*[\"']([^\"']+)[\"']").matcher(text);
                    if (m.find()) {
                        ids.add(m.group(1));
                    }
                } catch (Throwable ignore) {
                }
            }
        }
        return ids;
    }

    private void loadCatalog() {
        new Thread(() -> {
            JSONArray arr = null;
            String err = null;
            try {
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(
                        BuildVars.NKGRAM_OTA_URL + "/api/v1/plugins").openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(20000);
                conn.setRequestMethod("GET");
                try {
                    int code = conn.getResponseCode();
                    java.io.InputStream in = code / 100 == 2 ? conn.getInputStream() : conn.getErrorStream();
                    StringBuilder sb = new StringBuilder();
                    if (in != null) {
                        try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(in, "UTF-8"))) {
                            String line;
                            while ((line = br.readLine()) != null) {
                                sb.append(line);
                            }
                        }
                    }
                    if (code / 100 != 2) {
                        err = "HTTP " + code;
                    } else {
                        arr = new JSONObject(sb.toString()).optJSONArray("plugins");
                    }
                } finally {
                    conn.disconnect();
                }
            } catch (Throwable t) {
                err = t.toString();
            }
            final JSONArray fa = arr;
            final String fe = err;
            AndroidUtilities.runOnUIThread(() -> {
                if (getParentActivity() == null) {
                    return;
                }
                if (fa == null) {
                    status.setText("Не удалось загрузить каталог: " + fe);
                    return;
                }
                if (fa.length() == 0) {
                    status.setText("Плагинов пока нет. Загрузите первый на bynkzq.ru/ota/plugins");
                    return;
                }
                status.setText("Плагинов в каталоге: " + fa.length());
                catalog.removeAllViews();
                final java.util.HashSet<String> installedIds = installedPluginIds();
                for (int i = 0; i < fa.length(); i++) {
                    final JSONObject p = fa.optJSONObject(i);
                    if (p == null) {
                        continue;
                    }
                    final int pid = p.optInt("id");
                    final LinearLayout row = new LinearLayout(getParentActivity());
                    row.setOrientation(LinearLayout.VERTICAL);
                    row.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(10), AndroidUtilities.dp(16), AndroidUtilities.dp(10));
                    final TextView title = new TextView(getParentActivity());
                    title.setText(p.optString("name") + "   v" + p.optString("version"));
                    title.setTextSize(17);
                    title.setTypeface(AndroidUtilities.bold());
                    title.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
                    row.addView(title);
                    final TextView meta = new TextView(getParentActivity());
                    meta.setText((p.optString("author").isEmpty() ? "—" : p.optString("author")) + " · скачиваний: " + p.optInt("downloads"));
                    meta.setTextSize(12);
                    meta.setAlpha(0.65f);
                    meta.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
                    row.addView(meta);
                    final TextView desc = new TextView(getParentActivity());
                    desc.setText(p.optString("description"));
                    desc.setTextSize(14);
                    desc.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
                    row.addView(desc);
                    final Button install = new Button(getParentActivity());
                    final boolean alreadyInstalled = installedIds.contains(p.optString("slug"));
                    install.setText(alreadyInstalled ? "Установлено" : "Установить");
                    install.setEnabled(!alreadyInstalled);
                    install.setOnClickListener(v -> {
                        install.setEnabled(false);
                        install.setText("Загрузка...");
                        NkgramPlugins.installFromUrl(getParentActivity(), BuildVars.NKGRAM_OTA_URL + "/api/v1/plugins/" + pid + "/download", msg -> {
                            if (msg != null && msg.startsWith("Установлено")) {
                                install.setText("Установлено");
                                install.setEnabled(false);
                            } else {
                                install.setEnabled(true);
                                install.setText("Установить");
                            }
                            showInstalled(msg);
                        });
                    });
                    row.addView(install);
                    catalog.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
                    final View sep = new View(getParentActivity());
                    sep.setBackgroundColor(0x22000000);
                    catalog.addView(sep, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1));
                }
            });
        }, "nkgram-plugin-store").start();
    }

    private void showInstalled(String msg) {
        if (getParentActivity() == null) {
            return;
        }
        if (msg != null && msg.startsWith("Установлено")) {
            new AlertDialog.Builder(getParentActivity())
                    .setTitle("Плагин установлен")
                    .setMessage("Чтобы применить плагин, перезапустите NKgram.")
                    .setPositiveButton("Запустить", (d, w) -> NkgramPlugins.restartApp(getParentActivity()))
                    .setNegativeButton("Позже", null)
                    .show();
        } else {
            new AlertDialog.Builder(getParentActivity())
                    .setTitle("Плагин")
                    .setMessage(msg)
                    .setPositiveButton("OK", null)
                    .show();
        }
    }

    private void showPrompt() {
        if (getParentActivity() == null) {
            return;
        }
        final TextView tv = new TextView(getParentActivity());
        tv.setText(PROMPT);
        tv.setTextSize(13);
        tv.setTextIsSelectable(true);
        tv.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(12), AndroidUtilities.dp(18), AndroidUtilities.dp(12));
        final ScrollView sv = new ScrollView(getParentActivity());
        sv.addView(tv);
        new AlertDialog.Builder(getParentActivity())
                .setTitle("Промпт для нейросетей")
                .setView(sv)
                .setPositiveButton("Закрыть", null)
                .setNeutralButton("Скопировать", (d, w) -> {
                    try {
                        ClipboardManager cm = (ClipboardManager) getParentActivity().getSystemService(Context.CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(ClipData.newPlainText("NKgram plugin prompt", PROMPT));
                        android.widget.Toast.makeText(getParentActivity(), "Промпт скопирован", android.widget.Toast.LENGTH_SHORT).show();
                    } catch (Throwable ignore) {
                    }
                })
                .show();
    }
}
