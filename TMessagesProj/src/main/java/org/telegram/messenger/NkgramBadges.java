/*
 * NKgram: кастомные значки рядом с ником.
 *
 * Значки раздаёт наш сервер (SERVERSCRIPTS): админ загружает картинку, даёт ей
 * имя и описание и выдаёт её по username. Приложение забирает список
 * «username -> значок», держит его в SharedPreferences, а картинки — в кэше,
 * и рисует значок справа от ника везде, где рисуется имя.
 *
 * Важно: это не статус Telegram Premium. Значок — отдельная картинка после
 * имени, её видно всем, у кого стоит сборка NKgram.
 */

package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.text.SpannableStringBuilder;
import android.text.Spannable;
import android.text.TextUtils;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.NkgramBadgeInfoView;
import org.telegram.ui.Components.NkgramBadgeSpan;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;

public class NkgramBadges {

    private static final String PREFS_NAME = "nkgram_badges";
    private static final String PREFS_JSON = "json";
    /** Как часто перезапрашивать список значков у сервера. */
    private static final long REFRESH_INTERVAL_MS = 3 * 60 * 60 * 1000L;
    private static final int ICON_CACHE_SIZE = 32;
    private static final String ICON_DIR = "nkgram_badges";

    /* Геометрия значка прижата к кеглю шрифта: одна и та же цифра нужна
       и для отрисовки (span), и для расчёта места в ячейке. */
    public static final float BADGE_HEIGHT_FACTOR = 1.12f;
    public static final int BADGE_GAP_DP = 4;

    /** Высота/ширина значка в пикселях для данного шрифта. */
    public static int badgeSize(android.graphics.Paint paint) {
        return Math.max(AndroidUtilities.dp(12), Math.round(paint.getTextSize() * BADGE_HEIGHT_FACTOR));
    }

    /** Сколько места занимает значок вместе с отступом от букв. */
    public static int badgeWidth(android.graphics.Paint paint) {
        return AndroidUtilities.dp(BADGE_GAP_DP) + badgeSize(paint);
    }

    /** Один значок: как его видит клиент. */
    public static class Badge {
        public final int id;
        public final String name;
        public final String description;
        public final String url;
        public final int size;
        public final long updatedAt;

        public Badge(int id, String name, String description, String url, int size, long updatedAt) {
            this.id = id;
            this.name = name == null ? "" : name;
            this.description = description == null ? "" : description;
            this.url = url == null ? "" : url;
            this.size = size;
            this.updatedAt = updatedAt;
        }

