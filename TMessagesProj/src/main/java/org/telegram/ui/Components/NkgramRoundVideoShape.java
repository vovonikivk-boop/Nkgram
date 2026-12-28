package org.telegram.ui.Components;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.os.Build;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.SharedConfig;

import java.lang.ref.WeakReference;
import java.util.ArrayList;

/**
 * NKgram: форма кружков (видеосообщений).
 * <p>
 * Одна настройка, один контур и одно состояние проигрывания на всё приложение:
 * <ul>
 *     <li>{@link #buildPath} — контур, по которому обрезаются превью в чате и плеер;</li>
 *     <li>плавный морф «круг → форма → круг»: в чате форма раскрывается при старте
 *     ролика и стягивается обратно долгим нажатием;</li>
 *     <li>{@link #drawProgress} — линия проигрывания идёт по контуру формы, а не
 *     по кругу, поэтому у лепестков она не режет углы;</li>
 *     <li>счётчик первых пяти просмотров для подсказки.</li>
 * </ul>
 * Морф хранится как пара «из какой формы в какую» плюс прогресс, поэтому плеер,
 * превью и линия прогресса строят один и тот же контур и не расходятся.
 * <p>
 * Контур никогда не вращается: настройка вращения относится к аватарам, у кружков
 * кадр и так в движении.
 * <p>
 * Про обрезку плеера: невыпуклую форму нельзя задать через
 * {@link Outline#setConvexPath} (он бросает исключение на звёздчатых контурах),
 * поэтому используется {@link Outline#setPath} — RenderNode обрезает по такому
 * пути начиная с Android 11. На более старых системах плеер остаётся круглым,
 * форма при этом видна в превью и в линии прогресса.
 */
public final class NkgramRoundVideoShape {

    /** View, которому после шага морфа нужно обновить outline (плеер плеера-кружка). */
    public interface MorphTarget {
        void onNkgramShapeMorph();
    }

    /** Сколько первых просмотров показываем подсказку. */
    public static final int HINT_LIMIT = 5;

    private static final long MORPH_MS = 320L;
    /** Где начинается линия прогресса: 0.75 оборота от начала контура ≈ верх. */
    private static final float PROGRESS_START = 0.75f;

    private static int playingMessageId;
    private static int unshapedMessageId;
    private static int hintMessageId;

    private static int fromShape = NkgramAvatarShape.SHAPE_CIRCLE;
    private static int toShape = NkgramAvatarShape.SHAPE_CIRCLE;
    private static float morphT = 1f;
    private static ValueAnimator morphAnimator;

    private static final ArrayList<WeakReference<View>> VIEWS = new ArrayList<>();

    /*
     * Всё ниже — только UI-поток: рисование идёт из onDraw/dispatchDraw,
     * а пересчёт морфа — из ValueAnimator на том же потоке.
     */
    private static final Path CONTOUR = new Path();
    private static final Path SEGMENT = new Path();
    private static final PathMeasure MEASURE = new PathMeasure();
    private static final RectF RECT = new RectF();
    private static Paint shadowPaint;

    private NkgramRoundVideoShape() {
    }

    public static boolean isEnabled() {
        // NKgram: формы кружков временно отключены — в чате и плеере они ломали обрезку.
        // Обычный кружок Telegram работает как раньше; код формы оставлен на будущее.
        return false;
    }

    /** Выбранная в настройках форма (без учёта снятой). */
    public static int configuredShape() {
        return NkgramAvatarShape.roundVideoShape();
    }

    /** Форма конкретного кружка: снятая форма — всегда круг. */
    public static int shapeFor(int messageId) {
        return isEnabled() && !isUnshaped(messageId)
                ? configuredShape()
                : NkgramAvatarShape.SHAPE_CIRCLE;
    }

    /**
     * Форма превью в чате: выбранная настройка, независимо от проигрывания.
     * Превью в списке всегда в форме — морф относится только к плееру.
     */
    public static boolean hasPreviewShape(int messageId) {
        return shapeFor(messageId) != NkgramAvatarShape.SHAPE_CIRCLE;
    }

    public static boolean isUnshaped(int messageId) {
        return messageId != 0 && unshapedMessageId == messageId;
    }

    /**
     * Контур проигрывания активен: форма включена и хотя бы одна из сторон морфа
     * не круг. По этому условию плеер обрезается по пути, а линия прогресса идёт
     * по контуру (превью в списке строится отдельно, см. {@link #buildPreviewPath}).
     */
    public static boolean isShaped() {
        return isEnabled()
                && (fromShape != NkgramAvatarShape.SHAPE_CIRCLE || toShape != NkgramAvatarShape.SHAPE_CIRCLE);
    }

    public static boolean isPlaying(int messageId) {
        return messageId != 0 && playingMessageId == messageId;
    }

    /* ---------------------------- Морф формы ---------------------------- */

    public static void registerView(View view) {
        if (view == null) {
            return;
        }
        for (int i = 0; i < VIEWS.size(); i++) {
            if (VIEWS.get(i).get() == view) {
                return;
            }
        }
        VIEWS.add(new WeakReference<>(view));
    }

