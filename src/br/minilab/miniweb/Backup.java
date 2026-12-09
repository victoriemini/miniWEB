package br.minilab.miniweb;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * Backup of the settings (SharedPreferences) and of the data folder (chosen covers, screenshots, saves)
 * to /sdcard/miniWEB-backup. Lets the app be reinstalled (e.g. after a signing key change) without losing anything.
 */
final class Backup {
    private Backup() { }

    static File folder() {
        return new File(Environment.getExternalStorageDirectory(), "miniWEB-backup");
    }

    static boolean alreadyExists() {
        return new File(folder(), "config.json").isFile();
    }

    static File exportData(Context c) throws Exception {
        File dest = folder();
        if (!dest.isDirectory() && !dest.mkdirs()) throw new IOException("no permission to create " + dest);
        JSONObject j = new JSONObject();
        for (Map.Entry<String, ?> e : Prefs.sp(c).getAll().entrySet()) {
            if (deviceOnly(e.getKey())) continue;
            Object v = e.getValue();
            JSONObject item = new JSONObject();
            if (v instanceof Boolean) item.put("t", "b");
            else if (v instanceof Integer) item.put("t", "i");
            else if (v instanceof Long) item.put("t", "l");
            else if (v instanceof Float) item.put("t", "f");
            else if (v instanceof Set) {
                item.put("t", "s");
                v = new JSONArray((Set<?>) v);
            } else item.put("t", "str");
            item.put("v", v instanceof Float ? ((Float) v).doubleValue() : v);
            j.put(e.getKey(), item);
        }
        Prefs.writeAtomic(new File(dest, "config.json"), j.toString(1));
        copy(Prefs.dataDir(c), new File(dest, "dados"));
        return dest;
    }

    static void importData(Context c) throws Exception {
        File origin = folder();
        JSONObject j = new JSONObject(new String(Library.readBytes(new FileInputStream(new File(origin, "config.json"))),
                StandardCharsets.UTF_8));
        SharedPreferences.Editor ed = Prefs.sp(c).edit().clear();
        Iterator<String> it = j.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (deviceOnly(k)) continue;
            JSONObject item = j.getJSONObject(k);
            switch (item.getString("t")) {
                case "b": ed.putBoolean(k, item.getBoolean("v")); break;
                case "i": ed.putInt(k, item.getInt("v")); break;
                case "l": ed.putLong(k, item.getLong("v")); break;
                case "f": ed.putFloat(k, (float) item.getDouble("v")); break;
                case "s": {
                    JSONArray a = item.getJSONArray("v");
                    Set<String> s = new HashSet<>();
                    for (int i = 0; i < a.length(); i++) s.add(a.getString(i));
                    ed.putStringSet(k, s);
                    break;
                }
                default: ed.putString(k, item.getString("v"));
            }
        }
        if (!ed.commit()) throw new IOException("could not write the settings");
        // the data folder may have changed with the restored settings
        copy(new File(origin, "dados"), Prefs.dataDir(c));
    }

    /**
     * Markers that describe the WebView internal storage (which is gone after a reinstall). Restoring them would make
     * the app think the .sav.json was already loaded, and the game would start empty, overwriting the save.
     */
    private static boolean deviceOnly(String gameKey) {
        // idcache: path → content id, rebuilt automatically (and paths may differ on another device)
        return gameKey.startsWith("savehash:") || gameKey.startsWith("limpar:") || gameKey.equals("idcache");
    }

    /** Copies the whole folder, except the thumbnail cache (rebuilt automatically). */
    private static void copy(File de, File para) throws IOException {
        File[] fs = de.listFiles();
        if (fs == null) return;
        if (!para.isDirectory() && !para.mkdirs()) throw new IOException("no permission to create " + para);
        for (File f : fs) {
            if (f.isDirectory()) {
                copy(f, new File(para, f.getName()));
            } else if (!f.getName().matches("[0-9a-f]+_.*") && !f.getName().endsWith(".tmp")) {
                try (InputStream in = new FileInputStream(f); OutputStream out = new FileOutputStream(new File(para, f.getName()))) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
            }
        }
    }
}
