package org.telegram.ui.Components.glass;

import android.content.SharedPreferences;
import android.os.Build;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessagesController;

/**
 * NKgram: варианты движка стекла и настройки каждого из них.
 * <p>
 * В приложении два движка:
 * <ul>
 *     <li><b>V1, «классическое»</b> — прежнее поведение: {@link NkgramPillLensEffect} для
 *     меню и шторок и штатный {@code liquid_glass_shader} для панелей. Слабая выпуклая
 *     линза по всему объёму, блик отдельной кистью, отражений нет;</li>
 *     <li><b>V2, «улучшенное»</b> — {@link NkgramGlassV2Effect}: плоский центр, фаска по
 *     кромке, трёхслойное отражение (зеркало за кромкой, сдержанный блик, полированная
 *     линия), дисперсия R/B по нормали и затемнение нижней толщи.</li>
 * </ul>
 * По умолчанию включён V2 (Android 13+): сдержанный блик у кромки и тонкая яркая
 * линия по ней.
 * <p>
 * Все параметры V2 живут отдельно от общих ползунков «Параметры преломления» (те
 * относятся к V1 и к штатному шейдеру), поэтому двигать их можно независимо.
 */
public final class NkgramGlassVariant {

    private NkgramGlassVariant() {
    }

    public static final String KEY_VARIANT = "nkgram_glass_variant";

    public static final int VARIANT_V1 = 0;
    public static final int VARIANT_V2 = 1;

    /** NKgram: V2 по умолчанию — новое стекло включено сразу, без похода в настройки. */
    public static final int DEFAULT_VARIANT = VARIANT_V2;

    /** Названия для строки выбора в «Эффектах и стекле»: индекс совпадает со значением настройки. */
    public static final String[] CHOICE_NAMES = {
            "Классическое (V1)",
            "Улучшенное (V2) — преломление и отражение по краям"
    };

    /** Растёт при смене варианта или любого параметра V2: живые drawable пересобирают эффект. */
    private static int generation = 1;

    private static SharedPreferences prefs() {
        return MessagesController.getGlobalMainSettings();
    }

    public static int getVariant() {
        final int variant = prefs().getInt(KEY_VARIANT, DEFAULT_VARIANT);
        return variant == VARIANT_V1 ? VARIANT_V1 : VARIANT_V2;
    }

    public static void setVariant(int variant) {
        final int value = variant == VARIANT_V1 ? VARIANT_V1 : VARIANT_V2;
        if (getVariant() != value) {
            prefs().edit().putInt(KEY_VARIANT, value).apply();
            generation++;
        }
    }

    public static boolean isV2Available() {
        return Build.VERSION.SDK_INT >= 33;
    }

    /** Выбран ли V2 (без учёта версии системы). */
    public static boolean isV2Selected() {
        return getVariant() == VARIANT_V2;
    }

    /** Идёт ли отрисовка через V2 прямо сейчас. */
    public static boolean useV2() {
        return isV2Available() && isV2Selected();
    }

    public static int generation() {
        return generation;
    }

    /**
     * NKgram: параметр V2 поменялся — открытые панели и пилюля должны собрать эффект
     * заново, иначе новое значение увидят только новые поверхности.
     */
    public static void invalidateLook() {
        generation++;
    }

    /* ============================ V2: ползунки ============================ */

    public static final String KEY_V2_THICKNESS = "nkgram_glass_v2_thickness";
    public static final String KEY_V2_BEND = "nkgram_glass_v2_bend";
    public static final String KEY_V2_INDEX = "nkgram_glass_v2_index";
    public static final String KEY_V2_REFLECTION = "nkgram_glass_v2_reflection";
    public static final String KEY_V2_WIDTH = "nkgram_glass_v2_width";
    public static final String KEY_V2_SPECULAR = "nkgram_glass_v2_specular";
    public static final String KEY_V2_SHINE = "nkgram_glass_v2_shine";
    public static final String KEY_V2_DISPERSION = "nkgram_glass_v2_dispersion";
    public static final String KEY_V2_ABSORPTION = "nkgram_glass_v2_absorption";
    public static final String KEY_V2_LIGHT = "nkgram_glass_v2_light";

