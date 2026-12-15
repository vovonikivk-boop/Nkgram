package org.telegram.ui.Components;

import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import org.telegram.messenger.SharedConfig;

import java.util.WeakHashMap;

/**
 * NKgram: пружинные анимации интерфейса.
 * <p>
 * Вместо {@code ValueAnimator} с интерполятором используем физику
 * {@link SpringAnimation}: у переключателей, кнопок и карточек появляется
 * естественный перелёт и «дожим». Все методы безопасны, если пружины
 * отключены настройкой — тогда значение ставится сразу.
 */
public final class NkgramSpring {

    private NkgramSpring() {
    }

    public static final float PRESS_DAMPING = 0.55f;
    public static final float PRESS_STIFFNESS = 650f;

    private static final WeakHashMap<View, SpringAnimation[]> pressAnimations = new WeakHashMap<>();

    /** Пружиной ведёт свойство view к target. */
    public static void animateTo(View view, DynamicAnimation.ViewProperty property,
                                 float target, float damping, float stiffness) {
        if (view == null) {
            return;
        }
        if (!SharedConfig.nkgramSpringAnimationsEnabled()) {
            property.setValue(view, target);
            return;
        }
        try {
            final SpringAnimation animation = new SpringAnimation(view, property, target);
            animation.setSpring(new SpringForce(target)
                    .setDampingRatio(damping)
                    .setStiffness(stiffness));
            animation.start();
        } catch (Throwable ignore) {
            property.setValue(view, target);
        }
    }

    /** Нажатие на основную кнопку: лёгкое «сжатие» и пружинный возврат. */
    public static void attachPressScale(View view) {
        if (view == null) {
            return;
        }
        view.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    springScale(v, 0.94f);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    springScale(v, 1f);
                    break;
                default:
                    break;
            }
            // false — обычный клик и ripple продолжают работать
            return false;
        });
    }

    public static void springScale(View view, float target) {
        if (view == null) {
            return;
        }
        if (!SharedConfig.nkgramSpringAnimationsEnabled()) {
            view.setScaleX(target);
            view.setScaleY(target);
            return;
        }
        try {
            SpringAnimation[] old = pressAnimations.get(view);
            if (old != null) {
                for (SpringAnimation animation : old) {
                    if (animation != null) {
                        animation.cancel();
                    }
                }
            }
            final SpringAnimation scaleX = new SpringAnimation(view, DynamicAnimation.SCALE_X, target);
            final SpringAnimation scaleY = new SpringAnimation(view, DynamicAnimation.SCALE_Y, target);
            final SpringForce force = new SpringForce(target)
                    .setDampingRatio(PRESS_DAMPING)
                    .setStiffness(PRESS_STIFFNESS);
            scaleX.setSpring(force);
            scaleY.setSpring(force);
            pressAnimations.put(view, new SpringAnimation[]{scaleX, scaleY});
            scaleX.start();
            scaleY.start();
        } catch (Throwable ignore) {
            view.setScaleX(target);
            view.setScaleY(target);
        }
    }

    /** Появление карточки: прозрачность и подъём пружиной. */
    public static void playEnter(View view, float fromTranslationY) {
        if (view == null) {
            return;
        }
        view.setAlpha(0f);
        view.setTranslationY(fromTranslationY);
        if (!SharedConfig.nkgramSpringAnimationsEnabled()) {
            view.setAlpha(1f);
            view.setTranslationY(0f);
            return;
        }
        animateTo(view, DynamicAnimation.TRANSLATION_Y, 0f, 0.72f, 420f);
        view.animate().alpha(1f).setDuration(180).start();
    }

    /** Пружинное закрытие карточки; {@code end} вызовется один раз. */
    public static void playExit(View view, float targetScale, @Nullable Runnable end) {
        if (view == null) {
            if (end != null) {
                end.run();
            }
            return;
        }
        if (!SharedConfig.nkgramSpringAnimationsEnabled()) {
            view.setScaleX(targetScale);
            view.setScaleY(targetScale);
            if (end != null) {
                end.run();
            }
            return;
        }
        final boolean[] ended = {false};
        final Runnable once = () -> {
            if (!ended[0]) {
                ended[0] = true;
                if (end != null) {
                    end.run();
                }
            }
        };
        try {
            final SpringAnimation scaleX = new SpringAnimation(view, DynamicAnimation.SCALE_X, targetScale);
            final SpringAnimation scaleY = new SpringAnimation(view, DynamicAnimation.SCALE_Y, targetScale);
            final SpringForce force = new SpringForce(targetScale)
                    .setDampingRatio(0.78f)
                    .setStiffness(520f);
            scaleX.setSpring(force);
            scaleY.setSpring(force);
            scaleX.addEndListener((animation, canceled, value, velocity) -> once.run());
            scaleX.start();
            scaleY.start();
        } catch (Throwable ignore) {
            view.setScaleX(targetScale);
            view.setScaleY(targetScale);
            once.run();
        }
    }
}
