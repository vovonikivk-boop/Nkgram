package org.telegram.ui.Components.glass;

import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewParent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatBackgroundDrawable;
import org.telegram.ui.Components.MotionBackgroundDrawable;
import org.telegram.ui.Components.SizeNotifierFrameLayout;

import java.lang.ref.WeakReference;
import java.util.Locale;

/**
 * NKgram: матовое стекло в пузырях сообщений.
 * <p>
 * Работает так же, как стекло нижней панели ({@code blur3}/{@code GlassEngine}): берёт тот же источник —
 * обои чата ({@link SizeNotifierFrameLayout#getBackgroundImage()} / {@link Theme#getCachedWallpaperNonBlocking()}),
 * размывает его тем же нативным блюром, что и {@code WallpaperBitmapProvider}, и рисует результат строго по
 * {@link Path} пузыря, поэтому форма и хвостик сохраняются.
 * <p>
 * Сверху накладываются тонировка, мягкий блик и кромка в духе {@code GlassRim} (светлая сверху, тёмная снизу).
 */
public final class NkgramBubbleGlass {

    private NkgramBubbleGlass() {}

    public static final String KEY_ENABLED = "nkgram_bubble_glass";
    public static final String KEY_BLUR = "nkgram_bubble_glass_blur";
    public static final String KEY_STRENGTH = "nkgram_bubble_glass_strength";
    public static final String KEY_TINT = "nkgram_bubble_glass_tint";

    public static final boolean DEFAULT_ENABLED = true;
    /** Сила размытия в dp. */
    public static final float DEFAULT_BLUR = 14f;
    /** Насколько стекло вытесняет заливку пузыря, 0..1. */
    public static final float DEFAULT_STRENGTH = 0.6f;

    public static final int TINT_TRANSPARENT = 0x00FFFFFF;
    public static final int DEFAULT_TINT = TINT_TRANSPARENT;

    /** Готовые тонировки: прозрачная, фиолетовая, синяя, розовая, изумрудная, тёмная. */
    public static final String[] TINT_NAMES = {
        "Прозрачный", "Фиолетовый", "Синий", "Розовый", "Изумрудный", "Тёмный"
    };
    public static final int[] TINT_COLORS = {
        0x00FFFFFF, 0x668E5BFF, 0x663D8BFF, 0x66FF5FA2, 0x6632D583, 0x55202A3A
    };

    private static final float CAPTURE_MAX_SIDE = 512f;
    /**
     * Для «живых» обоев (анимация градиента, параллакс от гироскопа) снимок пересобирается постоянно,
     * поэтому он мельче — иначе каждый кадр стоил бы слишком дорого.
     */
    private static final float CAPTURE_MAX_SIDE_ANIMATED = 288f;
    /** Как часто пересобирать размытие для живых обоев. ~25 кадров/с, для размытого фона этого достаточно. */
    private static final long ANIMATED_REFRESH_MS = 40L;
    private static final float TINT_MIN_FACTOR = 0.35f;

    /* ============================ Settings ============================ */

    private static SharedPreferences prefs() {
        return MessagesController.getGlobalMainSettings();
    }

    /**
     * Стекло на пузырях — самостоятельный эффект: пресет оформления (в том числе Material 3)
     * его не отключает. Раньше здесь стояла проверка на {@code nkgram_material3}, из-за которой
     * включённое в «Эффектах» размытие молча переставало рисоваться под сообщениями.
     */
    public static boolean isEnabled(@NonNull SharedPreferences prefs) {
        return prefs.getBoolean(KEY_ENABLED, DEFAULT_ENABLED);
    }

    public static boolean isEnabled() {
        return isEnabled(prefs());
    }

    /** Стекло включено и реально что-то рисует (сила > 0). */
    public static boolean isActive() {
        final SharedPreferences prefs = prefs();
        return isEnabled(prefs) && bubbleFillScale(prefs) < 0.999f;
    }

    public static float getBlur(@NonNull SharedPreferences prefs) {
        return Math.max(0f, prefs.getFloat(KEY_BLUR, DEFAULT_BLUR));
    }

    public static float getStrength(@NonNull SharedPreferences prefs) {
        return clamp01(prefs.getFloat(KEY_STRENGTH, DEFAULT_STRENGTH));
    }

    public static int getTint(@NonNull SharedPreferences prefs) {
        return prefs.getInt(KEY_TINT, DEFAULT_TINT);
    }

