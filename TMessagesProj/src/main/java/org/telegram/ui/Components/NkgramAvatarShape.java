package org.telegram.ui.Components;

import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Looper;
import android.view.Choreographer;
import android.view.View;

import org.telegram.messenger.SharedConfig;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * NKgram: формы аватаров.
 * <p>
 * Раньше аватар был либо кругом, либо скруглённым квадратом — это задавалось одним
 * радиусом. Здесь форма описывается путём, поэтому её можно применить и к фону
 * с инициалами ({@link AvatarDrawable}), и к фотографии (обрезка в ImageReceiver),
 * и к кольцу историй — все три рисуются одним и тем же контуром.
 * <p>
 * Каждая форма задана в полярных координатах: для угла считается радиус от центра.
 * Такой контур всегда выпуклый и «звёздный» относительно центра, поэтому:
 * <ul>
 *     <li>форма автоматически вписывается в любой прямоугольник (нормируем по краям);</li>
 *     <li>переход из формы в форму — это линейное смешивание точек с одинаковым углом,
 *     контур не пересекает сам себя и переход выглядит плавно.</li>
 * </ul>
 * Координаты всегда берутся из переданного прямоугольника, поэтому один и тот же
 * код работает и для аватара 24dp, и для большого аватара в профиле.
 */
public final class NkgramAvatarShape {

    /** Как в обычном Telegram. */
    public static final int SHAPE_CIRCLE = 0;
    /** Шестиугольник со скруглёнными углами. */
    public static final int SHAPE_HEXAGON = 1;
    /** Клевер: четыре круглых лепестка по диагоналям. */
    public static final int SHAPE_CLOVER = 2;
    /** Многолистник: шесть мягких лепестков по кругу. */
    public static final int SHAPE_FLOWER = 3;
    /** Вспышка: тот же многолистник, но выступов больше и они острее. */
    public static final int SHAPE_FLASH = 4;
    /** Пятиугольник со скруглёнными углами. */
    public static final int SHAPE_PENTAGON = 5;

    public static final String[] NAMES = {
            "Круг", "Шестиугольник", "Клевер", "Многолистник", "Вспышка", "Пятиугольник"
    };

    /** Точек на контур для обычной отрисовки: сглаживание читается, лишних точек нет. */
    private static final int STATIC_STEPS = 144;
    /** Точек на контур для морфинга: у обеих форм одинаковое число точек. */
    private static final int MORPH_STEPS = 128;

    /*
     * Path, RectF и Matrix не потокобезопасны, а аватары рисуются не только в UI-потоке:
     * список может растеризовать карточки в фоне. Общий static Path в такой ситуации —
     * это нативный краш в Skia, поэтому все рабочие объекты у каждого потока свои.
     */
    private static final ThreadLocal<Path> SCRATCH_PATH = new ThreadLocal<Path>() {
        @Override
        protected Path initialValue() {
            return new Path();
        }
    };
    private static final ThreadLocal<RectF> SCRATCH_RECT = new ThreadLocal<RectF>() {
        @Override
        protected RectF initialValue() {
            return new RectF();
        }
    };
    private static final ThreadLocal<Matrix> SCRATCH_MATRIX = new ThreadLocal<Matrix>() {
        @Override
        protected Matrix initialValue() {
            return new Matrix();
        }
    };
    private static final ThreadLocal<float[]> SCRATCH_POINTS = new ThreadLocal<float[]>() {
        @Override
        protected float[] initialValue() {
            return new float[STATIC_STEPS * 2];
        }
    };
    /** Отдельный прямоугольник для forSize-хелперов: его не затирает построение контура. */
    private static final ThreadLocal<RectF> SCRATCH_SIZE_RECT = new ThreadLocal<RectF>() {
        @Override
        protected RectF initialValue() {
            return new RectF();
        }
    };

