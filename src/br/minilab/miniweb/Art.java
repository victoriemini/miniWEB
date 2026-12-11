package br.minilab.miniweb;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Covers from miniWEB-art: the game's logo over its hero image, square. miniWEB-db's "art" field says which games
 * have both, so the app only asks the server for those. The images are kept in the cache after the first download.
 */
final class Art {
    private static final String BASE = "https://raw.githubusercontent.com/victoriemini/miniWEB-art/main/games/";

    private Art() { }

    /** True when miniWEB-db lists a logo and a hero for the game. */
    static boolean has(Context c, String fpId) {
        JSONObject e = fpId != null ? GameDb.find(c, fpId) : null;
        JSONArray a = e != null ? e.optJSONArray("art") : null;
        if (a == null) return false;
        boolean logo = false, hero = false;
        for (int i = 0; i < a.length(); i++) {
            logo |= "logo".equals(a.optString(i));
            hero |= "hero".equals(a.optString(i));
        }
        return logo && hero;
    }

    /** The cover (side x side) or null when an image is missing (offline). Blocking: call it off the UI thread. */
    static Bitmap cover(Context c, String fpId, int side) {
        Bitmap hero = decode(fetch(c, fpId, "hero"), side);
        Bitmap logo = decode(fetch(c, fpId, "logo"), side);
        if (hero == null || logo == null) return null;
        Bitmap out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        // hero: fills the square, cropped at the sides (or top and bottom)
        float s = Math.max(side / (float) hero.getWidth(), side / (float) hero.getHeight());
        float w = hero.getWidth() * s, h = hero.getHeight() * s;
        cv.drawBitmap(hero, null, new RectF((side - w) / 2, (side - h) / 2, (side + w) / 2, (side + h) / 2), p);
        // logo: on top, like a title screen; 90% of the width, at most 45% of the height
        s = Math.min(side * 0.9f / logo.getWidth(), side * 0.45f / logo.getHeight());
        w = logo.getWidth() * s;
        h = logo.getHeight() * s;
        float top = side * 0.05f;
        cv.drawBitmap(logo, null, new RectF((side - w) / 2, top, (side + w) / 2, top + h), p);
        return out;
    }

    private static Bitmap decode(byte[] img, int side) {
        if (img == null) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(img, 0, img.length, o);
        int sample = 1;
        while (o.outWidth / (sample * 2) >= side && o.outHeight / (sample * 2) >= side) sample *= 2;
        o.inJustDecodeBounds = false;
        o.inSampleSize = sample;
        return BitmapFactory.decodeByteArray(img, 0, img.length, o);
    }

    /** games/<id>/<name>.png, from the cache or miniWEB-art; null offline. */
    private static byte[] fetch(Context c, String id, String name) {
        File d = new File(c.getCacheDir(), "mw_art");
        File f = new File(d, id + "_" + name + ".png");
        if (f.isFile()) return Library.readFile(f);
        d.mkdirs();
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(BASE + id + "/" + name + ".png").openConnection();
            con.setRequestProperty("User-Agent", Flashpoint.userAgent(c));
            con.setConnectTimeout(10000);
            con.setReadTimeout(30000);
            if (con.getResponseCode() != 200) return null;
            byte[] b;
            try (InputStream in = con.getInputStream()) { b = Library.readBytes(in); }
            File tmp = new File(d, id + "_" + name + ".tmp");
            try (OutputStream out = new FileOutputStream(tmp)) { out.write(b); }
            tmp.renameTo(f);
            return b;
        } catch (Exception e) {
            return null;
        } finally {
            if (con != null) con.disconnect();
        }
    }
}
