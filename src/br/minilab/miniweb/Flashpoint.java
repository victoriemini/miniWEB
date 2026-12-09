package br.minilab.miniweb;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Flashpoint Archive games: the catalog bundled in the APK (assets/flashpoint/catalog.json, built by
 * tools/build_flashpoint_catalog.py), installing (downloading the game zip) and finding installed games.
 * An installed game is the original Flashpoint zip saved as data/flashpoint/&lt;id&gt;.zip: content.json + content/&lt;host&gt;/&lt;path&gt;.
 */
final class Flashpoint {
    private static final String TAG = "miniWEB";
    static final String KEY_PREFIX = "flashpoint:";
    private static final String DOWNLOAD = "https://download.flashpointarchive.org/gib-roms/Games/";

    private Flashpoint() { }

    static final class Entry {
        final String id, title, url, sha256, developer, publisher, series, date, language, description, status, tags;
        final long zip, size;

        Entry(JSONObject o) {
            id = o.optString("id");
            title = o.optString("title");
            url = o.optString("url");
            zip = o.optLong("zip");
            size = o.optLong("size");
            sha256 = o.optString("sha256");
            developer = o.optString("developer");
            publisher = o.optString("publisher");
            series = o.optString("series");
            date = o.optString("date");
            language = o.optString("language");
            description = o.optString("description");
            status = o.optString("status");
            tags = o.optString("tags");
        }

        String gameKey() { return KEY_PREFIX + id; }

        String downloadUrl() { return DOWNLOAD + id + "-" + zip + ".zip"; }
    }

    private static List<Entry> catalog;
    private static Map<String, Entry> byId;

    /** The bundled catalog (read once). */
    static synchronized List<Entry> catalog(Context c) {
        if (catalog != null) return catalog;
        List<Entry> l = new ArrayList<>();
        Map<String, Entry> m = new HashMap<>();
        try (InputStream in = c.getAssets().open("flashpoint/catalog.json")) {
            JSONArray a = new JSONObject(new String(Library.readBytes(in), StandardCharsets.UTF_8)).getJSONArray("games");
            for (int i = 0; i < a.length(); i++) {
                Entry e = new Entry(a.getJSONObject(i));
                l.add(e);
                m.put(e.id, e);
            }
        } catch (Exception e) {
            Log.w(TAG, "flashpoint: catalog not loaded", e);
        }
        catalog = Collections.unmodifiableList(l);
        byId = m;
        return catalog;
    }

    static Entry find(Context c, String id) {
        catalog(c);
        return id == null ? null : byId.get(id);
    }

    /** Catalog entry for a storage key ("flashpoint:<id>"), or null. */
    static Entry forKey(Context c, String gameKey) {
        return gameKey != null && gameKey.startsWith(KEY_PREFIX) ? find(c, gameKey.substring(KEY_PREFIX.length())) : null;
    }

    static File dir(Context c) {
        return new File(Prefs.dataDir(c), "flashpoint");
    }

    /** Where the game zip is (or will be) installed. */
    static File file(Context c, String id) {
        return new File(dir(c), id + ".zip");
    }

    static boolean installed(Context c, String id) {
        return file(c, id).isFile();
    }

    /** Installed games, as library entries. */
    static List<Library.Game> installedGames(Context c) {
        List<Library.Game> r = new ArrayList<>();
        File[] fs = dir(c).listFiles();
        if (fs == null) return r;
        for (File f : fs) {
            String n = f.getName();
            if (!n.endsWith(".zip")) continue;
            Entry e = find(c, n.substring(0, n.length() - 4));
            if (e != null) r.add(new Library.Game(f, e));
        }
        return r;
    }

    // ---------------------------------------------------------------- install

    interface Progress { void update(long done, long total); }

    private static final AtomicBoolean busy = new AtomicBoolean(false);

    static boolean downloading() { return busy.get(); }

    /**
     * Downloads the game zip (one download at a time, to go easy on the Flashpoint servers, which are kept up by
     * donations), checks the SHA-256 and moves it into place. Blocking: call it off the UI thread.
     */
    static void install(Context c, Entry e, Progress p) throws Exception {
        if (!busy.compareAndSet(false, true)) throw new IllegalStateException(c.getString(R.string.fp_one_at_a_time));
        File dest = file(c, e.id);
        File tmp = new File(dest.getPath() + ".part");
        try {
            File d = dir(c);
            if (!d.isDirectory() && !d.mkdirs()) throw new Exception("could not create " + d);
            HttpURLConnection con = (HttpURLConnection) new URL(e.downloadUrl()).openConnection();
            con.setRequestProperty("User-Agent", userAgent(c));
            con.setConnectTimeout(20000);
            con.setReadTimeout(60000);
            int status = con.getResponseCode();
            if (status == 429) throw new Exception(c.getString(R.string.http_429));
            if (status >= 400) throw new Exception(c.getString(R.string.http_status, status));
            long total = con.getContentLengthLong() > 0 ? con.getContentLengthLong() : e.size;
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            long done = 0, lastReport = 0;
            try (InputStream in = con.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    md.update(buf, 0, n);
                    done += n;
                    if (p != null && done - lastReport > 256 * 1024) {
                        lastReport = done;
                        p.update(done, total);
                    }
                }
            } finally {
                con.disconnect();
            }
            String sha = hex(md.digest());
            if (!e.sha256.isEmpty() && !sha.equalsIgnoreCase(e.sha256)) {
                throw new Exception(c.getString(R.string.fp_checksum_failed));
            }
            if (!tmp.renameTo(dest)) throw new Exception("could not write " + dest);
            Log.d(TAG, "flashpoint: installed " + e.id + " (" + done + " bytes)");
        } finally {
            tmp.delete();
            busy.set(false);
        }
    }

    static boolean uninstall(Context c, String id) {
        return file(c, id).delete();
    }

    static String userAgent(Context c) {
        String v = "?";
        try { v = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (Exception ignored) { }
        return "miniWEB/" + v + " (Android; +https://github.com/victoriemini/miniWEB)";
    }

    /** uniqueId from content.json of a Flashpoint game zip, or null if the zip is not one. */
    static String zipId(java.util.zip.ZipFile z) {
        try {
            java.util.zip.ZipEntry e = z.getEntry("content.json");
            if (e == null) return null;
            try (InputStream in = z.getInputStream(e)) {
                String id = new JSONObject(new String(Library.readBytes(in), StandardCharsets.UTF_8)).optString("uniqueId", "").trim();
                return id.matches("[A-Za-z0-9-]+") ? id : null;
            }
        } catch (Exception ex) {
            return null;
        }
    }

    private static String hex(byte[] d) {
        StringBuilder s = new StringBuilder();
        for (byte b : d) s.append(String.format("%02x", b));
        return s.toString();
    }
}
