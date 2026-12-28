package org.telegram.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.NkgramAvatarShape;

/**
 * NKgram: онбординг «Что нового» — один показ на версию.
 * <p>
 * Три страницы ровно про то, что изменилось в этой сборке:
 * <ol>
 *     <li><b>NKgram вместо Telegram</b> — свой вордмарк над историями (тот же вектор,
 *     что в шапке), переименованные служебные аккаунты и подмена бренда в строках,
 *     которые приходят с сервера; ссылки при этом остаются рабочими.</li>
 *     <li><b>Стекло V2: живое превью</b> — превью в «Эффектах» собрано настоящим
 *     движком, ползунки преломления, отражения и кромки двигают его сразу,
 *     а широкий блик у кромки убран.</li>
 *     <li><b>Формы аватаров</b> — шесть контуров с плавным морфингом; вращение без
 *     пересчёта контура в кадре, в профиле форма больше не обрезается кругом.</li>
 * </ol>
 * Показ привязан к {@link BuildVars#BUILD_VERSION_STRING}: новая версия — новый показ.
 */
public final class NkgramWhatsNew {

    /** В какой версии пользователь уже видел онбординг. */
    private static final String PREF_SEEN_VERSION = "nkgram_whats_new_version";

    /** Один показ за запуск приложения, даже если onResume придёт несколько раз. */
    private static boolean shownThisSession;

    private static final String[] PAGE_TITLES = {
            "Fluent",
            "Плагины",
            "Исходники",
    };

    private static final String[] PAGE_DESCRIPTIONS = {
            "Третий дизайн — Fluent в духе Windows 11: акрил, тонкие рамки и квадратные формы 4 dp в карточках, профилях, настройках и сообщениях. "
                    + "Пилюли Material 3 переделаны под M3 — без стекла; Liquid Glass остался отдельной темой.",
            "Python-плагины уже работают: магазин в приложении, установка в один тап и кнопка «Запустить». "
                    + "Profile Info показывает в профиле ID, имя, username, телефон, Premium и общие чаты. "
                    + "Промпт для нейросетей — в магазине, загрузка своих плагинов — на bynkzq.ru/ota/plugins.",
            "Исходники NKgram — на GitHub, обновления — в NKstore и через OTA. "
                    + "В 14.1.0: Fluent, плагины и их магазин, Profile Info, квадратные сообщения. Спасибо, что пользуетесь NKgram!",
    };

    private NkgramWhatsNew() {
    }

    /* ============================ Показ ============================ */

    /** Показывает онбординг, если этой версии ещё не было. Вызывать с UI-потока. */
    public static void showIfNeeded(@Nullable Activity activity) {
        if (activity == null || activity.isFinishing() || shownThisSession) {
            return;
        }
        if (UserConfig.selectedAccount < 0 || UserConfig.selectedAccount >= UserConfig.MAX_ACCOUNT_COUNT) {
            return;
        }
        if (!UserConfig.getInstance(UserConfig.selectedAccount).isClientActivated()) {
            return;
        }
        final String version = versionKey();
        if (version.equals(prefs().getString(PREF_SEEN_VERSION, ""))) {
            return;
        }
        shownThisSession = true;
        // даём списку чатов дорисоваться, чтобы окно не спорило с первым кадром
        AndroidUtilities.runOnUIThread(() -> {
            try {
                show(activity);
            } catch (Throwable ignore) {
            }
        }, 900);
    }

    /** Забыть отметку о показе: онбординг появится снова (удобно для проверки). */
    public static void resetSeen() {
        prefs().edit().remove(PREF_SEEN_VERSION).apply();
        shownThisSession = false;
    }

    private static void markSeen() {
        prefs().edit().putString(PREF_SEEN_VERSION, versionKey()).apply();
    }

    private static SharedPreferences prefs() {
        return MessagesController.getGlobalMainSettings();
    }

    private static String versionKey() {
        final String version = BuildVars.BUILD_VERSION_STRING;
        return version == null || version.length() == 0 ? "nkgram" : version;
    }

    /** Собирает и показывает окно. */
    public static void show(@NonNull Activity activity) {
        if (activity.isFinishing()) {
            return;
        }

        final LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(4), dp(20), dp(2));

        final TextView kicker = new TextView(activity);
        kicker.setText("ЧТО НОВОГО");
        kicker.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        kicker.setTypeface(AndroidUtilities.bold());
        kicker.setLetterSpacing(0.14f);
        kicker.setTextColor(NkgramM3Colors.primary());
        content.addView(kicker, wrap(0, 0, 0, 0));

