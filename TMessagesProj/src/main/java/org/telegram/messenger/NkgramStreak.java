package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;
import org.telegram.tgnet.TLRPC;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * NKgram: streak ("flame") between two users.
 *
 * Server is authoritative: it knows which users run NKgram (nk_users), which pairs
 * have a streak and whether both sides wrote today (UTC day). The client only reports
 * "I sent a message to this user" and asks for pair statuses, caching the last answer
 * for offline display.
 */
public final class NkgramStreak {

    public static final String KEY_ENABLED = "nkgram_streak_enabled";
    private static final String PREFS = "nkgram_streak";
    private static final long CACHE_TTL_MS = 60_000L;
    private static final String KEY_DEVICE = "device";
    private static final String KEY_TOKEN = "token";
    private static final String KEY_CACHE = "cache";

    public static final class Status {
        public final boolean nkgram;
        public final int count;
        public final boolean extendedToday;

        public Status(boolean nkgram, int count, boolean extendedToday) {
            this.nkgram = nkgram;
            this.count = count;
            this.extendedToday = extendedToday;
        }
    }

    private static final HashMap<Long, Status> cache = new HashMap<>();
    private static final HashMap<Long, Long> fetchedAt = new HashMap<>();
    private static final HashSet<Long> pending = new HashSet<>();
    private static final Object LOCK = new Object();
    private static final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "nkgram-streak");
        t.setDaemon(true);
        return t;
    });
    private static boolean flushScheduled;
    private static boolean cacheLoaded;

    private NkgramStreak() {
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled() {
        try {
            return MessagesController.getGlobalMainSettings().getBoolean(KEY_ENABLED, true);
        } catch (Throwable t) {
            return true;
        }
    }

    private static void ensureCacheLoaded() {
        if (cacheLoaded) {
            return;
        }
        cacheLoaded = true;
        try {
            String raw = prefs().getString(KEY_CACHE, null);
            if (raw == null || raw.isEmpty()) {
                return;
            }
            JSONObject root = new JSONObject(raw);
            Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                try {
                    long id = Long.parseLong(k);
                    JSONObject o = root.getJSONObject(k);
                    cache.put(id, new Status(o.optBoolean("n", false), o.optInt("c", 0), o.optBoolean("e", false)));
                } catch (Throwable ignore) {
                }
            }
        } catch (Throwable ignore) {
        }
    }

    private static void persistCache() {
        try {
            JSONObject root = new JSONObject();
            synchronized (LOCK) {
                for (HashMap.Entry<Long, Status> e : cache.entrySet()) {
                    JSONObject o = new JSONObject();
                    o.put("n", e.getValue().nkgram);
                    o.put("c", e.getValue().count);
                    o.put("e", e.getValue().extendedToday);
                    root.put(String.valueOf(e.getKey()), o);
                }
            }
            prefs().edit().putString(KEY_CACHE, root.toString()).apply();
        } catch (Throwable ignore) {
        }
    }

    /** User dialog eligible for the flame (positive id, real user, not a bot, not self). */
    public static boolean isEligible(int account, long dialogId) {
        if (dialogId <= 0 || !isEnabled()) {
            return false;
        }
        long self = UserConfig.getInstance(account).getClientUserId();
        if (self > 0 && dialogId == self) {
            return false;
        }
        TLRPC.User user = MessagesController.getInstance(account).getUser(dialogId);
        return user != null && !user.bot && user.id > 0;
    }

    /** Cached status for a dialog and (throttled) request to refresh it. */
    public static Status statusFor(int account, long dialogId) {
        if (!isEligible(account, dialogId)) {
            return null;
        }
        synchronized (LOCK) {
            ensureCacheLoaded();
            Status s = cache.get(dialogId);
            Long at = fetchedAt.get(dialogId);
            if (at == null || System.currentTimeMillis() - at > CACHE_TTL_MS) {
                requestLocked(account, dialogId);
            }
            return s;
        }
    }

    public static Status getCached(int account, long dialogId) {
        synchronized (LOCK) {
            ensureCacheLoaded();
            return cache.get(dialogId);
        }
    }

    private static void requestLocked(int account, long dialogId) {
        if (pending.add(dialogId) && !flushScheduled) {
            flushScheduled = true;
            ApplicationLoader.applicationHandler.postDelayed(NkgramStreak::flushPending, 350);
        }
    }

    private static void flushPending() {
        ArrayList<Long> ids;
        synchronized (LOCK) {
            flushScheduled = false;
            if (pending.isEmpty()) {
                return;
            }
            ids = new ArrayList<>(pending);
            pending.clear();
        }
        final int account = UserConfig.selectedAccount;
        postSync(account, ids);
    }

    /** Report that I sent a message to this user (private chat). */
    public static void reportActivity(final int account, final long peer) {
        if (peer <= 0 || !isEnabled()) {
            return;
        }
        executor.execute(() -> {
            try {
                if (!ensureAuth()) {
                    return;
                }
                long self = UserConfig.getInstance(account).getClientUserId();
                if (self <= 0 || self == peer) {
                    return;
                }
                JSONObject body = new JSONObject();
                body.put("user_id", self);
                body.put("friend_id", peer);
                String resp = httpPost("/api/v1/streak/activity", body.toString());
                if (resp != null) {
                    JSONObject o = new JSONObject(resp).optJSONObject("status");
                    if (o != null) {
                        updateCache(peer, o);
                        persistCache();
                        notifyUi(account);
                    }
                }
            } catch (Throwable ignore) {
            }
        });
    }

    /** Register this install on the server so friends see "uses NKgram". */
    public static void onAppStart() {
        executor.execute(() -> {
            for (int attempt = 0; attempt < 6; attempt++) {
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException ignored) {
                    return;
                }
                int account = UserConfig.selectedAccount;
                if (account >= 0 && account < UserConfig.MAX_ACCOUNT_COUNT
                        && UserConfig.getInstance(account).getClientUserId() > 0) {
                    postSync(account, new ArrayList<>());
                    return;
                }
            }
        });
    }

    private static void postSync(int account, ArrayList<Long> ids) {
        if (account < 0 || account >= UserConfig.MAX_ACCOUNT_COUNT) {
            return;
        }
        final long self = UserConfig.getInstance(account).getClientUserId();
        if (self <= 0) {
            return;
        }
        final ArrayList<Long> friendIds = new ArrayList<>(ids);
        executor.execute(() -> {
            try {
                if (!ensureAuth()) {
                    return;
                }
                JSONObject body = new JSONObject();
                body.put("user_id", self);
                body.put("opt_out", !isEnabled());
                org.json.JSONArray arr = new org.json.JSONArray();
                for (Long id : friendIds) {
                    arr.put(id);
                }
                body.put("friend_ids", arr);
                String resp = httpPost("/api/v1/streak/sync", body.toString());
                if (resp == null) {
                    return;
                }
                JSONObject statuses = new JSONObject(resp).optJSONObject("statuses");
                if (statuses != null) {
                    Iterator<String> keys = statuses.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        try {
                            updateCache(Long.parseLong(k), statuses.getJSONObject(k));
                        } catch (Throwable ignore) {
                        }
                    }
                    persistCache();
                    notifyUi(account);
                }
            } catch (Throwable ignore) {
            }
        });
    }

    private static void updateCache(long friendId, JSONObject o) {
        Status s = new Status(o.optBoolean("nkgram", false), o.optInt("count", 0), o.optBoolean("extended_today", false));
        synchronized (LOCK) {
            cache.put(friendId, s);
            fetchedAt.put(friendId, System.currentTimeMillis());
        }
    }

    private static void notifyUi(final int account) {
        if (account < 0 || account >= UserConfig.MAX_ACCOUNT_COUNT) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            try {
                NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_NAME);
            } catch (Throwable ignore) {
            }
        });
    }

    private static boolean ensureAuth() {
        try {
            SharedPreferences p = prefs();
            String device = p.getString(KEY_DEVICE, null);
            if (device == null) {
                device = UUID.randomUUID().toString();
                p.edit().putString(KEY_DEVICE, device).apply();
            }
            String token = p.getString(KEY_TOKEN, null);
            if (token != null && !token.isEmpty()) {
                return true;
            }
            JSONObject body = new JSONObject();
            body.put("device", device);
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(BuildVars.NKGRAM_OTA_URL + "/api/v1/device").openConnection();
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(15000);
                connection.setRequestMethod("POST");
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setDoOutput(true);
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = connection.getOutputStream()) {
                    os.write(bytes);
                }
                if (connection.getResponseCode() / 100 == 2) {
                    String resp = readAll(connection.getInputStream());
                    JSONObject o = new JSONObject(resp);
                    token = o.optString("token", "");
                    if (!token.isEmpty()) {
                        p.edit().putString(KEY_TOKEN, token).apply();
                        return true;
                    }
                }
            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }
        } catch (Throwable ignore) {
        }
        return false;
    }

    private static String httpPost(String path, String json) throws Exception {
        HttpURLConnection connection = null;
        try {
            SharedPreferences p = prefs();
            connection = (HttpURLConnection) new URL(BuildVars.NKGRAM_OTA_URL + path).openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(15000);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("X-NK-Device", p.getString(KEY_DEVICE, ""));
            connection.setRequestProperty("X-NK-Token", p.getString(KEY_TOKEN, ""));
            connection.setDoOutput(true);
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = connection.getOutputStream()) {
                os.write(bytes);
            }
            if (connection.getResponseCode() / 100 != 2) {
                return null;
            }
            return readAll(connection.getInputStream());
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static String readAll(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }
}
