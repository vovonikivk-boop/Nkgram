package org.telegram.ui.Components.glass;

import android.annotation.SuppressLint;
import android.graphics.RectF;
import android.os.Build;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.R;

/**
 * NKgram: движок жидкого стекла для нижней пилюли — стеклянная капсула-линза под кружком.
 * <p>
 * Всё, что нарисовано под капсулой (стеклянный фон пилюли, текст, иконки, аватар, счётчики),
 * проходит через AGSL-шейдер {@code nkgram_tabs_lens_shader}: содержимое втягивается
 * к центру капсулы, увеличивается (до ~2× на кромке), слегка размывается и расходится
 * по R/B-каналам. Шейдер же рисует тонировку и яркий блик по кромке стекла.
 * <p>
 * Капсула совпадает с формой растущего кружка-селектора (стадион) и двигается вместе
 * с пальцем. За её пределами шейдер возвращает пиксели как есть, поэтому пилюля
 * и экран вокруг не затрагиваются. Работает на Android 13+ на аппаратном canvas.
 * <p>
 * Uniforms обновляются каждый кадр, {@link android.graphics.RenderEffect} создаётся
 * один раз — как в движке motion-blur проекта, где uniforms читаются на отрисовке.
 */
@SuppressLint("NewApi")
public final class NkgramTabsLens {

    private static final float MIN_VISIBLE_FACTOR = 0.001f;

    // Object, чтобы на Android < 33 в верификатор не попадали RenderEffect/RuntimeShader.
    private final Object impl;

    /** Можно ли ставить линзу на это view: Android 13+ и аппаратная отрисовка. */
    public static boolean isSupported(@NonNull View view) {
        return Build.VERSION.SDK_INT >= 33 && view.isHardwareAccelerated();
    }

    public NkgramTabsLens() {
        Object created = null;
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                created = new Impl();
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
        impl = created;
    }

    /**
     * Ставит/обновляет линзу. {@code lensRect} — прямоугольник капсулы (кружка),
     * {@code factor} 0 — эффекта нет, 1 — полная сила.
     *
     * @return {@code true}, если RenderEffect стоит на вью и эффект реально работает.
     */
    public boolean apply(@NonNull View view, @NonNull RectF lensRect, float factor) {
        if (impl == null) {
            return false;
        }
        if (factor <= MIN_VISIBLE_FACTOR || lensRect.width() <= 0f || lensRect.height() <= 0f) {
            clear(view);
            return false;
        }
        return ((Impl) impl).apply(view, lensRect, factor);
    }

    /** Снимает линзу с вью. */
    public void clear(@NonNull View view) {
        if (impl != null) {
            ((Impl) impl).clear(view);
        }
    }

    @RequiresApi(33)
    private static final class Impl {
        private final android.graphics.RuntimeShader shader;
        private android.graphics.RenderEffect effect;
        /** Какой эффект сейчас стоит на вью: getRenderEffect() в публичном API View нет. */
        private android.graphics.RenderEffect installed;

        /*
         * RenderEffect запекает uniforms в момент создания — обновление RuntimeShader
         * после этого на экране не отражается. Поэтому запоминаем последние значения
         * и пересобираем эффект, когда капсула сдвинулась/изменилась. Порог по центру
         * 2 px: капсула двигается вслед за пальцем без видимых ступенек.
         */
        private float lastCenterX = Float.NaN, lastCenterY = Float.NaN;
        private float lastHalfWidth, lastHalfHeight;
        private float lastAmount, lastChroma, lastBlur, lastGlass, lastRim;

        private boolean disabled;
        private boolean appliedOnce;

        Impl() {
            shader = new android.graphics.RuntimeShader(AndroidUtilities.readRes(R.raw.nkgram_tabs_lens_shader));
        }

        boolean apply(@NonNull View view, @NonNull RectF lensRect, float factor) {
            if (disabled) {
                return false;
            }
            final float value = NkgramTabsDragGlass.clamp01(factor);
            final float cx = lensRect.centerX();
            final float cy = lensRect.centerY();
            final float halfWidth = lensRect.width() / 2f;
            final float halfHeight = lensRect.height() / 2f;
            final float amount = NkgramTabsDragGlass.lensAmount(value);
            final float chroma = NkgramTabsDragGlass.lensChroma(value);
            final float blur = NkgramTabsDragGlass.lensBlur(value);
            final float glass = NkgramTabsDragGlass.lensGlassAlpha(value);
            final float rim = NkgramTabsDragGlass.lensRimAlpha(value);

            final boolean changed = effect == null
                    || !(Math.abs(cx - lastCenterX) < 2f)
                    || !(Math.abs(cy - lastCenterY) < 2f)
                    || !(Math.abs(halfWidth - lastHalfWidth) < 0.75f)
                    || !(Math.abs(halfHeight - lastHalfHeight) < 0.75f)
                    || !(Math.abs(amount - lastAmount) < 0.01f)
                    || !(Math.abs(chroma - lastChroma) < 0.1f)
                    || !(Math.abs(blur - lastBlur) < 0.1f)
                    || !(Math.abs(glass - lastGlass) < 0.005f)
                    || !(Math.abs(rim - lastRim) < 0.01f);

            try {
                if (changed) {
                    shader.setFloatUniform("lensCenter", cx, cy);
                    shader.setFloatUniform("lensHalf", halfWidth, halfHeight);
                    shader.setFloatUniform("lensAmount", amount);
                    shader.setFloatUniform("lensChroma", chroma);
                    shader.setFloatUniform("lensBlur", blur);
                    shader.setFloatUniform("glassAlpha", glass);
                    shader.setFloatUniform("rimAlpha", rim);
                    effect = android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "img");
                    view.setRenderEffect(effect);
                    installed = effect;

                    lastCenterX = cx;
                    lastCenterY = cy;
                    lastHalfWidth = halfWidth;
                    lastHalfHeight = halfHeight;
                    lastAmount = amount;
                    lastChroma = chroma;
                    lastBlur = blur;
                    lastGlass = glass;
                    lastRim = rim;
                } else if (installed != effect) {
                    view.setRenderEffect(effect);
                    installed = effect;
                }
                if (!appliedOnce) {
                    appliedOnce = true;
                    FileLog.d("NkgramTabsLens: AGSL glass lens applied");
                }
                return true;
            } catch (Throwable t) {
                // На части устройств/эмуляторов runtime-эффект недоступен: без линзы,
                // но без падения в жесте.
                disabled = true;
                clear(view);
                FileLog.e("NkgramTabsLens: AGSL unavailable", t);
                return false;
            }
        }

        void clear(@NonNull View view) {
            effect = null;
            installed = null;
            lastCenterX = Float.NaN;
            try {
                view.setRenderEffect(null);
            } catch (Throwable ignore) {
            }
        }
    }
}