    /*
     * Базовый контур кэшируется: 144 точки с синусами, косинусами и atan2 на каждый кадр
     * каждой аватарки — это и была «лаганность» вращения. На кадр остаётся один drawPath
     * по готовому пути и поворот матрицей канваса. Ключ — форма и размер в полупикселях.
     */
    private static final int BASE_CACHE_LIMIT = 24;
    private static final ThreadLocal<LinkedHashMap<Long, Path>> BASE_PATHS =
            new ThreadLocal<LinkedHashMap<Long, Path>>() {
                @Override
                protected LinkedHashMap<Long, Path> initialValue() {
                    return new LinkedHashMap<Long, Path>(BASE_CACHE_LIMIT, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(Map.Entry<Long, Path> eldest) {
                            return size() > BASE_CACHE_LIMIT;
                        }
                    };
                }
            };

    private NkgramAvatarShape() {
    }

    public static int current() {
        final int shape = SharedConfig.nkgram_avatar_shape;
        return shape < 0 || shape >= NAMES.length ? SHAPE_CIRCLE : shape;
    }

    public static boolean isDefault() {
        return current() == SHAPE_CIRCLE;
    }

    /** NKgram: форма кружков — отдельная настройка, без вращения. */
    public static int roundVideoShape() {
        final int shape = SharedConfig.nkgram_round_video_shape;
        return shape < 0 || shape >= NAMES.length ? SHAPE_CIRCLE : shape;
    }

    public static boolean hasRoundVideoShape() {
        return roundVideoShape() != SHAPE_CIRCLE;
    }

    /**
     * Строит контур формы в переданном прямоугольнике.
     * Результат пишется в {@code out} — повторное использование Path не аллоцирует память в кадре.
     */
    public static Path build(Path out, RectF bounds, int shape) {
        return build(out, bounds, shape, true);
    }

    /** Вариант без вращения: кружки не должны крутиться даже при включённом вращении аватаров. */
    public static Path build(Path out, RectF bounds, int shape, boolean allowSpin) {
        out.reset();
        if (bounds == null || bounds.width() <= 0 || bounds.height() <= 0) {
            return out;
        }
        final float w = quantize(bounds.width());
        final float h = quantize(bounds.height());
        out.set(basePath(w, h, shape));
        if (bounds.left != 0f || bounds.top != 0f) {
            out.offset(bounds.left, bounds.top);
        }
        if (allowSpin) {
            applySpin(out, bounds);
        }
        return out;
    }

    /** Размер сводится к полупикселям: кэш попадает и на анимациях, и на разных плотностях. */
    private static float quantize(float value) {
        return Math.max(2f, Math.round(value * 2f) / 2f);
    }

    /**
     * Базовый контур без поворота, в координатах 0..w, 0..h. Считается один раз на размер:
     * его переиспользуют все аватарки одного размера и рисование, и обрезка, и обводка.
     */
    private static Path basePath(float width, float height, int shape) {
        final long key = ((long) shape << 56)
                | ((long) (Math.round(width * 2f) & 0xFFFFFFFL) << 26)
                | (Math.round(height * 2f) & 0x3FFFFFFL);
        final LinkedHashMap<Long, Path> cache = BASE_PATHS.get();
        Path path = cache.get(key);
        if (path == null) {
            path = new Path();
            buildLocal(path, width, height, shape);
            cache.put(key, path);
        }
        return path;
    }

    private static void buildLocal(Path out, float width, float height, int shape) {
        if (shape == SHAPE_CIRCLE || shape < 0 || shape >= NAMES.length) {
            out.addCircle(width / 2f, height / 2f, Math.min(width, height) / 2f, Path.Direction.CW);
            return;
        }
        final RectF local = SCRATCH_RECT.get();
        local.set(0f, 0f, width, height);
        final float[] points = SCRATCH_POINTS.get();
        sample(points, STATIC_STEPS, local, shape);
        append(points, STATIC_STEPS, out);
    }

    /**
     * Заливает форму краской.
     * <p>
     * Поворот делается над копией пути, а не матрицей канваса: вместе с канвасом
     * повернулся бы и шейдер — фото внутри фигуры крутилось бы вместе с окном
     * и визуально «съезжало» вбок. Копия из кэша дешёвая: тригонометрии в кадре нет.
     */
    public static void draw(Canvas canvas, RectF bounds, int shape, android.graphics.Paint paint) {
        draw(canvas, bounds, shape, paint, true);
    }

