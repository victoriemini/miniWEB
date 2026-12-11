package br.minilab.miniweb;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Finds the games (.web and .swf) in the library folders and extracts covers. */
final class Library {
    private Library() { }

    static final class Game {
        final File file;
        final String name;      // file name without .web/.swf
        final String gameKey;     // identity (save, config, cover): see GameId
        final String title;    // before the first " (" or " ["
        final String tags; // the rest: (BR) [gameJAM] ...
        final boolean loose;
        final String searchKey;   // sort key
        final String findKey;     // what the search matches (title, other titles, franchises)
        final String fpId;      // Flashpoint catalog id (installed or not), or null

        boolean flash() { return fpId != null || GameId.isSwf(file); }

        /** Flashpoint game: f is where the zip is (or would be) installed. */
        Game(File f, Flashpoint.Entry e) {
            file = f;
            loose = false;
            name = e.title;
            gameKey = e.gameKey();
            title = e.title;
            tags = "";
            searchKey = normalize(e.title);
            findKey = normalize(e.searchText());
            fpId = e.id;
        }

        Game(Context c, File f, boolean loose) {
            file = f;
            this.loose = loose;
            name = GameId.baseName(f.getName());
            gameKey = GameId.keyFor(c, f);
            int k = cutIndex(name);
            title = k > 0 ? name.substring(0, k).trim() : name;
            tags = k > 0 ? name.substring(k).trim() : "";
            searchKey = normalize(name);
            fpId = gameKey.startsWith(Flashpoint.KEY_PREFIX) ? gameKey.substring(Flashpoint.KEY_PREFIX.length()) : null;
            Flashpoint.Entry e = fpId != null ? Flashpoint.find(c, fpId) : null;
            findKey = e != null ? searchKey + "\n" + normalize(e.searchText()) : searchKey;
        }
    }

    private static int cutIndex(String s) {
        int a = s.indexOf(" ("), b = s.indexOf(" [");
        if (a < 0) return b;
        if (b < 0) return a;
        return Math.min(a, b);
    }

    static String normalize(String s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return n.toLowerCase(Locale.ROOT);
    }

