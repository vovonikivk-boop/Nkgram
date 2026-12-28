package org.telegram.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AvatarDrawable;

/**
 * NKgram: превью нового экрана чата.
 * <p>
 * Миниатюра собрана из тех же элементов, что и настоящий экран: стеклянная пилюля шапки
 * с ником и статусом, пара пузырей сообщений и пилюля ввода с кнопкой микрофона.
 * <p>
 * При включении режима пилюля ввода укорачивается, а микрофон получает собственный
 * стеклянный кругляш. Шапка чата остаётся классической.
 */
public class NKgramChatPreview extends View {

    private static final long ANIM_DURATION = 320;

    private static final float HEIGHT_DP = 210f;
    private static final float SIDE_DP = 12f;
    private static final float HEADER_TOP_DP = 10f;
    private static final float HEADER_HEIGHT_DP = 42f;
    private static final float AVATAR_SIZE_DP = 32f;
    private static final float INPUT_HEIGHT_DP = 44f;
    /** Размер кнопки микрофона — как у настоящей пилюли ввода. */
    private static final float MIC_SIZE_DP = 44f;
    private static final float MIC_GAP_DP = 6f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint micPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint namePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint statusPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint hintPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    private final RectF rect = new RectF();
    private final AvatarDrawable avatarDrawable = new AvatarDrawable();

    /** 0 — обычный экран чата, 1 — новый вид. */
    private float progress;
    private float targetProgress;
    private ValueAnimator animator;

    public NKgramChatPreview(Context context) {
        super(context);
        avatarDrawable.setInfo(1, "NK", null);
        progress = targetProgress = SharedConfig.nkgram_chat_redesign ? 1f : 0f;
    }

