package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.LauncherIconController;

/**
 * NKgram: превью иконки приложения со слайдером «обычная ↔ новая».
 * <p>
 * В центре — большой скруглённый квадрат с текущей иконкой: он плавно
 * перетекает от левой иконки к правой, пока тянешь ползунок. По краям — две
 * миниатюры с подписями («Обычная» и «Новая»), активная обведена акцентом.
 * <p>
 * Ползунок двухпозиционный: тянется свободно, а на отпускании доводится до
 * ближайшего края. Иконки рисуются теми же слоями, что и адаптивная иконка
 * лаунчера (фон + прозрачный верх), поэтому превью совпадает с тем, что
 * окажется на рабочем столе.
 */
public class NkgramAppIconPreview extends View {

    /** Выбор иконки: приложение должно применить его к лаунчеру. */
    public interface Listener {
        void onIconPicked(LauncherIconController.LauncherIcon icon);
    }

    private static final int BIG_ICON_DP = 86;
    private static final int MINI_ICON_DP = 44;
    private static final int SIDE_MARGIN_DP = 26;
    private static final int TRACK_HEIGHT_DP = 6;
    private static final int THUMB_WIDTH_DP = 4;
    private static final int THUMB_HEIGHT_DP = 20;
    private static final int HEIGHT_DP = 204;

    /** Скругление как у скруглённого квадрата лаунчера, а не просто «чуть сглаженный». */
    private static final float BIG_RADIUS_RATIO = 0.235f;
    private static final float MINI_RADIUS_RATIO = 0.27f;

    private final LauncherIconController.LauncherIcon leftIcon;
    private final LauncherIconController.LauncherIcon rightIcon;
    private final Drawable[] leftLayers = new Drawable[2];
    private final Drawable[] rightLayers = new Drawable[2];

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint captionPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final RectF thumbRect = new RectF();
    private final Path clipPath = new Path();

    /** 0 — обычная иконка, 1 — новая. Сглаживается, поэтому квадрат «перетекает». */
    private final AnimatedFloat shown = new AnimatedFloat(this, 0, 260, CubicBezierInterpolator.EASE_OUT_QUINT);

    private int selection;
    private boolean dragging;
    @Nullable
    private Listener listener;

    public NkgramAppIconPreview(Context context,
                               LauncherIconController.LauncherIcon left,
                               LauncherIconController.LauncherIcon right) {
        super(context);
        leftIcon = left;
        rightIcon = right;
        leftLayers[0] = load(left.background);
        leftLayers[1] = load(left.foreground);
        rightLayers[0] = load(right.background);
        rightLayers[1] = load(right.foreground);

        setWillNotDraw(false);
        setClickable(true);
        setContentDescription("Иконка приложения: обычная или новая");
        ringPaint.setStyle(Paint.Style.STROKE);
        captionPaint.setTextAlign(Paint.Align.CENTER);
        captionPaint.setTextSize(AndroidUtilities.dp(12));
    }

    @Nullable
    private Drawable load(int res) {
        try {
            final Drawable drawable = ContextCompat.getDrawable(getContext(), res);
            return drawable == null ? null : drawable.mutate();
        } catch (Throwable ignore) {
            return null;
        }
    }

    public void setListener(@Nullable Listener listener) {
        this.listener = listener;
    }

    /** Текущий выбор: 0 — обычная, 1 — новая. */
    public int getSelection() {
        return selection;
    }