    public static int getTintIndex(@NonNull SharedPreferences prefs) {
        final int tint = getTint(prefs);
        for (int i = 0; i < TINT_COLORS.length; i++) {
            if (TINT_COLORS[i] == tint) {
                return i;
            }
        }
        return 0;
    }

    public static String getTintName(@NonNull SharedPreferences prefs) {
        return TINT_NAMES[getTintIndex(prefs)];
    }

    /**
     * Насколько плотной остаётся обычная заливка пузыря: 1 — как в теме, меньше — стекло видно сильнее.
     * Используется в {@code ChatMessageCell}, чтобы фон пузыря не перекрывал размытие.
     */
    public static float bubbleFillScale(@NonNull SharedPreferences prefs) {
        if (!isEnabled(prefs)) {
            return 1f;
        }
        final float strength = getStrength(prefs);
        // даже на максимуме заливка остаётся ~40%: текст не «плывёт» на тёмных обоях
        return 1f - 0.6f * strength;
    }

    /* ============================ Drawing ============================ */

    /** Рисует стекло пузыря: обои под ним, размытые и подкрашенные, строго внутри {@code path}. */
    public static void draw(@NonNull Canvas canvas, @NonNull View host, @NonNull Path path, float alpha) {
        if (alpha <= 0f || path.isEmpty()) {
            return;
        }
        final SharedPreferences prefs = prefs();
        if (!isEnabled(prefs)) {
            return;
        }
        // сила стекла нулевая — рисовать нечего, не трогаем кэш размытия
        if (bubbleFillScale(prefs) >= 0.999f) {
            return;
        }
        drawInternal(canvas, host, path, alpha, false,
            getBlur(prefs), getStrength(prefs), getTint(prefs));
    }

    /** Превью для настроек: тот же эффект, но размытие растянуто на сам образец пузыря. */
    public static void drawPreview(@NonNull Canvas canvas, @NonNull View host, @NonNull Path path, float alpha) {
        if (alpha <= 0f || path.isEmpty()) {
            return;
        }
        final SharedPreferences prefs = prefs();
        drawInternal(canvas, host, path, alpha, true,
            getBlur(prefs), getStrength(prefs), getTint(prefs));
    }

    private static void drawInternal(
        @NonNull Canvas canvas, @NonNull View host, @NonNull Path path, float alpha, boolean stretch,
        float blurDp, float strength, int tint
    ) {
        final Geometry geometry = resolveGeometry(host, stretch);
        if (!stretch && !geometry.fromChatView) {
            // стекло — часть чата: вне чата (превью темы, редактор) не подмешиваем чужие обои
            return;
        }
        final Bitmap bitmap = ensureBlurredBitmap(geometry, blurDp);

        final RectF bounds = tmpBounds;
        path.computeBounds(bounds, true);
        if (bounds.isEmpty()) {
            return;
        }

        final int save = canvas.save();
        canvas.clipPath(path);

        final int layerAlpha = Math.round(255 * clamp01(alpha));

        if (bitmap != null && !bitmap.isRecycled()) {
            final Matrix matrix = bitmapMatrix;
            matrix.reset();
            if (stretch || geometry.width <= 0 || geometry.height <= 0) {
                tmpSrc.set(0, 0, bitmap.getWidth(), bitmap.getHeight());
                matrix.setRectToRect(tmpSrc, bounds, Matrix.ScaleToFit.FILL);
            } else {
                matrix.setScale(
                    geometry.width / (float) bitmap.getWidth(),
                    geometry.height / (float) bitmap.getHeight());
                matrix.postTranslate(geometry.originX, geometry.originY);
            }

            bitmapPaint.setColorFilter(obtainSaturationFilter(strength));
            bitmapPaint.setAlpha(layerAlpha);
            // матрица копируется в команду отрисовки: соседние пузыри не влияют друг на друга
            canvas.drawBitmap(bitmap, matrix, bitmapPaint);
        } else {
            // обоев нет (или их не удалось захватить): мягкая демо-подложка, чтобы стекло было видно
            fillPaint.setShader(demoShader(bounds));
            fillPaint.setAlpha(layerAlpha);
            canvas.drawRect(bounds, fillPaint);
            fillPaint.setShader(null);
        }

        // тонировка
        final float tintFactor = TINT_MIN_FACTOR + (1f - TINT_MIN_FACTOR) * strength;
        final int tintAlpha = Math.round(Color.alpha(tint) * tintFactor * clamp01(alpha));
        if (tintAlpha > 0) {
            tintPaint.setShader(null);
            tintPaint.setColor(tint);
            tintPaint.setAlpha(tintAlpha);
            canvas.drawRect(bounds, tintPaint);
        }

        // мягкий блик сверху — «матовость»
        sheenPaint.setShader(obtainSheenShader(bounds));
        sheenPaint.setAlpha(Math.round(210 * clamp01(alpha)));
        canvas.drawRect(bounds, sheenPaint);

        // кромка: светлая сверху, тёмная снизу (как GlassRim), всегда по контуру пузыря с хвостиком
        rimPaint.setShader(obtainRimShader(bounds));
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(AndroidUtilities.dpf2(1.15f));
        rimPaint.setAlpha(Math.round(255 * clamp01(alpha)));
        canvas.drawPath(path, rimPaint);

        canvas.restoreToCount(save);

        // === NKgram: живые обои (анимация градиента / параллакс) — стекло обязано обновляться каждый кадр,
        // иначе под пузырями висит «замороженный» снимок фона.
        // Перерисовываем именно ячейку: display-list родителя кэшируется отдельно от детей,
        // и invalidate() на контейнере чата НЕ перерисовывает содержимое пузырей ===
        if (!stretch && geometry.fromChatView && geometry.liveBackdrop && host.isShown()) {
            host.postInvalidateOnAnimation();
        }
    }

