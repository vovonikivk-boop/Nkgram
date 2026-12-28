/*
 * NKgram: админ-экран «Логи вылетов».
 *
 * Каждая строка — один вылет: username, причина и время. По нажатию видно
 * стек, версию, модель устройства и можно оставить комментарий. Комментарий
 * уезжает на сервер и показывается человеку в приложении при следующем
 * запуске («К вашему крашу добавлен комментарий»).
 */

package org.telegram.ui;

import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.NkgramCrashAdmin;
import org.telegram.messenger.NkgramCrashReporter;
import org.telegram.messenger.NkgramOta;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;

public class NkgramCrashLogsActivity extends NKgramSettingsBase {

    /** Сколько последних отчётов показываем: больше в телефоне всё равно не просмотреть. */
    private static final int LIMIT = 200;

    private static class Crash {
        int id;
        String username = "";
        String reason = "";
        String stack = "";
        String versionName = "";
        int versionCode;
        String device = "";
        String brand = "";
        String model = "";
        int sdk;
        long createdAt;
        String comment = "";
    }

    private final ArrayList<Crash> items = new ArrayList<>();
    private ValueRow statusRow;
    private LinearLayout listBox;

    @Override
    public View createView(android.content.Context context) {
        buildSettingsView(context, "Логи вылетов");

        if (!NkgramOtaActivity.isAdminUnlocked() || NkgramOtaActivity.adminPassword().isEmpty()) {
            addHeader("Админ-панель");
            addInfo("Сначала войдите в админ-панель обновлений: NKgram → Обновления → "
                    + "Войти в админ-панель. Пароль один для обновлений, значков и логов вылетов.");
            return fragmentView;
        }

        addHeader("Логи вылетов");
        statusRow = addSettingsCell("Состояние", "обновляю…", this::load);
        addSettingsCell("Обновить список", "запросить сервер заново", this::load);
        addSettingsCell("Очистить все логи", "удалить всё с сервера", this::confirmClear);
        addSettingsCell("Отправить тестовый отчёт", "проверить доставку и комментарий",
                this::sendTestReport);
        addInfo("Строка списка — один вылет: «@username — причина». По нажатию открывается стек, "
                + "версия и модель устройства. Комментарий увидит только владелец этого устройства: "
                + "он появится у него при следующем запуске приложения.");

        listBox = new LinearLayout(ctx);
        listBox.setOrientation(LinearLayout.VERTICAL);
        cards.startCard();
        cards.addView(listBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        load();
        return fragmentView;
    }

    /* ============================ Загрузка ============================ */

    private void load() {
        if (getParentActivity() == null) {
            return;
        }
        final String password = NkgramOtaActivity.adminPassword();
        if (password.isEmpty()) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            JSONObject json = null;
            String error = null;
            try {
                json = NkgramCrashAdmin.list(password, LIMIT);
            } catch (Throwable t) {
                FileLog.e(t);
                error = t.getMessage() == null ? "нет связи" : t.getMessage();
            }
            final JSONObject result = json;
            final String failure = error;
            AndroidUtilities.runOnUIThread(() -> applyLoaded(result, failure));
        });
    }

    private void applyLoaded(JSONObject json, String error) {
        if (getParentActivity() == null) {
            return;
        }
        items.clear();
        if (json != null) {
            final JSONArray array = json.optJSONArray("crashes");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    final JSONObject item = array.optJSONObject(i);
                    if (item == null) {
                        continue;
                    }
                    final Crash crash = new Crash();
                    crash.id = item.optInt("id", 0);
                    crash.username = item.optString("username", "");
                    crash.reason = item.optString("reason", "");
                    crash.stack = item.optString("stack", "");
                    crash.versionName = item.optString("version_name", "");
                    crash.versionCode = item.optInt("version_code", 0);
                    crash.device = item.optString("device", "");
                    crash.brand = item.optString("brand", "");
                    crash.model = item.optString("model", "");
                    crash.sdk = item.optInt("sdk", 0);
                    crash.createdAt = item.optLong("created_at", 0);
                    crash.comment = item.optString("comment", "");
                    if (crash.id > 0) {
                        items.add(crash);
                    }
                }
            }
        }

        if (statusRow != null) {
            statusRow.setTextAndValue("Состояние", error != null
                    ? "ошибка: " + error
                    : items.size() + " вылетов", true);
        }
        rebuildList();
    }

    private void rebuildList() {
        if (listBox == null) {
            return;
        }
        listBox.removeAllViews();
        if (items.isEmpty()) {
            final TextView empty = new TextView(ctx);
            empty.setText("Вылетов пока нет — это хорошая новость.");
            empty.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            empty.setTextColor(NkgramM3Colors.onSurfaceVariant());
            empty.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(14),
                    AndroidUtilities.dp(20), AndroidUtilities.dp(14));
            listBox.addView(empty, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            addCrashRow(items.get(i));
        }
    }

    private void addCrashRow(final Crash crash) {
        final String title = crashTitle(crash);
        final String value = crashValue(crash);
        final Runnable action = () -> showCrash(crash);
        if (NkgramM3.enabled()) {
            final M3Row row = new M3Row(ctx, 0, title, value, true);
            row.setOnClickListener(v -> action.run());
            listBox.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            return;
        }
        final TextSettingsCell cell = new TextSettingsCell(ctx);
        cell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        cell.setTextAndValue(title, value, true);
        cell.setOnClickListener(v -> action.run());
        listBox.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    /** «@username — причина вылета», как просили: ник, затем причина. */
    private static String crashTitle(Crash crash) {
        String who = crash.username == null ? "" : crash.username.trim();
        if (who.isEmpty()) {
            who = crash.device == null || crash.device.isEmpty()
                    ? "без ника" : "device " + crash.device.substring(0, Math.min(8, crash.device.length()));
        } else if (!who.startsWith("@")) {
            who = "@" + who;
        }
        final String reason = crash.reason == null || crash.reason.isEmpty() ? "неизвестная ошибка" : crash.reason;
        return who + " — " + reason;
    }

    private static String crashValue(Crash crash) {
        final StringBuilder sb = new StringBuilder();
        if (crash.comment != null && !crash.comment.isEmpty()) {
            sb.append("💬 комментарий · ");
        }
        if (crash.versionName != null && !crash.versionName.isEmpty()) {
            sb.append("v").append(crash.versionName);
        } else if (crash.versionCode > 0) {
            sb.append("код ").append(crash.versionCode);
        }
        final String time = NkgramOta.formatWaveTime(crash.createdAt);
        if (!time.isEmpty()) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(time);
        }
        return sb.toString();
    }

    /* ============================ Карточка вылета ============================ */

    private void showCrash(final Crash crash) {
        if (getParentActivity() == null) {
            return;
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle(crashTitle(crash));
        builder.setMessage(buildDetails(crash));
        builder.setPositiveButton("Комментарий", (d, w) -> askComment(crash));
        builder.setNeutralButton("Удалить", (d, w) -> confirmDelete(crash));
        builder.setNegativeButton("Закрыть", null);
        showDialog(builder.create());
    }

    private static String buildDetails(Crash crash) {
        final StringBuilder sb = new StringBuilder();
        final String stack = crash.stack == null ? "" : crash.stack.trim();
        if (!stack.isEmpty()) {
            sb.append(stack);
        } else {
            sb.append(crash.reason == null ? "" : crash.reason);
        }
        sb.append("\n\n");
        if (crash.versionName != null && !crash.versionName.isEmpty()) {
            sb.append("версия: ").append(crash.versionName)
                    .append(" (").append(crash.versionCode).append(")\n");
        }
        final String device = ((crash.brand == null ? "" : crash.brand) + " "
                + (crash.model == null ? "" : crash.model)).trim();
        if (!device.isEmpty()) {
            sb.append("устройство: ").append(device);
            if (crash.sdk > 0) {
                sb.append(" · Android ").append(crash.sdk);
            }
            sb.append('\n');
        }
        if (crash.comment != null && !crash.comment.isEmpty()) {
            sb.append("\nкомментарий: ").append(crash.comment);
        }
        return sb.toString();
    }

    /* ============================ Комментарий ============================ */

    private void askComment(final Crash crash) {
        if (getParentActivity() == null) {
            return;
        }
        final EditText input = new EditText(ctx);
        input.setHint("Что сделать пользователю или что уже исправлено");
        input.setText(crash.comment == null ? "" : crash.comment);
        input.setSelection(input.getText().length());
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(3);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setTextColor(NkgramM3Colors.onSurface());
        input.setHintTextColor(NkgramM3Colors.onSurfaceVariant());
        input.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(8),
                AndroidUtilities.dp(16), AndroidUtilities.dp(8));

        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle("Комментарий к вылету");
        builder.setView(input);
        builder.setMessage("Пользователь увидит этот текст при следующем запуске приложения. "
                + "Пустое поле — убрать комментарий.");
        builder.setPositiveButton("Сохранить", (d, w) -> saveComment(crash, input.getText().toString().trim()));
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private void saveComment(final Crash crash, final String comment) {
        final String password = NkgramOtaActivity.adminPassword();
        Utilities.globalQueue.postRunnable(() -> {
            String error = null;
            try {
                NkgramCrashAdmin.setComment(password, crash.id, comment);
            } catch (Throwable t) {
                FileLog.e(t);
                error = t.getMessage();
            }
            final String failure = error;
            AndroidUtilities.runOnUIThread(() -> {
                if (getParentActivity() == null) {
                    return;
                }
                if (failure != null) {
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                            "Не удалось: " + failure).show();
                } else {
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                            comment.isEmpty() ? "Комментарий убран" : "Комментарий сохранён").show();
                }
                load();
            });
        });
    }

    /* ============================ Удаление ============================ */

    private void confirmDelete(final Crash crash) {
        if (getParentActivity() == null) {
            return;
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle("Удалить отчёт?");
        builder.setMessage(crashTitle(crash));
        builder.setPositiveButton("Удалить", (d, w) -> delete(crash));
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private void delete(final Crash crash) {
        final String password = NkgramOtaActivity.adminPassword();
        Utilities.globalQueue.postRunnable(() -> {
            String error = null;
            try {
                NkgramCrashAdmin.delete(password, crash.id);
            } catch (Throwable t) {
                FileLog.e(t);
                error = t.getMessage();
            }
            final String failure = error;
            AndroidUtilities.runOnUIThread(() -> {
                if (getParentActivity() == null) {
                    return;
                }
                if (failure != null) {
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                            "Не удалось: " + failure).show();
                }
                load();
            });
        });
    }

    private void confirmClear() {
        if (getParentActivity() == null) {
            return;
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle("Очистить все логи?");
        builder.setMessage("Все отчёты о вылетах будут удалены с сервера. Комментарии тоже.");
        builder.setPositiveButton("Очистить", (d, w) -> clear());
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private void clear() {
        final String password = NkgramOtaActivity.adminPassword();
        Utilities.globalQueue.postRunnable(() -> {
            String error = null;
            try {
                NkgramCrashAdmin.clear(password);
            } catch (Throwable t) {
                FileLog.e(t);
                error = t.getMessage();
            }
            final String failure = error;
            AndroidUtilities.runOnUIThread(() -> {
                if (getParentActivity() == null) {
                    return;
                }
                if (failure != null) {
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                            "Не удалось: " + failure).show();
                } else {
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                            "Логи очищены").show();
                }
                load();
            });
        });
    }

    /* ============================ Тестовый отчёт ============================ */

    /**
     * Отправляет отчёт «как с вылета», чтобы проверить всю цепочку, не роняя
     * приложение: он появится в этом же списке, к нему можно оставить
     * комментарий и увидеть его в приложении при следующем запуске.
     */
    private void sendTestReport() {
        if (getParentActivity() == null) {
            return;
        }
        NkgramCrashReporter.sendTestReport();
        BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                "Тестовый отчёт отправляется: список обновится через пару секунд").show();
        AndroidUtilities.runOnUIThread(this::load, 3000);
    }

    @Override
    public void onResume() {
        super.onResume();
        if (statusRow != null) {
            load();
        }
    }
}
