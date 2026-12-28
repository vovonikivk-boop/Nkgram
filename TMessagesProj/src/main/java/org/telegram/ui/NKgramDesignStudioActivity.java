package org.telegram.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.TextPaint;
import android.view.View;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;
import org.telegram.ui.ActionBar.NkgramM3Dynamic;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

import java.util.Random;

/**
 * NKgram: «Студия оформления» — готовые стили одним тапом.
 * <p>
 * Отличие от «Вида приложения» в том, что здесь настраивается не отдельный переключатель,
 * а весь характер интерфейса целиком: акцент, тон поверхностей, контраст, скругления,
 * плотность списка и стекло применяются вместе, как один пакет.
 * <p>
 * Сверху — живое превью: оно рисуется теми же токенами, что и настоящее приложение
 * (шапка, карточки чатов, пузырь и поле ввода), поэтому сразу видно, что получится.
 * Любая правка ползунков в других разделах делает стиль «своим» — студия это показывает.
 */
public class NKgramDesignStudioActivity extends NKgramSettingsBase {

    private static final String[] PREVIEW_NAMES = {"Алексей", "Мария", "Рабочий чат"};
    private static final String[] PREVIEW_MESSAGES = {
            "Привет! Как дела?", "Отправил файлы, посмотри", "Созвон в 18:00?"
    };

    /**
     * Стилевой пакет: одно решение на все параметры оформления.
     * Поля намеренно простые — их легко сравнить с текущими настройками, чтобы
     * подсветить активный стиль.
     */
    private static final class Style {
        final String name;
        final String subtitle;
        final boolean material3;
        /** Пресет для «Вида приложения»: 0 классика, 1 Material 3, -1 свой. */
        final int preset;
        final boolean dynamic;
        final int palette;
        final int tint;
        final int contrast;
        final int cardRadius;
        final int pillRadius;
        final int density;
        final boolean glass;

        Style(String name, String subtitle, boolean material3, int preset, boolean dynamic,
              int palette, int tint, int contrast, int cardRadius, int pillRadius,
              int density, boolean glass) {
            this.name = name;
            this.subtitle = subtitle;
            this.material3 = material3;
            this.preset = preset;
            this.dynamic = dynamic;
            this.palette = palette;
            this.tint = tint;
            this.contrast = contrast;
            this.cardRadius = cardRadius;
            this.pillRadius = pillRadius;
            this.density = density;
            this.glass = glass;
        }

        /** Совпадают ли текущие настройки с этим пакетом. */
        boolean matches() {
            if (SharedConfig.nkgram_material3 != material3) {
                return false;
            }
            if (SharedConfig.nkgram_fluent != (preset == SharedConfig.NKGRAM_PRESET_FLUENT)) {
                return false;
            }
            if (SharedConfig.nkgram_m3_surface_tint != tint
                    || SharedConfig.nkgram_m3_contrast != contrast
                    || Math.abs(SharedConfig.nkgram_card_radius - cardRadius) > 1
                    || Math.abs(SharedConfig.nkgram_pill_radius - pillRadius) > 1
                    || Math.abs(SharedConfig.nkgram_list_row_height - density) > 1) {
                return false;
            }
            if (!material3) {
                return true;
            }
            if (SharedConfig.nkgram_m3_dynamic != dynamic) {
                return false;
            }
            // при системных цветах ручная палитра не действует — её не сравниваем
            return dynamic || SharedConfig.nkgram_m3_palette == palette;
        }
    }

