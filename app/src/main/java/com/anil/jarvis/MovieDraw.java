package com.anil.jarvis;

import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 🪄 ఆటో వీడియో (14 Dec): what the video maker draws for the new pieces — 🗺️ the route card (the line drawn as the card
 * plays), 📊 the trip's numbers (counting up), 🔤 Telugu words popping on the beat, ✍️ subtitles, 🏍️ the dash overlay
 * (speed + a small route with where he was), 🎬 letterbox bars and 🙈 blurred faces. All text is drawn by the phone.
 */
final class MovieDraw {
    private MovieDraw() {}

    private static Paint text(Typeface tf, float size, int colour, Paint.Align al) {
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setTypeface(tf);
        t.setTextSize(size);
        t.setColor(colour);
        t.setTextAlign(al);
        return t;
    }

    private static void fit(Paint t, String s, float maxW) {
        float size = t.getTextSize();
        while (t.measureText(s) > maxW && size > 12) { size -= 2; t.setTextSize(size); }
    }

    private static void shadowText(Canvas cv, String s, float x, float y, Paint p, float alpha) {
        Paint e = new Paint(p);
        e.setStyle(Paint.Style.STROKE);
        e.setStrokeWidth(Math.max(3, p.getTextSize() / 9));
        e.setStrokeJoin(Paint.Join.ROUND);
        e.setColor(Color.BLACK);
        e.setAlpha(Math.round(190 * alpha));
        int a0 = p.getAlpha();
        p.setAlpha(Math.round(a0 * alpha));
        cv.drawText(s, x, y, e);
        cv.drawText(s, x, y, p);
        p.setAlpha(a0);
    }

    // ================================================================ 🗺️ the route card

