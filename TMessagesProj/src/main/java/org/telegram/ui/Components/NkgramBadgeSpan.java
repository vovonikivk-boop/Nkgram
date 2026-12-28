/*
 * NKgram: значок рядом с ником как inline-картинка в тексте.
 *
 * ReplacementSpan сам «занимает» место в строке, поэтому Layout считает ширину
 * значка и обрезает длинные имена вместе с ним. Одна и та же реализация
 * работает и в StaticLayout (список чатов, сообщения), и в SimpleTextView
 * (шапка чата, профиль).
 */

package org.telegram.ui.Components;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.style.ReplacementSpan;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NkgramBadges;

public class NkgramBadgeSpan extends ReplacementSpan {

    public final NkgramBadges.Badge badge;
    /** Где значок нарисован в прошлый раз — по этому прямоугольнику ловим тап. */
    public final RectF drawRect = new RectF();

    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint placeholderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public NkgramBadgeSpan(NkgramBadges.Badge badge) {
        this.badge = badge;
        drawRect.setEmpty();
    }

    @Override
    public int getSize(@NonNull Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
        return NkgramBadges.badgeWidth(paint);
    }

    @Override
    public void draw(@NonNull Canvas canvas, CharSequence text, int start, int end,
                     float x, int top, int y, int bottom, @NonNull Paint textPaint) {
        final int size = NkgramBadges.badgeSize(textPaint);
        final float left = x + AndroidUtilities.dp(NkgramBadges.BADGE_GAP_DP);
        final float centerY = (top + bottom) / 2f;
        drawRect.set(left, centerY - size / 2f, left + size, centerY + size / 2f);

        final int alpha = textPaint.getAlpha();
        final Bitmap bitmap = NkgramBadges.icon(badge);
        if (bitmap != null) {
            bitmapPaint.setAlpha(alpha);
            canvas.drawBitmap(bitmap, null, drawRect, bitmapPaint);
        } else {
            // Картинку ещё качают: рисуем мягкую заглушку, чтобы имя не «прыгало».
            placeholderPaint.setColor(textPaint.getColor());
            placeholderPaint.setAlpha(Math.min(alpha, 60));
            canvas.drawCircle(drawRect.centerX(), drawRect.centerY(), size / 2.25f, placeholderPaint);
        }
    }

    /** Попадает ли точка (в координатах текста) в нарисованный значок. */
    public boolean contains(float dx, float dy) {
        return !drawRect.isEmpty() && drawRect.contains(dx, dy);
    }
}
