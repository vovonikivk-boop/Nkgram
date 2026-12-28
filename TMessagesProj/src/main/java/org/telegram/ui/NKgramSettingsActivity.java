package org.telegram.ui;

import android.content.Context;
import android.view.View;

import org.telegram.messenger.BuildVars;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.NkgramM3;

/**
 * NKgram: хаб настроек мода.
 * <p>
 * Здесь только навигация: сам хаб — это карта настроек, а не место для переключателей.
 * Всё оформление (пресеты «Классика» / Material 3, палитра, цвета системы, карточки чатов,
 * панель ввода) живёт в «Виде приложения», эффекты — в «Эффектах», и так далее.
 */
public class NKgramSettingsActivity extends NKgramSettingsBase {

    @Override
    public View createView(Context context) {
        buildSettingsView(context, LocaleController.getString(R.string.NKgramSettings));

        addHeader("Оформление");

        addNavigationCell(R.drawable.nk_m3_palette, "Студия оформления",
                "Готовые стили одним тапом: акцент, фоны, контраст, скругления и плотность",
                () -> presentFragment(new NKgramDesignStudioActivity()));

        addNavigationCell(R.drawable.nk_m3_tune, "Вид приложения",
                NkgramM3.enabled()
                        ? "Material 3, пресеты, палитра, карточки чатов, панель ввода, вкладки, свайпы"
                        : "Пресеты, палитра, карточки чатов, панель ввода, вкладки и свайпы",
                () -> presentFragment(new NKgramAppearanceActivity()));

        addInfo("Оформление разделено на два раздела: «Студия оформления» — готовые стили целиком, "
                + "«Вид приложения» — тонкая настройка пресета, палитры и геометрии.");

        addHeader("Содержимое");

        addNavigationCell(R.drawable.nk_m3_palette, "Персонализация",
                "Пузыри, анимации, градиенты, свои цвета и тени",
                () -> presentFragment(new NKgramPersonalizationActivity()));

        addNavigationCell(R.drawable.nk_m3_tune, "Папки",
                "Порядок папок, скрытие и свои фильтры",
                () -> presentFragment(new FiltersSetupActivity()));

        addNavigationCell(R.drawable.nk_m3_effects, "Эффекты и стекло",
                NkgramM3.enabled()
                        ? "В Material 3 отключено — доступно в «Классике»"
                        : "Размытие панелей и пузырей, тени, живое превью",
                () -> presentFragment(new NKgramEffectsActivity()));

        addNavigationCell(R.drawable.nk_m3_effects, "Motion Blur",
                "Направленное размытие при прокрутке, сила, качество, автотест FPS",
                () -> presentFragment(new NKgramMotionActivity()));

        addNavigationCell(R.drawable.nk_m3_tune, "Типографика",
                "Свой .ttf-шрифт и глобальный масштаб текста 80–150%",
                () -> presentFragment(new NKgramTypographyActivity()));

        addNavigationCell(R.drawable.nk_m3_shield, "Приватность",
                "Режим призрака, онлайн и печатает, удалённые сообщения",
                () -> presentFragment(new NKgramPrivacyActivity()));

        addHeader("Обновления");

        addNavigationCell(R.drawable.nk_m3_info, "Центр обновлений",
                "Версия " + BuildVars.BUILD_VERSION_STRING + " · OTA, скачать и установить",
                () -> presentFragment(new NkgramOtaActivity()));

        addInfo("Обновления приходят волнами по 10 человек. Скачивание — только при включённом VPN: "
                + "если VPN выключен, приложение предупредит и предложит его включить. Установка идёт "
                + "через системный установщик Android. Админ-панель — внутри экрана, по паролю.");

        addHeader("О программе");

        addNavigationCell(R.drawable.nk_m3_info, "Версия",
                "NKgram for Android " + BuildVars.BUILD_VERSION_STRING, null);

        addNavigationCell(R.drawable.nk_m3_info, "Telegram-канал",
                "@nkzqgram",
                () -> {
                    android.content.Context ctx = getParentActivity() != null ? getParentActivity() : getContext();
                    org.telegram.messenger.browser.Browser.openUrl(ctx, "https://t.me/nkzqgram");
                });

        addInfo("Некоторые настройки вступают в силу только после перезапуска приложения.");

        addNavigationCell(R.drawable.nk_m3_info, "Магазин плагинов",
                "Каталог Python-плагинов и установка в один тап",
                () -> presentFragment(new NKgramPluginStoreActivity()));

        addNavigationCell(R.drawable.nk_m3_effects, "Плагины (Python)",
                "Свои Python-плагины: дизайн, функции, команды",
                () -> {
                    final android.app.Activity parent = getParentActivity();
                    if (parent == null) {
                        return;
                    }
                    final String dir = org.telegram.messenger.NkgramPlugins.dirHint(parent);
                    final String info = org.telegram.messenger.NkgramPlugins.info();
                    new org.telegram.ui.ActionBar.AlertDialog.Builder(parent)
                            .setTitle("Python-плагины")
                            .setMessage(info + "\n\nПапка плагинов:\n" + (dir.isEmpty() ? "files/plugins" : dir))
                            .setPositiveButton("OK", null)
                            .setNeutralButton("Перезагрузить", (dialog, which) -> org.telegram.messenger.NkgramPlugins.reload())
                            .show();
                });

        return fragmentView;
    }