    /** NKgram: заливка формы без вращения — кружки не должны крутиться. */
    public static void draw(Canvas canvas, RectF bounds, int shape, android.graphics.Paint paint, boolean allowSpin) {
        if (canvas == null || bounds == null || paint == null
                || bounds.width() <= 0 || bounds.height() <= 0) {
            return;
        }
        canvas.drawPath(build(SCRATCH_PATH.get(), bounds, shape, allowSpin), paint);
    }

    public static void drawForSize(Canvas canvas, float size, int shape, android.graphics.Paint paint) {
        final RectF rect = SCRATCH_SIZE_RECT.get();
        rect.set(0f, 0f, size, size);
        draw(canvas, rect, shape, paint);
    }


    /* ============================ Вращение формы ============================ */

    /** Один оборот контура: медленно, чтобы не отвлекало. */
    private static final long SPIN_PERIOD_MS = 9000L;
    /** В списке перерисовка строк дороже самой анимации — 30 кадров в секунду. */
    private static final long SPIN_FRAME_NS_SLOW = 33_000_000L;
    /** Один-два аватара (профиль, шапка чата) — 60 кадров, чтобы не дёргалось. */
    private static final long SPIN_FRAME_NS_FAST = 16_666_667L;
    /** Сколько видимых аватаров ещё считается «мало» для плавной частоты. */
    private static final int SPIN_FAST_VIEWS = 3;

    private static final ArrayList<WeakReference<View>> SPIN_VIEWS = new ArrayList<>();
    private static Choreographer.FrameCallback SPIN_CALLBACK;
    private static long SPIN_LAST_FRAME;

    public static boolean spinEnabled() {
        return SharedConfig.nkgram_avatar_shape_spin;
    }

    /** Текущий угол контура: считается от системного времени, поэтому плавный. */
    public static float spinAngle() {
        if (!spinEnabled()) {
            return 0f;
        }
        return (android.os.SystemClock.elapsedRealtime() % SPIN_PERIOD_MS) * 360f / SPIN_PERIOD_MS;
    }

    /**
     * Поворачивает контур вокруг центра. Важно, что крутится только путь:
     * фотография рисуется заливкой внутри него и остаётся неподвижной.
     */
    private static void applySpin(Path path, RectF bounds) {
        if (!spinEnabled() || path == null || bounds == null) {
            return;
        }
        try {
            final Matrix matrix = SCRATCH_MATRIX.get();
            matrix.setRotate(spinAngle(), bounds.centerX(), bounds.centerY());
            path.transform(matrix);
        } catch (Throwable ignore) {
            // вращение — украшение: если матрица почему-то не применилась,
            // аватар должен остаться на месте, а не уронить приложение
        }
    }

    /** Регистрирует View, который нужно перерисовывать, пока форма крутится. */
    public static void registerSpinView(View view) {
        if (view == null || Looper.myLooper() == null) {
            return;
        }
        synchronized (SPIN_VIEWS) {
            for (int i = SPIN_VIEWS.size() - 1; i >= 0; i--) {
                final View v = SPIN_VIEWS.get(i).get();
                if (v == null) {
                    SPIN_VIEWS.remove(i);
                } else if (v == view) {
                    return;
                }
            }
            SPIN_VIEWS.add(new WeakReference<>(view));
        }
        ensureSpinTicker();
    }

    public static void unregisterSpinView(View view) {
        synchronized (SPIN_VIEWS) {
            for (int i = SPIN_VIEWS.size() - 1; i >= 0; i--) {
                final View v = SPIN_VIEWS.get(i).get();
                if (v == null || v == view) {
                    SPIN_VIEWS.remove(i);
                }
            }
        }
    }

    /** Вызывается после включения/выключения вращения в настройках. */
    public static void notifySpinChanged() {
        if (spinEnabled()) {
            ensureSpinTicker();
        }
    }

