package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;

import org.telegram.tgnet.TLRPC;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NkgramBeat;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.Theme;

import java.util.Random;

/**
 * NKgram: светлячки на фоне списка чатов.
 * <p>
 * Поведение:
 * <ul>
 *     <li><b>играет музыка</b> — рой собирается в объёмную сферу и вращается;
 *     бас подбрасывает частицы у краёв вверх, а потом они падают обратно
 *     (пружина с затуханием), поэтому картинка «дышит» в такт;</li>
 *     <li><b>музыка остановилась</b> — все частицы плавно перестраиваются в силуэт
 *     стрелки-самолёта из логотипа NKgram (маска берётся из
 *     {@code drawable-nodpi/nkgram_logo.png} — там тёмная стрелка на цветном круге);</li>
 *     <li><b>переключили папку или пришло время реплики</b> — рой на пару секунд
 *     складывается в текст (см. {@link #showText}) и возвращается обратно.</li>
 * </ul>
 * <p>
 * Источник ритма — {@link NkgramBeat}: настоящий FFT из плеера, без микрофона.
 * Плеер отдаёт спектр ~8 раз в секунду, поэтому «резкость» удара делают
 * пружины внутри вьюхи: удар — это импульс, который живёт 150–250 мс.
 * <p>
 * Производительность: никаких аллокаций в {@code onDraw}, только круги в общий
 * Paint. Число частиц настраивается (NKgram → Эффекты) и дополнительно
 * ограничивается на слабых устройствах; если кадры всё равно тяжёлые,
 * вьюха сама снижает плотность роя.
 */
public class NkgramFirefliesView extends View {

    /* Размеры маски логотипа: по ней раскладываются цели частиц. */
    private static final int MASK_SIZE_PX = 220;

    /* Маска считается один раз на процесс: getPixel по 512×512 дорогой. */
    private static float[] sMaskX;
    private static float[] sMaskY;
    private static int sMaskCount;

    /* Поколение настроек: ползунки в NKgram → Эффекты меняют его, вьюхи перестраиваются. */
    private static int sGeneration;

    /** Настройки светлячков изменились: все живые вьюхи перечитают число частиц. */
    public static void invalidateSettings() {
        sGeneration++;
    }

    private final Random random = new Random(0x4E4B);

    private int capacity;
    private int activeCount;
    private int targetCount;

    /** Точка на сфере (единичный вектор) для режима «рой». */
    private float[] sx;
    private float[] sy;
    private float[] sz;
    /** Цель в пикселях (силуэт стрелки) для режима «логотип». */
    private float[] lx;
    private float[] ly;
    /**
     * Радиальный выброс под бит: смещение и скорость (в долях радиуса).
     * Раньше частицы прыгали вверх; теперь они расходятся во все стороны —
     * у каждой своё направление от центра сферы.
     */
    private float[] rOff;
    private float[] rVel;
    /** Сектор сферы, который отвечает за свою полосу спектра (0..5). */
    private byte[] band;
    /** Вес точки в текущей маске (яркость) — для «полутона» из светлячков. */
    private float[] maskW;
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nebulaPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /*
     * Точки рисуем пачками через drawPoints: одна кисть — слой по глубине.
     * Так можно позволить себе 10 000 светлячков вместо 1 000 кружков на кадр.
     */
    private final Paint nearPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint midPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint farPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bloomPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** Буферы координат для drawPoints (по два float на точку). */
    private float[] bufNear;
    private float[] bufMid;
    private float[] bufFar;
    private Shader dotShader;

    /*
     * Таблица перспективы: вместо деления на каждую частицу (до 50 000 в кадре)
     * берём готовое значение по квантованному z. Деление — самая дорогая операция
     * в горячем цикле, здесь она осталась только при сборке таблицы.
     */
    private static final int PERSP_LUT_SIZE = 256;
    private final float[] perspLut = new float[PERSP_LUT_SIZE + 1];

    /* Переиспользуемые буферы маски: не аллоцируем на каждый трек. */
    private static final int MASK_MAX_POINTS = 32000;
    private int[] maskPixels;
    private float[] maskPx;
    private float[] maskPy;
    private float[] maskPw;
    private final float[] bandTargets = new float[6];

    /* Цветная обложка: рой красится прямо из картинки трека. */
    private Bitmap coverBitmap;
    private Shader coverShader;
    private int coverShaderW;
    private int coverShaderH;
    private boolean coverShaderActive;
    private final Matrix coverMatrix = new Matrix();

    private Shader bgShader;
    private Shader nebulaShaderA;
    private Shader nebulaShaderB;
    private int cachedWidth;
    private int cachedHeight;
    private boolean cachedDark = true;

    /** 0 — сфера, 1 — маска. */
    private float logoMix = 1f;

    /* Какая маска сейчас разложена по точкам. */
    private static final int MASK_COVER = 1;
    private static final int MASK_ARTIST = 2;
    private static final int MASK_LOGO = 3;
    /** NKgram: временная форма — название папки, реплика или фигура. */
    private static final int MASK_FORM = 4;
    private int currentMask = MASK_LOGO;

    /*
     * NKgram: временная форма из частиц.
     *
     * Пока formActive, рой держит форму даже под музыку, а потом возвращается
     * к тому, что было: логотип без музыки или сфера с битом.
     */
    private boolean formActive;
    private long formStartNs;
    private long formDurationMs = 2400L;
    /* Тот же текст не переписываем дважды за один жест (клик по вкладке + анимация). */
    private String lastTextValue;
    private long lastTextNs;

    /*
     * NKgram: плавный переход между формами.
     *
     * Цели маски (lx/ly) меняются мгновенно, поэтому у каждой частицы есть своя
     * текущая точка maskCx/maskCy: рой не щёлкает в новую форму, а «плывёт» к ней.
     * Скорость у частиц разная (maskRate), поэтому форма собирается волной.
     */
    private float[] maskCx;
    private float[] maskCy;
    private float[] maskRate;
    private boolean maskEaseMoving;

    /* Фигуры, в которые рой собирается в случайный момент. */
    private static final int SHAPE_RING = 0;
    private static final int SHAPE_HEART = 1;
    private static final int SHAPE_STAR = 2;
    private static final int SHAPE_SPIRAL = 3;
    private static final int SHAPE_CROSS = 4;
    private static final int SHAPE_MOON = 5;
    private static final int SHAPE_TRIANGLE = 6;
    private static final int SHAPE_WAVE = 7;
    private static final int SHAPE_COUNT = 8;

    /*
     * NKgram: реплики и фигуры роя. Раз в 40–90 секунд светлячки на пару секунд
     * складываются то в короткий вопрос, то в фигуру. Пока список листают —
     * молчим и сдвигаем таймер: подсказки не должны лезть под руку.
     */
    private static final long PHRASE_MIN_DELAY_MS = 40_000L;
    private static final long PHRASE_MAX_DELAY_MS = 90_000L;
    private static final long PHRASE_SHOW_MS = 2600L;
    private static final long SHAPE_SHOW_MS = 3200L;
    private static final String[] PHRASES = new String[]{
            "думскролишь?", "может, хватит?", "ещё листаешь?", "я тут, вообще-то",
            "сколько можно?", "пора спать?", "выдохни", "ты как?", "воды?",
            "смотришь чаты?", "а музыка была лучше", "просто помолчим?"
    };
    private long nextFormNs;
    private int lastPhraseIndex = -1;
    private int lastShape = -1;

