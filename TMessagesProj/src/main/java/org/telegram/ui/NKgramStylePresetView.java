package org.telegram.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;
import org.telegram.ui.ActionBar.Theme;

/**
 * NKgram: выбор оформления одним тапом.
 * <p>
 * Пресетов два — «Классика» (как приложение выглядит обычно) и «Material 3»
 * (единый M3-вид: перекрашивается весь интерфейс, а не отдельные экраны).
 * Выбранный чип заливается акцентом палитры, остальные остаются нейтральными;
 * переключение анимируется, иконка чипа показывает характер стиля.
 */
public class NKgramStylePresetView extends View {

    public interface Listener {
        void onPresetSelected(int preset);
    }

    private static final int[] PRESETS = {
            SharedConfig.NKGRAM_PRESET_CLASSIC,
            SharedConfig.NKGRAM_PRESET_MATERIAL3,
            SharedConfig.NKGRAM_PRESET_FLUENT
    };

    private static final String[] TITLES = {
            "Классика", "Material 3", "Fluent"
    };

    private static final long ANIM_DURATION = 240;

    private static final float HEIGHT_DP = 76f;
    private static final float SIDE_DP = 10f;
    private static final float GAP_DP = 8f;
    private static final float CHIP_HEIGHT_DP = 56f;
    private static final float CHIP_TOP_DP = 8f;
    private static final float ICON_SIZE_DP = 18f;
    private static final float ICON_INSET_DP = 11f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    /** Текущее (анимируемое) положение выбора: индекс пресета или -1 для «своего» стиля. */
    private float selection;
    private ValueAnimator animator;
    private Listener listener;

    private int pressedIndex = -1;

