package org.telegram.ui.Components.glass;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.ui.ActionBar.Theme;

/**
 * NKgram: живое превью стеклянного меню — настоящее, а не рисованная заглушка.
 * <p>
 * Карточка меню собирается тем же путём, что и настоящие попапы: фон записывается
 * в {@link android.graphics.RenderNode}, на этот узел ставится движок
 * ({@link NkgramGlassV2Effect} для V2, {@link NkgramPillLensEffect} для V1), а наружу
 * отдаётся второй узел с запасом по кромке, обрезанный по контуру карточки. Поэтому
 * ползунки «Сила преломления», «Ширина отражения», «Полированная кромка» и остальные
 * видны сразу и ровно так, как их увидит приложение.
 * <p>
 * Текст и иконки рисуются поверх стекла: центр формы плоский, поэтому содержимое не
 * «плывёт», а преломляется и отражается только кромка.
 * <p>
 * На Android ниже 13 (и без аппаратного canvas) движка нет — экран показывает спокойную
 * полупрозрачную подложку без блика, чтобы превью не выглядело сломанным.
 */
@SuppressLint("NewApi")
public class NkgramMenuGlassPreview extends View {

    /** Высота превью: хватает на карточку из четырёх строк и фон вокруг. */
    private static final int HEIGHT_DP = 248;
    private static final int ROW_HEIGHT_DP = 40;
    private static final int PADDING_DP = 8;
    private static final int ROWS = 4;

    /** Строки образца — обычное меню по зажатию сообщения. */
    private static final String[] ROW_TITLES = {"Ответить", "Копировать", "Закрепить", "Удалить"};

    private final Paint backdropPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint blobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubblePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dividerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fallbackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path menuPath = new Path();
    private final Path iconPath = new Path();
    private final RectF menuRect = new RectF();
    private final RectF helperRect = new RectF();
    private final RectF glyphRect = new RectF();

    private Shader backdropShader;
    private int backdropWidth, backdropHeight;

    private BlurMaskFilter blobFilter;
    private float blobFilterDp = -1f;

    private float menuRadius;

    /** Настоящий движок; {@code null} — устройство без RuntimeShader или сбой создания. */
    private final Object engine;
    /** Движок упал на отрисовке: больше не пробуем, показываем плоскую подложку. */
    private boolean engineBroken;

    private final Backdrop backdropCallback = this::drawBackdrop;

    /** Отрисовка фона: один и тот же код и на экране, и внутри узла захвата. */
    private interface Backdrop {
        void draw(@NonNull Canvas canvas);
    }

