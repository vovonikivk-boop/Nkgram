package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;

import java.util.Random;

/**
 * NKgram Wrapped: космический фон экрана итогов.
 * <p>
 * Многослойная картинка:
 * <ul>
 *     <li>глубокий градиент + четыре плывущих туманности разных оттенков;</li>
 *     <li>три слоя звёзд с параллаксом и мерцанием, изредка — падающая звезда;</li>
 *     <li>две планеты-орба с ореолом и тонким кольцом, качаются в такт басу;</li>
 *     <li>светлячки и лёгкое «зерно», винтетка по краям.</li>
 * </ul>
 * Всё реагирует на энергию и бас трека ({@link org.telegram.messenger.NkgramWrappedAudio}):
 * мерцание звёзд, яркость туманности и размер ореолов планет.
 */
public class NkgramWrappedBackground extends View {

    private static final int NEBULA_COUNT = 4;
    private static final int STAR_NEAR = 70;
    private static final int STAR_MID = 90;
    private static final int STAR_FAR = 120;
    private static final int FIREFLY_COUNT = 46;
    private static final int GRAIN_COUNT = 150;

    private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nebulaPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint orbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint grainPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint vignettePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix shaderMatrix = new Matrix();
    private final Path shotPath = new Path();
    private final RectF orbRect = new RectF();

    private final int[] nebulaColors = new int[]{0xFF2B4BFF, 0xFF8A5BFF, 0xFFFF5FA2, 0xFF46E0FF};
    private final Shader[] nebulaShaders = new Shader[NEBULA_COUNT];
    private final Random random = new Random(0x57504143);

    private final float[] nearX = new float[STAR_NEAR];
    private final float[] nearY = new float[STAR_NEAR];
    private final float[] nearR = new float[STAR_NEAR];
    private final float[] nearPhase = new float[STAR_NEAR];
    private final float[] midX = new float[STAR_MID];
    private final float[] midY = new float[STAR_MID];
    private final float[] midR = new float[STAR_MID];
    private final float[] midPhase = new float[STAR_MID];
    private final float[] farX = new float[STAR_FAR];
    private final float[] farY = new float[STAR_FAR];
    private final float[] farR = new float[STAR_FAR];
    private final float[] farPhase = new float[STAR_FAR];
    private final float[] fireX = new float[FIREFLY_COUNT];
    private final float[] fireY = new float[FIREFLY_COUNT];
    private final float[] firePhase = new float[FIREFLY_COUNT];
    private final float[] grainX = new float[GRAIN_COUNT];
    private final float[] grainY = new float[GRAIN_COUNT];

    private Shader baseShader;
    private Shader orbShader1;
    private Shader orbShader2;
    private Shader vignetteShader;

    private int width;
    private int height;
    private long startNs;
    private float energy;
    private float bass;
    private float smoothEnergy;
    private float smoothBass;
    private float lastBass;
    private float dim;
    private float kick;

    /* Падающая звезда: изредка пролетает по небу. */
    private long nextShootNs;
    private long shootStartNs;
    private float shootX;
    private float shootY;
    private float shootAngle;

    public NkgramWrappedBackground(Context context) {
        super(context);
        setWillNotDraw(false);
        setLayerType(LAYER_TYPE_HARDWARE, null);
        starPaint.setStyle(Paint.Style.FILL);
        grainPaint.setStyle(Paint.Style.FILL);
        ringPaint.setStyle(Paint.Style.STROKE);
        shotPaint.setStyle(Paint.Style.STROKE);
        shotPaint.setStrokeCap(Paint.Cap.ROUND);
        dimPaint.setStyle(Paint.Style.FILL);
        dimPaint.setColor(0xFF04030A);
        seedStars(nearX, nearY, nearR, nearPhase, 1.4f);
        seedStars(midX, midY, midR, midPhase, 1.0f);
        seedStars(farX, farY, farR, farPhase, 0.7f);
        for (int i = 0; i < FIREFLY_COUNT; i++) {
            fireX[i] = random.nextFloat();
            fireY[i] = random.nextFloat();
            firePhase[i] = random.nextFloat() * (float) Math.PI * 2f;
        }
        for (int i = 0; i < GRAIN_COUNT; i++) {
            grainX[i] = random.nextFloat();
            grainY[i] = random.nextFloat();
        }
    }