    public NKgramStylePresetView(Context context) {
        super(context);
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTypeface(AndroidUtilities.bold());
        selection = SharedConfig.nkgram_ui_preset;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    /** Подсветить текущий пресет; -1 — «свой» стиль, ни один чип не выбран. */
    public void setSelection(int preset, boolean animate) {
        final float target = preset;
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        if (!animate || Math.abs(selection - target) < 0.001f) {
            selection = target;
            invalidate();
            return;
        }
        final ValueAnimator valueAnimator = ValueAnimator.ofFloat(selection, target);
        valueAnimator.setDuration(ANIM_DURATION);
        valueAnimator.setInterpolator(new DecelerateInterpolator(1.6f));
        valueAnimator.addUpdateListener(animation -> {
            selection = (float) animation.getAnimatedValue();
            invalidate();
        });
        valueAnimator.start();
        animator = valueAnimator;
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) {
            animator.cancel();
            animator = null;
            selection = SharedConfig.nkgram_ui_preset;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), AndroidUtilities.dp(HEIGHT_DP));
    }

    /* ============================ Ввод ============================ */

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        final int index = indexAt(event.getX(), event.getY());
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pressedIndex = index;
                invalidate();
                return index >= 0;
            case MotionEvent.ACTION_MOVE:
                if (pressedIndex != index) {
                    pressedIndex = index;
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                final int pressed = pressedIndex;
                pressedIndex = -1;
                invalidate();
                if (pressed >= 0 && pressed == index) {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    setSelection(PRESETS[pressed], true);
                    if (listener != null) {
                        listener.onPresetSelected(PRESETS[pressed]);
                    }
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                pressedIndex = -1;
                invalidate();
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    private int indexAt(float x, float y) {
        final int count = TITLES.length;
        final float chipWidth = chipWidth();
        if (chipWidth <= 0) {
            return -1;
        }
        final float top = AndroidUtilities.dp(CHIP_TOP_DP);
        if (y < top || y > top + AndroidUtilities.dp(CHIP_HEIGHT_DP)) {
            return -1;
        }
        for (int i = 0; i < count; i++) {
            final float left = chipLeft(i);
            if (x >= left && x <= left + chipWidth) {
                return i;
            }
        }
        return -1;
    }

    private float chipWidth() {
        final int count = TITLES.length;
        final float available = getMeasuredWidth() - AndroidUtilities.dp(SIDE_DP) * 2 - AndroidUtilities.dp(GAP_DP) * (count - 1);
        return available / count;
    }

    private float chipLeft(int index) {
        return AndroidUtilities.dp(SIDE_DP) + index * (chipWidth() + AndroidUtilities.dp(GAP_DP));
    }

    /* ============================ Отрисовка ============================ */

    @Override
    protected void onDraw(Canvas canvas) {
        if (getMeasuredWidth() <= 0) {
            return;
        }
        final float chipWidth = chipWidth();
        if (chipWidth <= 0) {
            return;
        }

        final int background = NkgramM3.enabled()
                ? NkgramM3Colors.surfaceContainer()
                : Theme.getColor(Theme.key_windowBackgroundWhite);
        final int textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText);
        // акцент — системный (Material You), если он включён, иначе выбранная палитра
        final int accent = NkgramM3.accentSeed();
        final int restFill = ColorUtils.blendARGB(background, textColor, 0.05f);

        final float top = AndroidUtilities.dp(CHIP_TOP_DP);
        final float height = AndroidUtilities.dp(CHIP_HEIGHT_DP);
        final float radius = height / 2f;
        final float iconSize = AndroidUtilities.dp(ICON_SIZE_DP);

        textPaint.setTextSize(AndroidUtilities.dp(12.5f));
        final float textBaseline = top + height / 2f - (textPaint.ascent() + textPaint.descent()) / 2f;

        for (int i = 0; i < TITLES.length; i++) {
            final float weight = Math.max(0f, Math.min(1f, 1f - Math.abs(selection - i)));
            final float pressed = pressedIndex == i ? 0.5f : 0f;
            final float selected = Math.min(1f, weight + pressed * 0.25f);
            final float left = chipLeft(i);
            final float right = left + chipWidth;

            rect.set(left, top, right, top + height);

            // подложка чипа: нейтральная -> акцент выбранного пресета
            paint.setColor(ColorUtils.blendARGB(restFill, accent, selected));
            canvas.drawRoundRect(rect, radius, radius, paint);

            // тонкая обводка нейтральных чипов, у выбранного её нет
            if (selected < 0.99f) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(AndroidUtilities.dp(1));
                paint.setColor(ColorUtils.setAlphaComponent(
                        Theme.getColor(Theme.key_divider), (int) (255 * (1f - selected))));
                canvas.drawRoundRect(rect, radius, radius, paint);
                paint.setStyle(Paint.Style.FILL);
            }

            final int contentColor = ColorUtils.blendARGB(textColor, 0xFFFFFFFF, selected);
            final float iconCx = left + AndroidUtilities.dp(ICON_INSET_DP) + iconSize / 2f;
            final float iconCy = top + height / 2f;
            drawShape(canvas, PRESETS[i], iconCx, iconCy, contentColor);

            textPaint.setColor(contentColor);
            canvas.drawText(TITLES[i], iconCx + iconSize / 2f + AndroidUtilities.dp(8), textBaseline, textPaint);
        }
    }

    private void drawShape(Canvas canvas, int preset, float cx, float cy, int color) {
        final float size = AndroidUtilities.dp(ICON_SIZE_DP);
        iconPaint.setAntiAlias(true);
        iconPaint.setStyle(Paint.Style.FILL);
        iconPaint.setColor(color);
        iconPaint.setStrokeWidth(AndroidUtilities.dp(1.8f));

        if (preset == SharedConfig.NKGRAM_PRESET_MATERIAL3) {
            // Material-квадрат со скруглением
            rect.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f);
            canvas.drawRoundRect(rect, AndroidUtilities.dp(5), AndroidUtilities.dp(5), iconPaint);
        } else if (preset == SharedConfig.NKGRAM_PRESET_FLUENT) {
            // Fluent: четыре плитки
            final float gap = size * 0.14f;
            final float cell = (size - gap) / 2f;
            final float cr = AndroidUtilities.dp(1.6f);
            for (int gx = 0; gx < 2; gx++) {
                for (int gy = 0; gy < 2; gy++) {
                    final float l = cx - size / 2f + gx * (cell + gap);
                    final float t = cy - size / 2f + gy * (cell + gap);
                    rect.set(l, t, l + cell, t + cell);
                    canvas.drawRoundRect(rect, cr, cr, iconPaint);
                }
            }
        } else {
            // классика — круг
            iconPaint.setStyle(Paint.Style.STROKE);
            canvas.drawCircle(cx, cy, size / 2f, iconPaint);
        }
        iconPaint.setStyle(Paint.Style.FILL);
    }
}