    /** info: {line (encoded), from, to, km, title}. prog 0..1 over the card. */
    static void mapCard(Canvas cv, int W, int H, String info, Typeface tf, float prog, int accent) {
        JSONObject o;
        try { o = new JSONObject(info); } catch (Exception e) { o = new JSONObject(); }
        Paint bg = new Paint();
        bg.setShader(new LinearGradient(0, 0, 0, H, 0xFF0B1626, 0xFF050A12, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, W, H, bg);
        Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
        grid.setColor(0x1474E4FF);
        grid.setStrokeWidth(1);
        float step = Math.min(W, H) / 10f;
        for (float x = 0; x < W; x += step) cv.drawLine(x, 0, x, H, grid);
        for (float y = 0; y < H; y += step) cv.drawLine(0, y, W, y, grid);
        float s = Math.min(W, H);
        String title = o.optString("title");
        Paint tt = text(tf, s * 0.07f, Color.WHITE, Paint.Align.CENTER);
        fit(tt, title, W * 0.9f);
        if (!title.isEmpty()) shadowText(cv, title, W / 2f, s * 0.12f, tt, Math.min(1, prog * 4));
        List<double[]> pts = MapMath.decode(o.optString("line"));
        float top = s * 0.18f, bottom = H - s * 0.16f;
        if (pts.size() >= 2) {
            float[] xy = AutoSense.fitRoute(pts, W, bottom - top, s * 0.08f);
            int n = pts.size();
            float upto = Math.min(1, prog / 0.75f) * (n - 1);
            Path path = new Path();
            path.moveTo(xy[0], top + xy[1]);
            int last = (int) Math.floor(upto);
            for (int i = 1; i <= last && i < n; i++) path.lineTo(xy[i * 2], top + xy[i * 2 + 1]);
            float hx = xy[0], hy = top + xy[1];
            if (last < n - 1) {
                float f = upto - last;
                hx = xy[last * 2] + (xy[last * 2 + 2] - xy[last * 2]) * f;
                hy = top + xy[last * 2 + 1] + (xy[last * 2 + 3] - xy[last * 2 + 1]) * f;
                path.lineTo(hx, hy);
            } else { hx = xy[(n - 1) * 2]; hy = top + xy[(n - 1) * 2 + 1]; }
            Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
            glow.setStyle(Paint.Style.STROKE);
            glow.setStrokeCap(Paint.Cap.ROUND);
            glow.setStrokeJoin(Paint.Join.ROUND);
            glow.setColor(accent);
            glow.setAlpha(70);
            glow.setStrokeWidth(s * 0.03f);
            cv.drawPath(path, glow);
            glow.setAlpha(255);
            glow.setStrokeWidth(s * 0.011f);
            cv.drawPath(path, glow);
            Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
            dot.setColor(0xFF34D399);
            cv.drawCircle(xy[0], top + xy[1], s * 0.018f, dot);
            dot.setColor(0xFFFFD166);
            cv.drawCircle(hx, hy, s * 0.02f, dot);
            Paint lab = text(tf, s * 0.045f, 0xFFE6F6FF, Paint.Align.CENTER);
            String from = o.optString("from"), to = o.optString("to");
            if (!from.isEmpty()) shadowText(cv, from, xy[0], top + xy[1] - s * 0.035f, lab, 1);
            if (!to.isEmpty() && prog > 0.75f) shadowText(cv, to, xy[(n - 1) * 2], top + xy[(n - 1) * 2 + 1] - s * 0.035f, lab, Math.min(1, (prog - 0.75f) * 6));
        }
        double km = o.optDouble("km", 0);
        if (km > 0) {
            Paint k = text(tf, s * 0.06f, 0xFFFFD166, Paint.Align.CENTER);
            shadowText(cv, Math.round(km * Math.min(1, prog / 0.75f)) + " కి.మీ.", W / 2f, H - s * 0.06f, k, 1);
        }
    }

    // ================================================================ 📊 the numbers card

    /** info: {title, rows: [[value, label] …]}; numbers count up over the first 60 %. */
    static void statsCard(Canvas cv, int W, int H, String info, Typeface tf, float prog, int accent) {
        JSONObject o;
        try { o = new JSONObject(info); } catch (Exception e) { o = new JSONObject(); }
        Paint bg = new Paint();
        bg.setShader(new LinearGradient(0, 0, W, H, 0xFF101A2E, 0xFF060B14, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, W, H, bg);
        float s = Math.min(W, H);
        String title = o.optString("title");
        Paint tt = text(tf, s * 0.065f, Color.WHITE, Paint.Align.CENTER);
        fit(tt, title, W * 0.9f);
        if (!title.isEmpty()) shadowText(cv, title, W / 2f, s * 0.13f, tt, Math.min(1, prog * 4));
        JSONArray rows = o.optJSONArray("rows");
        int n = rows == null ? 0 : rows.length();
        if (n == 0) return;
        boolean wide = W > H;
        int cols = wide ? Math.min(3, n) : 1, rws = (int) Math.ceil(n / (double) cols);
        float top = s * 0.2f, cellW = W * 0.9f / cols, cellH = Math.min(s * 0.24f, (H - top - s * 0.06f) / rws);
        float count = Math.min(1, prog / 0.6f);
        for (int i = 0; i < n; i++) {
            JSONArray r = rows.optJSONArray(i);
            if (r == null) continue;
            String val = r.optString(0), lab = r.optString(1);
            float appear = Math.max(0, Math.min(1, (prog - i * 0.08f) * 5));
            if (appear <= 0) continue;
            int cx = i % cols, cy = i / cols;
            float x = W * 0.05f + cellW * cx + cellW / 2, y = top + cellH * cy;
            RectF box = new RectF(x - cellW * 0.46f, y + cellH * 0.06f, x + cellW * 0.46f, y + cellH * 0.94f);
            Paint card = new Paint(Paint.ANTI_ALIAS_FLAG);
            card.setColor(Color.argb(Math.round(60 * appear), 116, 228, 255));
            cv.drawRoundRect(box, s * 0.025f, s * 0.025f, card);
            String shown = val;
            try { double v = Double.parseDouble(val); shown = v == Math.rint(v) ? String.valueOf(Math.round(v * count)) : String.format(java.util.Locale.ROOT, "%.1f", v * count); } catch (Exception ignored) {}
            Paint big = text(tf, cellH * 0.38f, accent, Paint.Align.CENTER);
            fit(big, shown, box.width() * 0.9f);
            shadowText(cv, shown, x, box.top + box.height() * 0.5f, big, appear);
            Paint small = text(tf, cellH * 0.16f, 0xFFC9D8EA, Paint.Align.CENTER);
            fit(small, lab, box.width() * 0.9f);
            shadowText(cv, lab, x, box.top + box.height() * 0.8f, small, appear);
        }
    }

    // ================================================================ 🔤 words on the beat

    /** A caption whose words pop one by one at their times (video ms); t = now (video ms). */
    static void kinetic(Canvas cv, int W, int H, String s, long[] at, long t, Typeface tf, float alpha) {
        String[] words = s.trim().split("\\s+");
        float size = Math.min(W, H) * 0.075f;
        Paint p = text(tf, size, Color.WHITE, Paint.Align.LEFT);
        float total;
        while (true) {
            total = 0;
            for (String w : words) total += p.measureText(w + " ");
            if (total <= W * 0.9f || size < 16) break;
            size -= 2;
            p.setTextSize(size);
        }
        float x = (W - total) / 2, y = H - Math.min(W, H) * 0.1f;
        for (int i = 0; i < words.length; i++) {
            float wv = p.measureText(words[i] + " ");
            float k = i < at.length ? AutoSense.pop(t, at[i]) : 1;
            if (k > 0) {
                cv.save();
                float cx = x + p.measureText(words[i]) / 2;
                cv.scale(k, k, cx, y - size * 0.35f);
                p.setColor(i % 2 == 0 ? Color.WHITE : 0xFFFFD166);
                shadowText(cv, words[i], x, y, p, alpha);
                cv.restore();
            }
            x += wv;
        }
    }

    // ================================================================ ✍️ subtitles

    static void subtitle(Canvas cv, int W, int H, String s, Typeface tf, float alpha) {
        if (s == null || s.trim().isEmpty() || alpha <= 0) return;
        float size = Math.min(W, H) * 0.048f;
        Paint p = text(tf, size, Color.WHITE, Paint.Align.CENTER);
        List<String> lines = wrap(p, s.trim(), W * 0.86f, 2);
        float lh = size * 1.3f, y = H - Math.min(W, H) * 0.07f - (lines.size() - 1) * lh;
        float bw = 0;
        for (String l : lines) bw = Math.max(bw, p.measureText(l));
        Paint box = new Paint(Paint.ANTI_ALIAS_FLAG);
        box.setColor(Color.argb(Math.round(150 * alpha), 0, 0, 0));
        cv.drawRoundRect(new RectF(W / 2f - bw / 2 - size * 0.5f, y - size * 1.05f, W / 2f + bw / 2 + size * 0.5f, y + (lines.size() - 1) * lh + size * 0.4f), size * 0.3f, size * 0.3f, box);
        p.setAlpha(Math.round(255 * alpha));
        for (String l : lines) { cv.drawText(l, W / 2f, y, p); y += lh; }
    }

    private static List<String> wrap(Paint p, String s, float maxW, int maxLines) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String w : s.split("\\s+")) {
            String next = cur.length() == 0 ? w : cur + " " + w;
            if (p.measureText(next) > maxW && cur.length() > 0) { out.add(cur.toString()); cur = new StringBuilder(w); }
            else cur = new StringBuilder(next);
        }
        if (cur.length() > 0) out.add(cur.toString());
        while (out.size() > maxLines) { // (keep the last lines: the newest words)
            out.remove(0);
        }
        return out;
    }

