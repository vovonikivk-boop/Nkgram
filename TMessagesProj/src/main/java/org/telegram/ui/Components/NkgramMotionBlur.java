package org.telegram.ui.Components;

import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.view.Choreographer;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.SharedConfig;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * NKgram: направленный motion blur с растяжением.
 * <p>
 * На Android 13+ через {@link RuntimeShader} (AGSL) кадр не только размывается вдоль вектора
 * движения, но и подтягивается к центру по этой же оси: элементы «тянутся» по ходу пальца,
 * а не просто мутнеют. На Android 12 используется обычный {@link RenderEffect} с малым
 * радиусом, на более старых версиях эффект не включается.
 * <p>
 * Сила эффекта никогда не переключается ступенькой: у каждого view есть собственный
 * сглаживатель ({@link Node}), который плавно подводит длину размытия к цели за ~40 мс
 * при разгоне и за ~110 мс при затухании. Поэтому нет ни резкого включения на пороге
 * скорости, ни резкого исчезновения после остановки.
 * <p>
 * Код, работающий с {@link RenderEffect}/{@link RuntimeShader}, вынесен в
 * {@code Api31}/{@code Api33}: на старых версиях эти классы не загружаются вовсе,
 * поэтому приложение не падает при старте списка чатов.
 */
public final class NkgramMotionBlur {

    private NkgramMotionBlur() {
    }

    /**
     * Сэмплы вдоль вектора движения: полный режим — 5, экономный — 3.
     * Было 10 — на глаз разница почти незаметна, а нагрузка на GPU падает вдвое.
     */
    private static final String AGSL_SHADER_FULL = agslShader(5);
    private static final String AGSL_SHADER_LITE = agslShader(3);

    /**
     * Шейдер направленного размытия.
     * <p>
     * Три вещи, из которых складывается «скорость»:
     * <ul>
     *     <li>растяжение кадра вдоль вектора движения (магнификация по оси);</li>
     *     <li>асимметричный шлейф: вес сэмплов падает к переднему краю, поэтому след
     *     тянется назад, по ходу пальца, а не размазывается одинаково в обе стороны;</li>
     *     <li>цветовое расщепление: красный канал собирается с чуть более передних
     *     сэмплов, синий — с более задних. Это даёт тонкую цветную кайму на контрастных
     *     краях — тот самый эффект «камера на скорости».</li>
     * </ul>
     * Отдельных дополнительных сэмплов для каймы не нужно: она получается из тех же
     * выборок за счёт разных весов каналов, поэтому цена эффекта почти не растёт.
     */
    private static String agslShader(int samples) {
        final float last = samples - 1;
        return
            "uniform shader input;\n" +
            "uniform float2 uMotion;\n" +
            "uniform float uLength;\n" +
            "uniform float2 uDir;\n" +
            "uniform float uStretch;\n" +
            "uniform float uChroma;\n" +
            "uniform float2 uSize;\n" +
            "uniform float2 uCenter;\n" +
            "half4 main(float2 p) {\n" +
            "    if (uLength <= 0.01 && uStretch <= 0.0001) {\n" +
            "        return input.eval(p);\n" +
            "    }\n" +
            "    float2 q = p;\n" +
            "    if (uStretch > 0.0001) {\n" +
            "        // тянем к центру по оси движения: кадр растягивается вдоль неё\n" +
            "        float along = dot(p - uCenter, uDir);\n" +
            "        q = p - uDir * along * uStretch;\n" +
            "    }\n" +
            "    float4 sum = float4(0.0);\n" +
            "    float wsum = 0.0;\n" +
            "    float3 rgbSum = float3(0.0, 0.0, 0.0);\n" +
            "    float3 rgbW = float3(0.0, 0.0, 0.0);\n" +
            "    for (int i = 0; i < " + samples + "; i++) {\n" +
            "        float t = (float(i) / " + last + ".0) - 0.5;\n" +
            "        // вес смещён к хвосту движения — получается шлейф, а не симметричная муть\n" +
            "        float w = 1.0 - (t + 0.5) * 0.72;\n" +
            "        float2 s = clamp(q + uMotion * t, float2(0.0), uSize);\n" +
            "        float4 c = float4(input.eval(s));\n" +
            "        sum += c * w;\n" +
            "        wsum += w;\n" +
            "        // R смотрит вперёд по вектору, B — назад: тонкая цветная кайма по краям\n" +
            "        float3 cw = float3(\n" +
            "            max(0.0, 1.0 + uChroma * t),\n" +
            "            1.0,\n" +
            "            max(0.0, 1.0 - uChroma * t)) * w;\n" +
            "        rgbSum += c.rgb * cw;\n" +
            "        rgbW += cw;\n" +
            "    }\n" +
            "    float4 base = sum / wsum;\n" +
            "    float3 rgb = rgbSum / max(rgbW, float3(0.0001, 0.0001, 0.0001));\n" +
            "    return half4(half3(rgb), half(base.a));\n" +
            "}\n";
    }

