package org.telegram.ui;

import android.content.Context;
import android.view.View;

import org.telegram.messenger.SharedConfig;

/**
 * NKgram: приватность — режим призрака и служебные статусы.
 */
public class NKgramPrivacyActivity extends NKgramSettingsBase {

    @Override
    public View createView(Context context) {
        buildSettingsView(context, "Приватность");

        addHeader("Невидимость");
        addCheckCell("nkgram_ghost_mode", "Режим призрака", "Не отправлять статусы: онлайн, печатает, прочитано", false);
        addCheckCell("nkgram_hide_online", "Скрывать «в сети»", "Не отправлять online-статус", false);
        addCheckCell("nkgram_hide_typing", "Скрывать «печатает»", "Не отправлять статус набора", false);
        addCheckCell("nkgram_hide_read", "Скрывать прочтение", "Не отправлять отметки о прочтении", false);
        addCheckCell("nkgram_hide_forward", "Без имени автора", "Пересылать без надписи «Переслано от…»", false);

        addHeader("Сообщения");
        addCheckCell("nkgram_save_deleted", "Оставлять удалённые",
                "Копировать текст и медиа в отдельный архив; в чате они остаются полупрозрачными", false);
        addCheckCell("nkgram_streak_enabled", "Огонёк (streak)",
                "Серия дней общей переписки; у друга должен быть NKgram", true);
        addCheckCell("nkgram_clean_ui", "Чистый интерфейс", "Скрыть поиск и боковые кнопки в списке чатов", false);

        addInfo("Переключатели применяются сразу, перезапуск приложения не требуется.");

        return fragmentView;
    }

    /** Часть флагов дублируется в {@link SharedConfig}, чтобы ядро их видело без чтения prefs. */
    @Override
    protected void onBooleanPrefChanged(String key, boolean value) {
        switch (key) {
            case "nkgram_ghost_mode":
                // Ядро читает режим призрака из SharedConfig: настройка глобальная,
                // а аккаунтные prefs у каждого аккаунта свои.
                SharedConfig.nkgram_ghost_mode = value;
                break;
            case "nkgram_hide_online":
                SharedConfig.nkgram_hide_online = value;
                break;
            case "nkgram_hide_typing":
                SharedConfig.nkgram_hide_typing = value;
                break;
            case "nkgram_hide_read":
                SharedConfig.nkgram_hide_read = value;
                break;
            case "nkgram_hide_forward":
                SharedConfig.nkgram_hide_forward = value;
                break;
            case "nkgram_clean_ui":
                SharedConfig.nkgram_clean_ui = value;
                break;
            case "nkgram_save_deleted":
                // Архив читает настройку из prefs, а поле нужно ядру и OTA-сборкам.
                SharedConfig.nkgram_save_deleted = value;
                break;
            default:
                break;
        }
    }
}