    private static final Style[] STYLES = {
            new Style("NK Expressive", "Материал You, крупные карточки, плотность 72",
                    true, SharedConfig.NKGRAM_PRESET_MATERIAL3, true,
                    0, SharedConfig.NKGRAM_TINT_AUTO, 0, 18, 24, 72, false),
            new Style("Тёплая бумага", "Янтарный акцент и тёплые фоны, скругления 22",
                    true, -1, false,
                    3, SharedConfig.NKGRAM_TINT_WARM, 0, 22, 26, 76, false),
            new Style("Ночной графит", "Сдержанный графит, холодные фоны, средний контраст",
                    true, -1, false,
                    5, SharedConfig.NKGRAM_TINT_COOL, 1, 14, 20, 68, false),
            new Style("Неон", "Розовый акцент, высокий контраст, крупные скругления",
                    true, -1, false,
                    4, SharedConfig.NKGRAM_TINT_COOL, 2, 24, 28, 70, false),
            new Style("Минимал", "Монохром, тонкие скругления, плотный список",
                    true, -1, false,
                    5, SharedConfig.NKGRAM_TINT_MONO, 2, 10, 16, 62, false),
            new Style("Мягкое стекло", "Классика с размытыми панелями и стеклянными пузырями",
                    false, SharedConfig.NKGRAM_PRESET_CLASSIC, false,
                    0, SharedConfig.NKGRAM_TINT_AUTO, 0, 16, 24, 72, true),
            new Style("Liquid Glass", "Прозрачное стекло, блики и преломление, крупные скругления",
                    true, SharedConfig.NKGRAM_PRESET_MATERIAL3, true,
                    0, SharedConfig.NKGRAM_TINT_AUTO, 0, 24, 28, 72, true),
            new Style("Fluent", "Windows 11: акрил, тонкие рамки, квадратные формы 4 dp",
                    true, SharedConfig.NKGRAM_PRESET_FLUENT, false,
                    0, SharedConfig.NKGRAM_TINT_AUTO, 0, 4, 4, 68, false),
    };

    private final Random random = new Random();

