package org.telegram.messenger;

import android.content.Context;
import android.util.Log;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * NKgram: Python plugin engine backed by Chaquopy.
 * Plugins are *.py files inside files/plugins (internal) or the app's external files/plugins dir.
 */
public final class NkgramPlugins {

    private static PyObject host;
    private static volatile boolean started;
    private static volatile String lastError = "";
    private static volatile String info = "загрузка...";

    private NkgramPlugins() {
    }

    public static synchronized void start(final Context context) {
        if (started) {
            return;
        }
        started = true;
        final Context app = context.getApplicationContext();
        Thread thread = new Thread(() -> {
            Log.i("NKgramPlugins", "thread start");
            try {
                if (!Python.isStarted()) {
                    Python.start(new AndroidPlatform(app));
                }
                host = Python.getInstance().getModule("nkgram_plugin_host");
                File internal = new File(app.getFilesDir(), "plugins");
                File external = app.getExternalFilesDir("plugins");
                if (!internal.exists()) {
                    internal.mkdirs();
                }
                if (external != null && !external.exists()) {
                    external.mkdirs();
                }
                PyObject result = host.callAttr("init", internal.getAbsolutePath(),
                        external == null ? "" : external.getAbsolutePath());
                info = result == null ? "плагины загружены" : result.toString();
                FileLog.d("NKgramPlugins: " + info);
                Log.i("NKgramPlugins", "init: " + info);
            } catch (Throwable t) {
                lastError = t.toString();
                host = null;
                info = "ошибка движка: " + lastError;
                FileLog.e(t);
                Log.e("NKgramPlugins", "start failed", t);
            }
        }, "nkgram-plugins");
        thread.setDaemon(true);
        thread.start();
    }

    public static void dispatch(String event, Object... args) {
        final PyObject h = host;
        if (h == null) {
            return;
        }
        try {
            h.callAttr("dispatch", event, args);
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static String info() {
        if (host != null) {
            try {
                PyObject result = host.callAttr("summary");
                if (result != null) {
                    info = result.toString();
                }
            } catch (Throwable ignore) {
            }
        } else if (!lastError.isEmpty()) {
            info = "ошибка движка: " + lastError;
        }
        return info;
    }

    public static String dirHint(Context context) {
        try {
            File external = context.getExternalFilesDir("plugins");
            return external == null ? "" : external.getAbsolutePath();
        } catch (Throwable t) {
            return "";
        }
    }

    /** Lines to show under the profile bio, provided by loaded plugins. */
    public static String profileExtras(long userId) {
        final PyObject h = host;
        if (h == null) {
            return "";
        }
        try {
            PyObject result = h.callAttr("profile_extras", userId);
            final String out = result == null ? "" : result.toString();
            android.util.Log.i("NKgramPlugins", "profileExtras " + userId + " => " + out.replace("\n", " | "));
            return out;
        } catch (Throwable t) {
            FileLog.e(t);
            return "";
        }
    }

    public interface Callback {
        void onDone(String message);
    }

    /** Download a plugin ZIP from the store and extract its *.py files into the plugins folder. */
    public static void installFromUrl(final Context context, final String url, final Callback callback) {
        new Thread(() -> {
            String message;
            try {
                for (int i = 0; i < 75 && host == null; i++) {
                    try {
                        Thread.sleep(200);
                    } catch (InterruptedException ignored) {
                        break;
                    }
                }
                if (host == null) {
                    throw new IllegalStateException("движок плагинов ещё не готов");
                }
                final File dir = context.getExternalFilesDir("plugins");
                if (dir == null) {
                    throw new IllegalStateException("нет папки плагинов");
                }
                if (!dir.exists()) {
                    dir.mkdirs();
                }
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setRequestMethod("GET");
                try {
                    int code = conn.getResponseCode();
                    if (code / 100 != 2) {
                        throw new IllegalStateException("HTTP " + code);
                    }
                    int installed = 0;
                    try (InputStream in = conn.getInputStream(); ZipInputStream zis = new ZipInputStream(in)) {
                        ZipEntry entry;
                        byte[] buf = new byte[8192];
                        while ((entry = zis.getNextEntry()) != null) {
                            if (entry.isDirectory()) {
                                continue;
                            }
                            String name = new File(entry.getName()).getName();
                            if (!name.endsWith(".py") || name.startsWith(".")) {
                                continue;
                            }
                            if (!name.matches("[A-Za-z0-9_.\\-]+")) {
                                continue;
                            }
                            final File outFile = new File(dir, name);
                            try (FileOutputStream out = new FileOutputStream(outFile)) {
                                int n;
                                while ((n = zis.read(buf)) > 0) {
                                    out.write(buf, 0, n);
                                }
                            }
                            installed++;
                        }
                    }
                    if (installed == 0) {
                        throw new IllegalStateException("в ZIP нет .py плагинов");
                    }
                    reload();
                    message = "Установлено файлов: " + installed;
                } finally {
                    conn.disconnect();
                }
            } catch (Throwable t) {
                message = "Ошибка установки: " + t.getMessage();
            }
            final String result = message;
            AndroidUtilities.runOnUIThread(() -> {
                if (callback != null) {
                    callback.onDone(result);
                }
            });
        }, "nkgram-plugin-install").start();
    }

    public static void reload() {
        try {
            if (host != null) {
                PyObject result = host.callAttr("reload");
                if (result != null) {
                    info = result.toString();
                }
            }
        } catch (Throwable t) {
            lastError = t.toString();
            info = "ошибка загрузки: " + lastError;
            FileLog.e(t);
        }
    }
    public static void restartApp(android.content.Context context) {
        try {
            android.content.Intent intent = new android.content.Intent(context, org.telegram.ui.LaunchActivity.class);
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
            android.app.PendingIntent pending = android.app.PendingIntent.getActivity(context, 0, intent,
                    android.app.PendingIntent.FLAG_CANCEL_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
            android.app.AlarmManager am = (android.app.AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (am != null) {
                am.set(android.app.AlarmManager.RTC, System.currentTimeMillis() + 150, pending);
            }
        } catch (Throwable ignore) {
        }
        android.os.Process.killProcess(android.os.Process.myPid());
        System.exit(0);
    }

}