    /* ============================ Geometry ============================ */

    private static final class Geometry {
        Drawable wallpaper;
        int width;
        int height;
        float originX;
        float originY;
        boolean fromChatView;
        /** Чат-контейнер, который нужно перерисовывать, пока обои живые. */
        SizeNotifierFrameLayout chatView;
        /** Обои меняются сами: анимация градиента, параллакс от гироскопа, анимация темы. */
        boolean liveBackdrop;
    }

    private static final Geometry tmpGeometry = new Geometry();

    private static Geometry resolveGeometry(View host, boolean stretch) {
        final Geometry g = tmpGeometry;
        g.wallpaper = null;
        g.width = g.height = 0;
        g.originX = g.originY = 0;
        g.fromChatView = false;
        g.chatView = null;
        g.liveBackdrop = false;

        if (!stretch) {
            // ближайший контейнер чата, у которого реально есть обойный drawable
            View current = host;
            while (current != null) {
                if (current instanceof SizeNotifierFrameLayout) {
                    final SizeNotifierFrameLayout chatView = (SizeNotifierFrameLayout) current;
                    final Drawable background = chatView.getBackgroundImage();
                    if (background != null && chatView.getWidth() > 0 && chatView.getHeight() > 0) {
                        g.wallpaper = background;
                        g.fromChatView = true;
                        g.chatView = chatView;
                        g.liveBackdrop = isDynamicBackdrop(background);
                        g.width = chatView.getWidth();
                        g.height = chatView.getHeight();
                        final int[] hostLocation = tmpLocation;
                        final int[] chatLocation = tmpLocation2;
                        host.getLocationInWindow(hostLocation);
                        chatView.getLocationInWindow(chatLocation);
                        // (0,0) обоев в локальных координатах канвы ячейки
                        g.originX = chatLocation[0] - hostLocation[0];
                        g.originY = chatLocation[1] - hostLocation[1];
                        return g;
                    }
                }
                final ViewParent parent = current.getParent();
                current = parent instanceof View ? (View) parent : null;
            }
        }

        g.wallpaper = Theme.getCachedWallpaperNonBlocking();
        if (g.wallpaper == null) {
            return g;
        }

        final Rect wallpaperBounds = tmpRect;
        g.wallpaper.copyBounds(wallpaperBounds);
        if (wallpaperBounds.width() > 0 && wallpaperBounds.height() > 0) {
            g.width = wallpaperBounds.width();
            g.height = wallpaperBounds.height();
        }

        if (g.width <= 0 || g.height <= 0) {
            // у источника нет границ (например, ещё не привязан к вьюхе): берём размер окна
            final View root = host.getRootView();
            if (root != null && root.getWidth() > 0 && root.getHeight() > 0) {
                g.width = root.getWidth();
                g.height = root.getHeight();
            }
        }

        if (!stretch) {
            final View root = host.getRootView();
            if (root != null && root.getWidth() > 0 && root.getHeight() > 0) {
                if (g.width <= 0 || g.height <= 0) {
                    g.width = root.getWidth();
                    g.height = root.getHeight();
                }
                final int[] hostLocation = tmpLocation;
                final int[] rootLocation = tmpLocation2;
                host.getLocationInWindow(hostLocation);
                root.getLocationInWindow(rootLocation);
                g.originX = rootLocation[0] - hostLocation[0];
                g.originY = rootLocation[1] - hostLocation[1];
            }
        }
        return g;
    }

