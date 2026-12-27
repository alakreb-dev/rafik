package com.wanis.app.memory;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * Her memory on the phone: one row per fact, with the sentence that produced it.
 *
 * The source column is the honesty rule made structural - if she cannot show
 * where a memory came from, she does not have it. Nothing here leaves the phone.
 */
public final class MemoryStore extends SQLiteOpenHelper implements MemoryApi {

    private static final String DB = "nour_memory.db";
    private static final int VERSION = 1;

    public MemoryStore(Context context) {
        super(context.getApplicationContext(), DB, null, VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE memories ("
                + "key TEXT PRIMARY KEY,"
                + "value TEXT NOT NULL,"
                + "at INTEGER NOT NULL,"
                + "source TEXT)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // One table so far; a future column is an ALTER here, never a wipe.
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE memories ADD COLUMN kind TEXT");
        }
    }

    @Override
    public void remember(String key, String value, String source) {
        ContentValues row = new ContentValues();
        row.put("key", key);
        row.put("value", value);
        row.put("at", System.currentTimeMillis());
        row.put("source", source);
        getWritableDatabase().insertWithOnConflict("memories", null, row,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    @Override
    public String recall(String key) {
        Cursor c = getReadableDatabase().query("memories", new String[]{"value"},
                "key = ?", new String[]{key}, null, null, null);
        try {
            return c.moveToFirst() ? c.getString(0) : null;
        } finally {
            c.close();
        }
    }

    @Override
    public List<Entry> recent(int limit) {
        List<Entry> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("memories",
                new String[]{"key", "value", "at", "source"},
                null, null, null, null, "at DESC", String.valueOf(limit));
        try {
            while (c.moveToNext()) {
                out.add(new Entry(c.getString(0), c.getString(1), c.getLong(2), c.getString(3)));
            }
        } finally {
            c.close();
        }
        return out;
    }

    @Override
    public void forget(String key) {
        getWritableDatabase().delete("memories", "key = ?", new String[]{key});
    }
}
