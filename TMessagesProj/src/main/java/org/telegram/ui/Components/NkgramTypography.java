package org.telegram.ui.Components;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.Nullable;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.SharedConfig;

import java.io.File;
import java.util.WeakHashMap;

/**
 * NKgram: типографика.
 * <p>
 * Два независимых механизма:
 * <ul>
 *     <li>свой {@link Typeface} из загруженного пользователем .ttf подставляется
 *     вместо штатных rregular/rmedium/rbold в {@code AndroidUtilities.getTypeface};</li>
 *     <li>глобальный масштаб текста 80–150% через {@code Configuration.fontScale}
 *     (для sp-текста) и {@link #applyToTree} для экранов, нарисованных в dp.</li>
 * </ul>
 * Если файл шрифта повреждён или удалён, всё молча возвращается к системному:
 * приложение не должно падать из-за косметической настройки.
 */
public final class NkgramTypography {

    private NkgramTypography() {
    }

    private static Typeface regularTypeface;
    private static Typeface boldTypeface;
    private static Typeface heavyTypeface;
    private static String loadedPath;
    private static boolean loadFailed;
    private static boolean heavyFailed;

    private static final WeakHashMap<TextView, Float> baseTextSizes = new WeakHashMap<>();

    /** Есть ли валидный пользовательский шрифт. */
    public static boolean hasCustomFont() {
        final String path = SharedConfig.nkgram_custom_font_path;
        return path != null && !path.isEmpty() && new File(path).isFile();
    }

    @Nullable
    public static Typeface getRegularTypeface() {
        final String path = SharedConfig.nkgram_custom_font_path;
        if (path == null || path.isEmpty() || loadFailed) {
            return null;
        }
        if (regularTypeface != null && path.equals(loadedPath)) {
            return regularTypeface;
        }
        try {
            final File file = new File(path);
            if (!file.isFile()) {
                return null;
            }
            regularTypeface = Typeface.createFromFile(file);
            loadedPath = path;
            loadFailed = false;
        } catch (Throwable e) {
            loadFailed = true;
            regularTypeface = null;
            FileLog.e("NkgramTypography: cannot load " + path, e);
        }
        return regularTypeface;
    }

    @Nullable
    public static Typeface getBoldTypeface() {
        final Typeface regular = getRegularTypeface();
        if (regular != null) {
            if (boldTypeface != null) {
                return boldTypeface;
            }
            try {
                boldTypeface = Typeface.create(regular, Typeface.BOLD);
            } catch (Throwable e) {
                boldTypeface = regular;
            }
            return boldTypeface;
        }
        /*
         * NKgram: «жирный шрифт во всём ТГ».
         * В клиенте 1200+ мест рисуют текст через AndroidUtilities.bold() — заголовки,
         * имена чатов, кнопки, шапки, счётчики. Штатно это rmedium; при включённой
         * насыщенности подставляем Roboto ExtraBold из ресурсов приложения.
         */
        if (SharedConfig.nkgram_font_weight > 0) {
            return getHeavyTypeface();
        }
        return null;
    }

    /**
     * Жирный шрифт из ресурсов: Roboto ExtraBold. Грузится один раз и кэшируется.
     * Полностью безопасен: при любой ошибке возвращает null и интерфейс остаётся
     * на штатном шрифте.
     */
    @Nullable
    public static Typeface getHeavyTypeface() {
        if (heavyFailed) {
            return null;
        }
        if (heavyTypeface != null) {
            return heavyTypeface;
        }
        try {
            heavyTypeface = Typeface.createFromAsset(
                    ApplicationLoader.applicationContext.getAssets(), "fonts/rextrabold.ttf");
        } catch (Throwable e) {
            heavyFailed = true;
            FileLog.e("NkgramTypography: cannot load heavy typeface", e);
        }
        return heavyTypeface;
    }

