package org.telegram.ui.Components.glass;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessagesController;

/**
 * NKgram: превью того, что происходит с нижней пилюлей, когда кружок зажали и повели.
 * <p>
 * Рисуется по тем же правилам, что и настоящая панель — рост берётся из
 * {@link NkgramTabsDragGlass#scaleFor(float)}, блик и тонировка — из
 * {@link NkgramTabsDragGlass#drawDragGloss}, а текст и иконки проходят через ту же
 * линзу {@link NkgramTabsLens}. Поэтому ползунки в настройках меняют
 * картинку один-в-один с тем, что потом видно в приложении.
 * <p>
 * Демонстрация идёт по кругу: зажатие, рост кружка, проезд по пилюле и плавное затухание.
 * Если в «Чистом интерфейсе» выключены анимации, превью показывает пик эффекта статично.
 */
public class NkgramTabsDragGlassPreview extends View {

    /** Полный цикл демонстрации. */
    private static final long LOOP_MS = 3400;

    private static final int TABS = 4;

    private final Paint backdropPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint selectorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint blobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private android.graphics.BlurMaskFilter blobFilter;
    private float blobFilterRadius = -1f;

    private final Path clipPath = new Path();
    private final RectF frameRect = new RectF();
    private final RectF pillRect = new RectF();
    private final RectF selectorRect = new RectF();
    private final RectF tabRect = new RectF();

    private Shader backdropShader;
    private int backdropWidth;
    private int backdropHeight;

    /** Линза — та же, что в настоящей панели. */
    private NkgramTabsLens lens;

    private boolean running;
    private long startedAt;

    public NkgramTabsDragGlassPreview(Context context) {
        super(context);
        setWillNotDraw(false);
    }