    private void seedStars(float[] x, float[] y, float[] r, float[] phase, float sizeScale) {
        for (int i = 0; i < x.length; i++) {
            x[i] = random.nextFloat();
            y[i] = random.nextFloat();
            r[i] = AndroidUtilities.dp(0.5f) + random.nextFloat() * AndroidUtilities.dp(1.5f) * sizeScale;
            phase[i] = random.nextFloat() * (float) Math.PI * 2f;
        }
    }

    /** Энергия и бас трека, 0..1. */
    public void setEnergy(float energy, float bass) {
        this.energy = Math.max(0f, Math.min(1f, energy));
        this.bass = Math.max(0f, Math.min(1f, bass));
    }

    public void setDim(float value) {
        dim = Math.max(0f, Math.min(1f, value));
        invalidate();
    }

    /** Мягкое размытие фона, когда показана подсказка (Android 12+). */
    public void setBlurred(boolean blurred) {
        if (android.os.Build.VERSION.SDK_INT < 31) {
            return;
        }
        try {
            setRenderEffect(blurred ? android.graphics.RenderEffect.createBlurEffect(
                    AndroidUtilities.dpf2(7f), AndroidUtilities.dpf2(7f), Shader.TileMode.CLAMP) : null);
        } catch (Throwable ignore) {
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        width = w;
        height = h;
        baseShader = new LinearGradient(0, 0, 0, h,
                new int[]{0xFF04030A, 0xFF090634, 0xFF120A31, 0xFF050310},
                new float[]{0f, 0.38f, 0.72f, 1f}, Shader.TileMode.CLAMP);
        basePaint.setShader(baseShader);
        for (int i = 0; i < NEBULA_COUNT; i++) {
            nebulaShaders[i] = new RadialGradient(0, 0, AndroidUtilities.dp(300),
                    new int[]{withAlpha(nebulaColors[i], 0x55), withAlpha(nebulaColors[i], 0x1E), 0x00000000},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        }
        orbShader1 = new RadialGradient(0, 0, AndroidUtilities.dp(58),
                new int[]{0xFFFFE2B8, 0xFFFFB45E, 0xCCB45A2A, 0x00000000},
                new float[]{0f, 0.45f, 0.78f, 1f}, Shader.TileMode.CLAMP);
        orbShader2 = new RadialGradient(0, 0, AndroidUtilities.dp(94),
                new int[]{0xFF9BD4FF, 0xFF4B7BFF, 0xBB2A3B99, 0x00000000},
                new float[]{0f, 0.5f, 0.82f, 1f}, Shader.TileMode.CLAMP);
        vignetteShader = new RadialGradient(w * 0.5f, h * 0.48f, Math.max(w, h) * 0.78f,
                new int[]{0x00000000, 0x00000000, 0x66000000, 0xB3000000},
                new float[]{0f, 0.58f, 0.85f, 1f}, Shader.TileMode.CLAMP);
        startNs = System.nanoTime();
        nextShootNs = startNs + 4_000_000_000L;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int w = getWidth();
        final int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        final long now = System.nanoTime();
        if (startNs == 0L) {
            startNs = now;
        }
        final float t = (now - startNs) / 1_000_000_000f;
        smoothEnergy += (energy - smoothEnergy) * 0.14f;
        smoothBass += (bass - smoothBass) * 0.24f;
        // Удар: заметный скачок баса даёт короткую вспышку.
        if (bass > lastBass + 0.12f) {
            kick = Math.min(1f, kick + 0.55f);
        }
        lastBass = bass;
        kick *= 0.93f;

        canvas.drawRect(0, 0, w, h, basePaint);

        // 1. Туманности: медленно плывут, ярче на громких местах.
        for (int i = 0; i < NEBULA_COUNT; i++) {
            final Shader shader = nebulaShaders[i];
            if (shader == null) {
                continue;
            }
            final float cx = w * (0.5f + 0.34f * (float) Math.cos(t * (0.055f + 0.01f * i) + i * 1.9f));
            final float cy = h * (0.45f + 0.26f * (float) Math.sin(t * (0.07f + 0.012f * i) + i * 2.3f));
            final float scale = 1.05f + 0.28f * smoothEnergy + 0.12f * kick;
            shaderMatrix.reset();
            shaderMatrix.setScale(scale, scale);
            shaderMatrix.postTranslate(cx, cy);
            shader.setLocalMatrix(shaderMatrix);
            nebulaPaint.setShader(shader);
            nebulaPaint.setAlpha((int) ((0.55f + 0.45f * smoothEnergy) * 255));
            canvas.drawCircle(cx, cy, AndroidUtilities.dp(300) * scale, nebulaPaint);
        }

        // 2. Звёзды: три слоя с параллаксом и мерцанием.
        drawStars(canvas, w, h, t, farX, farY, farR, farPhase, 6f, 0.35f, 0.55f);
        drawStars(canvas, w, h, t, midX, midY, midR, midPhase, 12f, 0.55f, 0.85f);
        drawStars(canvas, w, h, t, nearX, nearY, nearR, nearPhase, 20f, 0.8f, 1f);

        // 3. Падающая звезда.
        drawShootingStar(canvas, w, h, now, t);

        // 4. Планеты-орбы.
        drawOrb(canvas, w, h, t, 0.79f, 0.21f, orbShader1, AndroidUtilities.dp(58), 0.9f);
        drawOrb(canvas, w, h, t, 0.17f, 0.73f, orbShader2, AndroidUtilities.dp(94), 1.15f);

        // 5. Светлячки: тёплые искры между звёзд.
        final float fireAlpha = 0.35f + 0.5f * smoothEnergy + 0.3f * kick;
        for (int i = 0; i < FIREFLY_COUNT; i++) {
            final float phase = firePhase[i];
            final float fx = (fireX[i] + (float) Math.sin(t * 0.23f + phase) * 0.035f) * w;
            final float fy = (fireY[i] + (float) Math.cos(t * 0.17f + phase) * 0.03f) * h;
            final float a = fireAlpha * (0.35f + 0.65f * (0.5f + 0.5f * (float) Math.sin(t * 1.6f + phase)));
            starPaint.setColor(phase > 4f ? 0xFFFFC27A : (phase > 2f ? 0xFF9BC4FF : 0xFFFF9BD0));
            starPaint.setAlpha((int) (Math.min(1f, a) * 255));
            canvas.drawCircle(fx, fy, AndroidUtilities.dp(1.4f), starPaint);
        }

        // 6. Зерно: очень лёгкое, чтобы градиенты не выглядели «пластиковыми».
        grainPaint.setColor(0xFFFFFFFF);
        for (int i = 0; i < GRAIN_COUNT; i++) {
            final float gx = (grainX[i] + (float) Math.sin(t * 0.9f + i) * 0.002f) * w;
            final float gy = (grainY[i] + (float) Math.cos(t * 0.8f + i) * 0.002f) * h;
            grainPaint.setAlpha(10 + (i % 5) * 4);
            canvas.drawRect(gx, gy, gx + 1f, gy + 1f, grainPaint);
        }

        // 7. Винтетка и затемнение под подсказку.
        if (vignetteShader != null) {
            vignettePaint.setShader(vignetteShader);
            vignettePaint.setAlpha((int) ((0.85f + 0.15f * (1f - smoothEnergy)) * 255));
            canvas.drawRect(0, 0, w, h, vignettePaint);
        }
        if (dim > 0f) {
            dimPaint.setAlpha((int) (dim * 0.62f * 255));
            canvas.drawRect(0, 0, w, h, dimPaint);
        }

        postInvalidateOnAnimation();
    }

    private void drawStars(Canvas canvas, int w, int h, float t,
                           float[] xs, float[] ys, float[] rs, float[] phases,
                           float parallaxDp, float alphaBase, float alphaScale) {
        final float drift = AndroidUtilities.dp(parallaxDp) * (0.35f + smoothEnergy);
        for (int i = 0; i < xs.length; i++) {
            final float phase = phases[i];
            float x = xs[i] * w + (float) Math.sin(t * 0.12f + phase) * drift;
            float y = ys[i] * h + (float) Math.cos(t * 0.09f + phase) * drift * 0.6f;
            if (x < -2) {
                x += w + 4;
            } else if (x > w + 2) {
                x -= w + 4;
            }
            if (y < -2) {
                y += h + 4;
            } else if (y > h + 2) {
                y -= h + 4;
            }
            final float twinkle = 0.55f + 0.45f * (float) Math.sin(t * (1.1f + (phase % 1.7f)) + phase);
            final float alpha = alphaBase + (1f - alphaBase) * twinkle * alphaScale;
            starPaint.setColor(0xFFFFFFFF);
            starPaint.setAlpha((int) (Math.min(1f, alpha) * 235));
            canvas.drawCircle(x, y, rs[i], starPaint);
            // У крупных звёзд — маленький крест-блик.
            if (rs[i] > AndroidUtilities.dp(1.6f) && twinkle > 0.9f) {
                starPaint.setAlpha(60);
                canvas.drawCircle(x, y, rs[i] * 2.6f, starPaint);
            }
        }
    }

    private void drawOrb(Canvas canvas, int w, int h, float t, float nx, float ny,
                         Shader shader, float radius, float driftScale) {
        if (shader == null) {
            return;
        }
        final float cx = w * nx + (float) Math.sin(t * 0.11f * driftScale) * AndroidUtilities.dp(10);
        final float cy = h * ny + (float) Math.cos(t * 0.09f * driftScale) * AndroidUtilities.dp(8);
        final float scale = 1f + 0.16f * smoothBass + 0.1f * kick;
        shaderMatrix.reset();
        shaderMatrix.setScale(scale, scale);
        shaderMatrix.postTranslate(cx, cy);
        shader.setLocalMatrix(shaderMatrix);
        orbPaint.setShader(shader);
        orbPaint.setAlpha(255);
        canvas.drawCircle(cx, cy, radius * scale, orbPaint);
        // Тонкое кольцо вокруг орба.
        ringPaint.setShader(null);
        ringPaint.setStrokeWidth(Math.max(AndroidUtilities.dp(0.8f), radius * 0.035f * scale));
        ringPaint.setColor(0x44FFFFFF);
        ringPaint.setAlpha((int) ((0.25f + 0.35f * smoothEnergy) * 255));
        orbRect.set(cx - radius * 1.55f * scale, cy - radius * 0.5f * scale,
                cx + radius * 1.55f * scale, cy + radius * 0.5f * scale);
        canvas.save();
        canvas.rotate(-18f + (float) Math.sin(t * 0.2f) * 6f, cx, cy);
        canvas.drawOval(orbRect, ringPaint);
        canvas.restore();
    }

    private void drawShootingStar(Canvas canvas, int w, int h, long now, float t) {
        if (now > nextShootNs && shootStartNs == 0L) {
            shootStartNs = now;
            shootX = w * (0.15f + random.nextFloat() * 0.6f);
            shootY = h * (0.08f + random.nextFloat() * 0.35f);
            shootAngle = (float) (Math.PI * (0.12f + random.nextFloat() * 0.12f));
        }
        if (shootStartNs == 0L) {
            return;
        }
        final float life = (now - shootStartNs) / 1_000_000_000f;
        if (life > 0.85f) {
            shootStartNs = 0L;
            nextShootNs = now + (6_000_000_000L + (long) (random.nextFloat() * 7_000_000_000L));
            return;
        }
        final float progress = life / 0.85f;
        final float distance = Math.min(w, h) * (0.9f * progress);
        final float sx = shootX + (float) Math.cos(shootAngle) * distance;
        final float sy = shootY + (float) Math.sin(shootAngle) * distance;
        final float tailLength = Math.min(w, h) * 0.22f;
        final float tx = sx - (float) Math.cos(shootAngle) * tailLength;
        final float ty = sy - (float) Math.sin(shootAngle) * tailLength;
        shotPaint.setShader(new LinearGradient(tx, ty, sx, sy,
                new int[]{0x00FFFFFF, 0x77FFFFFF, 0xFFFFFFFF}, new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP));
        shotPaint.setStrokeWidth(AndroidUtilities.dp(1.6f));
        shotPaint.setAlpha((int) ((1f - progress) * 235));
        shotPath.reset();
        shotPath.moveTo(tx, ty);
        shotPath.lineTo(sx, sy);
        canvas.drawPath(shotPath, shotPaint);
        // Голова падающей звезды.
        starPaint.setColor(0xFFFFFFFF);
        starPaint.setAlpha((int) ((1f - progress) * 220));
        canvas.drawCircle(sx, sy, AndroidUtilities.dp(1.8f), starPaint);
    }
}
