package com.edward.bytewatch;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/** Notification history, on the phone only. Keeps 30 days. */
public final class NotifStore extends SQLiteOpenHelper {
    public static final long KEEP_MS = 30L * 86400_000L;
    private static NotifStore inst;

    public static final class Item {
        public long id, time;
        public String pkg, title, text;
        public boolean removed;
    }

    public static synchronized NotifStore get(Context c) {
        if (inst == null) inst = new NotifStore(c.getApplicationContext());
        return inst;
    }

    private NotifStore(Context c) { super(c, "notifs.db", null, 1); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE n (id INTEGER PRIMARY KEY AUTOINCREMENT, pkg TEXT, title TEXT, text TEXT, time INTEGER, k TEXT, removed INTEGER DEFAULT 0)");
        db.execSQL("CREATE INDEX n_time ON n(time)");
        db.execSQL("CREATE INDEX n_k ON n(k)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int o, int n) {}

    private long lastPurge;

    public synchronized void add(String pkg, String title, String text, long time, String key) {
        SQLiteDatabase db = getWritableDatabase();
        // the same notification is often re-posted (updated); keep one copy
        try (Cursor c = db.rawQuery("SELECT id FROM n WHERE pkg=? AND title=? AND text=? AND time>? LIMIT 1",
                new String[]{pkg, title, text, String.valueOf(time - 10 * 60_000L)})) {
            if (c.moveToFirst()) return;
        }
        ContentValues v = new ContentValues();
        v.put("pkg", pkg); v.put("title", title); v.put("text", text); v.put("time", time); v.put("k", key);
        db.insert("n", null, v);
        if (time - lastPurge > 3600_000L) {
            lastPurge = time;
            db.delete("n", "time<?", new String[]{String.valueOf(time - KEEP_MS)});
        }
    }

    public synchronized void removed(String key) {
        ContentValues v = new ContentValues();
        v.put("removed", 1);
        getWritableDatabase().update("n", v, "k=? AND removed=0", new String[]{key});
    }

    public synchronized List<Item> list(String pkg, String search, int limit) {
        List<Item> out = new ArrayList<>();
        StringBuilder where = new StringBuilder("time>?");
        List<String> args = new ArrayList<>();
        args.add(String.valueOf(System.currentTimeMillis() - KEEP_MS));
        if (pkg != null) { where.append(" AND pkg=?"); args.add(pkg); }
        if (search != null && !search.trim().isEmpty()) {
            where.append(" AND (title LIKE ? OR text LIKE ?)");
            String s = "%" + search.trim() + "%";
            args.add(s); args.add(s);
        }
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id,pkg,title,text,time,removed FROM n WHERE " + where + " ORDER BY time DESC LIMIT " + limit,
                args.toArray(new String[0]))) {
            while (c.moveToNext()) {
                Item i = new Item();
                i.id = c.getLong(0); i.pkg = c.getString(1); i.title = c.getString(2); i.text = c.getString(3);
                i.time = c.getLong(4); i.removed = c.getInt(5) != 0;
                out.add(i);
            }
        }
        return out;
    }

    /** Apps with the most notifications, for the filter chips. */
    public synchronized List<String[]> apps() {
        List<String[]> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT pkg, COUNT(*) FROM n WHERE time>? GROUP BY pkg ORDER BY COUNT(*) DESC LIMIT 12",
                new String[]{String.valueOf(System.currentTimeMillis() - KEEP_MS)})) {
            while (c.moveToNext()) out.add(new String[]{c.getString(0), String.valueOf(c.getInt(1))});
        }
        return out;
    }

    public synchronized void clear() { getWritableDatabase().delete("n", null, null); }
}
