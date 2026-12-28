package org.telegram.ui.Components;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.ActionBarPopupWindow;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundProvider;
import org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundProviderBuilder;
import org.telegram.ui.Components.blur3.utils.Blur3Utils;
import org.telegram.utils.glass.source.GlassSourceBitmap;

import java.util.WeakHashMap;

/**
 * NKgram: одно место, где решается, как всплывающие поверхности получают
 * «жидкое стекло».
 * <p>
 * Контекстные меню ({@code ItemOptions}), нижние панели ({@code BottomSheet}) и
 * диалоги ({@code AlertDialog}) берут настройку отсюда. На Android 12+ диалоги
 * используют нативный blur окна, панели — {@code BlurredBackgroundDrawable} из
 * blur3 с растянутым снимком экрана, а меню — уже существующий blur3-источник.
 * На слабых устройствах и при отключённом эффекте всё возвращается к обычным
 * непрозрачным поверхностям.
 */
public final class NkgramGlassPopups {

    private NkgramGlassPopups() {
    }

    private static final WeakHashMap<View, Boolean> applied = new WeakHashMap<>();

    /** Глобальное стекло включено и устройство его выдерживает. */
    public static boolean isEnabled() {
        // NKgram: в M3/Fluent попапы не стеклянные — обычные поверхности дизайна.
        if (org.telegram.ui.ActionBar.NkgramDesign.isDesignPill()) {
            return false;
        }
        return SharedConfig.nkgram_global_glass
                && SharedConfig.getDevicePerformanceClass() != SharedConfig.PERFORMANCE_CLASS_LOW
                && LiteMode.isEnabled(LiteMode.FLAG_CHAT_BLUR);
    }

    /** Нативный blur окна доступен только с Android 12. */
    public static boolean supportsNativeDialogBlur() {
        return isEnabled() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
    }

    /* ============================ Эксперимент: стекло во всех меню ============================ */

    /**
     * Экспериментальный режим «стекло во всех меню»: к обычным попапам
     * ({@link ActionBarPopupWindow}) ставится стеклянный фон blur3 с преломлением
     * (тот же движок, что у нижней пилюли и шторок), а у контекстных меню
     * увеличивается скругление. По умолчанию выключен — включается в NKgram → Эффекты.
     */
    public static boolean allPopupsEnabled() {
        return SharedConfig.nkgram_glass_all_popups && isEnabled();
    }

    /**
     * Преломление с дисперсией по краям — та же линза, что у нижней пилюли
     * ({@code NkgramPillLensEffect}): шейдер смещает каналы у кромки и даёт
     * радужную кайму. Нужен Android 13+ (RuntimeShader на RenderNode).
     */
    public static boolean useDispersion() {
        return isEnabled() && Build.VERSION.SDK_INT >= 33;
    }

    /** Радиус скругления контекстных меню: в эксперименте — заметно больше. */
    public static float menuRadiusDp() {
        return allPopupsEnabled() ? 22f : 16f;
    }

    /** Скругление верхних углов шторок: в эксперименте тоже больше. */
    public static float sheetRadiusDp() {
        return allPopupsEnabled() ? 24f : 20f;
    }

    /**
     * Скругление меню по зажатию сообщения. Базово 16 dp вместо прежних 12 —
     * так меню читается мягче, а в эксперименте радиус растёт до 24 dp.
     */
    public static float messageMenuRadiusDp() {
        return allPopupsEnabled() ? 24f : 16f;
    }

