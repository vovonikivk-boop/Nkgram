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
 * NKgram: индикатор загрузки Material 3 Expressive — «змейка».
 * <p>
 * Это не просто бегущая полоска: линия всё время изгибается, её толщина
 * скруглена на концах, а волна бежит вдоль сегмента. Так выглядят loading-
 * индикаторы Material 3 Expressive: движение читается как живое, но остаётся
 * спокойным и не отвлекает.
 * <p>
 * Режимы:
 * <ul>
 *     <li>{@link #setProgress(float, boolean)} — известен размер: змейка растёт
 *     слева направо, хвост остаётся у нуля;</li>
 *     <li>{@link #setIndeterminate(boolean)} — размер неизвестен: сегмент
 *     «ползёт» по дорожке, меняя длину;</li>
 *     <li>{@link #setState(int)} — цвет и подвижность: загрузка, пауза, готово,
 *     ошибка.</li>
 * </ul>
 * Полностью совместим по API с {@link NkgramWaveProgress}, поэтому заменяется
 * без правок логики экранов.
 */
public class NkgramSnakeProgress extends View {

    public static final int STATE_IDLE = 0;
    /** Идёт загрузка: змейка ползёт. */
    public static final int STATE_ACTIVE = 1;
    /** Пауза: змейка замирает. */
    public static final int STATE_PAUSED = 2;
    /** Готово: ровная полная заливка. */
    public static final int STATE_COMPLETE = 3;
    /** Ошибка: красная неподвижная змейка. */
    public static final int STATE_ERROR = 4;

    /** Полный цикл «проползания» сегмента при неизвестном размере. */
    private static final long CYCLE_MS = 2100L;
    /** Скорость бега волны, радиан в секунду. */
    private static final float WAVE_SPEED = 4.4f;
    private static final float WAVE_LENGTH_DP = 20f;
    private static final float WAVE_AMPLITUDE_DP = 2.4f;
    private static final int ERROR_COLOR = 0xFFE5484D;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint snakePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path capsulePath = new Path();
    private final Path snakePath = new Path();
    private final RectF rect = new RectF();

    private float targetProgress;
    private float shownProgress;
    private int state = STATE_IDLE;
    private boolean indeterminate;

    private float phase;
    private long lastFrameTime;
    private long frozenTime = SystemClock.uptimeMillis();
    private ValueAnimator progressAnimator;

    private int trackColor;
    private int lineColor;
    private int lineColorEnd;
    private int shaderSignature;
    private int shaderWidth;

    public NkgramSnakeProgress(Context context) {
        super(context);
        setWillNotDraw(false);
    }

    /* ============================ API ============================ */

    public void setProgress(float value, boolean animated) {
        final float clamped = Math.max(0f, Math.min(1f, value));
        if (!animated || !NkgramM3.animationsEnabled()) {
            // «Без анимации» должно останавливать уже запущенный аниматор,
            // иначе полоска продолжает ехать к старому значению.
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
        frozenTime = SystemClock.uptimeMillis();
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
        frozenTime = SystemClock.uptimeMillis();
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

    private boolean moving() {
        // Только реальная загрузка: в IDLE/COMPLETE двигать нечего, иначе
        // вызов postInvalidateOnAnimation() крутил бы 60 fps впустую.
        return state == STATE_ACTIVE && NkgramM3.animationsEnabled();
    }

    /* ============================ Рисование ============================ */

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

        final long now = SystemClock.uptimeMillis();
        if (moving()) {
            if (lastFrameTime == 0) {
                lastFrameTime = now;
            }
            final float dt = Math.min(0.05f, (now - lastFrameTime) / 1000f);
            lastFrameTime = now;
            frozenTime = now;
            // Волна бежит вдоль линии, пока змейка ползёт.
            phase += WAVE_SPEED * dt;
        } else {
            lastFrameTime = 0;
        }
        canvas.save();
        canvas.clipPath(capsulePath);

        if (state == STATE_COMPLETE || (!indeterminate && shownProgress >= 0.999f)) {
            // Готово: ровная полная заливка, волна больше не нужна.
            snakePaint.setStyle(Paint.Style.FILL);
            canvas.drawRect(0, 0, width, height, snakePaint);
        } else if (indeterminate) {
            drawIndeterminate(canvas, width, height);
        } else if (state == STATE_ERROR) {
            // После ошибки загрузчик сбрасывает прогресс в 0 — показываем
            // короткую красную змейку, а не пустую дорожку.
            drawDeterminate(canvas, width, height);
        } else if (shownProgress > 0.001f) {
            drawDeterminate(canvas, width, height);
        }

        canvas.restore();

        if (moving()) {
            postInvalidateOnAnimation();
        }
    }

    /** Прогресс известен: змейка выросла от левого края до shownProgress. */
    private void drawDeterminate(Canvas canvas, int width, int height) {
        final float thickness = Math.max(2f, height * 0.54f);
        final float end = Math.max(thickness, Math.min(width, shownProgress * width));
        configureSnakePaint(thickness);
        buildSnakePath(0f, end, height);
        canvas.drawPath(snakePath, snakePaint);
    }

    /**
     * Размер неизвестен: сегмент ползёт слева направо и «дышит» длиной — именно
     * это и читается как змейка, а не как обычный бегущий отрезок.
     */
    private void drawIndeterminate(Canvas canvas, int width, int height) {
        final long cycleTime = frozenTime;
        final float cycle = (cycleTime % CYCLE_MS) / (float) CYCLE_MS;
        final float head = lerp(-0.12f, 1.12f, smoothStep(cycle));
        // Длина меняется по синусу: голова догоняет хвост и снова вытягивается.
        final float length = 0.30f + 0.16f * (0.5f - 0.5f * (float) Math.cos(cycle * Math.PI * 2.0));
        final float tail = head - length;

        final float startX = tail * width;
        final float endX = head * width;
        if (endX <= 0f || startX >= width) {
            return;
        }
        final float thickness = Math.max(2f, height * 0.54f);
        configureSnakePaint(thickness);
        buildSnakePath(startX, endX, height);
        canvas.drawPath(snakePath, snakePaint);
    }

    private void configureSnakePaint(float thickness) {
        snakePaint.setStyle(Paint.Style.STROKE);
        snakePaint.setStrokeWidth(thickness);
        snakePaint.setStrokeCap(Paint.Cap.ROUND);
        snakePaint.setStrokeJoin(Paint.Join.ROUND);
    }

    /**
     * Строит волнистую линию между startX и endX. Амплитуда гасится к концам,
     * чтобы хвост и голова были ровными и аккуратными.
     */
    private void buildSnakePath(float startX, float endX, int height) {
        final float centerY = height / 2f;
        final float span = Math.max(1f, endX - startX);
        final float breathing = 0.72f + 0.28f * (float) Math.sin(frozenTime / 860.0);
        final float amplitude = Math.min(height * 0.20f, AndroidUtilities.dp(WAVE_AMPLITUDE_DP)) * breathing;
        final float waveLength = Math.max(AndroidUtilities.dp(WAVE_LENGTH_DP), 1f);
        final float k = (float) (Math.PI * 2.0 / waveLength);

        // Шаг ~4dp: на тонкой полоске этого достаточно, лишних точек не считаем.
        final int steps = Math.max(16, (int) (span / Math.max(1f, AndroidUtilities.dp(4f))));
        snakePath.reset();
        for (int i = 0; i <= steps; i++) {
            final float t = i / (float) steps;
            final float x = startX + span * t;
            final float envelope = (float) Math.sin(Math.PI * t);
            final float wave = (float) (Math.sin(k * x + phase) * 0.75
                    + Math.sin(2.0 * k * x - phase * 0.6) * 0.25);
            final float y = centerY + amplitude * envelope * wave;
            if (i == 0) {
                snakePath.moveTo(x, y);
            } else {
                snakePath.lineTo(x, y);
            }
        }
    }

    private static float lerp(float from, float to, float fraction) {
        return from + (to - from) * fraction;
    }

    private static float smoothStep(float value) {
        return value * value * (3f - 2f * value);
    }

    /* ============================ Цвета ============================ */

    private void updateColors(int width) {
        final int newTrack;
        final int newLine;
        final int newLineEnd;
        if (state == STATE_ERROR) {
            newTrack = NkgramM3Colors.track();
            newLine = ERROR_COLOR;
            newLineEnd = NkgramM3.tone(ERROR_COLOR, 0.8f);
        } else if (state == STATE_PAUSED) {
            newTrack = NkgramM3Colors.track();
            newLine = NkgramM3.alpha(NkgramM3Colors.primary(), 0.72f);
            newLineEnd = NkgramM3.alpha(NkgramM3Colors.primaryDeep(), 0.55f);
        } else {
            newTrack = NkgramM3Colors.track();
            newLine = NkgramM3Colors.primary();
            newLineEnd = NkgramM3Colors.primaryDeep();
        }
        final int signature = (newLine * 31 + newLineEnd) * 31 + newTrack;
        if (shaderWidth == width && signature == shaderSignature) {
            return;
        }
        shaderWidth = width;
        shaderSignature = signature;
        trackColor = newTrack;
        lineColor = newLine;
        lineColorEnd = newLineEnd;
        snakePaint.setShader(new LinearGradient(0, 0, Math.max(1, width), 0,
                lineColor, lineColorEnd, Shader.TileMode.CLAMP));
    }
}