    public static void unregisterView(View view) {
        for (int i = VIEWS.size() - 1; i >= 0; i--) {
            final View registered = VIEWS.get(i).get();
            if (registered == null || registered == view) {
                VIEWS.remove(i);
            }
        }
    }

    private static void setShape(int shape, boolean animate) {
        cancelAnimator();
        if (!animate || shape == toShape && morphT >= 1f) {
            fromShape = shape;
            toShape = shape;
            morphT = 1f;
            notifyViews();
            return;
        }
        fromShape = toShape;
        toShape = shape;
        morphT = 0f;
        morphAnimator = ValueAnimator.ofFloat(0f, 1f);
        morphAnimator.setDuration(MORPH_MS);
        morphAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        morphAnimator.addUpdateListener(animation -> {
            morphT = (float) animation.getAnimatedValue();
            notifyViews();
        });
        morphAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                fromShape = toShape;
                morphT = 1f;
                morphAnimator = null;
                notifyViews();
            }
        });
        morphAnimator.start();
        notifyViews();
    }

    private static void cancelAnimator() {
        if (morphAnimator != null) {
            morphAnimator.cancel();
            morphAnimator = null;
        }
    }

    private static void notifyViews() {
        for (int i = VIEWS.size() - 1; i >= 0; i--) {
            final View view = VIEWS.get(i).get();
            if (view == null) {
                VIEWS.remove(i);
            } else {
                if (view instanceof MorphTarget) {
                    ((MorphTarget) view).onNkgramShapeMorph();
                }
                view.invalidate();
            }
        }
    }

    /* --------------------------- Проигрывание --------------------------- */

    /**
     * Начало нового проигрывания. Повторные вызовы для того же ролика (в том числе
     * после паузы) ничего не меняют: снятая форма и счётчик просмотров живут до конца
     * этого проигрывания.
     */
    public static void beginPlayback(int messageId) {
        if (messageId == 0 || playingMessageId == messageId) {
            return;
        }
        playingMessageId = messageId;
        unshapedMessageId = 0;
        if (!isEnabled()) {
            hintMessageId = 0;
            setShape(NkgramAvatarShape.SHAPE_CIRCLE, false);
            return;
        }
        final int views = SharedConfig.nkgram_round_video_hint_views;
        if (views < HINT_LIMIT) {
            SharedConfig.nkgram_round_video_hint_views = views + 1;
            MessagesController.getGlobalMainSettings().edit()
                    .putInt("nkgram_round_video_hint_views", views + 1).apply();
        }
        hintMessageId = views < HINT_LIMIT ? messageId : 0;
        setShape(configuredShape(), true);
    }

    public static boolean shouldShowHint(int messageId) {
        return isEnabled()
                && messageId != 0
                && hintMessageId == messageId
                && !isUnshaped(messageId);
    }

    /** Долгое нажатие по играющему кружку: контур плавно стягивается в круг. */
    public static void unshape(int messageId) {
        if (!isEnabled() || messageId == 0) {
            return;
        }
        hintMessageId = 0;
        unshapedMessageId = messageId;
        setShape(NkgramAvatarShape.SHAPE_CIRCLE, true);
    }

    public static void endPlayback() {
        playingMessageId = 0;
        unshapedMessageId = 0;
        hintMessageId = 0;
        setShape(NkgramAvatarShape.SHAPE_CIRCLE, false);
    }

    /* ------------------------------ Контур ------------------------------ */

    /** Текущий (возможно, ещё морфящийся) контур в переданном прямоугольнике. */
    public static Path buildPath(Path out, RectF bounds) {
        if (out == null) {
            return out;
        }
        out.reset();
        if (bounds == null || bounds.width() <= 0 || bounds.height() <= 0) {
            return out;
        }
        if (!isShaped()) {
            out.addOval(bounds, Path.Direction.CW);
            return out;
        }
        return NkgramAvatarShape.buildMorphed(out, bounds, fromShape, toShape, morphT, false);
    }

    /** Контур превью в чате — сразу в выбранной форме. */
    public static Path buildPreviewPath(Path out, RectF bounds, int messageId) {
        if (out == null) {
            return out;
        }
        out.reset();
        if (bounds == null || bounds.width() <= 0 || bounds.height() <= 0) {
            return out;
        }
        final int shape = shapeFor(messageId);
        if (shape == NkgramAvatarShape.SHAPE_CIRCLE) {
            out.addOval(bounds, Path.Direction.CW);
            return out;
        }
        return NkgramAvatarShape.build(out, bounds, shape, false);
    }

    /**
     * Контур для оверлеев превью (дуга прогресса, бегунок): во время проигрывания
     * берётся морфящийся контур плеера, в остальное время — контур превью.
     */
    public static boolean hasContour(int messageId) {
        return isShaped() || hasPreviewShape(messageId);
    }

    /** Контур для оверлеев: морф плеера, если он идёт, иначе контур превью. */
    private static Path contourFor(Path out, RectF bounds, int messageId) {
        return isShaped() ? buildPath(out, bounds) : buildPreviewPath(out, bounds, messageId);
    }

    /** Заливка контура — подложка вместо круга (пока кадр не загрузился). */
    public static void drawFill(Canvas canvas, RectF bounds, Paint paint, int messageId) {
        if (canvas == null || bounds == null || paint == null
                || bounds.width() <= 0 || bounds.height() <= 0) {
            return;
        }
        buildPreviewPath(CONTOUR, bounds, messageId);
        canvas.drawPath(CONTOUR, paint);
    }

    /**
     * Мягкая тень под кружком. У круглого кружка её рисовал девятипатч, у формы
     * тень своя: тот же контур, чуть больше и с небольшим сдвигом вниз.
     */
    public static void drawShadow(Canvas canvas, RectF bounds, int messageId) {
        if (canvas == null || bounds == null || bounds.width() <= 0 || bounds.height() <= 0) {
            return;
        }
        if (!hasPreviewShape(messageId)) {
            return;
        }
        if (shadowPaint == null) {
            shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            shadowPaint.setColor(0x26000000);
        }
        final float grow = AndroidUtilities.dpf2(1.6f);
        RECT.set(bounds);
        RECT.inset(-grow, -grow);
        RECT.offset(0f, AndroidUtilities.dpf2(1f));
        buildPreviewPath(CONTOUR, RECT, messageId);
        canvas.drawPath(CONTOUR, shadowPaint);
    }

    /* --------------------------- Линия прогресса --------------------------- */

    /**
     * Дуга проигрывания по контуру формы: как круговая у обычного кружка, только
     * повторяет выступы, поэтому линия не выходит за медиа и не режет лепестки.
     */
    public static void drawProgress(Canvas canvas, RectF bounds, Paint paint, float progress, int messageId) {
        if (canvas == null || paint == null) {
            return;
        }
        final float p = progress <= 0f ? 0f : Math.min(1f, progress);
        if (p <= 0f || !buildMeasure(bounds, messageId)) {
            return;
        }
        final float length = MEASURE.getLength();
        if (length <= 0f) {
            return;
        }
        SEGMENT.rewind();
        appendSegment(length * PROGRESS_START, length * p, length);
        canvas.drawPath(SEGMENT, paint);
    }

    /** Обводка контура — кольцо паузы у кружка в форме. */
    public static void strokeContour(Canvas canvas, RectF bounds, Paint paint, int messageId) {
        if (canvas == null || paint == null || bounds == null
                || bounds.width() <= 0 || bounds.height() <= 0) {
            return;
        }
        final Paint.Style wasStyle = paint.getStyle();
        paint.setStyle(Paint.Style.STROKE);
        contourFor(CONTOUR, bounds, messageId);
        canvas.drawPath(CONTOUR, paint);
        paint.setStyle(wasStyle);
    }

    /** Точка на контуре в долях проигрывания — для бегунка перемотки. */
    public static boolean pointOnContour(RectF bounds, float progress, float[] out, int messageId) {
        if (out == null || out.length < 2 || !buildMeasure(bounds, messageId)) {
            return false;
        }
        final float length = MEASURE.getLength();
        if (length <= 0f) {
            return false;
        }
        final float p = progress <= 0f ? 0f : Math.min(1f, progress);
        float distance = length * (PROGRESS_START + p);
        while (distance >= length) {
            distance -= length;
        }
        return MEASURE.getPosTan(distance, out, null);
    }

    private static boolean buildMeasure(RectF bounds, int messageId) {
        if (bounds == null || bounds.width() <= 0 || bounds.height() <= 0) {
            return false;
        }
        contourFor(CONTOUR, bounds, messageId);
        MEASURE.setPath(CONTOUR, false);
        return MEASURE.getLength() > 0f;
    }

    private static void appendSegment(float start, float sweep, float length) {
        if (sweep <= 0f) {
            return;
        }
        float from = start % length;
        if (from < 0f) {
            from += length;
        }
        final float to = from + sweep;
        if (to <= length) {
            MEASURE.getSegment(from, to, SEGMENT, true);
        } else {
            MEASURE.getSegment(from, length, SEGMENT, true);
            MEASURE.getSegment(0f, to - length, SEGMENT, true);
        }
    }

    /* ------------------------- Outline плеера ------------------------- */

    /**
     * Контур для обрезки плеера. Плеер растянут на весь прямоугольник, поэтому
     * форма заполняется целиком — без «пустых» лепестков и без чёрных углов.
     */
    public static void applyOutline(Outline outline, int width, int height) {
        if (outline == null) {
            return;
        }
        if (width <= 0 || height <= 0) {
            outline.setRect(0, 0, Math.max(1, width), Math.max(1, height));
            return;
        }
        if (!isShaped()) {
            outline.setOval(0, 0, width, height);
            return;
        }
        RECT.set(0f, 0f, (float) width, (float) height);
        buildPath(CONTOUR, RECT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                outline.setPath(CONTOUR);
                return;
            } catch (Throwable ignore) {
                // на нестандартных сборках путь может не приняться — остаётся круг
            }
        }
        outline.setOval(0, 0, width, height);
    }
}
