package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;

import org.telegram.messenger.SharedConfig;

/**
 * NKgram: параллакс обоев в чате.
 * <p>
 * Список сообщений идёт с обычной скоростью, а фон — медленнее. Смещение
 * накапливается от каждого кадра прокрутки и ограничивается небольшой
 * амплитудой, чтобы по краям не появлялось пустоты. Само смещение применяется
 * только при отрисовке {@code SizeNotifierFrameLayout}: поле
 * {@code getBackgroundTranslationY()} не трогаем, иначе поехали бы расчёты
 * плавающих дат и позиций сообщений.
 */
public final class NkgramWallpaperParallax {

    private NkgramWallpaperParallax() {
    }

    public static boolean isEnabled() {
        return SharedConfig.nkgram_wallpaper_parallax;
    }

    /**
     * @param current текущее смещение в пикселях
     * @param dy      смещение списка за кадр
     * @param height  высота контейнера чата
     * @return новое смещение, ограниченное ±8% высоты
     */
    public static float update(float current, int dy, int height) {
        if (!isEnabled()) {
            return 0f;
        }
        final float strength = Math.max(0.1f, Math.min(0.8f, SharedConfig.nkgram_wallpaper_parallax_strength));
        final float limit = Math.max(dp(12), height * 0.08f);
        float next = current - dy * strength;
        if (next > limit) {
            next = limit;
        } else if (next < -limit) {
            next = -limit;
        }
        return next;
    }

    public static float clamp(float value, int height) {
        final float limit = Math.max(dp(12), height * 0.08f);
        if (value > limit) {
            return limit;
        }
        if (value < -limit) {
            return -limit;
        }
        return value;
    }
}
