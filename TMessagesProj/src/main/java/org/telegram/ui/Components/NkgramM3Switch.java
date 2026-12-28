package org.telegram.ui.Components;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.Interpolator;

import androidx.annotation.NonNull;
import androidx.dynamicanimation.animation.FloatValueHolder;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;

/**
 * NKgram: переключатель Material 3 Expressive.
 * <p>
 * Полностью рисуется сам: дорожка-капсула 52×32 dp, ползунок-круг, отдельные цвета для
 * включённого и выключенного состояния и упругая анимация пальца. Нужен потому, что
 * системный Switch и свитч мессенджера рисуются в стиле старого Material 2.
 */
public class NkgramM3Switch extends View {

    private static final int TRACK_WIDTH_DP = 52;
    private static final int TRACK_HEIGHT_DP = 32;
    private static final int THUMB_OFF_DP = 16;
    private static final int THUMB_ON_DP = 24;
    private static final int THUMB_PRESSED_DP = 28;
    private static final int THUMB_MARGIN_DP = 4;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** Галочка и «минус» внутри ползунка: деталь M3 Expressive. */
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path iconPath = new Path();
    private final RectF trackRect = new RectF();
    private final RectF thumbRect = new RectF();

    private boolean checked;
    /** 0 — выключен, 1 — включён: по нему интерполируются цвета и положение ползунка. */
    private float progress;
    /** 0 — палец не на переключателе, 1 — нажат: ползунок слегка увеличивается. */
    private float press;

    private ValueAnimator animator;
    private ValueAnimator pressAnimator;
    private final FloatValueHolder progressHolder = new FloatValueHolder(0f);
    private final FloatValueHolder pressHolder = new FloatValueHolder(0f);
    private SpringAnimation progressSpring;
    private SpringAnimation pressSpring;

