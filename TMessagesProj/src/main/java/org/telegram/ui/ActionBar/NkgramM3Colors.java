package org.telegram.ui.ActionBar;

import android.graphics.Color;
import android.util.SparseIntArray;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.SharedConfig;

/**
 * NKgram: Material 3 как единый слой поверх любой темы.
 * <p>
 * Почти весь интерфейс мессенджера красится через {@link Theme#getColor(int)}, поэтому
 * M3 не размазан заплатками по отдельным вьюхам: здесь один слой переводит ключи темы
 * в токены Material 3 (surface / surfaceContainer / primary / primaryContainer /
 * onSurface / outlineVariant …), и сразу весь интерфейс — список чатов, настройки,
 * диалоги, шапки, меню, пузыри сообщений, поле ввода — получает цельный M3-вид.
 * <p>
 * Пока пресет выключен, {@link #map(int, int, boolean)} возвращает цвет без изменений,
 * так что «Классика» остаётся ровно такой, какой была.
 */
public final class NkgramM3Colors {

    private NkgramM3Colors() {
    }

    /* ============================ Токены ============================ */

    private static final int T_SURFACE = 1;
    private static final int T_SURFACE_LOW = 2;
    private static final int T_SURFACE_CONTAINER = 3;
    private static final int T_SURFACE_HIGH = 4;
    private static final int T_SURFACE_HIGHEST = 5;
    private static final int T_ON_SURFACE = 6;
    private static final int T_ON_SURFACE_VARIANT = 7;
    private static final int T_ON_SURFACE_VARIANT_SOFT = 8;
    private static final int T_PRIMARY = 9;
    private static final int T_PRIMARY_DEEP = 10;
    private static final int T_ON_PRIMARY = 11;
    private static final int T_PRIMARY_CONTAINER = 12;
    private static final int T_PRIMARY_CONTAINER_DEEP = 13;
    private static final int T_ON_PRIMARY_CONTAINER = 14;
    private static final int T_ON_PRIMARY_CONTAINER_SOFT = 15;
    private static final int T_OUTLINE_VARIANT = 16;
    private static final int T_RIPPLE = 17;
    private static final int T_RIPPLE_SOFT = 18;
    private static final int T_TRACK = 19;
    private static final int T_TRACK_THUMB = 20;
    /** Принудительный ноль: градиент пузыря в M3 не нужен, пузырь становится плоским. */
    private static final int T_ZERO = 21;
    private static final int T_PRIMARY_CONTAINER_SELECTED = 22;

    /** Палитра текущего акцента; пересчитывается при смене семени или день/ночь. */
    private static int stamp;
    private static int surface;
    private static int surfaceLow;
    private static int surfaceContainer;
    private static int surfaceHigh;
    private static int surfaceHighest;
    private static int onSurface;
    private static int onSurfaceVariant;
    private static int onSurfaceVariantSoft;
    private static int primary;
    private static int primaryDeep;
    private static int onPrimary;
    private static int primaryContainer;
    private static int primaryContainerSelected;
    private static int primaryContainerDeep;
    private static int onPrimaryContainer;
    private static int onPrimaryContainerSoft;
    private static int outlineVariant;
    private static int ripple;
    private static int rippleSoft;
    private static int track;
    private static int trackThumb;

    private static final ThreadLocal<float[]> HSV = new ThreadLocal<float[]>() {
        @Override
        protected float[] initialValue() {
            return new float[3];
        }
    };

    /** Таблица «ключ темы -> токен»; строится один раз, ключи темы неизменны. */
    private static SparseIntArray tokens;

    private static final SparseIntArray EMPTY = new SparseIntArray(0);

    /* ============================ Публичный API ============================ */

    /** Сбросить палитру: вызывается после смены акцента или пресета. */
    public static void invalidate() {
        stamp = 0;
        // обои могли смениться — перечитываем системную палитру
        NkgramM3Dynamic.invalidate();
    }

    /**
     * Уровень контраста Material 3: 0 — Standard, 1 — Medium, 2 — High.
     * Как и в Material 3, это меняет только токены (текст, обводки, тональные «этажи»),
     * не трогая размеры, радиусы и анимации.
     */
    public static int contrastLevel() {
        return Math.max(0, Math.min(2, SharedConfig.nkgram_m3_contrast));
    }

