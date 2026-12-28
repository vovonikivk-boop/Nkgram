/*
 * This is the source code of Telegram for Android v. 5.x.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package org.telegram.messenger;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.os.Build;
import android.os.Environment;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Base64;
import android.webkit.WebView;

import androidx.annotation.IntDef;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.core.content.pm.ShortcutManagerCompat;

import org.json.JSONObject;
import org.telegram.utils.proxy.ProxySettings;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.InputSerializedData;
import org.telegram.tgnet.OutputSerializedData;
import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.SwipeGestureSettingsView;
import org.telegram.ui.LaunchActivity;

import java.io.File;
import java.io.RandomAccessFile;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public class SharedConfig {
    /**
     * V2: Ping and check time serialized
     */
    private final static int PROXY_SCHEMA_V2 = 2;
    private final static int PROXY_SCHEMA_V3 = 3;
    private final static int PROXY_CURRENT_SCHEMA_VERSION = PROXY_SCHEMA_V3;

    public final static int PASSCODE_TYPE_PIN = 0,
            PASSCODE_TYPE_PASSWORD = 1;
    private static int legacyDevicePerformanceClass = -1;

    public static boolean loopStickers() {
        return LiteMode.isEnabled(LiteMode.FLAG_ANIMATED_STICKERS_CHAT);
    }

    public static boolean readOnlyStorageDirAlertShowed;

    public static void checkSdCard(File file) {
        if (file == null || SharedConfig.storageCacheDir == null || readOnlyStorageDirAlertShowed) {
            return;
        }
        if (file.getPath().startsWith(SharedConfig.storageCacheDir)) {
            AndroidUtilities.runOnUIThread(() -> {
                if (readOnlyStorageDirAlertShowed) {
                    return;
                }
                BaseFragment fragment = LaunchActivity.getLastFragment();
                if (fragment != null && fragment.getParentActivity() != null) {
                    SharedConfig.storageCacheDir = null;
                    SharedConfig.saveConfig();
                    ImageLoader.getInstance().checkMediaPaths(() -> {

                    });

                    readOnlyStorageDirAlertShowed = true;
                    AlertDialog.Builder dialog = new AlertDialog.Builder(fragment.getParentActivity());
                    dialog.setTitle(LocaleController.getString(R.string.SdCardError));
                    dialog.setSubtitle(LocaleController.getString(R.string.SdCardErrorDescription));
                    dialog.setPositiveButton(LocaleController.getString(R.string.DoNotUseSDCard), (dialog1, which) -> {

                    });
                    Dialog dialogFinal = dialog.create();
                    dialogFinal.setCanceledOnTouchOutside(false);
                    dialogFinal.show();
                }
            });
        }
    }

    static Boolean allowPreparingHevcPlayers;

    public static boolean allowPreparingHevcPlayers() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.M) {
            return false;
        }
        if (allowPreparingHevcPlayers == null) {
            int codecCount = MediaCodecList.getCodecCount();
            int maxInstances = 0;
            int capabilities = 0;

            for (int i = 0; i < codecCount; i++) {
                MediaCodecInfo codecInfo = MediaCodecList.getCodecInfoAt(i);
                if (codecInfo.isEncoder()) {
                    continue;
                }

                boolean found = false;
                for (int k = 0; k < codecInfo.getSupportedTypes().length; k++) {
                    if (codecInfo.getSupportedTypes()[k].contains("video/hevc")) {
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    continue;
                }
                capabilities = codecInfo.getCapabilitiesForType("video/hevc").getMaxSupportedInstances();
                if (capabilities > maxInstances) {
                    maxInstances = capabilities;
                }
            }
            allowPreparingHevcPlayers = maxInstances >= 8;
        }
        return allowPreparingHevcPlayers;
    }

    public static void togglePaymentByInvoice() {
        payByInvoice = !payByInvoice;
        ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE)
                .edit()
                .putBoolean("payByInvoice", payByInvoice)
                .apply();
    }

    public static void toggleSurfaceInStories() {
        useSurfaceInStories = !useSurfaceInStories;
        ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE)
                .edit()
                .putBoolean("useSurfaceInStories", useSurfaceInStories)
                .apply();
    }

    public static void togglePhotoViewerBlur() {
        photoViewerBlur = !photoViewerBlur;
        ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE)
                .edit()
                .putBoolean("photoViewerBlur", photoViewerBlur)
                .apply();
    }

    private static String goodHevcEncoder;
    private static HashSet<String> hevcEncoderWhitelist = new HashSet<>();
    static {
        hevcEncoderWhitelist.add("c2.exynos.hevc.encoder");
        hevcEncoderWhitelist.add("OMX.Exynos.HEVC.Encoder".toLowerCase());
    }

    @RequiresApi(api = Build.VERSION_CODES.Q)
    public static String findGoodHevcEncoder() {
        if (goodHevcEncoder == null) {
            int codecCount = MediaCodecList.getCodecCount();
            for (int i = 0; i < codecCount; i++) {
                MediaCodecInfo codecInfo = MediaCodecList.getCodecInfoAt(i);
                if (!codecInfo.isEncoder()) {
                    continue;
                }

                for (int k = 0; k < codecInfo.getSupportedTypes().length; k++) {
                    if (codecInfo.getSupportedTypes()[k].contains("video/hevc") && codecInfo.isHardwareAccelerated() && isWhitelisted(codecInfo)) {
                        return goodHevcEncoder = codecInfo.getName();
                    }
                }
            }
            goodHevcEncoder = "";
        }
        return TextUtils.isEmpty(goodHevcEncoder) ? null : goodHevcEncoder;
    }

    private static boolean isWhitelisted(MediaCodecInfo codecInfo) {
        if (BuildVars.DEBUG_PRIVATE_VERSION) {
            return true;
        }
        return hevcEncoderWhitelist.contains(codecInfo.getName().toLowerCase());
    }

    @Retention(RetentionPolicy.SOURCE)
    @IntDef({
            PASSCODE_TYPE_PIN,
            PASSCODE_TYPE_PASSWORD
    })
    public @interface PasscodeType {}

    public final static int SAVE_TO_GALLERY_FLAG_PEER = 1;
    public final static int SAVE_TO_GALLERY_FLAG_GROUP = 2;
    public final static int SAVE_TO_GALLERY_FLAG_CHANNELS = 4;

    @PushListenerController.PushType
    public static int pushType = PushListenerController.PUSH_TYPE_FIREBASE;
    public static String pushString = "";
    public static String pushStringStatus = "";
    public static long pushStringGetTimeStart;
    public static long pushStringGetTimeEnd;
    public static boolean pushStatSent;
    public static byte[] pushAuthKey;
    public static byte[] pushAuthKeyId;
    public static boolean forceForumTabs;
    public static boolean fastWallpaperDisabled;
    public static boolean frameMetricsEnabled;

    public static String directShareHash;

    @PasscodeType
    public static int passcodeType;
    public static String passcodeHash = "";
    public static long passcodeRetryInMs;
    public static long lastUptimeMillis;
    public static int badPasscodeTries;
    public static byte[] passcodeSalt = new byte[0];
    public static boolean appLocked;
    public static int autoLockIn = 60 * 60;

    public static boolean saveIncomingPhotos;
    public static boolean allowScreenCapture;
    public static int lastPauseTime;
    public static boolean isWaitingForPasscodeEnter;
    public static boolean useFingerprintLock = true;
    public static boolean useFaceLock = true;
    public static int suggestStickers;
    public static boolean suggestAnimatedEmoji;
    public static int keepMedia = CacheByChatsController.KEEP_MEDIA_ONE_MONTH; //deprecated
    public static int lastKeepMediaCheckTime;
    public static int lastLogsCheckTime;
    public static int textSelectionHintShows;
    public static int scheduledOrNoSoundHintShows;
    public static long scheduledOrNoSoundHintSeenAt;
    public static int scheduledHintShows;
    public static long scheduledHintSeenAt;
    public static int lockRecordAudioVideoHint;
    public static boolean forwardingOptionsHintShown, replyingOptionsHintShown;
    public static boolean searchMessagesAsListUsed;
    public static boolean stickersReorderingHintUsed;
    public static int dayNightWallpaperSwitchHint;
    public static boolean storyReactionsLongPressHint;
    public static boolean storiesIntroShown;
    public static boolean disableVoiceAudioEffects;
    public static boolean forceDisableTabletMode;
    public static boolean updateStickersOrderOnSend = true;
    public static boolean bigCameraForRound;
    public static Boolean useCamera2Force;
    public static boolean useNewBlur;
    public static boolean useSurfaceInStories;
    public static boolean photoViewerBlur = true;
    public static boolean payByInvoice;
    public static int stealthModeSendMessageConfirm = 2;
    private static int lastLocalId = -210000;
    public static boolean walletUseFingerprintLock = true;

    public static String storageCacheDir;

    private static String passportConfigJson = "";
    private static HashMap<String, String> passportConfigMap;
    public static int passportConfigHash;

    private static boolean configLoaded;
    private static final Object sync = new Object();
    private static final Object localIdSync = new Object();

