package org.telegram.messenger;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * NKgram: постоянный архив удалённых сообщений.
 * <p>
 * Раньше мод хранил только набор {@code message_id} в {@link SharedPreferences}. Этого хватало,
 * чтобы вернуть метку «удалено» после перезапуска, но не хватало главного: если Telegram
 * физически вычищал строку из {@code messages_v2} (очистка истории, удаление у собеседника,
 * очистка кэша), от сообщения не оставалось ничего. Теперь при удалении мы складываем
 * полноценный снимок в отдельную SQLite-базу {@code nkgram_deleted.db}:
 * <ul>
 *     <li>сериализованный {@link TLRPC.Message} — текст, entities, медиа, forwarded, reply,
 *     реакции, дата и отправитель восстанавливаются один в один;</li>
 *     <li>денормализованные колонки ({@code dialog_id}, {@code message_id}, {@code date},
 *     {@code from_id}, {@code text}) — чтобы архив можно было искать и показывать списком
 *     без десериализации каждого blob;</li>
 *     <li>best-effort копия медиафайла в {@code files/nkgram_deleted_media} — оригинал
 *     в кэше Telegram может быть удалён, а копия останется.</li>
 * </ul>
 * <p>
 * База намеренно отдельная, а не таблица внутри {@code cache4.db}: схема Telegram-базы
 * меняется от версии к версии, а архив должен переживать обновления приложения и очистку
 * кэша. Все записи идут только из storage-потока ({@link MessagesStorage}), чтение —
 * из фонового исполнителя, поэтому главный поток не блокируется.
 */
public final class NkgramDeletedStore {

    /* ============================ Настройки ============================ */

    public static final String KEY_KEEP_DELETED = "nkgram_save_deleted";

    private static final String PREFIX = "nkgram_deleted_ids_";
    private static final String ARCHIVE_DB = "nkgram_deleted.db";
    private static final String ARCHIVE_DIR = "nkgram_deleted_media";
    private static final String TABLE = "deleted_messages";
    /** Больше этого файла не копируем: архив не должен раздувать хранилище. */
    private static final long MAX_MEDIA_COPY = 64L * 1024L * 1024L;
    private static final int ARCHIVE_SCHEMA = 2;

    /** Кэш наборов id по диалогам, чтобы не дёргать SharedPreferences на каждый пузырь. */
    private static final HashMap<String, HashSet<String>> cache = new HashMap<>();

    /** Копирование медиа — отдельно от storage-потока: диск не должен тормозить удаление. */
    private static final ExecutorService mediaExecutor = Executors.newSingleThreadExecutor(r -> {
        final Thread thread = new Thread(r, "nkgram-deleted-media");
        thread.setDaemon(true);
        return thread;
    });

    private static volatile SQLiteDatabase database;
    private static final Object DB_LOCK = new Object();

    private NkgramDeletedStore() {
    }

    private static SharedPreferences prefs() {
        return MessagesController.getGlobalMainSettings();
    }

    /* ============================ Флаги ============================ */

    /** Сохранение удалённых включено. Настройка читается из prefs, поле SharedConfig — зеркало. */
    public static boolean isKeepingDeleted() {
        return prefs().getBoolean(KEY_KEEP_DELETED, SharedConfig.nkgram_save_deleted);
    }

    /** Единая точка переключения: обновляет и prefs, и зеркало в {@link SharedConfig}. */
    public static void setKeepingDeleted(boolean enabled) {
        SharedConfig.nkgram_save_deleted = enabled;
        prefs().edit().putBoolean(KEY_KEEP_DELETED, enabled).apply();
    }

    /* ============================ Метки «удалено» ============================ */

    private static String key(int account, long dialogId) {
        return PREFIX + account + "_" + dialogId;
    }

    /** Быстрая проверка для {@code ChatMessageCell}: архивный id уже в памяти/prefs. */
    public static synchronized boolean isDeleted(long dialogId, int messageId) {
        return isDeleted(UserConfig.selectedAccount, dialogId, messageId);
    }