    /**
     * Перевести цвет темы в токен Material 3.
     *
     * @param key   ключ {@link Theme}
     * @param color исходный цвет темы
     * @param dark  тёмная ли текущая тема
     * @return цвет M3 либо исходный цвет, если ключ не участвует в M3-слое
     */
    public static int map(int key, int color, boolean dark) {
        if (!SharedConfig.nkgram_material3 && !SharedConfig.nkgram_fluent) {
            return color;
        }
        final int token = tokens().get(key, 0);
        if (token == 0) {
            return color;
        }
        ensurePalette(dark);
        switch (token) {
            case T_SURFACE:
                return surface;
            case T_SURFACE_LOW:
                return surfaceLow;
            case T_SURFACE_CONTAINER:
                return surfaceContainer;
            case T_SURFACE_HIGH:
                return surfaceHigh;
            case T_SURFACE_HIGHEST:
                return surfaceHighest;
            case T_ON_SURFACE:
                return onSurface;
            case T_ON_SURFACE_VARIANT:
                return onSurfaceVariant;
            case T_ON_SURFACE_VARIANT_SOFT:
                return onSurfaceVariantSoft;
            case T_PRIMARY:
                return primary;
            case T_PRIMARY_DEEP:
                return primaryDeep;
            case T_ON_PRIMARY:
                return onPrimary;
            case T_PRIMARY_CONTAINER:
                return primaryContainer;
            case T_PRIMARY_CONTAINER_DEEP:
                return primaryContainerDeep;
            case T_ON_PRIMARY_CONTAINER:
                return onPrimaryContainer;
            case T_ON_PRIMARY_CONTAINER_SOFT:
                return onPrimaryContainerSoft;
            case T_OUTLINE_VARIANT:
                return outlineVariant;
            case T_RIPPLE:
                return ripple;
            case T_RIPPLE_SOFT:
                return rippleSoft;
            case T_TRACK:
                return track;
            case T_TRACK_THUMB:
                return trackThumb;
            case T_ZERO:
                return 0;
            case T_PRIMARY_CONTAINER_SELECTED:
                return primaryContainerSelected;
            default:
                return color;
        }
    }

    /* ============================ Публичные токены ============================ */

    /*
     * Компоненты M3 (карточки настроек, слайдеры, свитчи, лоадеры, плеер) берут цвета
     * отсюда, а не из Theme: им нужны именно токены, а не произвольные ключи темы.
     * Палитра пересобирается при смене акцента и день/ночь.
     */

    private static void ensure() {
        ensurePalette(Theme.isCurrentThemeDark());
    }

    public static boolean isEnabled() {
        return SharedConfig.nkgram_material3 || SharedConfig.nkgram_fluent;
    }

    /**
     * Активное семя акцента: системный цвет, если он включён и доступен, иначе — палитра
     * из настроек. Нужно чипам и превью, которые рисуют «свой» акцент вне темы.
     */
    public static int accentSeed() {
        if (SharedConfig.nkgram_fluent) {
            return Theme.isCurrentThemeDark() ? 0xFF60CDFF : 0xFF005FB8;
        }
        return NkgramM3Dynamic.accentSeed(SharedConfig.nkgramAccentColor());
    }

    /** Активны ли сейчас системные цвета (Material You). */
    public static boolean isDynamic() {
        return NkgramM3Dynamic.active();
    }

    public static int surface() {
        ensure();
        return surface;
    }

    public static int surfaceLow() {
        ensure();
        return surfaceLow;
    }

    public static int surfaceContainer() {
        ensure();
        return surfaceContainer;
    }

    public static int surfaceHigh() {
        ensure();
        return surfaceHigh;
    }

    public static int surfaceHighest() {
        ensure();
        return surfaceHighest;
    }

    public static int onSurface() {
        ensure();
        return onSurface;
    }

    public static int onSurfaceVariant() {
        ensure();
        return onSurfaceVariant;
    }

    public static int onSurfaceVariantSoft() {
        ensure();
        return onSurfaceVariantSoft;
    }

    public static int primary() {
        ensure();
        return primary;
    }

    public static int primaryDeep() {
        ensure();
        return primaryDeep;
    }

    public static int onPrimary() {
        ensure();
        return onPrimary;
    }

    public static int primaryContainer() {
        ensure();
        return primaryContainer;
    }

    public static int primaryContainerSelected() {
        ensure();
        return primaryContainerSelected;
    }

    public static int primaryContainerDeep() {
        ensure();
        return primaryContainerDeep;
    }

    public static int onPrimaryContainer() {
        ensure();
        return onPrimaryContainer;
    }

    public static int onPrimaryContainerSoft() {
        ensure();
        return onPrimaryContainerSoft;
    }

    public static int outlineVariant() {
        ensure();
        return outlineVariant;
    }

    public static int ripple() {
        ensure();
        return ripple;
    }

    public static int rippleSoft() {
        ensure();
        return rippleSoft;
    }

    public static int track() {
        ensure();
        return track;
    }

    public static int trackThumb() {
        ensure();
        return trackThumb;
    }

    /* ============================ Палитра ============================ */

    private static int tone(int seed, float value, float chroma) {
        final float[] hsv = HSV.get();
        Color.colorToHSV(seed, hsv);
        hsv[1] = Math.min(1f, hsv[1] * chroma);
        hsv[2] = Math.max(0f, Math.min(1f, value));
        return Color.HSVToColor(hsv);
    }

