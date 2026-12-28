package org.telegram.ui.Components;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.view.MotionEvent;
import android.view.animation.Interpolator;
import android.widget.SeekBar;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.MessagesController;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.NkgramM3Colors;

/**
 * NKgram: слайдер Material 3 Expressive.
 * <p>
 * Наследуется от {@link SeekBar}, поэтому сохраняет всю логику прогресса, слушателей и
 * доступности, но рисуется сам: дорожка-капсула, акцентная активная часть, вертикальный
 * ползунок-«палочка» и точка-индикатор в конце — как в Material 3 Expressive.
 * <p>
 * Используется во всех слайдерах настроек NKgram.
 */
public class NkgramM3Slider extends SeekBar {

    private static final int TRACK_HEIGHT_DP = 16;
    private static final int TRACK_MARGIN_DP = 10;
    private static final int HANDLE_WIDTH_DP = 4;
    private static final int HANDLE_WIDTH_PRESSED_DP = 8;
    private static final int HANDLE_HEIGHT_DP = 32;
    private static final int STOP_DOT_DP = 4;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stopPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();
    private final RectF handleRect = new RectF();

    private ValueAnimator pressAnimator;
    private float press;

    public NkgramM3Slider(Context context) {
        super(context);
        setSplitTrack(false);
    }