    public static synchronized boolean isDeleted(int account, long dialogId, int messageId) {
        if (dialogId == 0 || messageId == 0 || !isKeepingDeleted()) {
            return false;
        }
        return idsFor(account, dialogId).contains(Integer.toString(messageId));
    }

    /** Совместимый со старым кодом вызов: аккаунт берём текущий. */
    public static void markDeleted(long dialogId, ArrayList<Integer> messageIds) {
        markDeleted(UserConfig.selectedAccount, dialogId, messageIds);
    }

    public static synchronized void markDeleted(int account, long dialogId, ArrayList<Integer> messageIds) {
        if (dialogId == 0 || messageIds == null || messageIds.isEmpty()) {
            return;
        }
        final HashSet<String> ids = idsFor(account, dialogId);
        boolean changed = false;
        for (int i = 0; i < messageIds.size(); i++) {
            final Integer id = messageIds.get(i);
            if (id != null && id != 0) {
                changed |= ids.add(Integer.toString(id));
            }
        }
        if (changed) {
            prefs().edit().putStringSet(key(account, dialogId), new HashSet<>(ids)).apply();
        }
    }

    public static void markDeleted(long dialogId, int messageId) {
        markDeleted(UserConfig.selectedAccount, dialogId, messageId);
    }

    public static synchronized void markDeleted(int account, long dialogId, int messageId) {
        if (dialogId == 0 || messageId == 0) {
            return;
        }
        final HashSet<String> ids = idsFor(account, dialogId);
        if (ids.add(Integer.toString(messageId))) {
            prefs().edit().putStringSet(key(account, dialogId), new HashSet<>(ids)).apply();
        }
    }

