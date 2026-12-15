package org.telegram.ui.Components;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;

/**
 * NKgram: Material 3 прогресс-бар с «волной».
 * <p>
 * Дорожка — капсула, заливка растёт слева направо, а её передний край — живая
 * синусоида: пока идёт загрузка, волна бежит, на паузе замирает, после завершения
 * заливка ровная. Сам прогресс тоже анимируется, поэтому при скачках сети полоска
 * не дёргается.
 * <p>
 * Если размер файла неизвестен, включается {@link #setIndeterminate(boolean)}:
 * по дорожке бежит волновой сегмент.
 */
public class NkgramWaveProgress extends View {

    public static final int STATE_IDLE = 0;
    /** Идёт загрузка: волна бежит. */
    public static final int STATE_ACTIVE = 1;
    /** Пауза: волна замерла. */
    public static final int STATE_PAUSED = 2;
    /** Готово: полная ровная заливка. */
    public static final int STATE_COMPLETE = 3;
    /** Ошибка: заливка красная и неподвижная. */
    public static final int STATE_ERROR = 4;

    private static final float WAVE_LENGTH_DP = 26f;
    private static final float WAVE_AMPLITUDE_DP = 2.5f;
    /** Скорость бега волны, радиан в секунду. */
    private static final float WAVE_SPEED = 5.6f;
    private static final int ERROR_COLOR = 0xFFE5484D;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint backWavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path capsulePath = new Path();
    private final Path wavePath = new Path();
    private final RectF rect = new RectF();

    private float targetProgress;
    private float shownProgress;
    private int state = STATE_IDLE;
    private boolean indeterminate;

    private float phase;
    private long lastFrameTime;
    private ValueAnimator progressAnimator;

    private int trackColor;
    private int fillColor;
    private int fillColorEnd;
    private int shaderSignature;
    private int shaderWidth;

    public NkgramWaveProgress(Context context) {
        super(context);
        setWillNotDraw(false);
    }

    /* ============================ API ============================ */

    public void setProgress(float value, boolean animated) {
        final float clamped = Math.max(0f, Math.min(1f, value));
        if (Math.abs(clamped - targetProgress) < 0.0005f) {
            return;
        }
        targetProgress = clamped;
        if (!animated || !NkgramM3.animationsEnabled()) {
            cancelProgressAnimation();
            shownProgress = clamped;
            invalidate();
            return;
        }
        cancelProgressAnimation();
        progressAnimator = ValueAnimator.ofFloat(shownProgress, clamped);
        progressAnimator.setDuration(240);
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
        if (!value) {
            phase = 0f;
        }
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

    /* ============================ Рисование ============================ */

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        capsulePath.reset();
        if (w > 0 && h > 0) {
            final float radius = h / 2f;
            rect.set(0, 0, w, h);
            capsulePath.addRoundRect(rect, radius, radius, Path.Direction.CW);
        }
        shaderWidth = -1;
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelProgressAnimation();
        lastFrameTime = 0;
        super.onDetachedFromWindow();
    }

    private boolean waveMoving() {
        return state == STATE_ACTIVE && NkgramM3.animationsEnabled();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int width = getWidth();
        final int height = getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        final float radius = height / 2f;

        updateColors(width);

        rect.set(0, 0, width, height);
        trackPaint.setColor(trackColor);
        canvas.drawRoundRect(rect, radius, radius, trackPaint);

        if (waveMoving()) {
            final long now = SystemClock.uptimeMillis();
            if (lastFrameTime == 0) {
                lastFrameTime = now;
            }
            final float dt = Math.min(0.05f, (now - lastFrameTime) / 1000f);
            lastFrameTime = now;
            // минус — волна бежит слева направо
            phase -= WAVE_SPEED * dt;
        } else {
            lastFrameTime = 0;
        }

        final float amplitude = Math.min(height * 0.18f, AndroidUtilities.dp(WAVE_AMPLITUDE_DP));
        final float waveLength = AndroidUtilities.dp(WAVE_LENGTH_DP);

        if (indeterminate) {
            drawIndeterminate(canvas, width, height, amplitude, waveLength);
        } else if (shownProgress > 0.001f) {
            drawFill(canvas, amplitude, waveLength);
        }

        if (waveMoving() || indeterminate) {
            postInvalidateOnAnimation();
        }
    }

