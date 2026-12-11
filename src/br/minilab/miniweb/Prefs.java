package br.minilab.miniweb;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** App preferences and the folders that depend on them. */
final class Prefs {
    static final String SAVE_DATA_FOLDER = "dados";
    static final String SAVE_NEXT_TO_GAME = "ao_lado";
    static final String SAVE_CUSTOM = "personalizada";

    private Prefs() { }

    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("miniweb", Context.MODE_PRIVATE);
    }

    /** UI language: "" follows the device (English if it is neither English nor Portuguese), "en" or "pt". */
    static String language(Context c) { return sp(c).getString("language", ""); }

    static void setLanguage(Context c, String code) { sp(c).edit().putString("language", code).commit(); }

    /** Wraps a base context with the language chosen in Settings, if any. */
    static Context withLanguage(Context base) {
        String code = language(base);
        if (code.isEmpty()) return base;
        java.util.Locale l = new java.util.Locale(code);
        java.util.Locale.setDefault(l);
        android.content.res.Configuration cfg = new android.content.res.Configuration(base.getResources().getConfiguration());
        cfg.setLocale(l);
        return base.createConfigurationContext(cfg);
    }

    /** On-screen gamepad on or off (pause menu). 0.15.18 kept "padTela" = auto / always / never. */
    static boolean padShow(Context c) { return sp(c).getBoolean("padMostrar", !"never".equals(sp(c).getString("padTela", ""))); }
    static void setPadShow(Context c, boolean v) { sp(c).edit().putBoolean("padMostrar", v).apply(); }
    /** Hide the on-screen gamepad while a gamepad, keyboard or mouse is connected (settings, as in AetherSX2). */
    static boolean padHide(Context c) { return sp(c).getBoolean("padEsconder", !"always".equals(sp(c).getString("padTela", ""))); }
    static void setPadHide(Context c, boolean v) { sp(c).edit().putBoolean("padEsconder", v).apply(); }
    static boolean confirmExit(Context c) { return sp(c).getBoolean("confirmExit", true); }
    static void setConfirmExit(Context c, boolean v) { sp(c).edit().putBoolean("confirmExit", v).apply(); }
    static boolean setupDone(Context c) { return sp(c).getBoolean("assistente", false); }
    static void setSetupDone(Context c, boolean v) { sp(c).edit().putBoolean("assistente", v).apply(); }

    static boolean canReadFiles() {
        return Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager();
    }

    // ---------------------------------------------------------------- data folder

    /** "" = default (Android/data/br.minilab.miniweb/files). */
    static String chosenDataDir(Context c) { return sp(c).getString("dados", ""); }
    static void setDataDir(Context c, String p) { sp(c).edit().putString("dados", p == null ? "" : p).apply(); }

    static File dataDir(Context c) {
        String p = chosenDataDir(c);
        File f = null;
        if (!p.isEmpty() && canReadFiles()) {
            f = new File(p);
            if (!f.isDirectory() && !f.mkdirs()) f = null;
        }
        if (f == null) f = c.getExternalFilesDir(null);
        if (f == null) f = c.getFilesDir();
        return f;
    }

    static File subDir(Context c, String name) {
        File f = new File(dataDir(c), name);
        f.mkdirs();
        return f;
    }

    static File coversDir(Context c) {
        File f = new File(c.getCacheDir(), "capas");
        f.mkdirs();
        return f;
    }

    // ---------------------------------------------------------------- saves

    static String saveMode(Context c) { return sp(c).getString("saveModo", SAVE_DATA_FOLDER); }
    static void setSaveMode(Context c, String m) { sp(c).edit().putString("saveModo", m).apply(); }
    static String customSaveDir(Context c) { return sp(c).getString("saveDir", ""); }
    static void setCustomSaveDir(Context c, String p) { sp(c).edit().putString("saveDir", p).apply(); }

    /** Save file extension (JSON inside, like other emulators' .sav hold their own formats). */
    static final String SAV = ".sav";
    /** Extension up to 0.16.0, renamed to .sav when found. */
    static final String SAV_LEGACY = ".sav.json";

    /**
     * Save file of a game. gamePath may be null (opened only as content://).
     * In folders the user sees (next to the game, custom) the file uses the game name;
     * in the data folder, the key (survives renaming the game).
     * Savestates sit next to it: <name>.state1, .state2, ... (RetroArch's naming).
     */
    static File saveFile(Context c, String gamePath, String baseName, String gameKey) {
        File d = saveDir(c, gamePath);
        // the name may be a title ("Adventure Time: ..."): characters shared storage refuses become "_"
        return migrated(new File(d, (d == null || isDataSaves(c, d) ? GameId.fileFor(gameKey) : Controls.safeFileName(baseName)) + SAV));
    }

    /** Savestate file of slot n, next to the save file. */
    static File stateFile(File saveFile, int slot) {
        String n = saveFile.getName();
        return new File(saveFile.getParentFile(), n.substring(0, n.length() - SAV.length()) + ".state" + slot);
    }

    private static File saveDir(Context c, String gamePath) {
        String mode = saveMode(c);
        if (SAVE_NEXT_TO_GAME.equals(mode) && gamePath != null && canReadFiles()) {
            File parent = new File(gamePath).getParentFile();
            if (parent != null) return parent;
        }
        if (SAVE_CUSTOM.equals(mode) && canReadFiles()) {
            String p = customSaveDir(c);
            if (!p.isEmpty()) {
                File d = new File(p);
                if (d.isDirectory() || d.mkdirs()) return d;
            }
        }
        return subDir(c, "saves");
    }

    private static boolean isDataSaves(Context c, File d) {
        return d.equals(subDir(c, "saves"));
    }

    /** A <name>.sav.json from 0.16.0 or older becomes <name>.sav. */
    private static File migrated(File sav) {
        if (sav.exists()) return sav;
        String p = sav.getPath();
        File old = new File(p.substring(0, p.length() - SAV.length()) + SAV_LEGACY);
        if (old.exists() && !old.renameTo(sav)) return old;
        return sav;
    }

    static String saveDescription(Context c) {
        String m = saveMode(c);
        if (SAVE_NEXT_TO_GAME.equals(m)) return c.getString(R.string.save_next_to_game);
        if (SAVE_CUSTOM.equals(m)) {
            String p = customSaveDir(c);
            return c.getString(R.string.save_custom, p.isEmpty() ? c.getString(R.string.save_pick_folder) : p);
        }
        return c.getString(R.string.save_in_data_folder, new File(dataDir(c), "saves").getPath());
    }

    // ---------------------------------------------------------------- library

    static final class Folder {
        final String path;
        final boolean recursive;
        Folder(String path, boolean recursive) { this.path = path; this.recursive = recursive; }
    }

    static List<Folder> folders(Context c) {
        List<Folder> r = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp(c).getString("pastas", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                r.add(new Folder(o.getString("caminho"), o.optBoolean("subpastas", true)));
            }
        } catch (Exception ignored) { }
        return r;
    }

    static void setFolders(Context c, List<Folder> l) {
        JSONArray a = new JSONArray();
        try {
            for (Folder p : l) a.put(new JSONObject().put("caminho", p.path).put("subpastas", p.recursive));
        } catch (Exception ignored) { }
        sp(c).edit().putString("pastas", a.toString()).apply();
    }

    static void addFolder(Context c, String path, boolean recursive) {
        List<Folder> l = folders(c);
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i).path.equals(path)) { l.remove(i); break; }
        }
        l.add(new Folder(path, recursive));
        setFolders(c, l);
    }

    static List<String> looseGames(Context c) {
        List<String> r = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp(c).getString("jogos", "[]"));
            for (int i = 0; i < a.length(); i++) r.add(a.getString(i));
        } catch (Exception ignored) { }
        return r;
    }

    static void setLooseGames(Context c, List<String> l) {
        sp(c).edit().putString("jogos", new JSONArray(l).toString()).apply();
    }

    static String gridMode(Context c) { return sp(c).getString("grade", "grande"); }
    static void setGridMode(Context c, String m) { sp(c).edit().putString("grade", m).apply(); }
    static String sortOrder(Context c) { return sp(c).getString("ordem", "az"); }
    static void setSortOrder(Context c, String m) { sp(c).edit().putString("ordem", m).apply(); }

    static long lastPlayed(Context c, String gameKey) {
        try { return new JSONObject(sp(c).getString("jogados", "{}")).optLong(gameKey, 0); }
        catch (Exception e) { return 0; }
    }

    // ---------------------------------------------------------------- favorites and play time (per key)

    static boolean isFavorite(Context c, String gameKey) {
        try { return new JSONObject(sp(c).getString("favoritos", "{}")).has(gameKey); }
        catch (Exception e) { return false; }
    }

    static void setFavorite(Context c, String gameKey, boolean yes) {
        try {
            JSONObject o = new JSONObject(sp(c).getString("favoritos", "{}"));
            if (yes) o.put(gameKey, System.currentTimeMillis()); else o.remove(gameKey);
            sp(c).edit().putString("favoritos", o.toString()).apply();
        } catch (Exception ignored) { }
    }

    /** Accumulated play time, in milliseconds. */
    static long playTime(Context c, String gameKey) {
        try { return new JSONObject(sp(c).getString("tempos", "{}")).optLong(gameKey, 0); }
        catch (Exception e) { return 0; }
    }

    static synchronized void addPlayTime(Context c, String gameKey, long ms) {
        if (gameKey == null || ms <= 0) return;
        try {
            JSONObject o = new JSONObject(sp(c).getString("tempos", "{}"));
            o.put(gameKey, o.optLong(gameKey, 0) + ms);
            sp(c).edit().putString("tempos", o.toString()).apply();
        } catch (Exception ignored) { }
    }

    static void markPlayed(Context c, String gameKey) {
        try {
            JSONObject o = new JSONObject(sp(c).getString("jogados", "{}"));
            o.put(gameKey, System.currentTimeMillis());
            sp(c).edit().putString("jogados", o.toString()).apply();
        } catch (Exception ignored) { }
    }

    // ---------------------------------------------------------------- paths from the Android picker

    static String pathFromTree(Uri u) {
        try { return pathFromId(DocumentsContract.getTreeDocumentId(u)); }
        catch (Exception e) { return null; }
    }

    static String pathFromDocument(Uri u) {
        try { return pathFromId(DocumentsContract.getDocumentId(u)); }
        catch (Exception e) { return null; }
    }

    private static String pathFromId(String id) {
        if (id == null) return null;
        if (id.startsWith("raw:")) return id.substring(4);
        int k = id.indexOf(':');
        if (k < 0) return null;
        String vol = id.substring(0, k), rest = id.substring(k + 1);
        String base;
        if ("primary".equalsIgnoreCase(vol)) base = Environment.getExternalStorageDirectory().getPath();
        else if (vol.matches("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")) base = "/storage/" + vol;
        else return null;   // Downloads, Drive etc.: no file path
        return rest.isEmpty() ? base : base + "/" + rest;
    }

    // ---------------------------------------------------------------- utilities

    static void writeAtomic(File f, String contentFrame) throws IOException {
        File parent = f.getParentFile();
        if (parent != null) parent.mkdirs();
        File tmp = new File(parent, f.getName() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(contentFrame.getBytes(StandardCharsets.UTF_8));
            o.getFD().sync();
        }
        if (!tmp.renameTo(f)) {
            f.delete();
            if (!tmp.renameTo(f)) throw new IOException("could not write " + f);
        }
    }
}