    /* Интро трека: обложка → имя исполнителя → сфера. */
    private static final float COVER_SECONDS = 5.0f;
    private static final float ARTIST_SECONDS = 5.0f;
    /** Сколько ждём обложку, прежде чем перейти к имени (поток качается постепенно). */
    private static final float COVER_WAIT_SECONDS = 4.0f;
    private long lastCoverAttemptNs;
    private long introTrackId;
    private long introStartNs;
    private int introPhase;
    private boolean introCoverApplied;
    private boolean introArtistApplied;
    /** Маска для текущей стадии интро готова к показу. */
    private boolean introMaskReady;
    private float pulse;
    private float smoothEnergy;
    private float lastBass;
    private int lastFrameId = -1;
    private long lastFrameNs;
    private long startNs;
    private float time;
    private float rotateAngle;
    private float synthClock;
    private long lastFftFrameNs;

    private float avgFrameMs = 16f;
    private int degradedSteps;
    private int seenGeneration;
    /** Доля частиц, которую рисуем (адаптивное качество). */
    private float qualityScale = 1f;
    /** Сколько частиц рисуем в текущем кадре. */
    private int frameCount;
    /** Есть ли сейчас активная анимация (иначе рисуем редким тиком). */
    private boolean animationActive = true;
    /** Пока список чатов скроллится, рой не пересчитываем — плавность важнее. */
    private boolean scrollPaused;
    private boolean beatRetained;

    private static final int[] PALETTE_DARK = new int[]{
            0xFF6EA8FF, 0xFF5B8CFF, 0xFF8B7BFF, 0xFF9B6BFF, 0xFF7C9DFF, 0xFFB08CFF
    };
    private static final int[] PALETTE_LIGHT = new int[]{
            0xFF3B6FE0, 0xFF3F5FD8, 0xFF6A4FD0, 0xFF7A4BC8, 0xFF4A72D8, 0xFF6D4FC4
    };

