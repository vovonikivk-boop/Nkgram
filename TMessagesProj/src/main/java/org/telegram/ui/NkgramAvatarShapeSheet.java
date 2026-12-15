package org.telegram.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.NkgramAvatarShape;

/**
 * NKgram: выбор формы аватаров с живыми превью.
 * <p>
 * Сверху — большой аватар в текущей форме. При выборе строки он плавно
 * перетекает в новую форму: контуры обеих форм раскладываются на одинаковое
 * число точек и смешиваются, поэтому переход идёт без скачка.
 * <p>
 * Каждая строка списка показывает свой вариант маленьким аватаром — видно,
 * как выглядит форма до применения.
 */
public class NkgramAvatarShapeSheet extends BottomSheet {

    public interface OnShapeSelected {
        void onShapeSelected(int shape);
    }

    private static final int MORPH_MS = 320;

    public static void show(Context context, Theme.ResourcesProvider resourcesProvider,
                            int selected, OnShapeSelected listener, Runnable onSpinToggled) {
        if (context == null) {
            return;
        }
        new NkgramAvatarShapeSheet(context, resourcesProvider, selected, listener, onSpinToggled, false).show();
    }

    /**
     * NKgram: тот же лист, но для формы кружков (видеосообщений).
     * Строки вращения у кружков нет — форма у них всегда стоит на месте.
     */
    public static void showRoundVideo(Context context, Theme.ResourcesProvider resourcesProvider,
                                      int selected, OnShapeSelected listener) {
        if (context == null) {
            return;
        }
        new NkgramAvatarShapeSheet(context, resourcesProvider, selected, listener, null, true).show();
    }

    private final ShapeAvatarView hero;
    private final TextView[] checks = new TextView[NkgramAvatarShape.NAMES.length];
    private final View[] rows = new View[NkgramAvatarShape.NAMES.length];
    private final boolean roundVideo;
    private int selected;