    @Override
    public View createView(Context context) {
        buildSettingsView(context, "Студия оформления");

        addHeader("Стиль");

        final DesignPreviewView preview = new DesignPreviewView(context);
        cards.addView(preview, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addSettingsCell("Текущий стиль", currentStyle() == null ? "Свой" : currentStyle().name, null);

        addInfo("Выберите готовый пакет — акцент, фоны, контраст, скругления, плотность и стекло "
                + "применятся вместе. Превью сверху собрано из тех же токенов, что и настоящие "
                + "экран: шапка, карточки чатов, пузырь и поле ввода.");

        for (int i = 0; i < STYLES.length; i++) {
            final Style style = STYLES[i];
            // описание стиля — подписью под названием, а не значением справа:
            // так строка читается на любой ширине экрана
            addNavigationCell(R.drawable.nk_m3_palette, style.name, style.subtitle,
                    () -> applyStyle(style));
        }

        addSettingsCell("Случайный стиль", "Подобрать настроение наугад", this::applyRandomStyle);

        addHeader("Тон поверхностей");

        addChoiceCell("Фон интерфейса", SharedConfig.NKGRAM_M3_TINT_NAMES,
                Math.max(0, Math.min(SharedConfig.NKGRAM_M3_TINT_NAMES.length - 1,
                        SharedConfig.nkgram_m3_surface_tint)),
                which -> {
                    SharedConfig.nkgram_m3_surface_tint = which;
                    SharedConfig.saveNkgramStyle();
                    SharedConfig.markNkgramStyleCustom();
                    refreshThemeEverywhere();
                    rebuildScreen();
                });

        addInfo("Тон меняет только поверхности — фоны, карточки, меню и обводки. Акцент остаётся "
                + "прежним, поэтому палитра и «цвета системы» продолжают работать.");

        addHeader("Сброс");

        addSettingsCell("Классика", "Вернуть обычный вид приложения",
                () -> applyPreset(SharedConfig.NKGRAM_PRESET_CLASSIC));

        addInfo("Стили можно свободно сочетать с ползунками из «Вида приложения»: как только вы "
                + "поправите радиус или плотность вручную, студия покажет «Свой» стиль.");

        return fragmentView;
    }

    /* ============================ Применение ============================ */

    private void applyStyle(Style style) {
        SharedConfig.nkgram_material3 = style.material3;
        SharedConfig.nkgram_fluent = style.preset == SharedConfig.NKGRAM_PRESET_FLUENT;
        SharedConfig.nkgram_ui_preset = style.preset;
        // системные цвета имеет смысл включать только внутри Material 3
        SharedConfig.nkgram_m3_dynamic = style.material3 && style.dynamic && !SharedConfig.nkgram_fluent;
        SharedConfig.nkgram_m3_palette = Math.max(0, Math.min(
                SharedConfig.NKGRAM_M3_SEED_NAMES.length - 1, style.palette));
        SharedConfig.nkgram_m3_surface_tint = style.tint;
        SharedConfig.nkgram_m3_contrast = style.contrast;
        SharedConfig.nkgram_card_radius = style.cardRadius;
        SharedConfig.nkgram_pill_radius = style.pillRadius;
        SharedConfig.nkgram_list_row_height = style.density;
        // пакет «Материал 3» всегда подтягивает новый вид профиля, списка и панели ввода
        SharedConfig.nkgram_profile_redesign = style.material3;
        SharedConfig.nkgram_chats_redesign = style.material3;
        SharedConfig.nkgram_chat_redesign = style.material3;
        SharedConfig.nkgram_glass_alpha = style.material3 ? 255 : 100;
        SharedConfig.setNkgramGlass(style.glass);
        final boolean liquidGlass = "Liquid Glass".equals(style.name);
        org.telegram.messenger.MessagesController.getGlobalMainSettings().edit()
                .putBoolean("nkgram_liquid_glass_everywhere", liquidGlass).apply();
        if (liquidGlass && android.os.Build.VERSION.SDK_INT >= 33
                && !org.telegram.messenger.LiteMode.isEnabled(org.telegram.messenger.LiteMode.FLAG_LIQUID_GLASS)) {
            org.telegram.messenger.LiteMode.toggleFlag(org.telegram.messenger.LiteMode.FLAG_LIQUID_GLASS, true);
        }
        SharedConfig.saveNkgramStyle();
        refreshThemeEverywhere();
        rebuildScreen();
    }

    private void applyPreset(int preset) {
        SharedConfig.applyNkgramPreset(preset);
        // сброс пресета тоже должен вернуть «нейтральные» фоны и выключить стекло в M3
        SharedConfig.nkgram_m3_surface_tint = SharedConfig.NKGRAM_TINT_AUTO;
        SharedConfig.nkgram_m3_contrast = 0;
        SharedConfig.setNkgramGlass(preset == SharedConfig.NKGRAM_PRESET_CLASSIC);
        SharedConfig.saveNkgramStyle();
        refreshThemeEverywhere();
        rebuildScreen();
    }

    private void applyRandomStyle() {
        int index = random.nextInt(STYLES.length);
        final Style current = currentStyle();
        if (current != null && STYLES[index] == current && STYLES.length > 1) {
            index = (index + 1) % STYLES.length;
        }
        applyStyle(STYLES[index]);
    }

    /**
     * Пересобрать цвета приложения: M3-слой читается прямо из {@link Theme#getColor(int)},
     * поэтому стиль применяется сразу, без перезапуска.
     */
    private void refreshThemeEverywhere() {
        NkgramM3Dynamic.invalidate();
        NkgramM3Colors.invalidate();
        try {
            Theme.refreshThemeColors();
        } catch (Exception ignore) {
            // тема ещё не загружена — цвета придут при следующем обновлении
        }
        try {
            NotificationCenter.getInstance(UserConfig.selectedAccount)
                    .postNotificationName(NotificationCenter.dialogsNeedReload);
        } catch (Throwable ignore) {
        }
    }

    /** Вёрстка экрана зависит от режима: в M3 другие карточки, свитчи и разделы. */
    private void rebuildScreen() {
        AndroidUtilities.runOnUIThread(() -> {
            if (getParentActivity() == null) {
                return;
            }
            finishFragment();
            presentFragment(new NKgramDesignStudioActivity());
        }, 80);
    }

    private static Style currentStyle() {
        for (Style style : STYLES) {
            if (style.matches()) {
                return style;
            }
        }
        return null;
    }

    private static int dp(float value) {
        return AndroidUtilities.dp(value);
    }

    /* ============================ Живое превью ============================ */

    /**
     * Мини-экран приложения: шапка, три карточки чатов, исходящий пузырь и поле ввода.
     * Цвета берутся из активной палитры, геометрия — из настроек, поэтому превью
     * меняется ровно так же, как настоящий интерфейс.
     */
    private static final class DesignPreviewView extends View {

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final Path arrow = new Path();
        private final RectF rect = new RectF();

        DesignPreviewView(Context context) {
            super(context);
            text.setAntiAlias(true);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            // мягкое появление: превью «оживает» после применения стиля
            if (NkgramM3.animationsEnabled()) {
                setAlpha(0f);
                setTranslationY(dp(8));
                animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(NkgramM3.DURATION_MEDIUM1)
                        .setInterpolator(NkgramM3.emphasizedDecelerate())
                        .start();
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), dp(280));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int width = getWidth();
            final int height = getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }

            final boolean m3 = SharedConfig.nkgram_material3;
            final int surface = m3 ? NkgramM3Colors.surfaceLow()
                    : Theme.getColor(Theme.key_windowBackgroundGray);
            final int card = m3 ? NkgramM3Colors.surfaceContainer()
                    : Theme.getColor(Theme.key_windowBackgroundWhite);
            final int onSurface = m3 ? NkgramM3Colors.onSurface()
                    : Theme.getColor(Theme.key_windowBackgroundWhiteBlackText);
            final int onVariant = m3 ? NkgramM3Colors.onSurfaceVariant()
                    : Theme.getColor(Theme.key_chats_message);
            final int accent = m3 ? NkgramM3Colors.primary()
                    : Theme.getColor(Theme.key_chats_actionBackground);
            final int onAccent = m3 ? NkgramM3Colors.onPrimary()
                    : Theme.getColor(Theme.key_chats_actionIcon);
            final int avatarFill = m3 ? NkgramM3Colors.primaryContainer() : accent;
            final int avatarText = m3 ? NkgramM3Colors.onPrimaryContainer() : onAccent;
            final int bubble = m3 ? NkgramM3Colors.primaryContainer()
                    : Theme.getColor(Theme.key_chat_outBubble);
            final int onBubble = m3 ? NkgramM3Colors.onPrimaryContainer()
                    : Theme.getColor(Theme.key_chat_messageTextOut);
            final int divider = m3 ? NkgramM3Colors.outlineVariant()
                    : Theme.getColor(Theme.key_divider);

            // ── «экран» со скруглением
            clip.reset();
            clip.addRoundRect(0, 0, width, height, dp(24), dp(24), Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);

            fill.setColor(surface);
            canvas.drawRect(0, 0, width, height, fill);

            /* ── шапка ── */
            final float pad = dp(12);
            final float headerHeight = dp(34);
            fill.setColor(card);
            canvas.drawRect(0, 0, width, headerHeight, fill);
            drawBaselineText(canvas, "NKgram", pad, headerHeight / 2f + dp(1), 14f,
                    onSurface, true, Paint.Align.LEFT);
            fill.setColor(accent);
            final float dotsStart = width - pad - dp(8);
            for (int i = 0; i < 3; i++) {
                canvas.drawCircle(dotsStart + i * dp(4), headerHeight / 2f + dp(1), dp(1.4f), fill);
            }

            /* ── список чатов ── */
            final float radius = dp(Math.min(SharedConfig.nkgramCardRadiusDp(), 20));
            final float rowHeight = Math.max(dp(34), Math.min(dp(46),
                    dp(SharedConfig.nkgram_list_row_height * 0.55f)));
            final float rowGap = dp(4);
            float top = headerHeight + dp(8);
            for (int i = 0; i < PREVIEW_NAMES.length; i++) {
                rect.set(dp(8), top, width - dp(8), top + rowHeight);
                fill.setColor(m3 ? card : ColorUtils.blendARGB(card, onSurface, 0.035f));
                canvas.drawRoundRect(rect, radius, radius, fill);

                final float avatarSize = rowHeight - dp(16);
                final float avatarLeft = dp(16);
                final float avatarTop = top + (rowHeight - avatarSize) / 2f;
                final float avatarRadius = dp(Math.min(SharedConfig.nkgramCardRadiusDp(), 20f) * 0.9f);
                rect.set(avatarLeft, avatarTop, avatarLeft + avatarSize, avatarTop + avatarSize);
                fill.setColor(avatarFill);
                canvas.drawRoundRect(rect, avatarRadius, avatarRadius, fill);
                drawCenteredText(canvas, PREVIEW_NAMES[i].substring(0, 1),
                        avatarLeft + avatarSize / 2f, avatarTop + avatarSize / 2f,
                        11f, avatarText, true);

                final float textLeft = avatarLeft + avatarSize + dp(9);
                drawBaselineText(canvas, PREVIEW_NAMES[i], textLeft, top + rowHeight * 0.40f,
                        12.5f, onSurface, m3, Paint.Align.LEFT);
                drawBaselineText(canvas, PREVIEW_MESSAGES[i], textLeft, top + rowHeight * 0.73f,
                        10.5f, onVariant, false, Paint.Align.LEFT);

                if (i == 1) {
                    final float badgeRadius = dp(7);
                    final float badgeX = width - dp(15) - badgeRadius;
                    final float badgeY = top + rowHeight * 0.55f;
                    fill.setColor(accent);
                    canvas.drawCircle(badgeX, badgeY, badgeRadius, fill);
                    drawCenteredText(canvas, "2", badgeX, badgeY, 9f, onAccent, true);
                }

                top += rowHeight + rowGap;
            }

            /* ── исходящий пузырь ── */
            final float inputHeight = dp(36);
            final float inputTop = height - dp(8) - inputHeight;
            final float bubbleHeight = dp(24);
            final float bubbleBottom = inputTop - dp(8);
            final float bubbleWidth = Math.min(width * 0.62f, dp(198));
            rect.set(width - dp(8) - bubbleWidth, bubbleBottom - bubbleHeight,
                    width - dp(8), bubbleBottom);
            fill.setColor(bubble);
            canvas.drawRoundRect(rect, dp(11), dp(11), fill);
            drawBaselineText(canvas, "Выглядит отлично", rect.left + dp(9),
                    rect.centerY() + dp(0.5f), 10f, onBubble, false, Paint.Align.LEFT);

            /* ── поле ввода ── */
            final float pillRadius = Math.min(dp(SharedConfig.nkgramPillRadiusDp()), inputHeight / 2f);
            rect.set(dp(8), inputTop, width - dp(8), inputTop + inputHeight);
            fill.setColor(card);
            canvas.drawRoundRect(rect, pillRadius, pillRadius, fill);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(0.8f));
            stroke.setColor(divider);
            canvas.drawRoundRect(rect, pillRadius, pillRadius, stroke);
            stroke.setStyle(Paint.Style.FILL);

