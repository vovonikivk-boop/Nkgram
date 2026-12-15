package org.telegram.messenger;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.text.TextUtils;

import java.util.ArrayList;

/**
 * NKgram: локальная история правок сообщений.
 * <p>
 * Telegram отдаёт только текущий текст: предыдущие редакции сервер не хранит и в API
 * их нет. Поэтому историю копим сами — в момент прихода правки сохраняем ту версию,
 * которая была до неё. Первая запись создаётся при первой же правке и содержит
 * исходный текст с временем отправки, дальше добавляются редакции с временем правки.
 * <p>
 * Данные лежат в отдельной базе {@code nkgram_edits.db}, чтобы не трогать основную
 * схему сообщений: так обновление клиента не может её сломать. Всё пишется
 * в try/catch — если база недоступна, чат работает как обычно, просто без истории.
 */
public final class NkgramEditHistory {

    /** Одна сохранённая редакция сообщения. */
    public static final class Version {
        public final String text;
        /** Время в unix-секундах. */
        public final int date;
        /** false — исходная отправка, true — результат правки. */
        public final boolean edited;

        public Version(String text, int date, boolean edited) {
            this.text = text == null ? "" : text;
            this.date = date;
            this.edited = edited;
        }
    }

    private static final String DB_NAME = "nkgram_edits.db";
    private static final int DB_VERSION = 1;
    /** Больше стольких версий на одно сообщение не держим: старые отрезаем. */
    private static final int MAX_VERSIONS = 40;

    private static SQLiteDatabase database;
    private static final Object lock = new Object();

    private NkgramEditHistory() {
    }

    private static SQLiteDatabase db() {
        synchronized (lock) {
            if (database != null && database.isOpen()) {
                return database;
            }
            database = new Helper(ApplicationLoader.applicationContext).getWritableDatabase();
            return database;
        }
    }

    private static final class Helper extends SQLiteOpenHelper {

        Helper(Context context) {
            super(context, DB_NAME, null, DB_VERSION);
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS edits (" +
                    "dialog_id INTEGER NOT NULL, " +
                    "msg_id INTEGER NOT NULL, " +
                    "seq INTEGER NOT NULL, " +
                    "text TEXT, " +
                    "date INTEGER NOT NULL, " +
                    "edited INTEGER NOT NULL DEFAULT 0, " +
                    "PRIMARY KEY (dialog_id, msg_id, seq))");
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        }
    }

    /**
     * Запоминает правку. Вызывать в момент, когда пришло обновление о редактировании:
     * {@code oldText} — текст до правки (если ещё известен), {@code newText} — новый.
     */
    public static void record(long dialogId, int msgId, String oldText, int oldDate, String newText, int newDate) {
        if (msgId == 0) {
            return;
        }
        try {
            final SQLiteDatabase db = db();
            int lastSeq = -1;
            String lastText = null;
            try (Cursor cursor = db.rawQuery(
                    "SELECT seq, text FROM edits WHERE dialog_id = ? AND msg_id = ? ORDER BY seq DESC LIMIT 1",
                    new String[]{Long.toString(dialogId), Integer.toString(msgId)})) {
                if (cursor.moveToFirst()) {
                    lastSeq = cursor.getInt(0);
                    lastText = cursor.getString(1);
                }
            }

            /*
             * Первая правка: до неё истории не было, поэтому сначала фиксируем
             * исходную версию — иначе в списке не будет «момента отправки».
             */
            if (lastSeq < 0 && !TextUtils.isEmpty(oldText) && !oldText.equals(newText)) {
                insert(db, dialogId, msgId, 0, oldText, oldDate, false);
                lastSeq = 0;
                lastText = oldText;
            }

            final String text = newText == null ? "" : newText;
            if (text.equals(lastText)) {
                return; // уже сохранено — дубликат не нужен
            }
            final int seq = lastSeq + 1;
            insert(db, dialogId, msgId, seq, text, newDate, true);
            trim(db, dialogId, msgId, seq);
        } catch (Throwable ignore) {
            // история — вспомогательная функция, из-за неё чат падать не должен
        }
    }

    /** Все известные версии сообщения, от самой старой к самой новой. */
    public static ArrayList<Version> get(long dialogId, int msgId) {
        final ArrayList<Version> result = new ArrayList<>();
        if (msgId == 0) {
            return result;
        }
        try {
            try (Cursor cursor = db().rawQuery(
                    "SELECT text, date, edited FROM edits WHERE dialog_id = ? AND msg_id = ? ORDER BY seq ASC",
                    new String[]{Long.toString(dialogId), Integer.toString(msgId)})) {
                while (cursor.moveToNext()) {
                    result.add(new Version(cursor.getString(0), cursor.getInt(1), cursor.getInt(2) != 0));
                }
            }
        } catch (Throwable ignore) {
        }
        return result;
    }

    /** Убирает историю сообщения: вызывается, когда сообщение удалено целиком. */
    public static void delete(long dialogId, int msgId) {
        if (msgId == 0) {
            return;
        }
        try {
            db().delete("edits", "dialog_id = ? AND msg_id = ?",
                    new String[]{Long.toString(dialogId), Integer.toString(msgId)});
        } catch (Throwable ignore) {
        }
    }

    private static void insert(SQLiteDatabase db, long dialogId, int msgId, int seq,
                               String text, int date, boolean edited) {
        final ContentValues values = new ContentValues();
        values.put("dialog_id", dialogId);
        values.put("msg_id", msgId);
        values.put("seq", seq);
        values.put("text", text == null ? "" : text);
        values.put("date", date);
        values.put("edited", edited ? 1 : 0);
        db.insertWithOnConflict("edits", null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    private static void trim(SQLiteDatabase db, long dialogId, int msgId, int lastSeq) {
        if (lastSeq < MAX_VERSIONS) {
            return;
        }
        db.delete("edits", "dialog_id = ? AND msg_id = ? AND seq <= ?",
                new String[]{Long.toString(dialogId), Integer.toString(msgId),
                        Integer.toString(lastSeq - MAX_VERSIONS)});
    }
}