    public NkgramMenuGlassPreview(Context context) {
        super(context);
        Object created = null;
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                created = new Engine();
            } catch (Throwable t) {
                FileLog.e("NKgram menu preview: engine unavailable", t);
            }
        }
        engine = created;
        setWillNotDraw(false);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec,
                MeasureSpec.makeMeasureSpec(AndroidUtilities.dp(HEIGHT_DP), MeasureSpec.EXACTLY));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int width = getWidth();
        final int height = getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        layoutMenu(width, height);

        // видимый фон вокруг карточки
        drawBackdrop(canvas);

        boolean glassDrawn = false;
        if (engine != null && !engineBroken && isHardwareAccelerated()) {
            try {
                glassDrawn = ((Engine) engine).draw(canvas, menuRect, menuRadius, glassTint(), backdropCallback);
            } catch (Throwable t) {
                engineBroken = true;
                FileLog.e("NKgram menu preview: glass failed", t);
            }
        }
        if (!glassDrawn) {
            drawFallbackGlass(canvas);
        }

        // содержимое — поверх стекла: в настоящем меню текст тоже не проходит через линзу
        drawMenuContent(canvas);
    }

    /* ============================ Геометрия ============================ */

    private void layoutMenu(int width, int height) {
        final float cardWidth = Math.min(AndroidUtilities.dp(212f), width - AndroidUtilities.dp(52f));
        final float cardHeight = Math.min(
                AndroidUtilities.dp(ROWS * ROW_HEIGHT_DP + PADDING_DP * 2f),
                height - AndroidUtilities.dp(28f));
        /*
         * NKgram: запас по кромке. Движок захватывает фон вокруг формы ровно на толщину
         * фаски (но не меньше 3 dp), поэтому карточку отодвигаем от правого края на этот
         * запас: иначе узел выходил бы за пределы View и у самой кромки шейдер брал бы
         * оттуда пустоту вместо фона.
         */
        final float rim = NkgramGlassVariant.useV2()
                ? NkgramGlassVariant.v2ThicknessPx(cardWidth, cardHeight)
                : 0f;
        final float right = width - Math.max(AndroidUtilities.dp(16f), rim + AndroidUtilities.dpf2(3f));
        final float left = right - cardWidth;
        final float top = (height - cardHeight) / 2f;

        menuRect.set(left, top, right, top + cardHeight);
        menuRadius = AndroidUtilities.dp(18f);
        menuPath.rewind();
        menuPath.addRoundRect(menuRect, menuRadius, menuRadius, Path.Direction.CW);
    }

    /* ============================ Фон ============================ */

    /** Фон под стеклом: градиент, цветные пятна и «сообщения» — по ним видно преломление. */
    private void drawBackdrop(@NonNull Canvas canvas) {
        final int width = getWidth();
        final int height = getHeight();

        backdropPaint.setShader(backdropShaderFor(width, height));
        canvas.drawRect(0f, 0f, width, height, backdropPaint);
        backdropPaint.setShader(null);

        blobPaint.setMaskFilter(blurFilterFor(NkgramTabsDragGlass.getBlur()));
        blobPaint.setColor(0x99FF5FA2);
        canvas.drawCircle(width * 0.24f, height * 0.30f, height * 0.30f, blobPaint);
        blobPaint.setColor(0x995FE0FF);
        canvas.drawCircle(width * 0.42f, height * 0.74f, height * 0.34f, blobPaint);
        blobPaint.setColor(0x99C58BFF);
        canvas.drawCircle(width * 0.72f, height * 0.26f, height * 0.24f, blobPaint);
        blobPaint.setMaskFilter(null);

        bubblePaint.setStyle(Paint.Style.FILL);
        bubblePaint.setShader(null);
        bubblePaint.setColor(0x3DFFFFFF);
        helperRect.set(width * 0.05f, height * 0.14f, width * 0.54f,
                height * 0.14f + AndroidUtilities.dp(28f));
        canvas.drawRoundRect(helperRect, AndroidUtilities.dp(14f), AndroidUtilities.dp(14f), bubblePaint);
        bubblePaint.setColor(0x2EFFFFFF);
        helperRect.set(width * 0.28f, height * 0.70f, width * 0.84f,
                height * 0.70f + AndroidUtilities.dp(32f));
        canvas.drawRoundRect(helperRect, AndroidUtilities.dp(16f), AndroidUtilities.dp(16f), bubblePaint);

        // тонкая сетка: по прямым линиям преломление у кромки читается лучше всего
        bubblePaint.setStyle(Paint.Style.STROKE);
        bubblePaint.setStrokeWidth(AndroidUtilities.dpf2(0.75f));
        bubblePaint.setColor(0x1FFFFFFF);
        for (int i = 1; i < 8; i++) {
            final float y = height * i / 8f;
            canvas.drawLine(0f, y, width, y, bubblePaint);
        }
        bubblePaint.setStyle(Paint.Style.FILL);
    }

    private Shader backdropShaderFor(int width, int height) {
        if (backdropShader != null && backdropWidth == width && backdropHeight == height) {
            return backdropShader;
        }
        backdropWidth = width;
        backdropHeight = height;
        backdropShader = new LinearGradient(0f, 0f, width, height,
                new int[]{0xFF5C7BA8, 0xFF4E9AA0, 0xFF7B6FA8},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        return backdropShader;
    }

    private BlurMaskFilter blurFilterFor(float blurDp) {
        if (blurDp <= 0.2f) {
            return null;
        }
        if (blobFilter != null && Math.abs(blobFilterDp - blurDp) < 0.01f) {
            return blobFilter;
        }
        blobFilterDp = blurDp;
        blobFilter = new BlurMaskFilter(AndroidUtilities.dp(blurDp * 1.4f), BlurMaskFilter.Blur.NORMAL);
        return blobFilter;
    }

    /**
     * Тонировка стекла — ровно как у настоящих меню: цвет подменю Telegram с той же
     * непрозрачностью, что берёт {@code BlurredBackgroundProviderImpl.messageMenuBackground()}
     * (0.62 в тёмной теме, 0.58 в светлой). Поэтому превью не «врёт»: то, что видно здесь,
     * совпадает с попапом по зажатию сообщения вплоть до тона.
     */
    private int glassTint() {
        return Theme.multAlpha(
                Theme.getColor(Theme.key_actionBarDefaultSubmenuBackground),
                Theme.isCurrentThemeDark() ? 0.62f : 0.58f);
    }

    /* ============================ Подложка без движка ============================ */

    private void drawFallbackGlass(@NonNull Canvas canvas) {
        fallbackPaint.setStyle(Paint.Style.FILL);
        fallbackPaint.setShader(null);
        fallbackPaint.setColor(glassTint());
        canvas.drawPath(menuPath, fallbackPaint);

        fallbackPaint.setStyle(Paint.Style.STROKE);
        fallbackPaint.setStrokeWidth(AndroidUtilities.dpf2(1f));
        fallbackPaint.setColor(0x40FFFFFF);
        fallbackPaint.setAlpha(255);
        canvas.drawPath(menuPath, fallbackPaint);
        fallbackPaint.setStyle(Paint.Style.FILL);
    }

    /* ============================ Содержимое ============================ */

    private void drawMenuContent(@NonNull Canvas canvas) {
        final float padding = AndroidUtilities.dp(6f);
        final float rowHeight = (menuRect.height() - padding * 2f) / ROWS;
        final int textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText);
        final int accentColor = Theme.getColor(Theme.key_text_RedRegular);

        titlePaint.setShader(null);
        titlePaint.setStyle(Paint.Style.FILL);
        titlePaint.setTextSize(AndroidUtilities.dp(15f));
        titlePaint.setTypeface(AndroidUtilities.getTypeface("fonts/rmedium.ttf"));

        dividerPaint.setShader(null);
        dividerPaint.setStyle(Paint.Style.FILL);
        dividerPaint.setColor(Theme.getColor(Theme.key_divider));

        for (int i = 0; i < ROWS; i++) {
            final float rowTop = menuRect.top + padding + rowHeight * i;
            final float centerY = rowTop + rowHeight / 2f;
            final int color = i == ROWS - 1 ? accentColor : textColor;

            drawGlyph(canvas, i, menuRect.left + AndroidUtilities.dp(22f), centerY, color);

            titlePaint.setColor(color);
            titlePaint.setAlpha(240);
            canvas.drawText(ROW_TITLES[i], menuRect.left + AndroidUtilities.dp(42f),
                    centerY + AndroidUtilities.dp(5f), titlePaint);

            if (i < ROWS - 1) {
                dividerPaint.setAlpha(56);
                final float dividerY = rowTop + rowHeight;
                canvas.drawRect(menuRect.left + AndroidUtilities.dp(42f),
                        dividerY - AndroidUtilities.dpf2(0.5f),
                        menuRect.right - AndroidUtilities.dp(12f), dividerY, dividerPaint);
            }
        }
    }

    /** Иконка строки: простая геометрия в цвете строки — превью, а не настоящие иконки. */
    private void drawGlyph(@NonNull Canvas canvas, int index, float cx, float cy, int color) {
        final float s = AndroidUtilities.dp(6.5f);
        final float round = AndroidUtilities.dpf2(2f);

        iconPaint.setShader(null);
        iconPaint.setColor(color);
        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeWidth(AndroidUtilities.dpf2(1.6f));
        iconPaint.setStrokeJoin(Paint.Join.ROUND);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);

        iconPath.rewind();
        switch (index) {
            case 0:
                // ответить: остриё влево
                iconPath.moveTo(cx + s * 0.85f, cy - s * 0.85f);
                iconPath.lineTo(cx - s * 0.85f, cy);
                iconPath.lineTo(cx + s * 0.85f, cy + s * 0.85f);
                break;
            case 1:
                // копировать: два листа
                glyphRect.set(cx - s * 0.95f, cy - s * 0.35f, cx + s * 0.35f, cy + s * 0.95f);
                iconPath.addRoundRect(glyphRect, round, round, Path.Direction.CW);
                glyphRect.set(cx - s * 0.35f, cy - s * 0.95f, cx + s * 0.95f, cy + s * 0.35f);
                iconPath.addRoundRect(glyphRect, round, round, Path.Direction.CW);
                break;
            case 2:
                // закрепить: булавка
                iconPath.moveTo(cx + s * 0.85f, cy - s * 0.85f);
                iconPath.lineTo(cx - s * 0.10f, cy + s * 0.10f);
                glyphRect.set(cx - s * 0.95f, cy - s * 0.30f, cx - s * 0.35f, cy + s * 0.30f);
                iconPath.addOval(glyphRect, Path.Direction.CW);
                break;
            default:
                // удалить: корзина
                glyphRect.set(cx - s * 0.60f, cy - s * 0.85f, cx + s * 0.60f, cy + s * 0.35f);
                iconPath.addRoundRect(glyphRect, round, round, Path.Direction.CW);
                iconPath.moveTo(cx - s * 0.95f, cy + s * 0.85f);
                iconPath.lineTo(cx + s * 0.95f, cy + s * 0.85f);
                break;
        }
        canvas.drawPath(iconPath, iconPaint);
        iconPaint.setStyle(Paint.Style.FILL);
    }

    /* ============================ Движок ============================ */

    /**
     * Настоящий движок: захват фона в узел, эффект на узле, вывод собранного узла.
     * <p>
     * Всё с RenderNode/RuntimeShader живёт только здесь, чтобы на старых системах
     * класс не тянул за собой новые типы.
     */
    @RequiresApi(33)
    private static final class Engine {

        private final RenderNode source;
        private final RenderNode layered;
        private final Outline outline = new Outline();

        private NkgramGlassV2Effect lensV2;
        private NkgramPillLensEffect lensV1;

        private int builtWidth = -1, builtHeight = -1, builtGeneration = -1;
        private float builtBlur = -1f;

        Engine() {
            source = new RenderNode("nkgramMenuPreviewSource");
            layered = new RenderNode("nkgramMenuPreviewLayered");
        }

        boolean draw(@NonNull Canvas canvas, @NonNull RectF menu, float radius, int tint,
                     @NonNull Backdrop backdrop) {
            final boolean useV2 = NkgramGlassVariant.useV2();
            final float thickness = useV2
                    ? NkgramGlassVariant.v2ThicknessPx(menu.width(), menu.height())
                    : 0f;
            /*
             * Запас по кромке: из него шейдер берёт фон для преломления и отражения.
             * Меньше ~3 px брать нельзя — «внешняя» часть фаски станет пустой.
             */
            final float rim = useV2 ? Math.max(thickness, AndroidUtilities.dp(3f)) : 0f;
            final int nodeWidth = Math.max(1, Math.round(menu.width() + rim * 2f));
            final int nodeHeight = Math.max(1, Math.round(menu.height() + rim * 2f));

            final float blur = NkgramTabsDragGlass.getBlur();
            final int generation = NkgramGlassVariant.generation();
            if (builtWidth != nodeWidth || builtHeight != nodeHeight
                    || builtGeneration != generation || Math.abs(builtBlur - blur) > 0.01f) {
                recordNodes(menu, radius, rim, nodeWidth, nodeHeight, backdrop);
                builtWidth = nodeWidth;
                builtHeight = nodeHeight;
                builtGeneration = generation;
                builtBlur = blur;
            }

            applyLook(menu, radius, rim, tint, thickness, useV2);

            canvas.save();
            canvas.translate(menu.left - rim, menu.top - rim);
            canvas.drawRenderNode(layered);
            canvas.restore();
            return true;
        }

        private void recordNodes(@NonNull RectF menu, float radius, float rim,
                                 int nodeWidth, int nodeHeight, @NonNull Backdrop backdrop) {
            // 1. Захват фона: то, что лежит под карточкой, в пикселях узла.
            source.setPosition(0, 0, nodeWidth, nodeHeight);
            final Canvas sourceCanvas = source.beginRecording();
            sourceCanvas.translate(-(menu.left - rim), -(menu.top - rim));
            backdrop.draw(sourceCanvas);
            source.endRecording();

            // 2. Внешний узел: тот же фон со сдвигом на запас — в нём уже есть чем преломлять.
            layered.setPosition(0, 0, nodeWidth, nodeHeight);
            final Canvas layeredCanvas = layered.beginRecording();
            layeredCanvas.drawRenderNode(source);
            layered.endRecording();

            /*
             * Контур — тот же прямоугольник со скруглением, но Outline принимает только
             * целые координаты. Разница в полпикселя по кромке не видна: форма всё равно
             * совпадает с шейдером по тем же радиусам.
             */
            final int rimPx = Math.round(rim);
            outline.setRoundRect(rimPx, rimPx,
                    Math.round(rim + menu.width()), Math.round(rim + menu.height()), radius);
            layered.setOutline(outline);
            layered.setClipToOutline(true);
        }

        /** Текущие значения настроек — в uniforms движка. */
        private void applyLook(@NonNull RectF menu, float radius, float rim, int tint,
                               float thickness, boolean useV2) {
            if (useV2) {
                if (lensV1 != null) {
                    lensV1.clear();
                    lensV1 = null;
                }
                if (lensV2 == null) {
                    lensV2 = new NkgramGlassV2Effect(source);
                }
                lensV2.setLightAngle(NkgramGlassVariant.v2LightDegrees());
                lensV2.setLook(
                        NkgramGlassVariant.v2DispersionPx(),
                        NkgramGlassVariant.v2Reflection(),
                        NkgramGlassVariant.v2Specular(),
                        NkgramGlassVariant.v2ReflectWidth(),
                        NkgramGlassVariant.v2Shine(),
                        NkgramGlassVariant.v2Absorption());
                lensV2.setBlur(AndroidUtilities.dp(NkgramTabsDragGlass.getBlur()));
                lensV2.update(
                        Math.max(1f, menu.width()), Math.max(1f, menu.height()),
                        rim, rim,
                        radius, radius, radius, radius,
                        thickness,
                        NkgramGlassVariant.v2Bend(),
                        NkgramGlassVariant.v2Index(),
                        rim,
                        tint,
                        0f, 0f, 1);
            } else {
                if (lensV2 != null) {
                    lensV2.clear();
                    lensV2 = null;
                }
                if (lensV1 == null) {
                    lensV1 = new NkgramPillLensEffect(source);
                }
                // Как в настоящих меню: радиус формы и ослабленная сила линзы.
                lensV1.setCornerRadius(radius);
                lensV1.setAmountScale(0.7f * NkgramGlassVariant.reflectionPref());
                lensV1.update(Math.max(1, builtWidth), Math.max(1, builtHeight));
            }
        }
    }
}
