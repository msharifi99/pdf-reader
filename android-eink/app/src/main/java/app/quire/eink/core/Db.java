package app.quire.eink.core;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.Log;

/**
 * The single SQLite database (one instance, owned by QuireApp). Timestamps are epoch milliseconds.
 * First access runs onCreate/onUpgrade: do it on the worker (QuireApp warms it up in the background).
 *
 * Conceptually compatible with the desktop schema (books/progress/annotations/collections/index_state);
 * ids are integers here and the desktop's "locator" is our opaque "position" string.
 */
public final class Db extends SQLiteOpenHelper {
    public static final int VERSION = 3;
    public Db(Context c) { super(c, "quire.db", null, VERSION); }

    @Override public void onConfigure(SQLiteDatabase db) {
        db.setForeignKeyConstraintsEnabled(true);
        db.enableWriteAheadLogging();   // readers never block on the writer; falls back silently if unsupported
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE books(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "path TEXT NOT NULL UNIQUE," +
                "fingerprint TEXT NOT NULL DEFAULT ''," +
                "format TEXT NOT NULL," +
                "title TEXT NOT NULL DEFAULT ''," +
                "author TEXT NOT NULL DEFAULT ''," +
                "series TEXT," +
                "title_user INTEGER NOT NULL DEFAULT 0," +     // title/author edited by the user: scans never overwrite
                "size INTEGER NOT NULL DEFAULT 0," +
                "mtime INTEGER NOT NULL DEFAULT 0," +
                "added_at INTEGER NOT NULL," +
                "last_opened_at INTEGER NOT NULL DEFAULT 0," + // 0 = never opened ("New")
                "page_count_hint INTEGER NOT NULL DEFAULT 0," +// fixed-layout formats only
                "cover_state INTEGER NOT NULL DEFAULT 0," +    // 0 none, 1 pending, 2 done, 3 failed
                "missing INTEGER NOT NULL DEFAULT 0," +
                "hidden INTEGER NOT NULL DEFAULT 0," +         // "Remove from library": scans never unhide
                "typography TEXT)");                           // per-book typography override (flat JSON), null = global
        db.execSQL("CREATE INDEX books_fp ON books(fingerprint)");
        db.execSQL("CREATE INDEX books_recent ON books(last_opened_at)");
        db.execSQL("CREATE TABLE progress(" +
                "book_id INTEGER PRIMARY KEY REFERENCES books(id) ON DELETE CASCADE," +
                "position TEXT," +                             // opaque engine position: "b:<long>" or "p:<index>"
                "fraction REAL NOT NULL DEFAULT 0," +
                "finished INTEGER NOT NULL DEFAULT 0," +
                "updated_at INTEGER NOT NULL DEFAULT 0," +
                "reading_seconds INTEGER NOT NULL DEFAULT 0," +
                "sec_per_fraction REAL NOT NULL DEFAULT 0," +  // EMA: seconds to read the whole book
                "hist_n INTEGER NOT NULL DEFAULT 0)");         // samples behind sec_per_fraction
        db.execSQL("CREATE TABLE annotations(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "book_id INTEGER NOT NULL REFERENCES books(id) ON DELETE CASCADE," +
                "kind TEXT NOT NULL," +                        // highlight | note | bookmark
                "position TEXT NOT NULL," +
                "end_position TEXT," +
                "text TEXT," +
                "note TEXT," +
                "style INTEGER NOT NULL DEFAULT 0," +          // 0-3 = desktop colour index
                "chapter TEXT," +
                "fraction REAL NOT NULL DEFAULT 0," +
                "created_at INTEGER NOT NULL," +
                "updated_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX annotations_book ON annotations(book_id, fraction)");
        db.execSQL("CREATE TABLE collections(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "name TEXT NOT NULL UNIQUE COLLATE NOCASE," +
                "created_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE collection_books(" +
                "collection_id INTEGER NOT NULL REFERENCES collections(id) ON DELETE CASCADE," +
                "book_id INTEGER NOT NULL REFERENCES books(id) ON DELETE CASCADE," +
                "PRIMARY KEY(collection_id, book_id))");
        db.execSQL("CREATE INDEX collection_books_book ON collection_books(book_id)");
        db.execSQL("CREATE TABLE index_state(" +
                "book_id INTEGER PRIMARY KEY REFERENCES books(id) ON DELETE CASCADE," +
                "state INTEGER NOT NULL DEFAULT 0," +          // 0 none, 1 partial, 2 done, 3 failed
                "pages INTEGER NOT NULL DEFAULT 0," +
                "version INTEGER NOT NULL DEFAULT 0," +
                "updated_at INTEGER NOT NULL DEFAULT 0)");
        // Library-wide full text (E7 fills it). Default (simple) tokenizer: unicode61 needs SQLite 3.7.13 and tokenize=icu
        // breaks CREATE on the F1, so only ASCII is case-folded: E7 should lower-case text and query terms itself.
        db.execSQL("CREATE VIRTUAL TABLE fts_pages USING fts4(book_id, page, text)");
        onUpgrade(db, 1, VERSION);
        Log.i("QuireCore", "db created");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {
        // One "if (from < N)" block per schema version. SQLite here is 3.7.11: no partial indexes, no upsert.
        if (from < 2) {
            // Quire Sync (docs/sync/PRD.md). download_state: local (a file of mine at path), cloud (only on the server),
            // queued, downloading, downloaded (Quire's copy in /sdcard/Quire/Library). Annotation deletes become soft.
            for (String sql : new String[]{
                    "ALTER TABLE books ADD COLUMN sync_id TEXT",
                    "ALTER TABLE books ADD COLUMN sha256 TEXT",
                    "ALTER TABLE books ADD COLUMN download_state TEXT NOT NULL DEFAULT 'local'",
                    "ALTER TABLE books ADD COLUMN kept INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE books ADD COLUMN owned_file INTEGER NOT NULL DEFAULT 1",
                    "ALTER TABLE books ADD COLUMN trashed INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE books ADD COLUMN upload_state TEXT",
                    "ALTER TABLE books ADD COLUMN cover_rev INTEGER NOT NULL DEFAULT 0",
                    "CREATE UNIQUE INDEX books_sync_id ON books(sync_id)",
                    "CREATE INDEX books_sha256 ON books(sha256)",
                    "ALTER TABLE annotations ADD COLUMN uuid TEXT",
                    "ALTER TABLE annotations ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE annotations ADD COLUMN deleted_at INTEGER",
                    "UPDATE annotations SET uuid=lower(hex(randomblob(16)))",
                    "CREATE UNIQUE INDEX annotations_uuid ON annotations(uuid)",
                    "ALTER TABLE collections ADD COLUMN uuid TEXT",
                    "UPDATE collections SET uuid=lower(hex(randomblob(16)))",
                    "CREATE UNIQUE INDEX collections_uuid ON collections(uuid)",
                    "CREATE TABLE sync_state(key TEXT PRIMARY KEY, value TEXT NOT NULL)",
                    "CREATE TABLE sync_meta(entity TEXT NOT NULL, entity_id TEXT NOT NULL, field TEXT NOT NULL, hlc TEXT NOT NULL, PRIMARY KEY(entity, entity_id, field))",
                    "CREATE TABLE sync_outbox(seq INTEGER PRIMARY KEY AUTOINCREMENT, op_id TEXT NOT NULL UNIQUE, entity TEXT NOT NULL, entity_id TEXT NOT NULL, fields TEXT NOT NULL, UNIQUE(entity, entity_id))",
                    "CREATE TABLE sync_pending(entity TEXT NOT NULL, entity_id TEXT NOT NULL, record TEXT NOT NULL, PRIMARY KEY(entity, entity_id))",
            }) db.execSQL(sql);
        }
        if (from < 3) {
            // Sync phase 4: a collection's synced "Keep offline" Device set (JSON), and whether it holds this Device
            // (SQLite 3.7.11 has no json_each, so that is worked out when the set arrives).
            db.execSQL("ALTER TABLE collections ADD COLUMN keep_offline TEXT");
            db.execSQL("ALTER TABLE collections ADD COLUMN offline_here INTEGER NOT NULL DEFAULT 0");
        }
    }
}
