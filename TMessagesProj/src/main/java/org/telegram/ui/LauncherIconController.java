package org.telegram.ui;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.R;

public class LauncherIconController {
    public static void tryFixLauncherIconIfNeeded() {
        for (LauncherIcon icon : LauncherIcon.values()) {
            if (isEnabled(icon)) {
                /*
                 * NKgram: в debug-сборке Android Studio запускает из манифеста именно
                 * DefaultIcon. Если пользователь переключил иконку, этот alias выключен,
                 * и Run падает с «Activity class ... DefaultIcon does not exist».
                 * Поэтому в debug держим DefaultIcon включённым дополнительно к выбранной.
                 */
                keepDefaultForDebug();
                return;
            }
        }

        setIcon(LauncherIcon.DEFAULT);
    }

    private static void keepDefaultForDebug() {
        if (!BuildVars.DEBUG_VERSION) {
            return;
        }
        final Context ctx = ApplicationLoader.applicationContext;
        if (ctx == null || isEnabled(LauncherIcon.DEFAULT)) {
            return;
        }
        try {
            ctx.getPackageManager().setComponentEnabledSetting(
                LauncherIcon.DEFAULT.getComponentName(ctx),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP);
        } catch (Throwable ignore) {
        }
    }

    public static boolean isEnabled(LauncherIcon icon) {
        Context ctx = ApplicationLoader.applicationContext;
        int i = ctx.getPackageManager().getComponentEnabledSetting(icon.getComponentName(ctx));
        return i == PackageManager.COMPONENT_ENABLED_STATE_ENABLED || i == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && icon == LauncherIcon.DEFAULT;
    }

    public static void setIcon(LauncherIcon icon) {
        Context ctx = ApplicationLoader.applicationContext;
        PackageManager pm = ctx.getPackageManager();
        for (LauncherIcon i : LauncherIcon.values()) {
            pm.setComponentEnabledSetting(i.getComponentName(ctx), i == icon ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED :
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        }
        // debug: оставляем DefaultIcon для запуска из Android Studio
        keepDefaultForDebug();
    }

    public enum LauncherIcon {
        DEFAULT("DefaultIcon", R.drawable.icon_background_sa, R.mipmap.icon_foreground_sa, R.string.AppIconDefault),
        VINTAGE("VintageIcon", R.drawable.icon_6_background_sa, R.mipmap.icon_6_foreground_sa, R.string.AppIconVintage),
        AQUA("AquaIcon", R.drawable.icon_4_background_sa, R.mipmap.icon_foreground_sa, R.string.AppIconAqua),
        PREMIUM("PremiumIcon", R.drawable.icon_3_background_sa, R.mipmap.icon_3_foreground_sa, R.string.AppIconPremium, true),
        TURBO("TurboIcon", R.drawable.icon_5_background_sa, R.mipmap.icon_5_foreground_sa, R.string.AppIconTurbo, true),
        NOX("NoxIcon", R.mipmap.icon_2_background_sa, R.mipmap.icon_foreground_sa, R.string.AppIconNox, true),
        /**
         * NKgram: своя иконка из logo2 — неоновый самолётик на синтвейв-фоне.
         * Фон — вся картинка целиком, верхний слой прозрачный: так маска лаунчера
         * срезает только края, а сам логотип остаётся в центре непорезанным.
         */
        NKLOGO2("NkLogo2Icon", R.mipmap.nk_logo2_background, R.mipmap.nk_logo2_foreground, R.string.AppIconNeon);

        public final String key;
        public final int background;
        public final int foreground;
        public final int title;
        public final boolean premium;

        private ComponentName componentName;

        public ComponentName getComponentName(Context ctx) {
            if (componentName == null) {
                componentName = new ComponentName(ctx.getPackageName(), ctx.getPackageName() + "." + key);
            }
            return componentName;
        }

        LauncherIcon(String key, int background, int foreground, int title) {
            this(key, background, foreground, title, false);
        }

        LauncherIcon(String key, int background, int foreground, int title, boolean premium) {
            this.key = key;
            this.background = background;
            this.foreground = foreground;
            this.title = title;
            this.premium = premium;
        }
    }
}
