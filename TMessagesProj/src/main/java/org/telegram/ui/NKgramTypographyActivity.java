package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.NkgramTypography;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Locale;

/**
 * NKgram: «Типографика».
 * <p>
 * Пользователь выбирает .ttf через системный SAF-пикер, файл копируется во
 * внутреннее хранилище и подставляется вместо штатных шрифтов интерфейса.
 * Второй блок — глобальный масштаб текста 80–150%: он применяется к настройкам,
 * меню, диалогам и кнопкам, а для полного эффекта интерфейс перезапускается.
 */
public class NKgramTypographyActivity extends NKgramSettingsBase {

    private static final int REQUEST_PICK_FONT = 7401;
    private static final String FONT_FILE_NAME = "nkgram_custom_font.ttf";
    private static final String[] FONT_WEIGHT_NAMES = new String[]{"Обычная", "Плотная", "Жирная"};

    private ValueRow fontCell;

    @Override
    public View createView(Context context) {
        buildSettingsView(context, "Типографика");

        addHeader("Шрифт интерфейса");

        fontCell = addSettingsCell("Свой шрифт", fontLabel(), this::pickFont);
        addSettingsCell("Сбросить шрифт", "Системный", this::resetFont);

        addInfo("Поддерживаются файлы .ttf и .otf. Шрифт применяется к заголовкам, меню, "
                + "настройкам и диалогам. После загрузки интерфейс нужно перезапустить: "
                + "шрифты кэшируются во вьюхах.");

        addHeader("Размер текста");

        addIntSlider("Масштаб текста, %", SharedConfig.nkgramTextScalePercent(),
                80, 150, value -> {
                    SharedConfig.nkgram_text_scale = Math.round(value);
                    SharedConfig.saveNkgramStyle();
                    // пересчитываем dp-текст в текущем экране и превью
                    if (cards != null) {
                        cards.post(() -> NkgramTypography.applyToTree(cards, true));
                    }
                });

        final FrameLayout previewContainer = new FrameLayout(context);
        previewContainer.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        final TextView previewView = new TextView(context);
        previewView.setText("Пример текста NKgram · 12345");
        previewView.setTextSize(16);
        previewView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        previewView.setGravity(Gravity.CENTER_VERTICAL);
        previewView.setPadding(dp(18), dp(14), dp(18), dp(14));
        previewContainer.addView(previewView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        cards.addView(previewContainer, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addInfo("Масштаб влияет на меню, настройки и кнопки. Для sp-текста дополнительно "
                + "применяется системный fontScale, для dp-текста — собственный пересчёт.");

        /*
         * NKgram: насыщенность шрифта. Штатный rmedium заменяется на Roboto ExtraBold —
         * почти весь «жирный» текст в клиенте (имена чатов, заголовки, кнопки, счётчики)
         * идёт через один и тот же AndroidUtilities.bold(), поэтому одного маппинга хватает.
         */
        addHeader("Насыщенность");

        addChoiceCell("Насыщенность шрифта", FONT_WEIGHT_NAMES, SharedConfig.nkgram_font_weight, which -> {
            SharedConfig.nkgram_font_weight = which;
            SharedConfig.saveNkgramStyle();
            NkgramTypography.invalidate();
            if (cards != null) {
                cards.post(() -> NkgramTypography.applyToTree(cards, false));
            }
        });

        addInfo("«Плотная» поднимает все жирные места интерфейса — имена чатов, заголовки, "
                + "кнопки, счётчики — до Roboto ExtraBold. «Жирная» дополнительно утяжеляет "
                + "превью и время в списке чатов. Цифры, код и моноширинные шрифты не трогаются, "
                + "чтобы таблицы не «плыли». Чтобы шрифт обновился во всём приложении, нажмите "
                + "«Применить и перезапустить» ниже.");

        addSettingsCell("Применить и перезапустить", "Перезапуск интерфейса",
                this::recreateParentActivity);

        addInfo("Если шрифт повреждён или удалён, приложение автоматически вернётся к системному — "
                + "без падений и «квадратиков».");

        return fragmentView;
    }

    /* ============================ SAF ============================ */

    private void pickFont() {
        if (getParentActivity() == null) {
            return;
        }
        final Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "font/ttf", "font/otf", "application/x-font-ttf", "application/octet-stream"
        });
        try {
            startActivityForResult(intent, REQUEST_PICK_FONT);
        } catch (Throwable e) {
            FileLog.e("NKgramTypography: cannot open picker", e);
            showMessage("Не удалось открыть выбор файла", "Попробуйте другой файловый менеджер.");
        }
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        super.onActivityResultFragment(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_FONT || resultCode != Activity.RESULT_OK
                || data == null || data.getData() == null) {
            return;
        }
        final Uri uri = data.getData();
        final String displayName = queryDisplayName(uri);
        if (displayName == null || !isFontFile(displayName)) {
            showMessage("Нужен файл шрифта", "Выберите файл с расширением .ttf или .otf.");
            return;
        }
        importFont(uri, displayName);
    }