    @Override
    protected synchronized void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int width = resolveSize(AndroidUtilities.dp(200), widthMeasureSpec);
        final int height = resolveSize(AndroidUtilities.dp(NkgramM3.TOUCH_TARGET_DP), heightMeasureSpec);
        setMeasuredDimension(width, height);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        final boolean handled = super.onTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            animatePress(true);
        } else if (event.getActionMasked() == MotionEvent.ACTION_UP
                || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            animatePress(false);
        }
        return handled;
    }

    private void animatePress(boolean pressed) {
        final float to = pressed ? 1f : 0f;
        if (press == to) {
            return;
        }
        if (pressAnimator != null) {
            pressAnimator.cancel();
        }
        pressAnimator = ValueAnimator.ofFloat(press, to);
        pressAnimator.setDuration(NkgramM3.duration(NkgramM3.DURATION_SHORT2));
        pressAnimator.setInterpolator(NkgramM3.standard());
        pressAnimator.addUpdateListener(a -> {
            press = (float) a.getAnimatedValue();
            invalidate();
        });
        pressAnimator.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (pressAnimator != null) {
            pressAnimator.cancel();
            pressAnimator = null;
        }
    }

    @Override
    protected synchronized void onDraw(@NonNull Canvas canvas) {
        final int max = Math.max(1, getMax());
        final float fraction = Math.max(0f, Math.min(1f, getProgress() / (float) max));

        if (SharedConfig.nkgramGlassEnabled() || MessagesController.getGlobalMainSettings().getBoolean("nkgram_liquid_glass_everywhere", false)) {
            drawGlass(canvas, fraction);
            return;
        }

        final float margin = AndroidUtilities.dp(TRACK_MARGIN_DP);
        final float trackHeight = AndroidUtilities.dp(TRACK_HEIGHT_DP);
        final float radius = trackHeight / 2f;
        final float cy = getHeight() / 2f;

        trackRect.set(margin, cy - trackHeight / 2f, getWidth() - margin, cy + trackHeight / 2f);

        // сначала геометрия ручки: она же задаёт зазор в дорожке
        final Interpolator easing = NkgramM3.standard();
        final float t = easing.getInterpolation(press);
        final float handleWidth = AndroidUtilities.dp(HANDLE_WIDTH_DP)
                + AndroidUtilities.dp(HANDLE_WIDTH_PRESSED_DP - HANDLE_WIDTH_DP) * t;
        final float handleHeight = AndroidUtilities.dp(HANDLE_HEIGHT_DP) * (1f + 0.10f * t);
        final float gap = AndroidUtilities.dp(6) + handleWidth / 2f;
        final float handleCx = Math.min(trackRect.right - handleWidth / 2f - gap,
                Math.max(trackRect.left + handleWidth / 2f + gap,
                        trackRect.left + trackRect.width() * fraction));

        paint.setStyle(Paint.Style.FILL);

        /*
         * M3 Expressive: дорожка не проходит под ручкой — она разрывается с двух сторон,
         * и разрыв растёт при нажатии. Так ручка читается как отдельный элемент, а не как
         * нарост на линии.
         */
        final float inactiveLeft = Math.min(trackRect.right, handleCx + gap);
        if (inactiveLeft < trackRect.right) {
            paint.setColor(NkgramM3Colors.track());
            canvas.drawRoundRect(inactiveLeft, trackRect.top, trackRect.right, trackRect.bottom, radius, radius, paint);
        }

        final float activeRight = Math.max(trackRect.left, handleCx - gap);
        if (activeRight > trackRect.left) {
            paint.setColor(NkgramM3Colors.primary());
            canvas.drawRoundRect(trackRect.left, trackRect.top, activeRight, trackRect.bottom, radius, radius, paint);
        }

        // точка-индикатор в конце дорожки: деталь M3 Expressive
        if (fraction < 0.999f && trackRect.right - inactiveLeft > AndroidUtilities.dp(16)) {
            stopPaint.setStyle(Paint.Style.FILL);
            stopPaint.setColor(NkgramM3.alpha(NkgramM3Colors.onSurfaceVariant(), 0.6f));
            final float dot = AndroidUtilities.dp(STOP_DOT_DP);
            final float dotCx = trackRect.right - dot / 2f - AndroidUtilities.dp(2);
            canvas.drawCircle(dotCx, cy, dot / 2f, stopPaint);
        }

        // ручка: вертикальная «палочка», которая толстеет и чуть вытягивается при нажатии
        handleRect.set(
                handleCx - handleWidth / 2f, cy - handleHeight / 2f,
                handleCx + handleWidth / 2f, cy + handleHeight / 2f);

        paint.setColor(NkgramM3Colors.primary());
        final float handleRadius = handleWidth / 2f;
        canvas.drawRoundRect(handleRect, handleRadius, handleRadius, paint);
    }

    /** NKgram: ползунок в стиле стекла. Не нажат — непрозрачная капсула цвета окружения; нажат — растёт и становится настоящим Glass V2. */
    private void drawGlass(Canvas canvas, float fraction) {
        final float margin = AndroidUtilities.dp(TRACK_MARGIN_DP);
        final float trackHeight = AndroidUtilities.dp(11);
        final float cy = getHeight() / 2f;
        final float radius = trackHeight / 2f;
        final float left = margin, right = getWidth() - margin;

        final float grow = 1f + 0.12f * press;
        final float knobW = AndroidUtilities.dp(48) * grow;
        final float knobH = AndroidUtilities.dp(28) * grow;
        final float knobR = knobH / 2f;
        final float knobCx = Math.max(left + knobW / 2f, Math.min(right - knobW / 2f, left + (right - left) * fraction));
        final int bgColor = NkgramM3.enabled() ? NkgramM3Colors.surfaceLow() : Theme.getColor(Theme.key_windowBackgroundWhite);

        paint.setStyle(Paint.Style.FILL);
        trackRect.set(left, cy - trackHeight / 2f, right, cy + trackHeight / 2f);
        paint.setColor(NkgramM3Colors.track());
        canvas.drawRoundRect(trackRect, radius, radius, paint);
        if (knobCx > left) {
            trackRect.set(left, cy - trackHeight / 2f, knobCx, cy + trackHeight / 2f);
            paint.setColor(NkgramM3Colors.primary());
            canvas.drawRoundRect(trackRect, radius, radius, paint);
        }

        final float knobLeft = knobCx - knobW / 2f;
        final float knobTop = cy - knobH / 2f;

        if (press <= 0.01f) {
            paint.setColor(0x2E000000);
            handleRect.set(knobLeft, knobTop + AndroidUtilities.dp(1.5f), knobLeft + knobW, knobTop + knobH + AndroidUtilities.dp(1.5f));
            canvas.drawRoundRect(handleRect, knobR, knobR, paint);
            paint.setColor(bgColor);
            handleRect.set(knobLeft, knobTop, knobLeft + knobW, knobTop + knobH);
            canvas.drawRoundRect(handleRect, knobR, knobR, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(AndroidUtilities.dp(1f));
            paint.setColor(NkgramM3.alpha(NkgramM3Colors.onSurfaceVariant(), 0.18f));
            canvas.drawRoundRect(handleRect, knobR, knobR, paint);
            paint.setStyle(Paint.Style.FILL);
            return;
        }

        if (Build.VERSION.SDK_INT >= 33) {
            if (glassRenderer == null) {
                glassRenderer = new GlassKnobRenderer();
            }
            glassRenderer.draw(canvas, knobLeft, knobTop, knobW, knobH, knobR,
                    left, right, trackHeight, cy, knobCx, NkgramM3Colors.primary(), NkgramM3Colors.track(), bgColor);
            return;
        }

        paint.setColor(0x4DFFFFFF);
        handleRect.set(knobLeft, knobTop, knobLeft + knobW, knobTop + knobH);
        canvas.drawRoundRect(handleRect, knobR, knobR, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(AndroidUtilities.dp(1.2f));
        paint.setColor(0xB3FFFFFF);
        canvas.drawRoundRect(handleRect, knobR, knobR, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private GlassKnobRenderer glassRenderer;

    @android.annotation.TargetApi(33)
    private static final class GlassKnobRenderer {
        private final android.graphics.RenderNode node = new android.graphics.RenderNode("nkSliderGlass");
        private final org.telegram.ui.Components.glass.NkgramGlassV2Effect effect = new org.telegram.ui.Components.glass.NkgramGlassV2Effect(node);
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path clip = new android.graphics.Path();

        void draw(Canvas canvas, float knobLeft, float knobTop, float knobW, float knobH, float knobR,
                  float trackLeft, float trackRight, float trackH, float cy, float knobCx,
                  int activeColor, int inactiveColor, int bgColor) {
            final int w = Math.max(1, Math.round(knobW));
            final int h = Math.max(1, Math.round(knobH));
            node.setPosition(0, 0, w, h);
            final android.graphics.RecordingCanvas rc = node.beginRecording(w, h);
            bgPaint.setColor(bgColor);
            rc.drawRect(0, 0, w, h, bgPaint);
            trackPaint.setStyle(Paint.Style.FILL);
            final float ty = cy - knobTop;
            final float radius = trackH / 2f;
            final float il = Math.max(0f, trackLeft - knobLeft);
            final float ir = Math.min(w, trackRight - knobLeft);
            if (ir > il) {
                trackPaint.setColor(inactiveColor);
                rc.drawRoundRect(il, ty - trackH / 2f, ir, ty + trackH / 2f, radius, radius, trackPaint);
            }
            final float ar = Math.min(w, knobCx - knobLeft);
            if (ar > il) {
                trackPaint.setColor(activeColor);
                rc.drawRoundRect(il, ty - trackH / 2f, ar, ty + trackH / 2f, radius, radius, trackPaint);
            }
            node.endRecording();
            effect.setLightAngle(-45f);
            effect.setLook(1.0f, 0.62f, 0.95f, 0.5f, 18f, 0.10f);
            effect.setBlur(AndroidUtilities.dp(2.2f));
            effect.setFacets(4f, 0.10f);
            effect.update(w, h, 0, 0, knobR, knobR, knobR, knobR,
                    Math.max(4f, knobH * 0.30f), 0.9f, 1.45f,
                    Math.max(1f, AndroidUtilities.dp(1.5f)), 0, 0f, 0f, 1);
            clip.reset();
            clip.addRoundRect(knobLeft, knobTop, knobLeft + knobW, knobTop + knobH,
                    knobR, knobR, android.graphics.Path.Direction.CW);
            final int save = canvas.save();
            canvas.clipPath(clip);
            canvas.translate(knobLeft, knobTop);
            canvas.drawRenderNode(node);
            canvas.restoreToCount(save);
        }
    }

    /** Совместимость: старый код мог вызывать setThumbOffset вручную. */
    @Override
    public void setThumbOffset(int thumbOffset) {
        // своя геометрия: смещение системного ползунка не используется
    }

    @Override
    public void setProgressDrawable(android.graphics.drawable.Drawable d) {
        // рисуем дорожку сами
    }

    @Override
    public void setThumb(android.graphics.drawable.Drawable thumb) {
        // рисуем ползунок сами, но оставляем системный как носитель состояния
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
            super.setThumb(thumb);
        }
    }
}