    /* ============================ Blurred wallpaper cache ============================ */

    private static Bitmap blurredBitmap;
    private static WeakReference<Drawable> blurredSource;
    private static int blurredWidth;
    private static int blurredHeight;
    private static int blurredRadiusKey = Integer.MIN_VALUE;
    private static int blurredThemeGeneration;
    private static boolean blurredDynamic;
    private static long blurredFrameTime;

    /**
     * Кэш размытых обоев.
     * <p>
     * Важно: источник рисуется <b>с его текущими границами</b> — так в снимок попадают параллакс от
     * гироскопа и текущий кадр анимированного градиента. Раньше границы принудительно сбрасывались в
     * {@code (0, 0, w, h)}, из-за чего стекло под пузырями «замирало», пока настоящий фон под ним двигался.
     */
    @Nullable
    private static Bitmap ensureBlurredBitmap(Geometry geometry, float blurDp) {
        final Drawable wallpaper = geometry.wallpaper;
        if (wallpaper == null) {
            return null;
        }

        int captureWidth = geometry.width;
        int captureHeight = geometry.height;
        if (captureWidth <= 0 || captureHeight <= 0) {
            wallpaper.copyBounds(tmpRect);
            if (!tmpRect.isEmpty()) {
                captureWidth = tmpRect.width();
                captureHeight = tmpRect.height();
            }
        }
        if (captureWidth <= 0 || captureHeight <= 0) {
            return null;
        }

        // ключ квантуем по 1dp: перетаскивание ползунка не должно пересобирать блюр на каждый пиксель
        final int radiusKey = Math.round(blurDp);
        final int themeGeneration = Theme.getThemeGenerationId();
        final Drawable cachedSource = blurredSource != null ? blurredSource.get() : null;
        final boolean themeStale = blurredThemeGeneration != themeGeneration && !Theme.isAnimatingColor();
        final boolean dynamic = geometry.liveBackdrop || Theme.isAnimatingColor();
        final long now = SystemClock.elapsedRealtime();

        if (blurredBitmap != null && !blurredBitmap.isRecycled()
            && cachedSource == wallpaper
            && blurredWidth == captureWidth && blurredHeight == captureHeight
            && blurredRadiusKey == radiusKey
            && blurredDynamic == dynamic
            && !themeStale
            && !(dynamic && now - blurredFrameTime >= ANIMATED_REFRESH_MS)) {
            return blurredBitmap;
        }

        final float maxSide = dynamic ? CAPTURE_MAX_SIDE_ANIMATED : CAPTURE_MAX_SIDE;
        final float scale = Math.min(1f, maxSide / (float) Math.max(captureWidth, captureHeight));
        final int bitmapWidth = Math.max(1, Math.round(captureWidth * scale));
        final int bitmapHeight = Math.max(1, Math.round(captureHeight * scale));

        Bitmap result;
        try {
            result = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888);
        } catch (Throwable t) {
            return blurredBitmap;
        }

        final Canvas canvas = new Canvas(result);
        canvas.scale(bitmapWidth / (float) captureWidth, bitmapHeight / (float) captureHeight);

        final Rect previousBounds = tmpRect2;
        wallpaper.copyBounds(previousBounds);
        // тайловые обои чат рисует с масштабом канвы, а не по границам — для них берём всё полотно
        final boolean tiled = wallpaper instanceof BitmapDrawable
                && ((BitmapDrawable) wallpaper).getTileModeX() == Shader.TileMode.REPEAT;
        try {
            if (previousBounds.isEmpty() || tiled) {
                // источник ещё не привязан к чату — рисуем на всё полотно
                wallpaper.setBounds(0, 0, captureWidth, captureHeight);
            }
            // рисуем ровно тот кадр фона, который видно за пузырём прямо сейчас
            wallpaper.draw(canvas);
        } catch (Throwable ignore) {
            // источник может не уметь рисоваться без вьюхи — останется демо-подложка
        } finally {
            wallpaper.setBounds(previousBounds);
        }

        final int blurPixels = Math.round(blurDp * AndroidUtilities.density * scale);
        if (blurPixels > 0) {
            try {
                Utilities.stackBlurBitmap(result, Math.min(blurPixels, 64));
            } catch (Throwable ignore) {
            }
        }

