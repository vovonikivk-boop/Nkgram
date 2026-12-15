package org.telegram.ui.Components.glass;

import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;

/**
 * NKgram: преломление ФОНА нижней пилюли.
 * <p>
 * В отличие от {@link NkgramTabsLens}, который искажает всё view вместе с иконками,
 * этот эффект ставится на внутренний RenderNode фонового drawable: он видит только
 * захваченные страницы за пилюлей и тонировку. Поэтому фон под панелью реально
 * преломляется, размывается и увеличивается, а текст и иконки табов остаются
 * резкими поверх.
 * <p>
 * Шейдер тот же, что у капсулы ({@code nkgram_tabs_lens_shader}), но без стеклянной
 * заливки и блика — их рисует сам drawable. Размытие — отдельный RenderEffect в цепочке,
 * его радиус берётся из настройки «Размытие фона».
 */
@RequiresApi(33)
public final class NkgramPillLensEffect {

    private final RenderNode node;
    private final RuntimeShader shader;
    private RenderEffect effect;

    /**
     * NKgram: сила линзы. У пилюли — 1, у больших меню — меньше: на широкой
     * поверхности полная сила читается как «рыбий глаз», а не как стекло.
     */
    private float amountScale = 1f;

    /** Радиус скругления формы в пикселях: -1 — стадион (по умолчанию, как у пилюли). */
    private float cornerRadius = -1f;

    private int width = -1;
    private int height = -1;
    private float lastBlur = -1f;
    private float lastAmount = -1f;
    private float lastChroma = -1f;
    private float lastRadius = -1f;

    public NkgramPillLensEffect(@NonNull RenderNode node) {
        this.node = node;
        shader = new RuntimeShader(AndroidUtilities.readRes(R.raw.nkgram_tabs_lens_shader));
    }

    public void setAmountScale(float scale) {
        this.amountScale = Math.max(0.05f, Math.min(2f, scale));
    }

    /**
     * NKgram: радиус углов формы. Пилюля оставляет -1 (стадион), меню передаёт
     * свой радиус — иначе линза рисует круг/капсулу внутри прямоугольника.
     */
    public void setCornerRadius(float radiusPx) {
        this.cornerRadius = Math.max(-1f, radiusPx);
    }

    /** Пересобирает эффект под текущий размер и настройки: uniforms запекаются в RenderEffect. */
    public void update(int width, int height) {
        if (width <= 0 || height <= 0) {
            node.setRenderEffect(null);
            return;
        }
        final float blurDp = NkgramTabsDragGlass.getBlur();
        final float intensity = MessagesController.getGlobalMainSettings().getFloat("nkgram_glass_intensity", 1f);
        final float refraction = MessagesController.getGlobalMainSettings().getFloat("nkgram_glass_refraction", 0f);
        final float amount = 0.16f * Math.max(0.5f, Math.min(1.8f, intensity)) * amountScale;
        final float chroma = AndroidUtilities.dp(2f) * (1f + 2f * Math.max(0f, refraction));
        final float radius = cornerRadius >= 0f
                ? cornerRadius
                : Math.min(width, height) / 2f;

        if (this.width == width && this.height == height && effect != null
                && Math.abs(lastBlur - blurDp) < 0.01f
                && Math.abs(lastAmount - amount) < 0.001f
                && Math.abs(lastChroma - chroma) < 0.01f
                && Math.abs(lastRadius - radius) < 0.1f) {
            node.setRenderEffect(effect);
            return;
        }
        this.width = width;
        this.height = height;
        lastBlur = blurDp;
        lastAmount = amount;
        lastChroma = chroma;
        lastRadius = radius;

        final float centerX = width / 2f;
        final float centerY = height / 2f;
        shader.setFloatUniform("lensCenter", centerX, centerY);
        shader.setFloatUniform("lensHalf", centerX, centerY);
        shader.setFloatUniform("lensRadius", radius);
        shader.setFloatUniform("lensAmount", amount);
        shader.setFloatUniform("lensChroma", chroma);
        shader.setFloatUniform("lensBlur", 0f);
        shader.setFloatUniform("glassAlpha", 0f);
        shader.setFloatUniform("rimAlpha", 0f);

        final RenderEffect lens = RenderEffect.createRuntimeShaderEffect(shader, "img");
        final float blurPx = AndroidUtilities.dp(blurDp);
        // Сначала размываем захваченный фон, потом прогоняем его через линзу.
        effect = blurPx > 0.05f
                ? RenderEffect.createChainEffect(lens, RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP))
                : lens;
        node.setRenderEffect(effect);
    }

    public void clear() {
        width = height = -1;
        effect = null;
        lastBlur = lastAmount = lastChroma = lastRadius = -1f;
        node.setRenderEffect(null);
    }
}