        final TextView title = new TextView(activity);
        title.setText("NKgram 14.1");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 26);
        title.setTypeface(AndroidUtilities.bold());
        title.setLetterSpacing(-0.01f);
        title.setTextColor(NkgramM3Colors.onSurface());
        content.addView(title, wrap(0, 2, 0, 0));

        final TextView versionLine = new TextView(activity);
        versionLine.setText("версия " + versionKey());
        versionLine.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        versionLine.setTextColor(NkgramM3Colors.onSurfaceVariantSoft());
        content.addView(versionLine, wrap(0, 2, 0, 10));

        // ── панель с живым превью
        final FrameLayout previewPanel = new FrameLayout(activity);
        previewPanel.setBackground(NkgramM3.shape(NkgramM3Colors.surfaceLow(), 24));
        previewPanel.setClipChildren(true);

        final Pager pager = new Pager(activity);
        pager.setPages(new View[]{
                new FluentPreview(activity),
                new PluginsPreview(activity),
                new GithubPreview(activity),
        });
        previewPanel.addView(pager, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        content.addView(previewPanel, height(190, 0, 0, 0, 12));

        // ── индикатор страниц
        final Dots dots = new Dots(activity, PAGE_TITLES.length);
        content.addView(dots, height(8, 0, 0, 0, 10));

        final TextView pageTitle = new TextView(activity);
        pageTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        pageTitle.setTypeface(AndroidUtilities.bold());
        pageTitle.setTextColor(NkgramM3Colors.onSurface());
        content.addView(pageTitle, wrap(0, 0, 0, 0));

        final TextView pageDescription = new TextView(activity);
        pageDescription.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        pageDescription.setTextColor(NkgramM3Colors.onSurfaceVariant());
        pageDescription.setLineSpacing(dp(2), 1f);
        content.addView(pageDescription, wrap(0, 4, 0, 0));

        // ── кнопка-пилюля: «Далее» → «Понятно»
        final TextView action = new TextView(activity);
        action.setGravity(Gravity.CENTER);
        action.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        action.setTypeface(AndroidUtilities.bold());
        action.setTextColor(NkgramM3Colors.onPrimary());
        action.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                dp(23), NkgramM3Colors.primary(), NkgramM3.alpha(NkgramM3Colors.primary(), 0.82f)));
        content.addView(action, height(46, 0, 18, 0, 0));

        final TextView hint = new TextView(activity);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        hint.setGravity(Gravity.CENTER);
        hint.setTextColor(NkgramM3Colors.onSurfaceVariantSoft());
        content.addView(hint, wrap(0, 8, 0, 0));

        final AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setView(content);
        final AlertDialog dialog = builder.create();
        dialog.setOnDismissListener(d -> {
            pager.stopAnimations();
            markSeen();
        });

        final Runnable refresh = () -> {
            final int page = pager.getPage();
            pageTitle.setText(PAGE_TITLES[page]);
            pageDescription.setText(PAGE_DESCRIPTIONS[page]);
            dots.setPosition(page);
            final boolean last = page == PAGE_TITLES.length - 1;
            action.setText(last ? "ПОНЯТНО" : "ДАЛЕЕ");
            hint.setText(last
                    ? "Исходники — на GitHub, плагины — скоро"
                    : "Свайпни превью, чтобы листать");
        };
        pager.setOnPageChanged(refresh);
        action.setOnClickListener(v -> {
            if (pager.getPage() < PAGE_TITLES.length - 1) {
                pager.next();
            } else {
                dialog.dismiss();
            }
        });

        refresh.run();
        dialog.show();
        animateIn(content);
    }

    /** Появление: лёгкий подъём и масштаб, как у M3-шита. */
    private static void animateIn(@Nullable View content) {
        if (content == null || !NkgramM3.animationsEnabled()) {
            return;
        }
        content.setAlpha(0f);
        content.setScaleX(0.94f);
        content.setScaleY(0.94f);
        content.setTranslationY(dp(16));
        content.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(NkgramM3.DURATION_MEDIUM1)
                .setInterpolator(NkgramM3.emphasizedDecelerate())
                .start();
    }

    /* ============================ Общие помощники отрисовки ============================ */

    private static int dp(float value) {
        return AndroidUtilities.dp(value);
    }

    private static LinearLayout.LayoutParams wrap(int left, int top, int right, int bottom) {
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return lp;
    }

    private static LinearLayout.LayoutParams height(int heightDp, int left, int top, int right, int bottom) {
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp));
        lp.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return lp;
    }

    /** Рисует текст, вертикально центрированный в точке {@code centerY}. */
    private static void drawText(Canvas canvas, Paint paint, String text, float x, float centerY,
                                 float sizeDp, int color, boolean bold, Paint.Align align) {
        paint.setShader(null);
        paint.setTypeface(bold ? AndroidUtilities.bold() : Typeface.DEFAULT);
        paint.setTextSize(dp(sizeDp));
        paint.setColor(color);
        paint.setTextAlign(align);
        final Paint.FontMetrics metrics = paint.getFontMetrics();
        canvas.drawText(text, x, centerY - (metrics.ascent + metrics.descent) / 2f, paint);
    }

    private static void clipRounded(Canvas canvas, int width, int height, float radius, Path path) {
        path.reset();
        path.addRoundRect(0, 0, width, height, radius, radius, Path.Direction.CW);
        canvas.clipPath(path);
    }

    /* ============================ Превью 1: бренд ============================ */

    /**
     * NKgram вместо Telegram: тот же вектор вордмарка, что теперь стоит над рядом
     * историй, плюс наглядная пара «было — стало» на серверной строке.
     */
    private static final class BrandPreview extends View {

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final RectF wordRect = new RectF();

        private final Drawable wordmark;
        private long startNanos;
        private boolean running;

        BrandPreview(Context context) {
            super(context);
            Drawable drawable = null;
            try {
                drawable = context.getResources().getDrawable(R.drawable.nkgram_wordmark, context.getTheme());
                drawable.setColorFilter(new PorterDuffColorFilter(NkgramM3Colors.onSurface(), PorterDuff.Mode.SRC_IN));
            } catch (Throwable ignore) {
                drawable = null;
            }
            wordmark = drawable;
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            running = true;
            startNanos = 0;
            postInvalidateOnAnimation();
        }

        @Override
        protected void onDetachedFromWindow() {
            running = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int width = getWidth();
            final int height = getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }
            clipRounded(canvas, width, height, dp(24), clip);

            fill.setShader(new LinearGradient(0, 0, width, height,
                    0xFF16203A, 0xFF2A1B3D, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(new RadialGradient(width * 0.82f, height * 0.22f, height * 0.9f,
                    new int[]{0x556C8CFF, 0x006C8CFF}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(null);

            final long now = System.nanoTime();
            if (startNanos == 0) {
                startNanos = now;
            }
            final float seconds = (now - startNanos) / 1_000_000_000f;
            final float bob = (float) Math.sin(seconds * 1.3f) * dp(1.5f);

            if (wordmark != null) {
                final float wordWidth = Math.min(width - dp(56), dp(150));
                final float wordHeight = wordWidth * 0.26f;
                final float left = (width - wordWidth) / 2f;
                final float top = height * 0.30f - wordHeight / 2f + bob;
                wordRect.set(left, top, left + wordWidth, top + wordHeight);
                wordmark.setBounds((int) wordRect.left, (int) wordRect.top,
                        (int) wordRect.right, (int) wordRect.bottom);
                wordmark.draw(canvas);
            }

            // «было — стало» на строке, которая приходит с сервера
            final float rowY = height * 0.64f;
            drawText(canvas, text, "Telegram Premium", width / 2f, rowY, 12,
                    ColorUtils.setAlphaComponent(NkgramM3Colors.onSurfaceVariant(), 150), false, Paint.Align.CENTER);
            fill.setColor(ColorUtils.setAlphaComponent(NkgramM3Colors.onSurfaceVariant(), 120));
            canvas.drawRect(width / 2f - dp(50), rowY - dp(0.6f), width / 2f + dp(50), rowY + dp(0.6f), fill);
            drawText(canvas, text, "NKgram Premium", width / 2f, rowY + dp(24), 13,
                    NkgramM3Colors.primary(), true, Paint.Align.CENTER);

            drawText(canvas, text, "ЛОГОТИП · СЛУЖЕБНЫЕ АККАУНТЫ · СТРОКИ С СЕРВЕРА",
                    width / 2f, height - dp(14), 8,
                    ColorUtils.setAlphaComponent(NkgramM3Colors.onSurfaceVariant(), 180), false, Paint.Align.CENTER);

            if (running && NkgramM3.animationsEnabled()) {
                postInvalidateOnAnimation();
            }
        }
    }

    /* ============================ Превью 2: стекло с преломлением ============================ */

    /** Меню поверх цветного фона: прозрачность, изгиб и радужная кайма у кромки. */
    private static final class GlassMenuPreview extends View {

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final RectF rect = new RectF();
        private final RectF menu = new RectF();

        private long startNanos;
        private boolean running;

        GlassMenuPreview(Context context) {
            super(context);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            running = true;
            startNanos = 0;
            postInvalidateOnAnimation();
        }

        @Override
        protected void onDetachedFromWindow() {
            running = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int width = getWidth();
            final int height = getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }
            clipRounded(canvas, width, height, dp(24), clip);

            // «обои»: два цветных пятна, чтобы преломление было видно
            fill.setShader(new LinearGradient(0, 0, width, height,
                    0xFF1B2A4A, 0xFF3B1E4A, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(new RadialGradient(width * 0.25f, height * 0.3f, height * 0.7f,
                    new int[]{0x805FC8FF, 0x005FC8FF}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(new RadialGradient(width * 0.85f, height * 0.8f, height * 0.6f,
                    new int[]{0x70FF7AB6, 0x00FF7AB6}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(null);

            final long now = System.nanoTime();
            if (startNanos == 0) {
                startNanos = now;
            }
            final float seconds = (now - startNanos) / 1_000_000_000f;
            // кромка «дышит»: слабое смещение имитирует игру преломления
            final float wobble = (float) Math.sin(seconds * 1.6f) * dp(0.8f);

            menu.set(dp(16), dp(22), width - dp(16), height - dp(22));
            final float radius = dp(18);

            // само стекло: полупрозрачная заливка
            fill.setColor(0x55FFFFFF);
            canvas.drawRoundRect(menu, radius, radius, fill);

            // радужная кайма (дисперсия): три смещённых обводки
            stroke.setShader(null);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(1.2f));
            stroke.setColor(0x66FF5A5A);
            stroke.setAlpha(120);
            rect.set(menu.left - wobble, menu.top, menu.right - wobble, menu.bottom);
            canvas.drawRoundRect(rect, radius, radius, stroke);
            stroke.setColor(0x665AFF8A);
            stroke.setAlpha(120);
            canvas.drawRoundRect(menu, radius, radius, stroke);
            stroke.setColor(0x665A8AFF);
            stroke.setAlpha(120);
            rect.set(menu.left + wobble, menu.top, menu.right + wobble, menu.bottom);
            canvas.drawRoundRect(rect, radius, radius, stroke);
            stroke.setStyle(Paint.Style.FILL_AND_STROKE);
            stroke.setStrokeWidth(dp(0.6f));
            stroke.setColor(0x99FFFFFF);
            stroke.setAlpha(120);
            canvas.drawRoundRect(menu, radius, radius, stroke);

            // строки меню
            for (int i = 0; i < 3; i++) {
                final float centerY = menu.top + dp(22) + i * dp(30);
                fill.setColor(0x33FFFFFF);
                rect.set(menu.left + dp(16), centerY - dp(1.5f), menu.left + dp(16) + dp(18), centerY + dp(1.5f));
                canvas.drawRoundRect(rect, dp(2), dp(2), fill);
                rect.set(menu.left + dp(42), centerY - dp(1.5f), menu.right - dp(30), centerY + dp(1.5f));
                canvas.drawRoundRect(rect, dp(2), dp(2), fill);
            }

            // блик, медленно проходящий по стеклу
            final float shineX = menu.left + (menu.width() + dp(60)) * ((seconds * 0.35f) % 1f) - dp(30);
            shine.setShader(new LinearGradient(shineX, menu.top, shineX + dp(46), menu.bottom,
                    new int[]{0x00FFFFFF, 0x33FFFFFF, 0x00FFFFFF}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            canvas.save();
            canvas.clipRect(menu);
            canvas.drawRect(menu, shine);
            canvas.restore();
            shine.setShader(null);

            drawText(canvas, text, "ДВИЖОК V2 · ПРЕВЬЮ", menu.left + dp(16), menu.bottom - dp(14), 10,
                    0xCCFFFFFF, true, Paint.Align.LEFT);

            if (running && NkgramM3.animationsEnabled()) {
                postInvalidateOnAnimation();
            }
        }
    }

    /* ============================ Превью 3: формы аватаров ============================ */

    /**
     * Большой аватар морфится из формы в форму тем же {@link NkgramAvatarShape#buildMorphed},
     * что и настоящий выбор формы, а справа — все шесть вариантов сразу.
     */
    private static final class ShapesPreview extends View {

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint letter = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();
        private final RectF rectMini = new RectF();

        private long startNanos;
        private boolean running;

        ShapesPreview(Context context) {
            super(context);
            letter.setTextAlign(Paint.Align.CENTER);
            letter.setTypeface(AndroidUtilities.bold());
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            running = true;
            startNanos = 0;
            postInvalidateOnAnimation();
        }

        @Override
        protected void onDetachedFromWindow() {
            running = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int width = getWidth();
            final int height = getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }
            clipRounded(canvas, width, height, dp(24), path);
            fill.setShader(null);
            fill.setColor(NkgramM3Colors.surfaceLow());
            canvas.drawRect(0, 0, width, height, fill);

            final long now = System.nanoTime();
            if (startNanos == 0) {
                startNanos = now;
            }
            final float seconds = (now - startNanos) / 1_000_000_000f;

            final int count = NkgramAvatarShape.NAMES.length;
            // 1.9 c на форму, морфинг занимает первые ~45% времени
            final float cycle = seconds * 0.52f;
            final int from = ((int) cycle) % count;
            final int to = (from + 1) % count;
            float t = cycle - (float) (int) cycle;
            t = Math.min(1f, t * 2.2f);
            t = t * t * (3f - 2f * t);

            // большой аватар слева
            final float size = Math.min(width * 0.40f, height - dp(28));
            final float left = dp(18);
            final float top = (height - size) / 2f;
            rect.set(left, top, left + size, top + size);

            NkgramAvatarShape.buildMorphed(path, rect, from, to, t);
            fill.setColor(NkgramM3Colors.primary());
            canvas.drawPath(path, fill);

            letter.setTextSize(size * 0.36f);
            final Paint.FontMetrics fm = letter.getFontMetrics();
            final float baseline = rect.centerY() - (fm.ascent + fm.descent) / 2f;
            boolean clipped = false;
            try {
                canvas.save();
                canvas.clipPath(path);
                clipped = true;
            } catch (Throwable ignore) {
            }
            canvas.drawText("A", rect.centerX(), baseline, letter);
            if (clipped) {
                canvas.restore();
            }

            // все формы справа, текущая — акцентная
            final float miniSize = dp(22);
            final float gap = dp(9);
            final int perColumn = 3;
            final float columnLeft = width - dp(18) - miniSize * 2 - gap;
            for (int i = 0; i < count; i++) {
                final int column = i / perColumn;
                final int row = i % perColumn;
                final float x = columnLeft + column * (miniSize + gap);
                final float y = dp(26) + row * (miniSize + gap);
                rectMini.set(x, y, x + miniSize, y + miniSize);
                NkgramAvatarShape.build(path, rectMini, i);
                final boolean active = i == to || i == from;
                fill.setColor(active
                        ? NkgramM3Colors.primary()
                        : ColorUtils.setAlphaComponent(NkgramM3Colors.onSurfaceVariant(), 90));
                canvas.drawPath(path, fill);
            }

            drawText(canvas, text, NkgramAvatarShape.NAMES[to], width - dp(18), height - dp(14),
                    10, NkgramM3Colors.onSurfaceVariant(), false, Paint.Align.RIGHT);

            if (running && NkgramM3.animationsEnabled()) {
                postInvalidateOnAnimation();
            }
        }
    }

    /* ============================ Превью 1: Wrapped ============================ */

    /**
     * Wrapped: только логотип на космическом фоне, звёздочка у надписи и сноска
     * мелким шрифтом внизу.
     */
    private static final class WrappedPreview extends View {

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint star = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final float[] starX = new float[46];
        private final float[] starY = new float[46];
        private final float[] starPhase = new float[46];

        private final Drawable logo;
        private long startNanos;
        private boolean running;

        WrappedPreview(Context context) {
            super(context);
            Drawable drawable = null;
            try {
                drawable = context.getResources().getDrawable(R.drawable.nkgram_wrapped_mark, context.getTheme());
                drawable.setColorFilter(new PorterDuffColorFilter(0xFFFFFFFF, PorterDuff.Mode.SRC_IN));
            } catch (Throwable ignore) {
                drawable = null;
            }
            logo = drawable;
            final java.util.Random random = new java.util.Random(0x5752);
            for (int i = 0; i < starX.length; i++) {
                starX[i] = random.nextFloat();
                starY[i] = random.nextFloat();
                starPhase[i] = random.nextFloat() * 6.2832f;
            }
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            running = true;
            startNanos = 0;
            postInvalidateOnAnimation();
        }

        @Override
        protected void onDetachedFromWindow() {
            running = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int width = getWidth();
            final int height = getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }
            clipRounded(canvas, width, height, dp(24), clip);

            fill.setShader(new LinearGradient(0, 0, 0, height,
                    0xFF05030E, 0xFF140B36, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(new RadialGradient(width * 0.74f, height * 0.24f, height,
                    new int[]{0x553B5BFF, 0x008A5BFF}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(null);

            final long now = System.nanoTime();
            if (startNanos == 0) {
                startNanos = now;
            }
            final float seconds = (now - startNanos) / 1_000_000_000f;

            star.setColor(0xFFFFFFFF);
            for (int i = 0; i < starX.length; i++) {
                final float twinkle = 0.25f + 0.6f * (0.5f + 0.5f * (float) Math.sin(seconds * 1.7f + starPhase[i]));
                star.setAlpha((int) (twinkle * 210));
                canvas.drawCircle(starX[i] * width, starY[i] * height,
                        dp(i % 7 == 0 ? 1.3f : 0.8f), star);
            }

            final float bob = (float) Math.sin(seconds * 1.2f) * dp(1.4f);
            if (logo != null) {
                final float logoWidth = Math.min(width * 0.34f, dp(112));
                final float logoHeight = logoWidth * 1.147f;
                final float left = (width - logoWidth) / 2f;
                final float top = (height - logoHeight) / 2f - dp(8) + bob;
                logo.setBounds((int) left, (int) top, (int) (left + logoWidth), (int) (top + logoHeight));
                logo.draw(canvas);
                // Звёздочка у нижнего края надписи WRAPPED.
                drawText(canvas, text, "*", left + logoWidth + dp(2), top + logoHeight - dp(12),
                        14, 0xE6FFFFFF, true, Paint.Align.LEFT);
            }
            drawText(canvas, text, "*не точные данные", width / 2f, height - dp(11),
                    8, 0x80FFFFFF, false, Paint.Align.CENTER);

            if (running && NkgramM3.animationsEnabled()) {
                postInvalidateOnAnimation();
            }
        }
    }

    /* ============================ Превью 2: стекло V2 ============================ */

    /** Стеклянная плашка: преломление, радужная кромка и тонкий блик. */
    private static final class GlassV2Preview extends View {

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final RectF plate = new RectF();

        private long startNanos;
        private boolean running;

        GlassV2Preview(Context context) {
            super(context);
            stroke.setStyle(Paint.Style.STROKE);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            running = true;
            startNanos = 0;
            postInvalidateOnAnimation();
        }

        @Override
        protected void onDetachedFromWindow() {
            running = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int width = getWidth();
            final int height = getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }
            clipRounded(canvas, width, height, dp(24), clip);

            fill.setShader(new LinearGradient(0, 0, width, height,
                    0xFF2B1B4A, 0xFF17395C, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(new RadialGradient(width * 0.2f, height * 0.15f, height * 1.1f,
                    new int[]{0x66FF7BA8, 0x00000000}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(new RadialGradient(width * 0.85f, height * 0.9f, height,
                    new int[]{0x6646E0FF, 0x00000000}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(null);

            final long now = System.nanoTime();
            if (startNanos == 0) {
                startNanos = now;
            }
            final float seconds = (now - startNanos) / 1_000_000_000f;
            final float shift = (float) Math.sin(seconds * 1.1f) * dp(2f);

            plate.set(dp(24), height * 0.30f + shift, width - dp(24), height * 0.70f + shift);
            fill.setShader(new LinearGradient(plate.left, plate.top, plate.right, plate.bottom,
                    0x66FFFFFF, 0x22FFFFFF, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(plate, dp(18), dp(18), fill);
            fill.setShader(null);

            // Радужная кайма преломления.
            final int[] rim = new int[]{0x66FF7BA8, 0x6680C8FF, 0x669B6BFF};
            stroke.setStrokeWidth(dp(1.2f));
            for (int i = 0; i < rim.length; i++) {
                stroke.setColor(rim[i]);
                plate.inset(-dp(2f) * i, -dp(2f) * i);
                canvas.drawRoundRect(plate, dp(18) + dp(2f) * i, dp(18) + dp(2f) * i, stroke);
                plate.inset(dp(2f) * i, dp(2f) * i);
            }

            // Верхний блик.
            fill.setColor(0x40FFFFFF);
            canvas.drawRect(plate.left + dp(14), plate.top + dp(1), plate.right - dp(14),
                    plate.top + dp(2.2f), fill);

            drawText(canvas, text, "СТЕКЛО V2", plate.centerX(), plate.centerY() - dp(5),
                    13, 0xFFFFFFFF, true, Paint.Align.CENTER);
            drawText(canvas, text, "ПРЕЛОМЛЕНИЕ · ДИСПЕРСИЯ · БЛИК", plate.centerX(),
                    plate.centerY() + dp(13), 8, 0xB3FFFFFF, false, Paint.Align.CENTER);

            if (running && NkgramM3.animationsEnabled()) {
                postInvalidateOnAnimation();
            }
        }
    }

    /* ============================ Превью 3: плеер ============================ */

    /** Карточка плеера на стекле: обложка, волна прогресса и кнопки. */
    private static final class PlayerPreview extends View {

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final RectF card = new RectF();
        private final RectF cover = new RectF();
        private final Path triangle = new Path();

        private long startNanos;
        private boolean running;

        PlayerPreview(Context context) {
            super(context);
            stroke.setStyle(Paint.Style.STROKE);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            running = true;
            startNanos = 0;
            postInvalidateOnAnimation();
        }

        @Override
        protected void onDetachedFromWindow() {
            running = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int width = getWidth();
            final int height = getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }
            clipRounded(canvas, width, height, dp(24), clip);

            fill.setShader(new LinearGradient(0, 0, 0, height,
                    0xFF131028, 0xFF23163A, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(null);

            final long now = System.nanoTime();
            if (startNanos == 0) {
                startNanos = now;
            }
            final float seconds = (now - startNanos) / 1_000_000_000f;

            card.set(dp(16), dp(16), width - dp(16), height - dp(16));
            fill.setColor(0x24FFFFFF);
            canvas.drawRoundRect(card, dp(20), dp(20), fill);
            stroke.setStrokeWidth(dp(1f));
            stroke.setColor(0x33FFFFFF);
            canvas.drawRoundRect(card, dp(20), dp(20), stroke);

            // Обложка.
            final float coverSize = Math.min(card.height() - dp(24), dp(72));
            cover.set(card.left + dp(12), card.centerY() - coverSize / 2f,
                    card.left + dp(12) + coverSize, card.centerY() + coverSize / 2f);
            fill.setShader(new LinearGradient(cover.left, cover.top, cover.right, cover.bottom,
                    0xFF6C8BFF, 0xFFFF7BA8, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(cover, dp(12), dp(12), fill);
            fill.setShader(null);

            // Название и автор.
            final float textLeft = cover.right + dp(14);
            final float textRight = card.right - dp(16);
            fill.setColor(0xE6FFFFFF);
            canvas.drawRoundRect(textLeft, card.centerY() - dp(14), Math.min(textRight, textLeft + dp(96)),
                    card.centerY() - dp(9), dp(3), dp(3), fill);
            fill.setColor(0x80FFFFFF);
            canvas.drawRoundRect(textLeft, card.centerY() - dp(4), Math.min(textRight, textLeft + dp(64)),
                    card.centerY() + dp(0.5f), dp(2.5f), dp(2.5f), fill);

            // Волна прогресса.
            final float barLeft = textLeft;
            final float barRight = card.right - dp(16);
            final float barY = card.bottom - dp(20);
            fill.setColor(0x33FFFFFF);
            canvas.drawRoundRect(barLeft, barY, barRight, barY + dp(3), dp(1.5f), dp(1.5f), fill);
            final float progress = 0.28f + 0.14f * (float) Math.sin(seconds * 0.6f);
            fill.setColor(0xFF80C8FF);
            canvas.drawRoundRect(barLeft, barY, barLeft + (barRight - barLeft) * progress, barY + dp(3),
                    dp(1.5f), dp(1.5f), fill);
            fill.setColor(0xFFFFFFFF);
            canvas.drawCircle(barLeft + (barRight - barLeft) * progress, barY + dp(1.5f), dp(3f), fill);

            // Кнопка play.
            final float buttonX = card.right - dp(26);
            final float buttonY = card.centerY() - dp(2);
            fill.setColor(0xFF80C8FF);
            canvas.drawCircle(buttonX, buttonY, dp(13), fill);
            fill.setColor(0xFF10131F);
            triangle.reset();
            triangle.moveTo(buttonX - dp(3.5f), buttonY - dp(5.5f));
            triangle.lineTo(buttonX + dp(5f), buttonY);
            triangle.lineTo(buttonX - dp(3.5f), buttonY + dp(5.5f));
            triangle.close();
            canvas.drawPath(triangle, fill);

            drawText(canvas, text, "ПЛЕЕР · ВОЛНА · СПИД · ШАФЛ", width / 2f, height - dp(6),
                    7, 0x66FFFFFF, false, Paint.Align.CENTER);

            if (running && NkgramM3.animationsEnabled()) {
                postInvalidateOnAnimation();
            }
        }
    }

    /* ============================ Превью 4: светлячки ============================ */

    /** Рой: сфера из частиц под бит с лёгким вращением и свечением. */
    private static final class FirefliesPreview extends View {

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();

        private long startNanos;
        private boolean running;

        FirefliesPreview(Context context) {
            super(context);
            dot.setStyle(Paint.Style.FILL);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            running = true;
            startNanos = 0;
            postInvalidateOnAnimation();
        }

        @Override
        protected void onDetachedFromWindow() {
            running = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int width = getWidth();
            final int height = getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }
            clipRounded(canvas, width, height, dp(24), clip);

            fill.setShader(new LinearGradient(0, 0, 0, height,
                    0xFF08060F, 0xFF1A1030, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(new RadialGradient(width * 0.5f, height * 0.46f, height * 0.75f,
                    new int[]{0x335B8CFF, 0x00000000}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(null);

            final long now = System.nanoTime();
            if (startNanos == 0) {
                startNanos = now;
            }
            final float seconds = (now - startNanos) / 1_000_000_000f;
            final float angle = seconds * 0.55f;
            final float cosA = (float) Math.cos(angle);
            final float sinA = (float) Math.sin(angle);
            final float cx = width * 0.5f;
            final float cy = height * 0.46f;
            final float radius = Math.min(width, height) * 0.32f;

            final int count = 150;
            dot.setColor(0xFFFFFFFF);
            for (int i = 0; i < count; i++) {
                final float phi = i * 2.399963f;
                final float y = 1f - 2f * (i + 0.5f) / count;
                final float r = (float) Math.sqrt(Math.max(0f, 1f - y * y));
                final float x3 = r * (float) Math.cos(phi);
                final float z3 = r * (float) Math.sin(phi);
                final float xr = cosA * x3 + sinA * z3;
                final float zr = -sinA * x3 + cosA * z3;
                final float persp = 1f / (1.6f + zr * 0.45f);
                final float px = cx + xr * radius * persp * 1.35f;
                final float py = cy + y * radius * persp * 1.35f;
                final float depth = (zr + 1f) * 0.5f;
                dot.setAlpha((int) ((0.25f + 0.65f * depth) * 235));
                canvas.drawCircle(px, py, dp(0.7f + 1.3f * depth), dot);
                if (depth > 0.82f) {
                    dot.setAlpha(28);
                    canvas.drawCircle(px, py, dp(4.5f), dot);
                }
            }

            drawText(canvas, text, "РОЙ · СФЕРА · ФИГУРЫ · РЕПЛИКИ", width / 2f, height - dp(9),
                    7, 0x66FFFFFF, false, Paint.Align.CENTER);

            if (running && NkgramM3.animationsEnabled()) {
                postInvalidateOnAnimation();
            }
        }
    }

    /* ============================ Превью 5: трек в чате ============================ */

    /** Музыка в сообщении: карточка с обложкой, волной и быстрым play. */
    private static final class TrackPreview extends View {

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final RectF bubble = new RectF();
        private final RectF cover = new RectF();
        private final Path triangle = new Path();

        private long startNanos;
        private boolean running;

        TrackPreview(Context context) {
            super(context);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            running = true;
            startNanos = 0;
            postInvalidateOnAnimation();
        }

        @Override
        protected void onDetachedFromWindow() {
            running = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int width = getWidth();
            final int height = getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }
            clipRounded(canvas, width, height, dp(24), clip);

            fill.setShader(new LinearGradient(0, 0, 0, height,
                    0xFF101426, 0xFF171136, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(null);

            final long now = System.nanoTime();
            if (startNanos == 0) {
                startNanos = now;
            }
            final float seconds = (now - startNanos) / 1_000_000_000f;

            // Входящее сообщение слева.
            drawTrackRow(canvas, width, height, dp(14), height * 0.30f, false, seconds, 0f);
            // Исходящее справа (акцентное).
            drawTrackRow(canvas, width, height, width - dp(14) - dp(190), height * 0.56f, true, seconds, 1.1f);

            drawText(canvas, text, "ТРЕК В СООБЩЕНИИ · PLAY В ОДИН ТАП", width / 2f, height - dp(9),
                    7, 0x66FFFFFF, false, Paint.Align.CENTER);

            if (running && NkgramM3.animationsEnabled()) {
                postInvalidateOnAnimation();
            }
        }

        private void drawTrackRow(Canvas canvas, int width, int height, float left, float top,
                                  boolean outgoing, float seconds, float phase) {
            final float rowWidth = Math.min(dp(190), width - dp(28));
            bubble.set(left, top, left + rowWidth, top + dp(46));
            fill.setColor(outgoing ? 0xFF2B3E6B : 0x1FFFFFFF);
            canvas.drawRoundRect(bubble, dp(14), dp(14), fill);

            final float coverLeft = bubble.left + dp(6);
            cover.set(coverLeft, bubble.top + dp(6), coverLeft + dp(34), bubble.top + dp(40));
            fill.setShader(new LinearGradient(cover.left, cover.top, cover.right, cover.bottom,
                    0xFF6C8BFF, 0xFFFF7BA8, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(cover, dp(8), dp(8), fill);
            fill.setShader(null);

            final float textLeft = cover.right + dp(8);
            fill.setColor(0xE6FFFFFF);
            canvas.drawRoundRect(textLeft, bubble.top + dp(12), Math.min(bubble.right - dp(34), textLeft + dp(70)),
                    bubble.top + dp(16), dp(2f), dp(2f), fill);
            fill.setColor(0x80FFFFFF);
            canvas.drawRoundRect(textLeft, bubble.top + dp(21), Math.min(bubble.right - dp(34), textLeft + dp(46)),
                    bubble.top + dp(24.5f), dp(1.7f), dp(1.7f), fill);

            // Мини-волна.
            final float waveY = bubble.bottom - dp(10);
            for (int i = 0; i < 12; i++) {
                final float barHeight = dp(2f) + dp(5f) * (0.5f + 0.5f * (float) Math.sin(
                        seconds * 4.2f + i * 0.7f + phase));
                fill.setColor(0x99FFFFFF);
                canvas.drawRect(textLeft + i * dp(3.4f), waveY - barHeight / 2f,
                        textLeft + i * dp(3.4f) + dp(1.6f), waveY + barHeight / 2f, fill);
            }

            // Кнопка play.
            final float buttonX = bubble.right - dp(18);
            final float buttonY = bubble.centerY();
            fill.setColor(outgoing ? 0xFFB3D2FF : 0xFF80C8FF);
            canvas.drawCircle(buttonX, buttonY, dp(11), fill);
            fill.setColor(0xFF10131F);
            triangle.reset();
            triangle.moveTo(buttonX - dp(2.6f), buttonY - dp(4.4f));
            triangle.lineTo(buttonX + dp(4.2f), buttonY);
            triangle.lineTo(buttonX - dp(2.6f), buttonY + dp(4.4f));
            triangle.close();
            canvas.drawPath(triangle, fill);
        }
    }

    /* ============================ Пагинатор ============================ */

    /**
     * Мини-пагинатор: страница едет за пальцем, на отпускании доводится до целой.
     * Свой, а не {@code ViewPagerFixed}: у того логика завязана на таб-бар, а здесь
     * нужны ровно три готовых View и предсказуемое поведение внутри диалога.
     */

    /* ============================ Превью 14.0: свой пакет ============================ */

    /** Анимированный переход org.telegram.messenger -> org.nkgram.messenger. */
    private static final class PackagePreview extends View {

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private long startNanos;
        private boolean running;

        PackagePreview(Context context) {
            super(context);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            running = true;
            startNanos = 0;
            postInvalidateOnAnimation();
        }

        @Override
        protected void onDetachedFromWindow() {
            running = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int width = getWidth();
            final int height = getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }
            clipRounded(canvas, width, height, dp(24), clip);

            fill.setShader(new LinearGradient(0, 0, width, height,
                    0xFF0E1B2E, 0xFF1B1236, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(new RadialGradient(width * 0.85f, height * 0.15f, height * 0.95f,
                    new int[]{0x554D8BFF, 0x004D8BFF}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(null);

            final long now = System.nanoTime();
            if (startNanos == 0) {
                startNanos = now;
            }
            final float seconds = (now - startNanos) / 1_000_000_000f;
            final float loop = seconds % 5f;
            final float reveal = Math.max(0f, Math.min(1f, (loop - 0.7f) / 0.9f));

            drawText(canvas, text, "org.telegram.messenger", width / 2f, height * 0.36f, 12,
                    ColorUtils.setAlphaComponent(0xFF9FB3D9, (int) (255 * (1f - 0.45f * reveal))), false, Paint.Align.CENTER);
            if (reveal > 0f) {
                stroke.setColor(0xFFFF5A5A);
                stroke.setStrokeWidth(dp(1.3f));
                final float half = width * 0.30f * reveal;
                canvas.drawLine(width / 2f - half, height * 0.36f, width / 2f + half, height * 0.36f, stroke);
            }
            if (reveal > 0f) {
                final float scale = 0.85f + 0.15f * reveal;
                text.setShadowLayer(dp(10), 0, 0, ColorUtils.setAlphaComponent(NkgramM3Colors.primary(), (int) (190 * reveal)));
                canvas.save();
                canvas.scale(scale, scale, width / 2f, height * 0.56f);
                drawText(canvas, text, "org.nkgram.messenger", width / 2f, height * 0.56f, 15,
                        NkgramM3Colors.primary(), true, Paint.Align.CENTER);
                canvas.restore();
                text.setShadowLayer(0, 0, 0, 0);
            }
            drawText(canvas, text, "СТАВИТСЯ ОТДЕЛЬНО ОТ TELEGRAM", width / 2f, height - dp(15), 8,
                    ColorUtils.setAlphaComponent(NkgramM3Colors.onSurfaceVariant(), 190), false, Paint.Align.CENTER);

            if (running && NkgramM3.animationsEnabled()) {
                postInvalidateOnAnimation();
            }
        }
    }

    /* ============================ Превью 14.0: огоньки ============================ */

    /** Строки чатов с огоньком и числом: красный / серый / жёлтый. */
    private static final class StreakPreview extends View {

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint flame = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint avatar = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final Path flamePath = new Path();
        private long startNanos;
        private boolean running;

        StreakPreview(Context context) {
            super(context);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            running = true;
            startNanos = 0;
            postInvalidateOnAnimation();
        }

        @Override
        protected void onDetachedFromWindow() {
            running = false;
            super.onDetachedFromWindow();
        }

        private void drawFlame(Canvas canvas, float cx, float cy, float size, int color) {
            final float top = cy - size / 2f;
            final float bottom = cy + size / 2f;
            final float h = size;
            flamePath.reset();
            flamePath.moveTo(cx, bottom);
            flamePath.cubicTo(cx - h * 0.52f, bottom, cx - h * 0.55f, cy - h * 0.05f, cx - h * 0.10f, top);
            flamePath.cubicTo(cx - h * 0.02f, cy - h * 0.30f, cx + h * 0.10f, cy - h * 0.28f, cx + h * 0.10f, cy - h * 0.02f);
            flamePath.cubicTo(cx + h * 0.18f, cy - h * 0.20f, cx + h * 0.36f, cy - h * 0.18f, cx + h * 0.34f, cy + h * 0.02f);
            flamePath.cubicTo(cx + h * 0.52f, cy + h * 0.20f, cx + h * 0.46f, bottom, cx, bottom);
            flamePath.close();
            flame.setColor(color);
            canvas.drawPath(flamePath, flame);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int width = getWidth();
            final int height = getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }
            clipRounded(canvas, width, height, dp(24), clip);
            fill.setShader(new LinearGradient(0, 0, width, height,
                    0xFF1B1024, 0xFF2B1620, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(new RadialGradient(width * 0.2f, height * 0.2f, height,
                    new int[]{0x55E53935, 0x00E53935}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(null);

            final long now = System.nanoTime();
            if (startNanos == 0) {
                startNanos = now;
            }
            final float seconds = (now - startNanos) / 1_000_000_000f;
            final String[] names = {"Аня", "Максим", "Олег"};
            final int[] counts = {12, 5, 0};
            final int[] colors = {0xFFE53935, 0xFF9E9E9E, 0xFFF9A825};
            final float rowHeight = height * 0.23f;
            final float startY = height * 0.20f;
            for (int i = 0; i < names.length; i++) {
                final float cy = startY + i * rowHeight;
                fill.setColor(0x22FFFFFF);
                canvas.drawRoundRect(width * 0.07f, cy - rowHeight * 0.40f, width * 0.93f, cy + rowHeight * 0.40f,
                        dp(16), dp(16), fill);
                avatar.setColor(ColorUtils.setAlphaComponent(colors[i], 190));
                canvas.drawCircle(width * 0.15f, cy, dp(17), avatar);
                drawText(canvas, text, names[i], width * 0.24f, cy, 13, 0xFFFFFFFF, true, Paint.Align.LEFT);
                final float nameWidth = text.measureText(names[i]);
                final float flicker = 1f + 0.08f * (float) Math.sin(seconds * 6f + i * 1.3f);
                final float fx = width * 0.24f + nameWidth + dp(10);
                drawFlame(canvas, fx, cy, dp(17) * flicker, colors[i]);
                drawText(canvas, text, String.valueOf(counts[i]), fx + dp(18), cy, 13, colors[i], true, Paint.Align.LEFT);
            }
            drawText(canvas, text, "ОГОНЁК · ЧАТ · ПРОФИЛЬ · СПИСОК ЧАТОВ", width / 2f, height - dp(13), 8,
                    ColorUtils.setAlphaComponent(NkgramM3Colors.onSurfaceVariant(), 190), false, Paint.Align.CENTER);

            if (running && NkgramM3.animationsEnabled()) {
                postInvalidateOnAnimation();
            }
        }
    }

    /* ============================ Превью 14.0: плагины ============================ */

    /** Орбита вокруг значка плагина: скоро. */
    private static final class PluginsPreview extends View {

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint accent = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final android.graphics.RectF orbit = new android.graphics.RectF();
        private long startNanos;
        private boolean running;

        PluginsPreview(Context context) {
            super(context);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            running = true;
            startNanos = 0;
            postInvalidateOnAnimation();
        }

        @Override
        protected void onDetachedFromWindow() {
            running = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int width = getWidth();
            final int height = getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }
            clipRounded(canvas, width, height, dp(24), clip);
            fill.setShader(new LinearGradient(0, 0, width, height,
                    0xFF101A33, 0xFF24103B, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(new RadialGradient(width * 0.5f, height * 0.45f, height * 0.8f,
                    new int[]{0x667C4DFF, 0x007C4DFF}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(null);

            final long now = System.nanoTime();
            if (startNanos == 0) {
                startNanos = now;
            }
            final float seconds = (now - startNanos) / 1_000_000_000f;
            final float cx = width / 2f;
            final float cy = height * 0.48f;
            final float radius = dp(46);

            accent.setStyle(Paint.Style.STROKE);
            accent.setStrokeWidth(dp(1.5f));
            accent.setColor(0x66B9A0FF);
            orbit.set(cx - radius, cy - radius, cx + radius, cy + radius);
            canvas.drawArc(orbit, 0, 360, false, accent);
            accent.setStyle(Paint.Style.FILL);

            // центральный значок «плагин»
            fill.setColor(0xFF7C4DFF);
            canvas.drawRoundRect(cx - dp(16), cy - dp(16), cx + dp(16), cy + dp(16), dp(8), dp(8), fill);
            canvas.drawCircle(cx, cy - dp(16), dp(6), fill);

            for (int i = 0; i < 3; i++) {
                final double angle = seconds * 1.2f + i * (Math.PI * 2 / 3);
                final float x = cx + (float) Math.cos(angle) * radius;
                final float y = cy + (float) Math.sin(angle) * radius;
                dot.setColor(i == 0 ? 0xFFFFFFFF : (i == 1 ? 0xFFB9A0FF : 0xFF66D9FF));
                canvas.drawCircle(x, y, dp(4), dot);
            }

            drawText(canvas, text, "PLUGINS", cx, height - dp(34), 13, 0xFFFFFFFF, true, Paint.Align.CENTER);
            drawText(canvas, text, "СКОРО", cx, height - dp(16), 8, 0xFFB9A0FF, true, Paint.Align.CENTER);

            if (running && NkgramM3.animationsEnabled()) {
                postInvalidateOnAnimation();
            }
        }
    }

    /* ============================ Превью 14.0: исходники на GitHub ============================ */

    /** Ветка-граф и карточка репозитория. */
    private static final class GithubPreview extends View {

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint accent = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private long startNanos;
        private boolean running;

        GithubPreview(Context context) {
            super(context);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            running = true;
            startNanos = 0;
            postInvalidateOnAnimation();
        }

        @Override
        protected void onDetachedFromWindow() {
            running = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int width = getWidth();
            final int height = getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }
            clipRounded(canvas, width, height, dp(24), clip);
            fill.setShader(new LinearGradient(0, 0, width, height,
                    0xFF0B1220, 0xFF0E1D2C, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(new RadialGradient(width * 0.8f, height * 0.2f, height,
                    new int[]{0x5534D058, 0x0034D058}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(null);

            final long now = System.nanoTime();
            if (startNanos == 0) {
                startNanos = now;
            }
            final float seconds = (now - startNanos) / 1_000_000_000f;
            final float cx = width / 2f;
            final float cy = height * 0.38f;

            // граф ветки
            accent.setColor(0xFF34D058);
            accent.setStrokeWidth(dp(2f));
            canvas.drawLine(cx - dp(30), cy - dp(14), cx - dp(30), cy + dp(14), accent);
            canvas.drawLine(cx - dp(30), cy - dp(14), cx + dp(18), cy - dp(14), accent);
            canvas.drawLine(cx - dp(30), cy + dp(14), cx + dp(18), cy + dp(14), accent);
            accent.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx - dp(30), cy - dp(14), dp(5), accent);
            canvas.drawCircle(cx - dp(30), cy + dp(14), dp(5), accent);
            canvas.drawCircle(cx + dp(18), cy - dp(14), dp(5), accent);
            canvas.drawCircle(cx + dp(18), cy + dp(14), dp(5), accent);

            drawText(canvas, text, "github.com", cx, height * 0.64f, 15, 0xFFFFFFFF, true, Paint.Align.CENTER);
            drawText(canvas, text, "NKgram / android", cx, height * 0.78f, 11,
                    ColorUtils.setAlphaComponent(0xFFFFFFFF, 200), false, Paint.Align.CENTER);
            drawText(canvas, text, "OPEN SOURCE", cx, height - dp(14), 8,
                    ColorUtils.setAlphaComponent(0xFF34D058, (int) (180 + 60 * Math.sin(seconds * 2f))), true, Paint.Align.CENTER);

            if (running && NkgramM3.animationsEnabled()) {
                postInvalidateOnAnimation();
            }
        }
    }

    /** Превью Fluent: тёмное окно Windows 11, акриловая карточка и квадратные элементы 4 dp. */
    private static final class FluentPreview extends View {

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private long startNanos;
        private boolean running;

        FluentPreview(Context context) {
            super(context);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            running = true;
            startNanos = 0;
            postInvalidateOnAnimation();
        }

        @Override
        protected void onDetachedFromWindow() {
            running = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int width = getWidth();
            final int height = getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }
            clipRounded(canvas, width, height, dp(24), clip);
            fill.setShader(new LinearGradient(0, 0, width, height,
                    0xFF15171C, 0xFF1E232B, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(new RadialGradient(width * 0.78f, height * 0.18f, height * 0.9f,
                    new int[]{0x4460CDFF, 0x0060CDFF}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, fill);
            fill.setShader(null);

            final long now = System.nanoTime();
            if (startNanos == 0) {
                startNanos = now;
            }
            final float seconds = (now - startNanos) / 1_000_000_000f;
            final float bob = (float) Math.sin(seconds * 1.6f) * dp(1.5f);

            final float cardL = width * 0.10f;
            final float cardT = height * 0.16f + bob;
            final float cardR = width * 0.90f;
            final float cardB = height * 0.62f + bob;
            fill.setColor(0xFF2B2B2B);
            canvas.drawRoundRect(cardL, cardT, cardR, cardB, dp(4), dp(4), fill);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(Math.max(1, dp(1)));
            stroke.setColor(0xFF3D3D3D);
            canvas.drawRoundRect(cardL, cardT, cardR, cardB, dp(4), dp(4), stroke);
            stroke.setStyle(Paint.Style.FILL);

            fill.setColor(0xFF60CDFF);
            canvas.drawRoundRect(cardL + dp(12), cardT + dp(11), cardL + dp(34), cardT + dp(33), dp(4), dp(4), fill);
            drawText(canvas, text, "Fluent", cardL + dp(44), cardT + dp(27), 17, 0xFFFFFFFF, true, Paint.Align.LEFT);
            drawText(canvas, text, "Windows 11 · акрил · 4 dp", cardL + dp(12), cardT + dp(52), 10, 0xFFC9C9C9, false, Paint.Align.LEFT);
            fill.setColor(0xFF60CDFF);
            canvas.drawRoundRect(cardL + dp(12), cardT + dp(66), cardL + dp(96), cardT + dp(86), dp(4), dp(4), fill);
            drawText(canvas, text, "Открыть", cardL + dp(54), cardT + dp(80), 10, 0xFF000000, true, Paint.Align.CENTER);
            fill.setColor(0xFF3A3A3A);
            canvas.drawRoundRect(cardL + dp(102), cardT + dp(66), cardL + dp(160), cardT + dp(86), dp(4), dp(4), fill);

            fill.setColor(0xFF2B2B2B);
            canvas.drawRoundRect(width * 0.14f, height * 0.74f, width * 0.86f, height * 0.88f, dp(4), dp(4), fill);
            fill.setColor(0xFF60CDFF);
            canvas.drawRoundRect(width * 0.19f, height * 0.77f, width * 0.37f, height * 0.85f, dp(4), dp(4), fill);
            fill.setColor(0xFF4A4F57);
            canvas.drawRoundRect(width * 0.41f, height * 0.77f, width * 0.59f, height * 0.85f, dp(4), dp(4), fill);
            canvas.drawRoundRect(width * 0.63f, height * 0.77f, width * 0.81f, height * 0.85f, dp(4), dp(4), fill);

            drawText(canvas, text, "FLUENT · WINDOWS 11", width / 2f, height - dp(10), 8,
                    ColorUtils.setAlphaComponent(0xFF60CDFF, (int) (180 + 60 * Math.sin(seconds * 2f))),
                    true, Paint.Align.CENTER);

            if (running && NkgramM3.animationsEnabled()) {
                postInvalidateOnAnimation();
            }
        }
    }

    private static final class Pager extends FrameLayout {

        private final java.util.ArrayList<View> pages = new java.util.ArrayList<>();
        private int page;
        private boolean dragging;
        private float downX;
        private ValueAnimator animator;
        private Runnable onPageChanged;

        Pager(Context context) {
            super(context);
            setClipChildren(true);
        }

        void setPages(View[] views) {
            removeAllViews();
            pages.clear();
            for (int i = 0; i < views.length; i++) {
                final View view = views[i];
                addView(view, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
                view.setVisibility(i == 0 ? VISIBLE : INVISIBLE);
                pages.add(view);
            }
            page = 0;
        }

        void setOnPageChanged(Runnable listener) {
            onPageChanged = listener;
        }

        int getPage() {
            return page;
        }

        void next() {
            if (page < pages.size() - 1) {
                animateTo(page + 1);
            }
        }

        void stopAnimations() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            final int width = Math.max(1, getWidth());
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (pages.isEmpty()) {
                        return false;
                    }
                    stopAnimations();
                    downX = event.getX();
                    dragging = true;
                    final ViewParent parent = getParent();
                    if (parent != null) {
                        parent.requestDisallowInterceptTouchEvent(true);
                    }
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (!dragging || pages.isEmpty()) {
                        return false;
                    }
                    float dx = event.getX() - downX;
                    if ((page == 0 && dx > 0) || (page == pages.size() - 1 && dx < 0)) {
                        dx *= 0.35f;
                    }
                    pages.get(page).setTranslationX(dx);
                    final int neighbour = dx < 0 ? page + 1 : page - 1;
                    if (neighbour >= 0 && neighbour < pages.size()) {
                        final View view = pages.get(neighbour);
                        view.setVisibility(VISIBLE);
                        view.setTranslationX((dx < 0 ? width : -width) + dx);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    if (!dragging || pages.isEmpty()) {
                        return false;
                    }
                    dragging = false;
                    final float dx = event.getX() - downX;
                    final float threshold = width * 0.2f;
                    if (dx <= -threshold && page < pages.size() - 1) {
                        animateTo(page + 1);
                    } else if (dx >= threshold && page > 0) {
                        animateTo(page - 1);
                    } else {
                        animateBack();
                    }
                    return true;
                }
                default:
                    return super.onTouchEvent(event);
            }
        }

        private void animateTo(final int target) {
            final int width = Math.max(1, getWidth());
            final View current = pages.get(page);
            final View next = pages.get(target);
            next.setVisibility(VISIBLE);
            final float fromCurrent = current.getTranslationX();
            final float toCurrent = target > page ? -width : width;
            final float fromNext = target > page ? width + fromCurrent : -width + fromCurrent;

            final ValueAnimator valueAnimator = ValueAnimator.ofFloat(0f, 1f);
            valueAnimator.setDuration(NkgramM3.animationsEnabled() ? 300 : 0);
            valueAnimator.setInterpolator(NkgramM3.emphasized());
            valueAnimator.addUpdateListener(a -> {
                final float t = (float) a.getAnimatedValue();
                current.setTranslationX(fromCurrent + (toCurrent - fromCurrent) * t);
                next.setTranslationX(fromNext + (0f - fromNext) * t);
            });
            valueAnimator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (animator == animation) {
                        animator = null;
                    }
                    commit(target);
                }
            });
            animator = valueAnimator;
            valueAnimator.start();
        }

        private void animateBack() {
            final int width = Math.max(1, getWidth());
            final View current = pages.get(page);
            final float fromCurrent = current.getTranslationX();
            final View neighbour = fromCurrent < 0 ? pageAt(page + 1) : pageAt(page - 1);
            final float neighbourTarget = fromCurrent < 0 ? width : -width;
            final float neighbourFrom = neighbour != null ? neighbour.getTranslationX() : 0f;

            final ValueAnimator valueAnimator = ValueAnimator.ofFloat(0f, 1f);
            valueAnimator.setDuration(NkgramM3.animationsEnabled() ? 240 : 0);
            valueAnimator.setInterpolator(NkgramM3.emphasizedDecelerate());
            valueAnimator.addUpdateListener(a -> {
                final float t = (float) a.getAnimatedValue();
                current.setTranslationX(fromCurrent * (1f - t));
                if (neighbour != null) {
                    neighbour.setTranslationX(neighbourFrom + (neighbourTarget - neighbourFrom) * t);
                }
            });
            valueAnimator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (animator == animation) {
                        animator = null;
                    }
                    commit(page);
                }
            });
            animator = valueAnimator;
            valueAnimator.start();
        }

        @Nullable
        private View pageAt(int index) {
            return index >= 0 && index < pages.size() ? pages.get(index) : null;
        }

        private void commit(int target) {
            for (int i = 0; i < pages.size(); i++) {
                final View view = pages.get(i);
                view.setTranslationX(0f);
                view.setVisibility(i == target ? VISIBLE : INVISIBLE);
            }
            final boolean changed = page != target;
            page = target;
            if (changed && onPageChanged != null) {
                onPageChanged.run();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            stopAnimations();
            super.onDetachedFromWindow();
        }
    }

    /* ============================ Индикатор ============================ */

    /** Пилюли: активная растягивается и красится в primary. */
    private static final class Dots extends View {

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int count;
        private float position;
        private ValueAnimator animator;

        Dots(Context context, int count) {
            super(context);
            this.count = Math.max(1, count);
        }

        void setPosition(int page) {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            if (!NkgramM3.animationsEnabled()) {
                position = page;
                invalidate();
                return;
            }
            final ValueAnimator valueAnimator = ValueAnimator.ofFloat(position, page);
            valueAnimator.setDuration(220);
            valueAnimator.setInterpolator(NkgramM3.emphasized());
            valueAnimator.addUpdateListener(a -> {
                position = (float) a.getAnimatedValue();
                invalidate();
            });
            animator = valueAnimator;
            valueAnimator.start();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final float gap = dp(6);
            final float height = Math.min(getHeight(), dp(7));
            float total = 0f;
            for (int i = 0; i < count; i++) {
                total += width(i) + (i == count - 1 ? 0 : gap);
            }
            float x = (getWidth() - total) / 2f;
            final float centerY = getHeight() / 2f;
            for (int i = 0; i < count; i++) {
                final float w = width(i);
                final float selected = Math.max(0f, 1f - Math.abs(position - i));
                paint.setColor(ColorUtils.blendARGB(
                        NkgramM3.alpha(NkgramM3Colors.onSurfaceVariant(), 0.32f),
                        NkgramM3Colors.primary(), selected));
                final RectF rect = new RectF(x, centerY - height / 2f, x + w, centerY + height / 2f);
                canvas.drawRoundRect(rect, height / 2f, height / 2f, paint);
                x += w + gap;
            }
        }

        private float width(int index) {
            final float selected = Math.max(0f, 1f - Math.abs(position - index));
            return dp(7) + dp(13) * selected;
        }

        @Override
        protected void onDetachedFromWindow() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            super.onDetachedFromWindow();
        }
    }
}
