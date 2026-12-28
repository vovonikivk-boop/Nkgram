package org.telegram.ui.Components.glass;

import android.graphics.Color;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;

/**
 * NKgram: движок стекла V2 — «толстое» стекло с фаской по кромке.
 * <p>
 * Один шейдер ({@code nkgram_glass_v2_shader}) обслуживает все поверхности: и панели с
 * пилюлей (там он стоит на узле с захваченным фоном), и меню, шторки и попапы (там —
 * на композитном узле). Поэтому класс знает и про смещение узла, и про downsample:
 * шейдер работает в пикселях узла, Java переводит в них экранные dp.
 * <p>
 * Что он делает, в отличие от прежних движков:
 * <ul>
 *     <li>центр остаётся плоским — текст и иконки под стеклом не «плывут»;</li>
 *     <li>кромка получает фаску конечной толщины: нормаль ложится набок, и фон у края
 *     действительно преломляется и сжимается;</li>
 *     <li>по кромке появляется френелевское отражение окружения — то, чего не было ни
 *     в штатном {@code liquid_glass_shader}, ни в V1;</li>
 *     <li>дисперсия R/B идёт по нормали кромки (тонкая радужная кайма), а не по всему
 *     объёму, как в V1;</li>
 *     <li>спекуляр по верхней дуге и потемнение нижней кромки дают объём.</li>
 * </ul>
 */
@RequiresApi(api = Build.VERSION_CODES.TIRAMISU)
public final class NkgramGlassV2Effect {

    private final RenderNode node;
    private final RuntimeShader shader;
    private RenderEffect effect;

    /* «Вкус» стекла: меняется из «Эффектов и стекла». */
    private float dispersion;
    private float reflection = 0.65f;
    private float specular = 0.95f;
    private float reflectWidth = 0.55f;
    private float shine = 16f;
    private float absorption = 0.12f;
    private float blurPx;
    /** Грани на фаске: количество и сила отклонения. */
    private float facetCount = 4f;
    private float facetStrength = 0.18f;
    /** Направление света в плоскости экрана: по умолчанию сверху. */
    private float lightX, lightY = -1f;

    /* Геометрия последнего обновления. */
    private float width = -1f, height = -1f;
    private float bodyX, bodyY;
    private float radiusLeftTop, radiusRightTop, radiusRightBottom, radiusLeftBottom;
    private float thickness = -1f;
    private float intensity = -1f;
    private float index = -1f;
    private float nodeMargin = -1f;
    private int tintColor;
    private float nodeOffsetX, nodeOffsetY;
    private int downsample = 1;

    private boolean dirty = true;

    public NkgramGlassV2Effect(@NonNull RenderNode node) {
        this.node = node;
        this.shader = new RuntimeShader(AndroidUtilities.readRes(R.raw.nkgram_glass_v2_shader));
    }

    /**
     * Дисперсия в пикселях узла, сила отражения, яркость полированной линии по кромке
     * (все 0..1), ширина полосы отражения 0..1, резкость линии 4..48 и сила затемнения
     * нижней толщи 0..1.
     */
    public void setLook(float dispersionPx, float reflection, float specular,
                        float reflectWidth, float shine, float absorption) {
        if (this.dispersion != dispersionPx || this.reflection != reflection || this.specular != specular
                || this.reflectWidth != reflectWidth || this.shine != shine || this.absorption != absorption) {
            this.dispersion = Math.max(0f, dispersionPx);
            this.reflection = Math.max(0f, Math.min(1f, reflection));
            this.specular = Math.max(0f, Math.min(1f, specular));
            this.reflectWidth = Math.max(0f, Math.min(1f, reflectWidth));
            this.shine = Math.max(2f, Math.min(64f, shine));
            this.absorption = Math.max(0f, Math.min(1f, absorption));
            dirty = true;
        }
    }

    /** Грани на фаске: count 2..12, strength 0..1. */
    public void setFacets(float count, float strength) {
        final float c = Math.max(2f, Math.min(12f, count));
        final float s = Math.max(0f, Math.min(1f, strength));
        if (facetCount != c || facetStrength != s) {
            facetCount = c;
            facetStrength = s;
            dirty = true;
        }
    }

    /** Свет: угол в градусах, 0 — сверху, положительный — к левому краю. */
    public void setLightAngle(float degrees) {
        final double rad = Math.toRadians(degrees);
        final float x = (float) Math.sin(rad);
        final float y = (float) -Math.cos(rad);
        if (lightX != x || lightY != y) {
            lightX = x;
            lightY = y;
            dirty = true;
        }
    }