    private static void ensureFluentPalette(boolean dark) {
        final int nextStamp = (0x464C5545 ^ (dark ? 0x5f5f5f5f : 0x2a2a2a2a));
        if (nextStamp == stamp) {
            return;
        }
        if (!dark) {
            primary = 0xFF005FB8;
            primaryDeep = 0xFF004C99;
            onPrimary = 0xFFFFFFFF;
            primaryContainer = 0xFFD6E8FA;
            primaryContainerSelected = 0xFFC2DDF5;
            primaryContainerDeep = 0xFFB3D3EF;
            onPrimaryContainer = 0xFF003A6B;
            onPrimaryContainerSoft = 0xB3003A6B;
            surface = 0xFFF3F3F3;
            surfaceLow = 0xFFEAEAEA;
            surfaceContainer = 0xFFFFFFFF;
            surfaceHigh = 0xFFFFFFFF;
            surfaceHighest = 0xFFF7F7F7;
            onSurface = 0xFF1A1A1A;
            onSurfaceVariant = 0xFF5D5D5D;
            onSurfaceVariantSoft = 0xB35D5D5D;
            outlineVariant = 0xFFD9D9D9;
            ripple = 0x1F000000;
            rippleSoft = 0x14000000;
            track = 0xFFE0E0E0;
            trackThumb = 0xFFFFFFFF;
        } else {
            primary = 0xFF60CDFF;
            primaryDeep = 0xFF4CC2FF;
            onPrimary = 0xFF000000;
            primaryContainer = 0xFF1B3B4D;
            primaryContainerSelected = 0xFF254B61;
            primaryContainerDeep = 0xFF15303F;
            onPrimaryContainer = 0xFFD6EEFF;
            onPrimaryContainerSoft = 0xB3D6EEFF;
            surface = 0xFF202020;
            surfaceLow = 0xFF1A1A1A;
            surfaceContainer = 0xFF2B2B2B;
            surfaceHigh = 0xFF323232;
            surfaceHighest = 0xFF3A3A3A;
            onSurface = 0xFFFFFFFF;
            onSurfaceVariant = 0xFFC9C9C9;
            onSurfaceVariantSoft = 0xB3C9C9C9;
            outlineVariant = 0xFF3D3D3D;
            ripple = 0x1FFFFFFF;
            rippleSoft = 0x14FFFFFF;
            track = 0xFF3A3A3A;
            trackThumb = 0xFFB0B0B0;
        }
        stamp = nextStamp;
    }

