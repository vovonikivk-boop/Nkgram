package org.telegram.ui.Components.glass;

import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.MessagesController;

/**
 * NKgram: жидкое стекло нижней пилюли на время перетаскивания кружка.
 * <p>
 * Пока кружок-селектор просто ездит по пилюле, пилюля остаётся обычной. Стоит зажать кружок —
 * он растёт и превращается в стеклянную капсулу-линзу ({@link NkgramTabsLens}): содержимое
 * под ней — стеклянный фон, текст, иконки, аватар, счётчики — втягивается к центру,
 * увеличивается, слегка размывается и расходится по R/B-каналам, как в настоящем
 * преломляющем стекле. Когда ведёшь пальцем, капсула едет за ним, эффект усиливается,
 * а по кромке бежит блик. За её пределами пилюля и экран не меняются.
 * <p>
 * Здесь живёт всё, что должно совпадать в приложении и в превью настроек: ключи, значения
 * по умолчанию, геометрия роста, параметры линзы и сама отрисовка блика. Поэтому ползунок
 * в настройках показывает ровно то, что потом происходит в нижней панели.
 * <p>
 * Рост кружка и блик работают всегда, когда включён переключатель. Линза содержимого
 * дополнительно требует Android 13+ и выключается в энергосбережении. Усиление преломления
 * фона пилюли зависит от {@link LiteMode#FLAG_LIQUID_GLASS} — это штатное стекло Telegram.
 */
public final class NkgramTabsDragGlass {

    private NkgramTabsDragGlass() {
    }

    /* ============================ Настройки ============================ */

    public static final String KEY_ENABLED = "nkgram_tabs_drag_glass";
    public static final String KEY_STRENGTH = "nkgram_tabs_drag_glass_strength";
    public static final String KEY_SCALE = "nkgram_tabs_drag_glass_scale";
    /** NKgram: размытие фона нижней пилюли, dp. */
    public static final String KEY_BLUR = "nkgram_glass_pill_blur";

    public static final boolean DEFAULT_ENABLED = true;
    /** Насколько плотное стекло: 0 — только рост кружка, 1 — максимум. */
    public static final float DEFAULT_STRENGTH = 0.75f;
    /** Во сколько раз вырастает кружок при зажатии. */
    public static final float DEFAULT_SCALE = 1.4f;

    public static final float MIN_SCALE = 1f;
    public static final float MAX_SCALE = 1.7f;

    public static final float DEFAULT_BLUR = 2.5f;
    public static final float MIN_BLUR = 0f;
    public static final float MAX_BLUR = 8f;

    /** Сколько раз за жест максимум меняются uniforms стекла (пересборка render node — дорогая). */
    public static final int INTENSITY_STEPS = 8;

    private static SharedPreferences prefs() {
        return MessagesController.getGlobalMainSettings();
    }

    /** Переключатель в настройках, без оглядки на Lite Mode. */
    public static boolean isSwitchOn() {
        return prefs().getBoolean(KEY_ENABLED, DEFAULT_ENABLED);
    }

    /** Эффект разрешён: включён в настройках и не выключен целиком в Lite Mode. */
    public static boolean isEnabled() {
        return isSwitchOn() && LiteMode.isEnabled(LiteMode.FLAG_LIQUID_GLASS);
    }

    public static float getStrength() {
        final float value = prefs().getFloat(KEY_STRENGTH, DEFAULT_STRENGTH);
        return value < 0f ? 0f : Math.min(value, 1f);
    }

    public static float getMaxScale() {
        final float value = prefs().getFloat(KEY_SCALE, DEFAULT_SCALE);
        return Math.max(MIN_SCALE, Math.min(value, MAX_SCALE));
    }

    public static float getBlur() {
        final float value = prefs().getFloat(KEY_BLUR, DEFAULT_BLUR);
        return Math.max(MIN_BLUR, Math.min(value, MAX_BLUR));
    }

    /* ============================ Геометрия ============================ */

    public static float clamp01(float value) {
        return value < 0f ? 0f : (value > 1f ? 1f : value);
    }

    /** {@code factor} 0 — обычный размер, 1 — полный рост из настроек. */
    public static float scaleFor(float factor) {
        return 1f + (getMaxScale() - 1f) * clamp01(factor);
    }

    /** Во сколько раз поднять интенсивность преломления у стекла пилюли. */
    public static float intensityMultiplierFor(float factor) {
        return 1f + 1.15f * getStrength() * clamp01(factor);
    }

    /** Квантованный шаг фактора: uniforms пересобираются только при переходе на новый шаг. */
    public static int intensityStepFor(float factor) {
        final int step = Math.round(clamp01(factor) * INTENSITY_STEPS);
        return step < 0 ? 0 : Math.min(step, INTENSITY_STEPS);
    }

    public static float factorForStep(int step) {
        return clamp01(step / (float) INTENSITY_STEPS);
    }

    /* ====================== Линза содержимого ====================== */

    /**
     * Активно ли стекло-линза под кружком: переключатель включён, энергосбережение не
     * включено, сила не нулевая и жест уже сдвинулся хотя бы на один шаг.
     * <p>
     * От флага {@link LiteMode#FLAG_LIQUID_GLASS} не зависим сознательно: он управляет
     * преломлением ФОНА самой пилюлей, а линза содержимого — отдельный эффект.
     * Без этой развилки на устройствах, где «Жидкое стекло» в Lite Mode выключено,
     * переключатель выглядел бы сломанным: кружок растёт, а эффекта нет.
     */
    public static boolean isContentLensActive(float factor) {
        return isSwitchOn()
                && !LiteMode.isPowerSaverApplied()
                && getStrength() > 0.001f
                && intensityStepFor(factor) > 0;
    }

