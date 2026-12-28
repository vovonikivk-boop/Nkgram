package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

/**
 * NKgram: отчёт о вылетах.
 * <p>
 * Работает независимо от OTA-обновлений: свой эндпоинт {@code /api/v1/crash},
 * свой формат тела, свой файл в приватной папке приложения. Способ обновления
 * (волны, подпись манифеста, версии) не тронут — старые сборки продолжают
 * обновляться ровно как раньше, а новая просто дополнительно присылает краши.
 * <p>
 * Почему не отправляем прямо в обработчике падения: процесс в этот момент уже
 * мёртв для UI, сеть может не ответить, а Android убивает приложение по таймауту.
 * Поэтому:
 * <ol>
 *     <li>в обработчике {@code uncaughtException} пишем маленький JSON на диск
 *     (десятки килобайт, без сети) — это успевает выполниться всегда;</li>
 *     <li>при следующем запуске {@link #uploadPending()} в фоновом потоке
 *     досылает всё, что накопилось, и удаляет отправленное.</li>
 * </ol>
 * Отправка не требует VPN: смысл отчётов — чтобы они доходили, а не чтобы
 * лежали на устройстве. Пользователь видит только ник, причину и стек.
 */
public final class NkgramCrashReporter {

    /** Папка в files/ (не cache: кэш система может вычистить до отправки). */
    private static final String DIR_NAME = "nkgram_crashes";
    private static final String FILE_PREFIX = "crash-";
    private static final String FILE_SUFFIX = ".json";

    private static final String PREFS = "nkgram_crash";
    private static final String KEY_LAST_UPLOAD = "last_upload";

    /** Сколько отчётов держим на диске: больше — уже не диагностика, а мусор. */
    private static final int MAX_PENDING = 8;
    /** Отчёты старше недели не отправляем: скорее всего, уже неактуальны. */
    private static final long MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000;
    /** Ограничения на размер тела: сервер режет точно так же. */
    private static final int MAX_REASON = 400;
    private static final int MAX_STACK = 12000;
    private static final int MAX_USERNAME = 64;
    private static final int MAX_DEVICE = 64;

    private static volatile boolean installed;
    private static volatile boolean uploading;
    /** Последний известный аккаунт: в обработчике падения не трогаем UserConfig. */
    private static volatile String lastUsername = "";
    private static volatile long lastUserId;

    private NkgramCrashReporter() {
    }

    /* ============================ Установка обработчика ============================ */

    /**
     * Вешает обработчик необработанных исключений. Вызывается из
     * {@link ApplicationLoader#onCreate()} — до этого момента краши не поймать.
     * Не зависит от {@link BuildVars#LOGS_ENABLED}: отчёты нужны и в релизе.
     */
    public static void install() {
        if (installed) {
            return;
        }
        installed = true;
        try {
            final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
                try {
                    saveCrashReport(thread, throwable);
                } catch (Throwable ignore) {
                    // отчёт — вспомогательный: падение не должно стать двойным
                }
                if (previous != null) {
                    previous.uncaughtException(thread, throwable);
                } else if (throwable instanceof Error) {
                    // Обработчика по умолчанию нет — ведём себя как платформа:
                    // нельзя «проглотить» падение и оставить поток в мусорном состоянии.
                    throw (Error) throwable;
                } else if (throwable instanceof RuntimeException) {
                    throw (RuntimeException) throwable;
                } else if (throwable != null) {
                    throw new RuntimeException(throwable);
                }
            });
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    /** Запомнить, кто сейчас в приложении: попадёт в следующий отчёт о вылете. */
    public static void noteCurrentUser(String username, long userId) {
        lastUsername = username == null ? "" : username.trim().toLowerCase(Locale.US);
        lastUserId = userId;
    }

    /* ============================ Запись отчёта ============================ */

