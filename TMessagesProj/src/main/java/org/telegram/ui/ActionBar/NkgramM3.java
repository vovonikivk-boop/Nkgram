package org.telegram.ui.ActionBar;

import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.SharedConfig;

/**
 * NKgram: Material 3 Expressive как отдельный слой оформления.
 * <p>
 * Здесь живёт всё, что не является цветом: форма (скругления и капсулы), движение
 * (кривые и длительности M3), тональные контейнеры для иконок, ripple нужного радиуса
 * и типографические размеры. Экраны настроек, слайдеры, переключатели и лоадеры берут
 * геометрию отсюда, поэтому включённый пресет даёт цельный вид, а не набор заплаток.
 * <p>
 * Когда пресет выключен, {@link #enabled()} возвращает {@code false}, и все компоненты
 * продолжают рисоваться классически.
 */
public final class NkgramM3 {

    private NkgramM3() {
    }

    /* ============================ Включение ============================ */

    /** Включён ли пресет Material 3. */
    public static boolean enabled() {
        return SharedConfig.nkgram_material3;
    }

    /** Тёмная ли сейчас тема: цвета M3 считаются под неё. */
    public static boolean dark() {
        return Theme.isCurrentThemeDark();
    }

    /** Включены ли системные цвета (Material You). */
    public static boolean dynamic() {
        return NkgramM3Dynamic.active();
    }

    /** Активное семя акцента: системное или выбранная палитра. */
    public static int accentSeed() {
        return NkgramM3Colors.accentSeed();
    }

    /* ============================ Метрики M3 ============================ */

    /** Большие карточки-секции (M3 Expressive: extra large corner). */
    public static final int RADIUS_XL_DP = 28;
    /** Обычные карточки и меню. */
    public static final int RADIUS_L_DP = 20;
    /** Строки внутри карточки, тональные контейнеры иконок. */
    public static final int RADIUS_M_DP = 14;
    /** Чипы, бейджи, мелкие кнопки. */
    public static final int RADIUS_S_DP = 10;

    /** Высота интерактивной строки настроек. */
    public static final int ROW_HEIGHT_DP = 64;
    /** Минимальная площадь нажатия. */
    public static final int TOUCH_TARGET_DP = 48;
    /** Контейнер иконки в строке-переходе. */
    public static final int ICON_CONTAINER_DP = 40;
    /** Размер самой иконки в контейнере. */
    public static final int ICON_SIZE_DP = 22;

    /* ============================ Типографика M3 ============================ */

    /*
     * Шкала Material 3 в dp (= sp при fontSizeIsDefault). Компоненты берут размеры
     * отсюда, поэтому заголовок диалога, шапки и карточки не «плывут» относительно
     * друг друга, а letterSpacing остаётся одинаковым.
     */

    /** displaySmall — крупные числа и заголовки экранов. */
    public static final float TYPE_DISPLAY_SMALL = 36f;
    /** headlineSmall — заголовок диалога. */
    public static final float TYPE_HEADLINE_SMALL = 24f;
    /** titleLarge — заголовок шапки. */
    public static final float TYPE_TITLE_LARGE = 22f;
    /** titleMedium — название строки списка. */
    public static final float TYPE_TITLE_MEDIUM = 16f;
    /** bodyLarge — основной текст сообщения. */
    public static final float TYPE_BODY_LARGE = 16f;
    /** bodyMedium — описания и подписи. */
    public static final float TYPE_BODY_MEDIUM = 14f;
    /** labelLarge — текст кнопок. */
    public static final float TYPE_LABEL_LARGE = 14f;
    /** labelMedium — значения, бейджи, чипы. */
    public static final float TYPE_LABEL_MEDIUM = 12f;

    /** Межбуквенное расстояние M3 для конкретной роли. */
    public static float letterSpacing(float sizeSp) {
        if (sizeSp >= 32f) {
            return -0.4f;
        }
        if (sizeSp >= 20f) {
            return 0f;
        }
        if (sizeSp >= 15f) {
            return 0.15f;
        }
        return 0.4f;
    }

    /** Высота кнопки-пилюли M3 (текстовые кнопки диалогов и меню). */
    public static final int BUTTON_HEIGHT_DP = 40;
    /** Горизонтальные отступы внутри кнопки-пилюли. */
    public static final int BUTTON_PADDING_H_DP = 20;

    /* ============================ Движение: доступность ============================ */

    /** «Без анимаций» из «Чистого интерфейса»: новые M3-анимации тоже его уважают. */
    public static boolean animationsEnabled() {
        return !SharedConfig.nkgram_clean_no_animations;
    }

    /** Длительность с учётом «Без анимаций»: 0 — переключение мгновенное. */
    public static long duration(long durationMs) {
        return animationsEnabled() ? durationMs : 0L;
    }

    /* ============================ Движение M3 ============================ */

    public static final long DURATION_SHORT1 = 100;
    public static final long DURATION_SHORT2 = 150;
    public static final long DURATION_SHORT4 = 200;
    public static final long DURATION_MEDIUM1 = 250;
    public static final long DURATION_MEDIUM2 = 300;
    public static final long DURATION_LONG1 = 400;

    private static Interpolator emphasized;
    private static Interpolator emphasizedDecelerate;
    private static Interpolator standard;

