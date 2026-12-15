package org.telegram.messenger;

import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * NKgram: админ-API отчётов о вылетах.
 * <p>
 * Тот же сервер и тот же пароль, что у обновлений и значков: отдельного
 * аккаунта для логов не нужно. Пароль уходит в заголовке
 * {@code X-Admin-Password} и проверяется на сервере — клиентская проверка
 * нужна только чтобы не открывать экран зря.
 */
public final class NkgramCrashAdmin {

    private NkgramCrashAdmin() {
    }

    /** Список последних отчётов: username, причина, стек, комментарий. */
    public static JSONObject list(String password, int limit) throws Exception {
        return new JSONObject(get("/api/admin/crashes?limit=" + Math.max(1, Math.min(500, limit)), password));
    }

    /** Добавить/изменить комментарий к отчёту. Пустая строка — убрать комментарий. */
    public static JSONObject setComment(String password, int crashId, String comment) throws Exception {
        final JSONObject body = new JSONObject();
        body.put("id", crashId);
        body.put("comment", comment == null ? "" : comment);
        return new JSONObject(postJson("/api/admin/crash/comment", password, body));
    }

    /** Удалить отчёт (например, дубликат или мусор). */
    public static JSONObject delete(String password, int crashId) throws Exception {
        return new JSONObject(postJson("/api/admin/crash/" + crashId + "/delete", password, new JSONObject()));
    }

    /** Удалить все отчёты сразу. */
    public static JSONObject clear(String password) throws Exception {
        return new JSONObject(postJson("/api/admin/crashes/clear", password, new JSONObject()));
    }

    /* ============================ HTTP ============================ */

    private static String get(String path, String password) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(BuildVars.NKGRAM_OTA_URL + path).openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("X-Admin-Password", password);
            connection.setRequestProperty("User-Agent", "NKgram-Admin/" + BuildVars.BUILD_VERSION_STRING);
            final int code = connection.getResponseCode();
            final String body = NkgramOta.readStream(
                    code >= 400 ? connection.getErrorStream() : connection.getInputStream());
            if (code < 200 || code >= 300) {
                throw new IllegalStateException(describeError(code, body));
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

    private static String postJson(String path, String password, JSONObject body) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(BuildVars.NKGRAM_OTA_URL + path).openConnection();
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("X-Admin-Password", password);
            connection.setRequestProperty("User-Agent", "NKgram-Admin/" + BuildVars.BUILD_VERSION_STRING);
            final byte[] payload = body.toString().getBytes("UTF-8");
            connection.setFixedLengthStreamingMode(payload.length);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(payload);
            }
            final int code = connection.getResponseCode();
            final String response = NkgramOta.readStream(
                    code >= 400 ? connection.getErrorStream() : connection.getInputStream());
            if (code < 200 || code >= 300) {
                throw new IllegalStateException(describeError(code, response));
            }
            return response;
        } finally {
            if (connection != null) {
                try {
                    connection.disconnect();
                } catch (Throwable ignore) {
                }
            }
        }
    }

    private static String describeError(int code, String body) {
        String message = "";
        try {
            message = new JSONObject(body).optString("error", "");
        } catch (Throwable ignore) {
        }
        return "HTTP " + code + (message.isEmpty() ? "" : ": " + message);
    }
}
