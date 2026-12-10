package br.minilab.miniweb;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Debug log (Settings → Advanced): records what happens in the player so problems can be found from a file sent by
 * the user. Raw Android input (keys and axes, per device), the keys sent to the game, the keys that reach the page,
 * page errors, lifecycle, WebView crashes and app crashes. Kept in memory (ring buffer); "Export" writes a .txt with
 * the device, its input devices and the log. Crashes are also written to disk at once (data/logs), log on or off.
 */
final class DebugLog {
    private static final String TAG = "miniWEB";
    private static final String PREF = "debug_log";
    private static final int MAX_LINES = 40000;
    private static final ArrayDeque<String> lines = new ArrayDeque<>();
    private static final long start = SystemClock.uptimeMillis();
    private static volatile boolean on;
    private static boolean initialized;
    private static File crashDir;
    /** Last axis values per device, to log only changes. */
    private static final Map<Integer, float[]> lastAxes = new HashMap<>();
    private static final int[] AXES = {MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y, MotionEvent.AXIS_X, MotionEvent.AXIS_Y,
            MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ, MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_RTRIGGER,
            MotionEvent.AXIS_BRAKE, MotionEvent.AXIS_GAS};

    private DebugLog() { }

    static synchronized void init(Context c) {
        on = Prefs.sp(c).getBoolean(PREF, false);
        if (initialized) return;
        initialized = true;
        crashDir = new File(Prefs.dataDir(c), "logs");
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, ex) -> {
            try { writeCrash("app crash in thread " + t.getName(), ex); } catch (Throwable ignored) { }
            if (previous != null) previous.uncaughtException(t, ex);
        });
    }

    static boolean on() { return on; }

    static void setOn(Context c, boolean v) {
        Prefs.sp(c).edit().putBoolean(PREF, v).apply();
        on = v;
        if (v) log("APP", "debug log on");
    }

    static void log(String tag, String msg) {
        if (!on) return;
        String line = String.format(Locale.ROOT, "%10.3f %-5s %s", (SystemClock.uptimeMillis() - start) / 1000.0, tag, msg);
        synchronized (lines) {
            if (lines.size() >= MAX_LINES) lines.removeFirst();
            lines.addLast(line);
        }
    }

    // ---------------------------------------------------------------- input

    /** A raw key event as Android delivered it. */
    static void key(KeyEvent e, String state) {
        if (!on) return;
        InputDevice d = e.getDevice();
        log("KEY", KeyEvent.keyCodeToString(e.getKeyCode()) + " " + action(e.getAction()) + " rep=" + e.getRepeatCount()
                + " scan=" + e.getScanCode() + " flags=0x" + Integer.toHexString(e.getFlags())
                + " src=0x" + Integer.toHexString(e.getSource()) + " dev=" + e.getDeviceId()
                + (d != null ? " \"" + d.getName() + "\"" : "") + " t=" + e.getEventTime() + (state.isEmpty() ? "" : " " + state));
    }

    /** Axes of a joystick/gamepad motion event, only the ones that changed since the last event of that device. */
    static void motion(MotionEvent e) {
        if (!on) return;
        float[] last = lastAxes.get(e.getDeviceId());
        if (last == null) {
            last = new float[AXES.length];
            java.util.Arrays.fill(last, Float.NaN);
            lastAxes.put(e.getDeviceId(), last);
        }
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < AXES.length; i++) {
            float v = e.getAxisValue(AXES[i]);
            if (v == last[i] || (Float.isNaN(last[i]) && v == 0)) { last[i] = v; continue; }
            last[i] = v;
            s.append(' ').append(MotionEvent.axisToString(AXES[i]).replace("AXIS_", "")).append('=')
                    .append(String.format(Locale.ROOT, "%.2f", v));
        }
        if (s.length() == 0) return;
        log("AXIS", s.substring(1) + " hist=" + e.getHistorySize() + " src=0x" + Integer.toHexString(e.getSource())
                + " dev=" + e.getDeviceId() + " t=" + e.getEventTime());
    }

    private static String action(int a) {
        switch (a) {
            case KeyEvent.ACTION_DOWN: return "DOWN";
            case KeyEvent.ACTION_UP: return "UP";
            default: return "MULTIPLE";
        }
    }

    // ---------------------------------------------------------------- crashes and export

    /** Writes a crash report to data/logs right away (also with the log off) and adds it to the log. */
    static void writeCrash(String what, Throwable ex) {
        StringWriter sw = new StringWriter();
        if (ex != null) ex.printStackTrace(new PrintWriter(sw));
        log("CRASH", what + "\n" + sw);
        File d = crashDir;
        if (d == null || !(d.isDirectory() || d.mkdirs())) return;
        File f = new File(d, "crash-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date()) + ".txt");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
            w.write(header(null));
            w.write(what + "\n" + sw + "\n\n---- last log lines ----\n");
            synchronized (lines) {
                int skip = Math.max(0, lines.size() - 500), i = 0;
                for (String l : lines) if (i++ >= skip) w.write(l + "\n");
            }
        } catch (Exception e) {
            Log.w(TAG, "could not write the crash report", e);
        }
    }

    /** Writes the log (with the device, its input devices and earlier crash reports) to a .txt; returns the file. */
    static File export(Context c) throws Exception {
        File dir = null;
        if (Prefs.canReadFiles()) {
            dir = new File(android.os.Environment.getExternalStorageDirectory(), "Download");
            if (!(dir.isDirectory() || dir.mkdirs())) dir = null;
        }
        if (dir == null) dir = new File(Prefs.dataDir(c), "logs");
        if (!(dir.isDirectory() || dir.mkdirs())) throw new Exception("could not create " + dir);
        File f = new File(dir, "miniWEB-log-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date()) + ".txt");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
            w.write(header(c));
            File[] crashes = crashDir != null ? crashDir.listFiles((x, n) -> n.startsWith("crash-")) : null;
            if (crashes != null && crashes.length > 0) {
                java.util.Arrays.sort(crashes);
                w.write("---- crash reports (" + crashes.length + ") ----\n");
                for (File cf : crashes) {
                    w.write("== " + cf.getName() + "\n");
                    w.write(new String(Library.readFile(cf), StandardCharsets.UTF_8));
                    w.write("\n");
                }
            }
            w.write("---- log (seconds since the app started) ----\n");
            synchronized (lines) {
                for (String l : lines) w.write(l + "\n");
            }
        }
        return f;
    }

    static void clear() {
        synchronized (lines) { lines.clear(); }
        File[] crashes = crashDir != null ? crashDir.listFiles((x, n) -> n.startsWith("crash-")) : null;
        if (crashes != null) for (File f : crashes) f.delete();
    }

    private static String header(Context c) {
        StringBuilder s = new StringBuilder("miniWEB debug log\n");
        if (c != null) {
            try { s.append("app ").append(c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName).append('\n'); }
            catch (Exception ignored) { }
            try {
                android.content.pm.PackageInfo wv = android.webkit.WebView.getCurrentWebViewPackage();
                if (wv != null) s.append("webview ").append(wv.packageName).append(' ').append(wv.versionName).append('\n');
            } catch (Throwable ignored) { }
        }
        s.append("device ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" (").append(Build.DEVICE)
                .append("), Android ").append(Build.VERSION.RELEASE).append(" / API ").append(Build.VERSION.SDK_INT).append('\n');
        s.append("time ").append(new Date()).append("\n\n---- input devices ----\n").append(devices()).append('\n');
        return s.toString();
    }

    /** Every input device: ids, sources, which D-pad keys it has and its axes (HAT = D-pad as an axis). */
    static String devices() {
        StringBuilder s = new StringBuilder();
        int[] keys = {KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y,
                KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2,
                KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_MODE};
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d == null) continue;
            s.append("dev=").append(id).append(" \"").append(d.getName()).append("\" vendor=0x")
                    .append(Integer.toHexString(d.getVendorId())).append(" product=0x").append(Integer.toHexString(d.getProductId()))
                    .append(" sources=0x").append(Integer.toHexString(d.getSources())).append(d.isVirtual() ? " virtual" : "")
                    .append(Build.VERSION.SDK_INT >= 29 && d.isExternal() ? " external" : "").append(" keyboard=").append(d.getKeyboardType()).append('\n');
            boolean[] has = d.hasKeys(keys);
            StringBuilder k = new StringBuilder();
            for (int i = 0; i < keys.length; i++) if (has[i]) k.append(' ').append(KeyEvent.keyCodeToString(keys[i]).replace("KEYCODE_", ""));
            if (k.length() > 0) s.append("   keys:").append(k).append('\n');
            for (InputDevice.MotionRange r : d.getMotionRanges()) {
                s.append("   axis ").append(MotionEvent.axisToString(r.getAxis()).replace("AXIS_", ""))
                        .append(String.format(Locale.ROOT, " %.2f..%.2f flat=%.3f fuzz=%.3f", r.getMin(), r.getMax(), r.getFlat(), r.getFuzz()))
                        .append(" src=0x").append(Integer.toHexString(r.getSource())).append('\n');
            }
        }
        return s.toString();
    }
}