    /** Ставит выбор без уведомления слушателя: так превью открывается в актуальном состоянии. */
    public void setSelection(int index, boolean animated) {
        selection = index == 1 ? 1 : 0;
        // второй аргумент AnimatedFloat — «пропустить анимацию», поэтому инвертируем
        shown.set(selection, !animated);
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        final int mode = MeasureSpec.getMode(heightMeasureSpec);
        final int height = mode == MeasureSpec.EXACTLY
                ? MeasureSpec.getSize(heightMeasureSpec)
                : AndroidUtilities.dp(HEIGHT_DP);
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final float width = getWidth();
        if (width <= 0) {
            return;
        }
        // читаем сглаженное значение, а не переставляем цель: иначе во время
        // перетаскивания onDraw тянул бы ползунок обратно к прошлому выбору
        final float progress = shown.getValue();

        final float bigSize = AndroidUtilities.dp(BIG_ICON_DP);
        final float bigCy = AndroidUtilities.dp(10) + bigSize / 2f;

        final float miniSize = AndroidUtilities.dp(MINI_ICON_DP);
        final float miniCy = AndroidUtilities.dp(10) + bigSize + AndroidUtilities.dp(24) + miniSize / 2f;
        final float leftCx = AndroidUtilities.dp(SIDE_MARGIN_DP) + miniSize / 2f;
        final float rightCx = width - AndroidUtilities.dp(SIDE_MARGIN_DP) - miniSize / 2f;

        // большой квадрат посередине: перетекание из старой иконки в новую
        drawIcon(canvas, leftLayers, width / 2f, bigCy, bigSize, BIG_RADIUS_RATIO, 1f - progress);
        drawIcon(canvas, rightLayers, width / 2f, bigCy, bigSize, BIG_RADIUS_RATIO, progress);
        drawIconOutline(canvas, width / 2f, bigCy, bigSize);

        // миниатюры по краям: активная обведена акцентом
        drawIcon(canvas, leftLayers, leftCx, miniCy, miniSize, MINI_RADIUS_RATIO, 1f);
        drawIcon(canvas, rightLayers, rightCx, miniCy, miniSize, MINI_RADIUS_RATIO, 1f);
        drawMiniRing(canvas, leftCx, miniCy, miniSize, 1f - progress);
        drawMiniRing(canvas, rightCx, miniCy, miniSize, progress);

        // ползунок между миниатюрами
        final float trackLeft = leftCx + miniSize / 2f + AndroidUtilities.dp(16);
        final float trackRight = rightCx - miniSize / 2f - AndroidUtilities.dp(16);
        drawSlider(canvas, trackLeft, trackRight, miniCy, progress);

        // подписи под миниатюрами
        final int accent = accentColor();
        captionPaint.setColor(blendColor(hintColor(), accent, 1f - progress));
        captionPaint.setFakeBoldText(progress < 0.5f);
        canvas.drawText("Обычная", leftCx,
                miniCy + miniSize / 2f + AndroidUtilities.dp(18), captionPaint);
        captionPaint.setColor(blendColor(hintColor(), accent, progress));
        captionPaint.setFakeBoldText(progress >= 0.5f);
        canvas.drawText("Новая", rightCx,
                miniCy + miniSize / 2f + AndroidUtilities.dp(18), captionPaint);
        captionPaint.setFakeBoldText(false);
    }