    /* Значения по умолчанию — «как на iPhone»: ровный центр и тонкая кромка. */
    public static final float DEF_V2_THICKNESS = 13f;
    public static final float DEF_V2_BEND = 1f;
    public static final float DEF_V2_INDEX = 1.5f;
    public static final float DEF_V2_REFLECTION = 0.55f;
    public static final float DEF_V2_WIDTH = 0.55f;
    public static final float DEF_V2_SPECULAR = 0.85f;
    public static final float DEF_V2_SHINE = 16f;
    public static final float DEF_V2_DISPERSION = 0.25f;
    public static final float DEF_V2_ABSORPTION = 0.2f;
    public static final float DEF_V2_LIGHT = 0f;

    public static final float MIN_V2_THICKNESS = 3f;
    public static final float MAX_V2_THICKNESS = 24f;
    public static final float MIN_V2_BEND = 0.2f;
    public static final float MAX_V2_BEND = 2f;
    public static final float MIN_V2_INDEX = 1.05f;
    public static final float MAX_V2_INDEX = 1.9f;
    public static final float MIN_V2_SHINE = 4f;
    public static final float MAX_V2_SHINE = 48f;
    public static final float MIN_V2_LIGHT = -90f;
    public static final float MAX_V2_LIGHT = 90f;

    private static float clamped(String key, float def, float min, float max) {
        final float value = prefs().getFloat(key, def);
        return Math.max(min, Math.min(max, value));
    }

    /** Толщина фаски по кромке, dp. */
    public static float v2ThicknessDp() {
        return clamped(KEY_V2_THICKNESS, DEF_V2_THICKNESS, MIN_V2_THICKNESS, MAX_V2_THICKNESS);
    }

    /** Сила преломления: 0.2 — едва гнёт, 2 — сильная линза. */
    public static float v2Bend() {
        return clamped(KEY_V2_BEND, DEF_V2_BEND, MIN_V2_BEND, MAX_V2_BEND);
    }

    /** Показатель преломления стекла. */
    public static float v2Index() {
        return clamped(KEY_V2_INDEX, DEF_V2_INDEX, MIN_V2_INDEX, MAX_V2_INDEX);
    }

    /** Сила отражения: зеркало за кромкой + широкий блик, 0..1. */
    public static float v2Reflection() {
        return clamped(KEY_V2_REFLECTION, DEF_V2_REFLECTION, 0f, 1f);
    }

    /** Ширина полосы отражения, 0..1. */
    public static float v2ReflectWidth() {
        return clamped(KEY_V2_WIDTH, DEF_V2_WIDTH, 0f, 1f);
    }

    /** Яркость полированной линии по кромке, 0..1. */
    public static float v2Specular() {
        return clamped(KEY_V2_SPECULAR, DEF_V2_SPECULAR, 0f, 1f);
    }

    /** Резкость линии по кромке: меньше — мягкий блик, больше — тонкая нить. */
    public static float v2Shine() {
        return clamped(KEY_V2_SHINE, DEF_V2_SHINE, MIN_V2_SHINE, MAX_V2_SHINE);
    }

    /** Радужная кайма, 0..1. */
    public static float v2Dispersion() {
        return clamped(KEY_V2_DISPERSION, DEF_V2_DISPERSION, 0f, 1f);
    }

    /** Затемнение нижней толщи, 0..1. */
    public static float v2Absorption() {
        return clamped(KEY_V2_ABSORPTION, DEF_V2_ABSORPTION, 0f, 1f);
    }

    /** Направление света в градусах: 0 — сверху, положительное — к левому краю. */
    public static float v2LightDegrees() {
        return clamped(KEY_V2_LIGHT, DEF_V2_LIGHT, MIN_V2_LIGHT, MAX_V2_LIGHT);
    }

    /** Дисперсия R/B в пикселях: ползунок 0..1 умножается на 2.6 dp. */
    public static float v2DispersionPx() {
        return AndroidUtilities.dpf2(2.6f) * v2Dispersion();
    }

    /**
     * Толщина фаски в пикселях для V2: свой ползунок в dp, но не больше четверти меньшей
     * стороны — иначе на маленькой пилюле от плоского центра ничего не остаётся.
     */
    public static float v2ThicknessPx(float bodyWidth, float bodyHeight) {
        final float minSide = Math.min(bodyWidth, bodyHeight);
        return Math.max(Math.min(AndroidUtilities.dpf2(v2ThicknessDp()), minSide / 4f), 2f);
    }