    public NkgramM3Switch(Context context) {
        super(context);
        setWillNotDraw(false);
        strokePaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);
        trackRect.setEmpty();
    }

    public boolean isChecked() {
        return checked;
    }

    public void setChecked(boolean checked) {
        setChecked(checked, false);
    }

    public void setChecked(boolean checked, boolean animated) {
        if (this.checked == checked && (progressSpring == null || !progressSpring.isRunning()) && (animator == null || !animator.isRunning())) {
            this.checked = checked;
            progress = checked ? 1f : 0f;
            progressHolder.setValue(progress);
            invalidate();
            return;
        }
        this.checked = checked;
        final float from = progress;
        final float to = checked ? 1f : 0f;
        if (!animated || !SharedConfig.nkgramSpringAnimationsEnabled()) {
            cancelAnimator();
            progress = to;
            progressHolder.setValue(to);
            invalidate();
            return;
        }
        cancelAnimator();
        progressHolder.setValue(from);
        progressSpring = new SpringAnimation(progressHolder);
        progressSpring.setSpring(new SpringForce(to)
                .setDampingRatio(0.62f)
                .setStiffness(380f));
        progressSpring.addUpdateListener((animation, value, velocity) -> {
            progress = Math.max(0f, Math.min(1f, value));
            invalidate();
        });
        progressSpring.animateToFinalPosition(to);
        progressSpring.start();
    }

    /**
     * Состояние нажатия приходит из строки настроек: сама строка — единственная цель
     * нажатия, поэтому свитч не ловит тапы и не может сработать дважды.
     */
    public void setPressedState(boolean pressed) {
        final float to = pressed ? 1f : 0f;
        if (press == to) {
            return;
        }
        if (pressSpring != null) {
            pressSpring.cancel();
            pressSpring = null;
        }
        if (!SharedConfig.nkgramSpringAnimationsEnabled()) {
            press = to;
            pressHolder.setValue(to);
            invalidate();
            return;
        }
        pressHolder.setValue(press);
        pressSpring = new SpringAnimation(pressHolder);
        pressSpring.setSpring(new SpringForce(to)
                .setDampingRatio(0.72f)
                .setStiffness(520f));
        pressSpring.addUpdateListener((animation, value, velocity) -> {
            press = Math.max(0f, Math.min(1f, value));
            invalidate();
        });
        pressSpring.animateToFinalPosition(to);
        pressSpring.start();
    }

    private void cancelAnimator() {
        if (animator != null) {
            animator.removeAllUpdateListeners();
            animator.cancel();
            animator = null;
        }
        if (progressSpring != null) {
            progressSpring.cancel();
            progressSpring = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        cancelAnimator();
        if (pressAnimator != null) {
            pressAnimator.cancel();
            pressAnimator = null;
        }
        if (pressSpring != null) {
            pressSpring.cancel();
            pressSpring = null;
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int width = AndroidUtilities.dp(TRACK_WIDTH_DP) + getPaddingLeft() + getPaddingRight();
        final int height = AndroidUtilities.dp(NkgramM3.TOUCH_TARGET_DP) + getPaddingTop() + getPaddingBottom();
        setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        final float trackWidth = AndroidUtilities.dp(TRACK_WIDTH_DP);
        /*
         * Squish: при нажатии дорожка становится чуть выше — «мягкий» отклик
         * M3 Expressive. Высота ползунка при этом не меняется.
         */
        final float trackHeight = AndroidUtilities.dp(TRACK_HEIGHT_DP) + AndroidUtilities.dp(2) * press;
        final float radius = trackHeight / 2f;

        final float cx = getWidth() / 2f;
        final float cy = getHeight() / 2f;
        trackRect.set(cx - trackWidth / 2f, cy - trackHeight / 2f, cx + trackWidth / 2f, cy + trackHeight / 2f);

        final Interpolator easing = NkgramM3.standard();
        final float t = easing.getInterpolation(Math.max(0f, Math.min(1f, progress)));

        // дорожка: выключена — тональная, включена — акцент
        final int offTrack = NkgramM3Colors.track();
        final int onTrack = NkgramM3Colors.primary();
        trackPaint.setStyle(Paint.Style.FILL);
        trackPaint.setColor(blend(offTrack, onTrack, t));
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint);

        // выключенное состояние: обводка onSurfaceVariant, как в M3
        if (t < 0.999f) {
            strokePaint.setStrokeWidth(AndroidUtilities.dp(2));
            strokePaint.setColor(NkgramM3Colors.onSurfaceVariant());
            strokePaint.setAlpha(Math.round(255 * (1f - t)));
            canvas.drawRoundRect(trackRect, radius, radius, strokePaint);
        }

        // ползунок: слева маленький (выключен), справа большой (включён)
        final float thumbSizeOff = AndroidUtilities.dp(THUMB_OFF_DP);
        final float thumbSizeOn = AndroidUtilities.dp(THUMB_ON_DP);
        final float pressedExtra = AndroidUtilities.dp(THUMB_PRESSED_DP - THUMB_ON_DP) * press;
        final float thumbSize = thumbSizeOff + (thumbSizeOn - thumbSizeOff) * t + pressedExtra;

        final float margin = AndroidUtilities.dp(THUMB_MARGIN_DP);
        final float startCenter = trackRect.left + margin + thumbSizeOff / 2f;
        final float endCenter = trackRect.right - margin - thumbSizeOff / 2f;
        final float thumbCx = startCenter + (endCenter - startCenter) * t;
        final float thumbCy = trackRect.centerY();

        // нажатие: мягкое свечение вокруг ползунка — «дыхание» M3 Expressive
        if (press > 0.01f) {
            haloPaint.setColor(NkgramM3Colors.primary());
            haloPaint.setAlpha(Math.round(56 * press * (0.45f + 0.55f * t)));
            canvas.drawCircle(thumbCx, thumbCy, thumbSize * 0.95f, haloPaint);
        }

        thumbPaint.setStyle(Paint.Style.FILL);
        thumbPaint.setColor(blend(NkgramM3Colors.onSurfaceVariant(), NkgramM3Colors.onPrimary(), t));
        thumbRect.set(
                thumbCx - thumbSize / 2f, thumbCy - thumbSize / 2f,
                thumbCx + thumbSize / 2f, thumbCy + thumbSize / 2f);
        canvas.drawOval(thumbRect, thumbPaint);

        // === NKgram: галочка при включении, «минус» при выключении ===
        // Галочка проявляется вместе с ползунком, «минус» угасает — без резкой смены знака.
        final float checkAlpha = Math.max(0f, Math.min(1f, t));
        final float minusAlpha = Math.max(0f, Math.min(1f, 1f - t));
        if (checkAlpha > 0.05f) {
            iconPaint.setStrokeWidth(AndroidUtilities.dpf2(2.1f));
            iconPaint.setColor(NkgramM3Colors.onPrimary());
            iconPaint.setAlpha(Math.round(255 * checkAlpha));
            iconPath.reset();
            iconPath.moveTo(thumbCx - thumbSize * 0.22f, thumbCy + thumbSize * 0.02f);
            iconPath.lineTo(thumbCx - thumbSize * 0.02f, thumbCy + thumbSize * 0.20f);
            iconPath.lineTo(thumbCx + thumbSize * 0.24f, thumbCy - thumbSize * 0.16f);
            canvas.drawPath(iconPath, iconPaint);
        }
        if (minusAlpha > 0.05f) {
            iconPaint.setStrokeWidth(AndroidUtilities.dpf2(2f));
            iconPaint.setColor(NkgramM3Colors.onSurfaceVariant());
            iconPaint.setAlpha(Math.round(220 * minusAlpha));
            canvas.drawLine(
                    thumbCx - thumbSize * 0.22f, thumbCy,
                    thumbCx + thumbSize * 0.22f, thumbCy, iconPaint);
        }
    }

    private static int blend(int from, int to, float t) {
        if (t <= 0f) {
            return from;
        }
        if (t >= 1f) {
            return to;
        }
        final float inv = 1f - t;
        return (Math.round(255 * (android.graphics.Color.alpha(from) * inv + android.graphics.Color.alpha(to) * t)) << 24)
                | (Math.round(android.graphics.Color.red(from) * inv + android.graphics.Color.red(to) * t) << 16)
                | (Math.round(android.graphics.Color.green(from) * inv + android.graphics.Color.green(to) * t) << 8)
                | Math.round(android.graphics.Color.blue(from) * inv + android.graphics.Color.blue(to) * t);
    }
}
