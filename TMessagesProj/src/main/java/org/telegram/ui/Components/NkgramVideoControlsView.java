package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;
import org.telegram.ui.ActionBar.Theme;

/**
 * NKgram: панель управления видео в стиле Material 3.
 * <p>
 * Это отдельный слой поверх видео, не ломающий штатный {@code VideoPlayerSeekBar}:
 * <ul>
 *     <li>pill-кнопки «−10», play/pause, «+10» и звук — скруглённые капсулы с иконками
 *     и цветами {@code primaryContainer}/{@code surfaceHigh} из M3-палитры;</li>
 *     <li>фон панели — настоящее размытие кадра под ней: снимок родительского контейнера
 *     уменьшается, размывается нативным stack blur и рисуется по скруглённому контуру
 *     с полупрозрачной тонировкой (glassmorphism);</li>
 *     <li>появление/исчезновение — fade + slide с пружиной на {@code translationY}.</li>
 * </ul>
 * Снимок для blur делается один раз при показе панели (и при смене размера), а не каждый
 * кадр: видео под панелью не обязано пересчитывать blur на 60 fps.
 */
public class NkgramVideoControlsView extends FrameLayout {

    public interface Callback {
        void onPlayPause();

        void onSeekBy(long deltaMs);

        void onMuteToggle();

        boolean isPlaying();

        boolean isMuted();
    }

    private static final long SEEK_STEP_MS = 10_000L;
    private static final float PANEL_RADIUS_DP = 26f;

    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF panelRect = new RectF();
    private final Rect bitmapSrc = new Rect();
    private final Path panelPath = new Path();

    private final ImageView playIcon;
    private final ImageView muteIcon;

    private Bitmap backdrop;
    private boolean capturing;
    private boolean controlsVisible;
    private SpringAnimation slideSpring;
    private boolean stateInitialized;
    private boolean lastPlaying;
    private boolean lastMuted;

    public NkgramVideoControlsView(@NonNull Context context, @NonNull Callback callback) {
        super(context);
        setWillNotDraw(false);
        setClipChildren(false);

        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        addView(row, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        final PillButton rewind = createPill(context, R.drawable.ic_action_previous, "10", false,
                () -> callback.onSeekBy(-SEEK_STEP_MS));
        rewind.setContentDescription("−10 секунд");
        row.addView(rewind, pillParams(0));

        final PillButton play = createPill(context, R.drawable.ic_action_play, null, true,
                callback::onPlayPause);
        play.setContentDescription("Воспроизвести или пауза");
        row.addView(play, pillParams(8));
        playIcon = play.icon;

        final PillButton forward = createPill(context, R.drawable.ic_action_next, "10", false,
                () -> callback.onSeekBy(SEEK_STEP_MS));
        forward.setContentDescription("+10 секунд");
        row.addView(forward, pillParams(8));

        final PillButton mute = createPill(context, R.drawable.outline_profile_unmute_24, null, false,
                callback::onMuteToggle);
        mute.setContentDescription("Звук");
        row.addView(mute, pillParams(8));
        muteIcon = mute.icon;

        setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(6), AndroidUtilities.dp(8), AndroidUtilities.dp(6));
    }

