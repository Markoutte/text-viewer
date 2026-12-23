package com.markoutte.textviewer;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/** SQLite storage for document comments and their change history. */
final class CommentDatabase extends SQLiteOpenHelper {

    private static final String DB_NAME = "document_comments.db";
    private static final int DB_VERSION = 8;

    CommentDatabase(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE documents ("
                + "document_key TEXT PRIMARY KEY,"
                + "name TEXT,"
                + "updated_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE comments ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "document_key TEXT NOT NULL,"
                + "start_offset INTEGER NOT NULL,"
                + "end_offset INTEGER NOT NULL,"
                + "quote TEXT,"
                + "comment TEXT NOT NULL,"
                + "occurrence INTEGER NOT NULL DEFAULT 0,"
                + "anchor_before TEXT,"
                + "anchor_after TEXT,"
                + "anchor_ratio REAL NOT NULL DEFAULT 0,"
                + "anchor_page INTEGER NOT NULL DEFAULT 0,"
                + "anchor_x REAL NOT NULL DEFAULT 0,"
                + "anchor_y REAL NOT NULL DEFAULT 0,"
                + "created_at INTEGER NOT NULL,"
                + "updated_at INTEGER NOT NULL,"
                + "audio_path TEXT,"
                + "audio_duration INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX comments_document_idx ON comments(document_key)");
        createAudioTable(db);
        createPositionsTable(db);
        createModesTable(db);
        createHashesTable(db);
        db.execSQL("CREATE TABLE comment_history ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "comment_id INTEGER NOT NULL,"
                + "changed_at INTEGER NOT NULL,"
                + "action TEXT NOT NULL,"
                + "old_text TEXT,"
                + "new_text TEXT,"
                + "old_start INTEGER,"
                + "old_end INTEGER,"
                + "new_start INTEGER,"
                + "new_end INTEGER)");
        db.execSQL("CREATE INDEX comment_history_comment_idx "
                + "ON comment_history(comment_id)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE comments ADD COLUMN anchor_page INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE comments ADD COLUMN anchor_x REAL NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE comments ADD COLUMN anchor_y REAL NOT NULL DEFAULT 0");
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE comments ADD COLUMN audio_path TEXT");
            db.execSQL("ALTER TABLE comments ADD COLUMN audio_duration INTEGER NOT NULL DEFAULT 0");
        }
        if (oldVersion < 4) {
            createAudioTable(db);
            db.execSQL("INSERT INTO comment_audio(comment_id,path,duration,waveform,created_at) "
                    + "SELECT id,audio_path,audio_duration,'',created_at FROM comments "
                    + "WHERE audio_path IS NOT NULL AND audio_path != ''");
        }
        if (oldVersion < 5) {
            db.execSQL("ALTER TABLE comments ADD COLUMN anchor_before TEXT");
            db.execSQL("ALTER TABLE comments ADD COLUMN anchor_after TEXT");
            db.execSQL("ALTER TABLE comments ADD COLUMN anchor_ratio REAL NOT NULL DEFAULT 0");
        }
        if (oldVersion < 6) {
            createPositionsTable(db);
        }
        if (oldVersion < 7) {
            createModesTable(db);
        }
        if (oldVersion < 8) {
            createHashesTable(db);
        }
    }

    private static void createModesTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS document_modes ("
                + "document_key TEXT PRIMARY KEY,"
                + "editing INTEGER NOT NULL,"
                + "updated_at INTEGER NOT NULL)");
    }

    private static void createPositionsTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS document_positions ("
                + "document_key TEXT PRIMARY KEY,"
                + "position_data TEXT NOT NULL,"
                + "updated_at INTEGER NOT NULL)");
    }

    private static void createHashesTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS document_hashes ("
                + "document_key TEXT PRIMARY KEY,"
                + "content_hash TEXT NOT NULL,"
                + "updated_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS document_hashes_hash_idx "
                + "ON document_hashes(content_hash)");
    }

    private static void createAudioTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS comment_audio ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "comment_id INTEGER NOT NULL,"
                + "path TEXT NOT NULL,"
                + "duration INTEGER NOT NULL DEFAULT 0,"
                + "waveform TEXT,"
                + "created_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS comment_audio_comment_idx "
                + "ON comment_audio(comment_id)");
    }
}