//    public static int saveToGalleryFlags;
    public static int mapPreviewType = 2;
    public static int searchEngineType = 0;
    public static String searchEngineCustomURLQuery, searchEngineCustomURLAutocomplete;
    public static boolean chatBubbles = Build.VERSION.SDK_INT >= 30;
    public static boolean raiseToSpeak = false;
    public static boolean raiseToListen = true;
    public static boolean nextMediaTap = true;
    public static boolean recordViaSco = false;
    public static boolean adaptableColorInBrowser = true;
    public static boolean onlyLocalInstantView = false;
    public static boolean directShare = true;
    public static boolean inappCamera = true;
    public static boolean roundCamera16to9 = true;
    public static boolean noSoundHintShowed = false;
    public static boolean streamMedia = true;
    public static boolean streamAllVideo = false;
    public static boolean streamMkv = false;
    public static boolean saveStreamMedia = true;
    public static boolean pauseMusicOnRecord = false;
    public static boolean pauseMusicOnMedia = false;
    public static boolean compactMode = false;
    public static boolean noiseSupression;
    public static boolean debugWebView;
    /** Experimental: a widget frame unchanged for a third of a second is drawn from a compositing layer. */
    public static boolean widgetStaticLayers = true;
    public static boolean sortContactsByName;
    public static boolean sortFilesByName;
    public static boolean shuffleMusic;
    public static boolean playOrderReversed;
    public static boolean hasCameraCache;
    public static boolean showNotificationsForAllAccounts = true;
    public static boolean debugVideoQualities = false;
    public static int repeatMode;
    public static boolean allowBigEmoji;
    public static boolean useSystemEmoji;
    public static boolean useSystemBoldFont;
    public static int fontSize = 16;
    public static boolean fontSizeIsDefault;
    public static int bubbleRadius = 17;

    /** NKgram: фактический радиус пузырей: в Fluent сообщения квадратные (4 dp). */
    public static int effectiveBubbleRadius() {
        return nkgram_fluent ? 4 : bubbleRadius;
    }
    // === NKgram: Material 3 ===
    public static boolean nkgram_material3;
    /** NKgram: третий дизайн — Fluent (Windows 11 / акрил). */
    public static boolean nkgram_fluent;
    /**
     * NKgram: контраст Material 3 — 0 Standard, 1 Medium, 2 High.
     * Влияет только на токены M3 (текст, обводки, тональные «этажи»), геометрия не меняется.
     */
    public static int nkgram_m3_contrast;
    /**
     * NKgram: брать акцент из системной палитры (Material You, Android 12+), а не из
     * списка готовых семян. Включено по умолчанию в пресете M3.
     */
    public static boolean nkgram_m3_dynamic = true;
    public static int nkgram_m3_palette;
    /**
     * NKgram: тон поверхностей M3 — 0 как в Material 3, 1 тёплый, 2 холодный, 3 монохром.
     * Меняет только цвет фонов, карточек, меню и обводок: акцент и геометрия остаются прежними.
     */
    public static int nkgram_m3_surface_tint;
    /**
     * NKgram: форма аватаров — 0 круг, 1 шестиугольник, 2 клевер, 3 многолистник,
     * 4 вспышка, 5 пятиугольник (см. {@code org.telegram.ui.Components.NkgramAvatarShape}).
     * Читается при отрисовке, поэтому применяется сразу после выбора.
     */
    public static int nkgram_avatar_shape;
    /** NKgram: плавное вращение контура аватара: картинка стоит, форма крутится. */
    public static boolean nkgram_avatar_shape_spin;
    /**
     * NKgram: форма кружков (видеосообщений) — та же шкала, что у аватаров.
     * Отдельная настройка: круглые видео не обязаны повторять форму аватара.
     */
    public static int nkgram_round_video_shape;
    /** NKgram: сколько раз уже проигрывали кружок — для первых пяти подсказок. */
    public static int nkgram_round_video_hint_views;
    public static final int NKGRAM_TINT_AUTO = 0;
    public static final int NKGRAM_TINT_WARM = 1;
    public static final int NKGRAM_TINT_COOL = 2;
    public static final int NKGRAM_TINT_MONO = 3;
    public static final String[] NKGRAM_M3_TINT_NAMES = {
            "Как в Material 3", "Тёплый", "Холодный", "Монохром"
    };
    // === NKgram: внешний вид ===
    public static boolean nkgram_profile_redesign;
    /** Новый вид списка чатов: карточки, квадратные аватары и жирные имена. */
    public static boolean nkgram_chats_redesign;
    /** Новая панель ввода: короткая пилюля и стеклянный кругляш микрофона/отправки. */
    public static boolean nkgram_chat_redesign;
    /**
     * NKgram: быстрый просмотр чата — долгое нажатие на диалог открывает мини-окно
     * с чатом, не помечая сообщения прочитанными.
     */
    public static boolean nkgram_quick_peek;
    // === NKgram: эффекты и движение ===
    /** Направленный motion blur списка чатов и карточки быстрого просмотра. */
    public static boolean nkgram_motion_blur = true;
    /** Сила растяжения по вектору движения, 0.2..2.0. */
    public static float nkgram_motion_blur_strength = 1f;
    /**
     * Множитель именно растяжения (не размытия): 0 — только размытие, 2.5 — заметно тянет.
     * Вынесен отдельно: «тянуть» и «мутить» — разные настройки на глаз.
     */
    public static float nkgram_motion_blur_stretch = 1.8f;
    /**
     * Сила цветового шлейфа: 0 — кадр остаётся чистым, 1.5 — края заметно «распадаются»
     * на красный и синий. Отдельная ручка: кому-то нужна максимальная скорость, кому-то —
     * нейтральная картинка.
     */
    public static float nkgram_motion_blur_chroma = 0.9f;
    /** Качество, подобранное автотестом: 0 — экономное (эффект всё равно работает), 1 — экономное, 2 — полное. */
    public static int nkgram_motion_blur_quality = 2;
    /** Последний измеренный FPS автотеста (0 — тест ещё не запускали). */
    public static int nkgram_motion_blur_last_fps;
    /** Жидкое стекло на контекстных меню, BottomSheet и AlertDialog. */
    public static boolean nkgram_global_glass = true;
    /**
     * NKgram, эксперимент: стекло во ВСЕХ всплывающих меню, а не только там, где оно
     * подключено вручную. Меню становятся полупрозрачными, под ними размывается фон,
     * скругление увеличивается (см. {@code NkgramGlassPopups}).
     * Требует Android 12+: ниже система не умеет размывать фон окна.
     */
    public static boolean nkgram_glass_all_popups;
    /**
     * NKgram: светлячки на фоне списка чатов. Рой собирается в сферу под музыку
     * (реальный FFT из плеера) и в силуэт стрелки NKgram, когда музыка стихла.
     */
    public static boolean nkgram_fireflies = true;
    /** Сколько светлячков рисовать: 300..50000 (на слабых устройствах меньше). */
    public static int nkgram_fireflies_count = 2400;
    /** Сила реакции роя на бит: 0.3..1.6. */
    public static float nkgram_fireflies_intensity = 1f;
    /** NKgram: полноэкранный музыкальный плеер — стекло, центр, плейлист снизу. */
    public static boolean nkgram_glass_player = true;
    /** NKgram: матовый фон под чатами (размытие слоя со светлячками). По умолчанию выкл — дорого. */
    public static boolean nkgram_frosted_chats = false;
    /** NKgram: тихое превью закреплённой музыки в профиле (как в Instagram). */
    public static boolean nkgram_profile_music_autoplay = true;
    /** NKgram Wrapped: показывать приглашение в списке чатов (10.12 — 01.01). */
    public static boolean nkgram_wrapped_enabled = true;
    /** NKgram Wrapped: год, за который итоги уже смотрели (-1 — не смотрели). */
    public static int nkgram_wrapped_seen_year = -1;
    /**
     * Насыщенность шрифта во всём приложении: 0 — штатная, 1 — плотная (все «жирные»
     * места становятся ExtraBold), 2 — жирная (плюс превью и время в списке чатов).
     */
    public static int nkgram_font_weight = 1;
    /** Пружинные анимации переключателей и кнопок. */
    public static boolean nkgram_spring_animations = true;
    // === NKgram: обои и типографика ===
    /** Параллакс обоев при прокрутке сообщений. */
    public static boolean nkgram_wallpaper_parallax;
    /** Насколько медленнее движутся обои: 0.1..0.8. */
    public static float nkgram_wallpaper_parallax_strength = 0.35f;
    /** Путь к загруженному пользователем .ttf (пусто — шрифт по умолчанию). */
    public static String nkgram_custom_font_path = "";
    /** Имя загруженного шрифта для настроек. */
    public static String nkgram_custom_font_name = "";
    /** Глобальный масштаб текста в процентах, 80..150. */
    public static int nkgram_text_scale = 100;
    // === NKgram: нижняя панель ===
    /** Порядок вкладок нижней панели: индексы 0..4 через запятую. */
    public static String nkgram_tabs_order = "0,1,2,3,4";
    /** Скрытые вкладки нижней панели: индексы 1 (Контакты) и 4 (Профиль). */
    public static String nkgram_tabs_hidden = "";
    /** Редактор голосовых: waveform и два ползунка перед отправкой. */
    public static boolean nkgram_voice_trim = true;
    // === NKgram: пресеты и геометрия ===
    /** Пресет оформления: 0 — Классика, 1 — Material 3, -1 — свой. */
    public static int nkgram_ui_preset;
    /** Радиус карточек списка чатов и квадратных аватаров, dp. */
    public static int nkgram_card_radius = 14;
    /** Радиус пилюли ввода и её стеклянного кругляша, dp. */
    public static int nkgram_pill_radius = 22;
    /** Базовая высота строки списка чатов, dp. */
    public static int nkgram_list_row_height = 70;
    /** Непрозрачность тонировки стекла, 0..255. */
    public static int nkgram_glass_alpha = 100;
    // === NKgram: чистый интерфейс ===
    public static boolean nkgram_clean_no_online_dot;
    public static boolean nkgram_clean_no_folder_counters;
    /** Скрывать текст последнего сообщения в списке чатов. */
    public static boolean nkgram_hide_chat_preview;
    public static boolean nkgram_clean_no_header_icons;
    public static boolean nkgram_clean_no_animations;
    /** Фон шапки профиля: 0 — как в приложении, 1 — цвет профиля, 2 — свой цвет. */
    public static int nkgram_profile_header_bg;
    /** Свой цвет фона шапки профиля (ARGB, 0 — не задан). */
    public static int nkgram_profile_header_bg_color;
    // === NKgram: приватность ===
    /**
     * NKgram: «режим призрака» — не отправлять онлайн/печатает/прочитано.
     * Настройка глобальная (одна на все аккаунты), поэтому ядро читает её из поля,
     * а не из аккаунтных prefs: у аккаунтов 1..N файлы настроек свои, и ключа там нет.
     */
    public static boolean nkgram_ghost_mode;
    public static boolean nkgram_hide_online;
    public static boolean nkgram_hide_typing;
    public static boolean nkgram_hide_read;
    public static boolean nkgram_hide_forward;
    public static boolean nkgram_clean_ui;
    /**
     * NKgram: хранить копии удалённых сообщений в отдельной SQLite-базе
     * ({@code nkgram_deleted.db}). Флаг — зеркало настройки {@code nkgram_save_deleted};
     * источник истины остаётся в prefs, чтобы переключатель в настройках применялся сразу.
     */
    public static boolean nkgram_save_deleted;
    public static int ivFontSize = 16;
    public static boolean proxyRotationEnabled;
    public static int proxyRotationTimeout;
    public static int messageSeenHintCount;
    public static int emojiInteractionsHintCount;
    public static int dayNightThemeSwitchHintCount;
    public static int callEncryptionHintDisplayedCount;
    public static boolean debugViewMetrics;
    public static boolean photoHighQualityDefault;
    public static boolean photoLiveDefault;

    public static TLRPC.TL_help_appUpdate pendingAppUpdate;
    public static int pendingAppUpdateBuildVersion;
    public static long lastUpdateCheckTime;

    public static boolean hasEmailLogin;

    @PerformanceClass
    private static int devicePerformanceClass;
    @PerformanceClass
    private static int overrideDevicePerformanceClass;

    public static boolean drawDialogIcons;
    public static boolean useThreeLinesLayout;
    public static boolean archiveHidden;

    private static int chatSwipeAction;

    public static int distanceSystemType;
    public static int mediaColumnsCount = 3;
    public static int storiesColumnsCount = 3;
    public static int fastScrollHintCount = 3;
    public static boolean dontAskManageStorage;
    public static boolean multipleReactionsPromoShowed;

    public static boolean isFloatingDebugActive;
    public static LiteMode liteMode;

    private static final int[] LOW_SOC = {
            -1775228513, // EXYNOS 850
            802464304,  // EXYNOS 7872
            802464333,  // EXYNOS 7880
            802464302,  // EXYNOS 7870
            2067362118, // MSM8953
            2067362060, // MSM8937
            2067362084, // MSM8940
            2067362241, // MSM8992
            2067362117, // MSM8952
            2067361998, // MSM8917
            -1853602818 // SDM439
    };

    static {
        loadConfig();
    }

    public static class ProxyInfo {
        public @NonNull ProxySettings settings;
        public long ping;
        public boolean checking;
        public boolean available;
        public long availableCheckTime;

        public ProxyInfo(@NonNull ProxySettings proxySettings) {
            settings = proxySettings;
        }

        private static ProxyInfo fromSerializedData(int version, InputSerializedData data) {
            ProxySettings.Builder builder = ProxySettings.builder()
                    .setAddress(data.readString(false))
                    .setPort(data.readInt32(false))
                    .setUser(data.readString(false))
                    .setPassword(data.readString(false));

            final String secret = data.readString(false);
            builder.setSecret(secret);

            final long ping, availableCheckTime;
            if (version >= PROXY_SCHEMA_V2) {
                ping = data.readInt64(false);
                availableCheckTime = data.readInt64(false);
            } else {
                ping = availableCheckTime = 0;
            }

            if (version >= PROXY_SCHEMA_V3) {
                builder.setType(ProxySettings.intToType(data.readInt32(false)));
            } else {
                builder.setType(TextUtils.isEmpty(secret) ? ProxySettings.Type.SOCKS5 : ProxySettings.Type.MTPROTO);
            }

            final ProxyInfo info = new ProxyInfo(builder.build());
            info.availableCheckTime = availableCheckTime;
            info.ping = ping;
            info.available = ping > 0;

            return info;
        }

        private void toSerializedData(OutputSerializedData data) {
            data.writeString(settings.getAddress());
            data.writeInt32(settings.getPort());
            data.writeString(settings.getUser());
            data.writeString(settings.getPassword());
            data.writeString(settings.getSecret());
            data.writeInt64(ping);
            data.writeInt64(availableCheckTime);
            data.writeInt32(ProxySettings.typeToInt(settings.getType()));
        }
    }

    public static ArrayList<ProxyInfo> proxyList = new ArrayList<>();
    private static boolean proxyListLoaded;
    public static ProxyInfo currentProxy;

    // === NKgram: пресеты оформления ===

    public static final int NKGRAM_PRESET_CLASSIC = 0;
    public static final int NKGRAM_PRESET_MATERIAL3 = 1;
    public static final int NKGRAM_PRESET_FLUENT = 2;

    public static String nkgramPresetName(int preset) {
        switch (preset) {
            case NKGRAM_PRESET_MATERIAL3:
                return "Material 3";
            case NKGRAM_PRESET_FLUENT:
                return "Fluent";
            case NKGRAM_PRESET_CLASSIC:
                return "Классика";
            default:
                return "Свой";
        }
    }

    /**
     * NKgram: пресетов два — «Классика» и «Material 3». Второй перекрашивает весь
     * интерфейс: цвета всех экранов идут через
     * {@link org.telegram.ui.ActionBar.NkgramM3Colors}, плюс включаются новый вид
     * профиля, карточки чатов, короткая панель ввода, радиусы и плотность списка.
     */
    public static void applyNkgramPreset(int preset) {
        if (preset == NKGRAM_PRESET_MATERIAL3) {
            nkgram_ui_preset = NKGRAM_PRESET_MATERIAL3;
            nkgram_material3 = true;
            nkgram_fluent = false;
            // Material You: «цвета телеграма под цвет системы» — главная особенность M3
            nkgram_m3_dynamic = true;
            nkgram_profile_redesign = true;
            nkgram_chats_redesign = true;
            nkgram_chat_redesign = true;
            nkgram_card_radius = 18;
            nkgram_pill_radius = 24;
            nkgram_list_row_height = 72;
            nkgram_glass_alpha = 255;
            // Material 3 — плоский дизайн: стекло панелей не включаем.
            MessagesController.getGlobalMainSettings().edit()
                    .putBoolean("nkgram_glass", false)
                    .putBoolean("nkgram_liquid_glass_everywhere", false)
                    .putFloat("nkgram_glass_intensity", 0.2f)
                    .apply();
        } else if (preset == NKGRAM_PRESET_FLUENT) {
            nkgram_ui_preset = NKGRAM_PRESET_FLUENT;
            nkgram_material3 = true;
            nkgram_fluent = true;
            nkgram_m3_dynamic = false;
            nkgram_profile_redesign = true;
            nkgram_chats_redesign = true;
            nkgram_chat_redesign = true;
            nkgram_card_radius = 4;
            nkgram_pill_radius = 4;
            nkgram_list_row_height = 68;
            nkgram_glass_alpha = 255;
            MessagesController.getGlobalMainSettings().edit()
                    .putBoolean("nkgram_glass", false)
                    .putBoolean("nkgram_liquid_glass_everywhere", false)
                    .putFloat("nkgram_glass_intensity", 0.2f)
                    .apply();
        } else {
            nkgram_ui_preset = NKGRAM_PRESET_CLASSIC;
            nkgram_material3 = false;
            nkgram_fluent = false;
            nkgram_m3_dynamic = false;
            nkgram_profile_redesign = true;
            nkgram_chats_redesign = false;
            nkgram_chat_redesign = true;
            nkgram_card_radius = 14;
            nkgram_pill_radius = 22;
            nkgram_list_row_height = 70;
            nkgram_glass_alpha = 100;
            setNkgramGlassEnabled(true);
            setNkgramGlassStrength(1f);
        }
        // акцент мог смениться — пересобираем токены M3
        org.telegram.ui.ActionBar.NkgramM3Colors.invalidate();
        saveNkgramStyle();
    }

    /** Стиль стал «своим»: пользователь поправил отдельную настройку после пресета. */
    public static void markNkgramStyleCustom() {
        if (nkgram_ui_preset != -1) {
            nkgram_ui_preset = -1;
            MessagesController.getGlobalMainSettings().edit().putInt("nkgram_ui_preset", -1).apply();
        }
    }

    public static void saveNkgramStyle() {
        MessagesController.getGlobalMainSettings().edit()
                .putInt("nkgram_ui_preset", nkgram_ui_preset)
                .putBoolean("nkgram_material3", nkgram_material3)
                .putBoolean("nkgram_fluent", nkgram_fluent)
                .putBoolean("nkgram_m3_dynamic", nkgram_m3_dynamic)
                .putInt("nkgram_m3_surface_tint", nkgram_m3_surface_tint)
                .putInt("nkgram_avatar_shape", nkgram_avatar_shape)
                .putBoolean("nkgram_avatar_shape_spin", nkgram_avatar_shape_spin)
                .putInt("nkgram_round_video_shape", nkgram_round_video_shape)
                .putBoolean("nkgram_profile_redesign", nkgram_profile_redesign)
                .putBoolean("nkgram_chats_redesign", nkgram_chats_redesign)
                .putBoolean("nkgram_chat_redesign", nkgram_chat_redesign)
                .putBoolean("nkgram_quick_peek", nkgram_quick_peek)
                .putBoolean("nkgram_clean_ui", nkgram_clean_ui)
                .putInt("nkgram_card_radius", nkgram_card_radius)
                .putInt("nkgram_pill_radius", nkgram_pill_radius)
                .putInt("nkgram_list_row_height", nkgram_list_row_height)
                .putInt("nkgram_glass_alpha", nkgram_glass_alpha)
                .putInt("nkgram_m3_contrast", nkgram_m3_contrast)
                .putBoolean("nkgram_clean_no_online_dot", nkgram_clean_no_online_dot)
                .putBoolean("nkgram_clean_no_folder_counters", nkgram_clean_no_folder_counters)
                .putBoolean("nkgram_hide_chat_preview", nkgram_hide_chat_preview)
                .putBoolean("nkgram_clean_no_header_icons", nkgram_clean_no_header_icons)
                .putBoolean("nkgram_clean_no_animations", nkgram_clean_no_animations)
                .putBoolean("nkgram_save_deleted", nkgram_save_deleted)
                .putBoolean("nkgram_ghost_mode", nkgram_ghost_mode)
                .putBoolean("nkgram_motion_blur", nkgram_motion_blur)
                .putFloat("nkgram_motion_blur_strength", nkgram_motion_blur_strength)
                .putFloat("nkgram_motion_blur_stretch", nkgram_motion_blur_stretch)
                .putFloat("nkgram_motion_blur_chroma", nkgram_motion_blur_chroma)
                .putInt("nkgram_motion_blur_quality", nkgram_motion_blur_quality)
                .putInt("nkgram_motion_blur_last_fps", nkgram_motion_blur_last_fps)
                .putBoolean("nkgram_global_glass", nkgram_global_glass)
                .putBoolean("nkgram_glass_all_popups", nkgram_glass_all_popups)
                .putBoolean("nkgram_fireflies", nkgram_fireflies)
                .putInt("nkgram_fireflies_count", nkgram_fireflies_count)
                .putFloat("nkgram_fireflies_intensity", nkgram_fireflies_intensity)
                .putBoolean("nkgram_glass_player", nkgram_glass_player)
                .putBoolean("nkgram_frosted_chats", nkgram_frosted_chats)
                .putBoolean("nkgram_profile_music_autoplay", nkgram_profile_music_autoplay)
                .putBoolean("nkgram_wrapped_enabled", nkgram_wrapped_enabled)
                .putInt("nkgram_wrapped_seen_year", nkgram_wrapped_seen_year)
                .putInt("nkgram_font_weight", nkgram_font_weight)
                .putBoolean("nkgram_spring_animations", nkgram_spring_animations)
                .putBoolean("nkgram_wallpaper_parallax", nkgram_wallpaper_parallax)
                .putFloat("nkgram_wallpaper_parallax_strength", nkgram_wallpaper_parallax_strength)
                .putString("nkgram_custom_font_path", nkgram_custom_font_path == null ? "" : nkgram_custom_font_path)
                .putString("nkgram_custom_font_name", nkgram_custom_font_name == null ? "" : nkgram_custom_font_name)
                .putInt("nkgram_text_scale", nkgram_text_scale)
                .putString("nkgram_tabs_order", nkgram_tabs_order == null ? "0,1,2,3,4" : nkgram_tabs_order)
                .putString("nkgram_tabs_hidden", nkgram_tabs_hidden == null ? "" : nkgram_tabs_hidden)
                .putBoolean("nkgram_voice_trim", nkgram_voice_trim)
                .apply();
    }

    public static int nkgramCardRadiusDp() {
        return Math.max(0, Math.min(28, nkgram_card_radius));
    }

    public static int nkgramPillRadiusDp() {
        return Math.max(8, Math.min(30, nkgram_pill_radius));
    }

    public static int nkgramGlassAlpha() {
        return Math.max(0, Math.min(255, nkgram_glass_alpha));
    }

    /* ============================ NKgram: эффекты и типографика ============================ */

    public static boolean nkgramMotionBlurEnabled() {
        // Настройка пользователя — главная: качество (в т.ч. 0 после автотеста) влияет только на цену эффекта.
        return nkgram_motion_blur && getDevicePerformanceClass() != PERFORMANCE_CLASS_LOW;
    }

    public static float nkgramMotionBlurStrength() {
        // Потолок 1.5: дальше длина размытия растёт быстрее, чем польза, и GPU начинает плавиться.
        return Math.max(0.2f, Math.min(1.5f, nkgram_motion_blur_strength));
    }

    /** Множитель растяжения: 0 — выключено, 2.5 — максимально заметно. */
    public static float nkgramMotionBlurStretch() {
        return Math.max(0f, Math.min(2.5f, nkgram_motion_blur_stretch));
    }

    /** Сила цветового (RGB) шлейфа: 0 — выключено, 1.5 — максимум. */
    public static float nkgramMotionBlurChroma() {
        return Math.max(0f, Math.min(1.5f, nkgram_motion_blur_chroma));
    }

    public static boolean nkgramSpringAnimationsEnabled() {
        return nkgram_spring_animations && !nkgram_clean_no_animations;
    }

    public static int nkgramTextScalePercent() {
        return Math.max(80, Math.min(150, nkgram_text_scale));
    }

    public static float nkgramTextScale() {
        return nkgramTextScalePercent() / 100f;
    }

    /** Порядок вкладок нижней панели: всегда ровно 5 индексов, без повторов. */
    public static int[] nkgramTabsOrderArray() {
        final int[] result = new int[5];
        final boolean[] used = new boolean[5];
        int count = 0;
        if (nkgram_tabs_order != null) {
            for (String part : nkgram_tabs_order.split(",")) {
                try {
                    final int index = Integer.parseInt(part.trim());
                    if (index >= 0 && index < 5 && !used[index] && count < result.length) {
                        result[count++] = index;
                        used[index] = true;
                    }
                } catch (Exception ignore) {
                }
            }
        }
        for (int i = 0; i < 5 && count < result.length; i++) {
            if (!used[i]) {
                result[count++] = i;
                used[i] = true;
            }
        }
        return result;
    }

    public static void setNkgramTabsOrder(int[] order) {
        if (order == null) {
            return;
        }
        final StringBuilder sb = new StringBuilder();
        for (int value : order) {
            if (value < 0 || value > 4) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(value);
        }
        nkgram_tabs_order = sb.length() == 0 ? "0,1,2,3,4" : sb.toString();
        saveNkgramStyle();
    }

    public static boolean nkgramTabHidden(int index) {
        if (index == 0) {
            return false; // чаты не скрываются: это стартовая вкладка
        }
        if (nkgram_tabs_hidden == null) {
            return false;
        }
        for (String part : nkgram_tabs_hidden.split(",")) {
            try {
                if (Integer.parseInt(part.trim()) == index) {
                    return true;
                }
            } catch (Exception ignore) {
            }
        }
        return false;
    }

    public static void setNkgramTabHidden(int index, boolean hidden) {
        if (index <= 0 || index > 4) {
            return;
        }
        final boolean[] hiddenTabs = new boolean[5];
        if (nkgram_tabs_hidden != null) {
            for (String part : nkgram_tabs_hidden.split(",")) {
                try {
                    final int value = Integer.parseInt(part.trim());
                    if (value > 0 && value < 5) {
                        hiddenTabs[value] = true;
                    }
                } catch (Exception ignore) {
                }
            }
        }
        hiddenTabs[index] = hidden;
        final StringBuilder sb = new StringBuilder();
        for (int i = 1; i < hiddenTabs.length; i++) {
            if (hiddenTabs[i]) {
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(i);
            }
        }
        nkgram_tabs_hidden = sb.toString();
        saveNkgramStyle();
    }

    /**
     * NKgram: сила размытия живёт в общем ключе эффектов (float), который читает
     * BlurredBackgroundDrawable и ползунок в NKgram → Эффекты. Пресет только
     * выставляет разумное значение, отдельной настройки у «Вида приложения» нет.
     */
    private static void setNkgramGlassStrength(float value) {
        MessagesController.getGlobalMainSettings().edit()
                .putFloat("nkgram_glass_intensity", Math.max(0.2f, Math.min(2f, value)))
                .apply();
    }

    /**
     * NKgram: размытие панелей — независимая настройка. Пресет M3 сам его не включает
     * (плоский дизайн), но и не запрещает: если пользователь включил его вручную, оно работает.
     */
    public static boolean nkgramGlassEnabled() {
        return MessagesController.getGlobalMainSettings().getBoolean("nkgram_glass", false);
    }

    /**
     * NKgram: включить/выключить размытие панелей одним вызовом.
     * Нужен студии оформления: пресеты стекла включают его целиком, вместе с силой.
     */
    public static void setNkgramGlass(boolean enabled) {
        setNkgramGlassEnabled(enabled);
        setNkgramGlassStrength(enabled ? 1f : 0.2f);
    }

    /** Включение/выключение размытия панелей одним ключом. */
    private static void setNkgramGlassEnabled(boolean enabled) {
        MessagesController.getGlobalMainSettings().edit()
                .putBoolean("nkgram_glass", enabled)
                .putBoolean("nkgram_liquid_glass_everywhere", false)
                .putBoolean(org.telegram.ui.Components.glass.NkgramBubbleGlass.KEY_ENABLED, enabled)
                .putFloat("nkgram_glass_intensity", enabled ? 1f : 0.2f)
                .apply();
    }

    // === NKgram: акцентная палитра Material 3 ===

    /** Акцентные семена: фиолетовый, синий, зелёный, янтарный, розовый, графит. */
    public static final int[] NKGRAM_M3_SEEDS = {
            0xFF6750A4, 0xFF0061A4, 0xFF006E3B, 0xFF8B5000, 0xFF984061, 0xFF44474E
    };

    public static final String[] NKGRAM_M3_SEED_NAMES = {
            "Фиолетовый", "Синий", "Зелёный", "Янтарный", "Розовый", "Графит"
    };

    /** Акцент текущей палитры Material 3: один цвет на весь «свой» интерфейс. */
    public static int nkgramAccentColor() {
        // Палитра может запроситься во время инициализации самого SharedConfig
        // (Theme.getColor -> M3-слой): тогда массив ещё не создан, берём фиолетовый
        final int[] seeds = NKGRAM_M3_SEEDS;
        if (seeds == null) {
            return 0xFF6750A4;
        }
        final int index = Math.max(0, Math.min(seeds.length - 1, nkgram_m3_palette));
        return seeds[index];
    }

    public static String nkgramPaletteName() {
        final String[] names = NKGRAM_M3_SEED_NAMES;
        if (names == null) {
            return "Фиолетовый";
        }
        final int index = Math.max(0, Math.min(names.length - 1, nkgram_m3_palette));
        return names[index];
    }

    /** Кэш HSV для пересчёта тона поверхностей: палитра читается из отрисовки. */
    private static final ThreadLocal<float[]> NKGRAM_TINT_HSV = new ThreadLocal<float[]>() {
        @Override
        protected float[] initialValue() {
            return new float[3];
        }
    };

    /**
     * NKgram: семя поверхностей с учётом выбранного тона.
     * <p>
     * Материал 3 строит фоны от нейтральной шкалы акцента. «Тёплый» и «холодный»
     * подмешивают в неё свой оттенок (янтарный / синий), «монохром» гасит насыщенность —
     * получается спокойный серый интерфейс. Акцент при этом не меняется.
     */
    public static int nkgramSurfaceTintSeed(int seed) {
        final int tint = nkgram_m3_surface_tint;
        if (tint == NKGRAM_TINT_AUTO || seed == 0) {
            return seed;
        }
        final float[] hsv = NKGRAM_TINT_HSV.get();
        Color.colorToHSV(seed, hsv);
        switch (tint) {
            case NKGRAM_TINT_WARM:
                hsv[0] = 34f;
                hsv[1] = Math.max(0.22f, Math.min(0.55f, hsv[1] * 0.65f + 0.14f));
                break;
            case NKGRAM_TINT_COOL:
                hsv[0] = 216f;
                hsv[1] = Math.max(0.18f, Math.min(0.55f, hsv[1] * 0.55f + 0.12f));
                break;
            case NKGRAM_TINT_MONO:
                hsv[1] = Math.min(0.10f, hsv[1] * 0.18f);
                break;
            default:
                break;
        }
        return Color.HSVToColor(hsv);
    }

    public static void saveConfig() {
        synchronized (sync) {
            try {
                SharedPreferences preferences = ApplicationLoader.applicationContext.getSharedPreferences("userconfing", Context.MODE_PRIVATE);
                SharedPreferences.Editor editor = preferences.edit();
                editor.putBoolean("saveIncomingPhotos", saveIncomingPhotos);
                editor.putString("passcodeHash1", passcodeHash);
                editor.putString("passcodeSalt", passcodeSalt.length > 0 ? Base64.encodeToString(passcodeSalt, Base64.DEFAULT) : "");
                editor.putBoolean("appLocked", appLocked);
                editor.putInt("passcodeType", passcodeType);
                editor.putLong("passcodeRetryInMs", passcodeRetryInMs);
                editor.putLong("lastUptimeMillis", lastUptimeMillis);
                editor.putInt("badPasscodeTries", badPasscodeTries);
                editor.putInt("autoLockIn", autoLockIn);
                editor.putInt("lastPauseTime", lastPauseTime);
                editor.putBoolean("useFingerprint", useFingerprintLock);
                editor.putBoolean("walletUseFingerprintLock", walletUseFingerprintLock);
                editor.putBoolean("allowScreenCapture", allowScreenCapture);
                editor.putString("pushString2", pushString);
                editor.putInt("pushType", pushType);
                editor.putBoolean("pushStatSent", pushStatSent);
                editor.putString("pushAuthKey", pushAuthKey != null ? Base64.encodeToString(pushAuthKey, Base64.DEFAULT) : "");
                editor.putInt("lastLocalId", lastLocalId);
                editor.putString("passportConfigJson", passportConfigJson);
                editor.putInt("passportConfigHash", passportConfigHash);
                editor.putBoolean("sortContactsByName", sortContactsByName);
                editor.putBoolean("sortFilesByName", sortFilesByName);
                editor.putInt("textSelectionHintShows", textSelectionHintShows);
                editor.putInt("scheduledOrNoSoundHintShows", scheduledOrNoSoundHintShows);
                editor.putLong("scheduledOrNoSoundHintSeenAt", scheduledOrNoSoundHintSeenAt);
                editor.putInt("scheduledHintShows", scheduledHintShows);
                editor.putLong("scheduledHintSeenAt", scheduledHintSeenAt);
                editor.putBoolean("forwardingOptionsHintShown", forwardingOptionsHintShown);
                editor.putBoolean("replyingOptionsHintShown", replyingOptionsHintShown);
                editor.putInt("lockRecordAudioVideoHint", lockRecordAudioVideoHint);
                editor.putString("storageCacheDir", !TextUtils.isEmpty(storageCacheDir) ? storageCacheDir : "");
                editor.putBoolean("proxyRotationEnabled", proxyRotationEnabled);
                editor.putInt("proxyRotationTimeout", proxyRotationTimeout);

                if (pendingAppUpdate != null) {
                    try {
                        SerializedData data = new SerializedData(pendingAppUpdate.getObjectSize());
                        pendingAppUpdate.serializeToStream(data);
                        String str = Base64.encodeToString(data.toByteArray(), Base64.DEFAULT);
                        editor.putString("appUpdate", str);
                        editor.putInt("appUpdateBuild", pendingAppUpdateBuildVersion);
                        data.cleanup();
                    } catch (Exception ignore) {

                    }
                } else {
                    editor.remove("appUpdate");
                }
                editor.putLong("appUpdateCheckTime", lastUpdateCheckTime);

                editor.apply();

                editor = ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Context.MODE_PRIVATE).edit();
                editor.putBoolean("hasEmailLogin", hasEmailLogin);
                editor.putBoolean("floatingDebugActive", isFloatingDebugActive);
                editor.putBoolean("record_via_sco", recordViaSco);
                editor.apply();
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
    }

    public static int getLastLocalId() {
        int value;
        synchronized (localIdSync) {
            value = lastLocalId--;
        }
        return value;
    }

    public static void loadConfig() {
        synchronized (sync) {
            if (configLoaded || ApplicationLoader.applicationContext == null) {
                return;
            }

            BackgroundActivityPrefs.prefs = ApplicationLoader.applicationContext.getSharedPreferences("background_activity", Context.MODE_PRIVATE);

            SharedPreferences preferences = ApplicationLoader.applicationContext.getSharedPreferences("userconfing", Context.MODE_PRIVATE);
            saveIncomingPhotos = preferences.getBoolean("saveIncomingPhotos", false);
            passcodeHash = preferences.getString("passcodeHash1", "");
            appLocked = preferences.getBoolean("appLocked", false);
            passcodeType = preferences.getInt("passcodeType", 0);
            passcodeRetryInMs = preferences.getLong("passcodeRetryInMs", 0);
            lastUptimeMillis = preferences.getLong("lastUptimeMillis", 0);
            badPasscodeTries = preferences.getInt("badPasscodeTries", 0);
            autoLockIn = preferences.getInt("autoLockIn", 60 * 60);
            lastPauseTime = preferences.getInt("lastPauseTime", 0);
            useFingerprintLock = preferences.getBoolean("useFingerprint", true);
            walletUseFingerprintLock = preferences.getBoolean("walletUseFingerprintLock", true);
            allowScreenCapture = preferences.getBoolean("allowScreenCapture", false);
            lastLocalId = preferences.getInt("lastLocalId", -210000);
            pushString = preferences.getString("pushString2", "");
            pushType = preferences.getInt("pushType", PushListenerController.PUSH_TYPE_FIREBASE);
            pushStatSent = preferences.getBoolean("pushStatSent", false);
            passportConfigJson = preferences.getString("passportConfigJson", "");
            passportConfigHash = preferences.getInt("passportConfigHash", 0);
            storageCacheDir = preferences.getString("storageCacheDir", null);
            proxyRotationEnabled = preferences.getBoolean("proxyRotationEnabled", false);
            proxyRotationTimeout = preferences.getInt("proxyRotationTimeout", ProxyRotationController.DEFAULT_TIMEOUT_INDEX);
            String authKeyString = preferences.getString("pushAuthKey", null);
            if (!TextUtils.isEmpty(authKeyString)) {
                pushAuthKey = Base64.decode(authKeyString, Base64.DEFAULT);
            }

            if (passcodeHash.length() > 0 && lastPauseTime == 0) {
                lastPauseTime = (int) (SystemClock.elapsedRealtime() / 1000 - 60 * 10);
            }

            String passcodeSaltString = preferences.getString("passcodeSalt", "");
            if (passcodeSaltString.length() > 0) {
                passcodeSalt = Base64.decode(passcodeSaltString, Base64.DEFAULT);
            } else {
                passcodeSalt = new byte[0];
            }
            lastUpdateCheckTime = preferences.getLong("appUpdateCheckTime", System.currentTimeMillis());
            try {
                String update = preferences.getString("appUpdate", null);
                if (update != null) {
                    pendingAppUpdateBuildVersion = preferences.getInt("appUpdateBuild", buildVersion());
                    byte[] arr = Base64.decode(update, Base64.DEFAULT);
                    if (arr != null) {
                        SerializedData data = new SerializedData(arr);
                        pendingAppUpdate = (TLRPC.TL_help_appUpdate) TLRPC.help_AppUpdate.TLdeserialize(data, data.readInt32(false), false);
                        data.cleanup();
                    }
                }
                if (pendingAppUpdate != null) {
                    long updateTime = 0;
                    int updateVersion = 0;
                    String updateVersionString = null;
                    try {
                        PackageInfo packageInfo = ApplicationLoader.applicationContext.getPackageManager().getPackageInfo(ApplicationLoader.applicationContext.getPackageName(), 0);
                        updateVersion = packageInfo.versionCode;
                        updateVersionString = packageInfo.versionName;
                    } catch (Exception e) {
                        FileLog.e(e);
                    }
                    if (updateVersion == 0) {
                        updateVersion = buildVersion();
                    }
                    if (updateVersionString == null) {
                        updateVersionString = BuildVars.BUILD_VERSION_STRING;
                    }
                    if (pendingAppUpdateBuildVersion != updateVersion || pendingAppUpdate.version == null || updateVersionString.compareTo(pendingAppUpdate.version) >= 0 || BuildVars.DEBUG_PRIVATE_VERSION) {
                        pendingAppUpdate = null;
                        AndroidUtilities.runOnUIThread(SharedConfig::saveConfig);
                    }
                }
            } catch (Exception e) {
                FileLog.e(e);
            }

            preferences = ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
            SaveToGallerySettingsHelper.load(preferences);
            mapPreviewType = preferences.getInt("mapPreviewType", 2);
            searchEngineType = preferences.getInt("searchEngineType", 0);
            raiseToListen = preferences.getBoolean("raise_to_listen", true);
            raiseToSpeak = preferences.getBoolean("raise_to_speak", false);
            nextMediaTap = preferences.getBoolean("next_media_on_tap", true);
            recordViaSco = preferences.getBoolean("record_via_sco", false);
            adaptableColorInBrowser = preferences.getBoolean("adaptableBrowser", false);
            onlyLocalInstantView = preferences.getBoolean("onlyLocalInstantView", BuildVars.DEBUG_PRIVATE_VERSION);
            directShare = preferences.getBoolean("direct_share", true);
            shuffleMusic = preferences.getBoolean("shuffleMusic", false);
            playOrderReversed = !shuffleMusic && preferences.getBoolean("playOrderReversed", false);
            inappCamera = preferences.getBoolean("inappCamera", true);
            hasCameraCache = preferences.contains("cameraCache");
            roundCamera16to9 = true;
            repeatMode = preferences.getInt("repeatMode", 0);
            fontSize = preferences.getInt("fons_size", AndroidUtilities.isTablet() && !AndroidUtilities.isFold() ? 18 : 16);
            fontSizeIsDefault = !preferences.contains("fons_size");
            bubbleRadius = preferences.getInt("bubbleRadius", 17);
            // === NKgram: Material 3 ===
            nkgram_material3 = MessagesController.getGlobalMainSettings().getBoolean("nkgram_material3", false);
            nkgram_fluent = MessagesController.getGlobalMainSettings().getBoolean("nkgram_fluent", false);
            nkgram_m3_dynamic = MessagesController.getGlobalMainSettings().getBoolean("nkgram_m3_dynamic", true);
            nkgram_m3_palette = MessagesController.getGlobalMainSettings().getInt("nkgram_m3_palette", 0);
            nkgram_avatar_shape = Math.max(0, Math.min(5,
                    MessagesController.getGlobalMainSettings().getInt("nkgram_avatar_shape", 0)));
            nkgram_avatar_shape_spin = MessagesController.getGlobalMainSettings().getBoolean("nkgram_avatar_shape_spin", false);
            nkgram_round_video_shape = Math.max(0, Math.min(5,
                    MessagesController.getGlobalMainSettings().getInt("nkgram_round_video_shape", 0)));
            nkgram_round_video_hint_views = Math.max(0,
                    MessagesController.getGlobalMainSettings().getInt("nkgram_round_video_hint_views", 0));
            nkgram_m3_surface_tint = Math.max(NKGRAM_TINT_AUTO, Math.min(NKGRAM_TINT_MONO,
                    MessagesController.getGlobalMainSettings().getInt("nkgram_m3_surface_tint", NKGRAM_TINT_AUTO)));
            nkgram_m3_contrast = MessagesController.getGlobalMainSettings().getInt("nkgram_m3_contrast", 0);
            nkgram_profile_redesign = MessagesController.getGlobalMainSettings().getBoolean("nkgram_profile_redesign", false);
            nkgram_chats_redesign = MessagesController.getGlobalMainSettings().getBoolean("nkgram_chats_redesign", false);
            nkgram_chat_redesign = MessagesController.getGlobalMainSettings().getBoolean("nkgram_chat_redesign", false);
            /*
             * NKgram: iOS-стиль стекла всегда включён — стеклянный профиль и короткая
             * панель ввода с отдельным кругляшом микрофона. Настройки могут выключить
             * их до перезапуска, но при загрузке возвращаем, чтобы «как в iOS» было всегда.
             */
            if (!nkgram_profile_redesign || !nkgram_chat_redesign) {
                nkgram_profile_redesign = true;
                nkgram_chat_redesign = true;
                MessagesController.getGlobalMainSettings().edit()
                        .putBoolean("nkgram_profile_redesign", true)
                        .putBoolean("nkgram_chat_redesign", true)
                        .apply();
            }
            nkgram_quick_peek = MessagesController.getGlobalMainSettings().getBoolean("nkgram_quick_peek", true);
            nkgram_profile_header_bg = MessagesController.getGlobalMainSettings().getInt("nkgram_profile_header_bg", 0);
            nkgram_profile_header_bg_color = MessagesController.getGlobalMainSettings().getInt("nkgram_profile_header_bg_color", 0);
            nkgram_ghost_mode = MessagesController.getGlobalMainSettings().getBoolean("nkgram_ghost_mode", false);
            nkgram_hide_online = MessagesController.getGlobalMainSettings().getBoolean("nkgram_hide_online", false);
            nkgram_hide_typing = MessagesController.getGlobalMainSettings().getBoolean("nkgram_hide_typing", false);
            nkgram_hide_read = MessagesController.getGlobalMainSettings().getBoolean("nkgram_hide_read", false);
            nkgram_hide_forward = MessagesController.getGlobalMainSettings().getBoolean("nkgram_hide_forward", false);
            nkgram_clean_ui = MessagesController.getGlobalMainSettings().getBoolean("nkgram_clean_ui", false);
            nkgram_ui_preset = MessagesController.getGlobalMainSettings().getInt("nkgram_ui_preset", NKGRAM_PRESET_CLASSIC);
            // пресетов осталось два: сохранённые «Стекло» и iOS (2, 3) больше не существуют
            if (nkgram_ui_preset < -1 || nkgram_ui_preset > NKGRAM_PRESET_FLUENT) {
                nkgram_ui_preset = -1;
            }
            if (nkgram_ui_preset == NKGRAM_PRESET_FLUENT) {
                nkgram_fluent = true;
            } else if (nkgram_ui_preset == NKGRAM_PRESET_MATERIAL3 || nkgram_ui_preset == NKGRAM_PRESET_CLASSIC) {
                nkgram_fluent = false;
            }
            if (nkgram_fluent) {
                nkgram_material3 = true;
            }
            nkgram_card_radius = MessagesController.getGlobalMainSettings().getInt("nkgram_card_radius", 14);
            nkgram_pill_radius = MessagesController.getGlobalMainSettings().getInt("nkgram_pill_radius", 22);
            if (nkgram_fluent) {
                // NKgram: Fluent — «квадратный» Windows 11: карточки и пилюли 4 dp.
                nkgram_card_radius = 4;
                nkgram_pill_radius = 4;
            }
            nkgram_list_row_height = MessagesController.getGlobalMainSettings().getInt("nkgram_list_row_height", 70);
            nkgram_glass_alpha = MessagesController.getGlobalMainSettings().getInt("nkgram_glass_alpha", 100);
            nkgram_clean_no_online_dot = MessagesController.getGlobalMainSettings().getBoolean("nkgram_clean_no_online_dot", false);
            nkgram_clean_no_folder_counters = MessagesController.getGlobalMainSettings().getBoolean("nkgram_clean_no_folder_counters", false);
            nkgram_hide_chat_preview = MessagesController.getGlobalMainSettings().getBoolean("nkgram_hide_chat_preview", false);
            nkgram_clean_no_header_icons = MessagesController.getGlobalMainSettings().getBoolean("nkgram_clean_no_header_icons", false);
            nkgram_clean_no_animations = MessagesController.getGlobalMainSettings().getBoolean("nkgram_clean_no_animations", false);
            nkgram_save_deleted = MessagesController.getGlobalMainSettings().getBoolean("nkgram_save_deleted", true);
            if (!MessagesController.getGlobalMainSettings().getBoolean("nkgram_save_deleted_migrated", false)) {
                nkgram_save_deleted = true;
                MessagesController.getGlobalMainSettings().edit().putBoolean("nkgram_save_deleted", true).putBoolean("nkgram_save_deleted_migrated", true).apply();
            }
            nkgram_motion_blur = MessagesController.getGlobalMainSettings().getBoolean("nkgram_motion_blur", true);
            nkgram_motion_blur_strength = Math.max(0.2f, Math.min(1.5f, MessagesController.getGlobalMainSettings().getFloat("nkgram_motion_blur_strength", 1f)));
            nkgram_motion_blur_stretch = Math.max(0f, Math.min(2.5f, MessagesController.getGlobalMainSettings().getFloat("nkgram_motion_blur_stretch", 1.8f)));
            nkgram_motion_blur_chroma = Math.max(0f, Math.min(1.5f, MessagesController.getGlobalMainSettings().getFloat("nkgram_motion_blur_chroma", 0.9f)));
            nkgram_motion_blur_quality = MessagesController.getGlobalMainSettings().getInt("nkgram_motion_blur_quality", 2);
            nkgram_motion_blur_last_fps = MessagesController.getGlobalMainSettings().getInt("nkgram_motion_blur_last_fps", 0);
            nkgram_global_glass = MessagesController.getGlobalMainSettings().getBoolean("nkgram_global_glass", true);
            nkgram_glass_all_popups = MessagesController.getGlobalMainSettings().getBoolean("nkgram_glass_all_popups", false);
            nkgram_fireflies = MessagesController.getGlobalMainSettings().getBoolean("nkgram_fireflies", true);
            nkgram_fireflies_count = Math.max(220, Math.min(50000, MessagesController.getGlobalMainSettings().getInt("nkgram_fireflies_count", 2400)));
            nkgram_fireflies_intensity = Math.max(0.3f, Math.min(1.6f, MessagesController.getGlobalMainSettings().getFloat("nkgram_fireflies_intensity", 1f)));
            nkgram_glass_player = MessagesController.getGlobalMainSettings().getBoolean("nkgram_glass_player", true);
            nkgram_frosted_chats = MessagesController.getGlobalMainSettings().getBoolean("nkgram_frosted_chats", false);
            nkgram_profile_music_autoplay = MessagesController.getGlobalMainSettings().getBoolean("nkgram_profile_music_autoplay", true);
            nkgram_wrapped_enabled = MessagesController.getGlobalMainSettings().getBoolean("nkgram_wrapped_enabled", true);
            nkgram_wrapped_seen_year = MessagesController.getGlobalMainSettings().getInt("nkgram_wrapped_seen_year", -1);
            nkgram_font_weight = Math.max(0, Math.min(2, MessagesController.getGlobalMainSettings().getInt("nkgram_font_weight", 1)));
            nkgram_spring_animations = MessagesController.getGlobalMainSettings().getBoolean("nkgram_spring_animations", true);
            nkgram_wallpaper_parallax = MessagesController.getGlobalMainSettings().getBoolean("nkgram_wallpaper_parallax", false);
            nkgram_wallpaper_parallax_strength = MessagesController.getGlobalMainSettings().getFloat("nkgram_wallpaper_parallax_strength", 0.35f);
            nkgram_custom_font_path = MessagesController.getGlobalMainSettings().getString("nkgram_custom_font_path", "");
            nkgram_custom_font_name = MessagesController.getGlobalMainSettings().getString("nkgram_custom_font_name", "");
            nkgram_text_scale = MessagesController.getGlobalMainSettings().getInt("nkgram_text_scale", 100);
            nkgram_tabs_order = MessagesController.getGlobalMainSettings().getString("nkgram_tabs_order", "0,1,2,3,4");
            nkgram_tabs_hidden = MessagesController.getGlobalMainSettings().getString("nkgram_tabs_hidden", "");
            nkgram_voice_trim = MessagesController.getGlobalMainSettings().getBoolean("nkgram_voice_trim", true);
            // === /NKgram ===
            ivFontSize = preferences.getInt("iv_font_size", fontSize);
            allowBigEmoji = preferences.getBoolean("allowBigEmoji", true);
            useSystemEmoji = preferences.getBoolean("useSystemEmoji", false);
            useSystemBoldFont = preferences.getBoolean("useSystemBoldFont", false);
            forceForumTabs = preferences.getBoolean("forceForumTabs", false);
            fastWallpaperDisabled = preferences.getBoolean("fastWallpaperDisabled", false);
            frameMetricsEnabled = preferences.getBoolean("frameMetricsEnabled", false);
            if (useSystemBoldFont) {
                AndroidUtilities.mediumTypeface = null;
            }
            streamMedia = preferences.getBoolean("streamMedia", true);
            saveStreamMedia = preferences.getBoolean("saveStreamMedia", true);
            pauseMusicOnRecord = preferences.getBoolean("pauseMusicOnRecord", true);
            pauseMusicOnMedia = preferences.getBoolean("pauseMusicOnMedia", false);
            // compact mode is still in development: private beta only
            compactMode = preferences.getBoolean("compactMode", false);
            forceDisableTabletMode = preferences.getBoolean("forceDisableTabletMode", false);
            streamAllVideo = preferences.getBoolean("streamAllVideo", BuildVars.DEBUG_VERSION);
            streamMkv = preferences.getBoolean("streamMkv", false);
            suggestStickers = preferences.getInt("suggestStickers", 0);
            suggestAnimatedEmoji = preferences.getBoolean("suggestAnimatedEmoji", true);
            overrideDevicePerformanceClass = preferences.getInt("overrideDevicePerformanceClass", -1);
            devicePerformanceClass = preferences.getInt("devicePerformanceClass", -1);
            sortContactsByName = preferences.getBoolean("sortContactsByName", false);
            sortFilesByName = preferences.getBoolean("sortFilesByName", false);
            noSoundHintShowed = preferences.getBoolean("noSoundHintShowed", false);
            directShareHash = preferences.getString("directShareHash2", null);
            useThreeLinesLayout = preferences.getBoolean("useThreeLinesLayout", false);
            archiveHidden = preferences.getBoolean("archiveHidden", false);
            distanceSystemType = preferences.getInt("distanceSystemType", 0);
            keepMedia = preferences.getInt("keep_media", CacheByChatsController.KEEP_MEDIA_ONE_MONTH);
            debugWebView = preferences.getBoolean("debugWebView", false);
            widgetStaticLayers = preferences.getBoolean("widgetStaticLayers", true);
            lastKeepMediaCheckTime = preferences.getInt("lastKeepMediaCheckTime", 0);
            lastLogsCheckTime = preferences.getInt("lastLogsCheckTime", 0);
            searchMessagesAsListUsed = preferences.getBoolean("searchMessagesAsListUsed", false);
            stickersReorderingHintUsed = preferences.getBoolean("stickersReorderingHintUsed", false);
            storyReactionsLongPressHint = preferences.getBoolean("storyReactionsLongPressHint", false);
            storiesIntroShown = preferences.getBoolean("storiesIntroShown", false);
            textSelectionHintShows = preferences.getInt("textSelectionHintShows", 0);
            scheduledOrNoSoundHintShows = preferences.getInt("scheduledOrNoSoundHintShows", 0);
            scheduledOrNoSoundHintSeenAt = preferences.getLong("scheduledOrNoSoundHintSeenAt", 0);
            scheduledHintShows = preferences.getInt("scheduledHintShows", 0);
            scheduledHintSeenAt = preferences.getLong("scheduledHintSeenAt", 0);
            forwardingOptionsHintShown = preferences.getBoolean("forwardingOptionsHintShown", false);
            replyingOptionsHintShown = preferences.getBoolean("replyingOptionsHintShown", false);
            lockRecordAudioVideoHint = preferences.getInt("lockRecordAudioVideoHint", 0);
            disableVoiceAudioEffects = preferences.getBoolean("disableVoiceAudioEffects", false);
            noiseSupression = preferences.getBoolean("noiseSupression", false);
            chatSwipeAction = preferences.getInt("ChatSwipeAction", -1);
            messageSeenHintCount = preferences.getInt("messageSeenCount", 3);
            emojiInteractionsHintCount = preferences.getInt("emojiInteractionsHintCount", 3);
            dayNightThemeSwitchHintCount = preferences.getInt("dayNightThemeSwitchHintCount", 3);
            stealthModeSendMessageConfirm = preferences.getInt("stealthModeSendMessageConfirm", 2);
            mediaColumnsCount = preferences.getInt("mediaColumnsCount", 3);
            storiesColumnsCount = preferences.getInt("storiesColumnsCount", 3);
            fastScrollHintCount = preferences.getInt("fastScrollHintCount", 3);
            dontAskManageStorage = preferences.getBoolean("dontAskManageStorage", false);
            hasEmailLogin = preferences.getBoolean("hasEmailLogin", false);
            isFloatingDebugActive = preferences.getBoolean("floatingDebugActive", false);
            updateStickersOrderOnSend = preferences.getBoolean("updateStickersOrderOnSend", true);
            dayNightWallpaperSwitchHint = preferences.getInt("dayNightWallpaperSwitchHint", 0);
            bigCameraForRound = preferences.getBoolean("bigCameraForRound", false);
            useNewBlur = preferences.getBoolean("useNewBlur", true);
            useCamera2Force = !preferences.contains("useCamera2Force_2") ? null : preferences.getBoolean("useCamera2Force_2", false);
            useSurfaceInStories = preferences.getBoolean("useSurfaceInStories", Build.VERSION.SDK_INT >= 30);
            payByInvoice = preferences.getBoolean("payByInvoice", false);
            photoViewerBlur = preferences.getBoolean("photoViewerBlur", true);
            multipleReactionsPromoShowed = preferences.getBoolean("multipleReactionsPromoShowed", false);
            callEncryptionHintDisplayedCount = preferences.getInt("callEncryptionHintDisplayedCount", 0);
            debugVideoQualities = preferences.getBoolean("debugVideoQualities", false);
            debugViewMetrics = preferences.getBoolean("debugViewMetrics", false);
            photoHighQualityDefault = preferences.getBoolean("photoHighQualityDefault", false);
            photoLiveDefault = preferences.getBoolean("photoLiveDefault", false);

            loadDebugConfig(preferences);

            preferences = ApplicationLoader.applicationContext.getSharedPreferences("Notifications", Activity.MODE_PRIVATE);
            showNotificationsForAllAccounts = preferences.getBoolean("AllAccounts", true);

            configLoaded = true;
        }
    }

    public static int buildVersion() {
        try {
            return ApplicationLoader.applicationContext.getPackageManager().getPackageInfo(ApplicationLoader.applicationContext.getPackageName(), 0).versionCode;
        } catch (Exception e) {
            FileLog.e(e);
            return 0;
        }
    }

    public static void updateTabletConfig() {
        if (fontSizeIsDefault) {
            SharedPreferences preferences = ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
            fontSize = preferences.getInt("fons_size", AndroidUtilities.isTablet() && !AndroidUtilities.isFold() ? 18 : 16);
            ivFontSize = preferences.getInt("iv_font_size", fontSize);
        }
    }

    public static void increaseBadPasscodeTries() {
        badPasscodeTries++;
        if (badPasscodeTries >= 3) {
            switch (badPasscodeTries) {
                case 3:
                    passcodeRetryInMs = 5000;
                    break;
                case 4:
                    passcodeRetryInMs = 10000;
                    break;
                case 5:
                    passcodeRetryInMs = 15000;
                    break;
                case 6:
                    passcodeRetryInMs = 20000;
                    break;
                case 7:
                    passcodeRetryInMs = 25000;
                    break;
                default:
                    passcodeRetryInMs = 30000;
                    break;
            }
            lastUptimeMillis = SystemClock.elapsedRealtime();
        }
        saveConfig();
    }

    public static boolean isAutoplayVideo() {
        return LiteMode.isEnabled(LiteMode.FLAG_AUTOPLAY_VIDEOS);
    }

    public static boolean isAutoplayGifs() {
        return LiteMode.isEnabled(LiteMode.FLAG_AUTOPLAY_GIFS);
    }

    public static boolean isPassportConfigLoaded() {
        return passportConfigMap != null;
    }

    public static void setPassportConfig(String json, int hash) {
        passportConfigMap = null;
        passportConfigJson = json;
        passportConfigHash = hash;
        saveConfig();
        getCountryLangs();
    }

    public static HashMap<String, String> getCountryLangs() {
        if (passportConfigMap == null) {
            passportConfigMap = new HashMap<>();
            try {
                JSONObject object = new JSONObject(passportConfigJson);
                Iterator<String> iter = object.keys();
                while (iter.hasNext()) {
                    String key = iter.next();
                    passportConfigMap.put(key.toUpperCase(), object.getString(key).toUpperCase());
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
        }
        return passportConfigMap;
    }

    public static boolean isAppUpdateAvailable() {
        if (pendingAppUpdate == null || pendingAppUpdate.document == null || !ApplicationLoader.isStandaloneBuild()) {
            return false;
        }
        int currentVersion;
        try {
            PackageInfo pInfo = ApplicationLoader.applicationContext.getPackageManager().getPackageInfo(ApplicationLoader.applicationContext.getPackageName(), 0);
            currentVersion = pInfo.versionCode;
        } catch (Exception e) {
            FileLog.e(e);
            currentVersion = buildVersion();
        }
        return pendingAppUpdateBuildVersion == currentVersion;
    }

    public static boolean setNewAppVersionAvailable(TLRPC.TL_help_appUpdate update) {
        String updateVersionString = null;
        int versionCode = 0;
        try {
            PackageInfo packageInfo = ApplicationLoader.applicationContext.getPackageManager().getPackageInfo(ApplicationLoader.applicationContext.getPackageName(), 0);
            versionCode = packageInfo.versionCode;
            updateVersionString = packageInfo.versionName;
        } catch (Exception e) {
            FileLog.e(e);
        }
        if (versionCode == 0) {
            versionCode = buildVersion();
        }
        if (updateVersionString == null) {
            updateVersionString = BuildVars.BUILD_VERSION_STRING;
        }
        if (update.version == null || versionBiggerOrEqual(updateVersionString, update.version)) {
            return false;
        }
        pendingAppUpdate = update;
        pendingAppUpdateBuildVersion = versionCode;
        saveConfig();
        return true;
    }

    // returns a >= b
    public static boolean versionBiggerOrEqual(String a, String b) {
        String[] partsA = a.split("\\.");
        String[] partsB = b.split("\\.");
        for (int i = 0; i < Math.min(partsA.length, partsB.length); ++i) {
            int numA = Integer.parseInt(partsA[i]);
            int numB = Integer.parseInt(partsB[i]);
            if (numA < numB) {
                return false;
            } else if (numA > numB) {
                return true;
            }
        }
        return true;
    }

    public static boolean checkPasscode(String passcode) {
        if (passcodeSalt.length == 0) {
            boolean result = Utilities.MD5(passcode).equals(passcodeHash);
            if (result) {
                try {
                    passcodeSalt = new byte[16];
                    Utilities.random.nextBytes(passcodeSalt);
                    byte[] passcodeBytes = passcode.getBytes("UTF-8");
                    byte[] bytes = new byte[32 + passcodeBytes.length];
                    System.arraycopy(passcodeSalt, 0, bytes, 0, 16);
                    System.arraycopy(passcodeBytes, 0, bytes, 16, passcodeBytes.length);
                    System.arraycopy(passcodeSalt, 0, bytes, passcodeBytes.length + 16, 16);
                    passcodeHash = Utilities.bytesToHex(Utilities.computeSHA256(bytes, 0, bytes.length));
                    saveConfig();
                } catch (Exception e) {
                    FileLog.e(e);
                }
            }
            return result;
        } else {
            try {
                byte[] passcodeBytes = passcode.getBytes("UTF-8");
                byte[] bytes = new byte[32 + passcodeBytes.length];
                System.arraycopy(passcodeSalt, 0, bytes, 0, 16);
                System.arraycopy(passcodeBytes, 0, bytes, 16, passcodeBytes.length);
                System.arraycopy(passcodeSalt, 0, bytes, passcodeBytes.length + 16, 16);
                String hash = Utilities.bytesToHex(Utilities.computeSHA256(bytes, 0, bytes.length));
                return passcodeHash.equals(hash);
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
        return false;
    }

    public static void clearConfig() {
        saveIncomingPhotos = false;
        appLocked = false;
        passcodeType = PASSCODE_TYPE_PIN;
        passcodeRetryInMs = 0;
        lastUptimeMillis = 0;
        badPasscodeTries = 0;
        passcodeHash = "";
        passcodeSalt = new byte[0];
        autoLockIn = 60 * 60;
        lastPauseTime = 0;
        useFingerprintLock = true;
        walletUseFingerprintLock = true;
        isWaitingForPasscodeEnter = false;
        allowScreenCapture = false;
        textSelectionHintShows = 0;
        scheduledOrNoSoundHintShows = 0;
        scheduledOrNoSoundHintSeenAt = 0;
        scheduledHintShows = 0;
        scheduledHintSeenAt = 0;
        lockRecordAudioVideoHint = 0;
        forwardingOptionsHintShown = false;
        replyingOptionsHintShown = false;
        messageSeenHintCount = 3;
        emojiInteractionsHintCount = 3;
        dayNightThemeSwitchHintCount = 3;
        stealthModeSendMessageConfirm = 2;
        dayNightWallpaperSwitchHint = 0;
        saveConfig();
    }

    public static void setMultipleReactionsPromoShowed(boolean val) {
        multipleReactionsPromoShowed = val;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("multipleReactionsPromoShowed", multipleReactionsPromoShowed);
        editor.apply();
    }

    public static void setSuggestStickers(int type) {
        suggestStickers = type;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putInt("suggestStickers", suggestStickers);
        editor.apply();
    }

    public static void setSearchMessagesAsListUsed(boolean value) {
        searchMessagesAsListUsed = value;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("searchMessagesAsListUsed", searchMessagesAsListUsed);
        editor.apply();
    }

    public static void setStickersReorderingHintUsed(boolean value) {
        stickersReorderingHintUsed = value;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("stickersReorderingHintUsed", stickersReorderingHintUsed);
        editor.apply();
    }

    public static void setStoriesReactionsLongPressHintUsed(boolean value) {
        storyReactionsLongPressHint = value;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("storyReactionsLongPressHint", storyReactionsLongPressHint);
        editor.apply();
    }

    public static void setStoriesIntroShown(boolean isShown) {
        storiesIntroShown = isShown;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("storiesIntroShown", storiesIntroShown);
        editor.apply();
    }

    public static void increaseTextSelectionHintShowed() {
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putInt("textSelectionHintShows", ++textSelectionHintShows);
        editor.apply();
    }

    public static void increaseDayNightWallpaperSiwtchHint() {
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putInt("dayNightWallpaperSwitchHint", ++dayNightWallpaperSwitchHint);
        editor.apply();
    }

    public static void removeTextSelectionHint() {
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putInt("textSelectionHintShows", 3);
        editor.apply();
    }

    public static void increaseScheduledOrNoSoundHintShowed() {
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        scheduledOrNoSoundHintSeenAt = System.currentTimeMillis();
        editor.putInt("scheduledOrNoSoundHintShows", ++scheduledOrNoSoundHintShows);
        editor.putLong("scheduledOrNoSoundHintSeenAt", scheduledOrNoSoundHintSeenAt);
        editor.apply();
    }

    public static void increaseScheduledHintShowed() {
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        scheduledHintSeenAt = System.currentTimeMillis();
        editor.putInt("scheduledHintShows", ++scheduledHintShows);
        editor.putLong("scheduledHintSeenAt", scheduledHintSeenAt);
        editor.apply();
    }

    public static void forwardingOptionsHintHintShowed() {
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        forwardingOptionsHintShown = true;
        editor.putBoolean("forwardingOptionsHintShown", forwardingOptionsHintShown);
        editor.apply();
    }

    public static void replyingOptionsHintHintShowed() {
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        replyingOptionsHintShown = true;
        editor.putBoolean("replyingOptionsHintShown", replyingOptionsHintShown);
        editor.apply();
    }

    public static void removeScheduledOrNoSoundHint() {
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putInt("scheduledOrNoSoundHintShows", 3);
        editor.apply();
    }

    public static void removeScheduledHint() {
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putInt("scheduledHintShows", 3);
        editor.apply();
    }

    public static void increaseLockRecordAudioVideoHintShowed() {
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putInt("lockRecordAudioVideoHint", ++lockRecordAudioVideoHint);
        editor.apply();
    }

    public static void removeLockRecordAudioVideoHint() {
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putInt("lockRecordAudioVideoHint", 3);
        editor.apply();
    }

    public static void setKeepMedia(int value) {
        keepMedia = value;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putInt("keep_media", keepMedia);
        editor.apply();
    }

    public static void toggleUpdateStickersOrderOnSend() {
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("updateStickersOrderOnSend", updateStickersOrderOnSend = !updateStickersOrderOnSend);
        editor.apply();
    }

    public static void checkLogsToDelete() {
        if (!BuildVars.LOGS_ENABLED) {
            return;
        }
        int time = (int) (System.currentTimeMillis() / 1000);
        if (Math.abs(time - lastLogsCheckTime) < 60 * 60) {
            return;
        }
        lastLogsCheckTime = time;
        Utilities.cacheClearQueue.postRunnable(() -> {
            long currentTime = time - 60 * 60 * 24 * 10;
            try {
                File dir = AndroidUtilities.getLogsDir();
                if (dir == null) {
                    return;
                }
                Utilities.clearDir(dir.getAbsolutePath(), 0, currentTime, false);
            } catch (Throwable e) {
                FileLog.e(e);
            }
            SharedPreferences preferences = MessagesController.getGlobalMainSettings();
            SharedPreferences.Editor editor = preferences.edit();
            editor.putInt("lastLogsCheckTime", lastLogsCheckTime);
            editor.apply();
        });
    }

    public static void toggleDisableVoiceAudioEffects() {
        disableVoiceAudioEffects = !disableVoiceAudioEffects;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("disableVoiceAudioEffects", disableVoiceAudioEffects);
        editor.apply();
    }

    public static void toggleNoiseSupression() {
        noiseSupression = !noiseSupression;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("noiseSupression", noiseSupression);
        editor.apply();
    }

    public static void toggleWidgetStaticLayers() {
        widgetStaticLayers = !widgetStaticLayers;
        MessagesController.getGlobalMainSettings().edit().putBoolean("widgetStaticLayers", widgetStaticLayers).apply();
    }

    public static void toggleDebugWebView() {
        debugWebView = !debugWebView;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            WebView.setWebContentsDebuggingEnabled(debugWebView);
        }
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("debugWebView", debugWebView);
        editor.apply();
    }

    public static void incrementCallEncryptionHintDisplayed(int count) {
        callEncryptionHintDisplayedCount += count;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putInt("callEncryptionHintDisplayedCount", callEncryptionHintDisplayedCount);
        editor.apply();
    }

    public static void toggleLoopStickers() {
        LiteMode.toggleFlag(LiteMode.FLAG_ANIMATED_STICKERS_CHAT);
    }

    public static void toggleBigEmoji() {
        allowBigEmoji = !allowBigEmoji;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("allowBigEmoji", allowBigEmoji);
        editor.apply();
    }

    public static void toggleUseSystemBoldFont() {
        useSystemBoldFont = !useSystemBoldFont;
        AndroidUtilities.mediumTypeface = null;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("useSystemBoldFont", useSystemBoldFont);
        editor.apply();
    }

    public static void toggleForceForumTabs() {
        forceForumTabs = !forceForumTabs;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("forceForumTabs", forceForumTabs);
        editor.apply();
    }

    public static void toggleFastWallpaperDisabled() {
        fastWallpaperDisabled = !fastWallpaperDisabled;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("fastWallpaperDisabled", fastWallpaperDisabled);
        editor.apply();
    }

    public static void toggleFrameMetricsEnabled() {
        frameMetricsEnabled = !frameMetricsEnabled;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("frameMetricsEnabled", frameMetricsEnabled);
        editor.apply();
    }

    public static void toggleSuggestAnimatedEmoji() {
        suggestAnimatedEmoji = !suggestAnimatedEmoji;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("suggestAnimatedEmoji", suggestAnimatedEmoji);
        editor.apply();
    }

    public static void setPlaybackOrderType(int type) {
        if (type == 2) {
            shuffleMusic = true;
            playOrderReversed = false;
        } else if (type == 1) {
            playOrderReversed = true;
            shuffleMusic = false;
        } else {
            playOrderReversed = false;
            shuffleMusic = false;
        }
        MediaController.getInstance().checkIsNextMediaFileDownloaded();
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("shuffleMusic", shuffleMusic);
        editor.putBoolean("playOrderReversed", playOrderReversed);
        editor.apply();
    }

    public static void setRepeatMode(int mode) {
        repeatMode = mode;
        if (repeatMode < 0 || repeatMode > 2) {
            repeatMode = 0;
        }
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putInt("repeatMode", repeatMode);
        editor.apply();
    }

    public static void overrideDevicePerformanceClass(int performanceClass) {
        MessagesController.getGlobalMainSettings().edit().putInt("overrideDevicePerformanceClass", overrideDevicePerformanceClass = performanceClass).remove("lite_mode").apply();
        if (liteMode != null) {
            liteMode.loadPreference();
        }
    }

    public static void toggleAutoplayGifs() {
        LiteMode.toggleFlag(LiteMode.FLAG_AUTOPLAY_GIFS);
    }

    public static void setUseThreeLinesLayout(boolean value) {
        useThreeLinesLayout = value;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("useThreeLinesLayout", useThreeLinesLayout);
        editor.apply();
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.dialogsNeedReload, true);
    }

    public static void toggleArchiveHidden() {
        archiveHidden = !archiveHidden;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("archiveHidden", archiveHidden);
        editor.apply();
    }

    public static void toggleAutoplayVideo() {
        LiteMode.toggleFlag(LiteMode.FLAG_AUTOPLAY_VIDEOS);
    }

    public static boolean isSecretMapPreviewSet() {
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        return preferences.contains("mapPreviewType");
    }

    public static void setSecretMapPreviewType(int value) {
        mapPreviewType = value;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putInt("mapPreviewType", mapPreviewType);
        editor.apply();
    }

    public static void setSearchEngineType(int value) {
        searchEngineType = value;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putInt("searchEngineType", searchEngineType);
        editor.apply();
    }

    public static void setNoSoundHintShowed(boolean value) {
        if (noSoundHintShowed == value) {
            return;
        }
        noSoundHintShowed = value;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("noSoundHintShowed", noSoundHintShowed);
        editor.apply();
    }

    public static void toggleRaiseToSpeak() {
        raiseToSpeak = !raiseToSpeak;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("raise_to_speak", raiseToSpeak);
        editor.apply();
    }

    public static void toggleRaiseToListen() {
        raiseToListen = !raiseToListen;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("raise_to_listen", raiseToListen);
        editor.apply();
    }

    public static void toggleNextMediaTap() {
        nextMediaTap = !nextMediaTap;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("next_media_on_tap", nextMediaTap);
        editor.apply();
    }

    public static boolean enabledRaiseTo(boolean speak) {
        return raiseToListen && (!speak || raiseToSpeak);
    }

    public static void toggleBrowserAdaptableColors() {
        adaptableColorInBrowser = !adaptableColorInBrowser;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("adaptableBrowser", adaptableColorInBrowser);
        editor.apply();
    }

    public static void toggleDebugVideoQualities() {
        debugVideoQualities = !debugVideoQualities;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("debugVideoQualities", debugVideoQualities);
        editor.apply();
    }

    public static void toggleLocalInstantView() {
        onlyLocalInstantView = !onlyLocalInstantView;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("onlyLocalInstantView", onlyLocalInstantView);
        editor.apply();
    }

    public static void toggleDirectShare() {
        directShare = !directShare;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("direct_share", directShare);
        editor.apply();
        ShortcutManagerCompat.removeAllDynamicShortcuts(ApplicationLoader.applicationContext);
        MediaDataController.getInstance(UserConfig.selectedAccount).buildShortcuts();
    }

    public static void toggleStreamMedia() {
        streamMedia = !streamMedia;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("streamMedia", streamMedia);
        editor.apply();
    }

    public static void toggleSortContactsByName() {
        sortContactsByName = !sortContactsByName;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("sortContactsByName", sortContactsByName);
        editor.apply();
    }

    public static void toggleSortFilesByName() {
        sortFilesByName = !sortFilesByName;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("sortFilesByName", sortFilesByName);
        editor.apply();
    }

    public static void toggleStreamAllVideo() {
        streamAllVideo = !streamAllVideo;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("streamAllVideo", streamAllVideo);
        editor.apply();
    }

    public static void toggleStreamMkv() {
        streamMkv = !streamMkv;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("streamMkv", streamMkv);
        editor.apply();
    }

    public static void toggleSaveStreamMedia() {
        saveStreamMedia = !saveStreamMedia;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("saveStreamMedia", saveStreamMedia);
        editor.apply();
    }

    public static void togglePauseMusicOnRecord() {
        pauseMusicOnRecord = !pauseMusicOnRecord;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("pauseMusicOnRecord", pauseMusicOnRecord);
        editor.apply();
    }

    public static void togglePauseMusicOnMedia() {
        pauseMusicOnMedia = !pauseMusicOnMedia;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("pauseMusicOnMedia", pauseMusicOnMedia);
        editor.apply();
    }

    /** Compact mode of a dialog: the app's setting, and agent bot chats are always compact. */
    public static boolean isCompactMode(int currentAccount, long dialogId) {
        return compactMode || dialogId > 0 && AppGlobalConfig.getInstance(currentAccount).agentBotIds.contains(dialogId);
    }

    public static void toggleCompactMode() {
        compactMode = !compactMode;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("compactMode", compactMode);
        editor.apply();
    }

    public static void toggleChatBlur() {
        LiteMode.toggleFlag(LiteMode.FLAG_CHAT_BLUR);
    }

    public static void toggleForceDisableTabletMode() {
        forceDisableTabletMode = !forceDisableTabletMode;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("forceDisableTabletMode", forceDisableTabletMode);
        editor.apply();
    }

    public static void toggleInappCamera() {
        inappCamera = !inappCamera;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("inappCamera", inappCamera);
        editor.apply();
    }

    public static void toggleRoundCamera16to9() {
        roundCamera16to9 = !roundCamera16to9;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean("roundCamera16to9", roundCamera16to9);
        editor.apply();
    }

    public static void setDistanceSystemType(int type) {
        distanceSystemType = type;
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        SharedPreferences.Editor editor = preferences.edit();
        editor.putInt("distanceSystemType", distanceSystemType);
        editor.apply();
        LocaleController.resetImperialSystemType();
    }

    public static void loadProxyList() {
        if (proxyListLoaded) {
            return;
        }
        final SharedPreferences preferences = ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
        final ProxySettings proxySettings = ProxySettings.fromSharedPreferences(preferences);

        proxyListLoaded = true;
        proxyList.clear();
        currentProxy = null;
        String list = preferences.getString("proxy_list", null);
        if (!TextUtils.isEmpty(list)) {
            byte[] bytes = Base64.decode(list, Base64.DEFAULT);
            SerializedData data = new SerializedData(bytes);
            int count = data.readInt32(false);
            if (count == -1) { // V2 or newer
                int version = data.readByte(false);

                if (version == PROXY_SCHEMA_V2 || version == PROXY_SCHEMA_V3) {
                    count = data.readInt32(false);

                    for (int i = 0; i < count; i++) {
                        final ProxyInfo info = ProxyInfo.fromSerializedData(version, data);
                        proxyList.add(0, info);
                        if (currentProxy == null && proxySettings.isValid()) {
                            if (Objects.equals(proxySettings, info.settings)) {
                                currentProxy = info;
                            }
                        }
                    }
                } else {
                    FileLog.e("Unknown proxy schema version: " + version);
                }
            } else {
                for (int a = 0; a < count; a++) {
                    final ProxyInfo info = ProxyInfo.fromSerializedData(0, data);
                    proxyList.add(0, info);
                    if (currentProxy == null && proxySettings.isValid()) {
                        if (Objects.equals(proxySettings, info.settings)) {
                            currentProxy = info;
                        }
                    }
                }
            }
            data.cleanup();
        }
        if (currentProxy == null && proxySettings.isValid()) {
            ProxyInfo info = currentProxy = new ProxyInfo(proxySettings);
            proxyList.add(0, info);
        }
    }

    public static void saveProxyList() {
        List<ProxyInfo> infoToSerialize = new ArrayList<>(proxyList);
        Collections.sort(infoToSerialize, (o1, o2) -> {
            long bias1 = SharedConfig.currentProxy == o1 ? -200000 : 0;
            if (!o1.available) {
                bias1 += 100000;
            }
            long bias2 = SharedConfig.currentProxy == o2 ? -200000 : 0;
            if (!o2.available) {
                bias2 += 100000;
            }
            return Long.compare(o1.ping + bias1, o2.ping + bias2);
        });
        SerializedData serializedData = new SerializedData();
        serializedData.writeInt32(-1);
        serializedData.writeByte(PROXY_CURRENT_SCHEMA_VERSION);
        int count = infoToSerialize.size();
        serializedData.writeInt32(count);
        for (int a = count - 1; a >= 0; a--) {
            ProxyInfo info = infoToSerialize.get(a);
            info.toSerializedData(serializedData);
        }
        SharedPreferences preferences = ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
        preferences.edit().putString("proxy_list", Base64.encodeToString(serializedData.toByteArray(), Base64.NO_WRAP)).apply();
        serializedData.cleanup();
    }

    public static ProxyInfo addProxy(ProxyInfo proxyInfo) {
        loadProxyList();
        int count = proxyList.size();
        for (int a = 0; a < count; a++) {
            ProxyInfo info = proxyList.get(a);
            if (Objects.equals(proxyInfo.settings, info.settings)) {
                return info;
            }
        }
        proxyList.add(0, proxyInfo);
        saveProxyList();
        return proxyInfo;
    }

    public static boolean isProxyEnabled() {
        return MessagesController.getGlobalMainSettings().getBoolean("proxy_enabled", false) && currentProxy != null;
    }

    public static void deleteProxy(ProxyInfo proxyInfo) {
        if (currentProxy == proxyInfo) {
            currentProxy = null;
            SharedPreferences preferences = MessagesController.getGlobalMainSettings();
            boolean enabled = preferences.getBoolean("proxy_enabled", false);
            SharedPreferences.Editor editor = preferences.edit();
            editor.putString("proxy_ip", "");
            editor.putString("proxy_pass", "");
            editor.putString("proxy_user", "");
            editor.putString("proxy_secret", "");
            editor.putInt("proxy_type", 0);
            editor.putInt("proxy_port", 1080);
            editor.putBoolean("proxy_enabled", false);
            editor.apply();
            if (enabled) {
                ConnectionsManager.setProxySettings(false, null);
            }
        }
        proxyList.remove(proxyInfo);
        saveProxyList();
    }

    public static void checkSaveToGalleryFiles() {
        Utilities.globalQueue.postRunnable(() -> {
            try {
                File telegramPath = new File(Environment.getExternalStorageDirectory(), "Telegram");
                File imagePath = new File(telegramPath, "Telegram Images");
                imagePath.mkdir();
                File videoPath = new File(telegramPath, "Telegram Video");
                videoPath.mkdir();

                if (!BuildVars.NO_SCOPED_STORAGE) {
                    if (imagePath.isDirectory()) {
                        new File(imagePath, ".nomedia").delete();
                    }
                    if (videoPath.isDirectory()) {
                        new File(videoPath, ".nomedia").delete();
                    }
                } else {
                    if (imagePath.isDirectory()) {
                        AndroidUtilities.createEmptyFile(new File(imagePath, ".nomedia"));
                    }
                    if (videoPath.isDirectory()) {
                        AndroidUtilities.createEmptyFile(new File(videoPath, ".nomedia"));
                    }
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
        });
    }

    public static int getChatSwipeAction(int currentAccount) {
        if (chatSwipeAction >= 0) {
            if (chatSwipeAction == SwipeGestureSettingsView.SWIPE_GESTURE_FOLDERS && MessagesController.getInstance(currentAccount).dialogFilters.isEmpty()) {
                return SwipeGestureSettingsView.SWIPE_GESTURE_ARCHIVE;
            }
            return chatSwipeAction;
        } else if (!MessagesController.getInstance(currentAccount).dialogFilters.isEmpty()) {
            return SwipeGestureSettingsView.SWIPE_GESTURE_FOLDERS;

        }
        return SwipeGestureSettingsView.SWIPE_GESTURE_ARCHIVE;
    }

    public static void updateChatListSwipeSetting(int newAction) {
        chatSwipeAction = newAction;
        SharedPreferences preferences = ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
        preferences.edit().putInt("ChatSwipeAction", chatSwipeAction).apply();
    }

    public static void updateMessageSeenHintCount(int count) {
        messageSeenHintCount = count;
        SharedPreferences preferences = ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
        preferences.edit().putInt("messageSeenCount", messageSeenHintCount).apply();
    }

    public static void updateEmojiInteractionsHintCount(int count) {
        emojiInteractionsHintCount = count;
        SharedPreferences preferences = ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
        preferences.edit().putInt("emojiInteractionsHintCount", emojiInteractionsHintCount).apply();
    }

    public static void updateDayNightThemeSwitchHintCount(int count) {
        dayNightThemeSwitchHintCount = count;
        SharedPreferences preferences = ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
        preferences.edit().putInt("dayNightThemeSwitchHintCount", dayNightThemeSwitchHintCount).apply();
    }

    public static void updateStealthModeSendMessageConfirm(int count) {
        stealthModeSendMessageConfirm = count;
        SharedPreferences preferences = ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
        preferences.edit().putInt("stealthModeSendMessageConfirm", stealthModeSendMessageConfirm).apply();
    }

    public final static int PERFORMANCE_CLASS_LOW = 0;
    public final static int PERFORMANCE_CLASS_AVERAGE = 1;
    public final static int PERFORMANCE_CLASS_HIGH = 2;

    @Retention(RetentionPolicy.SOURCE)
    @IntDef({
            PERFORMANCE_CLASS_LOW,
            PERFORMANCE_CLASS_AVERAGE,
            PERFORMANCE_CLASS_HIGH
    })
    public @interface PerformanceClass {}

    @PerformanceClass
    public static int getDevicePerformanceClass() {
        if (overrideDevicePerformanceClass != -1) {
            return overrideDevicePerformanceClass;
        }
        if (devicePerformanceClass == -1) {
            devicePerformanceClass = measureDevicePerformanceClass();
        }
        return devicePerformanceClass;
    }

    public static int measureDevicePerformanceClass() {
        int androidVersion = Build.VERSION.SDK_INT;
        int cpuCount = ConnectionsManager.CPU_COUNT;
        int memoryClass = ((ActivityManager) ApplicationLoader.applicationContext.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryClass();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && Build.SOC_MODEL != null) {
            int hash = Build.SOC_MODEL.toUpperCase().hashCode();
            for (int i = 0; i < LOW_SOC.length; ++i) {
                if (LOW_SOC[i] == hash) {
                    return PERFORMANCE_CLASS_LOW;
                }
            }
        }

        int totalCpuFreq = 0;
        int freqResolved = 0;
        for (int i = 0; i < cpuCount; i++) {
            try {
                RandomAccessFile reader = new RandomAccessFile(String.format(Locale.ENGLISH, "/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq", i), "r");
                String line = reader.readLine();
                if (line != null) {
                    totalCpuFreq += Utilities.parseInt(line) / 1000;
                    freqResolved++;
                }
                reader.close();
            } catch (Throwable ignore) {}
        }
        int maxCpuFreq = freqResolved == 0 ? -1 : (int) Math.ceil(totalCpuFreq / (float) freqResolved);

        long ram = -1;
        try {
            ActivityManager.MemoryInfo memoryInfo = new ActivityManager.MemoryInfo();
            ((ActivityManager) ApplicationLoader.applicationContext.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(memoryInfo);
            ram = memoryInfo.totalMem;
        } catch (Exception ignore) {}

        int performanceClass;
        if (
            androidVersion < 21 ||
            cpuCount <= 2 ||
            memoryClass <= 100 ||
            cpuCount <= 4 && maxCpuFreq != -1 && maxCpuFreq <= 1250 ||
            cpuCount <= 4 && maxCpuFreq <= 1600 && memoryClass <= 128 && androidVersion <= 21 ||
            cpuCount <= 4 && maxCpuFreq <= 1300 && memoryClass <= 128 && androidVersion <= 24 ||
            ram != -1 && ram < 2L * 1024L * 1024L * 1024L
        ) {
            performanceClass = PERFORMANCE_CLASS_LOW;
        } else if (
            cpuCount < 8 ||
            memoryClass <= 160 ||
            maxCpuFreq != -1 && maxCpuFreq <= 2055 ||
            maxCpuFreq == -1 && cpuCount == 8 && androidVersion <= 23
        ) {
            performanceClass = PERFORMANCE_CLASS_AVERAGE;
        } else {
            performanceClass = PERFORMANCE_CLASS_HIGH;
        }
        if (BuildVars.LOGS_ENABLED) {
            FileLog.d("device performance info selected_class = " + performanceClass + " (cpu_count = " + cpuCount + ", freq = " + maxCpuFreq + ", memoryClass = " + memoryClass + ", android version " + androidVersion + ", manufacture " + Build.MANUFACTURER + ", screenRefreshRate=" + AndroidUtilities.screenRefreshRate + ", screenMaxRefreshRate=" + AndroidUtilities.screenMaxRefreshRate + ")");
        }

        return performanceClass;
    }

    public static String performanceClassName(int perfClass) {
        switch (perfClass) {
            case PERFORMANCE_CLASS_HIGH: return "HIGH";
            case PERFORMANCE_CLASS_AVERAGE: return "AVERAGE";
            case PERFORMANCE_CLASS_LOW: return "LOW";
            default: return "UNKNOWN";
        }
    }

    public static void setMediaColumnsCount(int count) {
        if (mediaColumnsCount != count) {
            mediaColumnsCount = count;
            ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE).edit().putInt("mediaColumnsCount", mediaColumnsCount).apply();
        }
    }

    public static void setStoriesColumnsCount(int count) {
        if (storiesColumnsCount != count) {
            storiesColumnsCount = count;
            ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE).edit().putInt("storiesColumnsCount", storiesColumnsCount).apply();
        }
    }

    public static void setFastScrollHintCount(int count) {
        if (fastScrollHintCount != count) {
            fastScrollHintCount = count;
            ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE).edit().putInt("fastScrollHintCount", fastScrollHintCount).apply();
        }
    }

    public static void setDontAskManageStorage(boolean b) {
        dontAskManageStorage = b;
        ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE).edit().putBoolean("dontAskManageStorage", dontAskManageStorage).apply();
    }

    public static boolean canBlurChat() {
        return getDevicePerformanceClass() >= (Build.VERSION.SDK_INT >= 31 ? PERFORMANCE_CLASS_AVERAGE : PERFORMANCE_CLASS_HIGH) || BuildVars.DEBUG_PRIVATE_VERSION;
    }

    public static boolean chatBlurEnabled() {
        return canBlurChat() && LiteMode.isEnabled(LiteMode.FLAG_CHAT_BLUR);
    }

    public static class BackgroundActivityPrefs {
        private static SharedPreferences prefs;

        public static long getLastCheckedBackgroundActivity() {
            return prefs.getLong("last_checked", 0);
        }

        public static void setLastCheckedBackgroundActivity(long l) {
            prefs.edit().putLong("last_checked", l).apply();
        }

        public static int getDismissedCount() {
            return prefs.getInt("dismissed_count", 0);
        }

        public static void increaseDismissedCount() {
            prefs.edit().putInt("dismissed_count", getDismissedCount() + 1).apply();
        }
    }

    private static Boolean animationsEnabled;

    public static void setAnimationsEnabled(boolean b) {
        animationsEnabled = b;
    }

    public static boolean animationsEnabled() {
        if (animationsEnabled == null) {
            animationsEnabled = MessagesController.getGlobalMainSettings().getBoolean("view_animations", true);
        }
        return animationsEnabled;
    }

    public static SharedPreferences getPreferences() {
        return ApplicationLoader.applicationContext.getSharedPreferences("userconfing", Context.MODE_PRIVATE);
    }

    public static boolean deviceIsLow() {
        return getDevicePerformanceClass() == PERFORMANCE_CLASS_LOW;
    }

    public static boolean deviceIsAboveAverage() {
        return getDevicePerformanceClass() >= PERFORMANCE_CLASS_AVERAGE;
    }

    public static boolean deviceIsHigh() {
        return getDevicePerformanceClass() >= PERFORMANCE_CLASS_HIGH;
    }

    public static boolean deviceIsAverage() {
        return getDevicePerformanceClass() <= PERFORMANCE_CLASS_AVERAGE;
    }

    public static void toggleRoundCamera() {
        bigCameraForRound = !bigCameraForRound;
        ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE)
                .edit()
                .putBoolean("bigCameraForRound", bigCameraForRound)
                .apply();
    }

    public static void toggleUseNewBlur() {
        useNewBlur = !useNewBlur;
        ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE)
                .edit()
                .putBoolean("useNewBlur", useNewBlur)
                .apply();
    }

    public static boolean isUsingCamera2(int currentAccount) {
        return useCamera2Force == null ? !MessagesController.getInstance(currentAccount).androidDisableRoundCamera2 : useCamera2Force;
    }

    public static void toggleUseCamera2(int currentAccount) {
        ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE)
                .edit()
                .putBoolean("useCamera2Force_2", useCamera2Force = !isUsingCamera2(currentAccount))
                .apply();
    }


    @Deprecated
    public static int getLegacyDevicePerformanceClass() {
        if (legacyDevicePerformanceClass == -1) {
            int androidVersion = Build.VERSION.SDK_INT;
            int cpuCount = ConnectionsManager.CPU_COUNT;
            int memoryClass = ((ActivityManager) ApplicationLoader.applicationContext.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryClass();
            int totalCpuFreq = 0;
            int freqResolved = 0;
            for (int i = 0; i < cpuCount; i++) {
                try {
                    RandomAccessFile reader = new RandomAccessFile(String.format(Locale.ENGLISH, "/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq", i), "r");
                    String line = reader.readLine();
                    if (line != null) {
                        totalCpuFreq += Utilities.parseInt(line) / 1000;
                        freqResolved++;
                    }
                    reader.close();
                } catch (Throwable ignore) {}
            }
            int maxCpuFreq = freqResolved == 0 ? -1 : (int) Math.ceil(totalCpuFreq / (float) freqResolved);

            if (androidVersion < 21 || cpuCount <= 2 || memoryClass <= 100 || cpuCount <= 4 && maxCpuFreq != -1 && maxCpuFreq <= 1250 || cpuCount <= 4 && maxCpuFreq <= 1600 && memoryClass <= 128 && androidVersion <= 21 || cpuCount <= 4 && maxCpuFreq <= 1300 && memoryClass <= 128 && androidVersion <= 24) {
                legacyDevicePerformanceClass = PERFORMANCE_CLASS_LOW;
            } else if (cpuCount < 8 || memoryClass <= 160 || maxCpuFreq != -1 && maxCpuFreq <= 2050 || maxCpuFreq == -1 && cpuCount == 8 && androidVersion <= 23) {
                legacyDevicePerformanceClass = PERFORMANCE_CLASS_AVERAGE;
            } else {
                legacyDevicePerformanceClass = PERFORMANCE_CLASS_HIGH;
            }
        }
        return legacyDevicePerformanceClass;
    }


    //DEBUG
    public static boolean drawActionBarShadow = true;

    private static void loadDebugConfig(SharedPreferences preferences) {
        drawActionBarShadow = preferences.getBoolean("drawActionBarShadow", true);
    }

    public static void saveDebugConfig() {
        SharedPreferences pref = ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
        pref.edit().putBoolean("drawActionBarShadow", drawActionBarShadow);
    }



}
