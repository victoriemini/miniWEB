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
 * An installed game is the original Flashpoint zip (content.json + content/&lt;host&gt;/&lt;path&gt;) saved as "&lt;Title&gt;.web" in the
 * first game folder, so it is one more game of the library (and of frontends that know .web). An index (id -&gt; file) finds
 * it again; 0.12.0 installs (data/flashpoint/&lt;id&gt;.zip) still work.
 */
final class Flashpoint {
    private static final String TAG = "miniWEB";
    static final String KEY_PREFIX = "flashpoint:";
    private static final String DOWNLOAD = "https://download.flashpointarchive.org/gib-roms/Games/";
    /** Logos as small JPEGs (the Flashpoint launcher's image server). */
    private static final String LOGOS = "https://infinity.unstable.life/images/Logos/";
    private static final String INDEX = "fp_instalados";

    private Flashpoint() { }

    static final class Entry {
        final String id, title, url, sha256, developer, publisher, series, date, language, description, status, tags,
                notes, alternateTitles, playMode, franchises, franchiseAliases, platform;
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
            notes = o.optString("notes");
            alternateTitles = o.optString("alternateTitles");
            playMode = o.optString("playMode");
            franchises = o.optString("franchises");
            franchiseAliases = o.optString("franchiseAliases");
            platform = o.optString("platform", "Flash");   // Flash or Shockwave
        }

        String gameKey() { return KEY_PREFIX + id; }

        /** What the library search matches besides the title: other titles and franchises (Flashpoint took the
         *  franchise out of many titles, "Adventure Time: Fight-O-Sphere" became "Fight-O-Sphere"). */
        String searchText() { return title + "\n" + alternateTitles + "\n" + franchises + "\n" + franchiseAliases; }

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

    /**
     * Catalog entry of a game zip whose content.json id is not a game id (newer data packs carry their own uniqueId):
     * the entry whose start file (launch URL, without projector flags) is in the zip. Null if none.
     */
    static Entry findByContent(Context c, java.util.zip.ZipFile z) {
        for (Entry e : catalog(c)) {
            String u = launchUrl(e.url);
            int k = u.indexOf("://");
            if (k < 0) continue;
            String rest = u.substring(k + 3);
            int q = rest.indexOf('?');
            if (q >= 0) rest = rest.substring(0, q);
            if (rest.endsWith("/")) rest += "index.html";
            if (z.getEntry("content/" + rest) != null) return e;
        }
        return null;
    }

    /** The URL of a launch command: Shockwave ones may be quoted and carry flags ("http://x/game.dcr" --flag 0). */
    static String launchUrl(String launch) {
        String l = launch == null ? "" : launch.trim();
        if (l.startsWith("\"")) {
            int k = l.indexOf('"', 1);
            return k > 0 ? l.substring(1, k) : l.substring(1);
        }
        int sp = l.indexOf(' ');
        return sp > 0 ? l.substring(0, sp) : l;
    }

    /** Catalog entry for a storage key ("flashpoint:<id>"), or null. */
    static Entry forKey(Context c, String gameKey) {
        return gameKey != null && gameKey.startsWith(KEY_PREFIX) ? find(c, gameKey.substring(KEY_PREFIX.length())) : null;
    }

    /** Fallback folder (no game folder, or no file access) and where 0.12.0 installed. */
    static File dir(Context c) {
        return new File(Prefs.dataDir(c), "flashpoint");
    }

    private static synchronized JSONObject index(Context c) {
        try { return new JSONObject(Prefs.sp(c).getString(INDEX, "{}")); } catch (Exception e) { return new JSONObject(); }
    }

    private static synchronized void setIndexed(Context c, String id, File f) {
        JSONObject o = index(c);
        try {
            if (f == null) o.remove(id); else o.put(id, f.getAbsolutePath());
        } catch (Exception ignored) { }
        Prefs.sp(c).edit().putString(INDEX, o.toString()).apply();
    }

    /** The installed file, or null. */
    static File installedFile(Context c, String id) {
        String p = index(c).optString(id, "");
        if (!p.isEmpty() && new File(p).isFile()) return new File(p);
        File legacy = new File(dir(c), id + ".zip");
        return legacy.isFile() ? legacy : null;
    }