    /**
     * Стекло для обычного попапа: меню «⋮», меню по зажатию ячейки и т.п.
     * <p>
     * Работает тем же движком blur3, что пилюля внизу и шторки: снимаем экран,
     * кладём его шейдером под контур меню и включаем преломление. Снимок берётся
     * из глобального захвата страниц (как у BottomSheet), позиция меню на экране
     * становится смещением источника — под стеклом оказывается именно тот фон,
     * который за меню.
     * <p>
     * Ничего не делает без экспериментального флага, на Android ниже 12 и на
     * слабых устройствах. Свои фоны (blur3 у ItemOptions, кастомные drawable)
     * не трогает: там стекло уже есть, повторно его ставить нельзя.
     */
    public static void applyToPopupWindow(@Nullable View content) {
        if (content == null || !allPopupsEnabled() || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return;
        }
        final ActionBarPopupWindow.ActionBarPopupWindowLayout layout = findPopupLayout(content, 0);
        if (layout == null || applied.containsKey(layout)) {
            return;
        }
        try {
            final Drawable old = layout.getBackgroundDrawable();
            if (old == null || old instanceof BlurredBackgroundDrawable) {
                // фона нет или это уже стекло (ItemOptions) — не портим
                applied.put(layout, Boolean.TRUE);
                return;
            }

            /*
             * Отступы старого 9-patch переносим на стеклянный фон: иначе меню
             * «поедет» — содержимое прижмётся к краю и поменяется высота окна.
             */
            final Rect padding = new Rect();
            old.getPadding(padding);
            final int innerPadding = Math.max(
                    Math.max(padding.left, padding.top),
                    Math.max(padding.right, padding.bottom));

            final GlassSourceBitmap source = new GlassSourceBitmap();
            final BlurredBackgroundDrawable background = new BlurredBackgroundDrawableViewFactory(source)
                    .create(layout, true)
                    .setColorProvider(liquidMenuBackground(layout.getResourcesProvider()))
                    .setPadding(Math.max(AndroidUtilities.dp(8), innerPadding))
                    .setHasPadding(true)
                    .setRadius(AndroidUtilities.dp(menuRadiusDp()))
                    .setNkgramPillLens(useDispersion())
                    .setNkgramPillLensAmountScale(0.55f);
            background.setLiquidGlassEffectAllowed();
            layout.setBackground(background);
            applied.put(layout, Boolean.TRUE);

            // Живой фон: перерисовываем окно под меню, а не один снимок.
            final android.app.Activity host = AndroidUtilities.findActivity(layout.getContext());
            if (host != null && host.getWindow() != null) {
                background.setNkgramGlassSourceView(host.getWindow().getDecorView());
            }

            /*
             * NKgram: размытие специально лёгкое (downscale 4 + радиус 2 ≈ 13 px на экране).
             * Раньше здесь было 8 — это ≈64 px, фон превращался в пятно, и меню
             * выглядело плотным, хотя тонировка почти прозрачная.
             */
            AndroidUtilities.makeGlobalBlurBitmap(bitmap -> {
                if (bitmap == null || bitmap.isRecycled() || bitmap.getWidth() == 0 || bitmap.getHeight() == 0) {
                    layout.invalidate();
                    return;
                }
                try {
                    source.setBitmap(bitmap);
                    // Битовый снимок — уменьшенный экран: масштабируем его обратно в экранные пиксели,
                    // а смещение источника — позиция меню на экране.
                    final Matrix matrix = new Matrix();
                    matrix.setScale(
                            AndroidUtilities.displaySize.x / (float) bitmap.getWidth(),
                            (AndroidUtilities.displaySize.y
                                    + AndroidUtilities.statusBarHeight
                                    + AndroidUtilities.navigationBarHeight) / (float) bitmap.getHeight());
                    source.setMatrix(matrix);
                    final int[] location = new int[2];
                    layout.getLocationOnScreen(location);
                    background.setSourceOffset(location[0], location[1]);
                } catch (Throwable e) {
                    FileLog.e("NkgramGlassPopups: popup source failed", e);
                }
                layout.invalidate();
            }, 4f, 2, null, null);
        } catch (Throwable e) {
            applied.remove(layout);
            FileLog.e("NkgramGlassPopups: popup glass failed", e);
        }
    }