    /** Забыть все метки и очистить архив (выключение «Сохранять удалённые»). */
    public static synchronized void clear() {
        final SharedPreferences prefs = prefs();
        final SharedPreferences.Editor editor = prefs.edit();
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith(PREFIX)) {
                editor.remove(key);
            }
        }
        editor.apply();
        cache.clear();
        clearArchiveDatabase();
    }

    private static HashSet<String> idsFor(int account, long dialogId) {
        final String cacheKey = account + "_" + dialogId;
        HashSet<String> ids = cache.get(cacheKey);
        if (ids != null) {
            return ids;
        }
        ids = new HashSet<>();
        final Set<String> stored = prefs().getStringSet(key(account, dialogId), null);
        if (stored != null) {
            ids.addAll(stored);
        } else {
            // Миграция со старого формата (без аккаунта): один раз переносим id.
            final Set<String> legacy = prefs().getStringSet(PREFIX + dialogId, null);
            if (legacy != null) {
                ids.addAll(legacy);
                prefs().edit().putStringSet(key(account, dialogId), new HashSet<>(ids)).apply();
            }
        }
        cache.put(cacheKey, ids);
        return ids;
    }

    /* ============================ Запись архива ============================ */

    /**
     * Сохранить одно сообщение перед физическим удалением из базы Telegram.
     * Вызывается из storage-потока {@link MessagesStorage}, где уже есть готовый
     * {@link TLRPC.Message}, прочитанный из {@code messages_v2}.
     */
    public static void archiveMessage(int account, long dialogId, TLRPC.Message message, int topicId) {
        if (message == null || dialogId == 0 || !isKeepingDeleted()) {
            return;
        }
        try {
            final SQLiteDatabase db = database();
            if (db == null) {
                return;
            }
            final ContentValues values = buildValues(account, dialogId, message, topicId);
            if (values == null) {
                return;
            }
            db.insertWithOnConflict(TABLE, null, values, SQLiteDatabase.CONFLICT_IGNORE);
            // Метка для ChatMessageCell: архивный id должен рисоваться как удалённый
            // даже после того, как строка исчезнет из messages_v2.
            markDeleted(account, dialogId, message.id);
            scheduleMediaCopy(account, dialogId, message);
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static void archiveMessages(int account, long dialogId, ArrayList<TLRPC.Message> messages, int topicId) {
        if (messages == null || messages.isEmpty() || dialogId == 0 || !isKeepingDeleted()) {
            return;
        }
        final SQLiteDatabase db = database();
        if (db == null) {
            return;
        }
        db.beginTransaction();
        try {
            for (int i = 0, n = messages.size(); i < n; i++) {
                final TLRPC.Message message = messages.get(i);
                final ContentValues values = buildValues(account, dialogId, message, topicId);
                if (values != null) {
                    db.insertWithOnConflict(TABLE, null, values, SQLiteDatabase.CONFLICT_IGNORE);
                    markDeleted(account, dialogId, message.id);
                    scheduleMediaCopy(account, dialogId, message);
                }
            }
            db.setTransactionSuccessful();
        } catch (Throwable t) {
            FileLog.e(t);
        } finally {
            try {
                db.endTransaction();
            } catch (Throwable ignore) {
            }
        }
    }

    private static ContentValues buildValues(int account, long dialogId, TLRPC.Message message, int topicId) {
        if (message == null || message.id == 0) {
            return null;
        }
        final byte[] blob = serialize(message);
        if (blob == null) {
            return null;
        }
        final TLRPC.MessageMedia media = MessageObject.getMedia(message);
        final boolean hasMedia = media != null && !(media instanceof TLRPC.TL_messageMediaEmpty)
                && !(media instanceof TLRPC.TL_messageMediaWebPage);
        final int mediaKind = mediaKind(media);
        // В Telegram подпись медиа уже лежит в message.message; у базового MessageMedia
        // поля caption нет, поэтому отдельная ветка не нужна.
        final String text = message.message != null ? message.message : "";
        final long fromId = message.from_id != null
                ? DialogObject.getPeerDialogId(message.from_id)
                : (message.out ? account : DialogObject.getPeerDialogId(message.peer_id));

        final ContentValues values = new ContentValues();
        values.put("account", account);
        values.put("dialog_id", dialogId);
        values.put("message_id", message.id);
        values.put("topic_id", topicId);
        values.put("date", message.date);
        values.put("deleted_at", System.currentTimeMillis() / 1000L);
        values.put("from_id", fromId);
        values.put("out", message.out ? 1 : 0);
        values.put("text", text);
        values.put("has_media", hasMedia ? 1 : 0);
        values.put("media_kind", mediaKind);
        // Флаг хранится явно: запись в архиве всегда означает «сообщение удалено»,
        // но колонка нужна, чтобы его можно было восстановить и проверить без
        // повторного вывода из наличия строки в messages_v2.
        values.put("deleted", 1);
        values.put("message", blob);
        return values;
    }

    private static byte[] serialize(TLRPC.Message message) {
        SerializedData data = null;
        try {
            data = new SerializedData(message.getObjectSize() + 4);
            // Constructor нужен, чтобы архив пережил обновление слоя: читаем тем же
            // TL_message.TLdeserialize, которым Telegram читает messages_v2.
            data.writeInt32(TLRPC.TL_message.constructor);
            message.serializeToStream(data);
            return data.toByteArray();
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        } finally {
            if (data != null) {
                data.cleanup();
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static int mediaKind(TLRPC.MessageMedia media) {
        if (media instanceof TLRPC.TL_messageMediaPhoto) {
            return 1;
        }
        if (media instanceof TLRPC.TL_messageMediaDocument) {
            if (media.document instanceof TLRPC.TL_document) {
                if (MessageObject.isVideoDocument(media.document)) {
                    return 3;
                }
                if (MessageObject.isVoiceDocument(media.document)) {
                    return 4;
                }
                if (MessageObject.isMusicDocument(media.document)) {
                    return 5;
                }
            }
            return 2;
        }
        if (media instanceof TLRPC.TL_messageMediaGeo || media instanceof TLRPC.TL_messageMediaGeoLive) {
            return 6;
        }
        if (media instanceof TLRPC.TL_messageMediaContact) {
            return 7;
        }
        return 0;
    }

    /* ============================ Чтение архива ============================ */

    /** Один архивный элемент: готовый {@link MessageObject} и путь к сохранённой копии медиа. */
    public static final class ArchivedMessage {
        public final MessageObject object;
        public final String mediaPath;
        public final int topicId;

        ArchivedMessage(MessageObject object, String mediaPath, int topicId) {
            this.object = object;
            this.mediaPath = mediaPath;
            this.topicId = topicId;
        }
    }

    public interface ArchiveCallback {
        void onLoaded(ArrayList<ArchivedMessage> messages);
    }

    /** Асинхронно отдаёт последние удалённые сообщения диалога (для будущего экрана архива). */
    public static void loadArchivedMessages(int account, long dialogId, int limit, ArchiveCallback callback) {
        Utilities.globalQueue.postRunnable(() -> {
            final ArrayList<ArchivedMessage> result = loadArchivedMessagesSync(account, dialogId, limit);
            AndroidUtilities.runOnUIThread(() -> {
                if (callback != null) {
                    callback.onLoaded(result);
                }
            });
        });
    }

    private static ArrayList<ArchivedMessage> loadArchivedMessagesSync(int account, long dialogId, int limit) {
        final ArrayList<ArchivedMessage> result = new ArrayList<>();
        final SQLiteDatabase db = database();
        if (db == null) {
            return result;
        }
        Cursor cursor = null;
        try {
            cursor = db.query(TABLE,
                    new String[]{"message", "media_path", "topic_id", "deleted"},
                    "account = ? AND dialog_id = ?",
                    new String[]{Integer.toString(account), Long.toString(dialogId)},
                    null, null, "date DESC, message_id DESC",
                    Integer.toString(Math.max(1, Math.min(limit, 500))));
            while (cursor.moveToNext()) {
                final byte[] blob = cursor.getBlob(0);
                final TLRPC.Message message = deserialize(blob);
                if (message == null) {
                    continue;
                }
                final String mediaPath = cursor.isNull(1) ? null : cursor.getString(1);
                if (mediaPath != null && message.attachPath == null) {
                    message.attachPath = mediaPath;
                }
                final MessageObject object = new MessageObject(account, message, false, false);
                // Восстанавливаем флаг из базы: именно он включает красную подложку
                // и полупрозрачность в ChatMessageCell.
                object.deleted = cursor.getInt(3) != 0;
                result.add(new ArchivedMessage(object, mediaPath, cursor.getInt(2)));
            }
        } catch (Throwable t) {
            FileLog.e(t);
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        return result;
    }

    /**
     * NKgram: синхронная выборка архива для слияния с результатом
     * {@code MessagesStorage.getMessagesInternal}. Вызывается только со storage-потока.
     * <p>
     * Границы {@code minId..maxId} повторяют диапазон уже загруженной страницы
     * {@code messages_v2}, чтобы удалённые сообщения не дублировались на каждой
     * подгрузке. Если обе границы равны 0 — отдаём последние записи диалога.
     *
     * @param topicId id темы форума/ветки; 0 — без фильтра по теме
     */
    public static ArrayList<TLRPC.Message> loadArchivedMessagesForChat(int account, long dialogId, long topicId,
                                                                      int limit, int minId, int maxId) {
        final ArrayList<TLRPC.Message> result = new ArrayList<>();
        if (dialogId == 0 || !isKeepingDeleted()) {
            return result;
        }
        final SQLiteDatabase db = database();
        if (db == null) {
            return result;
        }
        final StringBuilder where = new StringBuilder("account = ? AND dialog_id = ?");
        final ArrayList<String> args = new ArrayList<>();
        args.add(Integer.toString(account));
        args.add(Long.toString(dialogId));
        if (topicId != 0) {
            where.append(" AND topic_id = ?");
            args.add(Long.toString(topicId));
        }
        if (minId > 0) {
            where.append(" AND message_id >= ?");
            args.add(Integer.toString(minId));
        }
        if (maxId > 0) {
            where.append(" AND message_id <= ?");
            args.add(Integer.toString(maxId));
        }
        Cursor cursor = null;
        try {
            cursor = db.query(TABLE,
                    new String[]{"message", "media_path"},
                    where.toString(),
                    args.toArray(new String[0]),
                    null, null, "date DESC, message_id DESC",
                    Integer.toString(Math.max(1, Math.min(limit, 500))));
            while (cursor.moveToNext()) {
                final TLRPC.Message message = deserialize(cursor.getBlob(0));
                if (message == null || message.id == 0) {
                    continue;
                }
                final String mediaPath = cursor.isNull(1) ? null : cursor.getString(1);
                if (mediaPath != null && message.attachPath == null) {
                    message.attachPath = mediaPath;
                }
                if (message.dialog_id == 0) {
                    message.dialog_id = dialogId;
                }
                // Архивные сообщения всегда удалённые: не показываем непрочитанность.
                message.unread = false;
                message.media_unread = false;
                result.add(message);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        return result;
    }

    public static int getArchivedCountSync(int account) {
        final SQLiteDatabase db = database();
        if (db == null) {
            return 0;
        }
        Cursor cursor = null;
        try {
            cursor = db.rawQuery("SELECT COUNT(*) FROM " + TABLE + " WHERE account = ?",
                    new String[]{Integer.toString(account)});
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        } catch (Throwable t) {
            FileLog.e(t);
            return 0;
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static TLRPC.Message deserialize(byte[] blob) {
        if (blob == null || blob.length < 4) {
            return null;
        }
        SerializedData data = null;
        try {
            data = new SerializedData(blob);
            final int constructor = data.readInt32(false);
            return TLRPC.Message.TLdeserialize(data, constructor, false);
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        } finally {
            if (data != null) {
                data.cleanup();
            }
        }
    }

    /* ============================ Медиа ============================ */

    private static void scheduleMediaCopy(int account, long dialogId, TLRPC.Message message) {
        if (message == null || account == 0) {
            return;
        }
        mediaExecutor.execute(() -> {
            final File copy = copyMedia(account, dialogId, message);
            if (copy == null) {
                return;
            }
            final SQLiteDatabase db = database();
            if (db == null) {
                return;
            }
            try {
                final ContentValues values = new ContentValues();
                values.put("media_path", copy.getAbsolutePath());
                db.update(TABLE, values, "account = ? AND dialog_id = ? AND message_id = ?",
                        new String[]{Integer.toString(account), Long.toString(dialogId),
                                Integer.toString(message.id)});
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    private static File copyMedia(int account, long dialogId, TLRPC.Message message) {
        try {
            final TLRPC.MessageMedia media = MessageObject.getMedia(message);
            final boolean hasDocument = media instanceof TLRPC.TL_messageMediaDocument
                    && ((TLRPC.TL_messageMediaDocument) media).document != null;
            final boolean hasPhoto = media instanceof TLRPC.TL_messageMediaPhoto
                    && ((TLRPC.TL_messageMediaPhoto) media).photo != null;
            if (!hasDocument && !hasPhoto) {
                return null;
            }
            File source = null;
            if (message.attachPath != null) {
                final File candidate = new File(message.attachPath);
                if (candidate.isFile()) {
                    source = candidate;
                }
            }
            if (source == null) {
                try {
                    source = FileLoader.getInstance(account).getPathToMessage(message, false, false);
                } catch (Throwable ignore) {
                }
            }
            if (source == null || !source.isFile() || source.length() <= 0 || source.length() > MAX_MEDIA_COPY) {
                return null;
            }
            final File dir = mediaDir();
            if (dir == null) {
                return null;
            }
            final String name = account + "_" + Math.abs(dialogId) + "_" + message.id + extension(source.getName());
            final File target = new File(dir, name);
            if (target.isFile() && target.length() == source.length()) {
                return target;
            }
            copyFile(source, target);
            return target.isFile() ? target : null;
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
    }

    private static File mediaDir() {
        final Context context = ApplicationLoader.applicationContext;
        if (context == null) {
            return null;
        }
        final File dir = new File(context.getFilesDir(), ARCHIVE_DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            return null;
        }
        final File noMedia = new File(dir, ".nomedia");
        if (!noMedia.exists()) {
            try {
                //noinspection ResultOfMethodCallIgnored
                noMedia.createNewFile();
            } catch (Throwable ignore) {
            }
        }
        return dir;
    }

    private static String extension(String name) {
        final int dot = name.lastIndexOf('.');
        return dot >= 0 && dot < name.length() - 1 ? name.substring(dot) : ".bin";
    }

    private static void copyFile(File source, File target) throws Exception {
        InputStream in = null;
        OutputStream out = null;
        try {
            in = new FileInputStream(source);
            out = new FileOutputStream(target);
            final byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
        } finally {
            try {
                if (in != null) {
                    in.close();
                }
            } catch (Throwable ignore) {
            }
            try {
                if (out != null) {
                    out.close();
                }
            } catch (Throwable ignore) {
            }
        }
    }

    /* ============================ База ============================ */

    private static SQLiteDatabase database() {
        SQLiteDatabase local = database;
        if (local != null) {
            return local;
        }
        synchronized (DB_LOCK) {
            local = database;
            if (local != null) {
                return local;
            }
            final Context context = ApplicationLoader.applicationContext;
            if (context == null) {
                return null;
            }
            try {
                final File path = context.getDatabasePath(ARCHIVE_DB);
                final File parent = path.getParentFile();
                if (parent != null && !parent.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    parent.mkdirs();
                }
                local = SQLiteDatabase.openOrCreateDatabase(path, null);
                local.enableWriteAheadLogging();
                createSchema(local);
                database = local;
            } catch (Throwable t) {
                FileLog.e(t);
                return null;
            }
        }
        return local;
    }

    @SuppressWarnings("deprecation")
    private static void createSchema(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE + " ("
                + "account INTEGER NOT NULL,"
                + "dialog_id INTEGER NOT NULL,"
                + "message_id INTEGER NOT NULL,"
                + "topic_id INTEGER NOT NULL DEFAULT 0,"
                + "date INTEGER NOT NULL DEFAULT 0,"
                + "deleted_at INTEGER NOT NULL DEFAULT 0,"
                + "from_id INTEGER NOT NULL DEFAULT 0,"
                + "out INTEGER NOT NULL DEFAULT 0,"
                + "text TEXT,"
                + "has_media INTEGER NOT NULL DEFAULT 0,"
                + "media_kind INTEGER NOT NULL DEFAULT 0,"
                + "media_path TEXT,"
                + "deleted INTEGER NOT NULL DEFAULT 1,"
                + "message BLOB NOT NULL,"
                + "PRIMARY KEY (account, dialog_id, message_id, topic_id))");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_nkgram_deleted_dialog "
                + "ON " + TABLE + " (account, dialog_id, date)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_nkgram_deleted_text "
                + "ON " + TABLE + " (account, text)");
        if (db.getVersion() < ARCHIVE_SCHEMA) {
            ensureDeletedColumn(db);
        }
        db.setVersion(ARCHIVE_SCHEMA);
    }

    /**
     * Миграция старой базы (v1) — колонка {@code deleted} появилась позже.
     * Для новых баз колонка уже создана в {@link #createSchema}, поэтому проверяем
     * наличие через {@code PRAGMA table_info} и выходим.
     */
    private static void ensureDeletedColumn(SQLiteDatabase db) {
        Cursor cursor = null;
        try {
            cursor = db.rawQuery("PRAGMA table_info(" + TABLE + ")", null);
            final int nameIndex = cursor.getColumnIndex("name");
            while (cursor.moveToNext()) {
                if ("deleted".equals(cursor.getString(nameIndex))) {
                    return;
                }
            }
        } catch (Throwable t) {
            FileLog.e(t);
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        try {
            db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN deleted INTEGER NOT NULL DEFAULT 1");
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private static void clearArchiveDatabase() {
        final SQLiteDatabase db = database();
        if (db != null) {
            try {
                db.delete(TABLE, null, null);
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
        final Context context = ApplicationLoader.applicationContext;
        if (context != null) {
            final File dir = new File(context.getFilesDir(), ARCHIVE_DIR);
            deleteRecursive(dir);
        }
    }

    private static void deleteRecursive(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            final File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    /** Строка для настроек: «N сообщений в архиве». Не вызывать из onDraw. */
    public static String describeArchive(int account) {
        final int count = getArchivedCountSync(account);
        return String.format(Locale.US, "%d", count);
    }
}