    /** Where the game is installed, or will be: "&lt;Title&gt;.web" in the first game folder. */
    static File file(Context c, String id) {
        File f = installedFile(c, id);
        if (f != null) return f;
        File d = null;
        List<Prefs.Folder> folders = Prefs.folders(c);
        if (!folders.isEmpty() && Prefs.canReadFiles()) d = new File(folders.get(0).path);
        if (d == null || !(d.isDirectory() || d.mkdirs())) d = dir(c);
        Entry e = find(c, id);
        String name = safeName(e != null ? e.title : id);
        File t = new File(d, name + ".web");
        return t.exists() ? new File(d, name + " (" + id.substring(0, Math.min(8, id.length())) + ").web") : t;
    }

    /** A title as a file name (no characters that FAT/exFAT cards or Windows reject). */
    static String safeName(String s) {
        String n = s.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").replaceAll("\\s+", " ").trim();
        while (n.endsWith(".")) n = n.substring(0, n.length() - 1).trim();
        if (n.length() > 120) n = n.substring(0, 120).trim();
        return n.isEmpty() ? "game" : n;
    }

    static boolean installed(Context c, String id) {
        return installedFile(c, id) != null;
    }

    /** Installed games, as library entries (also without file access, for the fallback folder). */
    static List<Library.Game> installedGames(Context c) {
        List<Library.Game> r = new ArrayList<>();
        java.util.Iterator<String> it = index(c).keys();
        while (it.hasNext()) {
            String id = it.next();
            Entry e = find(c, id);
            File f = e != null ? installedFile(c, id) : null;
            if (f != null) r.add(new Library.Game(f, e));
        }
        File[] fs = dir(c).listFiles();
        if (fs == null) return r;
        for (File f : fs) {
            String n = f.getName();
            if (!n.endsWith(".zip")) continue;
            Entry e = find(c, n.substring(0, n.length() - 4));
            if (e != null && index(c).optString(e.id, "").isEmpty()) r.add(new Library.Game(f, e));
        }
        return r;
    }

    // ---------------------------------------------------------------- missing files (Legacy archive)

    private static final String LEGACY = "https://infinity.flashpointarchive.org/Flashpoint/Legacy/htdocs/";
    private static final java.util.Set<String> missing = Collections.synchronizedSet(new java.util.HashSet<>());

    /** Files fetched for a game, waiting to be added to its game file: data/flashpoint/extra/&lt;id&gt;/&lt;host&gt;/&lt;path&gt;. */
    static File extrasDir(Context c, String id) {
        return new File(dir(c), "extra/" + id);
    }

