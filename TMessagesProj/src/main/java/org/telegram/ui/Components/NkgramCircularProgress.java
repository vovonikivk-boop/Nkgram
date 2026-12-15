package org.telegram.ui.Components;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;

/**
 * NKgram: круговой индикатор Material 3 Expressive.
 * <p>
 * Вместо классического «колёсика» из одинаковых спиц рисуем сегментированное кольцо:
 * три дуги с воздушными зазорами, скруглёнными концами и градиентом от {@code primary}
 * к более глубокому тону. В indetermininate-режиме дуги continuously вращаются и
 * «дышат» длиной — это тот самый segmented circular progress из Material 3.
 * <p>
 * Геометрия считается в {@link RectF} и рисуется напрямую через {@link Canvas#drawArc};
 * Path не создаётся, поэтому кадр не порождает мусора. Перерисовка запрашивается только
 * пока индикатор действительно движется, а при откреплении от окна аниматор отменяется.
 */
public class NkgramCircularProgress extends View {

    public static final int STATE_IDLE = 0;
    public static final int STATE_ACTIVE = 1;
    public static final int STATE_PAUSED = 2;
    public static final int STATE_COMPLETE = 3;
    public static final int STATE_ERROR = 4;

    private static final int ERROR_COLOR = 0xFFE5484D;
    /** Зазор между сегментами кольца, градусы. */
    private static final float SEGMENT_GAP = 12f;
    /** Скорость вращения indetermininate-кольца, градусы в секунду. */
    private static final float ROTATION_SPEED = 210f;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private float targetProgress;
    private float shownProgress;
    private int state = STATE_IDLE;
    private boolean indeterminate;

    private float rotation;
    private long lastFrameTime;
    private ValueAnimator progressAnimator;

    private int trackColor;
    private int arcColor;
    private int arcColorEnd;
    private int cachedWidth = -1;
    private int cachedHeight = -1;

    public NkgramCircularProgress(Context context) {
        super(context);
        setWillNotDraw(false);
        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
    }

    /* ============================ API ============================ */

    public void setProgress(float value, boolean animated) {
        final float clamped = Math.max(0f, Math.min(1f, value));
        if (!animated || !NkgramM3.animationsEnabled()) {
            targetProgress = clamped;
            cancelProgressAnimation();
            shownProgress = clamped;
            invalidate();
            return;
        }
        if (Math.abs(clamped - targetProgress) < 0.0005f) {
            return;
        }
        targetProgress = clamped;
        cancelProgressAnimation();
        progressAnimator = ValueAnimator.ofFloat(shownProgress, clamped);
        progressAnimator.setDuration(260);
        progressAnimator.setInterpolator(NkgramM3.emphasizedDecelerate());
        progressAnimator.addUpdateListener(animation -> {
            shownProgress = (float) animation.getAnimatedValue();
            invalidate();
        });
        progressAnimator.start();
    }

    public void setState(int newState) {
        if (state == newState) {
            return;
        }
        state = newState;
        if (newState == STATE_COMPLETE) {
            setProgress(1f, true);
        }
        lastFrameTime = 0;
        invalidate();
    }

    public int getState() {
        return state;
    }

    public void setIndeterminate(boolean value) {
        if (indeterminate == value) {
            return;
        }
        indeterminate = value;
        lastFrameTime = 0;
        invalidate();
    }

    public boolean isIndeterminate() {
        return indeterminate;
    }

    private void cancelProgressAnimation() {
        if (progressAnimator != null) {
            progressAnimator.cancel();
            progressAnimator = null;
        }
    }

    /* ============================ Жизненный цикл ============================ */

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        cachedWidth = w;
        cachedHeight = h;
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelProgressAnimation();
        lastFrameTime = 0;
        super.onDetachedFromWindow();
    }

    private boolean moving() {
        return (state == STATE_ACTIVE || indeterminate) && NkgramM3.animationsEnabled();
    }

    /* ============================ Рисование ============================ */

    @Override
    protected void onDraw(Canvas canvas) {
        final int width = getWidth();
        final int height = getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        updateColors();

        final float stroke = Math.max(AndroidUtilities.dp(2f), Math.min(width, height) * 0.09f);
        trackPaint.setStrokeWidth(stroke);
        arcPaint.setStrokeWidth(stroke);
        trackPaint.setColor(trackColor);

        final float inset = stroke / 2f + AndroidUtilities.dpf2(0.5f);
        rect.set(inset, inset, width - inset, height - inset);

        final long now = SystemClock.uptimeMillis();
        if (moving()) {
            if (lastFrameTime == 0) {
                lastFrameTime = now;
            }
            float dt = (now - lastFrameTime) / 1000f;
            lastFrameTime = now;
            if (dt > 0.05f) {
                dt = 0.05f;
            }
            rotation = (rotation + ROTATION_SPEED * dt) % 360f;
        } else {
            lastFrameTime = 0;
        }

        canvas.drawArc(rect, 0f, 360f, false, trackPaint);

        if (indeterminate) {
            drawIndeterminate(canvas);
        } else {
            drawDeterminate(canvas);
        }

        if (moving()) {
            postInvalidateOnAnimation();
        }
    }

    /** Определённый прогресс: сегменты заполняются слева направо от «12 часов». */
    private void drawDeterminate(Canvas canvas) {
        final float progress = Math.max(0f, Math.min(1f, shownProgress));
        final float segmentSweep = 120f - SEGMENT_GAP;
        for (int i = 0; i < 3; i++) {
            final float segmentStart = -90f + i * 120f + SEGMENT_GAP / 2f;
            final float progressSweep = progress * 360f;
            final float from = Math.max(0f, progressSweep - (segmentStart + 90f));
            final float to = Math.min(segmentSweep, progressSweep - (segmentStart + 90f));
            if (to <= from + 0.01f) {
                continue;
            }
            arcPaint.setColor(i == 2 ? arcColorEnd : arcColor);
            canvas.drawArc(rect, segmentStart + from, to - from, false, arcPaint);
        }
        if (state == STATE_COMPLETE) {
            // завершённый индикатор не должен оставлять зазоры
            arcPaint.setColor(arcColor);
            canvas.drawArc(rect, 0f, 360f, false, arcPaint);
        }
    }

    /** Неизвестный размер: три сегмента бегут по кругу, меняя длину. */
    private void drawIndeterminate(Canvas canvas) {
        final float base = rotation;
        for (int i = 0; i < 3; i++) {
            final float phase = base + i * 120f;
            final float length = 70f + 34f * (0.5f + 0.5f * (float) Math.sin(Math.toRadians(base * 1.35f + i * 118f)));
            arcPaint.setColor(i == 2 ? arcColorEnd : arcColor);
            arcPaint.setAlpha(255 - i * 38);
            canvas.drawArc(rect, phase, Math.min(length, 116f), false, arcPaint);
        }
        arcPaint.setAlpha(255);
    }

    private void updateColors() {
        if (state == STATE_ERROR) {
            trackColor = NkgramM3Colors.track();
            arcColor = ERROR_COLOR;
            arcColorEnd = NkgramM3.tone(ERROR_COLOR, 0.78f);
            return;
        }
        trackColor = NkgramM3Colors.track();
        if (state == STATE_PAUSED) {
            arcColor = NkgramM3.alpha(NkgramM3Colors.primary(), 0.62f);
            arcColorEnd = NkgramM3.alpha(NkgramM3Colors.primaryDeep(), 0.52f);
        } else {
            arcColor = NkgramM3Colors.primary();
            arcColorEnd = NkgramM3Colors.primaryDeep();
        }
    }
}
