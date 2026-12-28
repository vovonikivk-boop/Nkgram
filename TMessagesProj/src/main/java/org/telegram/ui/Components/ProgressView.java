/*
 * This is the source code of Telegram for Android v. 1.3.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package org.telegram.ui.Components;

import android.graphics.Canvas;
import android.graphics.Paint;

import org.telegram.messenger.AndroidUtilities;

public class ProgressView {
    
    private Paint innerPaint;
    private Paint outerPaint;

    public float currentProgress = 0;
    public int width;
    public int height;
    public float progressHeight = AndroidUtilities.dp(2.0f);

    public ProgressView() {
        innerPaint = new Paint();
        outerPaint = new Paint();
    }

    public void setProgressColors(int innerColor, int outerColor) {
        innerPaint.setColor(innerColor);
        outerPaint.setColor(outerColor);
    }

    public void setProgress(float progress) {
        currentProgress = progress;
        if (currentProgress < 0) {
            currentProgress = 0;
        } else if (currentProgress > 1) {
            currentProgress = 1;
        }
    }

    public void draw(Canvas canvas) {
        // NKgram: в Material 3 прогресс — капсула с закруглёнными концами,
        // а не прямоугольная полоска
        if (org.telegram.ui.ActionBar.NkgramM3.enabled()) {
            final float top = height / 2f - progressHeight / 2f;
            final float bottom = height / 2f + progressHeight / 2f;
            final float r = progressHeight / 2f;
            canvas.drawRoundRect(0, top, width, bottom, r, r, innerPaint);
            if (width * currentProgress > 0) {
                canvas.drawRoundRect(0, top, Math.max(progressHeight, width * currentProgress), bottom, r, r, outerPaint);
            }
            return;
        }
        canvas.drawRect(0, height / 2 - progressHeight / 2.0f, width, height / 2 + progressHeight / 2.0f, innerPaint);
        canvas.drawRect(0, height / 2 - progressHeight / 2.0f, width * currentProgress, height / 2 + progressHeight / 2.0f, outerPaint);
    }
}
