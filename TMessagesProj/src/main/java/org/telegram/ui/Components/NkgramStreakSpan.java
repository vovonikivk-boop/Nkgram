package org.telegram.ui.Components;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ReplacementSpan;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NkgramStreak;

/**
 * NKgram: strek ("flame") badge drawn inline as a ReplacementSpan.
 * Red when the streak is extended today, yellow when the friend does not use NKgram,
 * gray when NKgram is used but today's streak is not extended yet.
 */
public class NkgramStreakSpan extends ReplacementSpan {

    public static final int COLOR_ACTIVE = 0xFFE53935;
    public static final int COLOR_NOT_NKGRAM = 0xFFF9A825;
    public static final int COLOR_IDLE = 0xFF9E9E9E;

    public final NkgramStreak.Status status;
    private final Paint flamePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint numberPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path flamePath = new Path();

    public NkgramStreakSpan(NkgramStreak.Status status) {
        this.status = status;
    }

    private static float numberTextSize(Paint paint) {
        return Math.max(AndroidUtilities.dp(9), paint.getTextSize() * 0.9f);
    }

    public static int width(Paint paint, NkgramStreak.Status status) {
        if (status == null) {
            return 0;
        }
        float size = paint.getTextSize() * 1.12f;
        float gap = AndroidUtilities.dp(3);
        String num = String.valueOf(status.count);
        float numWidth;
        synchronized (MEASURE_LOCK) {
            MEASURE_PAINT.set(paint);
            MEASURE_PAINT.setTextSize(numberTextSize(paint));
            MEASURE_PAINT.setFakeBoldText(true);
            numWidth = MEASURE_PAINT.measureText(num);
        }
        return (int) Math.ceil(size + gap + numWidth + AndroidUtilities.dp(4));
    }

    private static final Object MEASURE_LOCK = new Object();
    private static final Paint MEASURE_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);

    @Override
    public int getSize(@NonNull Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
        return width(paint, status);
    }

    @Override
    public void draw(@NonNull Canvas canvas, CharSequence text, int start, int end,
                     float x, int top, int y, int bottom, @NonNull Paint paint) {
        final float size = paint.getTextSize() * 1.12f;
        final float gap = AndroidUtilities.dp(3);
        final float left = x + AndroidUtilities.dp(4);
        final float cy = (top + bottom) / 2f;
        final int color = !status.nkgram ? COLOR_NOT_NKGRAM : (status.extendedToday ? COLOR_ACTIVE : COLOR_IDLE);

        flamePaint.setColor(color);
        flamePaint.setAlpha(paint.getAlpha());
        buildFlame(left, cy, size);
        canvas.drawPath(flamePath, flamePaint);

        numberPaint.set(paint);
        numberPaint.setColor(color);
        numberPaint.setAlpha(paint.getAlpha());
        numberPaint.setTextSize(numberTextSize(paint));
        numberPaint.setFakeBoldText(true);
        Paint.FontMetrics fm = numberPaint.getFontMetrics();
        final float baseline = cy - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(String.valueOf(status.count), left + size + gap, baseline, numberPaint);
    }

    private void buildFlame(float left, float cy, float size) {
        final float cx = left + size / 2f;
        final float top = cy - size / 2f;
        final float bottom = cy + size / 2f;
        final float h = size;
        flamePath.reset();
        flamePath.moveTo(cx, bottom);
        flamePath.cubicTo(cx - h * 0.52f, bottom, cx - h * 0.55f, cy - h * 0.05f, cx - h * 0.10f, top);
        flamePath.cubicTo(cx - h * 0.02f, cy - h * 0.30f, cx + h * 0.10f, cy - h * 0.28f, cx + h * 0.10f, cy - h * 0.02f);
        flamePath.cubicTo(cx + h * 0.18f, cy - h * 0.20f, cx + h * 0.36f, cy - h * 0.18f, cx + h * 0.34f, cy + h * 0.02f);
        flamePath.cubicTo(cx + h * 0.52f, cy + h * 0.20f, cx + h * 0.46f, bottom, cx, bottom);
        flamePath.close();
    }

    public static CharSequence decorate(CharSequence name, NkgramStreak.Status status) {
        if (status == null) {
            return name;
        }
        SpannableStringBuilder sb = new SpannableStringBuilder(name == null ? "" : name);
        sb.append(" ");
        sb.setSpan(new NkgramStreakSpan(status), sb.length() - 1, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sb;
    }
}