    /** Переключает превью между обычным и новым экраном чата. */
    public void setRedesignEnabled(boolean enabled, boolean animate) {
        final float target = enabled ? 1f : 0f;
        targetProgress = target;
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        if (!animate || Math.abs(progress - target) < 0.001f) {
            progress = target;
            invalidate();
            return;
        }
        final ValueAnimator valueAnimator = ValueAnimator.ofFloat(progress, target);
        valueAnimator.setDuration(ANIM_DURATION);
        valueAnimator.setInterpolator(new DecelerateInterpolator(1.8f));
        valueAnimator.addUpdateListener(animation -> {
            progress = (float) animation.getAnimatedValue();
            invalidate();
        });
        valueAnimator.start();
        animator = valueAnimator;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), AndroidUtilities.dp(HEIGHT_DP));
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) {
            animator.cancel();
            animator = null;
            progress = targetProgress;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int width = getMeasuredWidth();
        final int height = getMeasuredHeight();
        if (width <= 0 || height <= 0) {
            return;
        }

        final float p = Math.max(0f, Math.min(1f, progress));
        final int base = Theme.getColor(Theme.key_windowBackgroundWhite);
        final int text = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText);

        paint.setColor(base);
        paint.setAlpha(255);
        canvas.drawRect(0, 0, width, height, paint);

        final float side = dp(SIDE_DP);
        final float wideWidth = width - side * 2;

        namePaint.setColor(text);
        namePaint.setTextSize(dp(15));
        namePaint.setFakeBoldText(true);
        statusPaint.setColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
        statusPaint.setTextSize(dp(11.5f));
        hintPaint.setColor(Theme.getColor(Theme.key_chat_messagePanelHint));
        hintPaint.setTextSize(dp(13));

        final String name = "Александр";
        final String status = "в сети";

        /* --- шапка: пилюля с ником и статусом, аватар --- */

        final float headerTop = dp(HEADER_TOP_DP);
        final float headerHeight = dp(HEADER_HEIGHT_DP);
        final float headerBottom = headerTop + headerHeight;
        final float avatarSize = dp(AVATAR_SIZE_DP);

        final float pillWidth = wideWidth;
        final float pillLeft = side;
        final float pillRight = pillLeft + pillWidth;
        final float pillRadius = headerHeight / 2f;

        rect.set(pillLeft, headerTop, pillRight, headerBottom);
        paint.setColor(ColorUtils.blendARGB(base, text, 0.06f));
        canvas.drawRoundRect(rect, pillRadius, pillRadius, paint);
        drawStroke(canvas, rect, pillRadius, 0.7f);

        // шапка остаётся классической: аватар слева внутри пилюли, ник сразу за ним
        final float avatarLeft = pillLeft + dp(6);
        final float avatarTop = headerTop + (headerHeight - avatarSize) / 2f;
        avatarDrawable.setBounds((int) avatarLeft, (int) avatarTop,
                (int) (avatarLeft + avatarSize), (int) (avatarTop + avatarSize));
        avatarDrawable.setRoundRadius((int) (avatarSize / 2f));
        avatarDrawable.draw(canvas);

        final float nameLeft = avatarLeft + avatarSize + dp(8);
        final float headerCenterY = headerTop + headerHeight / 2f;
        canvas.drawText(name, nameLeft, headerCenterY - dp(1), namePaint);
        canvas.drawText(status, nameLeft, headerCenterY + dp(13), statusPaint);

        /* --- сообщения --- */

        final float bubblesTop = headerBottom + dp(10);
        linePaint.setColor(Theme.multAlpha(text, 0.22f));

        rect.set(side, bubblesTop, side + wideWidth * 0.62f, bubblesTop + dp(38));
        paint.setColor(Theme.getColor(Theme.key_chat_inBubble));
        canvas.drawRoundRect(rect, dp(16), dp(16), paint);
        drawBubbleLines(canvas, rect, 2, linePaint);

        final float outTop = bubblesTop + dp(48);
        final float outLeft = side + wideWidth * 0.54f;
        rect.set(outLeft, outTop, width - side, outTop + dp(34));
        paint.setColor(Theme.getColor(Theme.key_chat_outBubble));
        canvas.drawRoundRect(rect, dp(16), dp(16), paint);
        drawBubbleLines(canvas, rect, 2, linePaint);

        /* --- пилюля ввода и микрофон --- */

        final float inputHeight = dp(INPUT_HEIGHT_DP);
        final float inputBottom = height - dp(14);
        final float inputTop = inputBottom - inputHeight;
        // NKgram: радиус пилюли ввода берём из настроек, но не больше половины высоты
        final float inputRadius = Math.min(inputHeight / 2f, dp(SharedConfig.nkgramPillRadiusDp()));

        final float micSize = dp(MIC_SIZE_DP);
        final float micRight = width - side;
        final float micLeft = micRight - micSize;
        final float compactPillRight = micLeft - dp(MIC_GAP_DP);
        final float widePillRight = width - side;
        final float inputPillRight = widePillRight + (compactPillRight - widePillRight) * p;

        rect.set(side, inputTop, inputPillRight, inputBottom);
        paint.setColor(ColorUtils.blendARGB(base, text, 0.06f));
        canvas.drawRoundRect(rect, inputRadius, inputRadius, paint);
        drawStroke(canvas, rect, inputRadius, 0.7f);

        canvas.drawText("Сообщение", side + dp(14), inputTop + inputHeight / 2f + dp(4.5f), hintPaint);

        final float micCenterX = (micLeft + micRight) / 2f;
        final float micCenterY = inputTop + inputHeight / 2f;

        if (p > 0f) {
            paint.setColor(ColorUtils.blendARGB(base, text, 0.06f));
            paint.setAlpha((int) (255 * p));
            canvas.drawCircle(micCenterX, micCenterY, micSize / 2f, paint);
            paint.setAlpha(255);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(dp(1));
            strokePaint.setColor(Theme.getColor(Theme.key_divider));
            strokePaint.setAlpha((int) (255 * 0.7f * p));
            canvas.drawCircle(micCenterX, micCenterY, micSize / 2f, strokePaint);
            strokePaint.setAlpha(255);
        }

        drawMicIcon(canvas, micCenterX, micCenterY, Theme.multAlpha(text, 0.72f));
    }

    private void drawStroke(Canvas canvas, RectF r, float radius, float alphaFactor) {
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(dp(1));
        strokePaint.setColor(Theme.getColor(Theme.key_divider));
        strokePaint.setAlpha((int) (255 * alphaFactor));
        canvas.drawRoundRect(r, radius, radius, strokePaint);
        strokePaint.setAlpha(255);
    }

    /** Аккуратные «строки текста» внутри пузыря: превью не должно рябить буквами. */
    private void drawBubbleLines(Canvas canvas, RectF bubble, int count, Paint linePaint) {
        final float inset = dp(12);
        final float lineHeight = dp(5);
        final float gap = dp(7);
        float top = bubble.centerY() - (count * lineHeight + (count - 1) * gap) / 2f;
        for (int i = 0; i < count; i++) {
            final float right = bubble.right - inset - (i == count - 1 ? dp(24) : 0);
            rect.set(bubble.left + inset, top, right, top + lineHeight);
            canvas.drawRoundRect(rect, lineHeight / 2f, lineHeight / 2f, linePaint);
            top += lineHeight + gap;
        }
    }

    /** Иконка микрофона: капсула, дужка и ножка. */
    private void drawMicIcon(Canvas canvas, float cx, float cy, int color) {
        micPaint.setColor(color);
        micPaint.setStyle(Paint.Style.FILL);

        final float bodyWidth = dp(8);
        rect.set(cx - bodyWidth / 2f, cy - dp(8), cx + bodyWidth / 2f, cy + dp(2.5f));
        canvas.drawRoundRect(rect, bodyWidth / 2f, bodyWidth / 2f, micPaint);

        micPaint.setStyle(Paint.Style.STROKE);
        micPaint.setStrokeWidth(dp(1.6f));
        rect.set(cx - dp(6), cy - dp(5), cx + dp(6), cy + dp(5));
        canvas.drawArc(rect, 0, 180, false, micPaint);
        micPaint.setStyle(Paint.Style.FILL);

        rect.set(cx - dp(0.8f), cy + dp(4.4f), cx + dp(0.8f), cy + dp(8));
        canvas.drawRect(rect, micPaint);
    }

    private static float dp(float value) {
        return AndroidUtilities.dp(value);
    }
}
