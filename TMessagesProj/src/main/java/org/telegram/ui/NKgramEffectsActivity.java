package org.telegram.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Build;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.SeekBar;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.NkgramFirefliesView;
import org.telegram.ui.Components.glass.NkgramBubbleGlass;
import org.telegram.ui.Components.glass.NkgramGlassVariant;
import org.telegram.ui.Components.glass.NkgramMenuGlassPreview;
import org.telegram.ui.Components.glass.NkgramTabsDragGlass;
import org.telegram.ui.Components.glass.NkgramTabsDragGlassPreview;

/**
 * NKgram: эффекты и стекло — размытие панелей и матовое стекло в пузырях.
 * <p>
 * Превью живые: сверху — настоящее стеклянное меню, собранное тем же движком, что и
 * попапы, ниже — образец нижней пилюли. Все ползунки читаются прямо из настроек,
 * поэтому картинка меняется на глазах.
 */
public class NKgramEffectsActivity extends NKgramSettingsBase {

    private BubbleGlassPreviewView bubbleGlassPreview;

    @Override
    public View createView(Context context) {
        buildSettingsView(context, "Эффекты и стекло");

        /*
         * NKgram, эксперимент: стекло не только там, где оно подключено вручную,
         * а во всех всплывающих окнах — меню «⋮», меню по зажатию сообщения
         * и ячейки, шторки и диалоги. У меню по зажатию сообщения заодно
         * растёт скругление. Пункт показываем и в Material 3: попапы — отдельные
         * окна, плоский пресет им не мешает. Работает с Android 12+; на слабых
         * устройствах флаг сам себя не включает.
         */
        addHeader("Эксперимент");
        addCheckCell("nkgram_glass_all_popups", "Стекло во всех меню (эксперимент)",
                "Стеклянные меню, шторки и диалоги, больше скругление, Android 12+",
                SharedConfig.nkgram_glass_all_popups);
        addInfo("Меню и диалоги становятся полупрозрачными, под ними размывается и преломляется "
                + "фон — тем же движком, что нижняя пилюля. Скругление меню по зажатию сообщения "
                + "растёт с 16 до 24 dp, шторок — с 20 до 24 dp. Нужен Android 12+ и включённый "
                + "пункт «Стеклянные меню и попапы» в «Классике»; на слабых устройствах эффект "
                + "отключается сам. Флаг сохраняется между запусками.");

        /*
         * NKgram: плеер и светлячки.
         * Раздел стоит ДО раннего выхода для Material 3: полноэкранный плеер
         * и рой на фоне чатов — не про стекло панелей, они работают в обоих пресетах.
         */
        addHeader("Плеер и светлячки");

        addCheckCell("nkgram_glass_player", "Стеклянный плеер",
                "Обложка по центру на стекле, плейлист — панелью снизу",
                SharedConfig.nkgram_glass_player);

        addInfo("Полноэкранный плеер перестаёт быть компактной плашкой снизу: обложка, "
                + "название, прогресс и кнопки собираются в стеклянную карточку по центру, "
                + "а плейлист превращается в отдельную панель снизу. Мини-плашка над списком "
                + "чатов не меняется — по нажатию на неё открывается новый плеер.");

        addCheckCell("nkgram_fireflies", "Светлячки на фоне чатов",
                "Рой собирается в сферу под бит и в силуэт логотипа, когда тихо",
                SharedConfig.nkgram_fireflies);

        addIntSlider("Сколько светлячков", SharedConfig.nkgram_fireflies_count, 300, 50000, value -> {
            final int count = (int) value;
            SharedConfig.nkgram_fireflies_count = count;
            SharedConfig.saveNkgramStyle();
            // Уже открытый список чатов перестроит рой на следующем кадре.
            NkgramFirefliesView.invalidateSettings();
        });

        addFloatSlider("nkgram_fireflies_intensity", "Сила прыжков под бит", 0.3f, 1.6f, 1f, false, null,
                value -> {
                    SharedConfig.nkgram_fireflies_intensity = value;
                    SharedConfig.saveNkgramStyle();
                    NkgramFirefliesView.invalidateSettings();
                });

        addInfo("Ритм берётся из настоящего FFT плеера — того же, что рисует эквалайзер в пузыре "
                + "сообщения. Микрофон не используется и никаких разрешений не нужно. "
                + "В начале трека рой собирается в обложку песни (в её настоящих цветах), потом "
                + "в имя исполнителя и только потом в сферу. В сфере каждая сторона отвечает "
                + "за свою частотную полосу. Когда музыка стихает — силуэт стрелки NKgram. "
                + "До 50 000 частиц; на слабых устройствах число снижается само.");

        addCheckCell("nkgram_frosted_chats", "Матовый фон под чатами",
                "Размывает рой за карточками, текст чатов остаётся резким",
                SharedConfig.nkgram_frosted_chats);

        addCheckCell("nkgram_profile_music_autoplay", "Музыка в профиле",
                "Тихо играет закреплённый трек, как в Instagram",
                SharedConfig.nkgram_profile_music_autoplay);

        addNavigationCell(org.telegram.messenger.R.drawable.msg_arrowright, "Итоги года (Wrapped)",
                "Счётчики сообщений, канал, реакции, любимая песня и лучший друг",
                () -> {
                    /*
                     * Пункт в настройках — ещё и лазейка для тестов: сбрасываем
                     * «уже смотрел» и пересобираем статистику за текущий год.
                     */
                    SharedConfig.nkgram_wrapped_seen_year = -1;
                    SharedConfig.saveNkgramStyle();
                    org.telegram.messenger.NkgramWrappedStats.resetCache();
                    NkgramWrappedDialog.resetShown();
                    presentFragment(new NkgramWrappedActivity(currentAccount,
                            org.telegram.messenger.NkgramWrappedStats.currentWrappedYear()));
                });

        addNavigationCell(org.telegram.messenger.R.drawable.msg_arrowright, "Показать приглашение Wrapped",
                "Открыть окно «Итоги года» прямо сейчас",
                () -> {
                    NkgramWrappedDialog.resetShown();
                    if (getParentActivity() != null) {
                        NkgramWrappedDialog.show(getParentActivity());
                    }
                });

        if (org.telegram.ui.ActionBar.NkgramM3.enabled()) {
            // Material 3 — плоский дизайн: стекла в нём нет, поэтому остаток раздела — только пояснение
            addHeader("Material 3");
            addInfo("В пресете Material 3 стекла и размытия нет: панели и пузыри — плотные тональные поверхности. "
                    + "Чтобы вернуть размытие, переключитесь на «Классику» в NKgram → Вид приложения. "
                    + "Эксперимент выше действует и здесь: попапы — отдельные окна.");
            return fragmentView;
        }

        addHeader("Стекло");

        addCheckCell("nkgram_glass", "Размытие панелей", "Эффект матового стекла на панели ввода", false);
        final CheckRow liquidGlassRow = addCheckCell("nkgram_liquid_glass_everywhere", "Жидкое стекло (преломление)",
                "Настоящее преломление фона у панелей и пилюли", false);

        /*
         * NKgram: настоящее превью стеклянного меню. Создаём его заранее — переключатель
         * варианта ниже должен сразу перерисовать карточку, — а в раскладку ставим после
         * переключателей: превью стоит над ползунками, но под ними обоими.
         */
        final NkgramMenuGlassPreview glassPreview = new NkgramMenuGlassPreview(context);
        final FrameLayout glassPreviewContainer = new FrameLayout(context);

        /*
         * NKgram: выбор движка стекла. V2 (по умолчанию) — плоский центр, фаска по кромке,
         * преломление по её нормали и отражение окружения по краям. V1 — прежний вид:
         * слабая выпуклая линза по всему объёму и блик отдельной кистью.
         * Строку показываем только там, где есть RuntimeShader (Android 13+).
         */
        if (NkgramGlassVariant.isV2Available()) {
            addChoiceCell("Вариант стекла", NkgramGlassVariant.CHOICE_NAMES,
                    NkgramGlassVariant.getVariant(),
                    which -> {
                        NkgramGlassVariant.setVariant(which);
                        /*
                         * V2 — наш движок, но панели и пилюля преломляют только при включённом
                         * штатном флаге. При явном выборе V2 включаем его сами, чтобы выбор не
                         * выглядел сломанным, и сразу обновляем галочку на экране.
                         */
                        if (which == NkgramGlassVariant.VARIANT_V2
                                && Build.VERSION.SDK_INT >= 33
                                && !prefs.getBoolean("nkgram_liquid_glass_everywhere", false)) {
                            prefs.edit().putBoolean("nkgram_liquid_glass_everywhere", true).apply();
                            LiteMode.toggleFlag(LiteMode.FLAG_LIQUID_GLASS, true);
                            liquidGlassRow.setChecked(true, true);
                        }
                        // открытые панели и пилюля пересобирают эффект сами (drawable следят за поколением)
                        glassPreview.invalidate();
                        MainTabsActivity.refreshNkgramPillGlass();
                    });
        }

        addCheckCell("nkgram_global_glass", "Стеклянные меню и попапы",
                "Контекстные меню и диалоги поверх размытого фона",
                SharedConfig.nkgram_global_glass);

        /*
         * NKgram: карточка образца. Фон внутри рисует сам View: настоящий движок
         * преломляет то, что под карточкой, поэтому подложка с пятнами и сеткой — часть
         * превью, а не заглушка.
         */
        glassPreviewContainer.addView(glassPreview,
                LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        cards.addView(glassPreviewContainer,
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        /*
         * Настройки движка V2 стоят сразу под превью: преломление, ширина отражения,
         * кромка, кайма и свет — каждое движение ползунка видно на настоящем меню.
         */
        addHeader("Движок V2: тонкая настройка");

        final java.util.ArrayList<Runnable> v2Sync = new java.util.ArrayList<>();

        addChoiceCell("Пресет V2", NkgramGlassVariant.PRESET_NAMES, NkgramGlassVariant.getPreset(),
                which -> {
                    NkgramGlassVariant.applyPreset(which);
                    // ползунки перечитывают новые значения — экран остаётся на месте
                    for (int i = 0; i < v2Sync.size(); i++) {
                        v2Sync.get(i).run();
                    }
                    glassPreview.invalidate();
                    MainTabsActivity.refreshNkgramPillGlass();
                });

        addV2Slider(v2Sync, "Толщина стекла", NkgramGlassVariant.KEY_V2_THICKNESS,
                NkgramGlassVariant.MIN_V2_THICKNESS, NkgramGlassVariant.MAX_V2_THICKNESS,
                NkgramGlassVariant.DEF_V2_THICKNESS, false, glassPreview);
        addV2Slider(v2Sync, "Сила преломления", NkgramGlassVariant.KEY_V2_BEND,
                NkgramGlassVariant.MIN_V2_BEND, NkgramGlassVariant.MAX_V2_BEND,
                NkgramGlassVariant.DEF_V2_BEND, false, glassPreview);
        addV2Slider(v2Sync, "Показатель преломления", NkgramGlassVariant.KEY_V2_INDEX,
                NkgramGlassVariant.MIN_V2_INDEX, NkgramGlassVariant.MAX_V2_INDEX,
                NkgramGlassVariant.DEF_V2_INDEX, false, glassPreview);
        addV2Slider(v2Sync, "Сила отражения", NkgramGlassVariant.KEY_V2_REFLECTION,
                0f, 1f, NkgramGlassVariant.DEF_V2_REFLECTION, true, glassPreview);
        addV2Slider(v2Sync, "Ширина отражения", NkgramGlassVariant.KEY_V2_WIDTH,
                0f, 1f, NkgramGlassVariant.DEF_V2_WIDTH, true, glassPreview);
        addV2Slider(v2Sync, "Полированная кромка", NkgramGlassVariant.KEY_V2_SPECULAR,
                0f, 1f, NkgramGlassVariant.DEF_V2_SPECULAR, true, glassPreview);
        addV2Slider(v2Sync, "Резкость блика", NkgramGlassVariant.KEY_V2_SHINE,
                NkgramGlassVariant.MIN_V2_SHINE, NkgramGlassVariant.MAX_V2_SHINE,
                NkgramGlassVariant.DEF_V2_SHINE, false, glassPreview);
        addV2Slider(v2Sync, "Радужная кайма", NkgramGlassVariant.KEY_V2_DISPERSION,
                0f, 1f, NkgramGlassVariant.DEF_V2_DISPERSION, true, glassPreview);
        addV2Slider(v2Sync, "Затемнение снизу", NkgramGlassVariant.KEY_V2_ABSORPTION,
                0f, 1f, NkgramGlassVariant.DEF_V2_ABSORPTION, true, glassPreview);
        addV2Slider(v2Sync, "Направление света", NkgramGlassVariant.KEY_V2_LIGHT,
                NkgramGlassVariant.MIN_V2_LIGHT, NkgramGlassVariant.MAX_V2_LIGHT,
                NkgramGlassVariant.DEF_V2_LIGHT, false, glassPreview);

        addInfo("Превью выше — настоящее меню, собранное движком, а не рисунок: ползунки ниже "
                + "двигают именно его, поэтому видно и преломление у кромки, и отражение, и кайму. "
                + "«Вариант стекла» переключает сам движок: у V2 центр остаётся ровным (текст не "
                + "«плывёт»), а работает кромка, у V1 — прежняя слабая линза по всему объёму. "
                + "Для панелей и пилюли нужен включённый пункт «Жидкое стекло (преломление)» выше; "
                + "на Android ниже 13 работает только V1, потому что V2 строится на RuntimeShader.");

        /* Перетаскивание по табам — отдельный эффект со своим превью. */
        addHeader("Стекло при перетаскивании");

        final NkgramTabsDragGlassPreview navPreview = new NkgramTabsDragGlassPreview(context);
        cards.addView(navPreview, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addCheckCell(NkgramTabsDragGlass.KEY_ENABLED, "Стекло при перетаскивании",
                "Зажатый кружок растёт и превращается в стеклянную линзу над табами",
                NkgramTabsDragGlass.DEFAULT_ENABLED);

        addFloatSlider(NkgramTabsDragGlass.KEY_BLUR, "Размытие фона", NkgramTabsDragGlass.MIN_BLUR,
                NkgramTabsDragGlass.MAX_BLUR, NkgramTabsDragGlass.DEFAULT_BLUR, false, navPreview,
                value -> {
                    MainTabsActivity.refreshNkgramPillGlass();
                    navPreview.invalidate();
                    // размытие фона общее для попапов и пилюли — превью меню тоже обновляем
                    glassPreview.invalidate();
                });

        addFloatSlider(NkgramTabsDragGlass.KEY_STRENGTH, "Сила капсулы", 0f, 1f,
                NkgramTabsDragGlass.DEFAULT_STRENGTH, true, navPreview);

        addFloatSlider(NkgramTabsDragGlass.KEY_SCALE, "Увеличение кружка",
                NkgramTabsDragGlass.MIN_SCALE, NkgramTabsDragGlass.MAX_SCALE, NkgramTabsDragGlass.DEFAULT_SCALE,
                false, navPreview);

        /*
         * Классика: эти ползунки двигают V1 и штатный шейдер Telegram. Когда выбран V1,
         * они работают и на превью меню выше — там тот же движок, что в попапах.
         */
        addHeader("Классическое стекло (V1)");

        addFloatSlider("nkgram_glass_reflection", "Ширина отражения", 0.5f, 2.0f, 1f, false, glassPreview,
                value -> {
                    navPreview.invalidate();
                    glassPreview.invalidate();
                    MainTabsActivity.refreshNkgramPillGlass();
                });
        addFloatSlider("nkgram_glass_refraction", "Преломление RGB", 0f, 0.6f, 0f, false, glassPreview,
                value -> {
                    navPreview.invalidate();
                    glassPreview.invalidate();
                    MainTabsActivity.refreshNkgramPillGlass();
                });
        addFloatSlider("nkgram_glass_intensity", "Интенсивность", 0.3f, 1.8f, 1f, false, glassPreview,
                value -> {
                    navPreview.invalidate();
                    glassPreview.invalidate();
                    MainTabsActivity.refreshNkgramPillGlass();
                });

        addInfo("Эти три ползунка относятся к классическому движку и штатному шейдеру приложения: "
                + "ширина отражения задаёт толщину фаски, RGB-кайма расходится по каналам, "
                + "интенсивность — сила линзы. У V2 свои значения — в разделе «Движок V2» выше.");

        addHeader("Стекло в пузырях");

        final FrameLayout bubblePreviewContainer = new FrameLayout(context);
        bubblePreviewContainer.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        bubbleGlassPreview = new BubbleGlassPreviewView(context);
        bubblePreviewContainer.addView(bubbleGlassPreview, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 116));
        cards.addView(bubblePreviewContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addCheckCell(NkgramBubbleGlass.KEY_ENABLED,
                "Стекло на пузырях", "Матовое размытие обоев под сообщениями",
                NkgramBubbleGlass.DEFAULT_ENABLED);

        addFloatSlider(NkgramBubbleGlass.KEY_BLUR, "Сила размытия", 0f, 30f,
                NkgramBubbleGlass.DEFAULT_BLUR, false, bubbleGlassPreview);
        addFloatSlider(NkgramBubbleGlass.KEY_STRENGTH, "Насыщенность стекла", 0f, 1f,
                NkgramBubbleGlass.DEFAULT_STRENGTH, true, bubbleGlassPreview);
        addChoiceCell("Тонировка стекла", NkgramBubbleGlass.TINT_NAMES,
                NkgramBubbleGlass.getTintIndex(prefs),
                which -> {
                    prefs.edit().putInt(NkgramBubbleGlass.KEY_TINT, NkgramBubbleGlass.TINT_COLORS[which]).apply();
                    if (bubbleGlassPreview != null) {
                        bubbleGlassPreview.invalidate();
                    }
                });

        addInfo("Стекло берёт настоящие обои чата, включая анимацию и параллакс, "
                + "и пересобирается в реальном времени. На слабых устройствах уменьшите силу размытия.");

        return fragmentView;
    }

    /**
     * NKgram: ползунок параметра V2. Кроме сохранения значения он поднимает поколение
     * движка — уже открытые панели и пилюля пересоберут эффект с новым значением.
     */
    private void addV2Slider(final java.util.ArrayList<Runnable> sync, String title, final String key,
                             final float min, final float max, final float def, boolean percent, final View preview) {
        final SeekBar bar = addFloatSlider(key, title, min, max, def, percent, preview, value -> {
            NkgramGlassVariant.invalidateLook();
            MainTabsActivity.refreshNkgramPillGlass();
            if (preview != null) {
                preview.invalidate();
            }
        });
        // синхронизация позиции после применения пресета (текст значения обновится сам)
        sync.add(() -> {
            final float value = Math.max(min, Math.min(max, prefs.getFloat(key, def)));
            bar.setProgress((int) ((value - min) / (max - min) * 100f));
        });
    }

    @Override
    protected void onBooleanPrefChanged(String key, boolean value) {
        if ("nkgram_global_glass".equals(key)) {
            SharedConfig.nkgram_global_glass = value;
            SharedConfig.saveNkgramStyle();
        }
        if ("nkgram_glass_all_popups".equals(key)) {
            SharedConfig.nkgram_glass_all_popups = value;
            SharedConfig.saveNkgramStyle();
        }
        if ("nkgram_glass_player".equals(key)) {
            SharedConfig.nkgram_glass_player = value;
            SharedConfig.saveNkgramStyle();
        }
        if ("nkgram_fireflies".equals(key)) {
            SharedConfig.nkgram_fireflies = value;
            SharedConfig.saveNkgramStyle();
            NkgramFirefliesView.invalidateSettings();
        }
        if ("nkgram_frosted_chats".equals(key)) {
            SharedConfig.nkgram_frosted_chats = value;
            SharedConfig.saveNkgramStyle();
        }
        if ("nkgram_profile_music_autoplay".equals(key)) {
            SharedConfig.nkgram_profile_music_autoplay = value;
            SharedConfig.saveNkgramStyle();
            if (!value) {
                org.telegram.messenger.NkgramMusicPreview.stop();
            }
        }
        if ("nkgram_liquid_glass_everywhere".equals(key) && Build.VERSION.SDK_INT >= 33) {
            /*
             * NKgram: переключатель не просто хранит флаг — он включает штатный
             * liquid-glass движок Telegram (преломление фона) и лёгкий захват страниц.
             * Так панели и нижняя пилюля начинают реально преломлять то, что за ними.
             */
            LiteMode.toggleFlag(LiteMode.FLAG_LIQUID_GLASS, value);
        }
        if (bubbleGlassPreview != null) {
            bubbleGlassPreview.invalidate();
        }
    }

    /**
     * Превью матового стекла: образец пузыря с хвостиком поверх обоев.
     * Сила размытия, насыщенность и тонировка читаются из настроек, поэтому превью живое.
     */
    private class BubbleGlassPreviewView extends View {

        private final Path bubblePath = new Path();
        private final Path tailPath = new Path();
        private final RectF bubbleRect = new RectF();
        private final RectF lineRect = new RectF();
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        BubbleGlassPreviewView(Context context) {
            super(context);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (prefs == null) {
                return;
            }
            final float inset = AndroidUtilities.dp(22);
            final float top = AndroidUtilities.dp(18);
            final float bottom = getHeight() - AndroidUtilities.dp(22);
            bubbleRect.set(inset, top, getWidth() - inset - AndroidUtilities.dp(10), bottom);

            final float radius = AndroidUtilities.dp(17);
            bubblePath.rewind();
            bubblePath.addRoundRect(bubbleRect, radius, radius, Path.Direction.CW);

            // хвостик снизу справа — как у настоящего пузыря
            final float tailX = bubbleRect.right - AndroidUtilities.dp(14);
            final float tailY = bubbleRect.bottom - AndroidUtilities.dp(1);
            tailPath.rewind();
            tailPath.moveTo(tailX, tailY - AndroidUtilities.dp(22));
            tailPath.quadTo(tailX + AndroidUtilities.dp(7), tailY + AndroidUtilities.dp(2),
                    bubbleRect.right + AndroidUtilities.dp(7), bubbleRect.bottom + AndroidUtilities.dp(7));
            tailPath.quadTo(tailX + AndroidUtilities.dp(13), tailY,
                    tailX + AndroidUtilities.dp(22), tailY);
            tailPath.close();
            bubblePath.op(tailPath, Path.Op.UNION);

            NkgramBubbleGlass.drawPreview(canvas, this, bubblePath, 1f);

            // образец содержимого: тёмный текст со светлым ореолом читается и на светлых, и на тёмных обоях
            textPaint.setColor(0xFF1B1B1F);
            textPaint.setTextSize(AndroidUtilities.dp(15));
            textPaint.setAlpha(235);
            textPaint.setShadowLayer(AndroidUtilities.dp(3), 0, 0, 0xE6FFFFFF);
            canvas.drawText("Привет!", bubbleRect.left + AndroidUtilities.dp(18),
                    bubbleRect.top + AndroidUtilities.dp(30), textPaint);
            textPaint.clearShadowLayer();

            linePaint.setColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
            linePaint.setAlpha(75);
            lineRect.set(
                    bubbleRect.left + AndroidUtilities.dp(18),
                    bubbleRect.top + AndroidUtilities.dp(39),
                    bubbleRect.left + AndroidUtilities.dp(18) + Math.min(AndroidUtilities.dp(150), bubbleRect.width() * 0.55f),
                    bubbleRect.top + AndroidUtilities.dp(45));
            canvas.drawRoundRect(lineRect, AndroidUtilities.dp(3), AndroidUtilities.dp(3), linePaint);
        }
    }
}
