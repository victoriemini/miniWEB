package br.minilab.miniweb;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * miniWEB-db: what miniWEB knows about Flashpoint games on top of the Flashpoint catalog (remaster pack, controls,
 * engine, franchise fixes). Bundled as assets/db/miniweb-db.sqlite (tools/fetch-db.sh, built by the miniWEB-db
 * repository) and copied to the app's files on first use after each install or update, because SQLite opens files,
 * not assets. Fields: schema/game.schema.json in miniWEB-db.
 */
final class GameDb {
    private static final String TAG = "miniWEB";
    private static final String ASSET = "db/miniweb-db.sqlite";
    private static SQLiteDatabase db;
    private static boolean failed;

    private GameDb() { }

    private static synchronized SQLiteDatabase open(Context c) {
        if (db != null || failed) return db;
        try {
            File f = new File(c.getNoBackupFilesDir(), "miniweb-db.sqlite");
            long installed = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).lastUpdateTime;
            if (!f.isFile() || f.lastModified() < installed) {
                File tmp = new File(f.getPath() + ".tmp");
                try (InputStream in = c.getAssets().open(ASSET); OutputStream out = new FileOutputStream(tmp)) {
                    byte[] b = new byte[65536];
                    for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
                }
                if (!tmp.renameTo(f)) throw new java.io.IOException("rename failed");
            }
            db = SQLiteDatabase.openDatabase(f.getPath(), null, SQLiteDatabase.OPEN_READONLY);
        } catch (Exception e) {
            failed = true;
            Log.w(TAG, "miniweb-db: not loaded", e);
        }
        return db;
    }

    /** The entry of a Flashpoint game (games/<id>.json of miniWEB-db), or null. */
    static JSONObject find(Context c, String flashpointId) {
        SQLiteDatabase d = flashpointId == null ? null : open(c);
        if (d == null) return null;
        try (Cursor k = d.rawQuery("SELECT entry FROM games WHERE id = ?", new String[]{flashpointId})) {
            return k.moveToFirst() ? new JSONObject(k.getString(0)) : null;
        } catch (Exception e) {
            Log.w(TAG, "miniweb-db: " + flashpointId, e);
            return null;
        }
    }

    /** {name, family} of a controller by USB ids (controllers table: RetroArch autoconfig, then SDL_GameControllerDB),
     *  or null. family: xbox, playstation, nintendo or "". */
    static String[] controller(Context c, int vendor, int product) {
        SQLiteDatabase d = open(c);
        if (d == null) return null;
        try (Cursor k = d.rawQuery("SELECT name, family FROM controllers WHERE id = ?",
                new String[]{String.format(java.util.Locale.ROOT, "%04x:%04x", vendor, product)})) {
            return k.moveToFirst() ? new String[]{k.getString(0), k.getString(1)} : null;
        } catch (Exception e) {
            Log.w(TAG, "miniweb-db: controller", e);   // older bundled database without the table
            return null;
        }
    }

    /** Flashpoint id of a storage key ("flashpoint:<id>"), or null. */
    static String idOf(String gameKey) {
        return gameKey != null && gameKey.startsWith(Flashpoint.KEY_PREFIX) ? gameKey.substring(Flashpoint.KEY_PREFIX.length()) : null;
    }
}
