package br.minilab.miniweb;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.Inflater;

/**
 * Patch pack of one Flashpoint game (assets/patches/&lt;id&gt;/patch.json): changes applied while the game is served,
 * never to the game file. Each pack can be switched off (whole or by option) in the game settings.
 *
 * patch.json: options [{id, label{pt,en}, default}], files [{path, swfpatch | replace{from: to} (to may hold {Key:<DOM code>}, e.g. {Key:Space}: the button that sends it), option?, needs?,
 * inputs?}] (inputs: input modes, as InputDevices, the file applies in; the mode when the game opens counts),
 * gameTouch {gamepad|touch|keyboard: bool} (whether a finger on the game reaches it in that mode; default true),
 * touchPad (the game's on-screen gamepad, see VirtualPad),
 * keyboard {button: key} (the pack's controller profile), turbo {button: key}, stickKeys, l2Cursor, cursorHidden
 * (cursorAt points with real hover moves but the app's cursor is never drawn; right stick and R2 do nothing),
 * cheats [{type: toggle|action, call, label{pt,en}, scene?}], script (JavaScript file run in the Flash page).
 */
final class GamePatch {
    private static final String TAG = "miniWEB";
    static final String ON = "on";

    final String id;
    final JSONObject json;
    private final Map<String, Boolean> options = new HashMap<>();
    private final Map<String, byte[]> cache = new HashMap<>();
    private final Context app;
    /** Input mode when the game opened (InputDevices.GAMEPAD / KEYBOARD / TOUCH): picks the files with "inputs". */
    String inputMode = InputDevices.TOUCH;

    private GamePatch(Context c, String id, JSONObject json, JSONObject saved) {
        this.app = c.getApplicationContext();
        this.id = id;
        this.json = json;
        for (Option o : options(json)) options.put(o.id, saved != null && saved.has(o.id) ? saved.optBoolean(o.id) : o.def);
    }

    static final class Option {
        final String id, label;
        final boolean def;
        Option(String id, String label, boolean def) { this.id = id; this.label = label; this.def = def; }
    }