    static List<Game> scan(Context c) {
        List<Game> r = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Game g : Flashpoint.installedGames(c)) if (seen.add(g.file.getAbsolutePath())) r.add(g);
        if (!Prefs.canReadFiles()) return r;
        for (Prefs.Folder p : Prefs.folders(c)) {
            scanFolder(c, new File(p.path), p.recursive ? 8 : 0, r, seen);
        }
        for (String s : Prefs.looseGames(c)) {
            File f = new File(s);
            if (f.isFile() && seen.add(f.getAbsolutePath())) r.add(new Game(c, f, true));
        }
        return r;
    }

    static boolean isGame(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".web") || n.endsWith(".swf");
    }

    private static void scanFolder(Context c, File d, int depth, List<Game> r, Set<String> seen) {
        File[] fs = d.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName();
            if (n.startsWith(".")) continue;
            if (f.isDirectory()) {
                if (depth > 0) scanFolder(c, f, depth - 1, r, seen);
            } else if (isGame(n) && seen.add(f.getAbsolutePath())) {
                r.add(new Game(c, f, false));
            }
        }
    }

    static void sortGames(Context c, List<Game> l) {
        final String o = Prefs.sortOrder(c);
        Collections.sort(l, (x, y) -> {
            switch (o) {
                case "za": return y.searchKey.compareTo(x.searchKey);
                case "recentes": return Long.compare(Prefs.lastPlayed(c, y.gameKey), Prefs.lastPlayed(c, x.gameKey));
                case "novos": return Long.compare(y.file.lastModified(), x.file.lastModified());
                default: return x.searchKey.compareTo(y.searchKey);
            }
        });
    }

    // ---------------------------------------------------------------- covers

    private static final String[] COVER_NAMES = {"capa.png", "capa.jpg", "cover.png", "cover.jpg",
            "thumbnail.png", "thumbnail.jpg", "icon.png", "favicon.png", "index.icon.png",
            "index.apple-touch-icon.png", "apple-touch-icon.png", "icon.jpg", "logo.png",
            "icons/icon-512.png", "icons/icon-256.png", "icons/icon-128.png", "icon/icon.png",
            "TemplateData/favicon.png", "index.png", "splash.png", "title.png"};
    private static final java.util.regex.Pattern IMG_HTML = java.util.regex.Pattern.compile(
            "<(?:meta[^>]+property=[\"']og:image[\"'][^>]+content|link[^>]+rel=[\"'](?:apple-touch-icon|icon)[\"'][^>]+href)=[\"']([^\"']+)[\"']",
            java.util.regex.Pattern.CASE_INSENSITIVE);

    /** Cover chosen by the user (kept in the data folder). */
    static File chosenCover(Context c, String gameKey) {
        return new File(Prefs.subDir(c, "capas"), GameId.fileFor(gameKey) + ".png");
    }

    /** Screenshot taken by the player the first time the game runs. */
    static File screenshotFile(Context c, String gameKey) {
        return new File(Prefs.subDir(c, "capas"), GameId.fileFor(gameKey) + ".tela.png");
    }

    static File imageNextToGame(Game j) {
        File parent = j.file.getParentFile();
        for (String ext : new String[]{".png", ".jpg", ".jpeg", ".webp"}) {
            File f = new File(parent, j.name + ext);
            if (f.isFile()) return f;
        }
        return null;
    }

    /** Deletes a game's cached thumbnails (after changing the cover). */
    static void forgetCover(Context c, File file) {
        String pre = Integer.toHexString(file.getAbsolutePath().hashCode()) + "_";
        File[] fs = Prefs.coversDir(c).listFiles();
        if (fs != null) for (File f : fs) if (f.getName().startsWith(pre)) f.delete();
    }

    /**
     * Cached cover (generated if needed). May be slow: call it off the UI thread.
     * Order: chosen > image next to the .web > inside the .web > miniWEB-art (logo over hero) > Flashpoint logo >
     * screenshot.
     */
    static Bitmap cover(Context c, Game j, int side) {
        File chosen = chosenCover(c, j.gameKey);
        File nextToGame = imageNextToGame(j);
        File photo = screenshotFile(c, j.gameKey);
        long source = Math.max(j.file.lastModified(), Math.max(chosen.lastModified(),
                Math.max(photo.lastModified(), nextToGame != null ? nextToGame.lastModified() : 0)));
        boolean art = j.fpId != null && Art.has(c, j.fpId);
        File cache = new File(Prefs.coversDir(c),
                Integer.toHexString(j.file.getAbsolutePath().hashCode()) + "_" + side + (art ? "a" : "") + ".png");
        if (cache.exists() && cache.lastModified() >= source) {
            Bitmap b = BitmapFactory.decodeFile(cache.getPath());
            if (b != null) return b;
        }
        byte[] img = null;
        if (chosen.isFile()) img = readFile(chosen);
        if (img == null && nextToGame != null) img = readFile(nextToGame);
        if (img == null && !j.flash()) img = coverFromZip(j.file);
        boolean own = img != null;   // chosen, next to the game or inside it
        Bitmap b = null;
        if (!own && art) b = Art.cover(c, j.fpId, side);
        if (b == null) {
            if (img == null && j.fpId != null) img = Flashpoint.logo(c, j.fpId);   // store logo, also before installing
            if (img == null && photo.isFile()) img = readFile(photo);
            if (img == null) return null;
            b = downscale(img, side);
            if (b == null) return null;
            if (art && !own) return b;   // art not downloaded yet: try again later
        }
        try (FileOutputStream o = new FileOutputStream(cache)) {
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
        } catch (Exception ignored) { }
        return b;
    }

    /** Images inside the .web (to choose the cover), from largest to smallest. */
    static List<String> imagesInZip(File f, int minSize, int maxSize) {
        final List<String> names = new ArrayList<>();
        if (GameId.isSwf(f)) return names;
        final java.util.Map<String, Integer> areas = new java.util.HashMap<>();
        try (ZipFile z = new ZipFile(f)) {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String n = e.getName();
                String low = n.toLowerCase(Locale.ROOT);
                if (e.isDirectory() || n.startsWith("__MACOSX/")) continue;
                if (!(low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg")
                        || low.endsWith(".webp") || low.endsWith(".gif"))) continue;
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                try (InputStream in = z.getInputStream(e)) {
                    BitmapFactory.decodeStream(in, null, o);
                }
                if (o.outWidth < minSize || o.outHeight < minSize) continue;
                names.add(n);
                areas.put(n, o.outWidth * o.outHeight);
            }
        } catch (Exception ignored) { }
        Collections.sort(names, (a, b) -> areas.get(b) - areas.get(a));
        return names.size() > maxSize ? new ArrayList<>(names.subList(0, maxSize)) : names;
    }

    static byte[] readFromZip(File f, String name) {
        try (ZipFile z = new ZipFile(f)) {
            ZipEntry e = z.getEntry(name);
            return e != null ? readBytes(z.getInputStream(e)) : null;
        } catch (Exception e) {
            return null;
        }
    }

    static Bitmap thumbnail(byte[] img, int side) {
        return img == null ? null : downscale(img, side);
    }

    /** Writes an image as PNG of at most 'side' px. */
    static void writePng(Bitmap b, File dest, int side) throws java.io.IOException {
        int w = b.getWidth(), h = b.getHeight();
        float k = Math.min(1f, side / (float) Math.max(w, h));
        Bitmap r = k < 1f ? Bitmap.createScaledBitmap(b, Math.round(w * k), Math.round(h * k), true) : b;
        File parent = dest.getParentFile();
        if (parent != null) parent.mkdirs();
        File tmp = new File(parent, dest.getName() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            r.compress(Bitmap.CompressFormat.PNG, 100, o);
        }
        if (!tmp.renameTo(dest)) {
            dest.delete();
            if (!tmp.renameTo(dest)) throw new java.io.IOException("could not write " + dest);
        }
    }

    /** What can be learned from the game file, for the game page. */
    static final class Info {
        JSONObject cfg = new JSONObject();   // miniweb.json (empty if missing)
        String engine;                        // engine detected from the files (or null)
        int fileCount;
    }

    static Info emptyInfo(String engine) {
        Info r = new Info();
        r.engine = engine;
        return r;
    }

    static Info readInfo(File f) {
        Info r = new Info();
        if (GameId.isSwf(f)) {
            r.engine = "Flash";
            r.fileCount = 1;
            return r;
        }
        try (ZipFile z = new ZipFile(f)) {
            String root = rootOf(z);
            ZipEntry cfg = z.getEntry(root + "miniweb.json");
            if (cfg != null) r.cfg = new JSONObject(new String(readBytes(z.getInputStream(cfg)), StandardCharsets.UTF_8));
            Enumeration<? extends ZipEntry> es = z.entries();
            String engine = null;
            while (es.hasMoreElements()) {
                String n = es.nextElement().getName().toLowerCase(Locale.ROOT);
                r.fileCount++;
                if (engine != null) continue;
                if (n.endsWith("gdjs.js") || n.contains("/gdjs/") || n.startsWith("gdjs")) engine = "GDevelop";
                else if (n.endsWith(".loader.js") || n.endsWith(".framework.js") || n.endsWith(".framework.js.gz")
                        || n.endsWith(".framework.js.br")) engine = "Unity";
                else if (n.endsWith("c3runtime.js") || n.endsWith("c2runtime.js")) engine = "Construct";
                else if (n.endsWith(".pck")) engine = "Godot";
                else if (n.endsWith("rpg_core.js") || n.endsWith("rmmz_core.js")) engine = "RPG Maker";
                else if (n.endsWith("phaser.min.js") || n.endsWith("phaser.js")) engine = "Phaser";
                else if (n.endsWith(".swf")) engine = "Flash";
                else if (PlayerActivity.isDirector(n)) engine = "Shockwave";
            }
            r.engine = engine;
        } catch (Exception ignored) { }
        return r;
    }

    private static byte[] coverFromZip(File f) {
        try (ZipFile z = new ZipFile(f)) {
            String root = rootOf(z);
            ZipEntry cfg = z.getEntry(root + "miniweb.json");
            if (cfg != null) {
                JSONObject o = new JSONObject(new String(readBytes(z.getInputStream(cfg)), StandardCharsets.UTF_8));
                String cover = Controls.optString(o, "cover", "capa");
                if (!cover.isEmpty()) {
                    ZipEntry e = z.getEntry(root + cover);
                    if (e != null) return readBytes(z.getInputStream(e));
                }
            }
            for (String n : COVER_NAMES) {
                ZipEntry e = z.getEntry(root + n);
                if (e != null) return readBytes(z.getInputStream(e));
            }
            ZipEntry idx = z.getEntry(root + "index.html");
            if (idx != null) {
                java.util.regex.Matcher m = IMG_HTML.matcher(new String(readBytes(z.getInputStream(idx)), StandardCharsets.UTF_8));
                while (m.find()) {
                    String src = m.group(1).replaceFirst("^\\./", "");
                    if (src.contains("://") || src.startsWith("data:")) continue;
                    ZipEntry e = z.getEntry(root + src);
                    if (e != null) return readBytes(z.getInputStream(e));
                }
            }
            for (String m : new String[]{"manifest.webmanifest", "manifest.json"}) {
                ZipEntry e = z.getEntry(root + m);
                if (e == null) continue;
                JSONArray icons = new JSONObject(new String(readBytes(z.getInputStream(e)), StandardCharsets.UTF_8))
                        .optJSONArray("icons");
                if (icons == null) continue;
                String best = null;
                int largest = -1;
                for (int i = 0; i < icons.length(); i++) {
                    JSONObject ic = icons.getJSONObject(i);
                    String sizes = ic.optString("sizes", "0x0");
                    int t = 0;
                    try { t = Integer.parseInt(sizes.split("[xX ]")[0]); } catch (Exception ignored) { }
                    if (t > largest) { largest = t; best = ic.optString("src", null); }
                }
                if (best != null) {
                    ZipEntry ie = z.getEntry(root + best.replaceFirst("^\\./", ""));
                    if (ie != null) return readBytes(z.getInputStream(ie));
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    /** Folder (inside the zip) holding the shallowest index.html. */
    static String rootOf(ZipFile z) {
        String best = null;
        int depth = Integer.MAX_VALUE;
        Enumeration<? extends ZipEntry> en = z.entries();
        while (en.hasMoreElements()) {
            String n = en.nextElement().getName();
            if (n.startsWith("__MACOSX/")) continue;
            String low = n.toLowerCase(Locale.ROOT);
            if (low.equals("index.html") || low.endsWith("/index.html")) {
                int d = n.length() - n.replace("/", "").length();
                if (d < depth) { depth = d; best = n; }
            }
        }
        if (best == null) return "";
        int k = best.lastIndexOf('/');
        return k >= 0 ? best.substring(0, k + 1) : "";
    }

    private static Bitmap downscale(byte[] img, int side) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(img, 0, img.length, o);
        int sample = 1;
        while (o.outWidth / (sample * 2) >= side && o.outHeight / (sample * 2) >= side) sample *= 2;
        o.inJustDecodeBounds = false;
        o.inSampleSize = sample;
        return BitmapFactory.decodeByteArray(img, 0, img.length, o);
    }

    static byte[] readFile(File f) {
        try { return readBytes(new java.io.FileInputStream(f)); } catch (Exception e) { return null; }
    }

    static byte[] readBytes(InputStream in) throws java.io.IOException {
        try (InputStream s = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int n;
            while ((n = s.read(b)) != -1) out.write(b, 0, n);
            return out.toByteArray();
        }
    }
}