    private static void saveCrashReport(Thread thread, Throwable throwable) {
        final Context context = ApplicationLoader.applicationContext;
        if (context == null) {
            return;
        }
        final File dir = crashDir(context);
        if (dir == null) {
            return;
        }
        pruneOld(dir, MAX_PENDING - 1);

        JSONObject json = new JSONObject();
        try {
            json.put("device", safeDeviceId());
            json.put("username", truncate(lastUsername, MAX_USERNAME));
            json.put("user_id", lastUserId);
            json.put("reason", reasonOf(throwable));
            json.put("stack", stackOf(throwable));
            json.put("thread", thread == null ? "" : truncate(String.valueOf(thread.getName()), 120));
            json.put("version_name", truncate(BuildVars.BUILD_VERSION_STRING, 40));
            json.put("version_code", NkgramOta.installedVersionCode());
            json.put("brand", truncate(android.os.Build.BRAND, 40));
            json.put("model", truncate(android.os.Build.MODEL, 60));
            json.put("sdk", android.os.Build.VERSION.SDK_INT);
            json.put("time", System.currentTimeMillis() / 1000L);
        } catch (Throwable t) {
            return;
        }

        final File file = new File(dir, FILE_PREFIX + System.currentTimeMillis() + "-"
                + Math.abs((int) (Math.random() * 100000)) + FILE_SUFFIX);
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(file);
            out.write(json.toString().getBytes("UTF-8"));
            out.flush();
        } catch (Throwable t) {
            // не смогли записать — удаляем недописанный файл, чтобы не отправлять мусор
            try {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            } catch (Throwable ignore) {
            }
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Throwable ignore) {
                }
            }
        }
    }

    private static String reasonOf(Throwable throwable) {
        if (throwable == null) {
            return "unknown";
        }
        Throwable root = throwable;
        int guard = 0;
        while (root.getCause() != null && root.getCause() != root && guard++ < 8) {
            root = root.getCause();
        }
        final String message = root.getMessage();
        String reason = root.getClass().getName() + (message == null ? "" : ": " + message);
        return truncate(reason, MAX_REASON);
    }

    private static String stackOf(Throwable throwable) {
        final StringBuilder sb = new StringBuilder();
        Throwable current = throwable;
        int guard = 0;
        while (current != null && guard++ < 5) {
            sb.append(current.getClass().getName());
            if (current.getMessage() != null) {
                sb.append(": ").append(current.getMessage());
            }
            sb.append('\n');
            final StackTraceElement[] frames = current.getStackTrace();
            if (frames != null) {
                final int limit = Math.min(frames.length, 24);
                for (int i = 0; i < limit; i++) {
                    sb.append("  at ").append(frames[i]).append('\n');
                }
            }
            final Throwable cause = current.getCause();
            current = cause == current ? null : cause;
            if (sb.length() > MAX_STACK) {
                break;
            }
        }
        return truncate(sb.toString(), MAX_STACK);
    }

    /* ============================ Отправка ============================ */

    /** Досылает накопленные отчёты. Можно звать при каждом запуске — дёшево. */
    public static void uploadPending() {
        if (uploading) {
            return;
        }
        uploading = true;
        Utilities.globalQueue.postRunnable(() -> {
            try {
                uploadPendingInternal();
            } catch (Throwable t) {
                FileLog.e(t);
            } finally {
                uploading = false;
            }
        });
    }

    /**
     * Тестовый отчёт: проверка цепочки «отчёт → сервер → админка → комментарий»
     * без настоящего падения. Кнопка есть в админ-экране «Логи вылетов».
     */
    public static void sendTestReport() {
        Utilities.globalQueue.postRunnable(() -> {
            try {
                saveCrashReport(Thread.currentThread(),
                        new RuntimeException("Тестовый вылет: проверка логов NKgram"));
                uploadPendingInternal();
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    private static void uploadPendingInternal() {
        final Context context = ApplicationLoader.applicationContext;
        if (context == null) {
            return;
        }
        final File dir = crashDir(context);
        if (dir == null) {
            return;
        }
        final File[] files = dir.listFiles();
        if (files == null || files.length == 0) {
            return;
        }
        Arrays.sort(files, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(a.lastModified(), b.lastModified());
            }
        });
        final long now = System.currentTimeMillis();
        for (File file : files) {
            if (file == null || !file.isFile()) {
                continue;
            }
            if (now - file.lastModified() > MAX_AGE_MS) {
                // старый отчёт уже не нужен: версия давно другая
                //noinspection ResultOfMethodCallIgnored
                file.delete();
                continue;
            }
            if (send(file)) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            } else {
                // сеть недоступна — не долбим сервер остальными файлами
                return;
            }
        }
        try {
            prefs(context).edit().putLong(KEY_LAST_UPLOAD, System.currentTimeMillis()).apply();
        } catch (Throwable ignore) {
        }
    }

    private static boolean send(File file) {
        String body;
        try {
            body = readFile(file);
        } catch (Throwable t) {
            return false;
        }
        if (body == null || body.isEmpty()) {
            return true; // пустой файл отправлять нечего
        }
        HttpURLConnection connection = null;
        try {
            final byte[] payload = body.getBytes("UTF-8");
            connection = (HttpURLConnection) new URL(BuildVars.NKGRAM_OTA_URL + "/api/v1/crash")
                    .openConnection();
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", "NKgram-Crash/" + BuildVars.BUILD_VERSION_STRING);
            connection.setFixedLengthStreamingMode(payload.length);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(payload);
            }
            final int code = connection.getResponseCode();
            if (code >= 200 && code < 300) {
                return true;
            }
            // 4xx — отчёт битый или сервер его не принял: такой файл хранить бессмысленно
            if (code >= 400 && code < 500) {
                FileLog.e("NKgram crash upload rejected: HTTP " + code + " "
                        + NkgramOta.readStream(connection.getErrorStream()));
                return true;
            }
            return false;
        } catch (Throwable t) {
            return false;
        } finally {
            if (connection != null) {
                try {
                    connection.disconnect();
                } catch (Throwable ignore) {
                }
            }
        }
    }

    /* ============================ Комментарий администратора ============================ */

    public interface CommentCallback {
        /**
         * @param crashId  id отчёта на сервере (0 — комментария нет)
         * @param comment  текст комментария (пустой — комментария нет)
         */
        void onComment(int crashId, String comment);
    }

    /**
     * Спрашивает у сервера, добавил ли админ комментарий к какому-нибудь
     * вылету этого устройства. Работает по {@code device_id} из OTA — он есть
     * ещё до входа в аккаунт, поэтому комментарий доходит даже если человек
     * не авторизован.
     */
    public static void checkComment(final CommentCallback callback) {
        if (callback == null) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            int crashId = 0;
            String comment = "";
            try {
                final String url = BuildVars.NKGRAM_OTA_URL + "/api/v1/crash/comment?device="
                        + URLEncoder.encode(safeDeviceId(), "UTF-8");
                final JSONObject json = new JSONObject(httpGet(url));
                if (json.optBoolean("ok", true)) {
                    crashId = json.optInt("id", 0);
                    comment = json.optString("comment", "");
                }
            } catch (Throwable ignore) {
                // нет сети — просто нечего показывать
            }
            final int id = crashId;
            final String text = comment == null ? "" : comment;
            AndroidUtilities.runOnUIThread(() -> callback.onComment(id, text));
        });
    }

    /** Отметить комментарий прочитанным: он больше не будет показываться. */
    public static void markCommentSeen(final int crashId) {
        if (crashId <= 0) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            HttpURLConnection connection = null;
            try {
                final JSONObject body = new JSONObject();
                body.put("device", safeDeviceId());
                body.put("id", crashId);
                final byte[] payload = body.toString().getBytes("UTF-8");
                connection = (HttpURLConnection) new URL(BuildVars.NKGRAM_OTA_URL + "/api/v1/crash/seen")
                        .openConnection();
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(20000);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setFixedLengthStreamingMode(payload.length);
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(payload);
                }
                connection.getResponseCode();
            } catch (Throwable ignore) {
            } finally {
                if (connection != null) {
                    try {
                        connection.disconnect();
                    } catch (Throwable ignore) {
                    }
                }
            }
        });
    }

    /* ============================ Утилиты ============================ */

    private static File crashDir(Context context) {
        try {
            final File dir = new File(context.getFilesDir(), DIR_NAME);
            if (!dir.exists() && !dir.mkdirs()) {
                return null;
            }
            return dir;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Оставляет не больше {@code keep} самых новых файлов. */
    private static void pruneOld(File dir, int keep) {
        try {
            final File[] files = dir.listFiles();
            if (files == null || files.length <= Math.max(0, keep)) {
                return;
            }
            Arrays.sort(files, new Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    return Long.compare(b.lastModified(), a.lastModified());
                }
            });
            for (int i = Math.max(0, keep); i < files.length; i++) {
                //noinspection ResultOfMethodCallIgnored
                files[i].delete();
            }
        } catch (Throwable ignore) {
        }
    }

    private static String readFile(File file) throws IOException {
        final StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new java.io.FileInputStream(file), "UTF-8"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }

    private static String httpGet(String url) throws IOException {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", "NKgram-Crash/" + BuildVars.BUILD_VERSION_STRING);
            final int code = connection.getResponseCode();
            final InputStream stream = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
            final String body = NkgramOta.readStream(stream);
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            return body;
        } finally {
            if (connection != null) {
                try {
                    connection.disconnect();
                } catch (Throwable ignore) {
                }
            }
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String safeDeviceId() {
        try {
            return truncate(NkgramOta.deviceId(), MAX_DEVICE);
        } catch (Throwable t) {
            return "";
        }
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