    // ================================================================ 🏍️ the dash overlay

    /** Speed (NaN = not known) and a small route with the dot at along (0..1; NaN = no dot). */
    static void dash(Canvas cv, int W, int H, float kmh, List<double[]> route, float along, Typeface tf) {
        float s = Math.min(W, H);
        float pad = s * 0.04f;
        if (!Float.isNaN(kmh)) {
            Paint big = text(tf, s * 0.09f, Color.WHITE, Paint.Align.LEFT);
            String v = String.valueOf(Math.round(kmh));
            float bx = pad, by = H - pad - s * 0.035f;
            Paint panel = new Paint(Paint.ANTI_ALIAS_FLAG);
            panel.setColor(0x88000000);
            float vw = big.measureText(v);
            cv.drawRoundRect(new RectF(bx - s * 0.015f, by - s * 0.095f, bx + vw + s * 0.16f, by + s * 0.03f), s * 0.02f, s * 0.02f, panel);
            shadowText(cv, v, bx, by, big, 1);
            Paint unit = text(tf, s * 0.032f, 0xFFFFD166, Paint.Align.LEFT);
            cv.drawText("కి.మీ/గం", bx + vw + s * 0.015f, by, unit);
        }
        if (route != null && route.size() >= 2) {
            float bw = s * 0.26f, bh = s * 0.2f;
            float left = W - pad - bw, top = H - pad - bh;
            Paint panel = new Paint(Paint.ANTI_ALIAS_FLAG);
            panel.setColor(0x88000000);
            cv.drawRoundRect(new RectF(left, top, left + bw, top + bh), s * 0.02f, s * 0.02f, panel);
            float[] xy = AutoSense.fitRoute(route, bw, bh, s * 0.02f);
            Path path = new Path();
            path.moveTo(left + xy[0], top + xy[1]);
            for (int i = 1; i < route.size(); i++) path.lineTo(left + xy[i * 2], top + xy[i * 2 + 1]);
            Paint ln = new Paint(Paint.ANTI_ALIAS_FLAG);
            ln.setStyle(Paint.Style.STROKE);
            ln.setStrokeWidth(Math.max(2, s * 0.006f));
            ln.setColor(0xFF74E4FF);
            cv.drawPath(path, ln);
            if (!Float.isNaN(along)) {
                float pos = along * (route.size() - 1);
                int i0 = Math.min(route.size() - 2, (int) Math.floor(pos));
                float f = pos - i0;
                float x = left + xy[i0 * 2] + (xy[i0 * 2 + 2] - xy[i0 * 2]) * f, y = top + xy[i0 * 2 + 1] + (xy[i0 * 2 + 3] - xy[i0 * 2 + 1]) * f;
                Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
                dot.setColor(0xFFFFD166);
                cv.drawCircle(x, y, Math.max(4, s * 0.012f), dot);
            }
        }
    }