    private void drawFill(Canvas canvas, float amplitude, float waveLength) {
        final int width = getWidth();
        final float edge = Math.max(0f, Math.min(1f, shownProgress)) * width;
        if (edge <= 0f) {
            return;
        }
        canvas.save();
        canvas.clipPath(capsulePath);
        if (shownProgress >= 0.999f) {
            // Файл готов: волна не нужна, заливка ровная — иначе у правого
            // скругления оставался бы тонкий незакрашенный зазор.
            canvas.drawRect(0, 0, width, getHeight(), fillPaint);
            canvas.restore();
            return;
        }
        // Второй слой — та же волна со сдвигом фазы: даёт глубину у переднего края.
        buildWavePath(edge - AndroidUtilities.dp(1.2f), amplitude * 0.85f, phase + 1.9f, waveLength);
        canvas.drawPath(wavePath, backWavePaint);
        buildWavePath(edge, amplitude, phase, waveLength);
        canvas.drawPath(wavePath, fillPaint);
        canvas.restore();
    }

    /**
     * Неизвестный размер: сегмент шириной ~треть дорожки бежит из-за левого края.
     */
    private void drawIndeterminate(Canvas canvas, int width, int height, float amplitude, float waveLength) {
        final float segment = width * 0.34f;
        final float travel = width + segment;
        final float start = -segment + ((SystemClock.uptimeMillis() % 1500L) / 1500f) * travel;
        final float end = start + segment;
        if (end <= 0f || start >= width) {
            return;
        }
        canvas.save();
        canvas.clipPath(capsulePath);
        canvas.clipRect(Math.max(0f, start), 0f, Math.min(width, end), height);
        buildWavePath(end, amplitude, phase, waveLength);
        canvas.drawPath(wavePath, fillPaint);
        canvas.restore();
    }

    private void buildWavePath(float edge, float amplitude, float phaseShift, float waveLength) {
        final int height = getHeight();
        wavePath.reset();
        wavePath.moveTo(0, 0);
        wavePath.lineTo(edge, 0);
        final int steps = Math.max(4, height / 2);
        final float stepY = height / (float) steps;
        final float k = (float) (Math.PI * 2.0 / waveLength);
        for (int i = 1; i <= steps; i++) {
            final float y = stepY * i;
            wavePath.lineTo(edge + amplitude * (float) Math.sin(phaseShift + y * k), y);
        }
        wavePath.lineTo(0, height);
        wavePath.close();
    }

    /* ============================ Цвета ============================ */

    private void updateColors(int width) {
        final int newTrack;
        final int newFill;
        final int newFillEnd;
        if (state == STATE_ERROR) {
            newTrack = NkgramM3Colors.track();
            newFill = ERROR_COLOR;
            newFillEnd = NkgramM3.tone(ERROR_COLOR, 0.8f);
        } else if (state == STATE_PAUSED) {
            newTrack = NkgramM3Colors.track();
            newFill = NkgramM3.alpha(NkgramM3Colors.primary(), 0.72f);
            newFillEnd = NkgramM3.alpha(NkgramM3Colors.primary(), 0.5f);
        } else {
            newTrack = NkgramM3Colors.track();
            newFill = NkgramM3Colors.primary();
            newFillEnd = NkgramM3Colors.primaryDeep();
        }
        final int signature = (newFill * 31 + newFillEnd) * 31 + newTrack;
        if (shaderWidth == width && signature == shaderSignature) {
            return;
        }
        shaderWidth = width;
        shaderSignature = signature;
        trackColor = newTrack;
        fillColor = newFill;
        fillColorEnd = newFillEnd;
        fillPaint.setShader(new LinearGradient(0, 0, Math.max(1, width), 0,
                fillColor, fillColorEnd, Shader.TileMode.CLAMP));
        backWavePaint.setColor(NkgramM3.alpha(fillColor, 0.45f));
    }
}