    /** Ищет сам контейнер меню внутри contentView попапа (он может быть обёрткой). */
    @Nullable
    private static ActionBarPopupWindow.ActionBarPopupWindowLayout findPopupLayout(View view, int depth) {
        if (view == null || depth > 4) {
            return null;
        }
        if (view instanceof ActionBarPopupWindow.ActionBarPopupWindowLayout) {
            return (ActionBarPopupWindow.ActionBarPopupWindowLayout) view;
        }
        if (view instanceof ViewGroup) {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                final ActionBarPopupWindow.ActionBarPopupWindowLayout found =
                        findPopupLayout(group.getChildAt(i), depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * NKgram: прозрачное «жидкое» стекло для контекстных меню и шторок.
     * Тонировка намеренно слабая, чтобы под меню было видно преломлённый фон,
     * как в iOS 26: 0.38/0.42 вместо прежних 0.30/0.36 — с уменьшенным размытием
     * (см. ScrimOptions) фон теперь узнаваем, но текст остаётся читаемым.
     */
    public static BlurredBackgroundProvider liquidMenuBackground(Theme.ResourcesProvider resourcesProvider) {
        return new BlurredBackgroundProviderBuilder(resourcesProvider)
                .setBackgroundColor((r, isDark) ->
                        Theme.multAlpha(Theme.getColor(Theme.key_actionBarDefaultSubmenuBackground, r),
                                isDark ? 0.38f : 0.42f))
                .setStrokeColorTop(0x66FFFFFF, 0x44FFFFFF)
                .setStrokeColorBottom(0x2EFFFFFF, 0x22FFFFFF)
                .setShadowColor(0x33000000, 0x11000000)
                .setShadowLayer(AndroidUtilities.dpf2(6f), 0, 0)
                .setStrokeWidth(AndroidUtilities.dpf2(0.75f), AndroidUtilities.dpf2(0.75f))
                .build();
    }

    /**
     * NKgram: единый рецепт стеклянного меню. Возвращает drawable, которому
     * вызывающий код при необходимости выставляет sourceOffset.
     */
    public static BlurredBackgroundDrawable createMenuBackground(View view, GlassSourceBitmap source,
                                                                 Theme.ResourcesProvider resourcesProvider,
                                                                 float radiusDp) {
        final BlurredBackgroundDrawable background = new BlurredBackgroundDrawableViewFactory(source)
                .create(view, true)
                .setColorProvider(liquidMenuBackground(resourcesProvider))
                .setPadding(AndroidUtilities.dp(8))
                .setHasPadding(true)
                .setRadius(AndroidUtilities.dp(radiusDp));
        background.setLiquidGlassEffectAllowed();
        background.setNkgramPillLens(useDispersion());
        background.setNkgramPillLensAmountScale(0.55f);
        return background;
    }

    /**
     * Ставит стеклянный фон на контейнер BottomSheet.
     * Снимок экрана берётся до показа панели, поэтому под стеклом оказывается
     * именно то, что было за ней.
     */
    public static void applyToBottomSheet(@Nullable View containerView,
                                          @Nullable Theme.ResourcesProvider resourcesProvider) {
        if (containerView == null || !isEnabled() || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return;
        }
        if (applied.containsKey(containerView)) {
            return;
        }
        applied.put(containerView, Boolean.TRUE);

        try {
            final GlassSourceBitmap source = new GlassSourceBitmap();
            final BlurredBackgroundDrawable background = new BlurredBackgroundDrawableViewFactory(source)
                    .create(containerView, liquidMenuBackground(resourcesProvider));
            background.setHasPadding(false);
            background.setRadius(AndroidUtilities.dp(sheetRadiusDp()), AndroidUtilities.dp(sheetRadiusDp()), 0, 0);
            background.setLiquidGlassEffectAllowed();
            background.setNkgramPillLens(useDispersion());
            background.setNkgramPillLensAmountScale(0.55f);
            containerView.setBackground(background);
            containerView.setClipToOutline(true);

            // Живой фон вместо снимка: шторка обновляет стекло по кадрам.
            final android.app.Activity sheetHost = AndroidUtilities.findActivity(containerView.getContext());
            if (sheetHost != null && sheetHost.getWindow() != null) {
                background.setNkgramGlassSourceView(sheetHost.getWindow().getDecorView());
            }

            AndroidUtilities.makeGlobalBlurBitmap(bitmap -> {
                if (bitmap == null || bitmap.isRecycled() || containerView.getWidth() <= 0) {
                    containerView.invalidate();
                    return;
                }
                try {
                    source.setBitmap(bitmap);
                    Blur3Utils.checkBitmapSourceMatrixScale(source, containerView);
                } catch (Throwable e) {
                    FileLog.e("NkgramGlassPopups: sheet bitmap failed", e);
                }
                containerView.invalidate();
            }, 4);
        } catch (Throwable e) {
            applied.remove(containerView);
            FileLog.e("NkgramGlassPopups: sheet glass failed", e);
        }
    }

    /** Снимает отметку, если контейнер переиспользуется. */
    public static void forget(View view) {
        if (view != null) {
            applied.remove(view);
        }
    }

    /**
     * NKgram: стекло для карточки плеера и панели плейлиста.
     * <p>
     * Тот же движок, что у шторок и меню: под контуром — живой размытый снимок экрана,
     * сверху лёгкая тонировка, кромка с бликом, у Android 13+ — преломление
     * ({@code NkgramPillLens}). Отдельный метод, потому что карточке нужны четыре
     * разных радиуса (верх/низ), а шторке — только два верхних.
     * <p>
     * Если движок недоступен (слабый телефон, старая система, отключённое стекло),
     * рисуем аккуратную полупрозрачную подложку — плеер останется читаемым и не
     * потеряет форму.
     */
    public static void applyToPlayerPanel(@Nullable View view,
                                          @Nullable Theme.ResourcesProvider resourcesProvider,
                                          float radiusTopDp, float radiusBottomDp) {
        if (view == null) {
            return;
        }
        final boolean glassAvailable = isEnabled() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
        if (!glassAvailable) {
            applyPlayerFallback(view, radiusTopDp, radiusBottomDp);
            return;
        }
        try {
            final GlassSourceBitmap source = new GlassSourceBitmap();
            final BlurredBackgroundDrawable background = new BlurredBackgroundDrawableViewFactory(source)
                    .create(view, liquidMenuBackground(resourcesProvider));
            background.setHasPadding(false);
            background.setPadding(0);
            background.setRadius(
                    AndroidUtilities.dp(radiusTopDp),
                    AndroidUtilities.dp(radiusTopDp),
                    AndroidUtilities.dp(radiusBottomDp),
                    AndroidUtilities.dp(radiusBottomDp));
            background.setLiquidGlassEffectAllowed();
            background.setNkgramPillLens(useDispersion());
            background.setNkgramPillLensAmountScale(0.55f);
            view.setBackground(background);
            view.setClipToOutline(true);

            final android.app.Activity host = AndroidUtilities.findActivity(view.getContext());
            if (host != null && host.getWindow() != null) {
                background.setNkgramGlassSourceView(host.getWindow().getDecorView());
            }

            /*
             * NKgram: карточка плеера занимает только часть экрана, поэтому живой
             * источник ещё не гарантирует правильный кадр. Нужны две вещи:
             *  — матрица, возвращающая снимок экрана в экранные пиксели (раньше её
             *    считали от размера карточки, и весь экран вжимался в её контур —
             *    отсюда «преломление по середине формы»);
             *  — смещение источника, равное позиции карточки на экране (раньше его
             *    не выставляли вовсе, и под стеклом оказывался верх экрана, а не то,
             *    что реально за карточкой).
             */
            nkBindScreenSourceOffset(view, background);

            AndroidUtilities.makeGlobalBlurBitmap(bitmap -> {
                if (bitmap == null || bitmap.isRecycled()) {
                    view.invalidate();
                    return;
                }
                try {
                    source.setBitmap(bitmap);
                    nkApplyScreenSourceMatrix(source, bitmap);
                } catch (Throwable e) {
                    FileLog.e("NkgramGlassPopups: player glass failed", e);
                }
                view.invalidate();
            }, 4);
        } catch (Throwable e) {
            FileLog.e("NkgramGlassPopups: player glass failed", e);
            applyPlayerFallback(view, radiusTopDp, radiusBottomDp);
        }
    }

    /**
     * NKgram: матрица «снимок экрана → экранные пиксели».
     * <p>
     * {@code makeGlobalBlurBitmap(..., forView = null)} отдаёт весь экран, сжатый
     * в {@code downscale} раз, поэтому масштаб считается от размера экрана, а не от
     * размера поверхности: иначе снимок целиком влезает в контур карточки и под
     * стеклом оказывается уменьшенный экран вместо участка под ней.
     */
    private static void nkApplyScreenSourceMatrix(@Nullable GlassSourceBitmap source,
                                                  @Nullable Bitmap bitmap) {
        if (source == null || bitmap == null || bitmap.isRecycled()
                || bitmap.getWidth() <= 0 || bitmap.getHeight() <= 0) {
            return;
        }
        final float screenWidth = AndroidUtilities.displaySize.x;
        final float screenHeight = AndroidUtilities.displaySize.y
                + AndroidUtilities.statusBarHeight + AndroidUtilities.navigationBarHeight;
        final Matrix matrix = new Matrix();
        matrix.setScale(screenWidth / bitmap.getWidth(), screenHeight / bitmap.getHeight());
        source.setMatrix(matrix);
    }

    /**
     * NKgram: смещение источника = позиция стеклянной поверхности на экране.
     * <p>
     * Шторка плеера выезжает снизу, панель плейлиста раскладывается заново и на
     * повороте экрана карточка переезжает, поэтому позицию проверяем перед каждым
     * кадром, а не один раз при показе: иначе стекло продолжает показывать кадр
     * того места, где карточка была в момент открытия.
     */
    private static void nkBindScreenSourceOffset(@Nullable final View view,
                                                 @Nullable final BlurredBackgroundDrawable background) {
        if (view == null || background == null || applied.containsKey(view)) {
            return;
        }
        applied.put(view, Boolean.TRUE);
        final int[] location = new int[2];
        final float[] last = new float[]{Float.NaN, Float.NaN};
        final ViewTreeObserver.OnPreDrawListener listener = () -> {
            if (view.getWindowToken() == null || !view.isShown()) {
                return true;
            }
            view.getLocationOnScreen(location);
            if (location[0] != last[0] || location[1] != last[1]) {
                last[0] = location[0];
                last[1] = location[1];
                background.setSourceOffset(location[0], location[1]);
                view.invalidate();
            }
            return true;
        };
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                final ViewTreeObserver observer = view.getViewTreeObserver();
                if (observer.isAlive()) {
                    observer.removeOnPreDrawListener(listener);
                    observer.addOnPreDrawListener(listener);
                }
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                final ViewTreeObserver observer = view.getViewTreeObserver();
                if (observer.isAlive()) {
                    observer.removeOnPreDrawListener(listener);
                }
            }
        });
        if (view.isAttachedToWindow()) {
            final ViewTreeObserver observer = view.getViewTreeObserver();
            if (observer.isAlive()) {
                observer.addOnPreDrawListener(listener);
            }
        }
    }

    /** Полупрозрачная подложка без движка: тёмное стекло с тонкой светлой кромкой. */
    private static void applyPlayerFallback(View view, float radiusTopDp, float radiusBottomDp) {
        final float tl = AndroidUtilities.dpf2(radiusTopDp);
        final float tr = tl;
        final float br = AndroidUtilities.dpf2(radiusBottomDp);
        final float bl = br;
        final GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(Theme.isCurrentThemeDark() ? 0xE0121420 : 0xE6F4F2FF);
        drawable.setCornerRadii(new float[]{tl, tl, tr, tr, br, br, bl, bl});
        drawable.setStroke(Math.max(1, AndroidUtilities.dp(1)),
                Theme.isCurrentThemeDark() ? 0x33FFFFFF : 0x40FFFFFF);
        view.setBackground(drawable);
        view.setClipToOutline(true);
    }
}
