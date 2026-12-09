package br.minilab.miniweb;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Html;
import android.text.InputType;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.webkit.MimeTypeMap;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Add a game by URL. Finds the game address (on itch.io, the iframe), opens the game online and records
 * every file it requests while the user plays a little; at the end everything is packed into a .web.
 */
public class DownloadActivity extends BaseActivity {
    private static final String TAG = "miniWEB";
    private static final Pattern ITCH_IFRAME = Pattern.compile(
            "((?:https?:)?//[a-z0-9.-]*itch\\.zone/html/[0-9]+/[^\"'\\s<>]*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern META = Pattern.compile("<meta\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTR = Pattern.compile("([a-zA-Z:-]+)\\s*=\\s*[\"']([^\"']*)[\"']");
    private static final Pattern TITLE = Pattern.compile("<title>([^<]+)</title>", Pattern.CASE_INSENSITIVE);

    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout panel, bar;
    private EditText field;
    private Button open;
    private TextView statusText, counter;
    private WebView web;

    // recording
    private File recordingDir;
    private volatile String base;           // https://host/path/ (ends with /)
    private volatile String basePath;       // /path/
    private volatile String host;
    private String pageName = "index.html";
    private String title = "", coverUrl = null;
    private final Map<String, File> recorded = new ConcurrentHashMap<>();
    private final Set<String> external = ConcurrentHashMap.newKeySet();
    private final Map<String, Object> locks = new ConcurrentHashMap<>();
    private volatile long bytes = 0;
    private volatile boolean completing = false;
    private String userAgent;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        int p = Ui.dp(this, 16);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(Ui.BACKGROUND);

        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(p, p, p, p);
        panel.addView(Ui.titleView(this, getString(R.string.add_by_url_title)));
        panel.addView(Ui.textView(this, getString(R.string.url_desc), 14, Ui.TEXT2));
        field = new EditText(this);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        field.setHint("https://author.itch.io/game");
        field.setHintTextColor(Ui.TEXT2);
        field.setTextColor(Ui.TEXT);
        field.setBackground(Ui.focusableBg(this, Ui.SURFACE, 12));
        field.setPadding(p, p / 2, p, p / 2);
        LinearLayout.LayoutParams lc = new LinearLayout.LayoutParams(-1, -2);
        lc.topMargin = p / 2;
        panel.addView(field, lc);
        open = Ui.button(this, getString(R.string.open_and_record), true);
        LinearLayout.LayoutParams la = new LinearLayout.LayoutParams(-2, -2);
        la.topMargin = p / 2;
        panel.addView(open, la);
        statusText = Ui.textView(this, "", 14, Ui.TEXT2);
        statusText.setPadding(0, p / 2, 0, 0);
        panel.addView(statusText);
        col.addView(panel);

        bar = new LinearLayout(this);
        bar.setPadding(p / 2, p / 4, p / 2, p / 4);
        bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Ui.SURFACE);
        counter = Ui.textView(this, "", 13, Ui.TEXT);
        bar.addView(counter, new LinearLayout.LayoutParams(0, -2, 1f));
        Button cancel = Ui.button(this, getString(R.string.cancel), false);
        Button finishSetup = Ui.button(this, getString(R.string.finish), true);
        LinearLayout.LayoutParams lb = new LinearLayout.LayoutParams(-2, -2);
        lb.leftMargin = p / 2;
        bar.addView(cancel);
        bar.addView(finishSetup, lb);
        bar.setVisibility(View.GONE);
        col.addView(bar);

        web = new WebView(this);
        web.setVisibility(View.GONE);
        col.addView(web, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(col);

        userAgent = WebSettings.getDefaultUserAgent(this);
        recordingDir = new File(getCacheDir(), "gravacao");
        deleteRecursive(recordingDir);

        String initial = intentText(getIntent());
        if (initial == null) initial = clipboardText();
        if (initial != null) field.setText(initial);

        open.setOnClickListener(v -> resolver());
        cancel.setOnClickListener(v -> finish());
        finishSetup.setOnClickListener(v -> finishSetup());
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        deleteRecursive(recordingDir);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (web.getVisibility() == View.VISIBLE) {
            Ui.dialog(this).setTitle(R.string.stop_recording_q).setMessage(R.string.recording_discarded)
                    .setPositiveButton(R.string.discard, (d, w) -> finish())
                    .setNegativeButton(R.string.resume, null).show();
        } else {
            super.onBackPressed();
        }
    }