    /** Рисует один слой иконки (фон + верх) в скруглённом квадрате. */
    private void drawIcon(Canvas canvas, Drawable[] layers, float cx, float cy,
                          float size, float radiusRatio, float alpha) {
        if (alpha <= 0.001f) {
            return;
        }
        rect.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f);
        clipPath.rewind();
        clipPath.addRoundRect(rect, size * radiusRatio, size * radiusRatio, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clipPath);
        final int left = Math.round(rect.left);
        final int top = Math.round(rect.top);
        final int right = Math.round(rect.right);
        final int bottom = Math.round(rect.bottom);
        for (Drawable layer : layers) {
            if (layer == null) {
                continue;
            }
            layer.setBounds(left, top, right, bottom);
            layer.setAlpha(Math.round(255 * Math.min(1f, alpha)));
            layer.draw(canvas);
            layer.setAlpha(255);
        }
        canvas.restore();
    }

    /** Тонкий контур: без него светлая иконка сливается со светлой карточкой. */
    private void drawIconOutline(Canvas canvas, float cx, float cy, float size) {
        rect.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f);
        ringPaint.setStrokeWidth(AndroidUtilities.dp(1));
        ringPaint.setColor(0x1A000000);
        final float radius = size * BIG_RADIUS_RATIO;
        canvas.drawRoundRect(rect, radius, radius, ringPaint);
    }

    private void drawMiniRing(Canvas canvas, float cx, float cy, float size, float factor) {
        if (factor <= 0.01f) {
            return;
        }
        final float grow = AndroidUtilities.dp(3);
        rect.set(cx - size / 2f - grow, cy - size / 2f - grow,
                cx + size / 2f + grow, cy + size / 2f + grow);
        ringPaint.setStrokeWidth(AndroidUtilities.dp(2));
        ringPaint.setColor(accentColor());
        ringPaint.setAlpha(Math.round(255 * Math.min(1f, factor)));
        final float radius = size * MINI_RADIUS_RATIO + grow;
        canvas.drawRoundRect(rect, radius, radius, ringPaint);
        ringPaint.setAlpha(255);
    }

    private void drawSlider(Canvas canvas, float from, float to, float cy, float progress) {
        final float halfTrack = AndroidUtilities.dp(TRACK_HEIGHT_DP) / 2f;
        final float p = Math.min(1f, Math.max(0f, progress));
        final float thumbX = from + (to - from) * p;

        paint.setColor(trackColor());
        rect.set(from, cy - halfTrack, to, cy + halfTrack);
        canvas.drawRoundRect(rect, halfTrack, halfTrack, paint);

        // заполненная часть — от обычной иконки до ползунка
        if (thumbX > from + 0.5f) {
            paint.setColor(accentColor());
            rect.set(from, cy - halfTrack, thumbX, cy + halfTrack);
            canvas.drawRoundRect(rect, halfTrack, halfTrack, paint);
        }

        // сам ползунок — вертикальная пилюля, как у M3-слайдера
        final float thumbHalfWidth = AndroidUtilities.dp(THUMB_WIDTH_DP) / 2f;
        final float thumbHalfHeight = AndroidUtilities.dp(THUMB_HEIGHT_DP) / 2f;
        final float scale = dragging ? 1.15f : 1f;
        thumbRect.set(thumbX - thumbHalfWidth * scale, cy - thumbHalfHeight * scale,
                thumbX + thumbHalfWidth * scale, cy + thumbHalfHeight * scale);
        paint.setColor(accentColor());
        canvas.drawRoundRect(thumbRect, thumbHalfWidth * scale, thumbHalfWidth * scale, paint);
    }

    /* ============================ Касания ============================ */

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        final float miniSize = AndroidUtilities.dp(MINI_ICON_DP);
        final float bigSize = AndroidUtilities.dp(BIG_ICON_DP);
        final float rowTop = AndroidUtilities.dp(10) + bigSize + AndroidUtilities.dp(12);
        final float rowBottom = rowTop + miniSize + AndroidUtilities.dp(28);
        final float x = event.getX();
        final float y = event.getY();

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (y < rowTop || y > rowBottom) {
                    return false;
                }
                dragging = true;
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                updateFromTouch(x);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging) {
                    return false;
                }
                updateFromTouch(x);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!dragging) {
                    return false;
                }
                dragging = false;
                commitSelection();
                return true;
            default:
                return false;
        }
    }

    private void updateFromTouch(float x) {
        final float miniSize = AndroidUtilities.dp(MINI_ICON_DP);
        final float leftCx = AndroidUtilities.dp(SIDE_MARGIN_DP) + miniSize / 2f;
        final float rightCx = getWidth() - AndroidUtilities.dp(SIDE_MARGIN_DP) - miniSize / 2f;
        final float from = leftCx + miniSize / 2f + AndroidUtilities.dp(16);
        final float to = rightCx - miniSize / 2f - AndroidUtilities.dp(16);
        final float p = to <= from ? 0f : Math.min(1f, Math.max(0f, (x - from) / (to - from)));
        // во время перетаскивания ползунок идёт ровно за пальцем, без догоняющей анимации
        shown.set(p, true);
        invalidate();
    }

    private void commitSelection() {
        final int target = shown.getValue() >= 0.5f ? 1 : 0;
        shown.set(target);
        if (target != selection) {
            selection = target;
            if (listener != null) {
                listener.onIconPicked(target == 1 ? rightIcon : leftIcon);
            }
        }
        invalidate();
    }

    /* ============================ Цвета ============================ */

    private int accentColor() {
        return NkgramM3.enabled() ? NkgramM3Colors.primary() : Theme.getColor(Theme.key_switchTrackChecked);
    }

    private int trackColor() {
        return NkgramM3.enabled() ? NkgramM3Colors.track() : Theme.getColor(Theme.key_switchTrack);
    }

    private int hintColor() {
        return NkgramM3.enabled()
                ? NkgramM3Colors.onSurfaceVariant()
                : Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2);
    }

    private static int blendColor(int from, int to, float factor) {
        final float t = Math.min(1f, Math.max(0f, factor));
        final int a = Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * t);
        final int r = Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * t);
        final int g = Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * t);
        final int b = Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t);
        return Color.argb(a, r, g, b);
    }
}
