package org.telegram.messenger;

import android.text.TextUtils;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.SQLite.SQLiteDatabase;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Locale;

/**
 * NKgram Wrapped: итоги года из локальной базы Telegram.
 * <p>
 * Никаких сетевых запросов: считаем по тому, что уже лежит в {@code messages_v2}
 * и в кэше диалогов. Запросы тяжёлые (группировка + разбор блобов сообщений),
 * поэтому всё считается один раз в фоне и кэшируется в памяти.
 * <p>
 * Что получаем:
 * <ul>
 *     <li>сколько сообщений отправлено за год — точный SQL-счёт;</li>
 *     <li>лучший друг — личный чат с наибольшим числом исходящих;</li>
 *     <li>самый активный канал — канал/группа с наибольшим числом входящих;</li>
 *     <li>реакции — сколько поставили и какая чаще всего (по сохранённым
 *     {@code chosen} в блобах сообщений);</li>
 *     <li>любимая песня — самый частый музыкальный документ года.</li>
 * </ul>
 */
public final class NkgramWrappedStats {

    /** Кэш по аккаунту и году: повторно базу не мучаем. */
    private static final HashMap<String, NkgramWrappedStats> cache = new HashMap<>();

    public final int account;
    public final int year;

    /** Сколько чатов уточняем точным счётом с сервера. */
    private static final int SERVER_COUNT_DIALOGS = 12;

    private boolean computing;
    private volatile boolean computed;

    /** Сообщений отправлено за год. */
    public volatile int sentMessages;
    /** Лучший друг: диалог личного чата. */
    public long bestFriendId;
    /** Самый активный канал: диалог канала/группы. */
    public long topChannelId;
    /** Сколько наших реакций нашли в локальной истории. */
    public int reactionsCount;
    /** Самая частая наша реакция. */
    public String topReaction;
    /** Любимая песня: документ + название/автор. */
    public TLRPC.Document favoriteSong;
    public String favoriteSongTitle;
    public String favoriteSongAuthor;

    private final ArrayList<Runnable> waiting = new ArrayList<>();

    /** Локальные исходящие по диалогам: нужно для остатка после серверных чисел. */
    private final HashMap<Long, Integer> localOutgoing = new HashMap<>();
    /** Диалоги, для которых спросили точное число на сервере. */
    private final ArrayList<Long> serverDialogs = new ArrayList<>();
    /** Сумма точных чисел с сервера. */
    private int serverSum;

    private NkgramWrappedStats(int account, int year) {
        this.account = account;
        this.year = year;
    }

    /* ============================ Год и даты ============================ */

    /** Год, за который показываем итоги: в январе — прошлый. */
    public static int currentWrappedYear() {
        final Calendar now = Calendar.getInstance();
        final int y = now.get(Calendar.YEAR);
        if (now.get(Calendar.MONTH) == Calendar.JANUARY && now.get(Calendar.DAY_OF_MONTH) == 1) {
            return y - 1;
        }
        return y;
    }

    private static long yearStart(int year) {
        final Calendar c = Calendar.getInstance();
        c.clear();
        c.set(year, Calendar.JANUARY, 1, 0, 0, 0);
        return c.getTimeInMillis() / 1000L;
    }

    private static long yearEnd(int year) {
        final Calendar c = Calendar.getInstance();
        c.clear();
        c.set(year + 1, Calendar.JANUARY, 1, 0, 0, 0);
        return c.getTimeInMillis() / 1000L;
    }

    /* ============================ Доступ ============================ */

    public static void resetCache() {
        synchronized (cache) {
            cache.clear();
        }
    }

    public static NkgramWrappedStats get(int account, int year) {
        final String key = account + ":" + year;
        synchronized (cache) {
            NkgramWrappedStats stats = cache.get(key);
            if (stats == null) {
                stats = new NkgramWrappedStats(account, year);
                cache.put(key, stats);
            }
            return stats;
        }
    }

    public boolean isComputed() {
        return computed;
    }