    private static void ensurePalette(boolean dark) {
        if (SharedConfig.nkgram_fluent) {
            ensureFluentPalette(dark);
            return;
        }
        final int paletteSeed = SharedConfig.nkgramAccentColor();
        /*
         * Material You: если включены «Цвета системы», акцент берётся из системной палитры
         * (обои пользователя), а поверхности считаются от нейтральной шкалы системы —
         * именно поэтому Telegram начинает выглядеть как остальные M3-приложения.
         * Если палитры нет, всё работает на выбранном вручную семени, как раньше.
         */
        final int seed = NkgramM3Dynamic.accentSeed(paletteSeed);
        // тон поверхностей — отдельная настройка: фоны, карточки и меню получают оттенок,
        // а сам акцент остаётся прежним (ядро дизайн-системы «Студии оформления»)
        final int surfaceSeed = SharedConfig.nkgramSurfaceTintSeed(NkgramM3Dynamic.surfaceSeed(seed));
        final int contrast = contrastLevel();
        int nextStamp = (seed * 31 + surfaceSeed) ^ (dark ? 0x5f5f5f5f : 0x2a2a2a2a) ^ (contrast * 0x9e3779b9);
        if (nextStamp == 0) {
            // 0 — служебное значение «палитра не собрана»
            nextStamp = 1;
        }
        if (nextStamp == stamp) {
            return;
        }

        // сначала считаем всё в локальные переменные, потом публикуем одним заходом:
        // getColor() может читать палитру из другого потока (загрузка темы в фоне)
        final int nPrimary, nPrimaryDeep, nOnPrimary, nPrimaryContainer, nPrimaryContainerSelected, nPrimaryContainerDeep;
        final int nOnPrimaryContainer, nOnPrimaryContainerSoft;
        final int nSurface, nSurfaceLow, nSurfaceContainer, nSurfaceHigh, nSurfaceHighest;
        final int nOnSurface, nOnSurfaceVariant, nOnSurfaceVariantSoft;
        final int nOutlineVariant, nRipple, nRippleSoft, nTrack, nTrackThumb;

        if (!dark) {
            nPrimary = seed;
            nOnPrimary = 0xFFFFFFFF;
            nPrimaryContainer = tone(seed, 0.88f, 0.28f);
            nOnPrimaryContainer = tone(seed, 0.16f, 0.55f);
            nPrimaryContainerSelected = ColorUtils.blendARGB(nPrimaryContainer, seed, 0.10f);
            nPrimaryContainerDeep = ColorUtils.blendARGB(nPrimaryContainer, nOnPrimaryContainer, 0.10f);
            nOnPrimaryContainerSoft = ColorUtils.setAlphaComponent(nOnPrimaryContainer, 0xB3);
            nPrimaryDeep = ColorUtils.blendARGB(nPrimary, 0xFF000000, 0.16f);
            nSurface = tone(surfaceSeed, 0.985f, 0.03f);
            nSurfaceLow = tone(surfaceSeed, 0.955f, 0.035f);
            nSurfaceContainer = tone(surfaceSeed, 0.935f, 0.045f);
            nSurfaceHigh = tone(surfaceSeed, 0.912f, 0.05f);
            nSurfaceHighest = tone(surfaceSeed, 0.885f, 0.055f);
            nOnSurface = tone(surfaceSeed, 0.13f, 0.08f);
            nOnSurfaceVariant = tone(surfaceSeed, 0.35f, 0.18f);
            nOnSurfaceVariantSoft = ColorUtils.setAlphaComponent(nOnSurfaceVariant, 0xB3);
            nOutlineVariant = tone(surfaceSeed, 0.83f, 0.08f);
            nRipple = ColorUtils.setAlphaComponent(nOnSurface, 0x1F);
            nRippleSoft = ColorUtils.setAlphaComponent(nOnSurface, 0x14);
            nTrack = tone(surfaceSeed, 0.87f, 0.06f);
            nTrackThumb = 0xFFFFFFFF;
        } else {
            nPrimary = ColorUtils.blendARGB(seed, 0xFFFFFFFF, 0.45f);
            nOnPrimary = tone(seed, 0.15f, 0.45f);
            nPrimaryContainer = tone(seed, 0.30f, 0.40f);
            nOnPrimaryContainer = tone(seed, 0.92f, 0.20f);
            nPrimaryContainerSelected = ColorUtils.blendARGB(nPrimaryContainer, nPrimary, 0.16f);
            nPrimaryContainerDeep = ColorUtils.blendARGB(nPrimaryContainer, nOnPrimaryContainer, 0.12f);
            nOnPrimaryContainerSoft = ColorUtils.setAlphaComponent(nOnPrimaryContainer, 0xB3);
            nPrimaryDeep = ColorUtils.blendARGB(nPrimary, 0xFFFFFFFF, 0.12f);
            nSurface = tone(surfaceSeed, 0.09f, 0.03f);
            nSurfaceLow = tone(surfaceSeed, 0.12f, 0.035f);
            nSurfaceContainer = tone(surfaceSeed, 0.15f, 0.04f);
            nSurfaceHigh = tone(surfaceSeed, 0.19f, 0.045f);
            nSurfaceHighest = tone(surfaceSeed, 0.23f, 0.05f);
            nOnSurface = tone(surfaceSeed, 0.92f, 0.05f);
            nOnSurfaceVariant = tone(surfaceSeed, 0.78f, 0.10f);
            nOnSurfaceVariantSoft = ColorUtils.setAlphaComponent(nOnSurfaceVariant, 0xB3);
            nOutlineVariant = tone(surfaceSeed, 0.30f, 0.06f);
            nRipple = ColorUtils.setAlphaComponent(0xFFFFFFFF, 0x1F);
            nRippleSoft = ColorUtils.setAlphaComponent(0xFFFFFFFF, 0x14);
            nTrack = tone(surfaceSeed, 0.30f, 0.06f);
            nTrackThumb = tone(surfaceSeed, 0.72f, 0.06f);
        }

        /*
         * Контраст M3: Standard оставляет палитру как есть, Medium и High сильнее разводят
         * текст, обводки и тональные «этажи» (как настройка Contrast в Material 3).
         * Считаем в отдельные переменные, чтобы публикация осталась одним заходом.
         */
        final int fPrimary, fOnSurface, fOnSurfaceVariant, fOnSurfaceVariantSoft;
        final int fOutlineVariant, fSurfaceHigh, fSurfaceHighest;
        if (contrast <= 0) {
            fPrimary = nPrimary;
            fOnSurface = nOnSurface;
            fOnSurfaceVariant = nOnSurfaceVariant;
            fOnSurfaceVariantSoft = nOnSurfaceVariantSoft;
            fOutlineVariant = nOutlineVariant;
            fSurfaceHigh = nSurfaceHigh;
            fSurfaceHighest = nSurfaceHighest;
        } else {
            final float k = contrast >= 2 ? 1f : 0.5f;
            final int pole = dark ? 0xFFFFFFFF : 0xFF000000;
            fPrimary = ColorUtils.blendARGB(nPrimary, pole, 0.14f * k);
            fOnSurface = ColorUtils.blendARGB(nOnSurface, pole, 0.35f * k);
            fOnSurfaceVariant = ColorUtils.blendARGB(nOnSurfaceVariant, pole, 0.30f * k);
            fOnSurfaceVariantSoft = ColorUtils.setAlphaComponent(fOnSurfaceVariant, 0xD9);
            fOutlineVariant = ColorUtils.blendARGB(nOutlineVariant, pole, 0.25f * k);
            // меню и диалоги заметнее отделяются от поверхности списка
            fSurfaceHigh = ColorUtils.blendARGB(nSurfaceHigh, pole, 0.05f * k);
            fSurfaceHighest = ColorUtils.blendARGB(nSurfaceHighest, pole, 0.08f * k);
        }

        primary = fPrimary;
        primaryDeep = nPrimaryDeep;
        onPrimary = nOnPrimary;
        primaryContainer = nPrimaryContainer;
        primaryContainerSelected = nPrimaryContainerSelected;
        primaryContainerDeep = nPrimaryContainerDeep;
        onPrimaryContainer = nOnPrimaryContainer;
        onPrimaryContainerSoft = nOnPrimaryContainerSoft;
        surface = nSurface;
        surfaceLow = nSurfaceLow;
        surfaceContainer = nSurfaceContainer;
        surfaceHigh = fSurfaceHigh;
        surfaceHighest = fSurfaceHighest;
        onSurface = fOnSurface;
        onSurfaceVariant = fOnSurfaceVariant;
        onSurfaceVariantSoft = fOnSurfaceVariantSoft;
        outlineVariant = fOutlineVariant;
        ripple = nRipple;
        rippleSoft = nRippleSoft;
        track = nTrack;
        trackThumb = nTrackThumb;
        stamp = nextStamp;
    }

