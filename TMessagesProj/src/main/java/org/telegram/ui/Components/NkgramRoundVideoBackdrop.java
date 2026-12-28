package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/**
 * NKgram: затемнение под играющим кружком.
 * <p>
 * Само размытие делает не этот view, а {@code RenderEffect} на списке чата:
 * так эффект работает в реальном времени (а не по снимку на пару кадров),
 * не загружает отдельный поток пересчёта и не требует разрешения на
 * дополнительную память. Здесь остаётся только затемнение — оно нужно и вместе
 * с размытием (чтобы подсказка читалась), и вместо него на системах без
 * {@code RenderEffect}.
 */
public class NkgramRoundVideoBackdrop extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public NkgramRoundVideoBackdrop(Context context) {
        super(context);
        setClickable(false);
        setFocusable(false);
        setWillNotDraw(false);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        paint.setColor(0x5C000000);
        canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
    }
}
