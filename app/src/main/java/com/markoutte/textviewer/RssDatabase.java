package com.markoutte.textviewer;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.io.File;

/** SQLite storage for RSS subscriptions and entries inside files/rss. */
final class RssDatabase extends SQLiteOpenHelper {
    private static final String DB_NAME = "rss.db";
    private static final int DB_VERSION = 6;

    static File rssDir(Context context) {
        File dir = new File(context.getApplicationContext().getFilesDir(), "rss");
        if (!dir.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    RssDatabase(Context context) {
        super(context.getApplicationContext(),
                new File(rssDir(context), DB_NAME).getAbsolutePath(), null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE feeds ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "url TEXT NOT NULL UNIQUE,"
                + "title TEXT,"
                + "site_url TEXT,"
                + "favicon_file TEXT,"
                + "image_url TEXT,"
                + "last_updated INTEGER NOT NULL DEFAULT 0,"
                + "created_at INTEGER NOT NULL DEFAULT 0,"
                + "summary TEXT,"
                + "summary_updated INTEGER NOT NULL DEFAULT 0,"
                + "is_saved_pages INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE entries ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "feed_id INTEGER NOT NULL,"
                + "guid TEXT NOT NULL,"
                + "title TEXT,"
                + "link TEXT,"
                + "summary TEXT,"
                + "content TEXT,"
                + "image_url TEXT,"
                + "extracted_text TEXT,"
                + "published_at INTEGER NOT NULL DEFAULT 0,"
                + "fetched_at INTEGER NOT NULL DEFAULT 0,"
                + "is_read INTEGER NOT NULL DEFAULT 0,"
                + "is_saved INTEGER NOT NULL DEFAULT 0,"
                + "read_at INTEGER NOT NULL DEFAULT 0,"
                + "saved_at INTEGER NOT NULL DEFAULT 0,"
                + "opened_at INTEGER NOT NULL DEFAULT 0,"
                + "UNIQUE(feed_id, guid))");
        db.execSQL("CREATE INDEX entries_feed_idx ON entries(feed_id)");
        db.execSQL("CREATE INDEX entries_read_idx ON entries(feed_id, is_read)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE feeds ADD COLUMN summary TEXT");
            db.execSQL("ALTER TABLE feeds ADD COLUMN summary_updated INTEGER NOT NULL DEFAULT 0");
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE entries ADD COLUMN image_url TEXT");
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE entries ADD COLUMN read_at INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE entries ADD COLUMN saved_at INTEGER NOT NULL DEFAULT 0");
            db.execSQL("UPDATE entries SET read_at = CASE WHEN published_at > 0 "
                    + "THEN published_at ELSE fetched_at END "
                    + "WHERE is_read=1 AND read_at=0");
            db.execSQL("UPDATE entries SET saved_at = CASE WHEN published_at > 0 "
                    + "THEN published_at ELSE fetched_at END "
                    + "WHERE is_saved=1 AND saved_at=0");
        }
        if (oldVersion < 5) {
            db.execSQL("ALTER TABLE entries ADD COLUMN opened_at INTEGER NOT NULL DEFAULT 0");
        }
        if (oldVersion < 6) {
            db.execSQL("ALTER TABLE feeds ADD COLUMN is_saved_pages INTEGER NOT NULL DEFAULT 0");
        }
    }
}
