/*
 * This is the source code of Telegram for Android v. 1.3.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package org.telegram.ui.Components;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Build;
import android.os.SystemClock;
import android.text.Layout;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.Pair;
import android.view.MotionEvent;
import android.view.View;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Emoji;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.NkgramM3;

import java.util.ArrayList;
import java.util.Collections;

public class VideoPlayerSeekBar {

    public interface SeekBarDelegate {
        void onSeekBarDrag(float progress);
        default void onSeekBarContinuousDrag(float progress) {
        }
    }

    private float progress;
    private static Paint paint;
    private static Paint strokePaint;
    private static int thumbWidth;
    private int thumbX = 0;
    private float animatedThumbX = 0;
    private int draggingThumbX = 0;
    private int thumbDX = 0;
    private boolean pressed = false;
    private boolean pressedDelayed = false;
    private int width;
    private int height;
    private SeekBarDelegate delegate;
    private int backgroundColor;
    private int cacheColor;
    private int circleColor;
    private int progressColor;
    private int backgroundSelectedColor;
    private RectF rect = new RectF();
    private boolean selected;
    private float animateFromBufferedProgress;
    private boolean animateResetBuffering;
    private float bufferedAnimationValue = 1f;
    private float bufferedProgress;
    private float currentRadius;
    private long lastUpdateTime;
    private View parentView;

    private int lineHeight = AndroidUtilities.dp(4);
    private int smallLineHeight = AndroidUtilities.dp(2);

    private float transitionProgress;
    private int horizontalPadding;
    private int smallLineColor;

    private int fromThumbX = 0;
    private float animateThumbProgress = 1f;
    private AnimatedFloat animateThumbLoopBackProgress;
    private float loopBackWasThumbX;

    /* ==== NKgram: плеер в стиле Material 3 ==== */
    /** Включён ли M3-вид: волнистая дорожка и акцентная точка-бегунок со свечением. */
    private final boolean m3 = NkgramM3.enabled();
    private final Paint m3HaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 0 — бегунок отпущен, 1 — палец на полосе: плавно, по времени кадра. */
    private float m3PressT;
    private long m3PressLastTime;
    /** Фаза ripple-волны вокруг thumb при перетаскивании. */
    private float m3RippleT;
    private long m3RippleLastTime;
    /**
     * Волна M3 Expressive: длина волны и амплитуда в покое и при перетаскивании.
     * Длина волны короткая намеренно — дорожка читается как осциллограмма,
     * а не как одна пологая синусоида на всю ширину плеера.
     */
    private static final float M3_WAVE_LENGTH_DP = 28f;
    private static final float M3_WAVE_AMPLITUDE_DP = 3.0f;
    private static final float M3_WAVE_AMPLITUDE_PRESSED_DP = 5.6f;
    /**
     * Отклик на зажатие: во сколько раз толще становится сама волна.
     * В покое — ровно исходная толщина дорожки.
     */
    private static final float M3_WAVE_THICKNESS_PRESSED = 1.6f;
    /**
     * Бегунок — вертикальная пилюля, как у слайдера Material 3, а не кружок.
     * Ширина задаёт «толщину» разделителя, высота — насколько он выступает над дорожкой.
     */
    private static final float M3_PILL_WIDTH_DP = 4.5f;
    private static final float M3_PILL_MIN_HEIGHT_DP = 18f;
    private static final float M3_PILL_MAX_HEIGHT_DP = 26f;
    private static Path m3WavePath;
    /** Волна едет только тогда, когда видео играет: на паузе дорожка стоит. */
    private boolean m3WaveAnimating;
    private float m3WavePhase;
    private long m3WaveLastTime;
    /**
     * NKgram: фронт волны — пиксель, до которого слайдер уже дошёл. Левее него дорожка
     * просмотрена и живёт волной, правее — ещё ровная линия. Догоняет бегунок плавно,
     * чтобы при перемотке было видно, как волна набегает, а не включается рывком.
     */
    private float m3WaveFrontX = Float.NaN;
    private long m3WaveFrontLastTime;
    private final RectF m3SegmentRect = new RectF();
    private final RectF m3PillRect = new RectF();
    private final RectF m3PillHaloRect = new RectF();

    public VideoPlayerSeekBar(View parent) {
        if (paint == null) {
            paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setColor(Color.BLACK);
            strokePaint.setStrokeWidth(1);
        }
        parentView = parent;
        thumbWidth = AndroidUtilities.dp(24);
        currentRadius = AndroidUtilities.dp(6);
        // NKgram: в Material 3 дорожка плеера — толстая капсула
        if (m3) {
            // Тонкая дорожка, как в M3: волна читается, но не перекрывает видео.
            lineHeight = AndroidUtilities.dp(6);
            smallLineHeight = AndroidUtilities.dp(3);
        }
        animateThumbLoopBackProgress = new AnimatedFloat(0f, parent, 0, 300, CubicBezierInterpolator.EASE_OUT_QUINT);
    }

    public void setDelegate(SeekBarDelegate seekBarDelegate) {
        delegate = seekBarDelegate;
    }

    public boolean onTouch(int action, float x, float y) {
        if (action == MotionEvent.ACTION_DOWN) {
            if (transitionProgress > 0f) {
                return false;
            }
            int additionWidth = (height - thumbWidth) / 2;
            if (x >= -additionWidth && x <= width + additionWidth && y >= 0 && y <= height) {
                if (!(thumbX - additionWidth <= x && x <= thumbX + thumbWidth + additionWidth)) {
                    thumbX = (int) x - thumbWidth / 2;
                    if (thumbX < 0) {
                        thumbX = 0;
                    } else if (thumbX > width - thumbWidth) {
                        thumbX = thumbWidth - width;
                    }
                    animatedThumbX = thumbX;
                }
                pressed = pressedDelayed = true;
                draggingThumbX = thumbX;
                thumbDX = (int) (x - thumbX);
                return true;
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (pressed) {
                animatedThumbX = thumbX = draggingThumbX;
                if (action == MotionEvent.ACTION_UP && delegate != null) {
                    delegate.onSeekBarDrag((float) thumbX / (float) (width - thumbWidth));
                }
                pressed = false;
                AndroidUtilities.runOnUIThread(() -> pressedDelayed = false, 50);
                return true;
            }
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (pressed) {
                draggingThumbX = (int) (x - thumbDX);
                if (draggingThumbX < 0) {
                    draggingThumbX = 0;
                } else if (draggingThumbX > width - thumbWidth) {
                    draggingThumbX = width - thumbWidth;
                }
                if (delegate != null) {
                    delegate.onSeekBarContinuousDrag((float) draggingThumbX / (float) (width - thumbWidth));
                }
                return true;
            }
        }
        return false;
    }

    public void setColors(int background, int cache, int progress, int circle, int selected, int smallLineColor) {
        backgroundColor = background;
        cacheColor = cache;
        circleColor = circle;
        progressColor = progress;
        backgroundSelectedColor = selected;
        this.smallLineColor = smallLineColor;
    }

    public void setProgress(float progress, boolean animated) {
        if (Math.abs(this.progress - 1f) < 0.04f && Math.abs(progress) < 0.04f) {
            animateThumbLoopBackProgress.set(1, true);
            loopBackWasThumbX = thumbX;
        }
        this.progress = progress;
        int newThumb = (int) Math.ceil((width - thumbWidth) * progress);

        if (animated) {
            if (Math.abs(newThumb - thumbX) > AndroidUtilities.dp(10)) {
                float progressInterpolated = CubicBezierInterpolator.DEFAULT.getInterpolation(animateThumbProgress);
                fromThumbX = (int) (thumbX * progressInterpolated + fromThumbX * (1f - progressInterpolated));
                animateThumbProgress = 0;
            } else if (animateThumbProgress == 1f) {
                animateThumbProgress = 0;
                fromThumbX = thumbX;
            }
        }
        thumbX = newThumb;

        if (thumbX < 0) {
            thumbX = 0;
        } else if (thumbX > width - thumbWidth) {
            thumbX = width - thumbWidth;
        }
        if (Math.abs(animatedThumbX - thumbX) > AndroidUtilities.dp(8)) {
            animatedThumbX = thumbX;
        }
    }

    public void setProgress(float progress) {
        setProgress(progress, false);
    }

    public void setBufferedProgress(float value) {
        if (value != bufferedProgress) {
            animateFromBufferedProgress = bufferedProgress;
            animateResetBuffering = value < bufferedProgress;
            bufferedProgress = value;
            bufferedAnimationValue = 0;
        }
    }

    public float getProgress() {
        return (float) thumbX / (float) (width - thumbWidth);
    }

    public int getThumbX() {
        return (pressed ? draggingThumbX : thumbX) + thumbWidth / 2;
    }

    public boolean isDragging() {
        return pressed;
    }

    public void setSelected(boolean value) {
        selected = value;
    }

    public void setSize(int w, int h) {
        width = w;
        height = h;

        if (parentView != null) {
            parentView.invalidate();
        }
    }

    public int getWidth() {
        return width - thumbWidth;
    }


    public float getTransitionProgress() {
        return transitionProgress;
    }

    public void setTransitionProgress(float transitionProgress) {
        if (this.transitionProgress != transitionProgress) {
            this.transitionProgress = transitionProgress;
            parentView.invalidate();
        }
    }

    public int getHorizontalPadding() {
        return horizontalPadding;
    }

    public void setHorizontalPadding(int horizontalPadding) {
        this.horizontalPadding = horizontalPadding;
    }

    private ArrayList<Pair<Float, CharSequence>> timestamps;
    private CharSequence lastCaption;
    private long lastVideoDuration;

    public void clearTimestamps() {
        timestamps = null;
        currentTimestamp = -1;
        timestampsAppearing = 0;
        if (timestampLabel != null) {
            timestampLabel[0] = timestampLabel[1] = null;
        }
        lastCaption = null;
        lastVideoDuration = -1;
    }

    public void updateTimestamps(MessageObject messageObject, long videoDuration) {
        if (messageObject == null || videoDuration < 0) {
            clearTimestamps();
            return;
        }
        CharSequence text = messageObject.caption;
        if (messageObject.isYouTubeVideo()) {
            if (messageObject.youtubeDescription == null && messageObject.messageOwner.media.webpage.description != null) {
                messageObject.youtubeDescription = SpannableString.valueOf(messageObject.messageOwner.media.webpage.description);
                MessageObject.addUrlsByPattern(messageObject.isOut(), messageObject.youtubeDescription, false, 3, (int) videoDuration, false);
            }
            text = messageObject.youtubeDescription;
        }
        if (text == lastCaption && lastVideoDuration == videoDuration) {
            return;
        }
        lastCaption = text;
        lastVideoDuration = videoDuration;
        if (!(text instanceof Spanned)) {
            timestamps = null;
            currentTimestamp = -1;
            timestampsAppearing = 0;
            if (timestampLabel != null) {
                timestampLabel[0] = timestampLabel[1] = null;
            }
            return;
        }
        Spanned spanned = (Spanned) text;
        URLSpanNoUnderline[] links;
        try {
            links = spanned.getSpans(0, spanned.length(), URLSpanNoUnderline.class);
        } catch (Exception e) {
            FileLog.e(e);
            timestamps = null;
            currentTimestamp = -1;
            timestampsAppearing = 0;
            if (timestampLabel != null) {
                timestampLabel[0] = timestampLabel[1] = null;
            }
            return;
        }
        timestamps = new ArrayList<>();
        timestampsAppearing = 0;
        if (timestampLabelPaint == null) {
            timestampLabelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            timestampLabelPaint.setTextSize(AndroidUtilities.dp(12));
            timestampLabelPaint.setColor(0xffffffff);
        }
        for (int i = 0; i < links.length; ++i) {
            URLSpanNoUnderline link = links[i];
            if (link != null && link.getURL() != null && link.label != null && link.getURL().startsWith("video?")) {
                Integer seconds = Utilities.parseInt(link.getURL().substring(6));
                if (seconds != null && seconds >= 0) {
                    float position = seconds * 1000L / (float) videoDuration;
                    String label = link.label;
                    SpannableStringBuilder builder = new SpannableStringBuilder(label);
                    Emoji.replaceEmoji(builder, timestampLabelPaint.getFontMetricsInt(), false);
                    timestamps.add(new Pair<>(position, builder));
                }
            }
        }
        Collections.sort(timestamps, (a, b) -> {
            if (a.first > b.first) {
                return 1;
            } else if (b.first > a.first) {
                return -1;
            } else {
                return 0;
            }
        });
    }

    public void draw(Canvas canvas, View view) {
        if (m3) {
            updateM3WavePhase();
        }
        rect.left = horizontalPadding + AndroidUtilities.lerp(thumbWidth / 2f, 0, transitionProgress);
        rect.top = AndroidUtilities.lerp((height - lineHeight) / 2f, height - AndroidUtilities.dp(3) - smallLineHeight, transitionProgress);
        rect.bottom = AndroidUtilities.lerp((height + lineHeight) / 2f, height - AndroidUtilities.dp(3), transitionProgress);

        float thumbX = this.thumbX;
        animatedThumbX = Math.min(animatedThumbX, thumbX);
        animatedThumbX = AndroidUtilities.lerp(animatedThumbX, thumbX, .5f);
        if (Math.abs(thumbX - animatedThumbX) > 0.005f) {
            parentView.invalidate();
        }
        thumbX = animatedThumbX;

        float currentThumbX = thumbX;
        if (animateThumbProgress != 1f) {
            animateThumbProgress += 16 / 220f;
            if (animateThumbProgress >= 1f) {
                animateThumbProgress = 1f;
            } else {
                view.invalidate();
                float progressInterpolated = CubicBezierInterpolator.DEFAULT.getInterpolation(animateThumbProgress);
                currentThumbX = fromThumbX * (1f - progressInterpolated) + thumbX * progressInterpolated;
            }
        }

        float loopBack = animateThumbLoopBackProgress.set(0);
        if (pressed) {
            loopBack = 0;
        }

        final float circleRadius = updateCircleRadius();

        /*
         * NKgram: в полноэкранном плеере дорожка — живая волна с разрезом вокруг бегунка.
         * Рисуем её сразу, минуя капсульные слои: иначе фон перекрыл бы разрез.
         * Переход в мини-плеер и возврат прогресса к нулю оставляем капсульной отрисовке.
         */
        if (m3 && transitionProgress <= 0f && loopBack <= 0.01f
                && (timestamps == null || timestamps.isEmpty())) {
            drawM3WaveTrack(canvas, currentThumbX);
            drawTimestampLabel(canvas);
            return;
        }

        // background
        rect.right = horizontalPadding + AndroidUtilities.lerp(width - thumbWidth / 2f, parentView.getWidth() - horizontalPadding * 2f, transitionProgress);
        setPaintColor(selected ? backgroundSelectedColor : backgroundColor, 1f - transitionProgress);
        drawProgressBar(canvas, rect, paint);

        if (bufferedAnimationValue != 1f) {
            bufferedAnimationValue += 16 / 100f;
            if (bufferedAnimationValue > 1) {
                bufferedAnimationValue = 1f;
            } else {
                parentView.invalidate();
            }
        }

        // buffered
        if (animateResetBuffering) {
            if (animateFromBufferedProgress > 0) {
                rect.right = horizontalPadding + AndroidUtilities.lerp(thumbWidth / 2f + animateFromBufferedProgress * (width - thumbWidth), parentView.getWidth() - horizontalPadding * 2f, transitionProgress);
                setPaintColor(selected ? backgroundSelectedColor : cacheColor, (1f - transitionProgress) * (1f - bufferedAnimationValue));
                drawProgressBar(canvas, rect, paint);
            }
            if (bufferedProgress > 0) {
                rect.right = horizontalPadding + AndroidUtilities.lerp(thumbWidth / 2f + bufferedProgress * (width - thumbWidth), parentView.getWidth() - horizontalPadding * 2f, transitionProgress);
                setPaintColor(selected ? backgroundSelectedColor : cacheColor, 1f - transitionProgress);
                drawProgressBar(canvas, rect, paint);
            }
        } else {
            float currentBufferedProgress = animateFromBufferedProgress * (1f - bufferedAnimationValue) + bufferedProgress * bufferedAnimationValue;
            if (currentBufferedProgress > 0) {
                rect.right = horizontalPadding + AndroidUtilities.lerp(thumbWidth / 2f + currentBufferedProgress * (width - thumbWidth), parentView.getWidth() - horizontalPadding * 2f, transitionProgress);
                setPaintColor(selected ? backgroundSelectedColor : cacheColor, 1f - transitionProgress);
                drawProgressBar(canvas, rect, paint);
            }
        }

        if (loopBack > 0) {
            float wasLeft = rect.left;
            rect.right = horizontalPadding + AndroidUtilities.lerp(thumbWidth / 2f + (width - thumbWidth), parentView.getWidth() - horizontalPadding * 2f, transitionProgress);
            rect.left = AndroidUtilities.lerp(wasLeft, rect.right, 1f - loopBack);
            if (transitionProgress > 0f && rect.width() > 0) {
                // progress stroke
                strokePaint.setAlpha((int) (transitionProgress * 255 * 0.2f));
                drawProgressBar(canvas, rect, strokePaint);
            }
            setPaintColor(ColorUtils.blendARGB(progressColor, smallLineColor, transitionProgress), 1f);
            drawProgressBar(canvas, rect, paint);

            rect.left = wasLeft;

            setPaintColor(ColorUtils.blendARGB(circleColor, getProgress() == 0 ? Color.TRANSPARENT : smallLineColor, transitionProgress), 1f - transitionProgress);
            float wasRight = horizontalPadding + AndroidUtilities.lerp(thumbWidth / 2f + loopBackWasThumbX, (parentView.getWidth() - horizontalPadding * 2f) * (loopBackWasThumbX / (float) (width - thumbWidth)), transitionProgress);
            drawThumb(canvas, wasRight, rect.centerY(), circleRadius * loopBack);
        }

        // progress
        rect.right = horizontalPadding + AndroidUtilities.lerp(thumbWidth / 2f + (pressed ? draggingThumbX : currentThumbX), (parentView.getWidth() - horizontalPadding * 2f) * getProgress(), transitionProgress);
        if (transitionProgress > 0f && rect.width() > 0) {
            // progress stroke
            strokePaint.setAlpha((int) (transitionProgress * 255 * 0.2f));
            drawProgressBar(canvas, rect, strokePaint);
        }
        setPaintColor(ColorUtils.blendARGB(progressColor, smallLineColor, transitionProgress), 1f);
        drawProgressBar(canvas, rect, paint);

        // circle
        setPaintColor(ColorUtils.blendARGB(circleColor, getProgress() == 0 ? Color.TRANSPARENT : smallLineColor, transitionProgress), 1f - transitionProgress);
        drawThumb(canvas, rect.right, rect.centerY(), circleRadius * (1f - loopBack));

        drawTimestampLabel(canvas);
    }

    private float timestampsAppearing = 0;
    private long lastTimestampsAppearingUpdate;
    private final float TIMESTAMP_GAP = 1f;
    private static float[] tmpRadii;
    private static Path tmpPath;

    /**
     * NKgram: бегунок плеера. В Material 3 это акцентная точка с мягким свечением:
     * при перетаскивании свечение разрастается, поэтому полоса отзывается на палец так же,
     * как анимации в остальном интерфейсе.
     */
    private void drawThumb(Canvas canvas, float cx, float cy, float radius) {
        if (radius <= 0) {
            return;
        }
        if (!m3) {
            canvas.drawCircle(cx, cy, radius, paint);
            return;
        }
        final int core = paint.getColor();
        final int coreAlpha = Color.alpha(core);
        if (coreAlpha <= 0) {
            return;
        }
        updateM3Press();
        final float glow = radius * (1.9f + 0.7f * m3PressT);
        m3HaloPaint.setColor(core);
        m3HaloPaint.setAlpha(Math.round(coreAlpha * (0.14f + 0.16f * m3PressT)));
        canvas.drawCircle(cx, cy, glow, m3HaloPaint);
        m3HaloPaint.setAlpha(Math.round(coreAlpha * (0.24f + 0.2f * m3PressT)));
        canvas.drawCircle(cx, cy, glow * 0.72f, m3HaloPaint);
        if (m3PressT > 0.01f) {
            // Ripple при перетаскивании: расходящееся кольцо, как у M3 slider.
            final long now = SystemClock.elapsedRealtime();
            long dt = now - m3RippleLastTime;
            m3RippleLastTime = now;
            if (dt <= 0 || dt > 40) {
                dt = 16;
            }
            m3RippleT += dt / 720f;
            if (m3RippleT > 1f) {
                m3RippleT -= 1f;
            }
            m3HaloPaint.setAlpha(Math.round(coreAlpha * 0.20f * (1f - m3RippleT) * m3PressT));
            canvas.drawCircle(cx, cy, radius * (1.3f + m3RippleT * 1.5f), m3HaloPaint);
            if (parentView != null) {
                parentView.invalidate();
            }
        } else {
            m3RippleT = 0f;
        }
        canvas.drawCircle(cx, cy, radius, paint);
    }

    /** Плавно ведёт «дыхание» бегунка к состоянию нажатия. */
    private void updateM3Press() {
        final float target = pressed ? 1f : 0f;
        if (Math.abs(m3PressT - target) < 0.01f) {
            m3PressT = target;
            return;
        }
        final long now = SystemClock.elapsedRealtime();
        long dt = now - m3PressLastTime;
        m3PressLastTime = now;
        if (dt <= 0 || dt > 40) {
            dt = 16;
        }
        final float step = dt / 160f;
        m3PressT += target > m3PressT ? step : -step;
        m3PressT = Math.max(0f, Math.min(1f, m3PressT));
        if (parentView != null) {
            parentView.invalidate();
        }
    }

    /** Амплитуда волны: при перетаскивании она «дышит» и становится заметнее. */
    private float m3WaveAmplitude() {
        return AndroidUtilities.dp(AndroidUtilities.lerp(M3_WAVE_AMPLITUDE_DP, M3_WAVE_AMPLITUDE_PRESSED_DP, m3PressT));
    }

    /**
     * Толщина волны. В покое равна высоте дорожки, при зажатии раздаётся —
     * дорожка становится «шире», это и есть визуальный отклик на палец.
     */
    private float m3WaveThickness(float trackHeight) {
        return trackHeight * AndroidUtilities.lerp(1f, M3_WAVE_THICKNESS_PRESSED, m3PressT);
    }

    /**
     * NKgram: дорожка-волна Material 3 Expressive. Толщина линии равна высоте дорожки,
     * амплитуда небольшая, концы скруглены. Фаза отсчитывается от левого края, поэтому
     * фон, буфер и прогресс лежат ровно друг на друге — волна не «двоится».
     * <p>
     * {@code frontX} — точка, до которой дошёл бегунок: левее волна уже разыгралась,
     * впереди амплитуда плавно уходит в ноль, чтобы непросмотренная часть оставалась
     * ровной линией. {@link Float#MAX_VALUE} — волна на всю длину (буфер, мини-плеер).
     */
    private void drawM3Wave(Canvas canvas, RectF r, Paint p, float originX, float frontX) {
        if (r.width() <= 0 || r.height() <= 0) {
            return;
        }
        final float cy = r.centerY();
        final float amplitude = m3WaveAmplitude();
        final float wavelength = AndroidUtilities.dp(M3_WAVE_LENGTH_DP);
        // волна «набирает силу» коротко за фронтом, чтобы у пилюли не было плоского провала
        final float rampLength = wavelength * 0.75f;
        final float step = Math.max(AndroidUtilities.dp(1.5f), 1f);
        if (m3WavePath == null) {
            m3WavePath = new Path();
        }
        m3WavePath.reset();
        m3WavePath.moveTo(r.left, cy);
        for (float x = r.left + step; ; x += step) {
            final float xx = Math.min(x, r.right);
            final float amp = amplitude * m3WaveEnvelope(xx, frontX, rampLength);
            m3WavePath.lineTo(xx, cy + (float) Math.sin((xx - originX) / wavelength * Math.PI * 2.0 + m3WavePhase) * amp);
            if (xx >= r.right) {
                break;
            }
        }
        final Paint.Style wasStyle = p.getStyle();
        final float wasWidth = p.getStrokeWidth();
        final Paint.Cap wasCap = p.getStrokeCap();
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        // толщина растёт при зажатии: волна становится шире, это и есть отклик
        p.setStrokeWidth(m3WaveThickness(r.height()));
        canvas.drawPath(m3WavePath, p);
        p.setStyle(wasStyle);
        p.setStrokeWidth(wasWidth);
        p.setStrokeCap(wasCap);
    }

    /**
     * Огибающая волны: 0 ровно на фронте, 1 — на длине волны позади него.
     * Благодаря плавному входу волна выползает из линии без излома и ступеньки.
     */
    private static float m3WaveEnvelope(float x, float frontX, float rampLength) {
        if (frontX >= Float.MAX_VALUE) {
            return 1f;
        }
        final float t = (frontX - x) / rampLength;
        if (t <= 0f) {
            return 0f;
        }
        if (t >= 1f) {
            return 1f;
        }
        return t * t * (3f - 2f * t);
    }

    /**
     * NKgram: волна едет, только пока видео играет. На паузе анимация замирает,
     * а следующий кадр после возврата — плавный, без скачка фазы.
     */
    public void setWaveAnimating(boolean value) {
        if (m3WaveAnimating != value) {
            m3WaveAnimating = value;
            m3WaveLastTime = SystemClock.elapsedRealtime();
            if (parentView != null) {
                parentView.invalidate();
            }
        }
    }

    /** Движение фазы по времени кадра: одна общая фаза на всю дорожку. */
    private void updateM3WavePhase() {
        final long now = SystemClock.elapsedRealtime();
        if (!m3WaveAnimating) {
            m3WaveLastTime = now;
            return;
        }
        long dt = now - m3WaveLastTime;
        m3WaveLastTime = now;
        if (dt <= 0 || dt > 40) {
            dt = 16;
        }
        m3WavePhase += dt / 240f;
        final float twoPi = (float) (Math.PI * 2);
        if (m3WavePhase > twoPi) {
            m3WavePhase -= twoPi;
        }
        if (parentView != null) {
            parentView.invalidate();
        }
    }

    /** Плавное «дыхание» бегунка: радиус тянется к целевому значению по времени кадра. */
    private float updateCircleRadius() {
        final int newRad = AndroidUtilities.dp(m3 ? (pressed ? 10 : 6) : (pressed ? 8 : 6));
        if (currentRadius != newRad) {
            final long newUpdateTime = SystemClock.elapsedRealtime();
            long dt = newUpdateTime - lastUpdateTime;
            lastUpdateTime = newUpdateTime;
            if (dt > 18) {
                dt = 16;
            }
            if (currentRadius < newRad) {
                currentRadius += AndroidUtilities.dp(1) * (dt / 60.0f);
                if (currentRadius > newRad) {
                    currentRadius = newRad;
                }
            } else {
                currentRadius -= AndroidUtilities.dp(1) * (dt / 60.0f);
                if (currentRadius < newRad) {
                    currentRadius = newRad;
                }
            }
            if (parentView != null) {
                parentView.invalidate();
            }
        }
        return AndroidUtilities.lerp(currentRadius, 0, transitionProgress);
    }

    /** Кусок волны между {@code from} и {@code to}: фаза общая для всей полосы. */
    private void drawM3WaveSegment(Canvas canvas, float from, float to, float frontX) {
        if (to - from <= AndroidUtilities.dp(1f)) {
            return;
        }
        m3SegmentRect.set(from, rect.top, to, rect.bottom);
        drawM3Wave(canvas, m3SegmentRect, paint, rect.left, frontX);
    }

    /**
     * NKgram: ровный кусок дорожки — непросмотренная часть. Толщина и круглые торцы
     * те же, что у волны, поэтому стык с фронтом не читается как обрыв.
     */
    private void drawM3FlatSegment(Canvas canvas, float from, float to) {
        if (to - from <= AndroidUtilities.dp(0.6f)) {
            return;
        }
        final float cy = rect.centerY();
        final Paint.Style wasStyle = paint.getStyle();
        final float wasWidth = paint.getStrokeWidth();
        final Paint.Cap wasCap = paint.getStrokeCap();
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(m3WaveThickness(rect.height()));
        canvas.drawLine(from, cy, to, cy, paint);
        paint.setStyle(wasStyle);
        paint.setStrokeWidth(wasWidth);
        paint.setStrokeCap(wasCap);
    }

    /** Фронт плавно догоняет бегунок: при перемотке волна набегает, а не включается рывком. */
    private void updateM3WaveFront(float targetX) {
        final long now = SystemClock.elapsedRealtime();
        if (Float.isNaN(m3WaveFrontX)) {
            m3WaveFrontX = targetX;
            m3WaveFrontLastTime = now;
            return;
        }
        long dt = now - m3WaveFrontLastTime;
        m3WaveFrontLastTime = now;
        if (dt <= 0 || dt > 50) {
            dt = 16;
        }
        final float k = 1f - (float) Math.exp(-dt / 90f);
        final float previous = m3WaveFrontX;
        m3WaveFrontX += (targetX - m3WaveFrontX) * k;
        if (Math.abs(targetX - m3WaveFrontX) < 0.35f) {
            m3WaveFrontX = targetX;
        }
        if (Math.abs(m3WaveFrontX - previous) > 0.02f && parentView != null) {
            parentView.invalidate();
        }
    }

    /**
     * NKgram: дорожка M3 в полноэкранном плеере. Просмотренное — акцентная волна,
     * непросмотренное — ровная серая линия: она «оживает» только когда слайдер её
     * пересёк. На границе — разрез с вертикальной пилюлей, как у M3-слайдера.
     * Фаза волны общая, поэтому стыки не «двоятся».
     */
    private void drawM3WaveTrack(Canvas canvas, float currentThumbX) {
        final float left = rect.left;
        final float right = horizontalPadding + thumbWidth / 2f + (width - thumbWidth);
        if (right <= left) {
            return;
        }
        final float progressX = Math.max(left, Math.min(right,
                horizontalPadding + thumbWidth / 2f + (pressed ? draggingThumbX : currentThumbX)));
        /*
         * Разрез вокруг пилюли. Концы волны рисуются со скруглением и потому
         * выступают ещё на половину толщины дорожки — этот выступ вычитаем,
         * иначе пилюля воткнётся прямо в волну.
         */
        final float pillWidth = AndroidUtilities.dp(M3_PILL_WIDTH_DP + 1.8f);
        // выступ скруглённого конца = половина текущей толщины волны (она растёт при нажатии)
        final float gap = (pillWidth + AndroidUtilities.dp(5f) + m3WaveThickness(rect.height())) / 2f;

        updateM3WaveFront(progressX);
        final float frontX = m3WaveFrontX;

        // остаток: ровная серая линия справа от разреза, пока бегунок дальше не прошёл
        setPaintColor(selected ? backgroundSelectedColor : backgroundColor, 1f);
        drawM3FlatSegment(canvas, Math.min(right, progressX + gap), right);

        // буфер: докачанная, но ещё не просмотренная часть — тоже линия
        final float bufferedX = Math.max(left, Math.min(right,
                horizontalPadding + thumbWidth / 2f + bufferedProgress * (width - thumbWidth)));
        if (bufferedX > progressX + gap * 2f && cacheColor != 0) {
            setPaintColor(selected ? backgroundSelectedColor : cacheColor, 1f);
            drawM3FlatSegment(canvas, progressX + gap, bufferedX);
        }

        // прошедшая часть — акцент: волна набегает из-под фронта и разыгрывается левее
        setPaintColor(progressColor, 1f);
        drawM3WaveSegment(canvas, left, progressX - gap, frontX);

        // пилюля ровно в разрезе: она и есть «где мы сейчас»
        drawM3WavePill(canvas, progressX, rect.centerY());
    }

    /**
     * NKgram: бегунок M3 — вертикальная пилюля с круглыми торцами, как у слайдера
     * Material 3 Expressive. Она делит волну: слева акцент, справа серый остаток.
     * При перетаскивании пилюля чуть вытягивается и становится толще.
     */
    private void drawM3WavePill(Canvas canvas, float cx, float cy) {
        /*
         * «Дыхание» бегунка ведёт именно этот кадр: раньше его запускал drawThumb,
         * а в волновом режиме тот больше не вызывается — без этого пилюля не росла.
         */
        updateM3Press();
        final float pillWidth = AndroidUtilities.dp(
                AndroidUtilities.lerp(M3_PILL_WIDTH_DP, M3_PILL_WIDTH_DP + 1.8f, m3PressT));
        float pillHeight = AndroidUtilities.dp(
                AndroidUtilities.lerp(M3_PILL_MIN_HEIGHT_DP, M3_PILL_MAX_HEIGHT_DP, m3PressT));
        // не выпускаем за границы view, иначе пилюлю срежет по краям
        pillHeight = Math.min(pillHeight, Math.max(AndroidUtilities.dp(8), height - AndroidUtilities.dp(2)));
        final float halfWidth = pillWidth / 2f;
        final float halfHeight = pillHeight / 2f;

        // мягкое свечение — отклик на зажатие, как у прежнего круглого бегунка
        final int coreAlpha = Color.alpha(circleColor);
        if (m3PressT > 0.01f && coreAlpha > 0) {
            m3HaloPaint.setColor(circleColor);
            m3HaloPaint.setAlpha(Math.round(coreAlpha * (0.10f + 0.18f * m3PressT)));
            final float glowWidth = pillWidth * (2.6f + 1.6f * m3PressT);
            final float glowHeight = pillHeight * (1.10f + 0.12f * m3PressT);
            m3PillHaloRect.set(cx - glowWidth / 2f, cy - glowHeight / 2f,
                    cx + glowWidth / 2f, cy + glowHeight / 2f);
            canvas.drawRoundRect(m3PillHaloRect, glowWidth / 2f, glowWidth / 2f, m3HaloPaint);
        }

        m3PillRect.set(cx - halfWidth, cy - halfHeight, cx + halfWidth, cy + halfHeight);
        paint.setColor(circleColor);
        paint.setStyle(Paint.Style.FILL);
        // радиус по ширине: торцы полностью круглые, получается капсула
        canvas.drawRoundRect(m3PillRect, halfWidth, halfWidth, paint);
    }

    private void drawProgressBar(Canvas canvas, RectF rect, Paint paint) {
        if (m3 && (timestamps == null || timestamps.isEmpty())) {
            // M3 Expressive: вместо капсулы — волна
            drawM3Wave(canvas, rect, paint, rect.left, Float.MAX_VALUE);
            return;
        }
        float radius = AndroidUtilities.dp(AndroidUtilities.lerp(2, 1, transitionProgress));
        if (timestamps == null || timestamps.isEmpty()) {
            canvas.drawRoundRect(rect, radius, radius, paint);
        } else {
            float lineWidth = rect.bottom - rect.top;
            float left = horizontalPadding + AndroidUtilities.lerp(thumbWidth / 2f, 0, transitionProgress);
            float right = horizontalPadding + AndroidUtilities.lerp(width - thumbWidth / 2f, parentView.getWidth() - horizontalPadding * 2f, transitionProgress);
            AndroidUtilities.rectTmp.set(rect);
            float halfGap = AndroidUtilities.dp(TIMESTAMP_GAP * timestampsAppearing) / 2f;
            if (tmpPath == null) {
                tmpPath = new Path();
            }
            tmpPath.reset();
            float minDur = AndroidUtilities.dp(4) / (right - left);
            int start = -1, end = -1;
            for (int i = 0; i < timestamps.size(); ++i) {
                if (timestamps.get(i).first >= minDur) {
                    start = i;
                    break;
                }
            }
            if (start < 0) {
                start = 0;
            }
            for (int i = timestamps.size() - 1; i >= 0; --i) {
                if (1f - timestamps.get(i).first >= minDur) {
                    end = i + 1;
                    break;
                }
            }
            if (end < 0) {
                end = timestamps.size();
            }
            boolean first = true;
            for (int i = start; i <= end; ++i) {
                float from = i == start ? 0 : timestamps.get(i - 1).first;
                float to = i == end ? 1 : timestamps.get(i).first;
                while (i != end && i != 0 && i < timestamps.size() - 1 && timestamps.get(i).first - from <= minDur) {
                    i++;
                    to = timestamps.get(i).first;
                }

                AndroidUtilities.rectTmp.left = AndroidUtilities.lerp(left, right, from) + (i > 0 ? halfGap : 0);
                AndroidUtilities.rectTmp.right = AndroidUtilities.lerp(left, right, to) - (i < end ? halfGap : 0);

                boolean last;
                if (last = AndroidUtilities.rectTmp.right > rect.right) {
                    AndroidUtilities.rectTmp.right = rect.right;
                }
                if (AndroidUtilities.rectTmp.right < rect.left) {
                    continue;
                }
                if (AndroidUtilities.rectTmp.left < rect.left) {
                    AndroidUtilities.rectTmp.left = rect.left;
                }

                if (tmpRadii == null) {
                    tmpRadii = new float[8];
                }
                if (i == start || last && AndroidUtilities.rectTmp.left >= rect.left) {
                    tmpRadii[0] = tmpRadii[1] = tmpRadii[6] = tmpRadii[7] = radius;
                    tmpRadii[2] = tmpRadii[3] = tmpRadii[4] = tmpRadii[5] = radius * 0.7f * timestampsAppearing;
                } else if (i >= end) {
                    tmpRadii[0] = tmpRadii[1] = tmpRadii[6] = tmpRadii[7] = radius * 0.7f * timestampsAppearing;
                    tmpRadii[2] = tmpRadii[3] = tmpRadii[4] = tmpRadii[5] = radius;
                } else {
                    tmpRadii[0] = tmpRadii[1] = tmpRadii[6] = tmpRadii[7] =
                    tmpRadii[2] = tmpRadii[3] = tmpRadii[4] = tmpRadii[5] = radius * 0.7f * timestampsAppearing;
                }
                tmpPath.addRoundRect(AndroidUtilities.rectTmp, tmpRadii, Path.Direction.CW);

                if (last) {
                    break;
                }
            }
            canvas.drawPath(tmpPath, paint);
        }
    }


    private int currentTimestamp = -1, lastTimestamp = -1;
    private StaticLayout[] timestampLabel;
    private TextPaint timestampLabelPaint;
    private float timestampChangeT = 1;
    private int timestampChangeDirection;
    private long lastTimestampUpdate;
    private float lastWidth = -1;

    private void drawTimestampLabel(Canvas canvas) {
        if (timestamps == null || timestamps.isEmpty()) {
            return;
        }

        float progress = pressed || pressedDelayed ? (draggingThumbX / (float) (width - thumbWidth)) : (animatedThumbX / (float) (width - thumbWidth));

        int timestampIndex = -1;
        for (int i = timestamps.size() - 1; i >= 0; --i) {
            if (timestamps.get(i).first - 0.001f <= progress) {
                timestampIndex = i;
                break;
            }
        }

        if (timestampLabel == null) {
            timestampLabel = new StaticLayout[2];
        }

        float left = horizontalPadding + AndroidUtilities.lerp(thumbWidth / 2f, 0, transitionProgress);
        float right = horizontalPadding + AndroidUtilities.lerp(width - thumbWidth / 2f, parentView.getWidth() - horizontalPadding * 2f, transitionProgress);
        float rightPadded = horizontalPadding + (width - thumbWidth / 2f);
        float width = Math.abs(left - rightPadded) - AndroidUtilities.dp(16);

        if (lastWidth > 0 && Math.abs(lastWidth - width) > 0.01f) {
            if (timestampLabel[0] != null) {
                timestampLabel[0] = makeStaticLayout(timestampLabel[0].getText(), (int) width);
            }
            if (timestampLabel[1] != null) {
                timestampLabel[1] = makeStaticLayout(timestampLabel[1].getText(), (int) width);
            }
        }
        lastWidth = width;

        if (timestampIndex != currentTimestamp) {
            timestampLabel[1] = timestampLabel[0];
            if (pressed) {
                AndroidUtilities.vibrateCursor(parentView);
            }
            if (timestampIndex >= 0 && timestampIndex < timestamps.size()) {
                CharSequence label = timestamps.get(timestampIndex).second;
                if (label == null) {
                    timestampLabel[0] = null;
                } else {
                    timestampLabel[0] = makeStaticLayout(label, (int) width);
                }
            } else {
                timestampLabel[0] = null;
            }
            timestampChangeT = 0;
            if (timestampIndex == -1) {
                timestampChangeDirection = -1;
            } else if (currentTimestamp == -1) {
                timestampChangeDirection = 1;
            } else if (timestampIndex < currentTimestamp) {
                timestampChangeDirection = -1;
            } else if (timestampIndex > currentTimestamp) {
                timestampChangeDirection = 1;
            }
            lastTimestamp = currentTimestamp;
            currentTimestamp = timestampIndex;
        }
        if (timestampChangeT < 1f) {
            long tx = Math.min(17, Math.abs(SystemClock.elapsedRealtime() - lastTimestampUpdate));
            float duration = timestamps.size() > 8 ? 160f : 220f;
            timestampChangeT = Math.min(timestampChangeT + tx / duration, 1);
            parentView.invalidate();
            lastTimestampUpdate = SystemClock.elapsedRealtime();
        }
        if (timestampsAppearing < 1f) {
            long tx = Math.min(17, Math.abs(SystemClock.elapsedRealtime() - lastTimestampUpdate));
            timestampsAppearing = Math.min(timestampsAppearing + tx / 200f, 1);
            parentView.invalidate();
            lastTimestampsAppearingUpdate = SystemClock.elapsedRealtime();
        }
        float changeT = CubicBezierInterpolator.DEFAULT.getInterpolation(timestampChangeT);

        canvas.save();
        float bottom = AndroidUtilities.lerp((height + lineHeight) / 2f, height - AndroidUtilities.dp(3), transitionProgress);
        canvas.translate(left + (right - rightPadded) * (transitionProgress), bottom + AndroidUtilities.dp(12));
        if (timestampLabel[1] != null) {
            canvas.save();
            if (timestampChangeDirection != 0) {
                canvas.translate(AndroidUtilities.dp(8) + AndroidUtilities.dp(16) * -timestampChangeDirection * changeT, 0);
            }
            canvas.translate(0, -timestampLabel[1].getHeight() / 2f);
            timestampLabelPaint.setAlpha((int) (255 * (1f - transitionProgress) * (1f - changeT) * timestampsAppearing));
            timestampLabel[1].draw(canvas);
            canvas.restore();
        }
        if (timestampLabel[0] != null) {
            canvas.save();
            if (timestampChangeDirection != 0) {
                canvas.translate(AndroidUtilities.dp(8) + AndroidUtilities.dp(16) * timestampChangeDirection * (1f - changeT), 0);
            }
            canvas.translate(0, -timestampLabel[0].getHeight() / 2f);
            timestampLabelPaint.setAlpha((int) (255 * (1f - transitionProgress) * changeT * timestampsAppearing));
            timestampLabel[0].draw(canvas);
            canvas.restore();
        }
        canvas.restore();
    }

    private StaticLayout makeStaticLayout(CharSequence text, int width) {
        if (timestampLabelPaint == null) {
            timestampLabelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            timestampLabelPaint.setTextSize(AndroidUtilities.dp(12));
            timestampLabelPaint.setColor(0xffffffff);
        }
        if (text == null) {
            text = "";
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return StaticLayout.Builder.obtain(text, 0, text.length(), timestampLabelPaint, width)
                    .setMaxLines(1)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .setEllipsizedWidth(Math.min(AndroidUtilities.dp(400), width))
                    .build();
        } else {
            return new StaticLayout(
                text,
                0,
                text.length(),
                timestampLabelPaint,
                width,
                Layout.Alignment.ALIGN_CENTER,
                1,
                0,
                false,
                TextUtils.TruncateAt.END,
                Math.min(AndroidUtilities.dp(400), (int) width)
            );
        }
    }

    private void setPaintColor(int color, float alpha) {
        if (alpha < 1f) {
            color = ColorUtils.setAlphaComponent(color, (int) (Color.alpha(color) * alpha));
        }
        paint.setColor(color);
    }
}