        /** Имя файла в кэше: при обновлении картинки меняется вместе с updatedAt. */
        String cacheFileName() {
            return "badge-" + id + "-" + updatedAt + ".png";
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof Badge)) {
                return false;
            }
            final Badge other = (Badge) o;
            return id == other.id
                    && updatedAt == other.updatedAt
                    && TextUtils.equals(name, other.name)
                    && TextUtils.equals(description, other.description)
                    && TextUtils.equals(url, other.url);
        }

        @Override
        public int hashCode() {
            int result = id;
            result = 31 * result + (int) (updatedAt ^ (updatedAt >>> 32));
            result = 31 * result + name.hashCode();
            result = 31 * result + description.hashCode();
            return result;
        }
    }

    private static final Object lock = new Object();
    private static final HashMap<Integer, Badge> badgesById = new HashMap<>();
    private static final HashMap<String, Integer> userBadges = new HashMap<>();
    private static final LruCache<Integer, Bitmap> iconCache = new LruCache<>(ICON_CACHE_SIZE);
    private static final HashSet<Integer> loadingIcons = new HashSet<>();

    private static boolean loaded;
    private static boolean refreshing;
    private static int version;
    private static long lastRefresh;

    /* ============================ Загрузка и кэш ============================ */

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private static File iconDir() {
        final File dir = new File(FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE), ICON_DIR);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    /** Прочитать кэш из настроек. Вызывается при каждом обращении — дёшево. */
    public static void ensureLoaded() {
        synchronized (lock) {
            if (loaded) {
                return;
            }
            loaded = true;
        }
        try {
            final String raw = prefs().getString(PREFS_JSON, "");
            if (raw != null && !raw.isEmpty()) {
                parse(new JSONObject(raw), false);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    /**
     * Разобрать ответ сервера. Возвращает true, если что-то реально изменилось:
     * тогда нужно перерисовать открытые экраны.
     */
    private static boolean parse(JSONObject json, boolean save) {
        final int newVersion = json.optInt("version", 0);
        final HashMap<Integer, Badge> newBadges = new HashMap<>();
        final HashMap<String, Integer> newAssignments = new HashMap<>();

        final JSONArray array = json.optJSONArray("badges");
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                final JSONObject item = array.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                final int id = item.optInt("id", 0);
                if (id <= 0) {
                    continue;
                }
                newBadges.put(id, new Badge(
                        id,
                        item.optString("name", ""),
                        item.optString("description", ""),
                        item.optString("url", ""),
                        item.optInt("size", 0),
                        item.optLong("updated_at", 0)));
            }
        }

        final JSONObject users = json.optJSONObject("users");
        if (users != null) {
            final Iterator<String> keys = users.keys();
            while (keys.hasNext()) {
                final String username = keys.next();
                final int badgeId = users.optInt(username, 0);
                if (!TextUtils.isEmpty(username) && badgeId > 0 && newBadges.containsKey(badgeId)) {
                    newAssignments.put(username.toLowerCase(), badgeId);
                }
            }
        }

        boolean changed;
        synchronized (lock) {
            changed = newVersion != version
                    || !newBadges.equals(badgesById)
                    || !newAssignments.equals(userBadges);
            version = newVersion;
            if (save) {
                // Время сетевого ответа, а не чтения кэша: иначе после каждого
                // запуска приложения список не обновлялся бы ещё 3 часа.
                lastRefresh = System.currentTimeMillis();
            }
            if (changed) {
                badgesById.clear();
                badgesById.putAll(newBadges);
                userBadges.clear();
                userBadges.putAll(newAssignments);
                iconCache.evictAll();
            }
            loaded = true;
        }

        if (save) {
            try {
                prefs().edit().putString(PREFS_JSON, json.toString()).apply();
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
        return changed;
    }

    /** Обновить список, если кэш давно не обновлялся. Вызывается при старте. */
    public static void refreshIfStale() {
        ensureLoaded();
        long last;
        synchronized (lock) {
            last = lastRefresh;
        }
        if (System.currentTimeMillis() - last < REFRESH_INTERVAL_MS) {
            return;
        }
        refresh(false);
    }

    /**
     * Запросить список значков у сервера. Сеть — в фоне, ошибки не показываем:
     * если сервера нет или он старый (без /api/v1/badges), просто живём с кэшем.
     */
    public static void refresh(final boolean force) {
        ensureLoaded();
        final int knownVersion;
        synchronized (lock) {
            if (refreshing) {
                return;
            }
            refreshing = true;
            knownVersion = version;
        }
        Utilities.globalQueue.postRunnable(() -> {
            boolean changed = false;
            try {
                String url = BuildVars.NKGRAM_OTA_URL + "/api/v1/badges";
                if (!force && knownVersion > 0) {
                    url += "?v=" + knownVersion;
                }
                final JSONObject json = new JSONObject(httpGet(url));
                if (json.optBoolean("ok", false)) {
                    if (json.optBoolean("unchanged", false)) {
                        synchronized (lock) {
                            lastRefresh = System.currentTimeMillis();
                        }
                    } else {
                        changed = parse(json, true);
                    }
                }
            } catch (Throwable t) {
                FileLog.e(t);
            } finally {
                synchronized (lock) {
                    refreshing = false;
                }
            }
            if (changed) {
                notifyUiChanged();
            }
        });
    }

    /** Простой GET строкой: список значков небольшой, хватает одного запроса. */
    private static String httpGet(String url) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setRequestProperty("Accept", "application/json");
            final int code = connection.getResponseCode();
            final String body = NkgramOta.readStream(
                    code >= 400 ? connection.getErrorStream() : connection.getInputStream());
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("HTTP " + code);
            }
            return body;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** Перерисовать открытые экраны: список чатов и шапки/профили. */
    private static void notifyUiChanged() {
        AndroidUtilities.runOnUIThread(() -> {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.dialogsNeedReload);
            for (int i = 0; i < UserConfig.MAX_ACCOUNT_COUNT; i++) {
                if (UserConfig.getInstance(i).isClientActivated()) {
                    NotificationCenter.getInstance(i).postNotificationName(
                            NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_NAME);
                }
            }
        });
    }

    /* ============================ Поиск значка ============================ */

    public static ArrayList<Badge> allBadges() {
        ensureLoaded();
        final ArrayList<Badge> result;
        synchronized (lock) {
            result = new ArrayList<>(badgesById.values());
        }
        Collections.sort(result, (a, b) -> a.name.compareToIgnoreCase(b.name));
        return result;
    }

    public static Badge badgeById(int id) {
        ensureLoaded();
        synchronized (lock) {
            return badgesById.get(id);
        }
    }

    public static int version() {
        synchronized (lock) {
            return version;
        }
    }

    /** Значок по username (регистр не важен). */
    public static Badge badgeForUsername(String username) {
        ensureLoaded();
        if (TextUtils.isEmpty(username)) {
            return null;
        }
        synchronized (lock) {
            final Integer badgeId = userBadges.get(username.toLowerCase());
            return badgeId == null ? null : badgesById.get(badgeId);
        }
    }

    /** Значок для пользователя/чата: ищем по его публичному username. */
    public static Badge badgeFor(long dialogId, int account) {
        ensureLoaded();
        if (dialogId == 0) {
            return null;
        }
        try {
            if (dialogId > 0) {
                final TLRPC.User user = MessagesController.getInstance(account).getUser(dialogId);
                return badgeForUsername(UserObject.getPublicUsername(user));
            }
            final TLRPC.Chat chat = MessagesController.getInstance(account).getChat(-dialogId);
            return badgeForUsername(ChatObject.getPublicUsername(chat));
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
    }

    /* ============================ Текст с значком ============================ */

    /**
     * Дописать значок к имени как inline-картинку.
     *
     * ReplacementSpan сам занимает место в тексте, поэтому Layout/StaticLayout
     * резервируют под него ширину, а обрезка «…» работает как обычно. Значит,
     * достаточно подменить строку имени — остальное сделает движок отрисовки
     * текста (список чатов, шапка, профиль, автор сообщения).
     */
    public static CharSequence decorate(CharSequence name, Badge badge, NkgramBadgeSpan[] outSpan) {
        if (outSpan != null) {
            outSpan[0] = null;
        }
        if (badge == null || name == null) {
            return name;
        }
        final SpannableStringBuilder builder;
        if (name instanceof SpannableStringBuilder) {
            builder = (SpannableStringBuilder) name;
        } else {
            builder = new SpannableStringBuilder(name);
        }
        final NkgramBadgeSpan span = new NkgramBadgeSpan(badge);
        final int start = builder.length();
        builder.append('\u00A0');
        builder.setSpan(span, start, builder.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (outSpan != null) {
            outSpan[0] = span;
        }
        return builder;
    }

    public static CharSequence decorate(CharSequence name, Badge badge) {
        return decorate(name, badge, null);
    }

    /* ============================ Иконки ============================ */

    /**
     * Готовая картинка значка или null, если её ещё качают.
     * Клиент рисует картинку в нужный размер сам: с сервера всегда приходит
     * квадратный PNG 128x128 с прозрачностью.
     */
    public static Bitmap icon(Badge badge) {
        if (badge == null) {
            return null;
        }
        final Bitmap cached = iconCache.get(badge.id);
        if (cached != null) {
            return cached;
        }
        boolean request = false;
        synchronized (lock) {
            if (!loadingIcons.contains(badge.id)) {
                loadingIcons.add(badge.id);
                request = true;
            }
        }
        if (request) {
            Utilities.globalQueue.postRunnable(() -> {
                Bitmap loaded = null;
                try {
                    loaded = readIconFromDisk(badge);
                    if (loaded == null && !TextUtils.isEmpty(badge.url)) {
                        downloadIcon(badge);
                        loaded = readIconFromDisk(badge);
                    }
                } catch (Throwable t) {
                    FileLog.e(t);
                }
                synchronized (lock) {
                    loadingIcons.remove(badge.id);
                }
                if (loaded != null) {
                    iconCache.put(badge.id, loaded);
                    notifyUiChanged();
                }
            });
        }
        return iconCache.get(badge.id);
    }

    /** Картинка с диска без сети — для нижнего уведомления по тапу. */
    public static Bitmap iconBlocking(Badge badge) {
        if (badge == null) {
            return null;
        }
        Bitmap bitmap = iconCache.get(badge.id);
        if (bitmap != null) {
            return bitmap;
        }
        try {
            bitmap = readIconFromDisk(badge);
        } catch (Throwable t) {
            FileLog.e(t);
        }
        if (bitmap != null) {
            iconCache.put(badge.id, bitmap);
        }
        return bitmap;
    }

    private static Bitmap readIconFromDisk(Badge badge) {
        final File file = new File(iconDir(), badge.cacheFileName());
        if (!file.exists() || file.length() == 0) {
            return null;
        }
        try {
            return BitmapFactory.decodeFile(file.getAbsolutePath());
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
    }

    private static void downloadIcon(Badge badge) throws Exception {
        HttpURLConnection connection = null;
        File tmp = null;
        try {
            connection = (HttpURLConnection) new URL(badge.url).openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setRequestProperty("Accept", "image/png");
            connection.setRequestProperty("User-Agent", "NKgram/" + BuildVars.BUILD_VERSION_STRING);
            if (connection.getResponseCode() != 200) {
                return;
            }
            tmp = new File(iconDir(), badge.cacheFileName() + ".tmp");
            try (InputStream in = connection.getInputStream();
                 OutputStream out = new FileOutputStream(tmp)) {
                final byte[] buffer = new byte[16 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                out.flush();
            }
            final File target = new File(iconDir(), badge.cacheFileName());
            if (!tmp.renameTo(target)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            } else {
                tmp = null;
            }
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
            if (tmp != null) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
    }

    /* ============================ Нижнее уведомление ============================ */

    /** Большая карточка снизу: что это за значок и что он значит. */
    public static void showInfo(Context context, Badge badge) {
        if (context == null || badge == null) {
            return;
        }
        NkgramBadgeInfoView.show(context, badge);
    }

    /* ============================ Админ-API ============================ */

    public static JSONObject adminBadges(String password) throws Exception {
        return new JSONObject(adminGet("/api/admin/badges", password));
    }

    public static JSONObject adminAssign(String password, String username, int badgeId) throws Exception {
        final JSONObject body = new JSONObject();
        body.put("username", username);
        body.put("badge_id", badgeId);
        return new JSONObject(adminPostJson("/api/admin/badges/assign", password, body));
    }

    public static JSONObject adminUnassign(String password, String username) throws Exception {
        final JSONObject body = new JSONObject();
        body.put("username", username);
        return new JSONObject(adminPostJson("/api/admin/badges/unassign", password, body));
    }

    public static JSONObject adminDelete(String password, int badgeId) throws Exception {
        return new JSONObject(adminPostJson("/api/admin/badge/" + badgeId + "/delete", password, new JSONObject()));
    }

    public static JSONObject adminCreate(String password, String name, String description,
                                         byte[] data, String fileName) throws Exception {
        final String boundary = "----NKgramBadge" + System.currentTimeMillis();
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(BuildVars.NKGRAM_OTA_URL + "/api/admin/badges").openConnection();
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(60000);
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            connection.setRequestProperty("X-Admin-Password", password);

            try (OutputStream out = connection.getOutputStream()) {
                writeField(out, boundary, "name", name);
                writeField(out, boundary, "description", description);
                out.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
                out.write(("Content-Disposition: form-data; name=\"icon\"; filename=\""
                        + safeName(fileName) + "\"\r\n").getBytes("UTF-8"));
                out.write("Content-Type: application/octet-stream\r\n\r\n".getBytes("UTF-8"));
                out.write(data);
                out.write("\r\n".getBytes("UTF-8"));
                out.write(("--" + boundary + "--\r\n").getBytes("UTF-8"));
                out.flush();
            }

            final int code = connection.getResponseCode();
            final String body = NkgramOta.readStream(
                    code >= 400 ? connection.getErrorStream() : connection.getInputStream());
            if (code < 200 || code >= 300) {
                throw new IllegalStateException(describeError(code, body));
            }
            return new JSONObject(body);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static String adminGet(String path, String password) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(BuildVars.NKGRAM_OTA_URL + path).openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("X-Admin-Password", password);
            final int code = connection.getResponseCode();
            final String body = NkgramOta.readStream(
                    code >= 400 ? connection.getErrorStream() : connection.getInputStream());
            if (code < 200 || code >= 300) {
                throw new IllegalStateException(describeError(code, body));
            }
            return body;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static String adminPostJson(String path, String password, JSONObject body) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(BuildVars.NKGRAM_OTA_URL + path).openConnection();
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("X-Admin-Password", password);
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
                connection.disconnect();
            }
        }
    }

    private static String describeError(int code, String body) {
        String message = "";
        try {
            final JSONObject json = new JSONObject(body);
            message = json.optString("error", "");
        } catch (Throwable ignore) {
        }
        return "HTTP " + code + (message.isEmpty() ? "" : ": " + message);
    }

    private static void writeField(OutputStream out, String boundary, String name, String value) throws Exception {
        out.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
        out.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n").getBytes("UTF-8"));
        out.write((value == null ? "" : value).getBytes("UTF-8"));
        out.write("\r\n".getBytes("UTF-8"));
    }

    private static String safeName(String name) {
        return name == null ? "badge.png" : name.replaceAll("[^A-Za-z0-9._-]", "_");
    }
}
