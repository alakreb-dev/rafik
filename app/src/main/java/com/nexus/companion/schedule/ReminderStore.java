package com.nexus.companion.schedule;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * The table. It is the truth about what is coming up: the assistant reads these
 * rows when it needs to know, and never answers "what's on my schedule" from the
 * conversation. On the device only; nothing here leaves the phone.
 */
public class ReminderStore extends SQLiteOpenHelper {

    private static final String DB_NAME = "rafik.db";

    public static class Reminder {
        public final String id;
        public final String text;      // what he asked for, in his words
        public final String resolved;  // the time as the app read it back to him
        public final long dueAt;
        public final String status;    // pending | fired | missed | canceled
        public final long createdAt;
        public final Long firedAt;

        public Reminder(String id, String text, String resolved, long dueAt,
                        String status, long createdAt, Long firedAt) {
            this.id = id;
            this.text = text;
            this.resolved = resolved;
            this.dueAt = dueAt;
            this.status = status;
            this.createdAt = createdAt;
            this.firedAt = firedAt;
        }
    }

    public ReminderStore(Context context) {
        super(context, DB_NAME, null, 1);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE reminders ("
                + "id TEXT PRIMARY KEY,"
                + "text TEXT NOT NULL,"
                + "resolved TEXT NOT NULL,"
                + "due_at INTEGER NOT NULL,"
                + "status TEXT NOT NULL,"
                + "created_at INTEGER NOT NULL,"
                + "fired_at INTEGER)");
        db.execSQL("CREATE INDEX idx_due ON reminders(status, due_at)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Version 1 only.
    }

    public Reminder add(String id, String text, String resolved, long dueAt) {
        long now = System.currentTimeMillis();
        ContentValues values = new ContentValues();
        values.put("id", id);
        values.put("text", text);
        values.put("resolved", resolved);
        values.put("due_at", dueAt);
        values.put("status", "pending");
        values.put("created_at", now);
        getWritableDatabase().insertOrThrow("reminders", null, values);
        return new Reminder(id, text, resolved, dueAt, "pending", now, null);
    }

    public Reminder get(String id) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT * FROM reminders WHERE id = ?", new String[]{id})) {
            return c.moveToFirst() ? read(c) : null;
        }
    }

    public List<Reminder> pending() {
        return query("SELECT * FROM reminders WHERE status = 'pending' ORDER BY due_at");
    }

    /** Overloads, because Kotlin's default arguments do not exist in Java. */
    public List<Reminder> upcoming() {
        return upcoming(System.currentTimeMillis(), 20);
    }

    public List<Reminder> markMissed() {
        return markMissed(System.currentTimeMillis());
    }

    public List<Reminder> upcoming(long after, int limit) {
        return query("SELECT * FROM reminders WHERE status = 'pending' AND due_at >= "
                + after + " ORDER BY due_at LIMIT " + limit);
    }

    public void markFired(String id) {
        getWritableDatabase().execSQL(
                "UPDATE reminders SET status = 'fired', fired_at = ? WHERE id = ?",
                new Object[]{System.currentTimeMillis(), id});
    }

    /** A reminder whose time passed while the app was closed is late, not lost. */
    public List<Reminder> markMissed(long now) {
        List<Reminder> overdue = query(
                "SELECT * FROM reminders WHERE status = 'pending' AND due_at < " + now);
        if (!overdue.isEmpty()) {
            getWritableDatabase().execSQL(
                    "UPDATE reminders SET status = 'missed' WHERE status = 'pending' AND due_at < ?",
                    new Object[]{now});
        }
        return overdue;
    }

    public boolean cancel(String id) {
        ContentValues values = new ContentValues();
        values.put("status", "canceled");
        return getWritableDatabase().update("reminders", values,
                "id = ? AND status = 'pending'", new String[]{id}) > 0;
    }

    private List<Reminder> query(String sql) {
        List<Reminder> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(sql, null)) {
            while (c.moveToNext()) out.add(read(c));
        }
        return out;
    }

    private Reminder read(Cursor c) {
        int firedIdx = c.getColumnIndexOrThrow("fired_at");
        return new Reminder(
                c.getString(c.getColumnIndexOrThrow("id")),
                c.getString(c.getColumnIndexOrThrow("text")),
                c.getString(c.getColumnIndexOrThrow("resolved")),
                c.getLong(c.getColumnIndexOrThrow("due_at")),
                c.getString(c.getColumnIndexOrThrow("status")),
                c.getLong(c.getColumnIndexOrThrow("created_at")),
                c.isNull(firedIdx) ? null : c.getLong(firedIdx));
    }
}