    public NkgramFirefliesView(Context context) {
        super(context);
        setWillNotDraw(false);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        final Paint[] dots = new Paint[]{nearPaint, midPaint, farPaint, bloomPaint};
        for (Paint p : dots) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
        }
        // Таблица перспективы для горячего цикла отрисовки.
        for (int i = 0; i <= PERSP_LUT_SIZE; i++) {
            final float z = -1f + 2f * i / PERSP_LUT_SIZE;
            perspLut[i] = 1f / (1.42f + z * 0.42f);
        }
        maskPx = new float[MASK_MAX_POINTS];
        maskPy = new float[MASK_MAX_POINTS];
        maskPw = new float[MASK_MAX_POINTS];
    }

    /* ============================ Жизненный цикл ============================ */

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // Держим шину бита только пока окно на экране: в фоне FFT не нужен.
        setBeatRetained(getWindowVisibility() == VISIBLE);
        startNs = System.nanoTime();
        lastFrameNs = 0;
        lastFrameId = -1;
        postInvalidateOnAnimation();
    }

    @Override
    protected void onDetachedFromWindow() {
        setBeatRetained(false);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        setBeatRetained(visibility == VISIBLE);
        if (visibility == VISIBLE) {
            // Анимация останавливается, когда окно уходит в фон; возвращаемся —
            // запускаем её снова, иначе рой «замерзает» после разблокировки экрана.
            postInvalidateOnAnimation();
        }
    }

    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        // Метод появился в Android 7.0: на более старых системах его никто не зовёт.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            super.onVisibilityAggregated(isVisible);
        }
        if (isVisible) {
            /*
             * Слой вернулся на экран (закрыли настройки, вернулись из другого
             * фрагмента) — будим рой: без этого он оставался на последнем кадре,
             * и новые настройки (в т.ч. число светлячков) применялись только
             * после перезапуска приложения.
             */
            lastFrameNs = 0;
            postInvalidateOnAnimation();
        }
    }

    private void setBeatRetained(boolean retain) {
        if (retain == beatRetained) {
            return;
        }
        beatRetained = retain;
        if (retain) {
            NkgramBeat.retain();
        } else {
            NkgramBeat.release();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        cachedWidth = w;
        cachedHeight = h;
        bgShader = null;
        nebulaShaderA = null;
        nebulaShaderB = null;
        dotShader = null;
        rebuildParticles();
    }

    /* ============================ Частицы ============================ */

    private void rebuildParticles() {
        final int count = resolveCount();
        if (capacity < count) {
            capacity = count;
            sx = new float[capacity];
            sy = new float[capacity];
            sz = new float[capacity];
            lx = new float[capacity];
            ly = new float[capacity];
            rOff = new float[capacity];
            rVel = new float[capacity];
            band = new byte[capacity];
            maskW = new float[capacity];
            maskCx = new float[capacity];
            maskCy = new float[capacity];
            maskRate = new float[capacity];
            bufNear = new float[capacity * 2];
            bufMid = new float[capacity * 2];
            bufFar = new float[capacity * 2];
        }
        activeCount = count;
        targetCount = count;

        // Равномерное распределение по сфере: важна площадь, а не угол, иначе
        // полюса получаются плотнее экватора и шар выглядит «плюшкой».
        for (int i = 0; i < capacity; i++) {
            final float u = random.nextFloat() * 2f - 1f;
            final float theta = random.nextFloat() * (float) (Math.PI * 2);
            final float r = (float) Math.sqrt(Math.max(0f, 1f - u * u));
            sx[i] = r * (float) Math.cos(theta);
            sy[i] = u;
            sz[i] = r * (float) Math.sin(theta);
            rOff[i] = 0f;
            rVel[i] = 0f;
            /*
             * Каждая частица привязана к своей полосе спектра по азимуту:
             * шесть секторов сферы отвечают за шесть частотных полос (от баса
             * к верху). Когда играет музыка, одни секторы выпирают сильнее —
             * сфера «дышит» не однородно, а по частотам.
             */
            band[i] = (byte) Math.max(0, Math.min(5, (int) ((theta / (Math.PI * 2)) * 6f)));
            // Разная скорость перетекания: форма собирается волной, а не разом.
            maskRate[i] = 0.55f + random.nextFloat() * 0.9f;
        }
        // Маска логотипа — состояние «музыка не играет». После пересборки (смена размера
        // или настроек) интро трека запустится заново на ближайшем кадре.
        introTrackId = 0L;
        introPhase = 0;
        // Старые точки масок больше не совпадают с новыми массивами — форму отменяем.
        formActive = false;
        nextFormNs = 0L;
        setMaskLogo();
        syncMaskEase();
    }

    /** Сколько частиц реально рисуем: настройка с потолком по классу устройства. */
    private int resolveCount() {
        int count = SharedConfig.nkgram_fireflies_count;
        if (count <= 0) {
            count = 2400;
        }
        final int performanceClass = SharedConfig.getDevicePerformanceClass();
        if (performanceClass == SharedConfig.PERFORMANCE_CLASS_LOW) {
            // Слабое железо: 240 частиц — уже комфортный потолок, много меньше нагрузки на CPU/GPU.
            count = Math.min(count, 240);
        } else if (performanceClass == SharedConfig.PERFORMANCE_CLASS_AVERAGE) {
            count = Math.min(count, 1200);
        } else {
            // Даже на флагманах 50 000 — это уже не играбельно; 12 000 визуально не отличить.
            count = Math.min(count, 12000);
        }
        return Math.max(220, Math.min(50000, count));
    }

    /*
     * ============================ Маски-картинки ============================
     * Один и тот же механизм собирает частицы в любую картинку: силуэт логотипа,
     * обложку трека и имя исполнителя. Маска — это набор точек в диапазоне
     * [-0.5, 0.5] плюс вес (яркость), чтобы точки потом разложить по слоям
     * и получить «полутон» из светлячков.
     */

    /** Раскладывает частицы по точкам маски. */
    private void applyMaskPoints(float[] px, float[] py, float[] pw, int count) {
        if (px == null || py == null || count <= 0) {
            return;
        }
        for (int i = 0; i < capacity; i++) {
            final int index = random.nextInt(count);
            // Небольшой разброс, чтобы точки не слипались в «пиксели» маски.
            lx[i] = px[index] + (random.nextFloat() - 0.5f) * 0.005f;
            ly[i] = py[index] + (random.nextFloat() - 0.5f) * 0.005f;
            maskW[i] = pw == null ? 1f : pw[index];
        }
        startMaskEase();
    }

    /** Новая форма: точки «плывут» к цели, а не прыгают одним кадром. */
    private void startMaskEase() {
        maskEaseMoving = true;
        if (maskCx == null || maskCy == null || lx == null || ly == null) {
            return;
        }
        /*
         * Частицы за пределами рисуемого диапазона не анимируем: сразу ставим
         * их на место, иначе при возврате плотности они вылезут из старой формы.
         */
        final int from = Math.min(capacity, Math.max(0, frameCount));
        for (int i = from; i < capacity; i++) {
            maskCx[i] = lx[i];
            maskCy[i] = ly[i];
        }
    }

    /** Копирует цели в текущие точки без анимации (после пересборки роя). */
    private void syncMaskEase() {
        if (maskCx == null || maskCy == null || lx == null || ly == null) {
            return;
        }
        System.arraycopy(lx, 0, maskCx, 0, capacity);
        System.arraycopy(ly, 0, maskCy, 0, capacity);
        maskEaseMoving = false;
    }

    /** Плавно подтягивает точки формы: у каждой частицы своя скорость. */
    private void updateMaskEase(float dt) {
        if (!maskEaseMoving || maskCx == null || maskCy == null || lx == null || ly == null) {
            return;
        }
        final float base = Math.min(1f, dt * 5.2f);
        boolean moving = false;
        final int limit = Math.min(frameCount, capacity);
        for (int i = 0; i < limit; i++) {
            final float dx = lx[i] - maskCx[i];
            final float dy = ly[i] - maskCy[i];
            if (dx > 0.0005f || dx < -0.0005f || dy > 0.0005f || dy < -0.0005f) {
                moving = true;
            }
            final float k = base * maskRate[i];
            maskCx[i] += dx * k;
            maskCy[i] += dy * k;
        }
        maskEaseMoving = moving;
    }

    /**
     * Маска из картинки: берём светлые пиксели, тёмный фон пропускаем.
     * Так обложка и текст читаются как россыпь точек, а не как прямоугольник.
     */
    private boolean applyMaskFromBitmap(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) {
            return false;
        }
        final int w = bitmap.getWidth();
        final int h = bitmap.getHeight();
        if (w <= 0 || h <= 0) {
            return false;
        }
        // Буферы переиспользуем: маска строится на каждый трек, мусор не нужен.
        final int need = w * h;
        if (maskPixels == null || maskPixels.length < need) {
            maskPixels = new int[need];
        }
        final int[] pixels = maskPixels;
        try {
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
        } catch (Throwable e) {
            return false;
        }
        final float cx = w * 0.5f;
        final float cy = h * 0.5f;
        final float normalizer = Math.max(w, h);
        final int maxPoints = Math.min(MASK_MAX_POINTS, need);
        /*
         * Шаг выборки: чтобы не обрезать картинку по краю и не вылезти за буфер,
         * берём точки равномерно по всей площади, а не первые N подряд.
         */
        final int step = Math.max(1, (int) Math.ceil(Math.sqrt(need / (double) maxPoints)));
        final float[] px = maskPx;
        final float[] py = maskPy;
        final float[] pw = maskPw;
        int count = 0;
        for (int y = 0; y < h; y += step) {
            final int rowOffset = y * w;
            for (int x = 0; x < w; x += step) {
                final int color = pixels[rowOffset + x];
                final int alpha = color >>> 24;
                if (alpha < 40) {
                    continue;
                }
                final int r = (color >> 16) & 0xFF;
                final int g = (color >> 8) & 0xFF;
                final int b = color & 0xFF;
                final float weight = ((0.299f * r + 0.587f * g + 0.114f * b) / 255f) * (alpha / 255f);
                if (weight < 0.06f) {
                    // совсем чёрные участки пропускаем, остальное — в точки
                    continue;
                }
                px[count] = (x - cx) / normalizer;
                py[count] = (y - cy) / normalizer;
                pw[count] = Math.min(1f, 0.22f + weight);
                count++;
                if (count >= maxPoints) {
                    break;
                }
            }
            if (count >= maxPoints) {
                break;
            }
        }
        if (count < 24) {
            return false;
        }
        applyMaskPoints(px, py, pw, count);
        return true;
    }

    /** Маска из текста: рисуем имя исполнителя на прозрачном фоне и берём точки. */
    private boolean applyMaskFromText(String text) {
        if (text == null) {
            return false;
        }
        String value = text.trim();
        if (value.length() == 0) {
            return false;
        }
        final int targetW = 420;
        final int targetH = 140;
        Bitmap bitmap = null;
        try {
            bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888);
            final Canvas canvas = new Canvas(bitmap);
            final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(0xFFFFFFFF);
            paint.setTypeface(AndroidUtilities.bold());
            paint.setTextAlign(Paint.Align.LEFT);
            float textSize = 104f;
            paint.setTextSize(textSize);
            final float maxWidth = targetW * 0.94f;
            final float measured = paint.measureText(value);
            if (measured > maxWidth) {
                textSize *= maxWidth / measured;
                paint.setTextSize(textSize);
            }
            String drawn = value;
            while (drawn.length() > 1 && paint.measureText(drawn) > maxWidth) {
                drawn = drawn.substring(0, drawn.length() - 1);
            }
            if (!drawn.equals(value)) {
                drawn = drawn + "…";
            }
            final Paint.FontMetrics fm = paint.getFontMetrics();
            final float baseline = targetH / 2f - (fm.ascent + fm.descent) / 2f;
            final float left = (targetW - paint.measureText(drawn)) / 2f;
            canvas.drawText(drawn, left, baseline, paint);
        } catch (Throwable e) {
            if (bitmap != null) {
                bitmap.recycle();
            }
            return false;
        }
        final boolean result = applyMaskFromBitmap(bitmap);
        bitmap.recycle();
        return result;
    }

    /** Маска логотипа: силуэт стрелки из nkgram_logo. */
    private void setMaskLogo() {
        if (lx == null || ly == null) {
            return;
        }
        ensureLogoMask();
        if (sMaskX == null || sMaskY == null || sMaskCount <= 0) {
            return;
        }
        applyMaskPoints(sMaskX, sMaskY, null, sMaskCount);
        currentMask = MASK_LOGO;
    }

    /** Один раз на процесс достаём из логотипа координаты тёмного силуэта. */
    private void ensureLogoMask() {
        if (sMaskCount > 0) {
            return;
        }
        float[] maskX = null;
        float[] maskY = null;
        int maskCount = 0;
        Bitmap bitmap = null;
        try {
            final BitmapFactory.Options options = new BitmapFactory.Options();
            options.inScaled = false;
            bitmap = BitmapFactory.decodeResource(getResources(), R.drawable.nkgram_logo, options);
            if (bitmap != null) {
                final int w = bitmap.getWidth();
                final int h = bitmap.getHeight();
                final int step = Math.max(1, w / MASK_SIZE_PX);
                final int[] pixels = new int[w * h];
                bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
                final int capacityGuess = (w / step) * (h / step);
                maskX = new float[capacityGuess];
                maskY = new float[capacityGuess];
                final float cx = w * 0.5f;
                final float cy = h * 0.5f;
                final float normalizer = Math.max(w, h);
                for (int y = 0; y < h; y += step) {
                    final int rowOffset = y * w;
                    for (int x = 0; x < w; x += step) {
                        final int color = pixels[rowOffset + x];
                        if ((color >>> 24) < 160) {
                            continue;
                        }
                        final int r = (color >> 16) & 0xFF;
                        final int g = (color >> 8) & 0xFF;
                        final int b = color & 0xFF;
                        // Стрелка почти чёрная, круг — насыщенный синий/фиолетовый.
                        if (r + g + b > 190) {
                            continue;
                        }
                        if (maskCount >= maskX.length) {
                            break;
                        }
                        maskX[maskCount] = (x - cx) / normalizer;
                        maskY[maskCount] = (y - cy) / normalizer;
                        maskCount++;
                    }
                }
            }
        } catch (Throwable ignore) {
            // без маски покажем сферу — эффект всё равно работает
        } finally {
            if (bitmap != null) {
                bitmap.recycle();
            }
        }

        if (maskCount < 24) {
            // Аварийный вариант: кольцо по кругу, чтобы не остаться без цели.
            maskX = new float[64];
            maskY = new float[64];
            for (int i = 0; i < 64; i++) {
                final double a = i / 64.0 * Math.PI * 2;
                maskX[i] = (float) Math.cos(a) * 0.32f;
                maskY[i] = (float) Math.sin(a) * 0.32f;
            }
            maskCount = 64;
        }
        sMaskX = maskX;
        sMaskY = maskY;
        sMaskCount = maskCount;
    }

    /* ============================ Рисование ============================ */

    @Override
    protected void onDraw(Canvas canvas) {
        final int w = getWidth();
        final int h = getHeight();
        if (w <= 0 || h <= 0 || !SharedConfig.nkgram_fireflies) {
            return;
        }
        /*
         * Число светлячков меняется ползунком на ходу: сверяем и поколение настроек,
         * и само число частиц. Без сверки числа рой иногда ждал перезапуска.
         */
        final int desiredCount = resolveCount();
        if (sx == null || activeCount <= 0) {
            rebuildParticles();
            seenGeneration = sGeneration;
        } else if (seenGeneration != sGeneration || activeCount != desiredCount) {
            seenGeneration = sGeneration;
            degradedSteps = 0;
            rebuildParticles();
        }

        /*
         * Если слой уехал вместе с фрагментом (открытие чата, переход на другой экран),
         * кадры не тратим: рой всё равно не виден.
         */
        final View parent = getParent() instanceof View ? (View) getParent() : null;
        if (parent != null && (parent.getAlpha() < 0.05f || Math.abs(parent.getTranslationX()) > 1f)) {
            return;
        }
        final boolean paused = scrollPaused;

        final boolean dark = Theme.isCurrentThemeDark();
        if (bgShader == null || cachedWidth != w || cachedHeight != h || cachedDark != dark) {
            cachedWidth = w;
            cachedHeight = h;
            cachedDark = dark;
            buildBackgroundShaders(w, h, dark);
        }

        // Сколько частиц рисуем в этом кадре: качество адаптивное, без дорогой пересборки.
        frameCount = Math.max(300, Math.min(2500, (int) (activeCount * qualityScale)));

        if (!paused) {
            final long now = System.nanoTime();
            final float dt = lastFrameNs == 0 ? 0.016f : Math.min(0.05f, (now - lastFrameNs) / 1_000_000_000f);
            lastFrameNs = now;
            time += dt;
            updateRandomForms(now);
            updateSimulation(dt, now);
        }

        // 1. Космос: один вертикальный градиент — самый дешёвый вариант заливки.
        canvas.drawRect(0, 0, w, h, bgPaint);

        // 2. Светлячки.
        drawParticles(canvas, w, h, dark);

        /*
         * 3. Следующий кадр. Стоящая маска (логотип, обложка, имя) не требует 60 fps:
         * редкий тик только чтобы поймать старт музыки — это главная экономия.
         * Тяжёлые кадры сбрасываем к ~30 fps.
         */
        if (!paused && isShown() && getVisibility() == VISIBLE && getWindowVisibility() == VISIBLE) {
            // Светлячкам хватает 30 fps: это вдвое меньше нагрузки, чем 60 fps,
            // а рой всё равно выглядит плавно.
            if (!animationActive) {
                postInvalidateDelayed(450);
            } else {
                final int performanceClass = SharedConfig.getDevicePerformanceClass();
                final long delay;
                if (performanceClass == SharedConfig.PERFORMANCE_CLASS_LOW) {
                    delay = 50;
                } else if (performanceClass == SharedConfig.PERFORMANCE_CLASS_AVERAGE) {
                    delay = avgFrameMs > 20f ? 50 : 33;
                } else {
                    delay = avgFrameMs > 22f ? 50 : 33;
                }
                postInvalidateDelayed(delay);
            }
        }
    }

    private void buildBackgroundShaders(int w, int h, boolean dark) {
        buildDotShader(w, dark);
        if (dark) {
            bgPaint.setShader(bgShader = new LinearGradient(
                    0, 0, 0, h,
                    new int[]{0xFF080A14, 0xFF10101F, 0xFF1A1030},
                    new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP));
            nebulaShaderA = new RadialGradient(0, 0, 1f,
                    new int[]{0x335B8CFF, 0x00000000}, null, Shader.TileMode.CLAMP);
            nebulaShaderB = new RadialGradient(0, 0, 1f,
                    new int[]{0x339B6BFF, 0x00000000}, null, Shader.TileMode.CLAMP);
        } else {
            // Светлая тема: молочный «космос». Тёмный текст строк чатов остаётся читаемым,
            // поэтому здесь не глубокая чернота, а светлая лаванда.
            bgPaint.setShader(bgShader = new LinearGradient(
                    0, 0, 0, h,
                    new int[]{0xFFF7F5FF, 0xFFEFEAFF, 0xFFE6E9FF},
                    new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP));
            nebulaShaderA = new RadialGradient(0, 0, 1f,
                    new int[]{0x2A6EA8FF, 0x00000000}, null, Shader.TileMode.CLAMP);
            nebulaShaderB = new RadialGradient(0, 0, 1f,
                    new int[]{0x269B6BFF, 0x00000000}, null, Shader.TileMode.CLAMP);
        }
    }

    private void updateSimulation(float dt, long now) {
        final boolean playing = NkgramBeat.isPlaying();
        updateIntro(now, playing);
        updateFormMask(now);

        final float energy = playing ? NkgramBeat.getEnergy() : 0f;
        final float bass = playing ? NkgramBeat.getBass() : 0f;
        smoothEnergy += (energy - smoothEnergy) * Math.min(1f, dt * 5.5f);

        /*
         * Режимы:
         *  — временная форма (папка/реплика/фигура) — всегда;
         *  — не играет: частицы в логотипе;
         *  — начало трека: сначала обложка, затем имя исполнителя;
         *  — дальше: сфера под бит.
         */
        final boolean maskMode = formActive || !playing || (introPhase != 0 && introMaskReady);
        if (!formActive && !playing && currentMask != MASK_LOGO) {
            setMaskLogo();
        }
        final float mixTarget = maskMode ? 1f : 0f;
        logoMix += (mixTarget - logoMix) * Math.min(1f, dt * (maskMode ? 2.4f : 1.9f));
        // Пока форма собирается или рассыпается, точки должны «плыть», а не щёлкать.
        updateMaskEase(dt);
        // Активная анимация только когда рой живой: стоящая маска рисуется редким тиком.
        animationActive = formActive || maskEaseMoving || playing || logoMix < 0.995f;

        if (playing) {
            final int frameId = NkgramBeat.getFrameId();
            if (frameId != lastFrameId) {
                lastFrameId = frameId;
                lastFftFrameNs = now;
                // Удар — это заметный рост баса относительно предыдущего кадра спектра.
                if (bass > 0.18f && bass > lastBass * 1.12f + 0.03f) {
                    pulse = Math.min(1f, 0.45f + bass);
                    kickParticles();
                }
                lastBass = bass;
            } else if (lastFftFrameNs > 0 && now - lastFftFrameNs > 600_000_000L) {
                // Спектр почему-то не приходит (буферизация, другой рендерер) — держим
                // ритм синтетически, чтобы рой не «умирал» на глазах.
                synthClock += dt;
                if (synthClock > 0.5f) {
                    synthClock = 0f;
                    pulse = Math.max(pulse, 0.55f);
                    kickParticles();
                }
            }
        } else {
            lastFrameId = -1;
            lastBass = 0f;
            synthClock = 0f;
        }

        // Импульс живёт ~150–250 мс: резко вверх, мягко вниз.
        pulse *= Math.max(0f, 1f - dt * 6.5f);
        rotateAngle += dt * (0.22f + smoothEnergy * 1.15f);

        /*
         * Радиальные волны по секторам частот.
         * Шесть секторов сферы привязаны к шести полосам спектра: бас выпирает
         * свою сторону, верх — свою. Удар (kickParticles) даёт импульс сразу всем
         * направлениям, поэтому рой расходится во все стороны, а не только вверх.
         */
        final float intensity = SharedConfig.nkgram_fireflies_intensity <= 0 ? 1f : SharedConfig.nkgram_fireflies_intensity;

        /*
         * Частотные цели считаем один раз на кадр (6 значений), а не на частицу:
         * при 50 000 частиц это экономит 50 000 вызовов и чтений массива.
         */
        if (playing) {
            final float amp = (0.30f + 0.55f * pulse) * intensity;
            for (int b = 0; b < 6; b++) {
                bandTargets[b] = NkgramBeat.getBand(b) * amp;
            }
        } else {
            for (int b = 0; b < 6; b++) {
                bandTargets[b] = 0f;
            }
        }

        /*
         * Пока на экране маска (обложка, имя, логотип), волны не нужны — значения
         * и так погашены. Пропускаем весь цикл: в интро трека это основная экономия.
         */
        if (maskMode && logoMix > 0.985f) {
            return;
        }

        final float stiffness = 46f;
        final float damping = 8.5f;
        final float dampenOff = Math.max(0f, 1f - dt * 7f);
        final float dampenVel = Math.max(0f, 1f - dt * 9f);
        final boolean fadeOut = logoMix > 0.5f;
        for (int i = 0; i < frameCount; i++) {
            final float target = bandTargets[band[i] & 0xFF];
            rVel[i] += (target - rOff[i]) * stiffness * dt - rVel[i] * damping * dt;
            rOff[i] += rVel[i] * dt;
            if (rOff[i] > 1.05f) {
                rOff[i] = 1.05f;
                rVel[i] = -Math.abs(rVel[i]) * 0.25f;
            } else if (rOff[i] < -0.30f) {
                rOff[i] = -0.30f;
                rVel[i] = Math.abs(rVel[i]) * 0.25f;
            }
            if (fadeOut) {
                rOff[i] *= dampenOff;
                rVel[i] *= dampenVel;
            }
        }
    }

    /**
     * Интро трека: сфера → имя исполнителя → сфера.
     * Обложку не показываем.
     */
    private void updateIntro(long now, boolean playing) {
        // Пока рой держит форму, интро не трогаем: иначе оно перепишет маску
        // (lx/ly общие) и форма оборвётся на середине.
        if (formActive) {
            return;
        }
        final MediaController mediaController = MediaController.getInstance();
        final MessageObject playingMessage = mediaController.getPlayingMessageObject();

        if (!playing) {
            introPhase = 0;
            return;
        }
        if (playingMessage == null || !playingMessage.isMusic()) {
            introPhase = 0;
            return;
        }

        final long trackId = (((long) playingMessage.getId()) << 22) ^ playingMessage.getDialogId();
        if (trackId != introTrackId) {
            introTrackId = trackId;
            introStartNs = now;
            introPhase = 1;
            introArtistApplied = false;
            introMaskReady = false;
        }
        if (introPhase == 0) {
            return;
        }

        final float seconds = (now - introStartNs) / 1_000_000_000f;
        if (introPhase == 1) {
            // Первые секунды — просто сфера.
            if (seconds >= COVER_WAIT_SECONDS) {
                introPhase = 2;
                introStartNs = now;
            }
        } else if (introPhase == 2) {
            if (!introArtistApplied) {
                introArtistApplied = true;
                if (applyMaskFromText(playingMessage.getMusicAuthor())) {
                    currentMask = MASK_ARTIST;
                    introMaskReady = true;
                } else {
                    introPhase = 0;
                    introMaskReady = false;
                    return;
                }
            }
            if (seconds >= ARTIST_SECONDS) {
                introPhase = 0;
                introMaskReady = false;
            }
        }
    }

    /**
     * NKgram: рой на несколько секунд складывается в текст — название папки при
     * свайпе или реплику-вопрос. Если точек в тексте слишком мало, ничего не
     * меняем: лучше логотип, чем пустая россыпь.
     */
    public void showText(CharSequence text, long durationMs) {
        if (text == null || text.length() == 0 || !SharedConfig.nkgram_fireflies) {
            return;
        }
        if (lx == null || ly == null) {
            // Раскладки ещё не было: писать маску некуда, переживём без текста.
            return;
        }
        final String value = text.toString();
        final long now = System.nanoTime();
        if (value.equals(lastTextValue) && now - lastTextNs < 400_000_000L) {
            // Клик по вкладке и анимация страницы зовут showText дважды подряд.
            return;
        }
        if (!applyMaskFromText(value)) {
            return;
        }
        lastTextValue = value;
        lastTextNs = now;
        startForm(durationMs);
    }

    /**
     * NKgram: рой собирается в случайную фигуру (кольцо, сердце, звезда, спираль,
     * плюс, месяц, треугольник, волна). Точки те же, что у текста и логотипа, —
     * поэтому форма так же плавно перетекает из текущей.
     */
    public void showShape(long durationMs) {
        if (!SharedConfig.nkgram_fireflies || lx == null || ly == null) {
            return;
        }
        int shape = random.nextInt(SHAPE_COUNT);
        if (SHAPE_COUNT > 1 && shape == lastShape) {
            shape = (shape + 1) % SHAPE_COUNT;
        }
        if (!applyShapeMask(shape)) {
            return;
        }
        lastShape = shape;
        startForm(durationMs);
    }

    /** Включает показ формы: она держится при любом режиме и плавно перетекает. */
    private void startForm(long durationMs) {
        formActive = true;
        formStartNs = System.nanoTime();
        formDurationMs = Math.max(900L, Math.min(6000L, durationMs <= 0 ? 2400L : durationMs));
        currentMask = MASK_FORM;
        // Интро трека подождёт, пока рой не вернётся к сфере/логотипу.
        introMaskReady = false;
        scheduleNextForm(formStartNs);
        postInvalidateOnAnimation();
    }

    /** Форма отжила своё — возвращаемся к тому, что было до неё. */
    private void updateFormMask(long now) {
        if (!formActive || now - formStartNs < formDurationMs * 1_000_000L) {
            return;
        }
        formActive = false;
        if (!NkgramBeat.isPlaying()) {
            setMaskLogo();
            return;
        }
        /*
         * Интро трека один в один не восстановить (его маска перезаписана формой),
         * поэтому возвращаемся к сфере — рой и так живёт в ней под музыку.
         * currentMask оставляем «форменным»: когда музыка остановится, рой сам
         * переложит точки в логотип (проверка «не играет и маска не логотип»).
         */
        introMaskReady = false;
        introPhase = 0;
    }

    private void scheduleNextForm(long now) {
        final float t = random.nextFloat();
        nextFormNs = now + (long) ((PHRASE_MIN_DELAY_MS
                + t * (PHRASE_MAX_DELAY_MS - PHRASE_MIN_DELAY_MS)) * 1_000_000L);
    }

    /** Случайный момент: раз в 40–90 с рой пишет реплику или собирает фигуру. */
    private void updateRandomForms(long now) {
        if (!SharedConfig.nkgram_fireflies || formActive || scrollPaused) {
            return;
        }
        if (nextFormNs == 0L) {
            scheduleNextForm(now);
            return;
        }
        if (now < nextFormNs) {
            return;
        }
        // Таймер сдвигаем сразу: даже если форма не получится, цикл не зациклится.
        scheduleNextForm(now);
        if (random.nextBoolean()) {
            int index = random.nextInt(PHRASES.length);
            if (PHRASES.length > 1 && index == lastPhraseIndex) {
                index = (index + 1) % PHRASES.length;
            }
            lastPhraseIndex = index;
            showText(PHRASES[index], PHRASE_SHOW_MS);
        } else {
            showShape(SHAPE_SHOW_MS);
        }
    }

    /**
     * Фигура из частиц: процедурные точки в диапазоне [-0.5, 0.5].
     * Маска-картинка здесь не нужна — фигуры дешёвые и не требуют ресурсов.
     */
    private boolean applyShapeMask(int shape) {
        final float[] px = maskPx;
        final float[] py = maskPy;
        if (px == null || py == null) {
            return false;
        }
        int count = 0;
        switch (shape) {
            case SHAPE_RING: {
                final int n = 1000;
                for (int i = 0; i < n; i++) {
                    final double t = random.nextDouble() * Math.PI * 2;
                    final float r = 0.36f + random.nextFloat() * 0.06f;
                    px[i] = (float) Math.cos(t) * r;
                    py[i] = (float) Math.sin(t) * r;
                }
                count = n;
                break;
            }
            case SHAPE_HEART: {
                final int n = 1200;
                for (int i = 0; i < n; i++) {
                    final double t = random.nextDouble() * Math.PI * 2;
                    final double s = Math.sin(t);
                    final float x = (float) (16.0 * s * s * s) / 36f;
                    final float y = (float) (13.0 * Math.cos(t) - 5.0 * Math.cos(2 * t)
                            - 2.0 * Math.cos(3 * t) - Math.cos(4 * t)) / 36f;
                    px[i] = x;
                    py[i] = -y - 0.06f;
                }
                count = n;
                break;
            }
            case SHAPE_STAR: {
                final int spikes = 5;
                final int n = 1300;
                final int vertices = spikes * 2;
                final float[] vx = new float[vertices];
                final float[] vy = new float[vertices];
                for (int i = 0; i < vertices; i++) {
                    final double a = -Math.PI / 2 + i * Math.PI / spikes;
                    final float r = (i % 2 == 0) ? 0.47f : 0.19f;
                    vx[i] = (float) Math.cos(a) * r;
                    vy[i] = (float) Math.sin(a) * r;
                }
                for (int i = 0; i < n; i++) {
                    final int edge = random.nextInt(vertices);
                    final int next = (edge + 1) % vertices;
                    final float k = random.nextFloat();
                    px[i] = vx[edge] + (vx[next] - vx[edge]) * k;
                    py[i] = vy[edge] + (vy[next] - vy[edge]) * k;
                }
                count = n;
                break;
            }
            case SHAPE_SPIRAL: {
                final int n = 1100;
                for (int i = 0; i < n; i++) {
                    final float k = i / (float) n;
                    final double t = k * Math.PI * 4.2;
                    final float r = 0.05f + k * 0.41f;
                    px[i] = (float) Math.cos(t) * r;
                    py[i] = (float) Math.sin(t) * r;
                }
                count = n;
                break;
            }
            case SHAPE_CROSS: {
                final int n = 1000;
                for (int i = 0; i < n; i++) {
                    if (random.nextBoolean()) {
                        px[i] = (random.nextFloat() * 2f - 1f) * 0.45f;
                        py[i] = (random.nextFloat() * 2f - 1f) * 0.13f;
                    } else {
                        px[i] = (random.nextFloat() * 2f - 1f) * 0.13f;
                        py[i] = (random.nextFloat() * 2f - 1f) * 0.45f;
                    }
                }
                count = n;
                break;
            }
            case SHAPE_MOON: {
                final int n = 1100;
                int written = 0;
                int guard = 0;
                while (written < n && guard < n * 20) {
                    guard++;
                    final float x = random.nextFloat() - 0.5f;
                    final float y = random.nextFloat() - 0.5f;
                    if (x * x + y * y > 0.2116f) {
                        continue;
                    }
                    final float dx = x - 0.20f;
                    if (dx * dx + y * y < 0.1764f) {
                        continue;
                    }
                    px[written] = x;
                    py[written] = y;
                    written++;
                }
                count = written;
                break;
            }
            case SHAPE_TRIANGLE: {
                final int n = 1000;
                final float[] vx = new float[]{0f, 0.47f, -0.47f};
                final float[] vy = new float[]{-0.44f, 0.33f, 0.33f};
                for (int i = 0; i < n; i++) {
                    final int edge = random.nextInt(3);
                    final int next = (edge + 1) % 3;
                    final float k = random.nextFloat();
                    px[i] = vx[edge] + (vx[next] - vx[edge]) * k;
                    py[i] = vy[edge] + (vy[next] - vy[edge]) * k;
                }
                count = n;
                break;
            }
            case SHAPE_WAVE: {
                final int n = 1100;
                for (int i = 0; i < n; i++) {
                    final float x = (random.nextFloat() * 2f - 1f) * 0.47f;
                    final float y = (float) Math.sin(x * 11f) * 0.16f;
                    px[i] = x;
                    py[i] = y + (random.nextFloat() - 0.5f) * 0.03f;
                }
                count = n;
                break;
            }
            default:
                return false;
        }
        if (count < 24) {
            return false;
        }
        applyMaskPoints(px, py, null, count);
        return true;
    }

    /** Обложка трека в виде маски: из тегов, а если их нет — миниатюра документа из кэша. */
    private boolean applyCoverMask(MediaController mediaController) {
        Bitmap source = null;
        boolean temporary = false;
        try {
            final org.telegram.messenger.audioinfo.AudioInfo info = mediaController.getAudioInfo();
            final Bitmap tagged = info != null ? info.getCover() : null;
            if (tagged != null && !tagged.isRecycled()) {
                source = tagged;
            }
        } catch (Throwable ignore) {
        }

        if (source == null) {
            /*
             * Частый случай для потокового файла: обложки в тегах ещё нет, зато плеер
             * уже показывает миниатюру документа. Берём её прямо из кэша на диске.
             */
            try {
                final MessageObject message = mediaController.getPlayingMessageObject();
                final TLRPC.Document document = message != null ? message.getDocument() : null;
                if (document != null) {
                    final TLRPC.PhotoSize thumb = FileLoader.getClosestPhotoSizeWithSize(document.thumbs, 320);
                    if (thumb != null) {
                        final java.io.File file = FileLoader.getInstance(message.currentAccount).getPathToAttach(thumb, true);
                        if (file != null && file.exists() && file.length() > 0) {
                            source = BitmapFactory.decodeFile(file.getAbsolutePath());
                            temporary = source != null;
                        }
                    }
                }
            } catch (Throwable ignore) {
            }
        }

        if (source == null) {
            return false;
        }

        Bitmap own = null;
        try {
            final Bitmap scaled = Bitmap.createScaledBitmap(source, 168, 168, true);
            own = scaled == source ? source.copy(Bitmap.Config.ARGB_8888, false) : scaled;
        } catch (Throwable e) {
            own = null;
        } finally {
            if (temporary && source != null && !source.isRecycled()) {
                source.recycle();
            }
        }
        if (own == null) {
            return false;
        }

        final boolean ok = applyMaskFromBitmap(own);
        if (ok) {
            /*
             * Держим уменьшенную копию: по ней строится цветной шейдер, и светлячки
             * собираются в обложку в её настоящих цветах, а не в синем градиенте.
             */
            if (coverBitmap != null && coverBitmap != own && !coverBitmap.isRecycled()) {
                coverBitmap.recycle();
            }
            coverBitmap = own;
            coverShader = null;
        } else if (!own.isRecycled()) {
            own.recycle();
        }
        return ok;
    }

    /**
     * Удар: каждая частица получает импульс наружу по своему направлению —
     * рой расходится во все стороны, а не только вверх.
     */
    private void kickParticles() {
        final float intensity = SharedConfig.nkgram_fireflies_intensity <= 0 ? 1f : Math.min(1.6f, SharedConfig.nkgram_fireflies_intensity);
        for (int i = 0; i < frameCount; i++) {
            final float random01 = random.nextFloat();
            rVel[i] += (1.5f + 1.9f * random01) * (0.45f + pulse) * intensity;
        }
        pulse = Math.max(pulse, 0.4f);
    }

    private void drawParticles(Canvas canvas, int w, int h, boolean dark) {
        final float cx = w * 0.5f;
        final float cy = h * 0.46f;
        final float baseR = Math.min(w, h) * 0.30f;
        final float intensity = SharedConfig.nkgram_fireflies_intensity <= 0 ? 1f : Math.min(1.6f, SharedConfig.nkgram_fireflies_intensity);
        final float radius = baseR * (1f + 0.10f * smoothEnergy + 0.16f * pulse * intensity);
        final float logoScale = Math.min(w, h) * 0.86f;
        final float mix = logoMix;
        // Текущие (сглаженные) точки формы: переход виден, а не щёлкает.
        final float[] mx = maskCx != null ? maskCx : lx;
        final float[] my = maskCy != null ? maskCy : ly;
        final float cosA = (float) Math.cos(rotateAngle);
        final float sinA = (float) Math.sin(rotateAngle);
        final float dotRadius = Math.max(dp(1.0f), Math.min(dp(2.6f), w / 380f));

        /*
         * Три слоя по глубине и один общий блик. Цвет — горизонтальный градиент
         * (тот же, что у логотипа: синий → фиолетовый), поэтому каждая точка сама
         * получает свой оттенок без переключения цвета на каждую частицу.
         */
        nearPaint.setStrokeWidth(dotRadius * 1.5f);
        midPaint.setStrokeWidth(dotRadius * 1.15f);
        farPaint.setStrokeWidth(dotRadius * 0.85f);
        bloomPaint.setStrokeWidth(dotRadius * 3.6f);

        /*
         * Цвет: на стадии обложки точки красятся настоящими цветами картинки трека,
         * в остальных режимах — сине-фиолетовым градиентом.
         */
        final boolean wantCoverShader = currentMask == MASK_COVER && mix > 0.55f
                && coverBitmap != null && !coverBitmap.isRecycled();
        if (wantCoverShader) {
            if (coverShader == null || coverShaderW != w || coverShaderH != h) {
                coverShader = buildCoverShader(w, h, cx, cy);
            }
            if (coverShader != null && !coverShaderActive) {
                nearPaint.setShader(coverShader);
                midPaint.setShader(coverShader);
                farPaint.setShader(coverShader);
                bloomPaint.setShader(coverShader);
                nearPaint.setAlpha(255);
                midPaint.setAlpha(235);
                farPaint.setAlpha(170);
                bloomPaint.setAlpha(40);
                coverShaderActive = true;
            }
        } else if (coverShaderActive) {
            applyDotShader();
        }

        final float[] bn = bufNear;
        final float[] bm = bufMid;
        final float[] bf = bufFar;
        int near = 0;
        int mid = 0;
        int far = 0;

        for (int i = 0; i < frameCount; i++) {
            // Положение на сфере с поворотом вокруг вертикальной оси.
            final float x3 = cosA * sx[i] + sinA * sz[i];
            final float z3 = -sinA * sx[i] + cosA * sz[i];
            final float y3 = sy[i];
            final float persp = perspLut[perspIndex(z3)];
            final float rr = radius * (1f + rOff[i] * (1f - mix));
            final float sphereX = cx + x3 * rr * persp * 1.22f;
            final float sphereY = cy + y3 * rr * persp * 1.22f;

            final float logoX = cx + mx[i] * logoScale;
            final float logoY = cy + my[i] * logoScale;

            final float x = sphereX + (logoX - sphereX) * mix;
            final float y = sphereY + (logoY - sphereY) * mix;

            if (mix > 0.5f) {
                /*
                 * В режиме маски слой выбирает не глубина, а яркость точки:
                 * так обложка и текст получают настоящий «полутон» из огоньков.
                 */
                final float weight = maskW[i];
                if (weight > 0.62f) {
                    if (near + 1 < bn.length) {
                        bn[near] = x;
                        bn[near + 1] = y;
                        near += 2;
                    }
                } else if (weight > 0.30f) {
                    if (mid + 1 < bm.length) {
                        bm[mid] = x;
                        bm[mid + 1] = y;
                        mid += 2;
                    }
                } else if (far + 1 < bf.length) {
                    bf[far] = x;
                    bf[far + 1] = y;
                    far += 2;
                }
                continue;
            }

            final float depth = 0.5f + 0.5f * (0.5f + 0.5f * z3);
            if (depth > 0.70f) {
                if (near + 1 < bn.length) {
                    bn[near] = x;
                    bn[near + 1] = y;
                    near += 2;
                }
            } else if (depth > 0.40f) {
                if (mid + 1 < bm.length) {
                    bm[mid] = x;
                    bm[mid + 1] = y;
                    mid += 2;
                }
            } else {
                if (far + 1 < bf.length) {
                    bf[far] = x;
                    bf[far + 1] = y;
                    far += 2;
                }
            }
        }

        if (far > 1) {
            canvas.drawPoints(bf, 0, far, farPaint);
        }
        if (mid > 1) {
            canvas.drawPoints(bm, 0, mid, midPaint);
        }
        if (near > 1) {
            canvas.drawPoints(bn, 0, near, nearPaint);
            // Свечение только на высоком качестве — это второй проход по всему буферу.
        }
    }

    /** Индекс в таблице перспективы по z в диапазоне -1..1. */
    private static int perspIndex(float z3) {
        int index = (int) ((z3 + 1f) * (PERSP_LUT_SIZE * 0.5f));
        if (index < 0) {
            return 0;
        }
        return index > PERSP_LUT_SIZE ? PERSP_LUT_SIZE : index;
    }

    /** Градиент точек: синий → фиолетовый, как у логотипа. */
    private void buildDotShader(int w, boolean dark) {
        final int[] colors = dark
                ? new int[]{0xFF4C8DFF, 0xFF6FA8FF, 0xFF9B6BFF, 0xFFB98CFF}
                : new int[]{0xFF2F62D8, 0xFF3F5FD8, 0xFF6A4FD0, 0xFF8A4BC8};
        dotShader = new LinearGradient(0, 0, w, 0, colors, null, Shader.TileMode.CLAMP);
        applyDotShader();
    }

    /** Ставит на кисти точек обычный градиент (и снимает цветной шейдер обложки). */
    private void applyDotShader() {
        if (dotShader == null) {
            return;
        }
        nearPaint.setShader(dotShader);
        midPaint.setShader(dotShader);
        farPaint.setShader(dotShader);
        bloomPaint.setShader(dotShader);
        nearPaint.setAlpha(255);
        midPaint.setAlpha(205);
        farPaint.setAlpha(120);
        bloomPaint.setAlpha(38);
        coverShaderActive = false;
    }

    /** Шейдер обложки: картинка трека растягивается ровно на область силуэта. */
    private Shader buildCoverShader(int w, int h, float cx, float cy) {
        if (coverBitmap == null || coverBitmap.isRecycled()) {
            return null;
        }
        try {
            final BitmapShader shader = new BitmapShader(coverBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            final float side = Math.min(w, h) * 0.86f;
            coverMatrix.reset();
            coverMatrix.setTranslate(cx - side * 0.5f, cy - side * 0.5f);
            coverMatrix.postScale(side / coverBitmap.getWidth(), side / coverBitmap.getHeight());
            shader.setLocalMatrix(coverMatrix);
            coverShaderW = w;
            coverShaderH = h;
            return shader;
        } catch (Throwable e) {
            return null;
        }
    }

    /* ============================ Адаптивность ============================ */

    /**
     * Адаптивное качество: вместо дорогой пересборки массива частиц просто
     * снижаем долю рисуемых — это мгновенно и без просадок кадра.
     */
    public void onFrameTimeReported(float frameMs) {
        avgFrameMs += (frameMs - avgFrameMs) * 0.08f;
        if (avgFrameMs > 22f && qualityScale > 0.20f) {
            qualityScale -= 0.12f;
            if (qualityScale < 0.20f) {
                qualityScale = 0.20f;
            }
        } else if (avgFrameMs < 14f && qualityScale < 1f) {
            qualityScale = Math.min(1f, qualityScale + 0.02f);
        }
    }

    private float dp(float value) {
        return AndroidUtilities.dpf2(value);
    }

    /**
     * NKgram: пауза анимации на время скролла списка чатов. Последний кадр
     * остаётся на экране, поэтому визуально ничего не прыгает, а кадры не тратятся.
     */
    public void setScrollPaused(boolean paused) {
        if (scrollPaused == paused) {
            return;
        }
        scrollPaused = paused;
        if (!paused) {
            lastFrameNs = 0;
            // Реплика не должна вылезти сразу после того, как список отпустили.
            scheduleNextForm(System.nanoTime());
            postInvalidateOnAnimation();
        }
    }
}