    private void importFont(Uri uri, String displayName) {
        final Context context = ApplicationLoader.applicationContext;
        if (context == null) {
            return;
        }
        final File target = new File(context.getFilesDir(), FONT_FILE_NAME);
        Utilities.globalQueue.postRunnable(() -> {
            boolean success = false;
            try (InputStream in = context.getContentResolver().openInputStream(uri);
                 FileOutputStream out = new FileOutputStream(target)) {
                if (in != null) {
                    final byte[] buffer = new byte[8192];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                    out.flush();
                    success = target.isFile() && target.length() > 0;
                }
            } catch (Throwable e) {
                FileLog.e("NKgramTypography: cannot copy font", e);
            }
            if (!success) {
                target.delete();
            }
            final boolean result = success;
            AndroidUtilities.runOnUIThread(() -> {
                if (result) {
                    SharedConfig.nkgram_custom_font_path = target.getAbsolutePath();
                    SharedConfig.nkgram_custom_font_name = displayName;
                    SharedConfig.saveNkgramStyle();
                    NkgramTypography.invalidate();
                    AndroidUtilities.mediumTypeface = null;
                    if (fontCell != null) {
                        fontCell.setTextAndValue("Свой шрифт", displayName, true);
                    }
                    if (cards != null) {
                        cards.post(() -> NkgramTypography.applyToTree(cards, true));
                    }
                    showRestartDialog("Шрифт загружен", "Перезапустить интерфейс сейчас?");
                } else {
                    showMessage("Не удалось загрузить шрифт",
                            "Файл повреждён или недоступен для чтения.");
                }
            });
        });
    }

    private void resetFont() {
        final String path = SharedConfig.nkgram_custom_font_path;
        if (path != null && !path.isEmpty()) {
            final String filesDir = ApplicationLoader.applicationContext != null
                    ? ApplicationLoader.applicationContext.getFilesDir().getAbsolutePath() : "";
            if (path.startsWith(filesDir)) {
                try {
                    new File(path).delete();
                } catch (Throwable e) {
                    FileLog.e(e);
                }
            }
        }
        SharedConfig.nkgram_custom_font_path = "";
        SharedConfig.nkgram_custom_font_name = "";
        SharedConfig.saveNkgramStyle();
        NkgramTypography.invalidate();
        AndroidUtilities.mediumTypeface = null;
        if (fontCell != null) {
            fontCell.setTextAndValue("Свой шрифт", "Системный", true);
        }
        showRestartDialog("Шрифт сброшен", "Вернуть системный шрифт и перезапустить интерфейс?");
    }

    /* ============================ UI helpers ============================ */

    private String fontLabel() {
        if (SharedConfig.nkgram_custom_font_name != null
                && !SharedConfig.nkgram_custom_font_name.isEmpty()
                && NkgramTypography.hasCustomFont()) {
            return SharedConfig.nkgram_custom_font_name;
        }
        return "Системный";
    }

    private static boolean isFontFile(String name) {
        final String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".ttf") || lower.endsWith(".otf");
    }

    private String queryDisplayName(Uri uri) {
        if (getParentActivity() == null) {
            return null;
        }
        try (Cursor cursor = getParentActivity().getContentResolver()
                .query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                final int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    return cursor.getString(index);
                }
            }
        } catch (Throwable e) {
            FileLog.e("NKgramTypography: cannot read name", e);
        }
        final String last = uri.getLastPathSegment();
        return last == null ? null : new File(last).getName();
    }

    private void showRestartDialog(String title, String message) {
        if (getParentActivity() == null) {
            return;
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle(title);
        builder.setMessage(message);
        builder.setPositiveButton("Перезапустить", (dialog, which) -> recreateParentActivity());
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        showDialog(builder.create());
    }

    private void showMessage(String title, String message) {
        if (getParentActivity() == null) {
            return;
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle(title);
        builder.setMessage(message);
        builder.setPositiveButton(LocaleController.getString(R.string.OK), null);
        showDialog(builder.create());
    }

    private void recreateParentActivity() {
        if (getParentActivity() != null) {
            getParentActivity().recreate();
        }
    }
}
