package org.telegram.messenger;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

/**
 * NKgram: narrow Java bridge available to Python plugins.
 * All UI-ish calls are posted to the main thread.
 */
public final class NkgramPluginBridge {

    private NkgramPluginBridge() {
    }

    private static SharedPreferences prefs() {
        return MessagesController.getGlobalMainSettings();
    }

    /* ---- plugin-private prefs (keys are prefixed by the plugin id) ---- */

    public static boolean getBoolean(String key, boolean def) {
        try {
            return prefs().getBoolean(key, def);
        } catch (Throwable t) {
            return def;
        }
    }

    public static void setBoolean(String key, boolean value) {
        try {
            prefs().edit().putBoolean(key, value).apply();
        } catch (Throwable ignore) {
        }
    }

    public static int getInt(String key, int def) {
        try {
            return prefs().getInt(key, def);
        } catch (Throwable t) {
            return def;
        }
    }

    public static void setInt(String key, int value) {
        try {
            prefs().edit().putInt(key, value).apply();
        } catch (Throwable ignore) {
        }
    }

    public static float getFloat(String key, float def) {
        try {
            return prefs().getFloat(key, def);
        } catch (Throwable t) {
            return def;
        }
    }

    public static void setFloat(String key, float value) {
        try {
            prefs().edit().putFloat(key, value).apply();
        } catch (Throwable ignore) {
        }
    }

    public static String getString(String key, String def) {
        try {
            String value = prefs().getString(key, def);
            return value == null ? def : value;
        } catch (Throwable t) {
            return def;
        }
    }

    public static void setString(String key, String value) {
        try {
            prefs().edit().putString(key, value).apply();
        } catch (Throwable ignore) {
        }
    }

    /* ---- generic NKgram main prefs (design/etc.) ---- */

    public static boolean getMainBoolean(String key, boolean def) {
        return getBoolean(key, def);
    }

    public static void setMainBoolean(String key, boolean value) {
        setBoolean(key, value);
    }

    public static void setMainInt(String key, int value) {
        setInt(key, value);
    }

    public static void setMainFloat(String key, float value) {
        setFloat(key, value);
    }

    public static void setMainString(String key, String value) {
        setString(key, value);
    }

    /* ---- actions ---- */

    public static android.content.Context getContext() {
        return ApplicationLoader.applicationContext;
    }

    public static String getDeviceModel() {
        try {
            return android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                    + " · Android " + android.os.Build.VERSION.RELEASE;
        } catch (Throwable t) {
            return "Android";
        }
    }

    public static void log(String message) {
        try {
            FileLog.d("NKPlugin: " + message);
        } catch (Throwable ignore) {
        }
    }

    public static void toast(final String text) {
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                Toast.makeText(ApplicationLoader.applicationContext, text, Toast.LENGTH_SHORT).show();
            } catch (Throwable ignore) {
            }
        });
    }

    public static void openUrl(final String url) {
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                org.telegram.messenger.browser.Browser.openUrl(ApplicationLoader.applicationContext, url);
            } catch (Throwable ignore) {
            }
        });
    }

    public static void refreshUi() {
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                final int account = UserConfig.selectedAccount;
                NotificationCenter.getInstance(account).postNotificationName(
                        NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_ALL);
            } catch (Throwable ignore) {
            }
        });
    }

    public static void reloadConfig() {
        try {
            SharedConfig.loadConfig();
        } catch (Throwable ignore) {
        }
        refreshUi();
    }

    public static void applyStyle() {
        try {
            SharedConfig.saveNkgramStyle();
        } catch (Throwable ignore) {
        }
        refreshUi();
    }

    public static long getSelfUserId() {
        try {
            return UserConfig.getInstance(UserConfig.selectedAccount).getClientUserId();
        } catch (Throwable t) {
            return 0L;
        }
    }
}