            drawBaselineText(canvas, "Сообщение", rect.left + dp(14), rect.centerY() + dp(0.5f),
                    11f, onVariant, false, Paint.Align.LEFT);

            final float sendRadius = inputHeight / 2f - dp(3);
            final float sendX = rect.right - dp(6) - sendRadius;
            final float sendY = rect.centerY();
            fill.setColor(accent);
            canvas.drawCircle(sendX, sendY, sendRadius, fill);
            arrow.reset();
            arrow.moveTo(sendX - dp(2.2f), sendY - dp(4.2f));
            arrow.lineTo(sendX + dp(4.2f), sendY);
            arrow.lineTo(sendX - dp(2.2f), sendY + dp(4.2f));
            arrow.close();
            fill.setColor(onAccent);
            canvas.drawPath(arrow, fill);

            canvas.restore();
        }

        /** Текст, вертикально центрированный по {@code centerY}. */
        private void drawBaselineText(Canvas canvas, String value, float x, float centerY,
                                      float sizeDp, int color, boolean bold, Paint.Align align) {
            text.setTypeface(bold ? AndroidUtilities.bold() : android.graphics.Typeface.DEFAULT);
            text.setTextSize(dp(sizeDp));
            text.setColor(color);
            text.setTextAlign(align);
            canvas.drawText(value, x, centerY - (text.ascent() + text.descent()) / 2f, text);
        }

        private void drawCenteredText(Canvas canvas, String value, float cx, float cy,
                                      float sizeDp, int color, boolean bold) {
            drawBaselineText(canvas, value, cx, cy, sizeDp, color, bold, Paint.Align.CENTER);
        }
    }
}
