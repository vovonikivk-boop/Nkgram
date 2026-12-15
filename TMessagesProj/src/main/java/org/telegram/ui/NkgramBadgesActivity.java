/*
 * NKgram: админ-экран «Значки».
 *
 * Здесь админ выбирает картинку значка, задаёт ему имя и описание (описание
 * потом показывается в нижней карточке, когда по значку тапнули), а затем
 * выдаёт значок человеку по username. Список значков приходит с нашего
 * сервера — тот же, что раздаёт обновления.
 */

package org.telegram.ui;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.NkgramBadges;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;

public class NkgramBadgesActivity extends NKgramSettingsBase {

    private static final int REQ_PICK_ICON = 7901;
    /** Сервер не принимает значки больше 4 МиБ — проверяем до отправки. */
    private static final int MAX_ICON_BYTES = 4 * 1024 * 1024;

    /** Значок с сервера (в админке он же пункт списка). */
    private static class Item {
        int id;
        String name;
    }

    private static class Assignment {
        String username;
        int badgeId;
        String badgeName;
    }

    private final ArrayList<Item> items = new ArrayList<>();
    private final ArrayList<Assignment> assignments = new ArrayList<>();

    private EditText usernameInput;
    private ValueRow statusRow;
    private LinearLayout assignmentsBox;

    @Override
    public View createView(android.content.Context context) {
        buildSettingsView(context, "Значки");

        if (!NkgramOtaActivity.isAdminUnlocked() || NkgramOtaActivity.adminPassword().isEmpty()) {
            addHeader("Админ-панель");
            addInfo("Сначала войдите в админ-панель обновлений: NKgram → Обновления → "
                    + "Войти в админ-панель. Пароль один и для обновлений, и для значков.");
            return fragmentView;
        }

        addHeader("Выдать значок");
        usernameInput = addInput("username получателя, например durov", "", false, false);
        addInfo("Значок виден всем, у кого стоит NKgram: он рисуется справа от ника "
                + "в списке чатов, в шапке, в профиле и в сообщениях. У человека должен быть "
                + "публичный username — по нему сервер и находит получателя.");

        // Загрузка нового значка — выше списка, как и просили: сначала «создать»,
        // ниже — выбрать из того, что уже есть на сервере.
        addSettingsCell("Загрузить новый значок", "картинка · имя · описание", this::pickIcon);
        addSettingsCell("Список значков с сервера", "выбрать и выдать", this::pickBadge);
        addSettingsCell("Удалить значок", "с сервера и у всех сразу", this::deleteBadge);
        addSettingsCell("Обновить список", "запросить сервер заново", this::load);

        addHeader("Выданы значки");
        statusRow = addSettingsCell("Состояние", "обновляю…", this::load);

        assignmentsBox = new LinearLayout(ctx);
        assignmentsBox.setOrientation(LinearLayout.VERTICAL);
        cards.addView(assignmentsBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addInfo("Описание значка задаётся при загрузке и показывается внизу экрана, "
                + "когда по значку нажимают.");

        load();
        return fragmentView;
    }

    /* ============================ Список с сервера ============================ */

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
                json = NkgramBadges.adminBadges(password);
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
        assignments.clear();
        if (json != null) {
            final JSONArray badges = json.optJSONArray("badges");
            if (badges != null) {
                for (int i = 0; i < badges.length(); i++) {
                    final JSONObject item = badges.optJSONObject(i);
                    if (item == null) {
                        continue;
                    }
                    final Item entry = new Item();
                    entry.id = item.optInt("id", 0);
                    entry.name = item.optString("name", "значок " + entry.id);
                    if (entry.id > 0) {
                        items.add(entry);
                    }
                }
            }
            final JSONArray assigned = json.optJSONArray("assignments");
            if (assigned != null) {
                for (int i = 0; i < assigned.length(); i++) {
                    final JSONObject item = assigned.optJSONObject(i);
                    if (item == null) {
                        continue;
                    }
                    final Assignment entry = new Assignment();
                    entry.username = item.optString("username", "");
                    entry.badgeId = item.optInt("badge_id", 0);
                    entry.badgeName = item.optString("badge_name", "");
                    if (!entry.username.isEmpty()) {
                        assignments.add(entry);
                    }
                }
            }
        }

        if (statusRow != null) {
            statusRow.setTextAndValue("Состояние", error != null
                    ? "ошибка: " + error
                    : items.size() + " значков · выдано " + assignments.size(), true);
        }
        rebuildAssignments();
    }