    private LinearLayout.LayoutParams pillParams(int leftMargin) {
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, AndroidUtilities.dp(44));
        params.leftMargin = AndroidUtilities.dp(leftMargin);
        return params;
    }

    private PillButton createPill(Context context, int iconRes, @Nullable String label, boolean primary, Runnable action) {
        final PillButton button = new PillButton(context);
        final int bg = primary ? NkgramM3Colors.primaryContainer() : NkgramM3Colors.surfaceHigh();
        final int fg = primary ? NkgramM3Colors.onPrimaryContainer() : NkgramM3Colors.onSurface();
        button.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                AndroidUtilities.dp(22), bg, ColorUtils.blendARGB(bg, fg, 0.12f)));
        button.setPadding(AndroidUtilities.dp(primary ? 18 : 14), 0,
                AndroidUtilities.dp(primary ? 18 : 14), 0);
        button.setGravity(Gravity.CENTER);
        button.setOrientation(LinearLayout.HORIZONTAL);

        button.icon = new ImageView(context);
        button.icon.setImageResource(iconRes);
        button.icon.setColorFilter(fg);
        button.addView(button.icon, new LinearLayout.LayoutParams(
                AndroidUtilities.dp(primary ? 24 : 20), AndroidUtilities.dp(primary ? 24 : 20)));

        if (label != null) {
            final TextView text = new TextView(context);
            text.setText(label);
            text.setTextSize(13);
            text.setTypeface(AndroidUtilities.bold());
            text.setTextColor(fg);
            text.setIncludeFontPadding(false);
            final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            params.leftMargin = AndroidUtilities.dp(5);
            button.addView(text, params);
        }
        button.setOnClickListener(v -> action.run());
        return button;
    }

    /* ============================ Состояние ============================ */

    public void updateState(boolean playing, boolean muted) {
        if (stateInitialized && lastPlaying == playing && lastMuted == muted) {
            return;
        }
        stateInitialized = true;
        lastPlaying = playing;
        lastMuted = muted;
        if (playIcon != null) {
            playIcon.setImageResource(playing ? R.drawable.ic_action_pause : R.drawable.ic_action_play);
        }
        if (muteIcon != null) {
            muteIcon.setImageResource(muted
                    ? R.drawable.outline_profile_mute_24
                    : R.drawable.outline_profile_unmute_24);
        }
    }

    /** Показать/скрыть панель с fade + slide; при показе снимаем blur-подложку. */
    public void setControlsVisible(boolean visible, boolean animated) {
        if (controlsVisible == visible && (visible ? getVisibility() == VISIBLE : getVisibility() == GONE)) {
            return;
        }
        controlsVisible = visible;
        animate().cancel();
        if (slideSpring != null) {
            slideSpring.cancel();
            slideSpring = null;
        }
        if (visible) {
            setVisibility(VISIBLE);
            post(this::captureBackdrop);
            if (!animated || !NkgramM3.animationsEnabled()) {
                setAlpha(1f);
                setTranslationY(0f);
            } else {
                setAlpha(0f);
                setTranslationY(AndroidUtilities.dp(20));
                slideSpring = new SpringAnimation(this, DynamicAnimation.TRANSLATION_Y, 0f)
                        .setSpring(new SpringForce(0f)
                                .setDampingRatio(0.74f)
                                .setStiffness(430f));
                slideSpring.start();
                animate().alpha(1f).setDuration(190).start();
            }
        } else {
            if (!animated || !NkgramM3.animationsEnabled()) {
                setAlpha(0f);
                setVisibility(GONE);
                recycleBackdrop();
            } else {
                animate().alpha(0f)
                        .translationY(AndroidUtilities.dp(20))
                        .setDuration(160)
                        .withEndAction(() -> {
                            if (!controlsVisible) {
                                setVisibility(GONE);
                                recycleBackdrop();
                            }
                        })
                        .start();
            }
        }
    }

    public boolean isControlsVisible() {
        return controlsVisible;
    }

    /* ============================ Blur / glass ============================ */

    private void captureBackdrop() {
        if (capturing || !controlsVisible || getWidth() <= 0 || getHeight() <= 0) {
            return;
        }
        final View parent = getParent() instanceof View ? (View) getParent() : null;
        if (parent == null || parent.getWidth() <= 0 || parent.getHeight() <= 0) {
            return;
        }
        capturing = true;
        int oldVisibility = getVisibility();
        Bitmap snapshot = null;
        try {
            final float scale = Math.min(0.35f, 512f / Math.max(parent.getWidth(), parent.getHeight()));
            final int w = Math.max(1, Math.round(parent.getWidth() * scale));
            final int h = Math.max(1, Math.round(parent.getHeight() * scale));
            snapshot = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            final Canvas canvas = new Canvas(snapshot);
            canvas.scale(w / (float) parent.getWidth(), h / (float) parent.getHeight());
            // Себя не рисуем: иначе в размытие попадёт сама панель.
            setVisibility(INVISIBLE);
            parent.draw(canvas);
            Utilities.stackBlurBitmap(snapshot, Math.max(6, Math.round(AndroidUtilities.dp(10))));
        } catch (Throwable ignore) {
            if (snapshot != null) {
                snapshot.recycle();
                snapshot = null;
            }
        } finally {
            setVisibility(oldVisibility);
            capturing = false;
        }
        if (snapshot != null) {
            recycleBackdrop();
            backdrop = snapshot;
            invalidate();
        }
    }

    private void recycleBackdrop() {
        if (backdrop != null) {
            if (!backdrop.isRecycled()) {
                backdrop.recycle();
            }
            backdrop = null;
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        panelRect.set(0, 0, w, h);
        panelPath.reset();
        panelPath.addRoundRect(panelRect, AndroidUtilities.dp(PANEL_RADIUS_DP),
                AndroidUtilities.dp(PANEL_RADIUS_DP), Path.Direction.CW);
        post(this::captureBackdrop);
    }

    @Override
    protected void onDetachedFromWindow() {
        animate().cancel();
        if (slideSpring != null) {
            slideSpring.cancel();
            slideSpring = null;
        }
        recycleBackdrop();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int w = getWidth();
        final int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        if (panelPath.isEmpty() || panelRect.width() != w || panelRect.height() != h) {
            panelRect.set(0, 0, w, h);
            panelPath.reset();
            panelPath.addRoundRect(panelRect, AndroidUtilities.dp(PANEL_RADIUS_DP),
                    AndroidUtilities.dp(PANEL_RADIUS_DP), Path.Direction.CW);
        }
        final int save = canvas.save();
        canvas.clipPath(panelPath);

        // 1. размытый кадр под панелью
        if (backdrop != null && !backdrop.isRecycled()) {
            bitmapSrc.set(0, 0, backdrop.getWidth(), backdrop.getHeight());
            canvas.drawBitmap(backdrop, bitmapSrc, panelRect, bitmapPaint);
        }
        // 2. полупрозрачная M3-тонировка
        tintPaint.setColor(ColorUtils.setAlphaComponent(NkgramM3Colors.surface(), 0xCC));
        canvas.drawRect(panelRect, tintPaint);
        // 3. верхний блик — «стекло»
        highlightPaint.setColor(0x1FFFFFFF);
        canvas.drawRect(0, 0, w, AndroidUtilities.dp(1), highlightPaint);
        canvas.restoreToCount(save);
    }

    private static class PillButton extends LinearLayout {
        ImageView icon;

        PillButton(Context context) {
            super(context);
            setClickable(true);
            setFocusable(true);
        }
    }
}