    /** Основная кривая M3 Expressive: быстрый старт и мягкая остановка. */
    public static Interpolator emphasized() {
        if (emphasized == null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                emphasized = new PathInterpolator(0.2f, 0f, 0f, 1f);
            } else {
                emphasized = new DecelerateInterpolator(1.6f);
            }
        }
        return emphasized;
    }

    public static Interpolator emphasizedDecelerate() {
        if (emphasizedDecelerate == null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                emphasizedDecelerate = new PathInterpolator(0.05f, 0.7f, 0.1f, 1f);
            } else {
                emphasizedDecelerate = new DecelerateInterpolator(1.4f);
            }
        }
        return emphasizedDecelerate;
    }

    public static Interpolator standard() {
        if (standard == null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                standard = new PathInterpolator(0.2f, 0f, 0f, 1f);
            } else {
                standard = new DecelerateInterpolator();
            }
        }
        return standard;
    }

    /* ============================ Формы ============================ */

    /** Заливка со скруглением, dp. */
    public static GradientDrawable shape(int color, float radiusDp) {
        if (SharedConfig.nkgram_fluent) {
            // NKgram Fluent: квадратные карточки/контейнеры как в Windows 11.
            radiusDp = Math.min(radiusDp, 4f);
        }
        final GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(color);
        drawable.setCornerRadius(AndroidUtilities.dp(radiusDp));
        return drawable;
    }

    /** Капсула: радиус больше половины высоты — форма подстраивается под размер вью. */
    public static GradientDrawable pill(int color) {
        final GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(color);
        drawable.setCornerRadius(AndroidUtilities.dp(SharedConfig.nkgram_fluent ? 4 : 1000));
        return drawable;
    }

    /** Заливка с обводкой, dp. */
    public static GradientDrawable outlined(int fillColor, int strokeColor, int strokeWidthDp, float radiusDp) {
        final GradientDrawable drawable = shape(fillColor, radiusDp);
        drawable.setStroke(AndroidUtilities.dp(strokeWidthDp), strokeColor);
        return drawable;
    }

    /** Круг: тональный контейнер под иконку. */
    public static GradientDrawable circle(int color) {
        final GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.OVAL);
        drawable.setColor(color);
        return drawable;
    }

    /**
     * Ripple со скруглением под форму контейнера.
     * <p>
     * Цвет берётся из темы, поэтому слой M3 перекрашивает и сам отклик на нажатие.
     */
    public static Drawable ripple(float radiusDp) {
        final int color = Theme.getColor(Theme.key_listSelector);
        return Theme.createSelectorDrawable(color, Theme.RIPPLE_MASK_ROUNDRECT_6DP, AndroidUtilities.dp(radiusDp));
    }

    /** Ripple-капсула: круглая маска по границе вью. */
    public static Drawable ripplePill() {
        final int color = Theme.getColor(Theme.key_listSelector);
        return Theme.createSelectorDrawable(color, Theme.RIPPLE_MASK_CIRCLE_TO_BOUND_EDGE);
    }

    /** Накладывает M3-ripple на вью как foreground (безопасно для API ниже 23). */
    public static void applyRipple(@Nullable View view, float radiusDp) {
        if (view == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return;
        }
        view.setForeground(ripple(radiusDp));
    }

    /* ============================ Цвета ============================ */

    public static int surface() {
        return NkgramM3Colors.surface();
    }

    public static int surfaceLow() {
        return NkgramM3Colors.surfaceLow();
    }

    public static int surfaceContainer() {
        return NkgramM3Colors.surfaceContainer();
    }

    public static int surfaceHigh() {
        return NkgramM3Colors.surfaceHigh();
    }

    public static int surfaceHighest() {
        return NkgramM3Colors.surfaceHighest();
    }

    public static int onSurface() {
        return NkgramM3Colors.onSurface();
    }

    public static int onSurfaceVariant() {
        return NkgramM3Colors.onSurfaceVariant();
    }

    public static int onSurfaceVariantSoft() {
        return NkgramM3Colors.onSurfaceVariantSoft();
    }

    public static int primary() {
        return NkgramM3Colors.primary();
    }

    public static int onPrimary() {
        return NkgramM3Colors.onPrimary();
    }

    public static int primaryContainer() {
        return NkgramM3Colors.primaryContainer();
    }

    public static int onPrimaryContainer() {
        return NkgramM3Colors.onPrimaryContainer();
    }

    public static int outlineVariant() {
        return NkgramM3Colors.outlineVariant();
    }

    /** Полупрозрачный вариант цвета: для подложек и неактивных состояний. */
    public static int alpha(int color, float alpha) {
        return ColorUtils.setAlphaComponent(color, Math.round(255 * Math.max(0f, Math.min(1f, alpha))));
    }

    /**
     * Цвет поверхности для «стеклянных» панелей: в Material 3 стекла нет, поэтому
     * размытие заменяется плотной тональной поверхностью.
     */
    public static int opaqueSurfaceForGlass(int fallbackColor) {
        if (!enabled()) {
            return fallbackColor;
        }
        final int base = surfaceContainer();
        return ColorUtils.setAlphaComponent(base, 255);
    }

    /** Затемнение цвета до нужного тона: для теней и «утопленных» дорожек. */
    public static int tone(int color, float factor) {
        if (factor >= 1f) {
            return color;
        }
        return ColorUtils.blendARGB(color, dark() ? Color.BLACK : Color.WHITE, 1f - Math.max(0f, factor));
    }
}