    private NkgramAvatarShapeSheet(Context context, Theme.ResourcesProvider resourcesProvider,
                                   int selected, OnShapeSelected listener, Runnable onSpinToggled,
                                   boolean roundVideo) {
        super(context, false, resourcesProvider);
        this.selected = selected;
        this.roundVideo = roundVideo;

        final LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundColor(NkgramM3Colors.surface());
        content.setPadding(dp(20), dp(10), dp(20), dp(18));

        final TextView title = new TextView(context);
        title.setText(roundVideo ? "Форма кружков" : "Форма аватаров");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        title.setTypeface(AndroidUtilities.bold());
        title.setTextColor(NkgramM3Colors.onSurface());
        content.addView(title, matchWrap(0, 0, 0, 0));

        final TextView subtitle = new TextView(context);
        subtitle.setText(roundVideo
                ? "Кружки рисуются в форме; во время просмотра форму можно снять долгим нажатием"
                : "Один контур для фото, инициалов и кольца историй");
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        subtitle.setTextColor(NkgramM3Colors.onSurfaceVariantSoft());
        content.addView(subtitle, matchWrap(0, 3, 0, 0));

        // большой аватар: он и показывает анимацию перехода
        hero = new ShapeAvatarView(context, roundVideo);
        hero.setShape(selected);
        if (!roundVideo) {
            // вращение формы: тикер перерисовывает только этот View, остальное не трогаем
            NkgramAvatarShape.registerSpinView(hero);
        }
        final LinearLayout.LayoutParams heroParams = new LinearLayout.LayoutParams(dp(104), dp(104));
        heroParams.gravity = Gravity.CENTER_HORIZONTAL;
        heroParams.topMargin = dp(16);
        content.addView(hero, heroParams);

        final LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < NkgramAvatarShape.NAMES.length; i++) {
            final int shape = i;
            final LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(8), dp(12), dp(8));
            row.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                    dp(16), NkgramM3Colors.surfaceLow(), NkgramM3.alpha(NkgramM3Colors.onSurface(), 0.06f)));

            final ShapeAvatarView preview = new ShapeAvatarView(context, roundVideo);
            preview.setShape(shape);
            row.addView(preview, new LinearLayout.LayoutParams(dp(36), dp(36)));

            final TextView name = new TextView(context);
            name.setText(NkgramAvatarShape.NAMES[shape]);
            name.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            name.setTextColor(NkgramM3Colors.onSurface());
            final LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            nameParams.leftMargin = dp(12);
            row.addView(name, nameParams);

            final TextView check = new TextView(context);
            check.setText("✓");
            check.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
            check.setTypeface(AndroidUtilities.bold());
            check.setTextColor(NkgramM3Colors.primary());
            check.setVisibility(shape == selected ? View.VISIBLE : View.INVISIBLE);
            row.addView(check, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            row.setOnClickListener(v -> {
                applySelection(shape);
                if (listener != null) {
                    listener.onShapeSelected(shape);
                }
            });

            final LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) {
                rowParams.topMargin = dp(6);
            }
            list.addView(row, rowParams);
            rows[shape] = row;
            checks[shape] = check;
        }
        content.addView(list, matchWrap(0, 16, 0, 0));

        // вращение контура: картинка внутри стоит, крутится только форма
        final LinearLayout spinRow = new LinearLayout(context);
        spinRow.setOrientation(LinearLayout.HORIZONTAL);
        spinRow.setGravity(Gravity.CENTER_VERTICAL);
        spinRow.setPadding(dp(12), dp(10), dp(12), dp(10));
        spinRow.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                dp(16), NkgramM3Colors.surfaceLow(), NkgramM3.alpha(NkgramM3Colors.onSurface(), 0.06f)));

        final TextView spinName = new TextView(context);
        spinName.setText("Вращение формы");
        spinName.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        spinName.setTextColor(NkgramM3Colors.onSurface());
        spinRow.addView(spinName, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView spinCheck = new TextView(context);
        spinCheck.setText("✓");
        spinCheck.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        spinCheck.setTypeface(AndroidUtilities.bold());
        spinCheck.setTextColor(NkgramM3Colors.primary());
        spinCheck.setVisibility(SharedConfig.nkgram_avatar_shape_spin ? View.VISIBLE : View.INVISIBLE);
        spinRow.addView(spinCheck, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        spinRow.setOnClickListener(v -> {
            SharedConfig.nkgram_avatar_shape_spin = !SharedConfig.nkgram_avatar_shape_spin;
            MessagesController.getGlobalMainSettings().edit()
                    .putBoolean("nkgram_avatar_shape_spin", SharedConfig.nkgram_avatar_shape_spin).apply();
            spinCheck.setVisibility(SharedConfig.nkgram_avatar_shape_spin ? View.VISIBLE : View.INVISIBLE);
            NkgramAvatarShape.notifySpinChanged();
            hero.invalidate();
            if (onSpinToggled != null) {
                onSpinToggled.run();
            }
        });
        if (!roundVideo) {
            content.addView(spinRow, matchWrap(0, 10, 0, 0));
        }

        final TextView button = new TextView(context);
        button.setText("Понятно");
        button.setGravity(Gravity.CENTER);
        button.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        button.setTypeface(AndroidUtilities.bold());
        button.setTextColor(NkgramM3Colors.onPrimary());
        button.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                dp(23), NkgramM3Colors.primary(), NkgramM3.alpha(NkgramM3Colors.primary(), 0.82f)));
        button.setOnClickListener(v -> dismiss());
        final LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        buttonParams.topMargin = dp(16);
        content.addView(button, buttonParams);

        setCustomView(content);
    }

    private void applySelection(int shape) {
        if (selected == shape) {
            hero.morphTo(shape);
            return;
        }
        selected = shape;
        for (int i = 0; i < checks.length; i++) {
            if (checks[i] != null) {
                checks[i].setVisibility(i == shape ? View.VISIBLE : View.INVISIBLE);
            }
        }
        hero.morphTo(shape);
    }

    /**
     * Аватар-превью: заливка по контуру формы и буква внутри.
     * Умеет плавно перетекать из одной формы в другую.
     */
    private static final class ShapeAvatarView extends View {

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint letter = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final Path glyph = new Path();
        private final RectF rect = new RectF();
        /** NKgram: в режиме кружков внутри формы рисуется треугольник плеера. */
        private final boolean roundVideo;

        private int fromShape = NkgramAvatarShape.SHAPE_CIRCLE;
        private int toShape = NkgramAvatarShape.SHAPE_CIRCLE;
        private float progress = 1f;
        private ValueAnimator animator;

        ShapeAvatarView(Context context, boolean roundVideo) {
            super(context);
            this.roundVideo = roundVideo;
            fill.setColor(roundVideo ? 0xFF30353B : NkgramM3Colors.primary());
            letter.setColor(roundVideo ? 0xFFFFFFFF : NkgramM3Colors.onPrimary());
            letter.setTextAlign(Paint.Align.CENTER);
            letter.setTypeface(AndroidUtilities.bold());
        }

        void setShape(int shape) {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            fromShape = toShape = shape;
            progress = 1f;
            invalidate();
        }

        void morphTo(int shape) {
            if (shape == toShape && progress >= 1f) {
                return;
            }
            fromShape = toShape;
            toShape = shape;
            progress = 0f;
            if (animator != null) {
                animator.cancel();
            }
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(MORPH_MS);
            animator.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int w = getWidth();
            final int h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            final float size = Math.min(w, h);
            rect.set((w - size) / 2f, (h - size) / 2f, (w + size) / 2f, (h + size) / 2f);
            NkgramAvatarShape.buildMorphed(path, rect, fromShape, toShape, progress);
            canvas.drawPath(path, fill);

            letter.setTextSize(size * 0.38f);
            // значок тоже внутри контура: у лепестков и пятиугольника иначе торчит
            boolean clipped = false;
            try {
                canvas.save();
                canvas.clipPath(path);
                clipped = true;
            } catch (Throwable ignore) {
            }
            if (roundVideo) {
                final float s = size * 0.20f;
                glyph.reset();
                glyph.moveTo(rect.centerX() - s * 0.7f, rect.centerY() - s);
                glyph.lineTo(rect.centerX() + s, rect.centerY());
                glyph.lineTo(rect.centerX() - s * 0.7f, rect.centerY() + s);
                glyph.close();
                canvas.drawPath(glyph, letter);
            } else {
                final Paint.FontMetrics fm = letter.getFontMetrics();
                final float baseline = rect.centerY() - (fm.ascent + fm.descent) / 2f;
                canvas.drawText("A", rect.centerX(), baseline, letter);
            }
            if (clipped) {
                canvas.restore();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            super.onDetachedFromWindow();
        }
    }

    private static LinearLayout.LayoutParams matchWrap(int left, int top, int right, int bottom) {
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return lp;
    }

    private static int dp(float value) {
        return AndroidUtilities.dp(value);
    }
}
