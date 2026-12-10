package br.minilab.miniweb;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Updates the app from the GitHub releases of the project.
 * Channels: "nightly" takes every release, pre-releases included; "stable" only full releases.
 * The APK is installed with PackageInstaller (Android asks for confirmation; it must be signed with the same key).
 */
final class Updater {
    static final String RELEASES = "https://api.github.com/repos/victoriemini/miniWEB/releases?per_page=30";
    static final String NIGHTLY = "nightly";
    static final String STABLE = "stable";
    private static final long AUTO_INTERVAL = 6 * 3600_000L;
    private static final String ACTION_DONE = "br.minilab.miniweb.UPDATE_DONE";

    private Updater() { }

    /** A release newer than the installed version, with the notes of every release in between. */
    static final class Release {
        String version, tag, apkUrl, sha256, notes;
        long size;
        boolean prerelease;
    }

    // ---- preferences ----

    static boolean auto(Context c) { return Prefs.sp(c).getBoolean("updateAuto", true); }
    static void setAuto(Context c, boolean v) { Prefs.sp(c).edit().putBoolean("updateAuto", v).apply(); }
    /** Nightly by default while there is no stable (1.0) release. */
    static String channel(Context c) { return Prefs.sp(c).getString("updateChannel", NIGHTLY); }
    static void setChannel(Context c, String v) { Prefs.sp(c).edit().putString("updateChannel", v).apply(); }

    static String channelName(Context c, String ch) {
        return c.getString(STABLE.equals(ch) ? R.string.channel_stable : R.string.channel_nightly);
    }

    // ---- version ----