    private static void ensureSpinTicker() {
        if (SPIN_CALLBACK != null || Looper.myLooper() == null) {
            return;
        }
        final Choreographer.FrameCallback callback = frameTimeNanos -> {
            boolean any = false;
            try {
                if (spinEnabled()) {
                    int visible = 0;
                    synchronized (SPIN_VIEWS) {
                        for (int i = SPIN_VIEWS.size() - 1; i >= 0; i--) {
                            final View v = SPIN_VIEWS.get(i).get();
                            if (v == null || !v.isAttachedToWindow()) {
                                SPIN_VIEWS.remove(i);
                                continue;
                            }
                            if (v.isShown()) {
                                visible++;
                            }
                        }
                    }
                    if (visible > 0) {
                        any = true;
                        /*
                         * NKgram: частоту выбираем по числу видимых аватаров. В профиле и шапке
                         * чата их один-два — там 60 кадров в секунду; в длинном списке 30, иначе
                         * перерисовка строк съест больше, чем стоит сама анимация.
                         */
                        final long frameNs = visible <= SPIN_FAST_VIEWS ? SPIN_FRAME_NS_FAST : SPIN_FRAME_NS_SLOW;
                        if (frameTimeNanos - SPIN_LAST_FRAME >= frameNs) {
                            SPIN_LAST_FRAME = frameTimeNanos;
                            synchronized (SPIN_VIEWS) {
                                for (int i = SPIN_VIEWS.size() - 1; i >= 0; i--) {
                                    final View v = SPIN_VIEWS.get(i).get();
                                    if (v != null && v.isShown()) {
                                        v.invalidate();
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (Throwable ignore) {
                any = false;
            }
            if (any) {
                try {
                    Choreographer.getInstance().postFrameCallback(SPIN_CALLBACK);
                } catch (Throwable ignore) {
                    SPIN_CALLBACK = null;
                }
            } else {
                SPIN_CALLBACK = null;
            }
        };
        SPIN_CALLBACK = callback;
        try {
            Choreographer.getInstance().postFrameCallback(callback);
        } catch (Throwable ignore) {
            SPIN_CALLBACK = null;
        }
    }

    /** Квадратная форма в координатах 0..size — удобно для AvatarDrawable. */
    public static Path buildForSize(Path out, float size, int shape) {
        final RectF rect = SCRATCH_SIZE_RECT.get();
        rect.set(0, 0, size, size);
        return build(out, rect, shape);
    }

    /* ============================ Геометрия форм ============================ */

    /**
     * Радиус контура для угла {@code angle} (радианы, 0 — вправо, рост по часовой
     * стрелке, как в экранных координатах). Значения безразмерные: 1 — единичная окружность.
     */
    private static float radiusAt(int shape, double angle) {
        switch (shape) {
            case SHAPE_HEXAGON:
                return roundedPolygon(angle, 6, 0.30f);
            case SHAPE_PENTAGON:
                return roundedPolygon(angle, 5, 0.32f);
            case SHAPE_CLOVER:
                // четыре круглых лепестка по диагоналям: фаза 45°
                return petals(angle, 4, 0.50f, 0.45f, Math.PI / 4.0);
            case SHAPE_FLOWER:
                // прежний многолистник: шесть мягких лепестков
                return petals(angle, 6, 0.26f, 1.00f, 0.0);
            case SHAPE_FLASH:
                // «вспышка»: выступов в два раза больше и они острее
                return petals(angle, 10, 0.30f, 1.60f, 0.0);
            case SHAPE_CIRCLE:
            default:
                return 1f;
        }
    }

    /**
     * Правильный многоугольник со скруглёнными углами.
     * <p>
     * Рёбра — прямые, углы — дуги окружности радиуса {@code cornerRadius},
     * вписанной в угол (она касается обоих рёбер). Луч из центра либо попадает
     * в эту дугу, либо в ребро — поэтому форма считается одним и тем же способом
     * на любом угле, без отдельных веток на «углы» и «середины».
     */
    private static float roundedPolygon(double angle, int sides, float cornerRadius) {
        final double step = Math.PI * 2.0 / sides;
        final double half = step / 2.0;
        // одна из вершин смотрит вверх: отсчёт углов от -90°
        final double a = angle + Math.PI / 2.0;
        final double k = Math.round(a / step);
        final double da = a - k * step; // [-half, half]
        final double absDa = Math.abs(da);

        final double apothem = Math.cos(half);
        final float rc = Math.max(0.02f, Math.min(cornerRadius, (float) apothem * 0.9f));
        // центр скругляющей окружности лежит на биссектрисе угла
        final double center = (apothem - rc) / apothem;
        // с этого угла луч начинает попадать в дугу скругления
        final double arcStart = Math.atan2(rc * Math.sin(half), center + rc * Math.cos(half));

        if (absDa <= arcStart) {
            final double offset = center * Math.sin(absDa);
            final double sq = rc * rc - offset * offset;
            return (float) (center * Math.cos(absDa) + Math.sqrt(Math.max(0.0, sq)));
        }
        final double toNormal = Math.max(1.0e-3, half - absDa);
        return (float) (apothem / Math.cos(toNormal));
    }

    /**
     * Лепестковая форма: радиус плавно колеблется по кругу.
     *
     * @param lobes      число лепестков
     * @param depth      глубина выемок между лепестками (0..1)
     * @param sharpness  &lt;1 — лепестки шире и круглее, &gt;1 — уже и острее
     * @param phase      поворот всей фигуры
     */
    private static float petals(double angle, int lobes, float depth, float sharpness, double phase) {
        final double wave = Math.cos(lobes * (angle - phase));
        final float w = (float) ((wave + 1.0) * 0.5); // 1 в центре лепестка, 0 в выемке
        final float shaped = sharpness == 1f ? w : (float) Math.pow(w, sharpness);
        return 1f - depth * (1f - shaped);
    }

    /**
     * Раскладывает форму на {@code steps} точек и вписывает её в прямоугольник:
     * центр фигуры совмещается с центром прямоугольника, крайние точки касаются сторон.
     */
    private static void sample(float[] out, int steps, RectF bounds, int shape) {
        float xMin = Float.MAX_VALUE;
        float xMax = -Float.MAX_VALUE;
        float yMin = Float.MAX_VALUE;
        float yMax = -Float.MAX_VALUE;
        for (int i = 0; i < steps; i++) {
            final double t = Math.PI * 2.0 * i / steps;
            final float r = radiusAt(shape, t);
            final float x = r * (float) Math.cos(t);
            final float y = r * (float) Math.sin(t);
            out[i * 2] = x;
            out[i * 2 + 1] = y;
            if (x < xMin) {
                xMin = x;
            }
            if (x > xMax) {
                xMax = x;
            }
            if (y < yMin) {
                yMin = y;
            }
            if (y > yMax) {
                yMax = y;
            }
        }
        final float cx = bounds.centerX();
        final float cy = bounds.centerY();
        final float spanX = Math.max(1.0e-4f, xMax - xMin);
        final float spanY = Math.max(1.0e-4f, yMax - yMin);
        final float scaleX = bounds.width() / spanX;
        final float scaleY = bounds.height() / spanY;
        final float offsetX = (xMin + xMax) * 0.5f;
        final float offsetY = (yMin + yMax) * 0.5f;
        for (int i = 0; i < steps; i++) {
            out[i * 2] = cx + (out[i * 2] - offsetX) * scaleX;
            out[i * 2 + 1] = cy + (out[i * 2 + 1] - offsetY) * scaleY;
        }
    }

    /**
     * Переводит точки в замкнутый контур.
     * <p>
     * Раньше точки соединялись отрезками: на лепестках «вспышки» и «клевера» это
     * давало заметные грани, а на морфе — рывки на стыках. Теперь контур идёт
     * квадратичными кривыми через середины отрезков, то есть без изломов:
     * кривая касательна к соседним точкам, поэтому и форма, и переход выглядят
     * гладко при том же числе сэмплов.
     */
    private static void append(float[] points, int steps, Path out) {
        if (steps < 3) {
            out.moveTo(points[0], points[1]);
            return;
        }
        final int last = steps - 1;
        // старт — середина между последней и первой точкой: у замкнутого контура
        // это та же точка, что и последний сегмент, поэтому шва не видно
        out.moveTo((points[last * 2] + points[0]) * 0.5f, (points[last * 2 + 1] + points[1]) * 0.5f);
        for (int i = 0; i < steps; i++) {
            final int next = i == last ? 0 : i + 1;
            final float px = points[i * 2];
            final float py = points[i * 2 + 1];
            final float mx = (px + points[next * 2]) * 0.5f;
            final float my = (py + points[next * 2 + 1]) * 0.5f;
            out.quadTo(px, py, mx, my);
        }
        out.close();
    }

    /* ============================ Морфинг ============================ */

    private static final ThreadLocal<float[]> MORPH_A = new ThreadLocal<float[]>() {
        @Override
        protected float[] initialValue() {
            return new float[MORPH_STEPS * 2];
        }
    };
    private static final ThreadLocal<float[]> MORPH_B = new ThreadLocal<float[]>() {
        @Override
        protected float[] initialValue() {
            return new float[MORPH_STEPS * 2];
        }
    };

    /**
     * Промежуточный контур между двумя формами: {@code t} от 0 (from) до 1 (to).
     * Обе формы описываются одинаковым числом точек с одинаковыми углами,
     * поэтому переход получается плавным и без самопересечений.
     */
    public static Path buildMorphed(Path out, RectF bounds, int from, int to, float t) {
        return buildMorphed(out, bounds, from, to, t, true);
    }

    public static Path buildMorphed(Path out, RectF bounds, int from, int to, float t, boolean allowSpin) {
        if (t <= 0f || from == to) {
            return build(out, bounds, from, allowSpin);
        }
        if (t >= 1f) {
            return build(out, bounds, to, allowSpin);
        }
        out.reset();
        if (bounds == null || bounds.width() <= 0 || bounds.height() <= 0) {
            return out;
        }
        final float[] a = MORPH_A.get();
        final float[] b = MORPH_B.get();
        sample(a, MORPH_STEPS, bounds, from);
        sample(b, MORPH_STEPS, bounds, to);
        for (int i = 0; i < MORPH_STEPS * 2; i++) {
            a[i] = a[i] + (b[i] - a[i]) * t;
        }
        append(a, MORPH_STEPS, out);
        if (allowSpin) {
            applySpin(out, bounds);
        }
        return out;
    }

    /** Обрезает канвас по форме: используется перед рисованием текста и фото. */
    public static void clip(Canvas canvas, RectF bounds, int shape) {
        if (canvas == null || bounds == null || bounds.width() <= 0 || bounds.height() <= 0) {
            return;
        }
        final float w = quantize(bounds.width());
        final float h = quantize(bounds.height());
        final float angle = spinAngle();
        // без save/restore: клип должен остаться у вызывающего, а трансформации — откатиться
        canvas.translate(bounds.left, bounds.top);
        if (angle != 0f) {
            canvas.rotate(angle, w / 2f, h / 2f);
        }
        canvas.clipPath(basePath(w, h, shape));
        if (angle != 0f) {
            canvas.rotate(-angle, w / 2f, h / 2f);
        }
        canvas.translate(-bounds.left, -bounds.top);
    }

    public static void clipForSize(Canvas canvas, float size, int shape) {
        final RectF rect = SCRATCH_SIZE_RECT.get();
        rect.set(0f, 0f, size, size);
        clip(canvas, rect, shape);
    }

    /** Обводка формы — для кольца историй, рамок и выделения. */
    public static void stroke(Canvas canvas, RectF bounds, int shape, android.graphics.Paint paint) {
        if (paint == null) {
            return;
        }
        final android.graphics.Paint.Style wasStyle = paint.getStyle();
        paint.setStyle(android.graphics.Paint.Style.STROKE);
        draw(canvas, bounds, shape, paint);
        paint.setStyle(wasStyle);
    }
}