    private void showPluginStore(final android.app.Activity parent) {
        if (parent == null) {
            return;
        }
        new Thread(() -> {
            org.json.JSONArray arr = null;
            String err = null;
            try {
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(
                        org.telegram.messenger.BuildVars.NKGRAM_OTA_URL + "/api/v1/plugins").openConnection();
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
                        arr = new org.json.JSONObject(sb.toString()).optJSONArray("plugins");
                    }
                } finally {
                    conn.disconnect();
                }
            } catch (Throwable t) {
                err = t.toString();
            }
            final org.json.JSONArray fa = arr;
            final String fe = err;
            org.telegram.messenger.AndroidUtilities.runOnUIThread(() -> {
                if (parent.isFinishing()) {
                    return;
                }
                if (fa == null) {
                    new org.telegram.ui.ActionBar.AlertDialog.Builder(parent)
                            .setTitle("Магазин плагинов")
                            .setMessage("Не удалось загрузить каталог: " + fe)
                            .setPositiveButton("OK", null)
                            .show();
                    return;
                }
                final android.widget.LinearLayout list = new android.widget.LinearLayout(parent);
                list.setOrientation(android.widget.LinearLayout.VERTICAL);
                final int pad = org.telegram.messenger.AndroidUtilities.dp(16);
                list.setPadding(pad, pad, pad, pad);
                if (fa.length() == 0) {
                    android.widget.TextView empty = new android.widget.TextView(parent);
                    empty.setText("Плагинов пока нет. Загрузите первый на bynkzq.ru/ota/plugins");
                    empty.setTextSize(15);
                    list.addView(empty);
                }
                for (int i = 0; i < fa.length(); i++) {
                    final org.json.JSONObject p = fa.optJSONObject(i);
                    if (p == null) {
                        continue;
                    }
                    final int pid = p.optInt("id");
                    android.widget.LinearLayout row = new android.widget.LinearLayout(parent);
                    row.setOrientation(android.widget.LinearLayout.VERTICAL);
                    android.widget.TextView title = new android.widget.TextView(parent);
                    title.setText(p.optString("name") + "  v" + p.optString("version"));
                    title.setTextSize(17);
                    title.setTypeface(org.telegram.messenger.AndroidUtilities.bold());
                    row.addView(title);
                    android.widget.TextView meta = new android.widget.TextView(parent);
                    meta.setText((p.optString("author").isEmpty() ? "—" : p.optString("author")) + " · скачиваний: " + p.optInt("downloads"));
                    meta.setTextSize(12);
                    meta.setAlpha(0.65f);
                    row.addView(meta);
                    android.widget.TextView desc = new android.widget.TextView(parent);
                    desc.setText(p.optString("description"));
                    desc.setTextSize(14);
                    row.addView(desc);
                    final android.widget.Button install = new android.widget.Button(parent);
                    install.setText("Установить");
                    install.setOnClickListener(v -> {
                        install.setEnabled(false);
                        install.setText("Загрузка...");
                        org.telegram.messenger.NkgramPlugins.installFromUrl(parent,
                                org.telegram.messenger.BuildVars.NKGRAM_OTA_URL + "/api/v1/plugins/" + pid + "/download",
                                msg -> {
                                    install.setEnabled(true);
                                    install.setText("Установить");
                                    android.widget.Toast.makeText(parent, msg, android.widget.Toast.LENGTH_LONG).show();
                                });
                    });
                    row.addView(install);
                    android.view.View sep = new android.view.View(parent);
                    sep.setBackgroundColor(0x22000000);
                    android.widget.LinearLayout.LayoutParams slp = new android.widget.LinearLayout.LayoutParams(
                            android.widget.LinearLayout.LayoutParams.MATCH_PARENT, org.telegram.messenger.AndroidUtilities.dp(1));
                    slp.topMargin = org.telegram.messenger.AndroidUtilities.dp(10);
                    slp.bottomMargin = org.telegram.messenger.AndroidUtilities.dp(10);
                    list.addView(sep, slp);
                    list.addView(row, new android.widget.LinearLayout.LayoutParams(
                            android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
                }
                android.widget.ScrollView scroll = new android.widget.ScrollView(parent);
                scroll.addView(list);
                new org.telegram.ui.ActionBar.AlertDialog.Builder(parent)
                        .setTitle("Магазин плагинов")
                        .setView(scroll)
                        .setPositiveButton("Закрыть", null)
                        .show();
            });
        }, "nkgram-plugin-store").start();
    }
}