    /**
     * A file the game asks for that is not in its zip, from the Flashpoint Legacy archive (what the Flashpoint game
     * server does). Kept in extrasDir until mergeExtras adds it to the game file. Null if it does not exist or there is no
     * network. Blocking (called on the WebView request thread).
     */
    static File legacyFile(Context c, String id, String host, String path, String encodedPath) {
        if (host == null || path.contains("..") || path.contains("\\") || !host.matches("[A-Za-z0-9.-]+")) return null;
        File f = new File(extrasDir(c, id), host.toLowerCase(java.util.Locale.ROOT) + path);
        if (f.isFile()) return f;
        String key = host + encodedPath;
        if (missing.contains(key)) return null;
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(LEGACY + host.toLowerCase(java.util.Locale.ROOT) + encodedPath).openConnection();
            con.setRequestProperty("User-Agent", userAgent(c));
            con.setConnectTimeout(10000);
            con.setReadTimeout(30000);
            if (con.getResponseCode() != 200) { missing.add(key); return null; }
            File parent = f.getParentFile();
            if (parent == null || !(parent.isDirectory() || parent.mkdirs())) return null;
            File tmp = new File(f.getPath() + ".part");
            try (InputStream in = con.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            if (!tmp.renameTo(f)) { tmp.delete(); return null; }
            Log.d(TAG, "flashpoint: fetched from Legacy " + host + path + " (" + f.length() + " bytes)");
            return f;
        } catch (Exception e) {
            Log.d(TAG, "flashpoint: Legacy unavailable for " + host + path + ": " + e);
            return null;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    /**
     * Adds the fetched Legacy files to the game file (content/&lt;host&gt;/&lt;path&gt;), so the game stays a single file that
     * plays offline. Call it with the zip closed (after the player ends).
     */
    static synchronized void mergeExtras(Context c, File game, String id) {
        File extras = extrasDir(c, id);
        List<File> files = new ArrayList<>();
        listFiles(extras, files);
        if (files.isEmpty() || !game.isFile()) return;
        File tmp = new File(game.getPath() + ".merge");
        java.util.Set<String> names = new java.util.HashSet<>();
        try (java.util.zip.ZipFile in = new java.util.zip.ZipFile(game);
             java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(new FileOutputStream(tmp))) {
            byte[] buf = new byte[1 << 16];
            java.util.Enumeration<? extends java.util.zip.ZipEntry> en = in.entries();
            while (en.hasMoreElements()) {
                java.util.zip.ZipEntry e = en.nextElement();
                names.add(e.getName());
                out.putNextEntry(new java.util.zip.ZipEntry(e.getName()));
                try (InputStream is = in.getInputStream(e)) { int n; while ((n = is.read(buf)) > 0) out.write(buf, 0, n); }
                out.closeEntry();
            }
            String base = extras.getAbsolutePath() + "/";
            for (File f : files) {
                if (f.getName().endsWith(".part")) continue;
                String name = "content/" + f.getAbsolutePath().substring(base.length());
                if (!names.add(name)) continue;
                out.putNextEntry(new java.util.zip.ZipEntry(name));
                try (InputStream is = new java.io.FileInputStream(f)) { int n; while ((n = is.read(buf)) > 0) out.write(buf, 0, n); }
                out.closeEntry();
            }
        } catch (Exception e) {
            Log.w(TAG, "flashpoint: could not add the fetched files to " + game, e);
            tmp.delete();
            return;
        }
        if (!tmp.renameTo(game)) { tmp.delete(); return; }
        for (File f : files) f.delete();
        deleteEmptyDirs(extras);
        Log.d(TAG, "flashpoint: added " + files.size() + " fetched file(s) to " + game.getName());
    }

    private static void listFiles(File d, List<File> out) {
        File[] fs = d.listFiles();
        if (fs == null) return;
        for (File f : fs) if (f.isDirectory()) listFiles(f, out); else out.add(f);
    }

    private static void deleteEmptyDirs(File d) {
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) if (f.isDirectory()) deleteEmptyDirs(f);
        d.delete();
    }

    // ---------------------------------------------------------------- images

    /**
     * The game logo (small JPEG), from the cache or the Flashpoint image server; null if there is none or no
     * network. Blocking: call it off the UI thread.
     */
    static byte[] logo(Context c, String id) {
        if (id == null || id.length() < 4) return null;
        File d = new File(c.getCacheDir(), "fp_logos");
        File f = new File(d, id + ".jpg"), none = new File(d, id + ".none");
        if (f.isFile()) return Library.readFile(f);
        if (none.isFile() && System.currentTimeMillis() - none.lastModified() < 7 * 86400_000L) return null;
        d.mkdirs();
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(LOGOS + id.substring(0, 2) + "/" + id.substring(2, 4) + "/" + id + ".png?type=jpg")
                    .openConnection();
            con.setRequestProperty("User-Agent", userAgent(c));
            con.setConnectTimeout(10000);
            con.setReadTimeout(20000);
            int status = con.getResponseCode();
            if (status == 404) { new FileOutputStream(none).close(); return null; }
            if (status != 200) return null;
            byte[] b;
            try (InputStream in = con.getInputStream()) { b = Library.readBytes(in); }
            File tmp = new File(d, id + ".tmp");
            try (OutputStream out = new FileOutputStream(tmp)) { out.write(b); }
            tmp.renameTo(f);
            return b;
        } catch (Exception e) {
            return null;   // offline: try again next time
        } finally {
            if (con != null) con.disconnect();
        }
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
            File d = dest.getParentFile();
            if (d != null && !d.isDirectory() && !d.mkdirs()) throw new Exception("could not create " + d);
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
            setIndexed(c, e.id, dest);
            Log.d(TAG, "flashpoint: installed " + e.id + " → " + dest + " (" + done + " bytes)");
        } finally {
            tmp.delete();
            busy.set(false);
        }
    }

    static boolean uninstall(Context c, String id) {
        File f = installedFile(c, id);
        boolean ok = f == null || f.delete();
        if (ok) setIndexed(c, id, null);
        return ok;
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
