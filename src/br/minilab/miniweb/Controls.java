package br.minilab.miniweb;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Controller profiles (handheld button → game key) and per-game settings.
 * Stored in the data folder: perfis/<name>.json and jogos/<game key>.json (see GameId).
 */
final class Controls {
    private Controls() { }

    /** Handheld buttons, in the order of the Gamepad API "standard" mapping. */
    static final String[] BUTTONS = {"A", "B", "X", "Y", "L1", "R1", "L2", "R2", "SELECT", "START",
            "THUMBL", "THUMBR", "DPAD_UP", "DPAD_DOWN", "DPAD_LEFT", "DPAD_RIGHT", "MODE"};
    static final String[] BUTTON_LABELS = {"A", "B", "X", "Y", "L1", "R1", "L2", "R2", "Select", "Start",
            null, null, null, null, null, null, null};   // translated: see buttonLabel
    private static final int[] BUTTON_LABEL_RES = {R.string.btn_l3, R.string.btn_r3, R.string.btn_dpad_up,
            R.string.btn_dpad_down, R.string.btn_dpad_left, R.string.btn_dpad_right, R.string.btn_home};
    /** Keys offered in the editor (JavaScript key names). */
    static final String[] KEYS = {"", "ArrowUp", "ArrowDown", "ArrowLeft", "ArrowRight", "Space", "Enter",
            "Escape", "Shift", "Control", "Alt", "Tab", "Backspace", "Z", "X", "C", "V", "A", "S", "D", "W",
            "Q", "E", "R", "F", "P", "M", "I", "J", "K", "L", "1", "2", "3", "4", "5"};

    static final String PROFILE_FROM_GAME = "";          // uses only the game's miniweb.json
    // orientation values as stored in configs and miniweb.json (legacy Portuguese values; English aliases are accepted)
    static final String ORIENT_FREE = "livre";
    static final String ORIENT_LANDSCAPE = "paisagem";
    static final String ORIENT_PORTRAIT = "retrato";

    /** Accepts the English values in miniweb.json ("landscape", "portrait", "free") as well as the stored ones. */
    static String normalizeOrientation(String o) {
        if (o == null) return null;
        switch (o) {
            case "landscape": return ORIENT_LANDSCAPE;
            case "portrait": return ORIENT_PORTRAIT;
            case "free": return ORIENT_FREE;
            default: return o;
        }
    }

    /** Reads a miniweb.json value by its English key, falling back to the original Portuguese key. */
    static String optString(JSONObject o, String key, String legacyKey) {
        return o.has(key) ? o.optString(key, "") : o.optString(legacyKey, "");
    }

    // ---------------------------------------------------------------- profiles

    static File profilesDir(Context c) { return Prefs.subDir(c, "perfis"); }

    static List<String> profiles(Context c) {
        List<String> r = new ArrayList<>();
        File[] fs = profilesDir(c).listFiles();
        if (fs != null) for (File f : fs) {
            String n = f.getName();
            if (n.endsWith(".json")) r.add(n.substring(0, n.length() - 5));
        }
        Collections.sort(r, String.CASE_INSENSITIVE_ORDER);
        return r;
    }

    /** Button → key map of the profile (keys from BUTTONS). */
    static JSONObject readProfile(Context c, String name) {
        if (name == null || name.isEmpty()) return new JSONObject();
        try {
            JSONObject o = new JSONObject(readBytes(new File(profilesDir(c), safeFileName(name) + ".json")));
            JSONObject t = o.has("keyboard") ? o.optJSONObject("keyboard") : o.optJSONObject("teclado");
            return t != null ? t : new JSONObject();
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    static void writeProfile(Context c, String name, JSONObject keyboard) throws Exception {
        JSONObject o = new JSONObject().put("nome", name).put("teclado", keyboard);
        Prefs.writeAtomic(new File(profilesDir(c), safeFileName(name) + ".json"), o.toString(2));
    }

    static void deleteProfile(Context c, String name) {
        new File(profilesDir(c), safeFileName(name) + ".json").delete();
    }

    static String defaultProfile(Context c) { return Prefs.sp(c).getString("perfilPadrao", PROFILE_FROM_GAME); }
    static void setDefaultProfile(Context c, String n) { Prefs.sp(c).edit().putString("perfilPadrao", n).apply(); }

    // ---------------------------------------------------------------- per game

    static final class GameConfig {
        String profile = null;          // null = follows the app default; "" = only the game's own; name = profile
        String orientation = null;      // null = from the game; livre (free) | paisagem (landscape) | retrato (portrait)
        Boolean gamepad = null;        // null = from the game
        Boolean cursor = null;         // stick cursor; null = automatic (on for Flash games)
        JSONObject patches = null;     // game patch pack (GamePatch): {"on": bool, option: bool}; null = defaults
    }

    static File configFile(Context c, String gameKey) {
        return new File(Prefs.subDir(c, "jogos"), GameId.fileFor(gameKey) + ".json");
    }

    static GameConfig readConfig(Context c, String gameKey) {
        GameConfig cj = new GameConfig();
        try {
            JSONObject o = new JSONObject(readBytes(configFile(c, gameKey)));
            if (o.has("perfil")) cj.profile = o.getString("perfil");
            if (o.has("orientacao")) cj.orientation = o.getString("orientacao");
            if (o.has("gamepad")) cj.gamepad = o.getBoolean("gamepad");
            if (o.has("cursor")) cj.cursor = o.getBoolean("cursor");
            if (o.has("patches")) cj.patches = o.getJSONObject("patches");
        } catch (Exception ignored) { }
        return cj;
    }

    static void writeConfig(Context c, String gameKey, GameConfig cj) throws Exception {
        JSONObject o = new JSONObject();
        if (cj.profile != null) o.put("perfil", cj.profile);
        if (cj.orientation != null) o.put("orientacao", cj.orientation);
        if (cj.gamepad != null) o.put("gamepad", cj.gamepad);
        if (cj.cursor != null) o.put("cursor", cj.cursor);
        if (cj.patches != null && cj.patches.length() > 0) o.put("patches", cj.patches);
        File f = configFile(c, gameKey);
        if (o.length() == 0) f.delete();
        else Prefs.writeAtomic(f, o.toString(2));
    }

    // ---------------------------------------------------------------- utilities

    static String buttonLabel(Context c, String button) {
        int i = Arrays.asList(BUTTONS).indexOf(button);
        if (i < 0) return button;
        return BUTTON_LABELS[i] != null ? BUTTON_LABELS[i] : c.getString(BUTTON_LABEL_RES[i - 10]);
    }

    static String keyLabel(Context c, String t) {
        return t == null || t.isEmpty() ? c.getString(R.string.key_none) : t;
    }

    static String safeFileName(String s) {
        return s.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
    }

    static String readBytes(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) != -1) out.write(b, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
