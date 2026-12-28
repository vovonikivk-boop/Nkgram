package org.telegram.ui;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.Components.NkgramAvatarShape;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.ActionBarLayout;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;
import org.telegram.ui.ActionBar.NkgramM3Dynamic;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.LayoutHelper;

/**
 * NKgram: «Вид приложения» — пресеты оформления, тонкая настройка формы и стекла,
 * «чистый интерфейс» и живое превью каждого раздела.
 * <p>
 * Пресетов два: «Классика» и «Material 3». Второй не размазан по экранам —
 * он переводит цвета всей темы в токены M3 (см. {@link NkgramM3Colors}), поэтому
 * единый вид получают чаты, настройки, диалоги, шапки и поле ввода сразу.
 * Ниже — ползунки: стоит сдвинуть любой, и стиль становится «своим».
 */
public class NKgramAppearanceActivity extends NKgramSettingsBase {

    private static final String KEY_PROFILE_REDESIGN = "nkgram_profile_redesign";
    private static final String KEY_CHATS_REDESIGN = "nkgram_chats_redesign";
    private static final String KEY_CHAT_REDESIGN = "nkgram_chat_redesign";
    private static final String KEY_QUICK_PEEK = "nkgram_quick_peek";
    private static final String KEY_HEADER_BG = "nkgram_profile_header_bg";
    private static final String KEY_HEADER_BG_COLOR = "nkgram_profile_header_bg_color";
    private static final String KEY_M3_PALETTE = "nkgram_m3_palette";
    private static final String KEY_M3_CONTRAST = "nkgram_m3_contrast";
    private static final String KEY_DYNAMIC = "nkgram_m3_dynamic";
    private static final String KEY_CLEAN_ONLINE = "nkgram_clean_no_online_dot";
    private static final String KEY_CLEAN_FOLDERS = "nkgram_clean_no_folder_counters";
    private static final String KEY_CLEAN_HEADER = "nkgram_clean_no_header_icons";
    private static final String KEY_CLEAN_ANIM = "nkgram_clean_no_animations";
    private static final String KEY_HIDE_PREVIEW = "nkgram_hide_chat_preview";
    private static final String KEY_COMPACT = "nkgram_compact_chats";

    private static final String[] HEADER_BG_MODES = {
            "Как в приложении", "Цвет профиля", "Свой цвет"
    };

    /** Уровни контраста Material 3: токены, а не геометрия. */
    private static final String[] CONTRAST_MODES = {
            "Стандартный", "Средний", "Высокий"
    };

    private NKgramStylePresetView presetView;
    private NKgramProfileHeaderPreview preview;
    private NKgramChatsPreview chatsPreview;
    private NKgramChatPreview chatPreview;

    private ValueRow headerColorCell;
    private ValueRow headerBgCell;
    private ValueRow paletteCell;
    private ValueRow contrastCell;
    private ValueRow tintCell;
    private ValueRow avatarShapeCell;
    private CheckRow dynamicCheck;

    private CheckRow profileCheck;
    private CheckRow chatsCheck;
    private CheckRow chatCheck;
    private CheckRow hidePreviewCheck;

    private SeekBar cardRadiusSeek;
    private SeekBar pillRadiusSeek;
    private SeekBar rowHeightSeek;
    private SeekBar glassAlphaSeek;