    // ================================================================ 🎬 letterbox, 🙈 faces, 🌀 the soft cinemagraph mask

    static void letterbox(Canvas cv, int W, int H) {
        Paint b = new Paint();
        b.setColor(Color.BLACK);
        float bar = W > H ? Math.max(0, (H - W / 2.35f) / 2) : H * 0.06f;
        cv.drawRect(0, 0, W, bar, b);
        cv.drawRect(0, H - bar, W, H, b);
    }

    /** Pixel blocks over each box (0..1 of the frame) — faces that must not show. */
    static void blurBoxes(Canvas cv, Bitmap frame, List<float[]> boxes) {
        if (boxes == null || boxes.isEmpty()) return;
        int W = frame.getWidth(), H = frame.getHeight();
        for (float[] b : boxes) {
            int l = Math.max(0, Math.round(b[0] * W)), t = Math.max(0, Math.round(b[1] * H)), r = Math.min(W, Math.round(b[2] * W)), bt = Math.min(H, Math.round(b[3] * H));
            if (r - l < 4 || bt - t < 4) continue;
            int bw = Math.max(2, (r - l) / 9), bh = Math.max(2, (bt - t) / 9);
            Bitmap part = Bitmap.createBitmap(frame, l, t, r - l, bt - t);
            Bitmap small = Bitmap.createScaledBitmap(part, Math.max(1, (r - l) / bw), Math.max(1, (bt - t) / bh), true);
            Paint p = new Paint();
            p.setFilterBitmap(false);
            cv.drawBitmap(small, null, new Rect(l, t, r, bt), p);
            small.recycle();
            if (part != frame) part.recycle();
        }
    }

    /** A W × H mask: the rect (0..1) solid with soft edges (for the part of a cinemagraph that moves). */
    static Bitmap softMask(int W, int H, float[] r) {
        Bitmap m = Bitmap.createBitmap(W, H, Bitmap.Config.ALPHA_8);
        Canvas c = new Canvas(m);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.BLACK);
        float feather = Math.max(4, Math.min(W, H) * 0.035f);
        p.setMaskFilter(new BlurMaskFilter(feather, BlurMaskFilter.Blur.NORMAL));
        c.drawRect(r[0] * W + feather / 2, r[1] * H + feather / 2, r[2] * W - feather / 2, r[3] * H - feather / 2, p);
        return m;
    }
}