    /** Размытие фона под стеклом, px. Ноль — фон уже размыт источником. */
    public void setBlur(float blurPx) {
        final float value = Math.max(0f, blurPx);
        if (this.blurPx != value) {
            this.blurPx = value;
            dirty = true;
        }
    }

    /**
     * Геометрия формы. Размеры и радиусы — в экранных пикселях, {@code nodeOffsetX/Y} —
     * насколько узел смещён относительно формы, {@code downsample} — сколько экранных
     * пикселей в пикселе узла, {@code nodeMargin} — сколько пикселей узла есть за границей
     * формы (из них берётся фон для преломления и отражения).
     */
    public void update(
            float width, float height,
            float bodyX, float bodyY,
            float radiusLeftTop, float radiusRightTop, float radiusRightBottom, float radiusLeftBottom,
            float thickness, float intensity, float index, float nodeMargin,
            int tintColor,
            float nodeOffsetX, float nodeOffsetY,
            int downsample
    ) {
        if (this.width != width || this.height != height
                || this.bodyX != bodyX || this.bodyY != bodyY
                || this.radiusLeftTop != radiusLeftTop || this.radiusRightTop != radiusRightTop
                || this.radiusRightBottom != radiusRightBottom || this.radiusLeftBottom != radiusLeftBottom
                || this.thickness != thickness || this.intensity != intensity || this.index != index
                || this.nodeMargin != nodeMargin || this.tintColor != tintColor
                || this.nodeOffsetX != nodeOffsetX || this.nodeOffsetY != nodeOffsetY
                || this.downsample != downsample) {
            this.width = width;
            this.height = height;
            this.bodyX = bodyX;
            this.bodyY = bodyY;
            this.radiusLeftTop = radiusLeftTop;
            this.radiusRightTop = radiusRightTop;
            this.radiusRightBottom = radiusRightBottom;
            this.radiusLeftBottom = radiusLeftBottom;
            this.thickness = thickness;
            this.intensity = intensity;
            this.index = index;
            this.nodeMargin = nodeMargin;
            this.tintColor = tintColor;
            this.nodeOffsetX = nodeOffsetX;
            this.nodeOffsetY = nodeOffsetY;
            this.downsample = downsample;
            dirty = true;
        }

        if (!dirty && effect != null) {
            node.setRenderEffect(effect);
            return;
        }
        dirty = false;

        final float scale = 1f / Math.max(downsample, 1);
        final float a = Color.alpha(tintColor) / 255f;
        final float r = Color.red(tintColor) / 255f * a;
        final float g = Color.green(tintColor) / 255f * a;
        final float b = Color.blue(tintColor) / 255f * a;

        // Радиусы идут в том же порядке, что у штатного шейдера: правый-низ, правый-верх,
        // левый-низ, левый-верх — так геометрия совпадает с ним один в один.
        shader.setFloatUniform("radius",
                radiusRightBottom * scale, radiusRightTop * scale,
                radiusLeftBottom * scale, radiusLeftTop * scale);
        shader.setFloatUniform("halfSize", width / 2f * scale, height / 2f * scale);
        shader.setFloatUniform("thickness", Math.max(thickness * scale, 0.75f));
        shader.setFloatUniform("refractIndex", Math.max(1f, index));
        shader.setFloatUniform("refractIntensity", Math.max(0f, intensity));
        shader.setFloatUniform("tint", r, g, b, a);
        shader.setFloatUniform("lightDir", lightX, lightY);
        shader.setFloatUniform("dispersion", dispersion * scale);
        shader.setFloatUniform("reflection", reflection);
        shader.setFloatUniform("specular", specular);
        shader.setFloatUniform("reflectWidth", reflectWidth);
        shader.setFloatUniform("shine", shine);
        shader.setFloatUniform("absorption", absorption);
        shader.setFloatUniform("facetCount", facetCount);
        shader.setFloatUniform("facetStrength", facetStrength);
        shader.setFloatUniform("nodeMargin", Math.max(nodeMargin, 0f) * scale);
        shader.setFloatUniform("center",
                (bodyX + width / 2f - nodeOffsetX) * scale,
                (bodyY + height / 2f - nodeOffsetY) * scale);

        final RenderEffect lens = RenderEffect.createRuntimeShaderEffect(shader, "img");
        // Размытие — отдельное звено цепочки: сначала гасим шум фона, потом преломляем.
        effect = blurPx > 0.05f
                ? RenderEffect.createChainEffect(lens, RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP))
                : lens;
        node.setRenderEffect(effect);
    }

    /** Снимает эффект и забывает геометрию: следующий update соберёт всё заново. */
    public void clear() {
        width = height = -1f;
        thickness = intensity = index = nodeMargin = -1f;
        effect = null;
        dirty = true;
        node.setRenderEffect(null);
    }
}