    /** Эффект вообще возможен на этой версии Android. */
    public static boolean isSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
    }

    /** Обычный список: полный эффект. */
    public static final int PROFILE_DEFAULT = 0;
    /** Тяжёлый экран (чат): всегда экономный шейдер и меньшая длина. */
    public static final int PROFILE_LITE = 1;

    /** Есть ли настоящий направленный шейдер, а не равномерный blur-fallback. */
    public static boolean isDirectionalSupported() {
        return Build.VERSION.SDK_INT >= 33;
    }

    /**
     * Реально ли AGSL-шейдер отработал хотя бы раз в этом процессе. Если система
     * отказалась от runtime-эффекта, растяжения не будет — только размытие, и это
     * видно в настройках.
     */
    private static volatile boolean agslActive;

    public static boolean isDirectionalActive() {
        return agslActive;
    }

    /* ============================ Сглаживание ============================ */

    /**
     * Время подхода к цели. Разгон быстрый (эффект «успевает» за пальцем), затухание
     * медленнее — так исчезновение читается как догорание, а не как выключение.
     */
    private static final float TAU_IN_MS = 42f;
    private static final float TAU_OUT_MS = 110f;

    private static final Map<View, Node> NODES = new WeakHashMap<>();

    private static Node node(@NonNull View view) {
        Node node = NODES.get(view);
        if (node == null) {
            node = new Node(view);
            NODES.put(view, node);
        }
        return node;
    }

    /**
     * Состояние одного view: текущая длина, направление и шейдер. Живёт до тех пор, пока
     * жив view (WeakHashMap), поэтому переходы между экранами ничего не ломают.
     */
    private static final class Node implements Choreographer.FrameCallback {
        /**
         * Ссылка слабая: Node лежит значением в WeakHashMap с ключом-view, и сильная
         * ссылка здесь не дала бы сборщику освободить ни ключ, ни значение.
         */
        private final WeakReference<View> viewRef;

        /** Текущая длина размытия в пикселях (сглаженная). */
        float length;
        /** Сглаженное направление движения (единичный вектор). */
        float dirX;
        float dirY = 1f;

        /** Куда сглаживаемся. */
        float targetLength;
        float targetDirX;
        float targetDirY = 1f;

        boolean lite;
        boolean scheduled;
        boolean stateLite;
        /** Направление уже известно: не крутим вектор из вертикали при первом же свайпе. */
        boolean hasDirection;
        /** На view стоит геометрическое растяжение fallback-режима (Android 12). */
        boolean scaleApplied;
        long lastFrameNanos;

        RenderEffect installed;
        float installedRadius = -1f;
        /**
         * Скомпилированный шейдер (на деле {@code Api33.State}). Тип специально размыт:
         * на Android ниже 13 классы с {@link RuntimeShader} не должны даже резолвиться.
         */
        Object state;

        Node(View view) {
            this.viewRef = new WeakReference<>(view);
        }

        @Nullable
        View view() {
            return viewRef.get();
        }

        void requestFrame() {
            if (scheduled) {
                return;
            }
            scheduled = true;
            Choreographer.getInstance().postFrameCallback(this);
        }

        void cancelFrame() {
            scheduled = false;
            try {
                Choreographer.getInstance().removeFrameCallback(this);
            } catch (Throwable ignore) {
            }
        }

        @Override
        public void doFrame(long frameTimeNanos) {
            scheduled = false;
            if (view() == null) {
                // view уже собран: анимировать нечего, эффект снимет его RenderNode
                targetLength = 0f;
                length = 0f;
                lastFrameNanos = 0L;
                return;
            }
            final long dtNanos = lastFrameNanos == 0L
                    ? 16_000_000L
                    : Math.max(1_000_000L, Math.min(64_000_000L, frameTimeNanos - lastFrameNanos));
            lastFrameNanos = frameTimeNanos;
            final float dtMs = dtNanos / 1_000_000f;

            final boolean growing = targetLength > length + 0.01f;
            final float k = 1f - (float) Math.exp(-dtMs / (growing ? TAU_IN_MS : TAU_OUT_MS));
            length += (targetLength - length) * k;
            final float kd = Math.min(1f, k * 1.6f);
            if (hasDirection) {
                dirX += (targetDirX - dirX) * kd;
                dirY += (targetDirY - dirY) * kd;
                normalizeDirection();
            }

            if (targetLength <= 0.001f && length < 0.4f) {
                length = 0f;
                lastFrameNanos = 0L;
                removeEffect();
                return;
            }
            push();
            requestFrame();
        }

        private void normalizeDirection() {
            final float n = (float) Math.hypot(dirX, dirY);
            if (n < 0.0001f) {
                dirX = 0f;
                dirY = 1f;
                return;
            }
            dirX /= n;
            dirY /= n;
        }

        private void push() {
            final float stretch = stretchFor(length);
            if (Build.VERSION.SDK_INT >= 33 && Api33.apply(this, stretch)) {
                resetScale();
                return;
            }
            if (Build.VERSION.SDK_INT >= 31) {
                Api31.apply(this, length);
                applyScaleFallback(stretch);
            }
        }

        /**
         * На Android 12 настоящего шейдера нет, поэтому растяжение делаем геометрией:
         * лёгкая магнификация вдоль оси движения. Края подрезаются, но на списке это
         * незаметно, а рывок читается.
         */
        private void applyScaleFallback(float stretch) {
            final View view = view();
            if (view == null || !(view instanceof RecyclerListView)) {
                return;
            }
            final float s = Math.min(0.09f, stretch * 0.7f);
            if (s <= 0.0005f) {
                resetScale();
                return;
            }
            if (Math.abs(dirY) >= Math.abs(dirX)) {
                view.setScaleX(1f);
                view.setScaleY(1f + s);
            } else {
                view.setScaleY(1f);
                view.setScaleX(1f + s);
            }
            scaleApplied = true;
        }

        /** Убирает геометрическое растяжение fallback-режима. */
        private void resetScale() {
            if (!scaleApplied) {
                return;
            }
            final View view = view();
            if (view != null) {
                view.setScaleX(1f);
                view.setScaleY(1f);
            }
            scaleApplied = false;
        }

        void removeEffect() {
            resetScale();
            final View view = view();
            if (Build.VERSION.SDK_INT >= 31 && view != null) {
                try {
                    view.setRenderEffect(null);
                } catch (Throwable ignore) {
                }
            }
            installed = null;
            installedRadius = -1f;
            if (state != null && Build.VERSION.SDK_INT >= 33) {
                Api33.resetState(this);
            }
        }
    }

    /**
     * Применяет растяжение к view. {@code dx/dy} — смещение за кадр в пикселях.
     * Нулевое движение плавно снимает эффект.
     */
    public static void applyToView(@Nullable View view, float dx, float dy) {
        applyToView(view, dx, dy, 1f, PROFILE_DEFAULT);
    }

    /**
     * @param amplitude 1 — полная сила, 0 — эффект снят; используется для плавного затухания
     * @param profile   {@link #PROFILE_DEFAULT} или {@link #PROFILE_LITE}
     */
    public static void applyToView(@Nullable View view, float dx, float dy, float amplitude, int profile) {
        applyInternal(view, dx, dy, amplitude, profile, false);
    }

    /**
     * Эффект для демо-превью в онбординге: показывается даже при выключенной настройке
     * и всегда в полном качестве — иначе первый экран «Что нового» мог бы оказаться пустым.
     */
    public static void applyPreview(@Nullable View view, float dx, float dy) {
        applyInternal(view, dx, dy, 0.9f, PROFILE_DEFAULT, true);
    }

    private static void applyInternal(@Nullable View view, float dx, float dy, float amplitude, int profile, boolean force) {
        if (view == null) {
            return;
        }
        if (!isSupported() || (!force && !SharedConfig.nkgramMotionBlurEnabled())) {
            clear(view);
            return;
        }

        // 0 после автотеста больше не выключает эффект совсем: работаем в самом экономном режиме
        final int quality = force ? 2 : Math.max(0, Math.min(2, SharedConfig.nkgram_motion_blur_quality));
        // Сила выше 1.5 только растягивает текстуру в никуда и роняет FPS — ограничиваем
        final float strength = force ? 1f : Math.max(0.2f, Math.min(1.5f, SharedConfig.nkgramMotionBlurStrength()));
        final float speed = (float) Math.hypot(dx, dy);
        final float fade = Math.max(0f, Math.min(1f, amplitude));

        final boolean lite = quality <= 1 || profile == PROFILE_LITE || strength >= 1.15f;
        final float maxPx = AndroidUtilities.dp(lite ? 18 : 26) * strength;
        // Чем больше длина на единицу скорости, тем заметнее растяжение, а не просто муть
        final float gain = lite ? 0.55f : 0.85f;

        /*
         * Мягкий разгон вместо прежнего жёсткого порога: при скорости ниже rampStart эффект
         * равен нулю, но растёт он непрерывно, поэтому на медленном скролле нет ступеньки
         * «только что было резко — и вот уже размыто».
         */
        final float rampStart = AndroidUtilities.dp(0.3f);
        final float rampEnd = AndroidUtilities.dp(3f);
        final float ramp = smoothStep(rampStart, rampEnd, speed);

        final float target = Math.min(maxPx, speed * gain * strength) * ramp * fade;

        final Node node = node(view);
        node.lite = lite;
        node.targetLength = target;
        if (speed > 0.01f) {
            node.targetDirX = dx / speed;
            node.targetDirY = dy / speed;
            if (!node.hasDirection) {
                // первый кадр — сразу правильное направление, без проворота из вертикали
                node.dirX = node.targetDirX;
                node.dirY = node.targetDirY;
                node.hasDirection = true;
            }
        }

        if (target <= 0.02f && node.length <= 0.02f) {
            node.removeEffect();
            return;
        }
        node.requestFrame();
    }

    /**
     * Насколько сильно тянем кадр по оси движения.
     * <p>
     * Шейдер магнифицирует кадр по оси в {@code 1 / (1 - s)} раз, поэтому s = 0.22 —
     * это уже примерно +28 % к длине: заметно и без «желе». Считается от уже сглаженной
     * длины, так что растяжение включается и гаснет вместе с размытием.
     */
    private static float stretchFor(float length) {
        final float mul = SharedConfig.nkgramMotionBlurStretch();
        if (mul <= 0.001f) {
            return 0f;
        }
        return Math.min(0.22f, length * 0.0028f * mul);
    }

    /**
     * Насколько разъезжаются каналы R и B вдоль вектора движения.
     * <p>
     * Величина нормирована на максимальную длину размытия: пока эффект только
     * разгорается, каймы почти нет, на полной скорости она максимальна. Потолок 1.6 —
     * выше веса крайних сэмплов уходят в ноль и на дорожке появляются полосы.
     */
    private static float chromaFor(float length) {
        final float mul = SharedConfig.nkgramMotionBlurChroma();
        if (mul <= 0.001f) {
            return 0f;
        }
        final float norm = Math.min(1f, length / AndroidUtilities.dp(24));
        return Math.min(1.6f, mul * norm);
    }

    private static float smoothStep(float edge0, float edge1, float x) {
        if (edge1 <= edge0) {
            return x >= edge1 ? 1f : 0f;
        }
        final float t = Math.max(0f, Math.min(1f, (x - edge0) / (edge1 - edge0)));
        return t * t * (3f - 2f * t);
    }

    /**
     * Мягко гасит эффект: длина уезжает к нулю по кривой затухания, а не обрывается.
     * Используется, когда палец отпущен или прокрутка остановилась.
     */
    public static void release(@Nullable View view) {
        if (view == null) {
            return;
        }
        final Node node = NODES.get(view);
        if (node == null) {
            clear(view);
            return;
        }
        node.targetLength = 0f;
        if (node.length <= 0.4f) {
            clear(view);
            return;
        }
        node.requestFrame();
    }

    /** Снимает эффект сразу. Безопасно вызывать на любой версии Android. */
    public static void clear(@Nullable View view) {
        if (view == null) {
            return;
        }
        // Node остаётся в карте: скомпилированный шейдер переживает detach/attach и
        // не компилируется заново при каждом входе в экран
        final Node node = NODES.get(view);
        if (node != null) {
            node.targetLength = 0f;
            node.length = 0f;
            node.lastFrameNanos = 0L;
            node.cancelFrame();
            node.removeEffect();
        }
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                view.setRenderEffect(null);
            } catch (Throwable ignore) {
            }
        }
    }

    /* ============================ Жесты ============================ */

    /**
     * Эффект для перетаскивания: палец движется медленнее флинга, поэтому смещение
     * за кадр усиливается. {@code emphasis} позволяет конкретному экрану сделать
     * растяжение чуть сильнее (1 — как у списков).
     */
    public static void applySwipe(@Nullable View view, float dx, float dy, float emphasis) {
        final float gain = 3.2f * Math.max(0.1f, Math.min(2f, emphasis));
        applyToView(view, dx * gain, dy * gain, 1f, PROFILE_DEFAULT);
    }

    public static void applySwipe(@Nullable View view, float dx, float dy) {
        applySwipe(view, dx, dy, 1f);
    }

    /**
     * Маленький помощник для экранов со свайпом: кормите его координатами пальца,
     * он сам считает смещение за кадр и плавно гасит эффект на отпускании.
     */
    public static final class SwipeTracker {
        private final View target;
        private final float emphasis;
        private float lastX;
        private float lastY;
        private boolean tracking;

        public SwipeTracker(@Nullable View target) {
            this(target, 1f);
        }

        public SwipeTracker(@Nullable View target, float emphasis) {
            this.target = target;
            this.emphasis = emphasis;
        }

        public void start(float x, float y) {
            lastX = x;
            lastY = y;
            tracking = true;
        }

        public void move(float x, float y) {
            if (!tracking) {
                start(x, y);
                return;
            }
            final float dx = x - lastX;
            final float dy = y - lastY;
            lastX = x;
            lastY = y;
            if (Math.abs(dx) > 0.01f || Math.abs(dy) > 0.01f) {
                applySwipe(target, dx, dy, emphasis);
            }
        }

        /** Отпустили: эффект догорает. */
        public void end() {
            tracking = false;
            release(target);
        }

        /** Жест отменён/экран уходит: снимаем сразу. */
        public void cancel() {
            tracking = false;
            clear(target);
        }
    }

    /* ============================ API 31+: RenderEffect ============================ */

    @RequiresApi(31)
    private static final class Api31 {
        static void apply(Node node, float length) {
            final View view = node.view();
            if (view == null) {
                return;
            }
            try {
                final float radius = Math.max(0.5f, length * 0.35f);
                if (node.installed != null && Math.abs(node.installedRadius - radius) < 0.3f) {
                    return;
                }
                final RenderEffect effect = RenderEffect.createBlurEffect(
                        radius, radius, Shader.TileMode.CLAMP);
                view.setRenderEffect(effect);
                node.installed = effect;
                node.installedRadius = radius;
            } catch (Throwable e) {
                node.removeEffect();
            }
        }
    }

    /* ============================ API 33+: AGSL ============================ */

    @RequiresApi(33)
    private static final class Api33 {
        private static boolean unavailable;

        /** Сброс закешированных uniform'ов: после {@code setRenderEffect(null)} их нужно слать заново. */
        static void resetState(Node node) {
            if (node.state instanceof State) {
                final State state = (State) node.state;
                state.hasUniforms = false;
                state.lastStretch = -1f;
            }
        }

        private static final class State {
            final RuntimeShader shader;
            final RenderEffect effect;
            boolean hasUniforms;
            float lastMotionX;
            float lastMotionY;
            float lastLength;
            float lastChroma = -1f;
            float lastStretch = -1f;
            float lastDirX = 2f;
            float lastDirY = 2f;
            int lastWidth = -1;
            int lastHeight = -1;

            State(String shaderSource) {
                this.shader = new RuntimeShader(shaderSource);
                this.effect = RenderEffect.createRuntimeShaderEffect(shader, "input");
            }
        }

        static boolean apply(Node node, float stretch) {
            if (unavailable) {
                return false;
            }
            final View view = node.view();
            if (view == null) {
                return false;
            }
            final int w = view.getWidth();
            final int h = view.getHeight();
            if (w <= 0 || h <= 0) {
                return false;
            }
            try {
                // шейдер (и его uniform'ы) у каждого view свой: иначе два одновременно
                // анимируемых экрана перезаписывали бы векторы друг друга
                if (node.state == null || node.stateLite != node.lite) {
                    node.state = new State(node.lite ? AGSL_SHADER_LITE : AGSL_SHADER_FULL);
                    node.stateLite = node.lite;
                    node.installed = null;
                }
                final State state = (State) node.state;
                final float motionX = node.dirX * node.length;
                final float motionY = node.dirY * node.length;
                final float chroma = chromaFor(node.length);
                // Лишние обновления uniform'ов тоже стоят денег — шлём только заметные изменения.
                if (!state.hasUniforms
                        || Math.abs(state.lastMotionX - motionX) > 0.2f
                        || Math.abs(state.lastMotionY - motionY) > 0.2f
                        || Math.abs(state.lastLength - node.length) > 0.2f
                        || Math.abs(state.lastChroma - chroma) > 0.02f) {
                    state.shader.setFloatUniform("uMotion", motionX, motionY);
                    state.shader.setFloatUniform("uLength", node.length);
                    state.shader.setFloatUniform("uChroma", chroma);
                    state.lastMotionX = motionX;
                    state.lastMotionY = motionY;
                    state.lastLength = node.length;
                    state.lastChroma = chroma;
                    state.hasUniforms = true;
                }
                if (Math.abs(state.lastStretch - stretch) > 0.0008f) {
                    state.shader.setFloatUniform("uStretch", stretch);
                    state.lastStretch = stretch;
                }
                if (state.lastWidth != w || state.lastHeight != h) {
                    state.shader.setFloatUniform("uSize", (float) w, (float) h);
                    state.shader.setFloatUniform("uCenter", w * 0.5f, h * 0.5f);
                    state.lastWidth = w;
                    state.lastHeight = h;
                }
                if (Math.abs(state.lastDirX - node.dirX) > 0.01f
                        || Math.abs(state.lastDirY - node.dirY) > 0.01f) {
                    state.shader.setFloatUniform("uDir", node.dirX, node.dirY);
                    state.lastDirX = node.dirX;
                    state.lastDirY = node.dirY;
                }
                if (node.installed != state.effect) {
                    view.setRenderEffect(state.effect);
                    node.installed = state.effect;
                    node.installedRadius = -1f;
                }
                agslActive = true;
                return true;
            } catch (Throwable e) {
                unavailable = true;
                agslActive = false;
                FileLog.e("NKgramMotionBlur: AGSL unavailable", e);
                return false;
            }
        }
    }

    /* ============================ Скролл списков ============================ */

    /**
     * Подключает эффект к списку. Контроллер сам снимает размытие при уходе списка
     * с экрана и возвращает его при следующем показе, поэтому эффект не теряется
     * после перехода в чат, в настройки и обратно.
     */
    public static Controller attach(@NonNull RecyclerListView listView) {
        final Controller controller = new Controller(listView, listView.getNkgramMotionBlurProfile());
        controller.attach();
        return controller;
    }

    public static final class Controller extends RecyclerView.OnScrollListener {
        private final RecyclerListView listView;
        private final Runnable stopRunnable;
        private final Runnable applyRunnable;
        private int profile;
        private boolean attached;
        private boolean listening;
        private boolean monitoring;
        private boolean frameScheduled;
        private int pendingDx;
        private int pendingDy;
        private long monitorStartNanos;
        private int monitorFrames;

        private final Choreographer.FrameCallback monitorCallback = new Choreographer.FrameCallback() {
            @Override
            public void doFrame(long frameTimeNanos) {
                if (!monitoring || !attached) {
                    return;
                }
                if (monitorStartNanos == 0) {
                    monitorStartNanos = frameTimeNanos;
                    monitorFrames = 0;
                }
                monitorFrames++;
                final long elapsed = frameTimeNanos - monitorStartNanos;
                if (elapsed >= 1_000_000_000L) {
                    final int fps = Math.round(monitorFrames * 1_000_000_000f / elapsed);
                    downgradeIfNeeded(fps);
                    monitorStartNanos = 0;
                    monitorFrames = 0;
                }
                if (monitoring) {
                    Choreographer.getInstance().postFrameCallback(this);
                }
            }
        };

        private Controller(RecyclerListView listView, int profile) {
            this.listView = listView;
            this.profile = profile;
            // Прокрутка встала: не снимаем эффект мгновенно, а даём ему догореть —
            // сглаживатель в NkgramMotionBlur доводит длину к нулю за ~110 мс.
            this.stopRunnable = () -> {
                pendingDx = 0;
                pendingDy = 0;
                frameScheduled = false;
                release(listView);
            };
            // Считаем сдвиг раз в кадр: на флинг onScrolled приходит несколько раз,
            // и без этого мы бы дёргали шейдер и RenderNode по нескольку раз на кадр.
            this.applyRunnable = () -> {
                frameScheduled = false;
                final int dx = pendingDx;
                final int dy = pendingDy;
                pendingDx = 0;
                pendingDy = 0;
                if (!attached || (dx == 0 && dy == 0)) {
                    return;
                }
                applyToView(listView, dx, dy, 1f, profile);
                listView.removeCallbacks(stopRunnable);
                listView.postDelayed(stopRunnable, 48);
                // В экономном режиме ниже уже некуда — не крутим лишние колбэки Choreographer.
                if (!monitoring && SharedConfig.nkgram_motion_blur_quality > 1) {
                    startMonitoring();
                }
            };
        }

        /** Профиль может измениться на лету (например, при переключении режима). */
        public void setProfile(int profile) {
            this.profile = profile;
        }

        /** Подписывается на прокрутку — вызывается при каждом появлении списка на экране. */
        public void attach() {
            if (attached) {
                return;
            }
            attached = true;
            if (!listening) {
                listView.addOnScrollListener(this);
                listening = true;
            }
            // старое размытие могло остаться с предыдущего показа
            clear(listView);
        }

        /** Снимает эффект и отписку, пока список не на экране. */
        public void detach() {
            if (!attached) {
                return;
            }
            attached = false;
            stopMonitoring();
            pendingDx = 0;
            pendingDy = 0;
            frameScheduled = false;
            listView.removeCallbacks(applyRunnable);
            listView.removeCallbacks(stopRunnable);
            clear(listView);
            if (listening) {
                listView.removeOnScrollListener(this);
                listening = false;
            }
        }

        @Override
        public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
            if (!attached || !SharedConfig.nkgramMotionBlurEnabled()) {
                return;
            }
            if (dx == 0 && dy == 0) {
                return;
            }
            pendingDx += dx;
            pendingDy += dy;
            if (!frameScheduled) {
                frameScheduled = true;
                listView.postOnAnimation(applyRunnable);
            }
        }

        private void startMonitoring() {
            monitoring = true;
            monitorStartNanos = 0;
            monitorFrames = 0;
            Choreographer.getInstance().postFrameCallback(monitorCallback);
        }

        private void stopMonitoring() {
            monitoring = false;
            Choreographer.getInstance().removeFrameCallback(monitorCallback);
        }

        private void downgradeIfNeeded(int fps) {
            if (fps <= 0) {
                return;
            }
            // Эффект больше не выключается насовсем: если FPS просел, переходим на экономный режим.
            if (fps < 40 && SharedConfig.nkgram_motion_blur_quality > 1) {
                SharedConfig.nkgram_motion_blur_quality = 1;
                SharedConfig.saveNkgramStyle();
            }
        }
    }

    /* ============================ Автотест FPS ============================ */

    public interface BenchmarkCallback {
        void onResult(int fps, int quality);
    }

    /** Один шаг тестовой прокрутки: возвращает смещение в пикселях. */
    public interface ScrollStep {
        float step();
    }

    private static boolean benchmarkRunning;

    public static boolean isBenchmarkRunning() {
        return benchmarkRunning;
    }

    /**
     * Прокручивает переданный view, замеряет реальные кадры через Choreographer
     * и подбирает качество эффекта. Результат сохраняется в SharedConfig.
     */
    public static void runBenchmark(@NonNull View target, @NonNull ScrollStep step,
                                    @Nullable BenchmarkCallback callback) {
        if (benchmarkRunning) {
            return;
        }
        benchmarkRunning = true;

        final int previousQuality = SharedConfig.nkgram_motion_blur_quality;
        final boolean previousEnabled = SharedConfig.nkgram_motion_blur;
        // Тест всегда меряет полный эффект, иначе после первого прогона он бы выключился.
        SharedConfig.nkgram_motion_blur = true;
        SharedConfig.nkgram_motion_blur_quality = 2;
        final int[] frames = {0};
        final long[] firstFrame = {0};
        final long durationNanos = 1_500_000_000L;

        final Choreographer.FrameCallback frameCallback = new Choreographer.FrameCallback() {
            @Override
            public void doFrame(long frameTimeNanos) {
                if (firstFrame[0] == 0) {
                    firstFrame[0] = frameTimeNanos;
                }
                frames[0]++;
                final float dy = step.step();
                applyToView(target, 0, dy);

                final long elapsed = frameTimeNanos - firstFrame[0];
                if (elapsed >= durationNanos) {
                    finishBenchmark(target, frames[0], elapsed, previousQuality, previousEnabled, callback);
                    return;
                }
                Choreographer.getInstance().postFrameCallback(this);
            }
        };
        Choreographer.getInstance().postFrameCallback(frameCallback);
    }

    private static void finishBenchmark(View target, int frames, long elapsedNanos,
                                        int previousQuality, boolean previousEnabled,
                                        @Nullable BenchmarkCallback callback) {
        final int fps = elapsedNanos <= 0 ? 0 : Math.round(frames * 1_000_000_000f / elapsedNanos);
        final int quality;
        if (!isSupported()) {
            quality = 0;
        } else if (fps >= 50) {
            quality = 2;
        } else {
            quality = 1;
        }
        SharedConfig.nkgram_motion_blur = previousEnabled;
        SharedConfig.nkgram_motion_blur_last_fps = fps;
        SharedConfig.nkgram_motion_blur_quality = quality;
        SharedConfig.saveNkgramStyle();
        clear(target);
        benchmarkRunning = false;

        FileLog.d("NKgramMotionBlur benchmark: " + fps + " fps, quality " + quality
                + " (was " + previousQuality + ")");
        if (callback != null) {
            callback.onResult(fps, quality);
        }
    }
}