    static String installedVersion(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionName;
        } catch (Exception e) {
            return "0";
        }
    }

    /** Compares "0.15.2" style versions (a leading "v" and any suffix after "-" are ignored). */
    static int compare(String a, String b) {
        int[] x = parts(a), y = parts(b);
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? x[i] : 0, q = i < y.length ? y[i] : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }

    private static int[] parts(String v) {
        v = v.replaceFirst("^[vV]", "").replaceFirst("-.*$", "");
        String[] s = v.split("\\.");
        int[] r = new int[s.length];
        for (int i = 0; i < s.length; i++) {
            try { r[i] = Integer.parseInt(s[i].replaceAll("\\D.*$", "")); } catch (NumberFormatException e) { r[i] = 0; }
        }
        return r;
    }

    // ---- check ----

    /** Network call: returns the newest release of the channel that is newer than the installed one, or null. */
    static Release check(Context c, String channel) throws Exception {
        String current = installedVersion(c);
        JSONArray rs = new JSONArray(new String(get(RELEASES, 1 << 20), StandardCharsets.UTF_8));
        Release best = null;
        List<JSONObject> newer = new ArrayList<>();
        for (int i = 0; i < rs.length(); i++) {
            JSONObject r = rs.getJSONObject(i);
            if (r.optBoolean("draft")) continue;
            if (r.optBoolean("prerelease") && !NIGHTLY.equals(channel)) continue;
            String tag = r.optString("tag_name");
            if (compare(tag, current) <= 0) continue;
            JSONArray as = r.optJSONArray("assets");
            JSONObject apk = null;
            for (int j = 0; as != null && j < as.length(); j++) {
                if (as.getJSONObject(j).optString("name").toLowerCase(Locale.ROOT).endsWith(".apk")) { apk = as.getJSONObject(j); break; }
            }
            if (apk == null) continue;
            newer.add(r);
            if (best == null || compare(tag, best.tag) > 0) {
                best = new Release();
                best.tag = tag;
                best.version = tag.replaceFirst("^[vV]", "");
                best.apkUrl = apk.optString("browser_download_url");
                best.size = apk.optLong("size");
                best.prerelease = r.optBoolean("prerelease");
                Matcher m = Pattern.compile("SHA-256:?\\s*`?([0-9a-fA-F]{64})").matcher(r.optString("body"));
                best.sha256 = m.find() ? m.group(1).toLowerCase(Locale.ROOT) : null;
            }
        }
        if (best == null) return null;
        // notes of every newer release, newest first
        newer.sort((p, q) -> compare(q.optString("tag_name"), p.optString("tag_name")));
        StringBuilder sb = new StringBuilder();
        for (JSONObject r : newer) {
            if (sb.length() > 0) sb.append("\n\n");
            sb.append(r.optString("tag_name").replaceFirst("^[vV]", ""));
            if (r.optBoolean("prerelease")) sb.append(" (").append(c.getString(R.string.channel_nightly)).append(")");
            sb.append("\n").append(plain(r.optString("body")));
        }
        best.notes = sb.toString().trim();
        return best;
    }

    /** Markdown of the release notes as plain text for a dialog. */
    static String plain(String md) {
        StringBuilder out = new StringBuilder();
        for (String line : md.replace("\r", "").split("\n")) {
            if (line.trim().equals("---")) break;   // build number and checksum follow: not for people
            line = line.replaceFirst("^#+\\s*", "")
                    .replaceFirst("^(\\s*)[-*]\\s+", "$1• ")
                    .replaceAll("\\*\\*(.+?)\\*\\*", "$1")
                    .replaceAll("(?<![\\w*])\\*([^*\\s][^*]*?)\\*(?![\\w*])", "$1")
                    .replaceAll("`([^`]*)`", "$1")
                    .replaceAll("\\[([^\\]]+)\\]\\([^)]+\\)", "$1");
            out.append(line).append('\n');
        }
        return out.toString().replaceAll("\n{3,}", "\n\n").trim();
    }

    private static byte[] get(String url, int max) throws Exception {
        HttpURLConnection h = open(url);
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                b.write(buf, 0, n);
                if (b.size() > max) throw new Exception("response too large");
            }
            return b.toByteArray();
        } finally {
            h.disconnect();
        }
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(30000);
        h.setRequestProperty("User-Agent", "miniWEB-updater");
        h.setRequestProperty("Accept", url.contains("api.github.com") ? "application/vnd.github+json" : "application/octet-stream");
        int code = h.getResponseCode();
        if (code != 200) throw new Exception("HTTP " + code);
        return h;
    }

    // ---- UI ----

    /** Called from the library: checks at most every few hours, quietly; shows a dialog only if there is something new. */
    static void autoCheck(Activity a) {
        if (!auto(a)) return;
        long last = Prefs.sp(a).getLong("updateLast", 0), now = System.currentTimeMillis();
        if (now - last < AUTO_INTERVAL && now >= last) return;
        Prefs.sp(a).edit().putLong("updateLast", now).apply();
        final String channel = channel(a);
        new Thread(() -> {
            try {
                Release r = check(a, channel);
                if (r == null) return;
                if (r.version.equals(Prefs.sp(a).getString("updateSkip", ""))) return;
                a.runOnUiThread(() -> { if (!a.isFinishing()) offer(a, r, true); });
            } catch (Exception e) {
                DebugLog.log("update", "auto check failed: " + e);
            }
        }).start();
    }

    /** "Check now" in the settings: always answers. */
    static void checkNow(Activity a) {
        Toast.makeText(a, R.string.update_checking, Toast.LENGTH_SHORT).show();
        final String channel = channel(a);
        new Thread(() -> {
            try {
                Release r = check(a, channel);
                Prefs.sp(a).edit().putLong("updateLast", System.currentTimeMillis()).apply();
                a.runOnUiThread(() -> {
                    if (a.isFinishing()) return;
                    if (r == null) Ui.dialog(a).setTitle(R.string.updates)
                            .setMessage(a.getString(R.string.update_none, installedVersion(a), channelName(a, channel)))
                            .setPositiveButton("OK", null).show();
                    else offer(a, r, false);
                });
            } catch (Exception e) {
                a.runOnUiThread(() -> Toast.makeText(a, a.getString(R.string.update_failed, e.getMessage()), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    static void offer(Activity a, Release r, boolean auto) {
        AlertDialog.Builder d = Ui.dialog(a)
                .setTitle(a.getString(R.string.update_available, r.version))
                .setMessage(a.getString(R.string.update_installed, installedVersion(a)) + "\n\n" + r.notes)
                .setPositiveButton(R.string.update_install, (x, w) -> download(a, r))
                .setNegativeButton(R.string.update_later, null);
        if (auto) d.setNeutralButton(R.string.update_skip, (x, w) -> Prefs.sp(a).edit().putString("updateSkip", r.version).apply());
        AlertDialog dlg = d.show();
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).requestFocus();
    }

    private static void download(Activity a, Release r) {
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            Ui.dialog(a).setTitle(R.string.updates).setMessage(R.string.update_allow_install)
                    .setPositiveButton(R.string.update_open_settings, (x, w) -> {
                        try {
                            a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())));
                        } catch (Exception ignored) { }
                    })
                    .setNegativeButton(R.string.update_later, null).show();
            return;
        }
        final TextView progress = Ui.textView(a, a.getString(R.string.update_downloading, 0), 15, Ui.TEXT);
        int pad = Ui.dp(a, 24);
        progress.setPadding(pad, pad, pad, pad);
        final boolean[] cancelled = {false};
        final AlertDialog dlg = Ui.dialog(a).setTitle(a.getString(R.string.update_available, r.version)).setView(progress)
                .setNegativeButton(R.string.cancel, (x, w) -> cancelled[0] = true).setCancelable(false).show();
        new Thread(() -> {
            File f = new File(a.getCacheDir(), "update.apk");
            try {
                HttpURLConnection h = open(r.apkUrl);
                long total = h.getContentLengthLong() > 0 ? h.getContentLengthLong() : r.size;
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                try (InputStream in = h.getInputStream(); OutputStream out = new FileOutputStream(f)) {
                    byte[] buf = new byte[65536];
                    long done = 0;
                    int n, lastPct = -1;
                    while ((n = in.read(buf)) > 0) {
                        if (cancelled[0]) throw new InterruptedException();
                        out.write(buf, 0, n);
                        md.update(buf, 0, n);
                        done += n;
                        int pct = total > 0 ? (int) (done * 100 / total) : 0;
                        if (pct != lastPct) {
                            lastPct = pct;
                            a.runOnUiThread(() -> progress.setText(a.getString(R.string.update_downloading, pct)));
                        }
                    }
                } finally {
                    h.disconnect();
                }
                if (r.size > 0 && f.length() != r.size) throw new Exception("incomplete download");
                if (r.sha256 != null && !r.sha256.equals(hex(md.digest()))) throw new Exception("checksum mismatch");
                a.runOnUiThread(() -> progress.setText(R.string.update_installing));
                install(a, f);
                a.runOnUiThread(dlg::dismiss);
            } catch (InterruptedException e) {
                f.delete();
            } catch (Exception e) {
                f.delete();
                DebugLog.log("update", "download failed: " + e);
                a.runOnUiThread(() -> {
                    dlg.dismiss();
                    Toast.makeText(a, a.getString(R.string.update_failed, e.getMessage()), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x));
        return s.toString();
    }

    private static void install(Activity a, File apk) throws Exception {
        PackageInstaller pi = a.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(a.getPackageName());
        p.setSize(apk.length());
        // once miniWEB installed itself, Android 12+ can update without asking again
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        int id = pi.createSession(p);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (InputStream in = new FileInputStream(apk); OutputStream out = s.openWrite("miniWEB.apk", 0, apk.length())) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                s.fsync(out);
            }
            Context app = a.getApplicationContext();
            BroadcastReceiver rcv = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                    if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                        Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                        if (confirm != null) {
                            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            c.startActivity(confirm);
                        }
                        return;
                    }
                    try { app.unregisterReceiver(this); } catch (Exception ignored) { }
                    apk.delete();
                    if (st != PackageInstaller.STATUS_SUCCESS) {
                        String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                        DebugLog.log("update", "install status " + st + ": " + msg);
                        if (st != PackageInstaller.STATUS_FAILURE_ABORTED)
                            Toast.makeText(c, c.getString(R.string.update_failed, msg), Toast.LENGTH_LONG).show();
                    }
                }
            };
            IntentFilter flt = new IntentFilter(ACTION_DONE);
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(rcv, flt, Context.RECEIVER_NOT_EXPORTED);
            else app.registerReceiver(rcv, flt);
            Intent done = new Intent(ACTION_DONE).setPackage(a.getPackageName());
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            s.commit(PendingIntent.getBroadcast(app, id, done, flags).getIntentSender());
        }
    }
}