    /** The game's pack, or null when there is none. */
    static JSONObject read(Context c, String fpId) {
        lang = c.getResources().getConfiguration().getLocales().get(0).getLanguage();
        if (fpId == null || !fpId.matches("[A-Za-z0-9-]+")) return null;
        try (InputStream in = c.getAssets().open("patches/" + fpId + "/patch.json")) {
            return new JSONObject(new String(readAll(in), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    /** Active pack of a game with the options saved in its settings; null when there is none or it is off. */
    static GamePatch load(Context c, String fpId, JSONObject saved) {
        JSONObject j = read(c, fpId);
        if (j == null) return null;
        if (saved != null && !saved.optBoolean(ON, true)) {
            Log.d(TAG, "patch: " + fpId + " switched off");
            return null;
        }
        GamePatch p = new GamePatch(c, fpId, j, saved);
        Log.d(TAG, "patch: " + fpId + " options " + p.options);
        return p;
    }

    static List<Option> options(JSONObject j) {
        List<Option> r = new ArrayList<>();
        JSONArray a = j.optJSONArray("options");
        if (a != null) for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) r.add(new Option(o.optString("id"), label(o.opt("label")), o.optBoolean("default", true)));
        }
        return r;
    }

    /** Text in the app language (objects {pt, en}) or the plain string. */
    /** The app's interface language (it can be fixed in the settings, apart from the device's). */
    private static String lang;

    static String label(Object o) {
        if (o instanceof JSONObject) {
            JSONObject l = (JSONObject) o;
            String lang = GamePatch.lang != null ? GamePatch.lang : Locale.getDefault().getLanguage();
            return l.has(lang) ? l.optString(lang) : l.optString("en", l.optString("pt", ""));
        }
        return o == null ? "" : String.valueOf(o);
    }

    boolean opt(String name) {
        Boolean b = options.get(name);
        return b != null && b;
    }

    String name() { return label(json.opt("name")); }

    /** JavaScript run in the Flash page (null if none). */
    String script() {
        String f = json.optString("script", "");
        if (f.isEmpty()) return null;
        try (InputStream in = app.getAssets().open("patches/" + id + "/" + f)) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Log.w(TAG, "patch: missing script " + f);
            return null;
        }
    }

    /** Whether a finger on the game reaches it in this input mode ("gameTouch"; default yes). */
    boolean gameTouch(String mode) {
        JSONObject t = json.optJSONObject("gameTouch");
        return t == null || t.optBoolean(mode, true);
    }

    /** Options for the page script: {option: on/off}. */
    String optionsJson() {
        return new JSONObject(options).toString();
    }

    interface Source { byte[] read() throws IOException; }

    /**
     * Patched content of a game file (path relative to the movie folder), or null to serve the original.
     * spaceLabel: name of the gamepad button that sends Space (null if none), for the on-screen instructions.
     * keyLabel: gamepad button label for a key ("{Key:KeyZ}" in a "replace" text; "{Space}" = "{Key:Space}"), or null.
     */
    synchronized byte[] serve(String rel, Source original, String spaceLabel, java.util.function.Function<String, String> keyLabel) {
        JSONArray files = json.optJSONArray("files");
        if (files == null || rel == null) return null;
        String key = rel + "|" + spaceLabel;
        if (cache.containsKey(key)) return cache.get(key);
        byte[] out = null;
        for (int i = 0; i < files.length(); i++) {
            JSONObject f = files.optJSONObject(i);
            if (f == null || !rel.equalsIgnoreCase(f.optString("path"))) continue;
            String o = f.optString("option", "");
            if (!o.isEmpty() && !opt(o)) continue;
            JSONArray modes = f.optJSONArray("inputs");
            if (modes != null && !modes.toString().contains("\"" + inputMode + "\"")) continue;
            String needs = f.optString("needs", "");
            if (needs.equals("space") && spaceLabel == null) continue;
            if (needs.equals("spaceKey") && (spaceLabel == null || spaceLabel.length() > 2)) continue;
            try {
                byte[] src = out != null ? out : original.read();
                if (f.has("swfpatch")) {
                    byte[] p;
                    try (InputStream in = app.getAssets().open("patches/" + id + "/" + f.getString("swfpatch"))) { p = readAll(in); }
                    byte[] r = applySwf(src, p);
                    if (r == null) { Log.w(TAG, "patch: " + rel + " is not the expected version, served unchanged"); continue; }
                    out = r;
                } else if (f.has("replace")) {
                    String s = new String(src, StandardCharsets.UTF_8);
                    JSONObject rep = f.getJSONObject("replace");
                    Iterator<String> it = rep.keys();
                    while (it.hasNext()) {
                        String from = it.next();
                        String to = keyPlaceholders(rep.getString(from).replace("{Space}", "{Key:Space}"), keyLabel);
                        s = s.replace(from, to);
                    }
                    out = s.getBytes(StandardCharsets.UTF_8);
                }
                Log.d(TAG, "patch: " + rel + " patched (" + (out == null ? 0 : out.length) + " bytes)");
            } catch (Exception e) {
                Log.w(TAG, "patch: failed on " + rel, e);
            }
        }
        cache.put(key, out);
        return out;
    }

    private static final java.util.regex.Pattern KEY_PLACEHOLDER = java.util.regex.Pattern.compile("\\{Key:([A-Za-z0-9]+)\\}");

    /** "{Key:Space}", "{Key:KeyZ}"... -> the gamepad button that sends that key ("" when none does). */
    static String keyPlaceholders(String s, java.util.function.Function<String, String> keyLabel) {
        java.util.regex.Matcher m = KEY_PLACEHOLDER.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String l = keyLabel == null ? null : keyLabel.apply(m.group(1));
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(l == null ? "" : l));
        }
        m.appendTail(out);
        return out.toString();
    }

    // ---------------------------------------------------------------- .swfpatch (tools/flash/swfdiff.py)

    /** Applies a tag-level patch; null if the movie is not the one the patch was made for. */
    static byte[] applySwf(byte[] swf, byte[] patch) throws Exception {
        if (swf.length < 8 || patch.length < 29 || patch[0] != 'M' || patch[1] != 'W' || patch[2] != 'S' || patch[3] != 'P'
                || patch[4] != 1) return null;
        byte[] body;
        if (swf[0] == 'C' && swf[1] == 'W' && swf[2] == 'S') {
            int len = ByteBuffer.wrap(swf, 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt() - 8;
            Inflater inf = new Inflater();
            inf.setInput(swf, 8, swf.length - 8);
            body = new byte[len];
            int n = 0;
            while (n < len && !inf.finished()) {
                int k = inf.inflate(body, n, len - n);
                if (k == 0 && (inf.needsInput() || inf.needsDictionary())) break;
                n += k;
            }
            inf.end();
            if (n != len) return null;
        } else if (swf[0] == 'F' && swf[1] == 'W' && swf[2] == 'S') {
            body = Arrays.copyOfRange(swf, 8, swf.length);
        } else {
            return null;
        }
        byte[] sha = MessageDigest.getInstance("SHA-1").digest(body);
        if (!Arrays.equals(sha, Arrays.copyOfRange(patch, 5, 25))) return null;
        // tag table of the original
        int nbits = (body[0] & 0xff) >> 3;
        int p = (5 + 4 * nbits + 7) / 8 + 4;
        int headLen = p;
        List<int[]> tags = new ArrayList<>();
        while (p < body.length) {
            int cl = (body[p] & 0xff) | (body[p + 1] & 0xff) << 8;
            int ln = cl & 0x3f, hl = 2;
            if (ln == 0x3f) {
                ln = ByteBuffer.wrap(body, p + 2, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
                hl = 6;
            }
            tags.add(new int[]{p, hl + ln});
            p += hl + ln;
        }
        ByteBuffer pb = ByteBuffer.wrap(patch).order(ByteOrder.LITTLE_ENDIAN);
        pb.position(25);
        int ops = pb.getInt();
        ByteArrayOutputStream out = new ByteArrayOutputStream(body.length + 65536);
        out.write(new byte[8], 0, 8);
        out.write(body, 0, headLen);
        for (int i = 0; i < ops; i++) {
            int type = pb.get();
            if (type == 0) {
                int first = pb.getInt(), count = pb.getInt();
                if (count == 0) continue;
                int[] a = tags.get(first), b = tags.get(first + count - 1);
                out.write(body, a[0], b[0] + b[1] - a[0]);
            } else if (type == 1) {
                int len = pb.getInt();
                out.write(patch, pb.position(), len);
                pb.position(pb.position() + len);
            } else {
                return null;
            }
        }
        byte[] r = out.toByteArray();
        r[0] = 'F'; r[1] = 'W'; r[2] = 'S'; r[3] = swf[3];
        ByteBuffer.wrap(r, 4, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(r.length);
        return r;
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[1 << 15];
        int n;
        while ((n = in.read(b)) != -1) out.write(b, 0, n);
        return out.toByteArray();
    }
}
