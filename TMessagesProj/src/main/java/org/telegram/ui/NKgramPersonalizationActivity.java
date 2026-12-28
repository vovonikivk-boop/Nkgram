package org.telegram.ui;

import android.content.Context;
import android.view.View;

import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.Components.Bulletin;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.NkgramAppIconPreview;

/**
 * NKgram: персонализация — форма пузырей, анимации, градиенты и свои цвета.
 */
public class NKgramPersonalizationActivity extends NKgramSettingsBase {

    private static final String[] GRADIENT_THEMES = {"Cyberpunk", "Sunset", "Liquid Gold"};

    @Override
    public View createView(Context context) {
        buildSettingsView(context, "Персонализация");

        addHeader("Форма сообщений");
        addIntSlider("Закругление пузырей", SharedConfig.bubbleRadius, 20, value -> {
            SharedConfig.bubbleRadius = Math.round(value);
            SharedConfig.saveConfig();
        });
        addCheckCell("nkgram_bubbles", "Прозрачные пузыри", "Полупрозрачный фон сообщений", false);
        addHeader("Живые градиенты");
        addCheckCell("nkgram_anim_gradient", "Переливание", "Бесконечная анимация цветов в пузырях", false);
        addChoiceCell("Тема градиента", GRADIENT_THEMES,
                indexOfString(GRADIENT_THEMES, prefs.getString("nkgram_gradient_theme", "Cyberpunk")),
                which -> prefs.edit().putString("nkgram_gradient_theme", GRADIENT_THEMES[which]).apply());

        addHeader("Свои цвета");
        addCheckCell("nkgram_custom_colors", "Свои цвета текста", "HEX-цвета вместо цветов темы", false);
        addColorCell("nkgram_text_out_hex", "Цвет моих сообщений", "#FFFFFF");
        addColorCell("nkgram_text_in_hex", "Цвет чужих сообщений", "#000000");
        addColorCell("nkgram_bubble_out_hex", "Цвет моего пузыря", "");
        addColorCell("nkgram_bubble_in_hex", "Цвет чужого пузыря", "");

        addInfo("Цвета применяются к сообщениям в чате сразу после включения.");

        addHeader("Иконка приложения");

        /*
         * Превью иконки со слайдером: слева обычная, справа новая. Выбор сразу
         * применяется к лаунчеру (LauncherIconController переключает activity-alias),
         * а буллетин подтверждает смену — как в стандартном селекторе иконок.
         */
        final NkgramAppIconPreview iconPreview = new NkgramAppIconPreview(context,
                LauncherIconController.LauncherIcon.DEFAULT,
                LauncherIconController.LauncherIcon.NKLOGO2);
        iconPreview.setSelection(LauncherIconController.isEnabled(LauncherIconController.LauncherIcon.NKLOGO2) ? 1 : 0, false);
        iconPreview.setListener(icon -> {
            LauncherIconController.setIcon(icon);
            NotificationCenter.getGlobalInstance().postNotificationName(
                    NotificationCenter.showBulletin, Bulletin.TYPE_APP_ICON, icon);
        });
        cards.addView(iconPreview, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addInfo("Слайдер переключает значок приложения на рабочем столе: слева обычная иконка, справа новая неоновая. "
                + "Смена применяется сразу; если лаунчер закешировал старый значок, перезапустите приложение.");

        return fragmentView;
    }
}
