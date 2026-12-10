package br.minilab.miniweb;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.Log;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * On-screen gamepad, as in emulators. The layout comes from assets/pad/default.json and follows the design of
 * RetroArch overlays: relative positions, a touch area separate from the drawing, a D-pad read by the finger's angle
 * (8 directions, diagonals press two keys) and a pressed control whose touch area grows while held.
 *
 * A game's patch can bring its own layout (patch.json "touchPad": "landscape" / "portrait" in the same format, and
 * "send": {"B": "DPAD_UP"} to make a button act as another one), as RetroArch overlays per game. It can also have
 * states, switched by its page script for each screen of the game (MiniWebPad.padState(name)):
 * "states": {"name": {"show": ["DPAD", "A"], "icons": {"A": "check"}, "send": {...}}}, "state": "first state"
 * (a state's "send" replaces the general one while it is active; {} = no remapping). A control left out
 * of the state fades away and takes no touch (only after the finger on it lets go); a button with an icon shows it
 * instead of its letter. Icons are outline SVGs: the pack's icons/&lt;name&gt;.svg, else assets/pad/icons/&lt;name&gt;.svg
 * (Tabler Icons). An unknown state shows every control with its letter.
 *
 * Each touch becomes the key code a physical gamepad sends (KEYCODE_BUTTON_A, KEYCODE_DPAD_UP...): the player handles
 * it like the real gamepad (per-game mapping, patches, menus). Multi-touch: every finger is tracked on its own; a key
 * is released only when no finger holds it; a finger that starts on the D-pad keeps steering it if it slides off. A
 * touch that starts outside the controls goes to the game.
 */
final class VirtualPad extends View {

    interface Listener {
        void onPadKey(int keyCode, boolean down);

        void onPadMenu();
    }

    static final int MENU = -1;
    private static final String TAG = "miniWEB";

    private static final class Control {
        final boolean dpad;
        final int key;          // button: key code or MENU
        final String label;
        final String name;      // "DPAD" or the key name of patch.json ("A", "START"...)
        final boolean round;
        final RectF r = new RectF();   // drawing; the touch area is this scaled by hitScale (holdScale when held)
        float alpha = 1;        // fades toward 0 when the state hides it
        String icon;            // icon of the current state, or null (the letter)

        Control(boolean dpad, int key, String label, String name, boolean round) {
            this.dpad = dpad;
            this.key = key;
            this.label = label;
            this.name = name;
            this.round = round;
        }
    }

    private static final long FADE_MS = 150;
    private JSONObject state;        // current state of the game's touchPad, or null (every control, letters)
    private String packId;           // the game's pack folder, for its own icons
    private final Map<String, SvgIcon> icons = new HashMap<>();
    private long lastFrame;

    private final Listener listener;
    private final float density;
    private JSONObject layout;       // assets/pad/default.json
    private JSONObject game;         // the game patch's "touchPad", or null
    private final Map<Integer, Integer> send = new HashMap<>();   // button -> key code it sends instead
    private float opacity = 0.55f, hitScale = 1.15f, holdScale = 1.3f;
    private final List<Control> controls = new ArrayList<>();
    private float topInsetDp;
    private final Map<Integer, Control> fingerOwner = new HashMap<>();   // pointer id -> control it started on (D-pad)
    private final Map<Integer, Set<Integer>> fingers = new HashMap<>();  // pointer id -> keys it holds
    private final Map<Integer, Integer> held = new HashMap<>();          // control key -> fingers on it (drawing)
    private final Map<Integer, Integer> sent = new HashMap<>();          // key code sent -> controls holding it
    private final Map<Integer, Integer> sentAs = new HashMap<>();        // control key -> key code sent when pressed
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);

    VirtualPad(Context c, Listener l) {
        super(c);
        listener = l;
        density = c.getResources().getDisplayMetrics().density;
        setFocusable(false);
        setHapticFeedbackEnabled(true);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(2 * density);
        text.setTextAlign(Paint.Align.CENTER);
        text.setFakeBoldText(true);
        try (InputStream in = c.getAssets().open("pad/default.json")) {
            layout = new JSONObject(new String(Library.readBytes(in), StandardCharsets.UTF_8));
            opacity = (float) layout.optDouble("opacity", opacity);
            hitScale = (float) layout.optDouble("hitScale", hitScale);
            holdScale = (float) layout.optDouble("holdScale", holdScale);
        } catch (Exception e) {
            Log.w(TAG, "pad: layout not loaded", e);
        }
    }

    /** The game patch's layout ("touchPad" of patch.json), or null for the default one; starts at its "state". */
    void setGame(JSONObject touchPad, String pack) {
        releaseAll();
        game = touchPad;
        packId = pack;
        icons.clear();
        state = null;
        JSONObject st = touchPad != null ? touchPad.optJSONObject("states") : null;
        if (st != null) state = st.optJSONObject(touchPad.optString("state"));
        applySend();
        build(getWidth(), getHeight());
        for (Control c : controls) c.alpha = shown(c) ? 1 : 0;   // no fade when the game opens
        invalidate();
    }

    /** The pack script names the screen's state; unknown or empty = every control with its letter. */
    void setState(String name) {
        JSONObject st = game != null ? game.optJSONObject("states") : null;
        JSONObject now = st != null && name != null ? st.optJSONObject(name) : null;
        if (now == state) return;
        state = now;
        applyIcons();
        applySend();
        lastFrame = 0;
        invalidate();
    }

    /** The state's own "send" replaces the touchPad's while it is active ({} = none); without one, the general. */
    private void applySend() {
        send.clear();
        JSONObject m = state != null && state.has("send") ? state.optJSONObject("send")
                : game != null ? game.optJSONObject("send") : null;
        if (m == null) return;
        for (java.util.Iterator<String> it = m.keys(); it.hasNext(); ) {
            String k = it.next();
            int from = keyCode(k), to = keyCode(m.optString(k));
            if (from > 0 && to > 0) send.put(from, to);
        }
    }

    private void applyIcons() {
        JSONObject ic = state != null ? state.optJSONObject("icons") : null;
        for (Control c : controls) {
            String n = ic != null ? ic.optString(c.name, "") : "";
            c.icon = n.isEmpty() || icon(n) == null ? null : n;
        }
    }

    /** Is the control part of the current state? (no state: all are) */
    private boolean inState(Control c) {
        if (state == null) return true;
        JSONArray show = state.optJSONArray("show");
        if (show == null) return true;
        for (int i = 0; i < show.length(); i++) if (c.name.equals(show.optString(i))) return true;
        return false;
    }

    /** Shown: in the state, or still under a finger (it hides only after the finger lets go). */
    private boolean shown(Control c) {
        if (inState(c)) return true;
        for (Map.Entry<Integer, Control> f : fingerOwner.entrySet()) if (f.getValue() == c) return true;
        if (!c.dpad) for (Set<Integer> k : fingers.values()) if (k.contains(c.key)) return true;
        return false;
    }

    private SvgIcon icon(String name) {
        if (!name.matches("[a-z0-9-]+")) return null;
        if (icons.containsKey(name)) return icons.get(name);
        SvgIcon r = null;
        String[] where = packId != null ? new String[]{"patches/" + packId + "/icons/", "pad/icons/"} : new String[]{"pad/icons/"};
        for (String dir : where) {
            try (InputStream in = getContext().getAssets().open(dir + name + ".svg")) {
                r = SvgIcon.parse(new String(Library.readBytes(in), StandardCharsets.UTF_8));
                break;
            } catch (Exception ignored) {
                // not in this folder
            }
        }
        if (r == null) Log.w(TAG, "pad: icon not found: " + name);
        icons.put(name, r);
        return r;
    }

    /** Camera cutout at the top, in dp: the portrait game square starts below it (same rule as patch.js). */
    void setTopInset(float dp) {
        if (dp == topInsetDp) return;
        topInsetDp = dp;
        build(getWidth(), getHeight());
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        releaseAll();
        build(w, h);
    }

    // ---------------------------------------------------------------- layout

    private static int keyCode(String k) {
        switch (k) {
            case "A": return KeyEvent.KEYCODE_BUTTON_A;
            case "B": return KeyEvent.KEYCODE_BUTTON_B;
            case "X": return KeyEvent.KEYCODE_BUTTON_X;
            case "Y": return KeyEvent.KEYCODE_BUTTON_Y;
            case "L1": return KeyEvent.KEYCODE_BUTTON_L1;
            case "R1": return KeyEvent.KEYCODE_BUTTON_R1;
            case "L2": return KeyEvent.KEYCODE_BUTTON_L2;
            case "R2": return KeyEvent.KEYCODE_BUTTON_R2;
            case "SELECT": return KeyEvent.KEYCODE_BUTTON_SELECT;
            case "START": return KeyEvent.KEYCODE_BUTTON_START;
            case "MENU": return MENU;
            case "DPAD_UP": return KeyEvent.KEYCODE_DPAD_UP;
            case "DPAD_DOWN": return KeyEvent.KEYCODE_DPAD_DOWN;
            case "DPAD_LEFT": return KeyEvent.KEYCODE_DPAD_LEFT;
            case "DPAD_RIGHT": return KeyEvent.KEYCODE_DPAD_RIGHT;
            default: return 0;
        }
    }

    private void build(int w, int h) {
        controls.clear();
        JSONObject src = game != null && (game.has("landscape") || game.has("portrait")) ? game : layout;
        if (src == null || w == 0 || h == 0) return;
        JSONObject l = src.optJSONObject(h > w ? "portrait" : "landscape");
        if (l == null) l = src.optJSONObject("landscape");
        RectF area = new RectF(0, 0, w, h);
        if (l != null && "belowGame".equals(l.optString("area"))) {
            // portrait game: 1:1 square at the top, from max(cutout + 8 dp, 4% of the height) (patch.js fit())
            float top = Math.min(h - w, Math.max(topInsetDp * density + 8 * density, h * 0.04f));
            area.set(0, top + w, w, h);
            if (area.height() < Math.min(w, h) * 0.45f) {   // too little room under the game: controls over it
                l = src.optJSONObject("landscape");
                area.set(0, 0, w, h);
            }
        }
        if (l == null) return;
        float u = Math.min(area.width(), area.height());
        JSONArray a = l.optJSONArray("controls");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            String an = o.optString("anchor", "c");
            float dx = (float) o.optDouble("x", 0) * u, dy = (float) o.optDouble("y", 0) * u;
            float cx = an.contains("l") ? area.left + dx : an.contains("r") ? area.right - dx : area.centerX() + dx;
            float cy = an.startsWith("t") ? area.top + dy : an.startsWith("b") ? area.bottom - dy : area.centerY() + dy;
            String type = o.optString("type");
            if (type.equals("dpad")) {
                float r = (float) o.optDouble("r", 0.16) * u;
                Control c = new Control(true, 0, "", "DPAD", true);
                c.r.set(cx - r, cy - r, cx + r, cy + r);
                controls.add(c);
            } else if (type.equals("abxy")) {   // RetroArch's abxy_area: four round buttons in a diamond
                float r = (float) o.optDouble("r", 0.17) * u, off = r * 0.62f, br = r * 0.36f;
                addRound("A", "A", KeyEvent.KEYCODE_BUTTON_A, cx, cy + off, br);
                addRound("B", "B", KeyEvent.KEYCODE_BUTTON_B, cx + off, cy, br);
                addRound("X", "X", KeyEvent.KEYCODE_BUTTON_X, cx - off, cy, br);
                addRound("Y", "Y", KeyEvent.KEYCODE_BUTTON_Y, cx, cy - off, br);
            } else if (type.equals("button")) {
                String k = o.optString("key");
                int code = keyCode(k);
                if (code == 0) continue;
                String label = k.equals("MENU") ? "≡" : k;
                if (o.optString("shape").equals("round")) {
                    addRound(label, k, code, cx, cy, (float) o.optDouble("r", 0.05) * u);
                } else {
                    float bw = (float) o.optDouble("w", 0.2) * u / 2, bh = (float) o.optDouble("h", 0.08) * u / 2;
                    Control c = new Control(false, code, label, k, false);
                    c.r.set(cx - bw, cy - bh, cx + bw, cy + bh);
                    controls.add(c);
                }
            }
        }
        applyIcons();
        for (Control c : controls) c.alpha = shown(c) ? 1 : 0;
    }

    private void addRound(String label, String name, int code, float x, float y, float r) {
        Control c = new Control(false, code, label, name, true);
        c.r.set(x - r, y - r, x + r, y + r);
        controls.add(c);
    }

    // ---------------------------------------------------------------- drawing

    @Override
    protected void onDraw(Canvas cv) {
        long now = android.os.SystemClock.uptimeMillis();
        float step = lastFrame == 0 ? 0.25f : Math.min(1f, (now - lastFrame) / (float) FADE_MS);
        lastFrame = now;
        boolean fading = false;
        for (Control c : controls) {
            float target = shown(c) ? 1 : 0;
            if (c.alpha != target) {
                c.alpha = target > c.alpha ? Math.min(target, c.alpha + step) : Math.max(target, c.alpha - step);
                fading |= c.alpha != target;
            }
            if (c.alpha <= 0) continue;
            int base = Math.round(255 * opacity * c.alpha);
            if (c.dpad) {
                drawDpad(cv, c, base);
                continue;
            }
            boolean on = isHeld(c.key);
            fill.setColor(Color.argb(on ? Math.min(255, base * 2) : base * 35 / 100, 255, 255, 255));
            stroke.setColor(Color.argb(on ? Math.round(255 * c.alpha) : base * 80 / 100, 255, 255, 255));
            float rr = c.round ? c.r.height() / 2 : c.r.height() * 0.45f;
            cv.drawRoundRect(c.r, rr, rr, fill);
            cv.drawRoundRect(c.r, rr, rr, stroke);
            int ink = on ? Color.argb(Math.round(255 * c.alpha), 20, 16, 28) : Color.argb(Math.min(255, base * 3 / 2), 255, 255, 255);
            SvgIcon ic = c.icon != null ? icons.get(c.icon) : null;
            if (ic != null) {
                drawIcon(cv, ic, c.r, ink);
            } else {
                text.setColor(ink);
                text.setTextSize(c.label.length() > 2 ? c.r.height() * 0.42f : c.r.height() * 0.5f);
                cv.drawText(c.label, c.r.centerX(), c.r.centerY() - (text.descent() + text.ascent()) / 2, text);
            }
        }
        if (fading) postInvalidateOnAnimation(); else lastFrame = 0;
    }

    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** Outline icon centered on the button, about half its height, stroke 2 in a 24-unit viewBox as Tabler draws it. */
    private void drawIcon(Canvas cv, SvgIcon ic, RectF r, int color) {
        float side = Math.min(r.width(), r.height()) * 0.56f, s = side / ic.size;
        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);
        iconPaint.setStrokeWidth(2 * ic.size / 24f);
        iconPaint.setColor(color);
        cv.save();
        cv.translate(r.centerX() - side / 2, r.centerY() - side / 2);
        cv.scale(s, s);
        cv.drawPath(ic.path, iconPaint);
        cv.restore();
    }

    private void drawDpad(Canvas cv, Control c, int base) {
        float x = c.r.centerX(), y = c.r.centerY(), r = c.r.width() / 2;
        fill.setColor(Color.argb(base * 30 / 100, 255, 255, 255));
        cv.drawCircle(x, y, r, fill);
        stroke.setColor(Color.argb(base * 80 / 100, 255, 255, 255));
        cv.drawCircle(x, y, r, stroke);
        float a = r * 0.30f, l = r * 0.86f, k = r * 0.08f;
        arm(cv, x - a, y - l, x + a, y - a, k, KeyEvent.KEYCODE_DPAD_UP, base);
        arm(cv, x - a, y + a, x + a, y + l, k, KeyEvent.KEYCODE_DPAD_DOWN, base);
        arm(cv, x - l, y - a, x - a, y + a, k, KeyEvent.KEYCODE_DPAD_LEFT, base);
        arm(cv, x + a, y - a, x + l, y + a, k, KeyEvent.KEYCODE_DPAD_RIGHT, base);
        fill.setColor(Color.argb(base * 50 / 100, 255, 255, 255));
        cv.drawRect(x - a, y - a, x + a, y + a, fill);
    }

    private void arm(Canvas cv, float x0, float y0, float x1, float y1, float k, int key, int base) {
        fill.setColor(Color.argb(isHeld(key) ? Math.min(255, base * 2) : base * 50 / 100, 255, 255, 255));
        cv.drawRoundRect(x0, y0, x1, y1, k, k, fill);
    }

    private boolean isHeld(int key) {
        Integer n = held.get(key);
        return n != null && n > 0;
    }

    // ---------------------------------------------------------------- touch

    /** Is (x, y) inside c's touch area? A held control's area is bigger (RetroArch range_mod). */
    private boolean hits(Control c, float x, float y, boolean holding) {
        float s = holding ? holdScale : hitScale;
        float hw = c.r.width() / 2 * s, hh = c.r.height() / 2 * s, dx = x - c.r.centerX(), dy = y - c.r.centerY();
        if (c.round) return dx * dx / (hw * hw) + dy * dy / (hh * hh) <= 1;
        return Math.abs(dx) <= hw && Math.abs(dy) <= hh;
    }

    /** The control under a finger: the nearest one whose touch area contains it (each finger owns one control). */
    private Control controlAt(float x, float y, Set<Integer> holding) {
        Control best = null;
        double bestD = Double.MAX_VALUE;
        for (Control c : controls) {
            boolean h = !c.dpad && holding != null && holding.contains(c.key);
            if (!h && !inState(c)) continue;   // a control the state hides takes no new touch
            if (!hits(c, x, y, h)) continue;
            double d = Math.hypot((x - c.r.centerX()) / c.r.width(), (y - c.r.centerY()) / c.r.height());
            if (h) d -= 1;   // the button already held wins ties: no flicker between neighbors
            if (d < bestD) { bestD = d; best = c; }
        }
        return best;
    }

    private static Set<Integer> dpadKeys(Control c, float x, float y) {
        Set<Integer> k = new HashSet<>();
        float dx = x - c.r.centerX(), dy = y - c.r.centerY(), r = c.r.width() / 2;
        if (Math.hypot(dx, dy) < r * 0.2f) return k;          // center: no direction
        double ang = Math.toDegrees(Math.atan2(-dy, dx));    // 0 = right, 90 = up
        if (ang < 0) ang += 360;
        int s = (int) Math.round(ang / 45) % 8;              // 8 sectors of 45°
        if (s == 7 || s == 0 || s == 1) k.add(KeyEvent.KEYCODE_DPAD_RIGHT);
        if (s >= 1 && s <= 3) k.add(KeyEvent.KEYCODE_DPAD_UP);
        if (s >= 3 && s <= 5) k.add(KeyEvent.KEYCODE_DPAD_LEFT);
        if (s >= 5 && s <= 7) k.add(KeyEvent.KEYCODE_DPAD_DOWN);
        return k;
    }

    private Set<Integer> keysAt(int id, float x, float y) {
        Control owner = fingerOwner.get(id);
        if (owner != null && owner.dpad) return dpadKeys(owner, x, y);   // a D-pad finger stays on the D-pad
        Set<Integer> k = new HashSet<>();
        Control c = controlAt(x, y, fingers.get(id));
        if (c != null && !c.dpad) k.add(c.key);
        return k;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int act = e.getActionMasked(), i = e.getActionIndex();
        switch (act) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                float x = e.getX(i), y = e.getY(i);
                Control c = controlAt(x, y, null);
                if (c == null) return act != MotionEvent.ACTION_DOWN;   // first finger off the controls: the game gets it
                if (act == MotionEvent.ACTION_DOWN) requestUnbufferedDispatch(e);   // no frame batching delay
                int id = e.getPointerId(i);
                fingerOwner.put(id, c);
                setFinger(id, keysAt(id, x, y));
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                for (int p = 0; p < e.getPointerCount(); p++) {
                    int id = e.getPointerId(p);
                    if (fingerOwner.containsKey(id)) setFinger(id, keysAt(id, e.getX(p), e.getY(p)));
                }
                return true;
            case MotionEvent.ACTION_POINTER_UP:
            case MotionEvent.ACTION_UP: {
                int id = e.getPointerId(i);
                if (fingerOwner.containsKey(id)) {
                    Set<Integer> had = fingers.get(id);
                    boolean menu = had != null && had.contains(MENU);
                    setFinger(id, new HashSet<>());
                    fingers.remove(id);
                    fingerOwner.remove(id);
                    if (menu) listener.onPadMenu();   // the menu acts on release, over the button
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                releaseAll();
                return true;
            default:
                return true;
        }
    }

    private void setFinger(int id, Set<Integer> now) {
        Set<Integer> before = fingers.get(id);
        if (before == null) before = new HashSet<>();
        boolean changed = false;
        for (int k : before) if (!now.contains(k)) { change(k, -1); changed = true; }
        for (int k : now) if (!before.contains(k)) { change(k, +1); changed = true; }
        fingers.put(id, now);
        if (changed) invalidate();
    }

    private void change(int key, int d) {
        int n = Math.max(0, (held.containsKey(key) ? held.get(key) : 0) + d);
        held.put(key, n);
        if (d > 0 && n == 1) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        if (key == MENU) return;   // acts on release (onPadMenu)
        // two controls can send the same key (B as Up): down on the first, up only when the last one lets go
        // the release goes to the key the press sent, even if the state changed "send" in between
        int out;
        if (d > 0 && n == 1) { out = send.containsKey(key) ? send.get(key) : key; sentAs.put(key, out); }
        else if (sentAs.containsKey(key)) out = sentAs.get(key);
        else out = send.containsKey(key) ? send.get(key) : key;
        if (d < 0 && n == 0) sentAs.remove(key);
        int m = Math.max(0, (sent.containsKey(out) ? sent.get(out) : 0) + d);
        sent.put(out, m);
        if (d > 0 && m == 1) listener.onPadKey(out, true);
        else if (d < 0 && m == 0) listener.onPadKey(out, false);
    }

    /** Lifts every finger (pad hidden, menu opened, rotation): no key stays held in the game. */
    void releaseAll() {
        for (Integer id : new ArrayList<>(fingers.keySet())) setFinger(id, new HashSet<>());
        fingers.clear();
        fingerOwner.clear();
        invalidate();
    }
}
