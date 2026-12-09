package br.minilab.miniweb;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Identity of each game: the key used to store save, settings, cover and "last played".
 *
 * <p>Format {@code source:id}. The id comes from the game's {@code miniweb.json} ("id" field, e.g. {@code flashpoint:<uuid>},
 * {@code itch:<id>}) or, without it, from a content fingerprint ({@code local:<hash>}): renaming or moving the
 * file does not change the key.</p>
 *
 * <p>When the content changes (game updated in place), the new key inherits the old one through the file name, so
 * the save is not lost. The first time a key shows up, data stored by name (versions up to 0.8) is moved
 * to it.</p>
 */
final class GameId {
    private static final String TAG = "miniWEB";
    private static final String K_CACHE = "idcache";    // path → {t, n, k}: avoids rereading the file (this device only)
    private static final String K_IDS = "ids";          // content id → storage key
    private static final String K_ALIASES = "apelidos"; // file name → {s: key, p: path}

    private GameId() { }

    /** File name without .web/.swf. */
    static String baseName(String file) {
        String low = file.toLowerCase(Locale.ROOT);
        if (low.endsWith(".web") || low.endsWith(".swf")) return file.substring(0, file.length() - 4);
        return file;
    }

    static boolean isSwf(File f) {
        return f.getName().toLowerCase(Locale.ROOT).endsWith(".swf");
    }

    /** Storage key of the game. Reads the file the first time: call it off the UI thread. */
    static synchronized String keyFor(Context c, File f) {
        SharedPreferences sp = Prefs.sp(c);
        String id = contentId(c, f);
        String name = baseName(f.getName());
        try {
            JSONObject ids = new JSONObject(sp.getString(K_IDS, "{}"));
            JSONObject aliases = new JSONObject(sp.getString(K_ALIASES, "{}"));
            String s = ids.optString(id, "");
            if (s.isEmpty()) {
                JSONObject a = aliases.optJSONObject(name);
                String previous = a != null ? a.optString("p", "") : "";
                if (a != null && (previous.equals(f.getAbsolutePath()) || !new File(previous).exists())) {
                    s = a.optString("s", id);       // same file with new content (update)
                    Log.d(TAG, "ident: " + id + " inherits " + s + " (" + name + ")");
                } else {
                    s = id;
                    migrateLegacy(c, name, f, s);
                }
                ids.put(id, s);
            }
            JSONObject a = aliases.optJSONObject(name);
            if (a == null || !s.equals(a.optString("s")) || !f.getAbsolutePath().equals(a.optString("p"))) {
                aliases.put(name, new JSONObject().put("s", s).put("p", f.getAbsolutePath()));
            }
            sp.edit().putString(K_IDS, ids.toString()).putString(K_ALIASES, aliases.toString()).apply();
            return s;
        } catch (Exception e) {
            Log.w(TAG, "ident: failed", e);
            return id;
        }
    }

    /** Safe file name (no ':' etc.). */
    static String fileFor(String gameKey) {
        return Controls.safeFileName(gameKey);
    }

    // ---------------------------------------------------------------- content id

    private static String contentId(Context c, File f) {
        SharedPreferences sp = Prefs.sp(c);
        String p = f.getAbsolutePath();
        try {
            JSONObject cache = new JSONObject(sp.getString(K_CACHE, "{}"));
            JSONObject e = cache.optJSONObject(p);
            if (e != null && e.optLong("t") == f.lastModified() && e.optLong("n") == f.length()) {
                return e.getString("k");
            }
            String k = compute(f);
            cache.put(p, new JSONObject().put("t", f.lastModified()).put("n", f.length()).put("k", k));
            sp.edit().putString(K_CACHE, cache.toString()).apply();
            return k;
        } catch (Exception ex) {
            return compute(f);
        }
    }

    /** Read from the file: "id" from miniweb.json, otherwise a fingerprint (zip: names+CRC of the index; swf: bytes). */
    static String compute(File f) {
        try {
            if (isSwf(f)) return "local:" + hash(f);
            try (ZipFile z = new ZipFile(f)) {
                String fp = Flashpoint.zipId(z);
                if (fp != null) return Flashpoint.KEY_PREFIX + fp;
                ZipEntry cfg = z.getEntry(Library.rootOf(z) + "miniweb.json");
                if (cfg != null) {
                    try (InputStream in = z.getInputStream(cfg)) {
                        String id = new JSONObject(new String(Library.readBytes(in), StandardCharsets.UTF_8))
                                .optString("id", "").trim();
                        if (id.matches("[a-z0-9]+:[A-Za-z0-9._-]+")) return id;
                    }
                }
                List<String> l = new ArrayList<>();
                Enumeration<? extends ZipEntry> en = z.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    if (e.isDirectory() || e.getName().startsWith("__MACOSX/")) continue;
                    l.add(e.getName() + "|" + Long.toHexString(e.getCrc()) + "|" + e.getSize());
                }
                Collections.sort(l);
                MessageDigest md = MessageDigest.getInstance("SHA-1");
                for (String s : l) md.update((s + "\n").getBytes(StandardCharsets.UTF_8));
                return "local:" + hex(md.digest()).substring(0, 16);
            }
        } catch (Exception e) {
            // unreadable file: uses the name (old behavior)
            return "nome:" + Controls.safeFileName(baseName(f.getName())).replaceAll("[^A-Za-z0-9._-]", "_");
        }
    }

    private static String hash(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        try (InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[1 << 16];
            int n;
            while ((n = in.read(b)) != -1) md.update(b, 0, n);
        }
        return hex(md.digest()).substring(0, 16);
    }

    private static String hex(byte[] d) {
        StringBuilder sb = new StringBuilder();
        for (byte x : d) sb.append(String.format(Locale.ROOT, "%02x", x));
        return sb.toString();
    }

    // ---------------------------------------------------------------- migration (data stored by name)

    private static void migrateLegacy(Context c, String name, File f, String s) {
        String stale = Controls.safeFileName(name), renamed = fileFor(s);
        int n = 0;
        n += move(new File(Prefs.subDir(c, "jogos"), stale + ".json"), new File(Prefs.subDir(c, "jogos"), renamed + ".json"));
        n += move(new File(Prefs.subDir(c, "capas"), stale + ".png"), new File(Prefs.subDir(c, "capas"), renamed + ".png"));
        n += move(new File(Prefs.subDir(c, "capas"), stale + ".tela.png"), new File(Prefs.subDir(c, "capas"), renamed + ".tela.png"));
        n += move(new File(Prefs.subDir(c, "saves"), name + ".sav.json"), new File(Prefs.subDir(c, "saves"), renamed + ".sav.json"));
        SharedPreferences sp = Prefs.sp(c);
        SharedPreferences.Editor ed = sp.edit();
        // the WebView origin changes with the key: without the old marker, the .sav.json is restored on first launch
        ed.remove("savehash:" + name);
        if (sp.getBoolean("limpar:" + name, false)) {
            ed.remove("limpar:" + name).putBoolean("limpar:" + s, true);
            n++;
        }
        try {
            JSONObject j = new JSONObject(sp.getString("jogados", "{}"));
            if (j.has(f.getPath())) {
                j.put(s, j.getLong(f.getPath()));
                j.remove(f.getPath());
                ed.putString("jogados", j.toString());
                n++;
            }
        } catch (Exception ignored) { }
        ed.apply();
        if (n > 0) Log.d(TAG, "ident: migrated " + n + " items from \"" + name + "\" to " + s);
    }

    private static int move(File de, File para) {
        if (!de.isFile() || para.exists()) return 0;
        return de.renameTo(para) ? 1 : 0;
    }
}
