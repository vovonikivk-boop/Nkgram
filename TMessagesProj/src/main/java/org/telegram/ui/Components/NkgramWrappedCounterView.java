package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;

import java.util.Locale;

/**
 * NKgram Wrapped: большие числа с «прокруткой».
 * <p>
 * Показываем не статичную цифру, а анимированный счётчик: значение растёт от
 * нуля до итогового числа, поэтому разряды прокручиваются, как в Spotify Wrapped.
 * Шрифт максимально жирный и растянутый по ширине.
 */
public class NkgramWrappedCounterView extends View {

    private static final long DURATION_NS = 1_300_000_000L;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int target;
    private float shown;
    private long startNs;
    private boolean animating;

    public NkgramWrappedCounterView(Context context) {
        super(context);
        paint.setTypeface(Typeface.create("sans-serif-black", Typeface.NORMAL));
        paint.setColor(0xFFFFFFFF);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextScaleX(1.12f);
        paint.setStyle(Paint.Style.FILL);
    }

    /** Запускает прокрутку от нуля к новому значению. */
    public void setValue(int value) {
        target = Math.max(0, value);
        shown = 0f;
        startNs = System.nanoTime();
        animating = true;
        invalidate();
    }

    /** Показать число сразу, без анимации (если слайд открыли повторно). */
    public void jumpToValue(int value) {
        target = Math.max(0, value);
        shown = target;
        animating = false;
        invalidate();
    }

    @Override
    protected void onDraw(android.graphics.Canvas canvas) {
        final int w = getWidth();
        final int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        if (animating) {
            final float progress = Math.min(1f, (System.nanoTime() - startNs) / (float) DURATION_NS);
            // Быстрый старт и мягкое торможение: цифры «пробегают» и останавливаются.
            final float eased = 1f - (float) Math.pow(1f - progress, 3);
            shown = target * eased;
            if (progress < 1f) {
                postInvalidateOnAnimation();
            } else {
                shown = target;
                animating = false;
            }
        }
        final String text = format((int) shown);
        paint.setTextSize(h * 0.78f);
        float measured = paint.measureText(text);
        final float maxWidth = w * 0.96f;
        if (measured > maxWidth && measured > 0) {
            paint.setTextSize(h * 0.78f * maxWidth / measured);
        }
        final Paint.FontMetrics metrics = paint.getFontMetrics();
        final float baseline = h * 0.5f - (metrics.ascent + metrics.descent) * 0.5f;
        canvas.drawText(text, w * 0.5f, baseline, paint);
    }

    /** Тысячи через тонкий пробел: 12 345 678. */
    public static String format(int value) {
        final String digits = String.format(Locale.US, "%d", Math.max(0, value));
        final StringBuilder out = new StringBuilder(digits.length() + digits.length() / 3);
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0 && (digits.length() - i) % 3 == 0) {
                out.append('\u2009');
            }
            out.append(digits.charAt(i));
        }
        return out.toString();
    }

    public static int sp(Context context, float value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value,
                context.getResources().getDisplayMetrics());
    }
}
