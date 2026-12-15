package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;

import java.util.Random;

/**
 * NKgram Wrapped: анимированная утка с конфетти.
 * <p>
 * Рисуется сама, без анимированных эмодзи-документов и сети: тело, голова, клюв,
 * крыло и падающие цветные квадратики. Используется и в карточке в списке чатов,
 * и в окне-приглашении, и на финальном слайде.
 */
public class NkgramWrappedDuckView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint confettiPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path beakPath = new Path();
    private final RectF rect = new RectF();
    private final Random random = new Random(0x445543);
    private final float[] confX = new float[12];
    private final float[] confY = new float[12];
    private final float[] confSpeed = new float[12];
    private final float[] confSize = new float[12];
    private final int[] confColor = new int[12];
    private long startNs;

    public NkgramWrappedDuckView(Context context) {
        super(context);
        setLayerType(LAYER_TYPE_HARDWARE, null);
        final int[] colors = new int[]{0xFFFFC93C, 0xFFFF7BA8, 0xFF7BA8FF, 0xFF9BE86B, 0xFFC79BFF};
        for (int i = 0; i < confX.length; i++) {
            confX[i] = random.nextFloat();
            confY[i] = random.nextFloat();
            confSpeed[i] = 0.25f + random.nextFloat() * 0.5f;
            confSize[i] = AndroidUtilities.dp(1.5f) + random.nextFloat() * AndroidUtilities.dp(2.5f);
            confColor[i] = colors[i % colors.length];
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int w = getWidth();
        final int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        if (startNs == 0L) {
            startNs = System.nanoTime();
        }
        final float t = (System.nanoTime() - startNs) / 1_000_000_000f;

        // Конфетти: медленно падают и мигают.
        for (int i = 0; i < confX.length; i++) {
            final float y = (confY[i] + t * confSpeed[i]) % 1f;
            confettiPaint.setColor(confColor[i]);
            confettiPaint.setAlpha((int) (200 * (0.4f + 0.6f * (float) Math.abs(Math.sin(t * 2f + i)))));
            final float px = confX[i] * w;
            final float py = AndroidUtilities.dp(4) + y * (h - AndroidUtilities.dp(8));
            canvas.drawRect(px - confSize[i] * 0.5f, py - confSize[i] * 0.5f,
                    px + confSize[i] * 0.5f, py + confSize[i] * 0.5f, confettiPaint);
        }

        final float bob = (float) Math.sin(t * 2.6f) * AndroidUtilities.dp(1.4f);
        final float cx = w * 0.5f;
        final float cy = h * 0.58f + bob;

        // Тело утки.
        paint.setColor(0xFFFFD24D);
        rect.set(cx - w * 0.30f, cy - h * 0.20f, cx + w * 0.24f, cy + h * 0.22f);
        canvas.drawOval(rect, paint);

        // Голова.
        paint.setColor(0xFFFFDC66);
        canvas.drawCircle(cx + w * 0.13f, cy - h * 0.20f, w * 0.17f, paint);

        // Клюв.
        beakPath.reset();
        beakPath.moveTo(cx + w * 0.28f, cy - h * 0.22f);
        beakPath.lineTo(cx + w * 0.43f, cy - h * 0.16f);
        beakPath.lineTo(cx + w * 0.28f, cy - h * 0.10f);
        beakPath.close();
        paint.setColor(0xFFFF9F1A);
        canvas.drawPath(beakPath, paint);

        // Крылышко.
        paint.setColor(0xFFFFC93C);
        rect.set(cx - w * 0.20f, cy - h * 0.06f, cx + w * 0.02f, cy + h * 0.14f);
        canvas.drawOval(rect, paint);

        // Глаз.
        paint.setColor(0xFF241A0A);
        canvas.drawCircle(cx + w * 0.18f, cy - h * 0.24f, w * 0.032f, paint);

        postInvalidateOnAnimation();
    }
}