    /* ============================ V2: пресеты ============================ */

    public static final String KEY_V2_PRESET = "nkgram_glass_v2_preset";

    public static final int PRESET_IOS = 0;
    public static final int PRESET_MAX = 1;
    public static final int PRESET_SOFT = 2;

    public static final String[] PRESET_NAMES = {
            "Как на iPhone",
            "Максимум",
            "Сдержанный"
    };

    public static int getPreset() {
        final int value = prefs().getInt(KEY_V2_PRESET, PRESET_IOS);
        return value < 0 || value >= PRESET_NAMES.length ? PRESET_IOS : value;
    }

    /** Ставит весь набор параметров V2 одним нажатием. */
    public static void applyPreset(int preset) {
        final float thickness, bend, index, reflection, width, specular, shine, dispersion, absorption, light;
        switch (preset) {
            case PRESET_MAX:
                thickness = 18f;
                bend = 1.4f;
                index = 1.62f;
                reflection = 0.72f;
                width = 0.8f;
                specular = 1f;
                shine = 24f;
                dispersion = 0.5f;
                absorption = 0.3f;
                light = 0f;
                break;
            case PRESET_SOFT:
                thickness = 9f;
                bend = 0.75f;
                index = 1.42f;
                reflection = 0.34f;
                width = 0.45f;
                specular = 0.6f;
                shine = 10f;
                dispersion = 0.12f;
                absorption = 0.12f;
                light = 0f;
                break;
            default:
                // «Как на iPhone»: сдержанный блик у кромки и тонкая полированная линия.
                thickness = DEF_V2_THICKNESS;
                bend = DEF_V2_BEND;
                index = DEF_V2_INDEX;
                reflection = DEF_V2_REFLECTION;
                width = DEF_V2_WIDTH;
                specular = DEF_V2_SPECULAR;
                shine = DEF_V2_SHINE;
                dispersion = DEF_V2_DISPERSION;
                absorption = DEF_V2_ABSORPTION;
                light = DEF_V2_LIGHT;
                break;
        }
        prefs().edit()
                .putInt(KEY_V2_PRESET, preset)
                .putFloat(KEY_V2_THICKNESS, thickness)
                .putFloat(KEY_V2_BEND, bend)
                .putFloat(KEY_V2_INDEX, index)
                .putFloat(KEY_V2_REFLECTION, reflection)
                .putFloat(KEY_V2_WIDTH, width)
                .putFloat(KEY_V2_SPECULAR, specular)
                .putFloat(KEY_V2_SHINE, shine)
                .putFloat(KEY_V2_DISPERSION, dispersion)
                .putFloat(KEY_V2_ABSORPTION, absorption)
                .putFloat(KEY_V2_LIGHT, light)
                .apply();
        invalidateLook();
    }

    /* ============================ Общие параметры (V1 и штатный шейдер) ============================ */

    /** «Ширина отражения»: у V1 — толщина фаски штатного шейдера. */
    public static float reflectionPref() {
        final float value = prefs().getFloat("nkgram_glass_reflection", 1f);
        return Math.max(0.5f, Math.min(2f, value));
    }

    /** «Преломление RGB»: расхождение каналов у V1. */
    public static float refractionPref() {
        final float value = prefs().getFloat("nkgram_glass_refraction", 0f);
        return Math.max(0f, Math.min(0.6f, value));
    }

    /** «Интенсивность»: сила линзы у V1. */
    public static float intensityPref() {
        final float value = prefs().getFloat("nkgram_glass_intensity", 1f);
        return Math.max(0.3f, Math.min(1.8f, value));
    }

    /** Толщина фаски штатного шейдера (V1), в пикселях. */
    public static float thicknessPx(float customThicknessPx, float bodyWidth, float bodyHeight) {
        final float base = customThicknessPx > 0 ? customThicknessPx : AndroidUtilities.dpf2(11f);
        final float minSide = Math.min(bodyWidth, bodyHeight);
        return Math.max(Math.min(base * reflectionPref(), minSide / 5f), 1f);
    }
}
