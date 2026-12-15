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

        addInfo("Некоторые настройки вступают в силу только после перезапуска приложения.");

        return fragmentView;
    }
}
