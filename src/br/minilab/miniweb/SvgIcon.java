package br.minilab.miniweb;

import android.graphics.Matrix;
import android.graphics.Path;
import android.graphics.RectF;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Minimal reader of outline SVG icons (Tabler Icons style: 24x24 viewBox, drawn with a stroke). Turns path, line,
 * polyline, polygon, circle, ellipse and rect elements into one android.graphics.Path in viewBox units. Elements with
 * stroke="none" (Tabler's invisible bounding square) are skipped. Icons of game packs do not go through aapt, so they
 * are read at run time.
 */
final class SvgIcon {
    final Path path = new Path();
    float size = 24;   // viewBox width

    private SvgIcon() { }

    private static final Pattern ELEMENT = Pattern.compile("<(path|line|polyline|polygon|circle|ellipse|rect)\\b([^>]*)/?>");
    private static final Pattern ATTR = Pattern.compile("([a-zA-Z-]+)\\s*=\\s*\"([^\"]*)\"");

    static SvgIcon parse(String svg) {
        SvgIcon r = new SvgIcon();
        Matcher vb = Pattern.compile("viewBox\\s*=\\s*\"[-\\d.]+[ ,]+[-\\d.]+[ ,]+([\\d.]+)").matcher(svg);
        if (vb.find()) r.size = Float.parseFloat(vb.group(1));
        Matcher m = ELEMENT.matcher(svg);
        while (m.find()) {
            java.util.Map<String, String> a = new java.util.HashMap<>();
            Matcher am = ATTR.matcher(m.group(2));
            while (am.find()) a.put(am.group(1), am.group(2));
            if ("none".equals(a.get("stroke"))) continue;
            try {
                switch (m.group(1)) {
                    case "path": r.addPath(a.get("d")); break;
                    case "line":
                        r.path.moveTo(f(a, "x1"), f(a, "y1"));
                        r.path.lineTo(f(a, "x2"), f(a, "y2"));
                        break;
                    case "polyline":
                    case "polygon": {
                        float[] p = numbers(a.get("points"));
                        for (int i = 0; i + 1 < p.length; i += 2) {
                            if (i == 0) r.path.moveTo(p[i], p[i + 1]); else r.path.lineTo(p[i], p[i + 1]);
                        }
                        if (m.group(1).equals("polygon")) r.path.close();
                        break;
                    }
                    case "circle":
                        r.path.addCircle(f(a, "cx"), f(a, "cy"), f(a, "r"), Path.Direction.CW);
                        break;
                    case "ellipse": {
                        float cx = f(a, "cx"), cy = f(a, "cy"), rx = f(a, "rx"), ry = f(a, "ry");
                        r.path.addOval(new RectF(cx - rx, cy - ry, cx + rx, cy + ry), Path.Direction.CW);
                        break;
                    }
                    case "rect": {
                        float x = f(a, "x"), y = f(a, "y"), w = f(a, "width"), h = f(a, "height");
                        float rx = a.containsKey("rx") ? f(a, "rx") : f(a, "ry"), ry = a.containsKey("ry") ? f(a, "ry") : rx;
                        r.path.addRoundRect(new RectF(x, y, x + w, y + h), rx, ry, Path.Direction.CW);
                        break;
                    }
                    default: break;
                }
            } catch (RuntimeException ignored) {
                // a malformed element is left out; the rest of the icon is still drawn
            }
        }
        return r;
    }

    private static float f(java.util.Map<String, String> a, String k) {
        String v = a.get(k);
        return v == null || v.isEmpty() ? 0 : Float.parseFloat(v);
    }

    private static final Pattern NUMBER = Pattern.compile("[-+]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?");

    private static float[] numbers(String s) {
        if (s == null) return new float[0];
        Matcher m = NUMBER.matcher(s);
        java.util.List<Float> l = new java.util.ArrayList<>();
        while (m.find()) l.add(Float.parseFloat(m.group()));
        float[] r = new float[l.size()];
        for (int i = 0; i < r.length; i++) r[i] = l.get(i);
        return r;
    }

    // ---------------------------------------------------------------- path data

    private String d;
    private int pos;

    private void addPath(String data) {
        if (data == null) return;
        d = data;
        pos = 0;
        float x = 0, y = 0, sx = 0, sy = 0, cx = 0, cy = 0;   // current, subpath start, last control point
        char cmd = 0, prev = 0;
        while (true) {
            skip();
            if (pos >= d.length()) break;
            char ch = d.charAt(pos);
            if (Character.isLetter(ch)) { cmd = ch; pos++; }
            else if (cmd == 0) break;
            boolean rel = Character.isLowerCase(cmd);
            float ox = rel ? x : 0, oy = rel ? y : 0;
            switch (Character.toUpperCase(cmd)) {
                case 'M':
                    x = ox + num(); y = oy + num();
                    path.moveTo(x, y);
                    sx = x; sy = y;
                    cmd = rel ? 'l' : 'L';   // more pairs after a moveto are linetos
                    break;
                case 'L': x = ox + num(); y = oy + num(); path.lineTo(x, y); break;
                case 'H': x = ox + num(); path.lineTo(x, y); break;
                case 'V': y = oy + num(); path.lineTo(x, y); break;
                case 'C': {
                    float x1 = ox + num(), y1 = oy + num(), x2 = ox + num(), y2 = oy + num();
                    x = ox + num(); y = oy + num();
                    path.cubicTo(x1, y1, x2, y2, x, y);
                    cx = x2; cy = y2;
                    break;
                }
                case 'S': {
                    boolean c = "CcSs".indexOf(prev) >= 0;
                    float x1 = c ? 2 * x - cx : x, y1 = c ? 2 * y - cy : y;
                    float x2 = ox + num(), y2 = oy + num();
                    x = ox + num(); y = oy + num();
                    path.cubicTo(x1, y1, x2, y2, x, y);
                    cx = x2; cy = y2;
                    break;
                }
                case 'Q': {
                    float x1 = ox + num(), y1 = oy + num();
                    x = ox + num(); y = oy + num();
                    path.quadTo(x1, y1, x, y);
                    cx = x1; cy = y1;
                    break;
                }
                case 'T': {
                    boolean q = "QqTt".indexOf(prev) >= 0;
                    float x1 = q ? 2 * x - cx : x, y1 = q ? 2 * y - cy : y;
                    x = ox + num(); y = oy + num();
                    path.quadTo(x1, y1, x, y);
                    cx = x1; cy = y1;
                    break;
                }
                case 'A': {
                    float rx = num(), ry = num(), rot = num();
                    boolean large = flag(), sweep = flag();
                    float nx = ox + num(), ny = oy + num();
                    arc(x, y, nx, ny, rx, ry, rot, large, sweep);
                    x = nx; y = ny;
                    break;
                }
                case 'Z':
                    path.close();
                    x = sx; y = sy;
                    break;
                default:
                    return;   // unknown command: stop reading this path
            }
            prev = cmd;
        }
    }

    private void skip() {
        while (pos < d.length() && (Character.isWhitespace(d.charAt(pos)) || d.charAt(pos) == ',')) pos++;
    }

    private float num() {
        skip();
        Matcher m = NUMBER.matcher(d);
        if (!m.find(pos) || m.start() != pos) throw new IllegalArgumentException("number at " + pos);
        pos = m.end();
        return Float.parseFloat(m.group());
    }

    /** Arc flags may be written without separators ("a1 1 0 01 2 2"): one character each. */
    private boolean flag() {
        skip();
        char c = d.charAt(pos++);
        return c == '1';
    }

    /** SVG endpoint arc → center parametrization (SVG 1.1 F.6.5), drawn with Path.arcTo. */
    private void arc(float x1, float y1, float x2, float y2, float rx, float ry, float rotDeg, boolean large, boolean sweep) {
        if (x1 == x2 && y1 == y2) return;
        rx = Math.abs(rx); ry = Math.abs(ry);
        if (rx == 0 || ry == 0) { path.lineTo(x2, y2); return; }
        double phi = Math.toRadians(rotDeg), cos = Math.cos(phi), sin = Math.sin(phi);
        double dx = (x1 - x2) / 2.0, dy = (y1 - y2) / 2.0;
        double xp = cos * dx + sin * dy, yp = -sin * dx + cos * dy;
        double lambda = xp * xp / (rx * rx) + yp * yp / (ry * ry);
        if (lambda > 1) { double s = Math.sqrt(lambda); rx *= s; ry *= s; }
        double num = rx * rx * ry * ry - rx * rx * yp * yp - ry * ry * xp * xp;
        double den = rx * rx * yp * yp + ry * ry * xp * xp;
        double co = Math.sqrt(Math.max(0, num / den)) * (large == sweep ? -1 : 1);
        double cxp = co * rx * yp / ry, cyp = -co * ry * xp / rx;
        double ccx = cos * cxp - sin * cyp + (x1 + x2) / 2.0, ccy = sin * cxp + cos * cyp + (y1 + y2) / 2.0;
        double t1 = angle(1, 0, (xp - cxp) / rx, (yp - cyp) / ry);
        double dt = angle((xp - cxp) / rx, (yp - cyp) / ry, (-xp - cxp) / rx, (-yp - cyp) / ry);
        if (!sweep && dt > 0) dt -= 360; else if (sweep && dt < 0) dt += 360;
        RectF oval = new RectF((float) (ccx - rx), (float) (ccy - ry), (float) (ccx + rx), (float) (ccy + ry));
        if (rotDeg == 0) {
            path.arcTo(oval, (float) t1, (float) dt, false);
        } else {   // rotated ellipse: draw it upright around its center, then rotate
            Path p = new Path();
            p.arcTo(oval, (float) t1, (float) dt, true);
            Matrix mx = new Matrix();
            mx.setRotate(rotDeg, (float) ccx, (float) ccy);
            p.transform(mx);
            path.lineTo(x1, y1);
            path.addPath(p);
            path.moveTo(x2, y2);
        }
    }

    private static double angle(double ux, double uy, double vx, double vy) {
        double a = Math.toDegrees(Math.atan2(ux * vy - uy * vx, ux * vx + uy * vy));
        return a;
    }
}