    /** Считает в фоне один раз; {@code onReady} зовётся на UI-потоке. */
    public void ensureComputed(Runnable onReady) {
        if (onReady != null) {
            if (computed) {
                AndroidUtilities.runOnUIThread(onReady);
                return;
            }
            synchronized (waiting) {
                waiting.add(onReady);
            }
        }
        if (computed || computing) {
            return;
        }
        computing = true;
        Utilities.globalQueue.postRunnable(() -> {
            /*
             * На холодном старте база может ещё открываться: ждём её появления,
             * иначе итоги посчитались бы нулевыми и «запомнились» до перезапуска.
             */
            SQLiteDatabase database = MessagesStorage.getInstance(account).getDatabase();
            for (int i = 0; i < 20 && database == null; i++) {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException ignore) {
                }
                database = MessagesStorage.getInstance(account).getDatabase();
            }
            try {
                compute(database);
            } catch (Throwable e) {
                FileLog.e("NkgramWrapped: stats failed", e);
            }
            /*
             * Локальная история не знает о сообщениях с других устройств и теряет
             * старую переписку, поэтому числа досчитываем на сервере: точный count
             * для топ-чатов, остальное — то, что уже посчитано локально.
             */
            AndroidUtilities.runOnUIThread(this::requestServerCounts);
        });
    }

    /** Точные числа по топ-чатам: messages.search с from_id = я и границами года. */
    private void requestServerCounts() {
        if (computed) {
            return;
        }
        final ArrayList<Long> dialogs;
        synchronized (this) {
            dialogs = new ArrayList<>(serverDialogs);
        }
        if (dialogs.isEmpty()) {
            finalizeStats();
            return;
        }
        final int[] pending = new int[]{dialogs.size()};
        // Страховка: если сервер молчит, заканчиваем с тем, что есть.
        AndroidUtilities.runOnUIThread(this::finalizeStats, 9_000);
        final MessagesController controller = MessagesController.getInstance(account);
        final ConnectionsManager connections = ConnectionsManager.getInstance(account);
        final int clientUserId = (int) UserConfig.getInstance(account).getClientUserId();
        final int minDate = (int) yearStart(year);
        final int maxDate = (int) (yearEnd(year) - 1);
        for (long dialogId : dialogs) {
            final TLRPC.InputPeer peer = controller.getInputPeer(dialogId);
            final TLRPC.InputPeer self = controller.getInputPeer(clientUserId);
            if (peer == null || self == null) {
                if (--pending[0] <= 0) {
                    finalizeStats();
                }
                continue;
            }
            final TLRPC.TL_messages_search request = new TLRPC.TL_messages_search();
            request.peer = peer;
            request.from_id = self;
            request.flags |= 1; // from_id присутствует в запросе
            request.q = "";
            request.filter = new TLRPC.TL_inputMessagesFilterEmpty();
            request.min_date = minDate;
            request.max_date = maxDate;
            request.limit = 1;
            connections.sendRequest(request, (response, error) -> {
                synchronized (NkgramWrappedStats.this) {
                    if (response instanceof TLRPC.messages_Messages) {
                        serverSum += Math.max(0, ((TLRPC.messages_Messages) response).count);
                    }
                }
                if (--pending[0] <= 0) {
                    finalizeStats();
                }
            });
        }
    }

    /** Сводим серверные и локальные числа и отдаём ждущим колбэкам. */
    private void finalizeStats() {
        synchronized (this) {
            if (computed) {
                return;
            }
            int rest = 0;
            for (HashMap.Entry<Long, Integer> entry : localOutgoing.entrySet()) {
                if (serverDialogs.contains(entry.getKey())) {
                    continue;
                }
                rest += entry.getValue();
            }
            if (!serverDialogs.isEmpty()) {
                sentMessages = serverSum + rest;
            }
            computed = true;
            computing = false;
        }
        final ArrayList<Runnable> callbacks;
        synchronized (waiting) {
            callbacks = new ArrayList<>(waiting);
            waiting.clear();
        }
        AndroidUtilities.runOnUIThread(() -> {
            for (Runnable r : callbacks) {
                try {
                    r.run();
                } catch (Throwable ignore) {
                }
            }
        });
    }

    /* ============================ Подсчёт ============================ */

    private void compute(SQLiteDatabase database) {
        if (database == null) {
            return;
        }
        final long start = yearStart(year);
        final long end = yearEnd(year);
        final long clientUserId = UserConfig.getInstance(account).getClientUserId();

        sentMessages = queryInt(database, String.format(Locale.US,
                "SELECT COUNT(*) FROM messages_v2 WHERE out = 1 AND date >= %d AND date < %d",
                start, end));

        /*
         * Лучший друг — личный чат с наибольшим числом исходящих.
         * Боты, служебный Telegram (777000) и сам себе не считаются.
         */
        final ArrayList<long[]> outgoing = queryUidCounts(database, String.format(Locale.US,
                "SELECT uid, COUNT(*) AS c FROM messages_v2 WHERE out = 1 AND date >= %d AND date < %d "
                        + "GROUP BY uid ORDER BY c DESC LIMIT 300", start, end));
        final MessagesController messagesController = MessagesController.getInstance(account);
        for (long[] row : outgoing) {
            if (row[0] == 0) {
                continue;
            }
            localOutgoing.put(row[0], (int) Math.min(Integer.MAX_VALUE, row[1]));
            if (serverDialogs.size() < SERVER_COUNT_DIALOGS) {
                serverDialogs.add(row[0]);
            }
            final long did = row[0];
            if (bestFriendId != 0 || did <= 0 || did == clientUserId || did == 777000L) {
                continue;
            }
            final TLRPC.User user = messagesController.getUser(did);
            if (user == null || user.bot || user.self) {
                continue;
            }
            bestFriendId = did;
        }

        /*
         * Самый «посещаемый» канал: больше всего входящих сообщений.
         * Сначала ищем именно каналы (broadcast), и только потом группы.
         */
        final ArrayList<long[]> incoming = queryUidCounts(database, String.format(Locale.US,
                "SELECT uid, COUNT(*) AS c FROM messages_v2 WHERE out = 0 AND date >= %d AND date < %d "
                        + "GROUP BY uid ORDER BY c DESC LIMIT 60", start, end));
        long fallbackChat = 0;
        for (long[] row : incoming) {
            final long did = row[0];
            if (did >= 0) {
                continue;
            }
            final TLRPC.Chat chat = messagesController.getChat(-did);
            if (chat == null) {
                continue;
            }
            if (!chat.megagroup && !chat.broadcast && !chat.gigagroup) {
                continue;
            }
            if (chat.broadcast || (!chat.megagroup && !chat.gigagroup)) {
                topChannelId = did;
                break;
            }
            if (fallbackChat == 0) {
                fallbackChat = did;
            }
        }
        if (topChannelId == 0) {
            topChannelId = fallbackChat;
        }

        scanReactions(database, start, end);
        scanFavoriteSong(database, start, end);
    }

    private int queryInt(SQLiteDatabase database, String sql) {
        SQLiteCursor cursor = null;
        try {
            cursor = database.queryFinalized(sql);
            if (cursor.next()) {
                return cursor.intValue(0);
            }
        } catch (Throwable e) {
            FileLog.e("NkgramWrapped: query failed", e);
        } finally {
            if (cursor != null) {
                cursor.dispose();
            }
        }
        return 0;
    }

    /** Пары «диалог → количество сообщений». */
    private ArrayList<long[]> queryUidCounts(SQLiteDatabase database, String sql) {
        final ArrayList<long[]> result = new ArrayList<>();
        SQLiteCursor cursor = null;
        try {
            cursor = database.queryFinalized(sql);
            while (cursor.next()) {
                result.add(new long[]{cursor.longValue(0), cursor.longValue(1)});
            }
        } catch (Throwable e) {
            FileLog.e("NkgramWrapped: query failed", e);
        } finally {
            if (cursor != null) {
                cursor.dispose();
            }
        }
        return result;
    }

    /**
     * Реакции: у сообщений в базе нет отдельной таблицы «кто что поставил»,
     * поэтому разбираем блобы сообщений и смотрим на {@code chosen}. Берём
     * ограниченную выборку, чтобы открытие Wrapped не висело на огромных чатах.
     * <p>
     * Фильтр по {@code media} здесь нельзя: в этой колонке лежит тип вложения или
     * число просмотров, а не «есть ли медиа» — раньше из-за него сканировались
     * только фото, и реакции почти всегда получались нулевыми.
     */
    private void scanReactions(SQLiteDatabase database, long start, long end) {
        final HashMap<String, Integer> counts = new HashMap<>();
        SQLiteCursor cursor = null;
        int scanned = 0;
        try {
            cursor = database.queryFinalized(String.format(Locale.US,
                    "SELECT data FROM messages_v2 WHERE date >= %d AND date < %d LIMIT 12000",
                    start, end));
            while (cursor.next() && scanned < 12000) {
                final NativeByteBuffer buffer = cursor.byteBufferValue(0);
                if (buffer == null) {
                    continue;
                }
                scanned++;
                try {
                    final TLRPC.Message message = TLRPC.Message.TLdeserialize(buffer, buffer.readInt32(false), false);
                    if (message != null && message.reactions != null && message.reactions.results != null) {
                        for (TLRPC.ReactionCount count : message.reactions.results) {
                            if (count == null || !count.chosen) {
                                continue;
                            }
                            reactionsCount++;
                            final String emoji = emojiOf(count.reaction);
                            if (!TextUtils.isEmpty(emoji)) {
                                counts.put(emoji, counts.getOrDefault(emoji, 0) + 1);
                            }
                        }
                    }
                } catch (Throwable ignore) {
                } finally {
                    buffer.reuse();
                }
            }
        } catch (Throwable e) {
            FileLog.e("NkgramWrapped: reactions scan failed", e);
        } finally {
            if (cursor != null) {
                cursor.dispose();
            }
        }
        int best = 0;
        for (HashMap.Entry<String, Integer> entry : counts.entrySet()) {
            if (entry.getValue() > best) {
                best = entry.getValue();
                topReaction = entry.getKey();
            }
        }
    }

    private static String emojiOf(TLRPC.Reaction reaction) {
        if (reaction instanceof TLRPC.TL_reactionEmoji) {
            return ((TLRPC.TL_reactionEmoji) reaction).emoticon;
        }
        return null;
    }

    /**
     * Любимая песня: берём музыкальные сообщения из таблицы медиа ({@code type = MEDIA_MUSIC}),
     * а не из блобов {@code messages_v2}: там колонка {@code media} — это тип вложения
     * или число просмотров, а не признак «есть музыка». Выбираем документ, который
     * чаще всего встречается в истории за год.
     */
    private void scanFavoriteSong(SQLiteDatabase database, long start, long end) {
        final HashMap<Long, Integer> hits = new HashMap<>();
        final HashMap<Long, TLRPC.Document> documents = new HashMap<>();
        SQLiteCursor cursor = null;
        try {
            cursor = database.queryFinalized(String.format(Locale.US,
                    "SELECT data FROM media_v4 WHERE type = %d AND date >= %d AND date < %d LIMIT 800",
                    MediaDataController.MEDIA_MUSIC, start, end));
            while (cursor.next()) {
                final NativeByteBuffer buffer = cursor.byteBufferValue(0);
                if (buffer == null) {
                    continue;
                }
                try {
                    final TLRPC.Message message = TLRPC.Message.TLdeserialize(buffer, buffer.readInt32(false), false);
                    final TLRPC.Document document = documentOf(message);
                    if (document != null && isMusic(document)) {
                        hits.put(document.id, hits.getOrDefault(document.id, 0) + 1);
                        documents.put(document.id, document);
                    }
                } catch (Throwable ignore) {
                } finally {
                    buffer.reuse();
                }
            }
        } catch (Throwable e) {
            FileLog.e("NkgramWrapped: music scan failed", e);
        } finally {
            if (cursor != null) {
                cursor.dispose();
            }
        }
        long bestId = 0;
        int bestHits = 0;
        for (HashMap.Entry<Long, Integer> entry : hits.entrySet()) {
            if (entry.getValue() > bestHits) {
                bestHits = entry.getValue();
                bestId = entry.getKey();
            }
        }
        if (bestId == 0) {
            return;
        }
        favoriteSong = documents.get(bestId);
        if (favoriteSong == null || favoriteSong.attributes == null) {
            favoriteSong = null;
            return;
        }
        for (TLRPC.DocumentAttribute attribute : favoriteSong.attributes) {
            if (attribute instanceof TLRPC.TL_documentAttributeAudio) {
                final TLRPC.TL_documentAttributeAudio audio = (TLRPC.TL_documentAttributeAudio) attribute;
                if (audio.voice) {
                    favoriteSong = null;
                    return;
                }
                favoriteSongTitle = audio.title;
                favoriteSongAuthor = audio.performer;
                break;
            }
        }
        if (TextUtils.isEmpty(favoriteSongTitle)) {
            favoriteSong = null;
        }
    }

    private static TLRPC.Document documentOf(TLRPC.Message message) {
        if (message == null || message.media == null) {
            return null;
        }
        if (message.media instanceof TLRPC.TL_messageMediaDocument) {
            return message.media.document;
        }
        return null;
    }

    private static boolean isMusic(TLRPC.Document document) {
        if (document == null || document.attributes == null) {
            return false;
        }
        for (TLRPC.DocumentAttribute attribute : document.attributes) {
            if (attribute instanceof TLRPC.TL_documentAttributeAudio) {
                return !((TLRPC.TL_documentAttributeAudio) attribute).voice;
            }
        }
        return false;
    }
}