        if (blurredBitmap != null && blurredBitmap != result) {
            blurredBitmap.recycle();
        }
        blurredBitmap = result;
        blurredSource = new WeakReference<>(wallpaper);
        blurredWidth = captureWidth;
        blurredHeight = captureHeight;
        blurredRadiusKey = radiusKey;
        blurredThemeGeneration = themeGeneration;
        blurredDynamic = dynamic;
        blurredFrameTime = now;
        return blurredBitmap;
    }

    /** Обои меняются сами по себе: анимированный градиент, паттерн, параллакс, анимация темы. */
    private static boolean isDynamicBackdrop(@Nullable Drawable drawable) {
        if (drawable == null) {
            return false;
        }
        if (drawable instanceof ChatBackgroundDrawable) {
            return isDynamicBackdrop(((ChatBackgroundDrawable) drawable).getDrawable(false));
        }
        if (drawable instanceof MotionBackgroundDrawable) {
            // intensity < 0 — это заливка одним цветом, анимации нет
            return ((MotionBackgroundDrawable) drawable).getIntensity() >= 0;
        }
        return false;
    }

    /* ============================ Paints / shaders ============================ */

    private static final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private static final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private static final android.util.LruCache<Integer, LinearGradient> sheenShaders =
        new android.util.LruCache<>(64);
    private static final android.util.LruCache<Integer, LinearGradient> rimShaders =
        new android.util.LruCache<>(64);

    /** Блик: зависит только от вертикальных границ, поэтому кэшируется по паре (top, height). */
    private static LinearGradient obtainSheenShader(RectF bounds) {
        final int key = verticalKey(bounds);
        LinearGradient gradient = sheenShaders.get(key);
        if (gradient == null) {
            gradient = new LinearGradient(
                bounds.left, bounds.top, bounds.left, bounds.bottom,
                0x38FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
            sheenShaders.put(key, gradient);
        }
        return gradient;
    }

    /** Кромка: светлая сверху, тёмная снизу, тоже с кэшем по вертикальным границам. */
    private static LinearGradient obtainRimShader(RectF bounds) {
        final int key = verticalKey(bounds);
        LinearGradient gradient = rimShaders.get(key);
        if (gradient == null) {
            gradient = new LinearGradient(
                bounds.left, bounds.top, bounds.left, bounds.bottom,
                0x66FFFFFF, 0x22000000, Shader.TileMode.CLAMP);
            rimShaders.put(key, gradient);
        }
        return gradient;
    }

    private static int verticalKey(RectF bounds) {
        return (Math.round(bounds.top) * 31 + Math.round(bounds.height())) * 31;
    }

    private static final Matrix bitmapMatrix = new Matrix();
    private static final Rect tmpRect = new Rect();
    private static final Rect tmpRect2 = new Rect();
    private static final RectF tmpBounds = new RectF();
    private static final RectF tmpSrc = new RectF();
    private static final int[] tmpLocation = new int[2];
    private static final int[] tmpLocation2 = new int[2];

    private static float saturation = Float.NaN;
    private static ColorMatrixColorFilter saturationFilter;

    @NonNull
    private static ColorFilter obtainSaturationFilter(float strength) {
        final float value = 1f - 0.55f * strength;
        if (saturationFilter == null || Math.abs(saturation - value) > 0.01f) {
            saturation = value;
            final ColorMatrix matrix = new ColorMatrix();
            matrix.setSaturation(value);
            saturationFilter = new ColorMatrixColorFilter(matrix);
        }
        return saturationFilter;
    }

    private static Shader demoShader(RectF bounds) {
        return new LinearGradient(
            bounds.left, bounds.top, bounds.right, bounds.bottom,
            new int[]{0xFF7F5AF0, 0xFF3DA9FC, 0xFF2CB67D},
            new float[]{0f, 0.55f, 1f},
            Shader.TileMode.CLAMP);
    }

    /* ============================ Utils ============================ */

    private static float clamp01(float value) {
        return value < 0f ? 0f : (value > 1f ? 1f : value);
    }

    /** Человекочитаемое значение силы размытия для настроек. */
    public static String formatBlur(float blurDp) {
        return String.format(Locale.US, "%.1f dp", blurDp);
    }

    /** Человекочитаемое значение насыщенности для настроек. */
    public static String formatStrength(float strength) {
        return Math.round(strength * 100f) + "%";
    }
}