    private void rebuildAssignments() {
        if (assignmentsBox == null) {
            return;
        }
        assignmentsBox.removeAllViews();
        if (assignments.isEmpty()) {
            final TextView empty = new TextView(ctx);
            empty.setText("Пока никому не выдан ни один значок.");
            empty.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 14);
            empty.setTextColor(NkgramM3Colors.onSurfaceVariant());
            empty.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(14), AndroidUtilities.dp(20), AndroidUtilities.dp(14));
            assignmentsBox.addView(empty, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            return;
        }
        for (int i = 0; i < assignments.size(); i++) {
            final Assignment assignment = assignments.get(i);
            final String value = assignment.badgeName.isEmpty()
                    ? "значок #" + assignment.badgeId
                    : assignment.badgeName;
            addAssignmentRow("@" + assignment.username, value, assignment);
        }
    }

    private void addAssignmentRow(String title, String value, final Assignment assignment) {
        final Runnable action = () -> confirmUnassign(assignment);
        if (NkgramM3.enabled()) {
            final M3Row row = new M3Row(ctx, 0, title, value, true);
            row.setOnClickListener(v -> action.run());
            assignmentsBox.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            return;
        }
        final TextSettingsCell cell = new TextSettingsCell(ctx);
        cell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        cell.setTextAndValue(title, value, true);
        cell.setOnClickListener(v -> action.run());
        assignmentsBox.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    /** Поле ввода в стиле остальных NKgram-экранов (в базе такого нет). */
    private EditText addInput(String hint, String value, boolean numeric, boolean multiline) {
        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(10), AndroidUtilities.dp(20), AndroidUtilities.dp(10));
        box.setBackground(NkgramM3.shape(NkgramM3Colors.surfaceContainer(), 18));

        final EditText input = new EditText(ctx);
        input.setHint(hint);
        input.setText(value);
        input.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        input.setTextColor(NkgramM3Colors.onSurface());
        input.setHintTextColor(NkgramM3Colors.onSurfaceVariant());
        input.setBackground(null);
        input.setPadding(0, AndroidUtilities.dp(2), 0, AndroidUtilities.dp(2));

        if (multiline) {
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            input.setMinLines(3);
            input.setGravity(Gravity.TOP | Gravity.START);
        } else if (numeric) {
            input.setInputType(InputType.TYPE_CLASS_NUMBER);
            input.setSingleLine(true);
        } else {
            input.setInputType(InputType.TYPE_CLASS_TEXT);
            input.setSingleLine(true);
        }

        box.addView(input, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        cards.addView(box, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return input;
    }

    private void confirmUnassign(final Assignment assignment) {
        if (getParentActivity() == null) {
            return;
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle("Снять значок?");
        builder.setMessage("У @" + assignment.username + " больше не будет значка «"
                + assignment.badgeName + "».");
        builder.setPositiveButton("Снять", (d, w) -> unassign(assignment.username));
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private void unassign(final String username) {
        final String password = NkgramOtaActivity.adminPassword();
        Utilities.globalQueue.postRunnable(() -> {
            String error = null;
            try {
                NkgramBadges.adminUnassign(password, username);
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
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip, "Ошибка: " + failure).show();
                } else {
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                            "Значок снят у @" + username).show();
                }
                NkgramBadges.refresh(true);
                load();
            });
        });
    }

    /* ============================ Выдача ============================ */

    private void pickBadge() {
        if (getParentActivity() == null) {
            return;
        }
        final String username = text(usernameInput);
        if (username.isEmpty()) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                    "Укажите username получателя").show();
            return;
        }
        if (items.isEmpty()) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                    "На сервере ещё нет значков — сначала загрузите").show();
            return;
        }
        final String[] names = new String[items.size()];
        for (int i = 0; i < items.size(); i++) {
            names[i] = items.get(i).name;
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle("Значок для @" + normalizeUsername(username));
        builder.setItems(names, (dialog, which) -> assign(username, items.get(which)));
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private void assign(final String username, final Item item) {
        if (getParentActivity() == null) {
            return;
        }
        final String password = NkgramOtaActivity.adminPassword();
        final String normalized = normalizeUsername(username);
        Utilities.globalQueue.postRunnable(() -> {
            String error = null;
            try {
                NkgramBadges.adminAssign(password, normalized, item.id);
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
                            "«" + item.name + "» выдан @" + normalized).show();
                }
                NkgramBadges.refresh(true);
                load();
            });
        });
    }

    /* ============================ Удаление значка ============================ */

    private void deleteBadge() {
        if (getParentActivity() == null) {
            return;
        }
        if (items.isEmpty()) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                    "На сервере ещё нет значков").show();
            return;
        }
        final String[] names = new String[items.size()];
        for (int i = 0; i < items.size(); i++) {
            names[i] = items.get(i).name;
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle("Удалить значок");
        builder.setItems(names, (dialog, which) -> confirmDeleteBadge(items.get(which)));
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private void confirmDeleteBadge(final Item item) {
        if (getParentActivity() == null) {
            return;
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle("Удалить «" + item.name + "»?");
        builder.setMessage("Значок исчезнет у всех, кому он выдан, и картинка удалится с сервера.");
        builder.setPositiveButton("Удалить", (d, w) -> deleteBadge(item));
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private void deleteBadge(final Item item) {
        final String password = NkgramOtaActivity.adminPassword();
        Utilities.globalQueue.postRunnable(() -> {
            String error = null;
            try {
                NkgramBadges.adminDelete(password, item.id);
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
                            "«" + item.name + "» удалён").show();
                }
                NkgramBadges.refresh(true);
                load();
            });
        });
    }

    /* ============================ Загрузка значка ============================ */

    private void pickIcon() {
        try {
            final Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.setType("image/*");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(Intent.createChooser(intent, "Картинка значка"), REQ_PICK_ICON);
        } catch (Throwable t) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                    "Не нашлось файлового менеджера").show();
        }
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        super.onActivityResultFragment(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_ICON || resultCode != Activity.RESULT_OK
                || data == null || data.getData() == null) {
            return;
        }
        final Uri uri = data.getData();
        final String fileName = queryFileName(uri);
        Utilities.globalQueue.postRunnable(() -> {
            byte[] bytes = null;
            String error = null;
            try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
                if (in == null) {
                    throw new IllegalStateException("не удалось прочитать файл");
                }
                final ByteArrayOutputStream out = new ByteArrayOutputStream();
                final byte[] buffer = new byte[32 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    if (out.size() > MAX_ICON_BYTES) {
                        throw new IllegalStateException("картинка больше 4 МиБ");
                    }
                }
                bytes = out.toByteArray();
            } catch (Throwable t) {
                FileLog.e(t);
                error = t.getMessage() == null ? "не удалось прочитать файл" : t.getMessage();
            }
            final byte[] payload = bytes;
            final String failure = error;
            AndroidUtilities.runOnUIThread(() -> {
                if (getParentActivity() == null) {
                    return;
                }
                if (failure != null || payload == null) {
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                            "Не удалось открыть картинку: " + failure).show();
                } else {
                    askBadgeDetails(payload, fileName);
                }
            });
        });
    }

    private void askBadgeDetails(final byte[] data, final String fileName) {
        if (getParentActivity() == null) {
            return;
        }
        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(8), AndroidUtilities.dp(20), AndroidUtilities.dp(8));

        final EditText nameInput = new EditText(ctx);
        nameInput.setHint("Название значка");
        nameInput.setSingleLine(true);
        nameInput.setTextColor(NkgramM3Colors.onSurface());
        nameInput.setHintTextColor(NkgramM3Colors.onSurfaceVariant());
        box.addView(nameInput, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final EditText descriptionInput = new EditText(ctx);
        descriptionInput.setHint("Описание: что значит значок");
        descriptionInput.setMinLines(3);
        descriptionInput.setTextColor(NkgramM3Colors.onSurface());
        descriptionInput.setHintTextColor(NkgramM3Colors.onSurfaceVariant());
        box.addView(descriptionInput, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle("Новый значок");
        builder.setView(box);
        builder.setPositiveButton("Загрузить", (d, w) -> {
            final String name = nameInput.getText().toString().trim();
            final String description = descriptionInput.getText().toString().trim();
            if (name.isEmpty()) {
                BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                        "Укажите название значка").show();
                return;
            }
            uploadBadge(name, description, data, fileName);
        });
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private void uploadBadge(final String name, final String description,
                             final byte[] data, final String fileName) {
        if (getParentActivity() == null) {
            return;
        }
        final AlertDialog progress = new AlertDialog.Builder(getParentActivity())
                .setMessage("Загружаю значок…")
                .create();
        progress.setCancelable(false);
        progress.show();

        final String password = NkgramOtaActivity.adminPassword();
        Utilities.globalQueue.postRunnable(() -> {
            String error = null;
            try {
                NkgramBadges.adminCreate(password, name, description, data, fileName);
            } catch (Throwable t) {
                FileLog.e(t);
                error = t.getMessage();
            }
            final String failure = error;
            AndroidUtilities.runOnUIThread(() -> {
                try {
                    progress.dismiss();
                } catch (Throwable ignore) {
                }
                if (getParentActivity() == null) {
                    return;
                }
                if (failure != null) {
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                            "Не удалось: " + failure).show();
                } else {
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                            "Значок «" + name + "» загружен").show();
                }
                NkgramBadges.refresh(true);
                load();
            });
        });
    }

    /* ============================ Мелочи ============================ */

    private static String normalizeUsername(String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase();
        for (String prefix : new String[]{"https://", "http://", "www.", "t.me/", "telegram.me/"}) {
            if (value.startsWith(prefix)) {
                value = value.substring(prefix.length());
            }
        }
        value = value.replace("/", "").replace("@", "").trim();
        return value;
    }

    private static String text(EditText input) {
        return input == null || input.getText() == null ? "" : input.getText().toString().trim();
    }

    private String queryFileName(Uri uri) {
        try (Cursor cursor = ctx.getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                final int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    final String name = cursor.getString(index);
                    if (name != null && !name.isEmpty()) {
                        return name;
                    }
                }
            }
        } catch (Throwable ignore) {
        }
        return "badge.png";
    }

    @Override
    public void onResume() {
        super.onResume();
        if (usernameInput != null) {
            load();
        }
    }
}