    /* ============================ Демонстрация ============================ */

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) {
                return;
            }
            // Линза ставится до кадра: во время onDraw менять RenderEffect нельзя.
            updateDemoLens();
            invalidate();
            postOnAnimation(this);
        }
    };

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        running = true;
        startedAt = SystemClock.uptimeMillis();
        postOnAnimation(tick);
    }

    @Override
    protected void onDetachedFromWindow() {
        running = false;
        removeCallbacks(tick);
        if (lens != null) {
            lens.clear(this);
        }
        super.onDetachedFromWindow();
    }

    /**
     * Ставит AGSL-стекло на всё превью. RenderEffect меняется между кадрами, а не
     * в onDraw: во время отрисовки его трогать нельзя. Капсула совпадает с кружком
     * и едет вместе с ним, как в настоящей панели.
     */
    private void updateDemoLens() {
        final float width = getWidth();
        final float height = getHeight();
        if (width <= 0f || height <= 0f) {
            return;
        }
        final float inset = AndroidUtilities.dp(12);
        final float pillHeight = AndroidUtilities.dp(52);
        final float pillInset = AndroidUtilities.dp(10);
        pillRect.set(
                inset + pillInset,
                height / 2f - pillHeight / 2f,
                width - inset - pillInset,
                height / 2f + pillHeight / 2f);

        final long phase = animationsDisabled()
                ? 0L
                : (SystemClock.uptimeMillis() - startedAt) % LOOP_MS;
        final boolean switchOn = NkgramTabsDragGlass.isSwitchOn();
        final float pressFactor = switchOn ? demoPressFactor(phase) : 0f;
        final float glassFactor = switchOn ? demoGlassFactor(phase) : 0f;
        final float position = demoPosition(phase);

        final float slot = Math.max(AndroidUtilities.dp(24), (pillRect.width() - pillHeight) / (TABS - 1));
        final float centerX = pillRect.left + pillHeight / 2f + slot * position;
        final float selectorBaseHeight = pillHeight * 48f / 56.67f;
        final float selectorBaseWidth = AndroidUtilities.dp(56);
        final float scale = NkgramTabsDragGlass.scaleFor(pressFactor);
        final float selectorWidth = selectorBaseWidth * scale;
        final float selectorHeight = selectorBaseHeight * scale;
        selectorRect.set(
                centerX - selectorWidth / 2f,
                pillRect.centerY() - selectorHeight / 2f,
                centerX + selectorWidth / 2f,
                pillRect.centerY() + selectorHeight / 2f);

        final float lensLevel = NkgramTabsDragGlass.lensLevel(glassFactor, pressFactor);
        if (NkgramTabsDragGlass.isContentLensActive(lensLevel) && NkgramTabsLens.isSupported(this)) {
            if (lens == null) {
                lens = new NkgramTabsLens();
            }
            lens.apply(this, selectorRect, lensLevel);
        } else if (lens != null) {
            lens.clear(this);
        }
    }

    /** Анимации выключены в «Чистом интерфейсе» — показываем пик эффекта без движения. */
    private static boolean animationsDisabled() {
        return MessagesController.getGlobalMainSettings().getBoolean("nkgram_clean_no_animations", false);
    }

    /** 0 — палец не двигался, 1 — эффект на максимуме. Рост кружка — от зажатия. */
    private float demoPressFactor(long phase) {
        if (animationsDisabled()) {
            return 1f;
        }
        final float t = phase / (float) LOOP_MS;
        if (t < 0.12f) {
            return smooth(t / 0.12f);                  // зажали — кружок растёт
        }
        if (t < 0.62f) {
            return 1f;                                 // держим и ведём
        }
        if (t < 0.78f) {
            return 1f - smooth((t - 0.62f) / 0.16f);   // отпустили — гаснет
        }
        return 0f;
    }

    /** Стекло включается не от зажатия, а от первого движения пальца. */
    private float demoGlassFactor(long phase) {
        if (animationsDisabled()) {
            return 1f;
        }
        final float t = phase / (float) LOOP_MS;
        if (t < 0.12f) {
            return 0f;                                 // только зажали, ещё не ведём
        }
        if (t < 0.22f) {
            return smooth((t - 0.12f) / 0.10f);         // повели — стекло проявилось
        }
        if (t < 0.62f) {
            return 1f;
        }
        if (t < 0.78f) {
            return 1f - smooth((t - 0.62f) / 0.16f);
        }
        return 0f;
    }

    /** Позиция пальца по пилюле: 0 — первый таб, 1 — последний. */
    private float demoPosition(long phase) {
        if (animationsDisabled()) {
            return 0.35f;
        }
        final float t = phase / (float) LOOP_MS;
        if (t < 0.12f) {
            return 0f;
        }
        if (t < 0.62f) {
            return smooth((t - 0.12f) / 0.5f);
        }
        return 1f;
    }

    private static float smooth(float t) {
        final float v = t < 0f ? 0f : (t > 1f ? 1f : t);
        return v * v * (3f - 2f * v);
    }

    /* ============================ Отрисовка ============================ */

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec,
                MeasureSpec.makeMeasureSpec(AndroidUtilities.dp(170), MeasureSpec.EXACTLY));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final float width = getWidth();
        final float height = getHeight();
        if (width <= 0f || height <= 0f) {
            return;
        }

        final float inset = AndroidUtilities.dp(12);
        final float frameRadius = AndroidUtilities.dp(18);
        frameRect.set(inset, inset, width - inset, height - inset);

        // «Экран» под пилюлей: насыщенный градиент, чтобы стеклу было что преломлять
        backdropPaint.setShader(backdropShaderFor(frameRect));
        canvas.drawRoundRect(frameRect, frameRadius, frameRadius, backdropPaint);
        backdropPaint.setShader(null);

        // цветные пятна под пилюлей: по ним видно, как работает ползунок размытия
        blobPaint.setMaskFilter(blurFilterFor(NkgramTabsDragGlass.getBlur()));
        blobPaint.setColor(0x99FF5FA2);
        canvas.drawCircle(frameRect.left + frameRect.width() * 0.18f, frameRect.centerY() - frameRect.height() * 0.18f,
                frameRect.height() * 0.22f, blobPaint);
        blobPaint.setColor(0x995FE0FF);
        canvas.drawCircle(frameRect.left + frameRect.width() * 0.38f, frameRect.centerY() + frameRect.height() * 0.20f,
                frameRect.height() * 0.26f, blobPaint);
        blobPaint.setColor(0x99C58BFF);
        canvas.drawCircle(frameRect.left + frameRect.width() * 0.72f, frameRect.centerY() - frameRect.height() * 0.14f,
                frameRect.height() * 0.20f, blobPaint);
        blobPaint.setMaskFilter(null);

        final float pillHeight = AndroidUtilities.dp(52);
        final float pillInset = AndroidUtilities.dp(10);
        pillRect.set(
                frameRect.left + pillInset,
                frameRect.centerY() - pillHeight / 2f,
                frameRect.right - pillInset,
                frameRect.centerY() + pillHeight / 2f);
        final float pillRadius = pillHeight / 2f;

        final long phase = animationsDisabled()
                ? 0L
                : (SystemClock.uptimeMillis() - startedAt) % LOOP_MS;
        final boolean switchOn = NkgramTabsDragGlass.isSwitchOn();
        final float pressFactor = switchOn ? demoPressFactor(phase) : 0f;
        final float glassFactor = switchOn ? demoGlassFactor(phase) : 0f;
        final float position = demoPosition(phase);

        // сама пилюля: плотная тонировка, как у настоящей панели
        pillPaint.setShader(null);
        pillPaint.setColor(Color.argb(56, 0, 0, 0));
        canvas.drawRoundRect(pillRect, pillRadius, pillRadius, pillPaint);

        // кружок-селектор: ездит по табам и растёт на тот же множитель, что и в приложении.
        // В приложении селектор чуть ниже пилюли (48dp внутри 56.7dp), поэтому и здесь
        // берём его чуть меньше: рост 1.4× должен давать такой же выход за кромки.
        final float slot = Math.max(AndroidUtilities.dp(24), (pillRect.width() - pillHeight) / (TABS - 1));
        final float centerX = pillRect.left + pillRadius + slot * position;
        final float selectorBaseHeight = pillHeight * 48f / 56.67f;
        final float selectorBaseWidth = AndroidUtilities.dp(56);
        final float selectorWidth = selectorBaseWidth * NkgramTabsDragGlass.scaleFor(pressFactor);
        final float selectorHeight = selectorBaseHeight * NkgramTabsDragGlass.scaleFor(pressFactor);
        selectorRect.set(
                centerX - selectorWidth / 2f,
                pillRect.centerY() - selectorHeight / 2f,
                centerX + selectorWidth / 2f,
                pillRect.centerY() + selectorHeight / 2f);

        selectorPaint.setShader(null);
        selectorPaint.setColor(Color.argb(46, 255, 255, 255));
        // заливка остаётся и под линзой: шейдерная капсула добавляет к ней стекло и блик
        canvas.drawRoundRect(selectorRect, selectorHeight / 2f, selectorHeight / 2f, selectorPaint);

        // текст и иконки табов рисуются как обычно: линза ставится на всё вью ниже,
        // поэтому искажается и пилюля, и содержимое — ровно как в приложении
        drawTabsContent(canvas, slot, position);

        // блик и спекуляр — поверх содержимого: оно должно быть под стеклом
        canvas.save();
        clipPath.reset();
        clipPath.addRoundRect(pillRect, pillRadius, pillRadius, Path.Direction.CW);
        canvas.clipPath(clipPath);
        NkgramTabsDragGlass.drawDragGloss(canvas, pillRect, pillRadius, glassFactor);
        canvas.restore();
    }

    /** Иконка и подпись каждого таба — содержимое, которое линза искажает. */
    private void drawTabsContent(Canvas canvas, float slot, float position) {
        final float pillRadius = pillRect.height() / 2f;
        final float iconRadius = AndroidUtilities.dp(5.5f);
        final float iconCenterY = pillRect.top + pillRect.height() * 0.28f;
        final float labelWidth = AndroidUtilities.dp(26);
        final float labelHeight = AndroidUtilities.dp(6.5f);
        final float labelCenterY = pillRect.top + pillRect.height() * 0.70f;

        for (int index = 0; index < TABS; index++) {
            final float tabCenterX = pillRect.left + pillRadius + slot * index;
            final float alpha = Math.abs(index - position) < 0.5f ? 0.92f : 0.55f;
            labelPaint.setColor(Color.argb((int) (255 * alpha), 255, 255, 255));

            canvas.drawCircle(tabCenterX, iconCenterY, iconRadius, labelPaint);
            tabRect.set(
                    tabCenterX - labelWidth / 2f,
                    labelCenterY - labelHeight / 2f,
                    tabCenterX + labelWidth / 2f,
                    labelCenterY + labelHeight / 2f);
            canvas.drawRoundRect(tabRect, labelHeight / 2f, labelHeight / 2f, labelPaint);
        }
    }

    private android.graphics.BlurMaskFilter blurFilterFor(float blurDp) {
        if (blurDp <= 0.2f) {
            return null;
        }
        if (blobFilter != null && Math.abs(blobFilterRadius - blurDp) < 0.01f) {
            return blobFilter;
        }
        blobFilterRadius = blurDp;
        blobFilter = new android.graphics.BlurMaskFilter(
                AndroidUtilities.dp(blurDp * 1.4f), android.graphics.BlurMaskFilter.Blur.NORMAL);
        return blobFilter;
    }

    private Shader backdropShaderFor(RectF r) {
        final int width = Math.round(r.width());
        final int height = Math.round(r.height());
        if (backdropShader != null && backdropWidth == width && backdropHeight == height) {
            return backdropShader;
        }
        backdropWidth = width;
        backdropHeight = height;
        backdropShader = new LinearGradient(
                r.left, r.top, r.right, r.bottom,
                new int[]{0xFF2B3A6B, 0xFF3F6E8C, 0xFF2E8B87},
                new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP);
        return backdropShader;
    }
}