    /**
     * Насколько сильно проявлять стекло-капсулу. На зажатии она уже видна (кружок вырос —
     * это стеклянная пилюля выбранного таба, как в iOS), а при движении пальцем
     * доходит до полной силы.
     */
    public static float lensLevel(float glassFactor, float pressFactor) {
        return Math.max(clamp01(glassFactor), 0.55f * clamp01(pressFactor));
    }

    /**
     * Насколько сильно линза втягивает содержимое к центру (0 — плоско, 0.62 — сильная
     * выпуклая линза: у кромки содержимое увеличивается примерно в 2,5 раза).
     */
    public static float lensAmount(float factor) {
        return 0.62f * getStrength() * clamp01(factor);
    }

    /**
     * Дисперсия: насколько R и B расходятся вдоль линзы, в пикселях. Сильнее от ползунка
     * «Преломление RGB» в «Эффектах и стекле».
     */
    public static float lensChroma(float factor) {
        final float rgb = prefs().getFloat("nkgram_glass_refraction", 0f);
        return AndroidUtilities.dp(2.2f) * (1f + 1.5f * Math.max(0f, rgb)) * getStrength() * clamp01(factor);
    }

    /** Лёгкое размытие содержимого под стеклом, в пикселях. */
    public static float lensBlur(float factor) {
        return AndroidUtilities.dp(1.0f) * getStrength() * clamp01(factor);
    }

    /** Плотность белой тонировки стекла. */
    public static float lensGlassAlpha(float factor) {
        return 0.12f * getStrength() * clamp01(factor);
    }

    /** Яркость блика по кромке стеклянной капсулы. */
    public static float lensRimAlpha(float factor) {
        return 0.50f * getStrength() * clamp01(factor);
    }

    /* ============================ Отрисовка ============================ */

    private static final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path path = new Path();
    private static final RectF rect = new RectF();
    private static final RectF strokeRect = new RectF();

    private static Shader glossShader;
    private static int glossShaderTop;
    private static int glossShaderHeight;
    private static int glossShaderTopAlpha;
    private static int glossShaderBottomAlpha;

    /**
     * Блик жидкого стекла ровно по форме пилюли: влажная тонировка, блик сверху,
     * мягкое преломление у нижней кромки и тонкий спекуляр по контуру.
     * <p>
     * Рисуется поверх содержимого ({@code dispatchDraw} → после детей), чтобы текст и
     * иконки табов действительно выглядели лежащими под стеклом, а не поверх него.
     *
     * @param pill   прямоугольник пилюли в координатах канвы
     * @param radius радиус скругления (половина высоты)
     * @param factor 0 — эффекта нет, 1 — полный
     */
    public static void drawDragGloss(Canvas canvas, RectF pill, float radius, float factor) {
        if (!isSwitchOn()) {
            return;
        }
        final float strength = clamp01(factor) * getStrength();
        if (strength <= 0.001f || pill.width() <= 0f || pill.height() <= 0f) {
            return;
        }

        rect.set(pill);
        path.reset();
        path.addRoundRect(rect, radius, radius, Path.Direction.CW);

        canvas.save();
        canvas.clipPath(path);

        // влажная тонировка: стекло чуть плотнее обычной пилюли
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb((int) (255 * 0.055f * strength), 255, 255, 255));
        canvas.drawRect(rect, paint);

        // блик сверху и полоса преломления снизу — один градиент
        paint.setShader(glossShaderFor(rect, strength));
        canvas.drawRect(rect, paint);

        canvas.restore();

        // спекуляр по кромке: тонкая светлая линия ровно по контуру пилюли
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(AndroidUtilities.dp(1f));
        strokeRect.set(rect);
        final float inset = paint.getStrokeWidth() / 2f;
        strokeRect.inset(inset, inset);
        canvas.drawRoundRect(strokeRect, Math.max(0f, radius - inset), Math.max(0f, radius - inset), paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
    }

    private static Shader glossShaderFor(RectF r, float strength) {
        final int topAlpha = Math.max(1, (int) (255 * 0.20f * strength));
        final int bottomAlpha = Math.max(1, (int) (255 * 0.09f * strength));
        final int top = Math.round(r.top);
        final int height = Math.round(r.height());

        if (glossShader != null
                && glossShaderTop == top
                && glossShaderHeight == height
                && glossShaderTopAlpha == topAlpha
                && glossShaderBottomAlpha == bottomAlpha) {
            return glossShader;
        }

        glossShaderTop = top;
        glossShaderHeight = height;
        glossShaderTopAlpha = topAlpha;
        glossShaderBottomAlpha = bottomAlpha;
        glossShader = new LinearGradient(
                0f, top, 0f, top + height,
                new int[]{
                        Color.argb(topAlpha, 255, 255, 255),
                        Color.TRANSPARENT,
                        Color.argb(bottomAlpha, 255, 255, 255)
                },
                new float[]{0f, 0.58f, 1f},
                Shader.TileMode.CLAMP);
        return glossShader;
    }
}
