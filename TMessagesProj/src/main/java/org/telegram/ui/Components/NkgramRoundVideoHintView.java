package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.TextPaint;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;

/**
 * NKgram: подсказка над играющим кружком.
 * <p>
 * Рисуется поверх размытого фона: закруглённая плашка и изогнутая стрелка,
 * которая заканчивается у верхнего края кружка. View полноэкранный, поэтому
 * при движении списка геометрия просто обновляется без пересоздания.
 */
public class NkgramRoundVideoHintView extends View {

    private final Paint bubblePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrowPath = new Path();
    private final RectF bubbleRect = new RectF();

    private final String line1 = "Чтобы смотреть без рамки,";
    private final String line2 = "зажмите кружок во время проигрывания";

    private float centerX;
    private float centerY;
    private float radius;

    public NkgramRoundVideoHintView(Context context) {
        super(context);
        setWillNotDraw(false);
        setClickable(false);
        setFocusable(false);
        bubblePaint.setColor(0xD91B1B1B);
        arrowPaint.setColor(Color.WHITE);
        arrowPaint.setStyle(Paint.Style.STROKE);
        arrowPaint.setStrokeWidth(AndroidUtilities.dp(2));
        arrowPaint.setStrokeCap(Paint.Cap.ROUND);
        arrowPaint.setStrokeJoin(Paint.Join.ROUND);
        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(AndroidUtilities.dp(13));
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setGeometry(float centerX, float centerY, float radius) {
        if (this.centerX == centerX && this.centerY == centerY && this.radius == radius) {
            return;
        }
        this.centerX = centerX;
        this.centerY = centerY;
        this.radius = radius;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (radius <= 0 || getWidth() <= 0 || getHeight() <= 0) {
            return;
        }
        final float pad = AndroidUtilities.dp(14);
        final float textW = Math.max(textPaint.measureText(line1), textPaint.measureText(line2));
        final float bubbleW = Math.min(getWidth() - AndroidUtilities.dp(16), textW + pad * 2);
        final float bubbleH = AndroidUtilities.dp(52);
        float left = centerX - bubbleW / 2f;
        left = Math.max(AndroidUtilities.dp(8), Math.min(getWidth() - bubbleW - AndroidUtilities.dp(8), left));
        float bottom = centerY - radius - AndroidUtilities.dp(34);
        float top = bottom - bubbleH;
        if (top < AndroidUtilities.dp(10)) {
            top = AndroidUtilities.dp(10);
            bottom = top + bubbleH;
        }
        bubbleRect.set(left, top, left + bubbleW, bottom);

        // изогнутая стрелка: от плашки вниз, с мягким заворотом к кружку
        final float endY = centerY - radius - AndroidUtilities.dp(6);
        arrowPath.reset();
        arrowPath.moveTo(bubbleRect.centerX(), bottom);
        arrowPath.cubicTo(
                bubbleRect.centerX() + AndroidUtilities.dp(24), bottom + AndroidUtilities.dp(18),
                centerX - AndroidUtilities.dp(22), endY - AndroidUtilities.dp(16),
                centerX, endY);
        canvas.drawPath(arrowPath, arrowPaint);

        // наконечник
        final float head = AndroidUtilities.dp(6);
        arrowPath.reset();
        arrowPath.moveTo(centerX - head, endY - head);
        arrowPath.lineTo(centerX, endY);
        arrowPath.lineTo(centerX + head, endY - head);
        canvas.drawPath(arrowPath, arrowPaint);

        canvas.drawRoundRect(bubbleRect, AndroidUtilities.dp(16), AndroidUtilities.dp(16), bubblePaint);
        final float baseline = bubbleRect.centerY() - (textPaint.ascent() + textPaint.descent()) / 2f;
        canvas.drawText(line1, bubbleRect.centerX(), baseline - AndroidUtilities.dp(8), textPaint);
        canvas.drawText(line2, bubbleRect.centerX(), baseline + AndroidUtilities.dp(8), textPaint);
    }
}
