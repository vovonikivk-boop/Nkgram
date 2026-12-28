package org.telegram.ui.ActionBar;

import android.content.res.Resources;
import android.os.Build;

import org.telegram.messenger.SharedConfig;

/**
 * NKgram: системный цвет — Material You (dynamic color).
 * <p>
 * В Android 12+ система отдаёт палитру, построенную из обоев пользователя:
 * {@code system_accent1_*}, {@code system_neutral1_*}, {@code system_neutral2_*}. Это и есть
 * «особенность M3», из-за которой Telegram выглядит как остальные приложения на телефоне, а
 * не как фиолетовый остров. Здесь мы читаем только несколько опорных тонов этой палитры:
 * <ul>
 *     <li>{@link #accent()} — акцент, из которого {@link NkgramM3Colors} строит primary,
 *     primaryContainer, пузыри и все остальные акцентные токены;</li>
 *     <li>{@link #neutral()} — нейтральный тон, из которого строятся поверхности: в Material 3
 *     фон не «цветной», он почти серый с лёгким оттенком системы.</li>
 * </ul>
 * Ресурсы системы читаются по имени: так код не ломается на версиях Android, где этих
 * ресурсов нет, и не тянет за собой библиотеку Material Components. Если палитра недоступна
 * (Android 11 и ниже, или прошивка без dynamic color), оба метода возвращают {@code 0}, и
 * M3-слой спокойно откатывается на выбранное вручную семя.
 */
public final class NkgramM3Dynamic {

    /** Ресурсы системной палитры появились в Android 12 (API 31). */
    private static final int MIN_API = 31;

    private static boolean resolved;
    private static int accent;
    private static int neutral;

    private NkgramM3Dynamic() {
    }

    /* ============================ Состояние ============================ */

    /**
     * Включены ли системные цвета: пресет Material 3 + галочка «Цвета системы».
     * Проверка дешёвая, но всё равно не читает ресурсы — для этого есть {@link #supported()}.
     */
    public static boolean enabled() {
        return SharedConfig.nkgram_material3 && SharedConfig.nkgram_m3_dynamic && !SharedConfig.nkgram_fluent;
    }

    /** Есть ли на этом устройстве системная палитра (dynamic color). */
    public static boolean supported() {
        return accent() != 0;
    }

    /** Сбросить кэш: обои сменились, тема переключилась, пресет включили/выключили. */
    public static void invalidate() {
        resolved = false;
        accent = 0;
        neutral = 0;
    }

    /* ============================ Цвета ============================ */

    /**
     * Акцент системной палитры или {@code 0}, если его нет.
     * <p>
     * Берём тон 500 — середину шкалы: он достаточно насыщенный, чтобы из него считались
     * контейнеры и тёмная тема, и при этом не улетает в белый или чёрный на краях шкалы.
     */
    public static int accent() {
        resolve();
        return accent;
    }

    /** Нейтральный тон системной палитры или {@code 0}: база поверхностей M3. */
    public static int neutral() {
        resolve();
        return neutral;
    }

    /**
     * Семя акцента для {@link NkgramM3Colors}: системный цвет, если он включён и доступен,
     * иначе — выбранная вручную палитра.
     */
    public static int accentSeed(int paletteSeed) {
        if (enabled()) {
            final int systemAccent = accent();
            if (systemAccent != 0) {
                return systemAccent;
            }
        }
        return paletteSeed;
    }

    /** Семя поверхностей и обводок: нейтраль системы, если она есть, иначе акцент. */
    public static int surfaceSeed(int fallback) {
        if (enabled()) {
            final int systemNeutral = neutral();
            if (systemNeutral != 0) {
                return systemNeutral;
            }
            final int systemAccent = accent();
            if (systemAccent != 0) {
                return systemAccent;
            }
        }
        return fallback;
    }

    /** Активны ли системные цвета прямо сейчас (включены и реально доступны). */
    public static boolean active() {
        return enabled() && supported();
    }

    /** Подпись для экранов настроек: откуда взялся текущий акцент. */
    public static String paletteLabel() {
        if (active()) {
            return "Цвета системы";
        }
        if (enabled()) {
            return "Система недоступна";
        }
        return SharedConfig.nkgramPaletteName();
    }

    /* ============================ Чтение ресурсов ============================ */

    private static void resolve() {
        if (resolved) {
            return;
        }
        resolved = true;
        if (Build.VERSION.SDK_INT < MIN_API) {
            return;
        }

        final Resources resources = Resources.getSystem();

        // акцент: несколько кандидатов, чтобы прошивки с неполной палитрой тоже работали
        accent = color(resources, "system_accent1_500");
        if (accent == 0) {
            accent = color(resources, "system_accent1_400");
        }
        if (accent == 0) {
            accent = color(resources, "system_accent1_600");
        }
        if (accent == 0) {
            accent = color(resources, "system_accent1_200");
        }

        // нейтраль: вторая нейтральная шкала чуть теплее и лучше подходит для фона
        neutral = color(resources, "system_neutral2_500");
        if (neutral == 0) {
            neutral = color(resources, "system_neutral1_500");
        }
        if (neutral == 0) {
            neutral = color(resources, "system_neutral2_300");
        }
    }

    private static int color(Resources resources, String name) {
        final int id = resources.getIdentifier(name, "color", "android");
        if (id == 0) {
            return 0;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                return resources.getColor(id, null);
            }
            //noinspection deprecation
            return resources.getColor(id);
        } catch (Exception ignore) {
            // ресурс объявлен, но не читается — считаем, что цвета нет
            return 0;
        }
    }
}