    /* ============================ Карта ключей ============================ */

    private static void put(SparseIntArray map, int token, int... keys) {
        for (int i = 0; i < keys.length; i++) {
            if (keys[i] > 0) {
                map.put(keys[i], token);
            }
        }
    }

    private static SparseIntArray tokens() {
        SparseIntArray map = tokens;
        if (map != null) {
            return map;
        }
        // ключи Theme выставляются при его инициализации: если таблица ещё не готова,
        // не кэшируем пустой набор, а просто не красим M3 в этот раз
        if (Theme.key_windowBackgroundWhite == 0 || Theme.key_chat_outBubble == 0) {
            return EMPTY;
        }

        map = new SparseIntArray(320);

        /* ---------------------------- поверхности ---------------------------- */

        put(map, T_SURFACE,
                Theme.key_windowBackgroundWhite,
                Theme.key_dialogBackground,
                Theme.key_actionBarDefault,
                Theme.key_actionBarDefaultArchived,
                Theme.key_player_background,
                Theme.key_inappPlayerBackground,
                Theme.key_iv_background,
                Theme.key_chat_stickersHintPanel,
                Theme.key_chat_topPanelBackground);

        put(map, T_SURFACE_LOW,
                Theme.key_windowBackgroundGray,
                Theme.key_dialogBackgroundGray);

        put(map, T_SURFACE_CONTAINER,
                Theme.key_graySection,
                Theme.key_chat_emojiPanelBackground,
                Theme.key_chat_botKeyboardButtonBackground,
                Theme.key_dialogGiftsBackground,
                Theme.key_wallet_comment,
                Theme.key_chat_messagePanelBackground);

        put(map, T_SURFACE_HIGH,
                Theme.key_actionBarDefaultSubmenuBackground,
                Theme.key_chats_menuBackground,
                Theme.key_profile_actionBackground,
                Theme.key_dialogSearchBackground);

        put(map, T_SURFACE_HIGHEST,
                Theme.key_actionBarActionModeReaction,
                Theme.key_chat_inBubbleSelected,
                Theme.key_chat_botKeyboardButtonBackgroundPressed);

        /* ---------------------------- текст ---------------------------- */

        put(map, T_ON_SURFACE,
                Theme.key_windowBackgroundWhiteBlackText,
                Theme.key_dialogTextBlack,
                Theme.key_chats_name,
                Theme.key_chats_nameArchived,
                Theme.key_profile_title,
                Theme.key_actionBarDefaultTitle,
                Theme.key_actionBarDefaultArchivedTitle,
                Theme.key_actionBarDefaultSearch,
                Theme.key_actionBarDefaultArchivedSearch,
                Theme.key_actionBarDefaultSubmenuItem,
                Theme.key_actionBarActionModeDefaultIcon,
                Theme.key_chats_menuItemText,
                Theme.key_chat_messagePanelText,
                Theme.key_dialogSearchText,
                Theme.key_groupcreate_spanText,
                Theme.key_inappPlayerTitle,
                Theme.key_inappPlayerPerformer,
                Theme.key_player_actionBarTitle,
                Theme.key_actionBarDefaultIcon,
                Theme.key_actionBarDefaultArchivedIcon);

        put(map, T_ON_SURFACE_VARIANT,
                Theme.key_windowBackgroundWhiteGrayText,
                Theme.key_windowBackgroundWhiteGrayText2,
                Theme.key_windowBackgroundWhiteGrayText3,
                Theme.key_windowBackgroundWhiteGrayText4,
                Theme.key_windowBackgroundWhiteGrayText5,
                Theme.key_windowBackgroundWhiteGrayText6,
                Theme.key_windowBackgroundWhiteGrayText7,
                Theme.key_windowBackgroundWhiteGrayText8,
                Theme.key_windowBackgroundWhiteGrayIcon,
                Theme.key_windowBackgroundWhiteHintText,
                Theme.key_dialogTextGray2,
                Theme.key_dialogTextGray3,
                Theme.key_dialogTextGray4,
                Theme.key_dialogTextHint,
                Theme.key_chats_message,
                Theme.key_chats_messageArchived,
                Theme.key_chats_message_threeLines,
                Theme.key_chats_date,
                Theme.key_chats_date_bold,
                Theme.key_chats_pinnedIcon,
                Theme.key_chats_muteIcon,
                Theme.key_chats_menuItemIcon,
                Theme.key_profile_status,
                Theme.key_profile_tabText,
                Theme.key_actionBarDefaultSubtitle,
                Theme.key_actionBarDefaultSearchPlaceholder,
                Theme.key_actionBarDefaultArchivedSearchPlaceholder,
                Theme.key_dialogIcon,
                Theme.key_dialogSearchHint,
                Theme.key_dialogSearchIcon,
                Theme.key_dialogEmptyText,
                Theme.key_dialogEmptyImage,
                Theme.key_emptyListPlaceholder,
                Theme.key_chat_messagePanelHint,
                Theme.key_chat_messagePanelIcons,
                Theme.key_chat_muteIcon,
                Theme.key_chat_lockIcon,
                Theme.key_chat_searchPanelIcons,
                Theme.key_chat_searchPanelText,
                Theme.key_chat_replyPanelClose,
                Theme.key_chat_topPanelClose,
                Theme.key_chat_topPanelMessage,
                Theme.key_player_actionBarSubtitle,
                Theme.key_player_actionBarItems,
                Theme.key_player_time,
                Theme.key_player_button,
                Theme.key_share_icon,
                Theme.key_chat_inTimeText,
                Theme.key_chat_inViews,
                Theme.key_chat_inMenu);

        put(map, T_ON_SURFACE_VARIANT_SOFT,
                Theme.key_chat_inSentClock,
                Theme.key_chat_inAdminText);

        /* ---------------------------- акцент ---------------------------- */

        put(map, T_PRIMARY,
                Theme.key_dialogTextBlue,
                Theme.key_dialogTextBlue2,
                Theme.key_dialogTextBlue4,
                Theme.key_dialogTextGray,
                Theme.key_dialogTopBackground,
                Theme.key_dialogButton,
                Theme.key_dialogFloatingButton,
                Theme.key_dialogLineProgress,
                Theme.key_windowBackgroundWhiteBlueText,
                Theme.key_windowBackgroundWhiteBlueText2,
                Theme.key_windowBackgroundWhiteBlueText3,
                Theme.key_windowBackgroundWhiteBlueText4,
                Theme.key_windowBackgroundWhiteBlueText5,
                Theme.key_windowBackgroundWhiteBlueText6,
                Theme.key_windowBackgroundWhiteBlueText7,
                Theme.key_windowBackgroundWhiteBlueButton,
                Theme.key_windowBackgroundWhiteBlueIcon,
                Theme.key_windowBackgroundWhiteValueText,
                Theme.key_windowBackgroundWhiteLinkText,
                Theme.key_windowBackgroundWhiteBlueHeader,
                Theme.key_windowBackgroundWhiteInputFieldActivated,
                Theme.key_dialogInputFieldActivated,
                Theme.key_chats_nameMessage,
                Theme.key_chats_nameMessage_threeLines,
                Theme.key_chats_attachMessage,
                Theme.key_chats_actionMessage,
                Theme.key_chats_unreadCounter,
                Theme.key_chats_tabUnreadActiveBackground,
                Theme.key_chats_archiveBackground,
                Theme.key_chats_archivePullDownBackgroundActive,
                Theme.key_chats_actionBackground,
                Theme.key_chats_verifiedBackground,
                Theme.key_chats_menuTopBackgroundCats,
                Theme.key_chats_menuItemCheck,
                Theme.key_chat_status,
                Theme.key_chat_inInstant,
                Theme.key_chat_fieldOverlayText,
                Theme.key_chat_replyPanelName,
                Theme.key_chat_replyPanelIcons,
                Theme.key_chat_topPanelTitle,
                Theme.key_chat_topPanelLine,
                Theme.key_chat_addContact,
                Theme.key_chat_botSwitchToInlineText,
                Theme.key_chat_inlineResultIcon,
                Theme.key_chat_unreadMessagesStartText,
                Theme.key_chat_messagePanelSend,
                Theme.key_chat_messagePanelCursor,
                Theme.key_chat_messagePanelVoiceBackground,
                Theme.key_chat_goDownButtonCounterBackground,
                Theme.key_chat_inLoader,
                Theme.key_chat_inLoaderSelected,
                Theme.key_chat_inReplyLine,
                Theme.key_chat_inReplyNameText,
                Theme.key_chat_inViaBotNameText,
                Theme.key_chat_inSiteNameText,
                Theme.key_chat_inContactNameText,
                Theme.key_chat_inFileNameText,
                Theme.key_chat_inAudioTitleText,
                Theme.key_chat_inForwardedNameText,
                Theme.key_chat_inQuote,
                Theme.key_chat_inContactBackground,
                Theme.key_chat_inAudioSeekbarFill,
                Theme.key_chat_inVoiceSeekbarFill,
                Theme.key_chat_attachActiveTab,
                Theme.key_chat_attachCheckBoxBackground,
                Theme.key_progressCircle,
                // прогресс плеера и видео: в M3 это акцентная часть дорожки
                Theme.key_player_progress,
                Theme.key_fastScrollActive,
                Theme.key_switchTrackChecked,
                Theme.key_switch2TrackChecked,
                Theme.key_switchTrackBlueChecked,
                Theme.key_checkboxSquareBackground,
                Theme.key_dialogCheckboxSquareBackground,
                Theme.key_dialogRoundCheckBox,
                Theme.key_radioBackgroundChecked,
                Theme.key_dialogRadioBackgroundChecked,
                Theme.key_featuredStickers_addButton,
                Theme.key_featuredStickers_addedIcon,
                Theme.key_featuredStickers_removeButtonText,
                Theme.key_botKeyboard_button_primary,
                Theme.key_picker_enabledButton,
                Theme.key_picker_badge,
                Theme.key_changephoneinfo_image2,
                Theme.key_profile_tabSelectedText,
                Theme.key_profile_tabSelectedLine,
                Theme.key_profile_creatorIcon,
                Theme.key_actionBarTabActiveText,
                Theme.key_actionBarTabLine,
                Theme.key_glass_tabSelected,
                Theme.key_glass_tabSelectedText,
                Theme.key_telegram_color,
                Theme.key_telegram_color_text,
                Theme.key_telegram_color_dialogsLogo,
                Theme.key_contacts_inviteBackground,
                Theme.key_location_placeLocationBackground);

        put(map, T_PRIMARY_DEEP,
                Theme.key_featuredStickers_addButtonPressed,
                Theme.key_chats_actionPressedBackground,
                Theme.key_switchTrackBlueSelectorChecked);

        put(map, T_ON_PRIMARY,
                Theme.key_chats_unreadCounterText,
                Theme.key_chats_verifiedCheck,
                Theme.key_chats_archiveIcon,
                Theme.key_chats_archiveText,
                Theme.key_chats_mentionIcon,
                Theme.key_chats_actionIcon,
                Theme.key_chats_menuName,
                Theme.key_dialogCheckboxSquareCheck,
                Theme.key_checkboxSquareCheck,
                Theme.key_dialogRoundCheckBoxCheck,
                Theme.key_dialogFloatingIcon,
                Theme.key_featuredStickers_buttonText,
                Theme.key_featuredStickers_buttonProgress,
                Theme.key_passport_authorizeText,
                Theme.key_contacts_inviteText,
                Theme.key_picker_badgeText,
                Theme.key_chat_attachIcon,
                Theme.key_chat_goDownButtonCounter,
                Theme.key_profile_verifiedCheck,
                Theme.key_switchTrackBlueThumbChecked,
                Theme.key_location_sendLocationIcon,
                Theme.key_location_sendLiveLocationIcon);

        /* ---------------------------- пузыри ---------------------------- */

        put(map, T_PRIMARY_CONTAINER,
                Theme.key_chat_outBubble);

        put(map, T_PRIMARY_CONTAINER_SELECTED,
                Theme.key_chat_outBubbleSelected);

        // градиент в M3 не нужен: пузырь — ровная тональная поверхность
        put(map, T_ZERO,
                Theme.key_chat_outBubbleGradient1,
                Theme.key_chat_outBubbleGradient2,
                Theme.key_chat_outBubbleGradient3,
                Theme.key_chat_outBubbleGradientAnimated);

        put(map, T_PRIMARY_CONTAINER_DEEP,
                Theme.key_chat_outFileBackground,
                Theme.key_chat_outFileBackgroundSelected,
                Theme.key_chat_outFileProgress,
                Theme.key_chat_outAudioProgress,
                Theme.key_chat_outAudioSelectedProgress);

        put(map, T_ON_PRIMARY_CONTAINER,
                Theme.key_chat_messageTextOut,
                Theme.key_chat_messageLinkOut,
                Theme.key_chat_outSentCheck,
                Theme.key_chat_outSentCheckSelected,
                Theme.key_chat_outSentCheckRead,
                Theme.key_chat_outSentCheckReadSelected,
                Theme.key_chat_outSentClock,
                Theme.key_chat_outSentClockSelected,
                Theme.key_chat_outInstant,
                Theme.key_chat_outInstantSelected,
                Theme.key_chat_outReplyLine,
                Theme.key_chat_outReplyLine2,
                Theme.key_chat_outReplyNameText,
                Theme.key_chat_outReplyMessageText,
                Theme.key_chat_outSiteNameText,
                Theme.key_chat_outViaBotNameText,
                Theme.key_chat_outForwardedNameText,
                Theme.key_chat_outFileNameText,
                Theme.key_chat_outContactNameText,
                Theme.key_chat_outContactPhoneText,
                Theme.key_chat_outContactPhoneSelectedText,
                Theme.key_chat_outAudioTitleText,
                Theme.key_chat_outAudioSeekbarFill,
                Theme.key_chat_outVoiceSeekbarFill,
                Theme.key_chat_outLoader,
                Theme.key_chat_outLoaderSelected,
                Theme.key_chat_outQuote,
                Theme.key_chat_outPreviewInstantText,
                Theme.key_chat_outPreviewLine,
                Theme.key_chat_outAdminSelectedText);

        put(map, T_ON_PRIMARY_CONTAINER_SOFT,
                Theme.key_chat_outTimeText,
                Theme.key_chat_outTimeSelectedText,
                Theme.key_chat_outViews,
                Theme.key_chat_outViewsSelected,
                Theme.key_chat_outMenu,
                Theme.key_chat_outMenuSelected,
                Theme.key_chat_outAdminText,
                Theme.key_chat_outAudioDurationText,
                Theme.key_chat_outAudioDurationSelectedText,
                Theme.key_chat_outAudioPerformerText,
                Theme.key_chat_outAudioPerformerSelectedText,
                Theme.key_chat_outFileInfoText,
                Theme.key_chat_outFileInfoSelectedText,
                Theme.key_chat_outReplyMediaMessageText,
                Theme.key_chat_outReplyMediaMessageSelectedText);

        put(map, T_SURFACE_HIGH,
                Theme.key_chat_inBubble);

        /* ---------------------------- обводки и ripple ---------------------------- */

        put(map, T_OUTLINE_VARIANT,
                Theme.key_divider,
                Theme.key_actionBarDefaultSubmenuSeparator,
                Theme.key_dialogGrayLine,
                Theme.key_table_border,
                Theme.key_chat_replyPanelLine,
                Theme.key_wallet_out_commentBorder,
                Theme.key_dialogShadowLine,
                Theme.key_chat_inAudioSeekbar,
                Theme.key_chat_inVoiceSeekbar);

        put(map, T_RIPPLE,
                Theme.key_listSelector,
                Theme.key_actionBarDefaultSelector,
                Theme.key_actionBarDefaultArchivedSelector,
                Theme.key_actionBarWhiteSelector,
                Theme.key_actionBarTabSelector,
                Theme.key_actionBarActionModeDefaultSelector,
                Theme.key_dialogButtonSelector,
                Theme.key_dialogFloatingButtonPressed,
                Theme.key_stickers_menuSelector,
                Theme.key_player_actionBarSelector,
                Theme.key_profile_tabSelector,
                Theme.key_avatar_actionBarSelectorBlue,
                Theme.key_location_actionPressedBackground,
                Theme.key_switchTrackBlueSelector);

        put(map, T_RIPPLE_SOFT,
                Theme.key_settings_listSelector,
                Theme.key_profile_actionPressedBackground);

        put(map, T_TRACK,
                Theme.key_switchTrack,
                Theme.key_switchTrackBlue,
                Theme.key_switch2Track,
                Theme.key_player_progressBackground,
                Theme.key_player_progressCachedBackground,
                Theme.key_checkboxSquareUnchecked,
                Theme.key_dialogCheckboxSquareUnchecked,
                Theme.key_radioBackground,
                Theme.key_dialogRadioBackground);

        put(map, T_TRACK_THUMB,
                Theme.key_switchTrackBlueThumb);

        tokens = map;
        // NKgram: ключи стеклянных иконок/текста — в дизайн-пилюлях берём цвета поверхности.
        put(map, T_ON_SURFACE, Theme.key_glass_defaultText);
        put(map, T_ON_SURFACE_VARIANT, Theme.key_glass_defaultIcon, Theme.key_glass_tabUnselected);
        put(map, T_SURFACE, Theme.key_glass_targetMainTabs, Theme.key_glass_targetMainTopPanel);

        return map;
    }
}