    /** Подстановка для {@code AndroidUtilities.getTypeface}: null — оставить штатный. */
    @Nullable
    public static Typeface getTypefaceForAsset(@Nullable String assetPath) {
        if (assetPath == null) {
            return null;
        }
        if (hasCustomFont()) {
            if (assetPath.contains("rmedium") || assetPath.contains("rbold")
                    || assetPath.contains("rextrabold") || assetPath.contains("medium")) {
                return getBoldTypeface();
            }
            if (assetPath.contains("rregular") || assetPath.contains("regular")) {
                return getRegularTypeface();
            }
            return null;
        }
        /*
         * NKgram: усиление веса штатных шрифтов.
         * «Средние» и «жирные» места поднимаем до ExtraBold; самое жирное (rextrabold,
         * condensed bold) и моноширинный код не трогаем — иначе цифры и код «плывут».
         */
        final int weight = SharedConfig.nkgram_font_weight;
        if (weight <= 0) {
            return null;
        }
        if (assetPath.contains("rextrabold") || assetPath.contains("rcondensedbold")
                || assetPath.contains("rmono") || assetPath.contains("num.otf")
                || assetPath.contains("gram.ttf")) {
            return null;
        }
        if (assetPath.contains("rmedium") || assetPath.contains("rbold") || assetPath.contains("medium")) {
            return getHeavyTypeface();
        }
        if (weight >= 2 && (assetPath.contains("rregular") || assetPath.contains("regular"))) {
            return getHeavyTypeface();
        }
        return null;
    }

    /**
     * NKgram: подтягивает насыщенность у пейнта списка чатов. Вызывается из
     * DialogCell на каждом layout, поэтому эффект появляется без перезапуска.
     */
    public static void applyWeightToPaint(@Nullable android.text.TextPaint paint, int minWeight) {
        if (paint == null || SharedConfig.nkgram_font_weight < minWeight) {
            return;
        }
        final Typeface heavy = getHeavyTypeface();
        if (heavy != null && paint.getTypeface() != heavy) {
            paint.setTypeface(heavy);
        }
    }

    public static void invalidate() {
        regularTypeface = null;
        boldTypeface = null;
        heavyTypeface = null;
        loadedPath = null;
        loadFailed = false;
        heavyFailed = false;
        // baseTextSizes не очищаем: у уже созданных TextView базовый размер уже снят,
        // иначе повторное применение масштаба удвоило бы текст.
    }

    /** Применяет Configuration.fontScale к контексту активности. */
    public static Context wrap(Context base) {
        if (base == null) {
            return null;
        }
        try {
            final float scale = SharedConfig.nkgramTextScale();
            if (Math.abs(scale - 1f) < 0.001f) {
                return base;
            }
            final Configuration configuration = new Configuration(base.getResources().getConfiguration());
            configuration.fontScale = configuration.fontScale * scale;
            return base.createConfigurationContext(configuration);
        } catch (Throwable e) {
            FileLog.e("NkgramTypography: cannot wrap context", e);
            return base;
        }
    }

    /**
     * Красит дерево в пользовательский шрифт и, если нужно, масштабирует
     * dp-текст. Базовый размер запоминается один раз, поэтому повторный вызов
     * не «раздувает» текст.
     */
    public static void applyToTree(@Nullable View root, boolean scaleText) {
        if (root == null) {
            return;
        }
        try {
            if (root instanceof TextView) {
                applyToTextView((TextView) root, scaleText);
            }
            if (root instanceof ViewGroup) {
                final ViewGroup group = (ViewGroup) root;
                for (int i = 0; i < group.getChildCount(); i++) {
                    applyToTree(group.getChildAt(i), scaleText);
                }
            }
        } catch (Throwable ignore) {
            // косметика: повреждённый шрифт или уже уничтоженное View
            // не должны ронять экран настроек
        }
    }

    public static void applyToTextView(TextView textView, boolean scaleText) {
        if (textView == null) {
            return;
        }
        try {
            final Typeface regular = getRegularTypeface();
            if (regular != null) {
                final Typeface current = textView.getTypeface();
                final int style = current == null ? Typeface.NORMAL : current.getStyle();
                if ((style & Typeface.BOLD) != 0) {
                    final Typeface bold = getBoldTypeface();
                    textView.setTypeface(bold != null ? bold : regular, style);
                } else {
                    textView.setTypeface(regular, style);
                }
            }
            if (!scaleText) {
                return;
            }
            final float scale = SharedConfig.nkgramTextScale();
            Float baseSize = baseTextSizes.get(textView);
            if (baseSize == null) {
                baseSize = textView.getTextSize();
                baseTextSizes.put(textView, baseSize);
            }
            textView.setTextSize(TypedValue.COMPLEX_UNIT_PX, baseSize * scale);
        } catch (Throwable ignore) {
            // то же: смена шрифта — не повод для краша
        }
    }

    public static String scaleLabel() {
        return SharedConfig.nkgramTextScalePercent() + "%";
    }
}
