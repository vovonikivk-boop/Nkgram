package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Outline;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;

/**
 * NKgram: контейнер играющего кружка.
 * <p>
 * Плеер — это {@code TextureView}, а такой view умеет обрезаться только по
 * outline, не по произвольному клипу канваса. Поэтому контур формы задаётся
 * именно outline'ом, а этот класс ещё и обновляет его на каждом шаге морфа:
 * иначе анимация «круг → вспышка» шла бы рывком на первом кадре.
 * <p>
 * Для обычных видео контур не нужен — там работает прямоугольник по радиусу
 * из {@link org.telegram.messenger.ImageReceiver}, его отдаёт fallback-провайдер.
 */
public class NkgramRoundVideoPlayerView extends FrameLayout implements NkgramRoundVideoShape.MorphTarget {

    private ViewOutlineProvider fallbackProvider;
    private Runnable onTranslationChanged;
    private boolean roundVideo;

    public NkgramRoundVideoPlayerView(Context context) {
        super(context);
        setWillNotDraw(false);
        setClipToOutline(true);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                final int width = view.getMeasuredWidth();
                final int height = view.getMeasuredHeight();
                if (roundVideo) {
                    NkgramRoundVideoShape.applyOutline(outline, width, height);
                } else if (fallbackProvider != null) {
                    fallbackProvider.getOutline(view, outline);
                } else {
                    outline.setRect(0, 0, Math.max(1, width), Math.max(1, height));
                }
            }
        });
    }

    /** Кружок (а не обычное видео): контур берётся из формы кружков. */
    public void setRoundVideo(boolean value) {
        if (roundVideo == value) {
            return;
        }
        roundVideo = value;
        invalidateOutline();
        invalidate();
    }

    /** Прямоугольный контур обычного видео. */
    public void setFallbackOutlineProvider(ViewOutlineProvider provider) {
        fallbackProvider = provider;
        invalidateOutline();
    }

    /**
     * Смещение плеера считается каждый кадр прокрутки, а размытие и подсказка
     * живут в родителе — их тоже нужно перерисовать.
     */
    public void setOnTranslationChanged(Runnable runnable) {
        onTranslationChanged = runnable;
    }

    @Override
    public void setTranslationY(float translationY) {
        super.setTranslationY(translationY);
        if (onTranslationChanged != null) {
            onTranslationChanged.run();
        }
    }

    @Override
    public void onNkgramShapeMorph() {
        invalidateOutline();
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        NkgramRoundVideoShape.registerView(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        NkgramRoundVideoShape.unregisterView(this);
        super.onDetachedFromWindow();
    }
}