    @Override
    public View createView(Context context) {
        buildSettingsView(context, "Вид приложения");

        /* ---------------------------- Стиль ---------------------------- */

        addHeader("Стиль");

        presetView = new NKgramStylePresetView(context);
        presetView.setSelection(SharedConfig.nkgram_ui_preset, false);
        presetView.setListener(this::applyPreset);
        cards.addView(presetView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        paletteCell = addChoiceCell("Палитра Material 3", SharedConfig.NKGRAM_M3_SEED_NAMES,
                Math.max(0, Math.min(SharedConfig.NKGRAM_M3_SEED_NAMES.length - 1, SharedConfig.nkgram_m3_palette)),
                which -> {
                    prefs.edit().putInt(KEY_M3_PALETTE, which).apply();
                    SharedConfig.nkgram_m3_palette = which;
                    // выбрали свою палитру — значит, системные цвета больше не нужны
                    setDynamicColors(false);
                    markCustomStyle();
                    refreshAll();
                    // акцент поменялся — перекрашиваем всё приложение
                    refreshThemeEverywhere();
                });

        dynamicCheck = addCheckCell(KEY_DYNAMIC, "Цвета системы (Material You)",
                NkgramM3Dynamic.supported()
                        ? "Акцент из обоев Android 12+: как в настройках системы"
                        : "Нужен Android 12+: пока работает выбранная палитра",
                true);

        if (NkgramM3.enabled()) {
            /*
             * Контраст M3: Standard / Medium / High. Меняет только токены — текст, обводки
             * и тональные «этажи» диалогов и меню. Размеры и анимации остаются прежними,
             * поэтому вёрстка не «прыгает».
             */
            contrastCell = addChoiceCell("Контраст", CONTRAST_MODES,
                    Math.max(0, Math.min(CONTRAST_MODES.length - 1, SharedConfig.nkgram_m3_contrast)),
                    which -> {
                        SharedConfig.nkgram_m3_contrast = which;
                        prefs.edit().putInt(KEY_M3_CONTRAST, which).apply();
                        SharedConfig.saveNkgramStyle();
                        markCustomStyle();
                        refreshThemeEverywhere();
                        refreshAll();
                    });

            /*
             * Тон поверхностей: меняет только нейтральную шкалу фонов (тёплый / холодный /
             * монохром). Акцент остаётся тем же, поэтому палитра и «цвета системы» работают.
             */
            tintCell = addChoiceCell("Тон поверхностей", SharedConfig.NKGRAM_M3_TINT_NAMES,
                    Math.max(0, Math.min(SharedConfig.NKGRAM_M3_TINT_NAMES.length - 1,
                            SharedConfig.nkgram_m3_surface_tint)),
                    which -> {
                        SharedConfig.nkgram_m3_surface_tint = which;
                        prefs.edit().putInt("nkgram_m3_surface_tint", which).apply();
                        markCustomStyle();
                        refreshThemeEverywhere();
                        refreshAll();
                    });
        }

        /*
         * Форма аватаров: один контур на фон с инициалами, фотографию и кольцо историй.
         * Применяется сразу — аватары перерисовываются без перезапуска.
         */
        avatarShapeCell = addSettingsCell("Форма аватаров",
                NkgramAvatarShape.NAMES[Math.max(0, Math.min(NkgramAvatarShape.NAMES.length - 1, SharedConfig.nkgram_avatar_shape))],
                () -> NkgramAvatarShapeSheet.show(getContext(), null, SharedConfig.nkgram_avatar_shape, shape -> {
                    SharedConfig.nkgram_avatar_shape = shape;
                    prefs.edit().putInt("nkgram_avatar_shape", shape).apply();
                    markCustomStyle();
                    refreshThemeEverywhere();
                    refreshAll();
                }, () -> {
                    // включили/выключили вращение — сразу перерисовываем интерфейс
                    refreshThemeEverywhere();
                    refreshAll();
                }));

        addInfo("Когда «Цвета системы» включены, вся раскладка M3 — пузыри, шапки, меню, "
                + "поверхности, слайдеры и лоадеры — перекрашивается в системные цвета. Ручная палитра тогда не действует. "
                + "«Тон поверхностей» работает всегда: он подмешивает оттенок только в фоны и карточки, не трогая акцент.");

        addSettingsCell("Сбросить оформление", "Классика",
                () -> applyPreset(SharedConfig.NKGRAM_PRESET_CLASSIC));

        addInfo("«Классика» — обычный вид приложения. «Material 3» красит весь интерфейс — список чатов, настройки, диалоги, шапки, меню, пузыри и поле ввода — в токены Material 3 от выбранного акцента, и включает новый вид профиля, карточек и панели ввода. Ползунки ниже меняют только геометрию: цвета M3 останутся.");

        /* ---------------------------- Профили ---------------------------- */

        addHeader("Профили");

        preview = new NKgramProfileHeaderPreview(context);
        preview.setRedesignEnabled(SharedConfig.nkgram_profile_redesign, false);
        cards.addView(preview, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        profileCheck = addCheckCell(KEY_PROFILE_REDESIGN, "Новый вид профиля",
                "Аватар слева, имя и статус справа, без фото на весь экран", false);

        addInfo("Профили людей, групп, каналов и ботов. Переключите — превью выше плавно покажет, как профиль выглядит в новом виде; выключите — так же плавно вернётся к обычному.");

        addHeader("Фон шапки профиля");
        headerBgCell = addChoiceCell("Фон шапки", HEADER_BG_MODES,
                prefs.getInt(KEY_HEADER_BG, SharedConfig.nkgram_profile_header_bg),
                which -> {
                    prefs.edit().putInt(KEY_HEADER_BG, which).apply();
                    SharedConfig.nkgram_profile_header_bg = which;
                    updateHeaderColorCell();
                    refreshAll();
                });

        headerColorCell = addHeaderColorCell();

        addInfo("Цвет применяется к шапке профиля в новом виде. Имя и статус сами подстраивают контраст.");

        /* ---------------------------- Чаты ---------------------------- */

        addHeader("Чаты");

        chatsPreview = new NKgramChatsPreview(context);
        chatsPreview.setRedesignEnabled(nkgramChatsCardMode(), false);
        cards.addView(chatsPreview, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        if (NkgramM3.enabled()) {
            /*
             * В Material 3 карточки — часть оформления, а не отдельная опция: список диалогов
             * обязан совпадать по геометрии с шапкой, меню и панелью ввода. Поэтому вместо
             * переключателя показываем пояснение, а не «мёртвую» настройку.
             */
            addInfo("В Material 3 список чатов всегда оформлен карточками: тональная поверхность, скруглённые квадратные аватары и акцентные бейджи непрочитанного. Выключите пресет или переключитесь на «Классику», чтобы вернуть обычный список.");
        } else {
            chatsCheck = addCheckCell(KEY_CHATS_REDESIGN, "Новый вид списка чатов",
                    "Карточки вокруг чатов, квадратные аватары и жирные имена", false);

            addInfo("Список диалогов: каждый чат отделяется лёгкой карточкой со скруглением, аватар становится квадратным с тем же закруглением, имя — жирнее. Выключите — список вернётся к классическому виду.");
        }

        addCheckCell(KEY_QUICK_PEEK, "Быстрый просмотр чата",
                "Долгое нажатие открывает мини-окно с чатом; сообщения не считаются прочитанными", true);

        addNavigationCell(R.drawable.nk_m3_tune, "Порядок вкладок",
                "Переставить кнопки нижней панели", this::showTabsOrderDialog);

        addInfo("Быстрый просмотр — как на iPhone: зажмите диалог, и поверх списка появится карточка с чатом. Свайп вниз раскрывает чат целиком, долгое нажатие на пилюлю с именем открывает меню действий, а галочка в пилюле отмечает диалог прочитанным, не раскрывая его.");

        /* ---------------------------- Стекло ---------------------------- */

        addHeader("Стекло");

        addNavigationCell(R.drawable.nk_m3_tune, "Стекло и эффекты",
                "Все настройки стекла, размытия, капсулы и пузырей в одном разделе",
                () -> presentFragment(new NKgramEffectsActivity()));

        addInfo("Стекло и преломление настраиваются в «Эффектах и стекле»: там живое превью нижней пилюли, размытие фона, сила капсулы при перетаскивании, параметры преломления и стекло в пузырях.");

        /* ---------------------------- Поле ввода ---------------------------- */

        addHeader("Поле ввода");

        chatPreview = new NKgramChatPreview(context);
        chatPreview.setRedesignEnabled(SharedConfig.nkgram_chat_redesign, false);
        cards.addView(chatPreview, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        chatCheck = addCheckCell(KEY_CHAT_REDESIGN, "Короткая панель ввода",
                "Стеклянный кругляш микрофона и кнопки отправки", false);

        addInfo("Поле ввода становится короче — ровно до кнопки микрофона, а сам микрофон (и кнопка отправки на его месте) получает собственный стеклянный кругляш. Скрепка, стикеры и текст остаются внутри пилюли на своих обычных местах. Шапка чата не меняется.");

        /* ---------------------------- Форма ---------------------------- */

        addHeader("Форма и плотность");

        cardRadiusSeek = addIntSlider("Радиус карточек, dp", SharedConfig.nkgram_card_radius, 0, 28,
                value -> {
                    SharedConfig.nkgram_card_radius = Math.round(value);
                    markCustomStyle();
                    refreshAll();
                });

        pillRadiusSeek = addIntSlider("Радиус пилюли ввода, dp", SharedConfig.nkgram_pill_radius, 8, 30,
                value -> {
                    SharedConfig.nkgram_pill_radius = Math.round(value);
                    markCustomStyle();
                    refreshAll();
                });

        rowHeightSeek = addIntSlider("Высота строки чатов, dp", SharedConfig.nkgram_list_row_height, 56, 90,
                value -> {
                    SharedConfig.nkgram_list_row_height = Math.round(value);
                    markCustomStyle();
                    refreshAll();
                });

        addInfo("Плотность списка: 56 — компактно, 70 — как в приложении, 90 — свободно. Радиус карточек повторяет скругление аватаров, радиус пилюли — скругление поля ввода.");

        /* ---------------------------- Стекло ---------------------------- */

        addHeader("Стекло");

        /*
         * Размытие панелей и матовое стекло пузырей — независимые эффекты. В Material 3
         * пресет стекло панелей не включает (плоский дизайн), но матовое стекло под
         * сообщениями остаётся доступным: оно живёт в NKgram → Эффекты.
         */
        glassAlphaSeek = addIntSlider("Тонировка панели, %", alphaToPercent(SharedConfig.nkgram_glass_alpha), 10, 100,
                value -> {
                    SharedConfig.nkgram_glass_alpha = Math.round(value * 255 / 100f);
                    markCustomStyle();
                    refreshAll();
                });

        addInfo("Насколько плотно тонирована стеклянная панель ввода поверх размытого фона: 100% — почти непрозрачная, 10% — максимум размытия. Само стекло пузырей настраивается отдельно — NKgram → Эффекты: там же сила размытия, насыщенность и тонировка.");

        /* ---------------------------- Чистый интерфейс ---------------------------- */

        addHeader("Чистый интерфейс");

        addCheckCell(KEY_CLEAN_ONLINE, "Без точек «онлайн»",
                "В списке чатов не показывать зелёную точку у аватара", false);
        addCheckCell(KEY_CLEAN_FOLDERS, "Без счётчиков в папках",
                "На вкладках папок не показывать число непрочитанных", false);
        addCheckCell(KEY_CLEAN_HEADER, "Без лишних иконок в шапке",
                "Скрыть иконку поиска в шапке чата", false);
        addCheckCell(KEY_CLEAN_ANIM, "Без анимаций",
                "Превью и карточки переключаются мгновенно", false);
        hidePreviewCheck = addCheckCell(KEY_HIDE_PREVIEW, "Без текста последнего сообщения",
                "В списке чатов останутся только имена и время", false);
        addCheckCell(KEY_COMPACT, "Компактный список",
                "Низкие строки без лишнего воздуха — больше чатов на экране", false);

        addInfo("Каждый пункт можно включать отдельно — интерфейс остаётся прежним, просто убирается лишнее. Изменения вступают в силу сразу: список чатов и шапка чата обновятся, когда вы вернётесь.");

        syncUiFromConfig(false);
        return fragmentView;
    }

    /* ============================ Пресеты ============================ */

    private void applyPreset(int preset) {
        final boolean wasM3 = SharedConfig.nkgram_material3;
        final boolean wasFluent = SharedConfig.nkgram_fluent;
        SharedConfig.applyNkgramPreset(preset);
        syncUiFromConfig(true);
        refreshAll();
        refreshThemeEverywhere();
        if (wasM3 != SharedConfig.nkgram_material3 || wasFluent != SharedConfig.nkgram_fluent) {
            // вёрстка экрана зависит от режима: в M3 другие карточки, свитчи и разделы
            rebuildScreen();
        }
    }

    /** Пересобрать экран после смены режима: вернёмся на этот же раздел. */
    private void rebuildScreen() {
        AndroidUtilities.runOnUIThread(() -> {
            if (getParentActivity() == null) {
                return;
            }
            finishFragment();
            presentFragment(new NKgramAppearanceActivity());
        }, 80);
    }

    /**
     * Пересобрать цвета приложения: M3-слой читается прямо в Theme.getColor,
     * поэтому пресет и палитра применяются сразу, без перезапуска.
     */
    private void refreshThemeEverywhere() {
        NkgramM3Colors.invalidate();
        try {
            Theme.refreshThemeColors();
        } catch (Exception ignore) {
            // тема ещё не загружена — цвета придут при следующем обновлении темы
        }
    }

    /* ============================ Системные цвета ============================ */

    /**
     * Включить/выключить Material You. Галочка в prefs и поле в SharedConfig меняются
     * вместе: первое — для экрана, второе — для M3-слоя и темы.
     */
    private void setDynamicColors(boolean enabled) {
        if (SharedConfig.nkgram_m3_dynamic == enabled) {
            return;
        }
        SharedConfig.nkgram_m3_dynamic = enabled;
        prefs.edit().putBoolean(KEY_DYNAMIC, enabled).apply();
        SharedConfig.saveNkgramStyle();
        if (dynamicCheck != null) {
            dynamicCheck.setChecked(enabled);
        }
        if (paletteCell != null) {
            paletteCell.setTextAndValue("Палитра Material 3", NkgramM3Dynamic.paletteLabel(), true);
        }
    }

    /** Стиль стал «своим»: гасим подсветку пресета и сохраняем значения. */
    private void markCustomStyle() {
        final boolean wasCustom = SharedConfig.nkgram_ui_preset == -1;
        SharedConfig.markNkgramStyleCustom();
        SharedConfig.saveNkgramStyle();
        // на каждом шаге ползунка заново анимировать не нужно
        if (presetView != null) {
            presetView.setSelection(-1, !wasCustom);
        }
    }

    /** Переносит значения из настроек в переключатели, ползунки и превью. */
    private void syncUiFromConfig(boolean animate) {
        if (profileCheck != null) {
            profileCheck.setChecked(SharedConfig.nkgram_profile_redesign);
        }
        if (chatsCheck != null) {
            chatsCheck.setChecked(SharedConfig.nkgram_chats_redesign);
        }
        if (chatCheck != null) {
            chatCheck.setChecked(SharedConfig.nkgram_chat_redesign);
        }
        if (paletteCell != null) {
            paletteCell.setTextAndValue("Палитра Material 3", NkgramM3Dynamic.paletteLabel(), true);
        }
        if (dynamicCheck != null) {
            dynamicCheck.setChecked(SharedConfig.nkgram_m3_dynamic);
        }
        if (contrastCell != null) {
            final int level = Math.max(0, Math.min(CONTRAST_MODES.length - 1, SharedConfig.nkgram_m3_contrast));
            contrastCell.setTextAndValue("Контраст", CONTRAST_MODES[level], true);
        }
        if (tintCell != null) {
            final int tint = Math.max(0, Math.min(SharedConfig.NKGRAM_M3_TINT_NAMES.length - 1,
                    SharedConfig.nkgram_m3_surface_tint));
            tintCell.setTextAndValue("Тон поверхностей", SharedConfig.NKGRAM_M3_TINT_NAMES[tint], true);
        }
        if (avatarShapeCell != null) {
            final int avatarShape = Math.max(0, Math.min(NkgramAvatarShape.NAMES.length - 1,
                    SharedConfig.nkgram_avatar_shape));
            avatarShapeCell.setTextAndValue("Форма аватаров", NkgramAvatarShape.NAMES[avatarShape], true);
        }
        setSeekProgress(cardRadiusSeek, SharedConfig.nkgram_card_radius, 0);
        setSeekProgress(pillRadiusSeek, SharedConfig.nkgram_pill_radius, 8);
        setSeekProgress(rowHeightSeek, SharedConfig.nkgram_list_row_height, 56);
        setSeekProgress(glassAlphaSeek, alphaToPercent(SharedConfig.nkgram_glass_alpha), 10);

        if (presetView != null) {
            presetView.setSelection(SharedConfig.nkgram_ui_preset, animate);
        }
        if (preview != null) {
            preview.setRedesignEnabled(SharedConfig.nkgram_profile_redesign, animate && animationsEnabled());
        }
        if (chatsPreview != null) {
            chatsPreview.setRedesignEnabled(nkgramChatsCardMode(), animate && animationsEnabled());
        }
        if (chatPreview != null) {
            chatPreview.setRedesignEnabled(SharedConfig.nkgram_chat_redesign, animate && animationsEnabled());
        }
        updateHeaderColorCell();
    }

    private static void setSeekProgress(SeekBar seekBar, int value, int min) {
        if (seekBar != null) {
            seekBar.setProgress(Math.max(0, value - min));
        }
    }

    /** 255 -> 100%, 100 -> 39%. */
    private static int alphaToPercent(int alpha) {
        return Math.max(10, Math.min(100, Math.round(alpha * 100 / 255f)));
    }

    private static boolean animationsEnabled() {
        return !SharedConfig.nkgram_clean_no_animations;
    }

    /** Карточный список чатов: отдельная опция в «Классике» и обязательная часть Material 3. */
    private static boolean nkgramChatsCardMode() {
        return SharedConfig.nkgram_material3 || SharedConfig.nkgram_chats_redesign;
    }

    /** Превью и список чатов перерисовываются сразу после любого изменения. */
    private void refreshAll() {
        if (presetView != null) {
            presetView.invalidate();
        }
        if (preview != null) {
            preview.invalidate();
        }
        if (chatsPreview != null) {
            chatsPreview.requestLayout();
            chatsPreview.invalidate();
        }
        if (chatPreview != null) {
            chatPreview.invalidate();
        }
        NotificationCenter.getInstance(UserConfig.selectedAccount)
                .postNotificationName(NotificationCenter.dialogsNeedReload);
    }

    /* ============================ Фон шапки ============================ */

    /** NKgram: перестановка кнопок нижней панели без перезапуска. */
    private void showTabsOrderDialog() {
        if (getParentActivity() == null) {
            return;
        }
        final int[] order = SharedConfig.nkgramTabsOrderArray();
        final String[] names = {"Чаты", "Контакты", "Настройки", "Звонки", "Профиль"};
        final LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(8), AndroidUtilities.dp(16), AndroidUtilities.dp(8));

        final Runnable[] rebuild = new Runnable[1];
        rebuild[0] = () -> {
            container.removeAllViews();
            for (int i = 0; i < order.length; i++) {
                final int position = i;
                final LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(AndroidUtilities.dp(4), AndroidUtilities.dp(6), AndroidUtilities.dp(4), AndroidUtilities.dp(6));

                final TextView label = new TextView(ctx);
                label.setText(names[order[i]]);
                label.setTextSize(16);
                label.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
                row.addView(label, LayoutHelper.createLinear(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                final TextView up = new TextView(ctx);
                up.setText("↑");
                up.setTextSize(20);
                up.setGravity(Gravity.CENTER);
                up.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
                up.setAlpha(position == 0 ? 0.3f : 1f);
                up.setOnClickListener(v -> {
                    if (position > 0) {
                        final int tmp = order[position];
                        order[position] = order[position - 1];
                        order[position - 1] = tmp;
                        rebuild[0].run();
                    }
                });
                row.addView(up, LayoutHelper.createLinear(40, 40));

                final TextView down = new TextView(ctx);
                down.setText("↓");
                down.setTextSize(20);
                down.setGravity(Gravity.CENTER);
                down.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
                down.setAlpha(position == order.length - 1 ? 0.3f : 1f);
                down.setOnClickListener(v -> {
                    if (position < order.length - 1) {
                        final int tmp = order[position];
                        order[position] = order[position + 1];
                        order[position + 1] = tmp;
                        rebuild[0].run();
                    }
                });
                row.addView(down, LayoutHelper.createLinear(40, 40));

                container.addView(row);
            }
        };
        rebuild[0].run();

        final ScrollView scroll = new ScrollView(ctx);
        scroll.addView(container);

        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle("Порядок вкладок");
        builder.setView(scroll);
        builder.setPositiveButton("Готово", (dialog, which) -> {
            SharedConfig.setNkgramTabsOrder(order);
            MainTabsActivity.refreshTabsOrder();
        });
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    /** Строка со своим цветом фона: открывает палитру. */
    private ValueRow addHeaderColorCell() {
        return addSettingsCell("Свой цвет", NKgramProfileHeaderPreview.colorLabel(SharedConfig.nkgram_profile_header_bg_color),
                this::showHeaderColorDialog);
    }

    private void updateHeaderColorCell() {
        if (headerColorCell != null) {
            headerColorCell.setTextAndValue("Свой цвет",
                    NKgramProfileHeaderPreview.colorLabel(SharedConfig.nkgram_profile_header_bg_color), true);
        }
        if (headerBgCell != null) {
            final int mode = Math.max(0, Math.min(HEADER_BG_MODES.length - 1, SharedConfig.nkgram_profile_header_bg));
            headerBgCell.setTextAndValue("Фон шапки", HEADER_BG_MODES[mode], true);
        }
    }

    private void showHeaderColorDialog() {
        if (getParentActivity() == null) {
            return;
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle("Свой цвет фона");
        builder.setItems(COLOR_NAMES, (dialog, which) -> {
            final String hex = COLOR_HEXES[which];
            final int color;
            if (hex == null || hex.isEmpty()) {
                color = 0;
            } else {
                try {
                    color = Color.parseColor(hex);
                } catch (Exception e) {
                    return;
                }
            }
            prefs.edit().putInt(KEY_HEADER_BG_COLOR, color).apply();
            SharedConfig.nkgram_profile_header_bg_color = color;
            if (color != 0 && SharedConfig.nkgram_profile_header_bg != NKgramProfileHeaderPreview.BG_CUSTOM) {
                // выбрали цвет — сразу включаем режим «свой цвет»
                prefs.edit().putInt(KEY_HEADER_BG, NKgramProfileHeaderPreview.BG_CUSTOM).apply();
                SharedConfig.nkgram_profile_header_bg = NKgramProfileHeaderPreview.BG_CUSTOM;
            }
            updateHeaderColorCell();
            refreshAll();
        });
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    /* ============================ Переключатели ============================ */

    @Override
    protected void onBooleanPrefChanged(String key, boolean value) {
        super.onBooleanPrefChanged(key, value);
        if (KEY_DYNAMIC.equals(key)) {
            // пресет остаётся M3 — меняется только источник акцента
            SharedConfig.nkgram_m3_dynamic = value;
            SharedConfig.saveNkgramStyle();
            if (paletteCell != null) {
                paletteCell.setTextAndValue("Палитра Material 3", NkgramM3Dynamic.paletteLabel(), true);
            }
            refreshThemeEverywhere();
            refreshAll();
            return;
        }
        boolean styleChanged = false;
        if (KEY_PROFILE_REDESIGN.equals(key)) {
            SharedConfig.nkgram_profile_redesign = value;
            styleChanged = true;
            if (preview != null) {
                preview.setRedesignEnabled(value, animationsEnabled());
            }
        } else if (KEY_CHATS_REDESIGN.equals(key)) {
            SharedConfig.nkgram_chats_redesign = value;
            styleChanged = true;
            if (chatsPreview != null) {
                chatsPreview.setRedesignEnabled(value, animationsEnabled());
            }
        } else if (KEY_CHAT_REDESIGN.equals(key)) {
            SharedConfig.nkgram_chat_redesign = value;
            styleChanged = true;
            if (chatPreview != null) {
                chatPreview.setRedesignEnabled(value, animationsEnabled());
            }
        } else if (KEY_QUICK_PEEK.equals(key)) {
            SharedConfig.nkgram_quick_peek = value;
        } else if (KEY_CLEAN_ONLINE.equals(key)) {
            SharedConfig.nkgram_clean_no_online_dot = value;
        } else if (KEY_CLEAN_FOLDERS.equals(key)) {
            SharedConfig.nkgram_clean_no_folder_counters = value;
        } else if (KEY_CLEAN_HEADER.equals(key)) {
            SharedConfig.nkgram_clean_no_header_icons = value;
        } else if (KEY_CLEAN_ANIM.equals(key)) {
            SharedConfig.nkgram_clean_no_animations = value;
        } else if (KEY_HIDE_PREVIEW.equals(key)) {
            SharedConfig.nkgram_hide_chat_preview = value;
        } else if (KEY_COMPACT.equals(key)) {
            // компактный режим — это просто короткие строки и список без превью
            SharedConfig.nkgram_list_row_height = value ? 60 : 70;
            SharedConfig.nkgram_hide_chat_preview = value;
            if (rowHeightSeek != null) {
                rowHeightSeek.setProgress(SharedConfig.nkgram_list_row_height - 56);
            }
            if (hidePreviewCheck != null) {
                hidePreviewCheck.setChecked(value, false);
            }
        }
        if (styleChanged) {
            // ручное переключение вида — это уже «свой» стиль
            markCustomStyle();
        } else {
            SharedConfig.saveNkgramStyle();
        }
        refreshAll();
    }
}