    private static String findUrl(String s) {
        if (s == null) return null;
        Matcher m = Pattern.compile("https?://\\S+").matcher(s);
        return m.find() ? m.group() : null;
    }

    private String intentText(Intent i) {
        if (i == null || !Intent.ACTION_SEND.equals(i.getAction())) return null;
        return findUrl(i.getStringExtra(Intent.EXTRA_TEXT));
    }

    private String clipboardText() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData c = cm != null ? cm.getPrimaryClip() : null;
            if (c == null || c.getItemCount() == 0) return null;
            CharSequence t = c.getItemAt(0).getText();
            return findUrl(t != null ? t.toString() : null);
        } catch (Exception e) {
            return null;
        }
    }

    private static void deleteRecursive(File f) {
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) deleteRecursive(x);
        f.delete();
    }

    // ---------------------------------------------------------------- 1) find the game

    private String downloadText(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestProperty("User-Agent", userAgent);
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setInstanceFollowRedirects(true);
        int status = c.getResponseCode();
        if (status == 429) throw new Exception(getString(R.string.http_429));
        if (status >= 400) throw new Exception(getString(R.string.http_status, status));
        return new String(Library.readBytes(c.getInputStream()), StandardCharsets.UTF_8);
    }

    private void resolver() {
        final String url = findUrl(field.getText().toString().trim());
        if (url == null) {
            statusText.setText(getString(R.string.invalid_url));
            return;
        }
        open.setEnabled(false);
        statusText.setText(getString(R.string.looking_for_game));
        new Thread(() -> {
            String game = url, error = null;
            try {
                String html = downloadText(url);
                Log.d(TAG, "url: page " + html.length() + " chars, og:image " + html.contains("og:image"));
                // <meta property="og:image" content="..."> (attributes in any order)
                Matcher meta = META.matcher(html);
                while (meta.find()) {
                    String prop = null, contentFrame = null;
                    Matcher a = ATTR.matcher(meta.group());
                    while (a.find()) {
                        String k = a.group(1).toLowerCase(Locale.ROOT);
                        if (k.equals("property") || k.equals("name")) prop = a.group(2).toLowerCase(Locale.ROOT);
                        else if (k.equals("content")) contentFrame = Html.fromHtml(a.group(2)).toString();
                    }
                    if (prop == null || contentFrame == null) continue;
                    if (prop.equals("og:title") && title.isEmpty()) title = contentFrame;
                    if ((prop.equals("og:image") || prop.equals("twitter:image")) && coverUrl == null) coverUrl = contentFrame;
                }
                if (title.isEmpty()) {
                    Matcher t = TITLE.matcher(html);
                    if (t.find()) title = Html.fromHtml(t.group(1)).toString().trim();
                }
                String host = Uri.parse(url).getHost();
                if (host != null && host.endsWith("itch.io")) {
                    // the iframe comes escaped inside data-iframe="&lt;iframe ... src=&quot;...&quot;"
                    Matcher m = ITCH_IFRAME.matcher(html.replace("&quot;", "\"").replace("&amp;", "&"));
                    if (m.find()) {
                        game = m.group(1);
                        if (game.startsWith("//")) game = "https:" + game;
                    } else {
                        error = getString(R.string.itch_no_browser_game);
                    }
                    title = title.replaceAll("\\s+by\\s+.*$", "").trim();
                }
            } catch (Exception e) {
                error = getString(R.string.page_open_failed, e.getMessage());
            }
            final String j = game, er = error;
            Log.d(TAG, "url: title '" + title + "' cover " + coverUrl);
            ui.post(() -> {
                open.setEnabled(true);
                if (er != null) statusText.setText(er);
                else startRecording(j);
            });
        }).start();
    }

    // ---------------------------------------------------------------- 2) record while playing

    private void startRecording(String game) {
        Uri u = Uri.parse(game);
        String path = u.getPath() == null || u.getPath().isEmpty() ? "/" : u.getPath();
        int k = path.lastIndexOf('/');
        basePath = path.substring(0, k + 1);
        String pageFileName = path.substring(k + 1);
        pageName = pageFileName.isEmpty() ? "index.html" : pageFileName;
        host = u.getHost();
        base = u.getScheme() + "://" + u.getAuthority() + basePath;
        Log.d(TAG, "url: game " + game + " base " + base);

        panel.setVisibility(View.GONE);
        bar.setVisibility(View.VISIBLE);
        web.setVisibility(View.VISIBLE);
        updateCounter();
        Toast.makeText(this, getString(R.string.play_a_bit),
                Toast.LENGTH_LONG).show();

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return writeFile(r);
            }
        });
        web.loadUrl(game);
        web.requestFocus();
    }

    private void updateCounter() {
        ui.post(() -> counter.setText(getString(R.string.recording_counter, recorded.size(),
                String.format(Locale.getDefault(), "%.1f MB", bytes / 1048576.0))
                + (external.isEmpty() ? "" : getString(R.string.external_count, external.size()))));
    }

    /** Relative to the game folder, or null if the address is outside it. */
    private String relative(Uri u) {
        if (host == null || !host.equalsIgnoreCase(u.getHost())) return null;
        String p = u.getPath();
        if (p == null || !p.startsWith(basePath)) return null;
        String rel = p.substring(basePath.length());
        if (rel.isEmpty() || rel.endsWith("/")) rel += "index.html";
        if (rel.contains("..")) return null;
        return rel;
    }

    private WebResourceResponse writeFile(WebResourceRequest r) {
        Uri u = r.getUrl();
        String rel = relative(u);
        String scheme = u.getScheme();
        if (rel == null || !"GET".equalsIgnoreCase(r.getMethod())) {
            if (("http".equals(scheme) || "https".equals(scheme)) && rel == null) {
                external.add(u.getHost() + u.getPath());
                updateCounter();
            }
            return null;   // let the WebView fetch it normally (it does not go into the .web)
        }
        Object lock = locks.computeIfAbsent(rel, x -> new Object());
        synchronized (lock) {
            try {
                File f = recorded.get(rel);
                String type = type(rel);
                if (f == null) {
                    f = downloadTo(u.toString(), rel, r.getRequestHeaders());
                    if (f == null) {
                        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null,
                                new ByteArrayInputStream(new byte[0]));
                    }
                }
                Map<String, String> headers = new HashMap<>();
                headers.put("Access-Control-Allow-Origin", "*");
                String cs = type.startsWith("text/") || type.endsWith("javascript") || type.endsWith("json") ? "utf-8" : null;
                return new WebResourceResponse(type, cs, 200, "OK", headers, new FileInputStream(f));
            } catch (Exception e) {
                Log.w(TAG, "url: failed on " + rel, e);
                return null;
            }
        }
    }

    /** Downloads a file from the game folder into the recording. Returns null if the server answered with an error. */
    private File downloadTo(String url, String rel, Map<String, String> requestHeaders) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        if (requestHeaders != null) {
            for (Map.Entry<String, String> h : requestHeaders.entrySet()) {
                if (!h.getKey().equalsIgnoreCase("Accept-Encoding")) c.setRequestProperty(h.getKey(), h.getValue());
            }
        }
        c.setRequestProperty("User-Agent", userAgent);
        if (requestHeaders == null) c.setRequestProperty("Referer", base);
        // game requests can be large; the "complete" ones are guesses and must not hang
        c.setConnectTimeout(requestHeaders == null ? 8000 : 15000);
        c.setReadTimeout(requestHeaders == null ? 15000 : 60000);
        int status = c.getResponseCode();
        if (status >= 400) {
            Log.d(TAG, "url: " + status + " " + rel);
            return null;
        }
        File f = new File(recordingDir, rel);
        File parent = f.getParentFile();
        if (parent != null) parent.mkdirs();
        long n = 0;
        try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(f)) {
            byte[] buf = new byte[1 << 16];
            int k;
            while ((k = in.read(buf)) != -1) { out.write(buf, 0, k); n += k; }
        }
        recorded.put(rel, f);
        bytes += n;
        if (!completing) updateCounter();
        return f;
    }

    private static final Pattern REF = Pattern.compile(
            "[\"'`(]([^\"'`()\\s<>{}|]+?\\.(?:png|jpe?g|webp|gif|svg|ogg|oga|mp3|wav|m4a|aac|json|js|mjs|css|wasm|pck|data|bin|ttf|otf|woff2?|fnt|atlas|txt|xml|glb|gltf|mp4|webm|unityweb|webmanifest)(?:\\.(?:gz|br))?)(?:[?#][^\"'`)]*)?[\"'`)]",
            Pattern.CASE_INSENSITIVE);

    /**
     * Completes the recording: looks in the text files already recorded (html, js, json, css) for names of
     * files the game has not requested yet (levels and sounds loaded later) and downloads the ones that exist.
     */
    private void complete() {
        final java.util.Set<String> seen = ConcurrentHashMap.newKeySet();
        seen.addAll(recorded.keySet());
        List<String> texts = new ArrayList<>(recorded.keySet());
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        try {
            for (int pass = 0; pass < 4 && !texts.isEmpty(); pass++) {
                // candidates: file names mentioned in the recorded texts, relative to the text's folder or to the root
                List<String> candidates = new ArrayList<>();
                for (String rel : texts) {
                    String low = rel.toLowerCase(Locale.ROOT);
                    if (!(low.endsWith(".html") || low.endsWith(".htm") || low.endsWith(".js") || low.endsWith(".json")
                            || low.endsWith(".css") || low.endsWith(".mjs"))) continue;
                    File f = recorded.get(rel);
                    if (f == null || f.length() > 30 * 1024 * 1024) continue;
                    String text;
                    try {
                        text = new String(Library.readBytes(new FileInputStream(f)), StandardCharsets.UTF_8);
                    } catch (Exception e) {
                        continue;
                    }
                    int k = rel.lastIndexOf('/');
                    String dir = k >= 0 ? rel.substring(0, k + 1) : "";
                    Matcher m = REF.matcher(text);
                    while (m.find()) {
                        String ref = m.group(1);
                        if (ref.contains("://") || ref.startsWith("//") || ref.startsWith("data:")) continue;
                        String[] cs = ref.startsWith("/") ? new String[]{normalize(ref.substring(1))}
                                : new String[]{normalize(dir + ref), normalize(ref)};
                        for (String c : cs) if (c != null && seen.add(c)) candidates.add(c);
                    }
                }
                if (candidates.size() > 3000) candidates = candidates.subList(0, 3000);
                final int total = candidates.size();
                final java.util.concurrent.atomic.AtomicInteger done = new java.util.concurrent.atomic.AtomicInteger();
                final List<String> newest = java.util.Collections.synchronizedList(new ArrayList<>());
                List<java.util.concurrent.Future<?>> fs = new ArrayList<>();
                for (final String c : candidates) {
                    fs.add(pool.submit(() -> {
                        try {
                            if (downloadTo(base + Uri.encode(c, "/"), c, null) != null) {
                                Log.d(TAG, "url: completed " + c);
                                newest.add(c);
                            }
                        } catch (Exception ignored) { }
                        int n = done.incrementAndGet();
                        if (n % 5 == 0 || n == total) {
                            ui.post(() -> counter.setText(getString(R.string.completing_counter, n, total, recorded.size())));
                        }
                    }));
                }
                for (java.util.concurrent.Future<?> f : fs) {
                    try { f.get(); } catch (Exception ignored) { }
                }
                texts = new ArrayList<>(newest);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** Resolves "a/./b/../c" and rejects paths that leave the game folder. */
    private static String normalize(String p) {
        java.util.ArrayDeque<String> parts = new java.util.ArrayDeque<>();
        for (String x : p.split("/")) {
            if (x.isEmpty() || x.equals(".")) continue;
            if (x.equals("..")) {
                if (parts.isEmpty()) return null;
                parts.removeLast();
            } else {
                parts.addLast(x);
            }
        }
        return parts.isEmpty() ? null : String.join("/", parts);
    }

    private static String type(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".gz") || n.endsWith(".br")) n = n.substring(0, n.length() - 3);
        if (n.endsWith(".js") || n.endsWith(".mjs")) return "application/javascript";
        if (n.endsWith(".wasm")) return "application/wasm";
        if (n.endsWith(".html") || n.endsWith(".htm")) return "text/html";
        int k = n.lastIndexOf('.');
        String m = k >= 0 ? MimeTypeMap.getSingleton().getMimeTypeFromExtension(n.substring(k + 1)) : null;
        return m != null ? m : "application/octet-stream";
    }

    // ---------------------------------------------------------------- 3) pack

    private void finishSetup() {
        if (!recorded.containsKey(pageName) && !recorded.containsKey("index.html")) {
            Toast.makeText(this, getString(R.string.page_not_recorded), Toast.LENGTH_LONG).show();
            return;
        }
        web.onPause();
        final EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setTextColor(Ui.TEXT);
        String suggestion = title.isEmpty() ? getString(R.string.web_game) : title;
        String h = Uri.parse(field.getText().toString().trim()).getHost();
        if (h != null && h.endsWith("itch.io")) suggestion += " [itch.io]";
        name.setText(Controls.safeFileName(suggestion));
        LinearLayout box = new LinearLayout(this);
        int p = Ui.dp(this, 20);
        box.setPadding(p, p / 2, p, 0);
        box.addView(name, new LinearLayout.LayoutParams(-1, -2));
        Ui.dialog(this).setTitle(R.string.game_name).setView(box)
                .setPositiveButton(R.string.next, (d, w) -> chooseDestination(Controls.safeFileName(name.getText().toString())))
                .setNegativeButton(R.string.back_to_game, (d, w) -> web.onResume()).show();
    }

    private void chooseDestination(final String name) {
        if (name.isEmpty()) { finishSetup(); return; }
        final List<Prefs.Folder> ps = Prefs.folders(this);
        List<String> op = new ArrayList<>();
        for (Prefs.Folder folderItem : ps) op.add(folderItem.path);
        op.add(getString(R.string.other_folder));
        Ui.dialog(this).setTitle(R.string.where_save_web).setItems(op.toArray(new String[0]), (d, w) -> {
            if (w < ps.size()) pack(name, ps.get(w).path);
            else pickFolder(c -> pack(name, c));
        }).setOnCancelListener(d -> web.onResume()).show();
    }

    private void pack(final String name, final String folder) {
        counter.setText(R.string.completing_missing);
        new Thread(() -> {
            String error = null;
            File dest = null;
            try {
                completing = true;
                complete();
                ui.post(() -> counter.setText(getString(R.string.creating_web, recorded.size())));
                File dir = new File(folder);
                dir.mkdirs();
                dest = new File(dir, name + ".web");
                for (int i = 2; dest.exists(); i++) dest = new File(dir, name + " (" + i + ").web");
                File tmp = new File(dir, dest.getName() + ".tmp");
                try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(tmp))) {
                    byte[] buf = new byte[1 << 16];
                    for (Map.Entry<String, File> e : recorded.entrySet()) {
                        z.putNextEntry(new ZipEntry(e.getKey()));
                        try (InputStream in = new FileInputStream(e.getValue())) {
                            int k;
                            while ((k = in.read(buf)) != -1) z.write(buf, 0, k);
                        }
                        z.closeEntry();
                    }
                    if (!recorded.containsKey("index.html") && !pageName.equals("index.html")) {
                        // guarantees the entry point under the default name: index.html redirects to the game page
                        z.putNextEntry(new ZipEntry("index.html"));
                        z.write(("<!DOCTYPE html><meta charset=utf-8><script>location.replace('" + pageName + "')</script>")
                                .getBytes(StandardCharsets.UTF_8));
                        z.closeEntry();
                    }
                }
                if (!tmp.renameTo(dest)) throw new Exception("could not write " + dest);
                String base = dest.getName().substring(0, dest.getName().length() - 4);
                if (coverUrl != null) downloadCover(coverUrl, new File(dir, base + ".png"));
                if (!insideLibrary(dest)) {
                    List<String> l = Prefs.looseGames(this);
                    if (!l.contains(dest.getPath())) l.add(dest.getPath());
                    Prefs.setLooseGames(this, l);
                }
                Log.d(TAG, "url: created " + dest + " (" + recorded.size() + " files)");
            } catch (Exception e) {
                Log.w(TAG, "url: packing failed", e);
                error = e.toString();
            }
            final String er = error;
            final File end = dest;
            ui.post(() -> {
                if (er != null) {
                    Toast.makeText(this, getString(R.string.error_generic, er), Toast.LENGTH_LONG).show();
                    updateCounter();
                } else {
                    Toast.makeText(this, getString(R.string.done_file, end.getName()), Toast.LENGTH_LONG).show();
                    finish();
                }
            });
        }).start();
    }

    private void downloadCover(String url, File dest) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestProperty("User-Agent", userAgent);
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            int status = c.getResponseCode();
            byte[] img = Library.readBytes(c.getInputStream());
            Bitmap b = BitmapFactory.decodeByteArray(img, 0, img.length);
            Log.d(TAG, "url: cover " + status + " " + img.length + " bytes, " + (b == null ? "invalid image" : b.getWidth() + "x" + b.getHeight()));
            if (b != null) Library.writePng(b, dest, 512);
        } catch (Exception e) {
            Log.w(TAG, "url: cover not downloaded", e);
        }
    }

    /** Is the file already listed through a library folder? (the folder, or a subfolder if "recursive" is on) */
    private boolean insideLibrary(File f) {
        String parent = f.getParentFile().getAbsolutePath();
        for (Prefs.Folder p : Prefs.folders(this)) {
            String root = new File(p.path).getAbsolutePath();
            if (parent.equals(root)) return true;
            if (p.recursive && parent.startsWith(root + "/")) return true;
        }
        return false;
    }
}
