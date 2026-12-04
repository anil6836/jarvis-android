package com.anil.jarvis;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * 📸 The studio's picture maker (camera + studio build 2, 4 Dec 2026): opens a photo upright (its EXIF turn), replays
 * a {@link StudioDoc} on it (cut / turn → new background → grain → light / colour / look → sharpness → 🙈 areas →
 * frame or card → words / stickers), and saves the result as a NEW JPEG in Pictures/Jarvis/studio (the original is
 * never touched; nothing of its place / GPS is copied). Screen size while he works; full size (up to ~12.6 MP, a
 * 50 / 200 MP photo is opened at 12.6 MP) when he saves. Telugu words are always drawn by the phone (our fonts).
 * Build 4 (on-phone AI, ₹0): 🧽 / 🩹 healed pieces drawn over the photo, 😊 a light touch-up, 🌫️ portrait blur after
 * the shot (the cut-out, and the depth model when he turns it on), 🔍 the save made bigger (up to 2×, ≤ 16 MP).
 */
final class StudioRender {
    private StudioRender() {}

    static final int PREVIEW = 1600;
    static final long FULL_MAX = 12_600_000L;
    static final long UP_MAX = 16_000_000L;
    /** Written inside studio copies that had 😊 touch-up, so 🪪 passport photos refuse them (never a beautified face). */
    static final String TOUCH_MARK = "JarvisStudioTouchUp";
    static final String FOLDER = "Jarvis/studio";

    // ================================================================ opening a photo

    /** Upright (EXIF turn applied), at most maxPixels. */
    static Bitmap decode(Context c, Uri u, long maxPixels) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = c.getContentResolver().openInputStream(u)) { BitmapFactory.decodeStream(in, null, o); }
        if (o.outWidth <= 0 || o.outHeight <= 0) throw new IOException("ఇది ఫోటో కాదు / తెరవలేకపోయాను");
        int s = 1;
        while ((long) (o.outWidth / (s * 2)) * (o.outHeight / (s * 2)) >= maxPixels && (long) (o.outWidth / s) * (o.outHeight / s) > maxPixels) s *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = s;
        d.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap b;
        try (InputStream in = c.getContentResolver().openInputStream(u)) { b = BitmapFactory.decodeStream(in, null, d); }
        if (b == null) throw new IOException("ఫోటో తెరవలేకపోయాను");
        long px = (long) b.getWidth() * b.getHeight();
        if (px > maxPixels * 1.02) {
            double k = Math.sqrt(maxPixels / (double) px);
            Bitmap n = Bitmap.createScaledBitmap(b, Math.max(1, (int) Math.round(b.getWidth() * k)), Math.max(1, (int) Math.round(b.getHeight() * k)), true);
            if (n != b) b.recycle();
            b = n;
        }
        return upright(b, orientation(c, u));
    }

    /** The photo's full size, upright, without opening it. */
    static int[] size(Context c, Uri u) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = c.getContentResolver().openInputStream(u)) { BitmapFactory.decodeStream(in, null, o); } catch (Exception e) { return new int[]{0, 0}; }
        int ori = orientation(c, u);
        return ori >= 5 && ori <= 8 ? new int[]{o.outHeight, o.outWidth} : new int[]{o.outWidth, o.outHeight};
    }

    static int orientation(Context c, Uri u) {
        try (InputStream in = c.getContentResolver().openInputStream(u)) {
            return in == null ? 1 : new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (Exception e) { return 1; }
    }

    static Bitmap upright(Bitmap b, int ori) {
        Matrix m = new Matrix();
        switch (ori) {
            case 2: m.setScale(-1, 1); break;
            case 3: m.setRotate(180); break;
            case 4: m.setScale(1, -1); break;
            case 5: m.setRotate(90); m.postScale(-1, 1); break;
            case 6: m.setRotate(90); break;
            case 7: m.setRotate(270); m.postScale(-1, 1); break;
            case 8: m.setRotate(270); break;
            default: return b;
        }
        Bitmap r = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        if (r != b) b.recycle();
        return r;
    }

    // ================================================================ the whole edit

    /** A cut-out: 0..1 for each point of the upright original, at w×h. */
    static final class Mask {
        final float[] m;
        final int w, h;
        Mask(float[] m, int w, int h) { this.m = m; this.w = w; this.h = h; }
    }

    /** What an edit needs besides the photo (each may be null): the cut-out, his background photo, healed pieces, the depth, the faces. */
    static final class Aids {
        Mask mask;
        Bitmap bgPhoto;
        List<Patch> patches;
        Depth depth;
        List<Skin> faces;

        Aids() {}
        Aids(Mask m, Bitmap bg) { mask = m; bgPhoto = bg; }
    }

    /** A healed piece: its pixels at (x, y) of the photo it was made from; see-through outside the hole. */
    static final class Patch {
        final int x, y;
        final Bitmap bmp;
        Patch(int x, int y, Bitmap b) { this.x = x; this.y = y; bmp = b; }
    }

    /** How near each part of the upright original is: w × h, 0..1, 1 = nearest (the phone's depth model). */
    static final class Depth {
        final float[] d;
        final int w, h;
        Depth(float[] d, int w, int h) { this.d = d; this.w = w; this.h = h; }
    }

    /** One face for 😊 (0..1 of the upright original; nobody is named): its box, eyes, mouth corners and bottom. */
    static final class Skin {
        float l, t, r, b, lx, ly, rx, ry, mlx, mly, mrx, mry, mbx, mby;
        boolean eyes, mouth;
    }

    static Matrix matrix(double[] g) {
        Matrix m = new Matrix();
        m.setValues(new float[]{(float) g[0], (float) g[1], (float) g[2], (float) g[3], (float) g[4], (float) g[5], 0, 0, 1});
        return m;
    }

    private static Paint smooth() { return new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG); }

    /** The edit on this picture (src stays as it is). full = save size (cards bigger). */
    static Bitmap render(Context c, Bitmap src, StudioDoc d, Mask mask, Bitmap bgPhoto, boolean full) { return render(c, src, d, mask, bgPhoto, full, false); }

    /** dropSrc: src is recycled as soon as it is drawn (saving at full size: less memory). */
    static Bitmap render(Context c, Bitmap src, StudioDoc d, Mask mask, Bitmap bgPhoto, boolean full, boolean dropSrc) {
        return render(c, src, d, new Aids(mask, bgPhoto), full, dropSrc);
    }

    /** The whole edit with its aids (healed pieces must be made from this same src: {@link #patches}). */
    static Bitmap render(Context c, Bitmap src, StudioDoc d, Aids a, boolean full, boolean dropSrc) {
        if (a == null) a = new Aids();
        int W = src.getWidth(), H = src.getHeight();
        double[] g = StudioFx.geometry(W, H, d.rot90, d.flip, d.deg, d.crop);
        int ow = (int) g[6], oh = (int) g[7];
        Bitmap out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        cv.drawColor(Color.BLACK);
        Matrix m = matrix(g);
        cv.drawBitmap(src, m, smooth());
        if (a.patches != null) for (Patch p : a.patches) {
            if (p == null || p.bmp.isRecycled()) continue;
            Matrix pm = new Matrix();
            pm.setTranslate(p.x, p.y);
            pm.postConcat(m);
            cv.drawBitmap(p.bmp, pm, smooth());
        }
        if (dropSrc) src.recycle();
        if (d.touch > 0.5f && a.faces != null && !a.faces.isEmpty()) touchUp(out, d.touch, a.faces, g, W, H);
        if (!d.bg.isEmpty() && a.mask != null) background(c, out, d, a.mask, m, W, H, a.bgPhoto);
        else if (d.portrait > 0.5f && a.mask != null) portrait(out, d, a, m, W, H);
        pixels(out, d.adj);
        for (StudioDoc.Hide h : d.hides) hide(out, g, W, H, h);
        if (full && d.up2) { Bitmap big = upscale(out, UP_MAX); if (big != out) { out.recycle(); out = big; } }
        Bitmap fin = !d.card.isEmpty() ? card(out, d.card, full) : frame(out, d.frame);
        if (fin != out) out.recycle();
        layers(c, fin, d.layers);
        return fin;
    }

    /** Light / colour / look / grain / sharpness, in bands of rows (little memory at full size). */
    static void pixels(Bitmap b, StudioFx.Adj a) {
        if (a.none()) return;
        int w = b.getWidth(), h = b.getHeight();
        final int BAND = 192, PAD = 4;
        int[] buf = new int[w * (BAND + 2 * PAD)];
        boolean tone = a.light != 0 || a.contrast != 0 || a.color != 0 || a.warmth != 0 || a.shadows != 0 || a.highlights != 0 || a.look != 0 || a.night;
        float noise = a.noise + (a.night ? 25 : 0);
        for (int y0 = 0; y0 < h; y0 += BAND) {
            int y1 = Math.min(h, y0 + BAND);
            int r0 = Math.max(0, y0 - PAD), r1 = Math.min(h, y1 + PAD), rows = r1 - r0;
            b.getPixels(buf, 0, w, 0, r0, w, rows);
            int[] band = buf.length == w * rows ? buf : Arrays.copyOf(buf, w * rows);
            if (noise > 0.5f) StudioFx.denoise(band, w, rows, Math.min(100, noise));
            if (tone) StudioFx.tone(band, w, rows, a, false); // (the look's dark corners: over the whole picture below)
            if (a.sharp > 0.5f) StudioFx.sharpen(band, w, rows, a.sharp);
            b.setPixels(band, (y0 - r0) * w, w, 0, y0, w, y1 - y0);
        }
        float vig = a.look > 0 ? StudioFx.LOOKS[Math.min(StudioFx.LOOKS.length - 1, a.look)].vignette * StudioFx.clampf(a.lookAmt, 0, 1) : 0;
        if (vig > 0) vignette(b, vig);
    }

    /** The look's dark corners over the whole picture (the band pass can't see the whole). */
    private static void vignette(Bitmap b, float v) {
        int w = b.getWidth(), h = b.getHeight();
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float r = (float) Math.hypot(w / 2.0, h / 2.0);
        p.setShader(new RadialGradient(w / 2f, h / 2f, r, new int[]{0x00000000, 0x00000000, Color.argb(Math.round(Math.min(1f, v * 1.8f) * 255), 0, 0, 0)},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        new Canvas(b).drawRect(0, 0, w, h, p);
    }

    /** One 🙈 area (0..1 of the original) through the cut / turn, hidden for good. */
    private static void hide(Bitmap out, double[] g, int W, int H, StudioDoc.Hide h) {
        double[][] pts = {StudioFx.map(g, h.l * W, h.t * H), StudioFx.map(g, h.r * W, h.t * H), StudioFx.map(g, h.l * W, h.b * H), StudioFx.map(g, h.r * W, h.b * H)};
        double l = 1e9, t = 1e9, r = -1e9, b = -1e9;
        for (double[] p : pts) { l = Math.min(l, p[0]); r = Math.max(r, p[0]); t = Math.min(t, p[1]); b = Math.max(b, p[1]); }
        int x0 = Math.max(0, (int) Math.floor(l)), y0 = Math.max(0, (int) Math.floor(t));
        int x1 = Math.min(out.getWidth(), (int) Math.ceil(r)), y1 = Math.min(out.getHeight(), (int) Math.ceil(b));
        int bw = x1 - x0, bh = y1 - y0;
        if (bw < 2 || bh < 2) return;
        int[] px = new int[bw * bh];
        out.getPixels(px, 0, bw, x0, y0, bw, bh);
        StudioFx.hide(px, bw, bh, 0, 0, bw, bh, h.style);
        out.setPixels(px, 0, bw, x0, y0, bw, bh);
    }

    // ================================================================ 📱 build 4: healing, touch-up, portrait, bigger

    /** The healed pieces for all strokes, one after another (each sees the earlier ones), made from src. */
    static List<Patch> patches(Bitmap src, List<StudioDoc.Heal> heals, int maxSide) {
        List<Patch> out = new ArrayList<>();
        for (int i = 0; i < heals.size(); i++) {
            Patch p = heal(src, out, heals.get(i), maxSide, 1000L + i * 7919L);
            if (p != null) out.add(p);
        }
        return out;
    }

    /**
     * One 🧽 / 🩹 stroke healed from src (with the earlier pieces in): the area around the stroke is worked on at most
     * maxSide pixels; the result is a piece over the hole only. Null when nothing could be done.
     */
    static Patch heal(Bitmap src, List<Patch> before, StudioDoc.Heal h, int maxSide, long seed) {
        int W = src.getWidth(), H = src.getHeight();
        if (h.pts == null || h.pts.length < 2) return null;
        float rPx = Math.max(1f, h.r * Math.max(W, H));
        float minX = 1e9f, minY = 1e9f, maxX = -1e9f, maxY = -1e9f;
        float[] pts = new float[h.pts.length & ~1];
        for (int i = 0; i < pts.length; i += 2) {
            pts[i] = h.pts[i] * W; pts[i + 1] = h.pts[i + 1] * H;
            minX = Math.min(minX, pts[i]); maxX = Math.max(maxX, pts[i]); minY = Math.min(minY, pts[i + 1]); maxY = Math.max(maxY, pts[i + 1]);
        }
        float size = Math.max(maxX - minX, maxY - minY) + 2 * rPx;
        boolean spot = "spot".equals(h.kind);
        float margin = spot ? Math.max(size * 0.8f, Math.max(rPx * 4, 16)) : Math.max(size * 0.8f, Math.max(rPx * 6, 24));
        int x0 = Math.max(0, (int) Math.floor(minX - rPx - margin)), y0 = Math.max(0, (int) Math.floor(minY - rPx - margin));
        int x1 = Math.min(W, (int) Math.ceil(maxX + rPx + margin)), y1 = Math.min(H, (int) Math.ceil(maxY + rPx + margin));
        int rw = x1 - x0, rh = y1 - y0;
        if (rw < 6 || rh < 6) return null;
        Bitmap reg = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(reg);
        c.drawBitmap(src, new Rect(x0, y0, x1, y1), new Rect(0, 0, rw, rh), null);
        if (before != null) for (Patch p : before) c.drawBitmap(p.bmp, p.x - x0, p.y - y0, smooth());
        float k = Math.min(1f, maxSide / (float) Math.max(rw, rh));
        int ww = Math.max(8, Math.round(rw * k)), wh = Math.max(8, Math.round(rh * k));
        Bitmap wb = k < 1 ? Bitmap.createScaledBitmap(reg, ww, wh, true) : reg;
        int[] px = new int[ww * wh];
        wb.getPixels(px, 0, ww, 0, 0, ww, wh);
        if (wb != reg) wb.recycle();
        reg.recycle();
        float sx = ww / (float) rw, sy = wh / (float) rh;
        float[] wp = new float[pts.length];
        for (int i = 0; i < pts.length; i += 2) { wp[i] = (pts[i] - x0) * sx; wp[i + 1] = (pts[i + 1] - y0) * sy; }
        float wr = rPx * Math.min(sx, sy);
        boolean[] hole = StudioHeal.strokeHole(ww, wh, wp, wr);
        hole = StudioHeal.dilate(hole, ww, wh, Math.max(1, Math.round(wr * 0.15f)));
        if (StudioHeal.count(hole) == 0) return null;
        if (!StudioHeal.fill(px, ww, wh, hole, seed)) return null;
        // see-through outside the hole, a soft 2-pixel edge
        boolean[] grown = StudioHeal.dilate(hole, ww, wh, 2);
        boolean[] one = StudioHeal.dilate(hole, ww, wh, 1);
        float[] soft = new float[ww * wh];
        for (int i = 0; i < soft.length; i++) soft[i] = one[i] ? 1 : 0;
        soft = StudioAi.boxBlur(soft, ww, wh, 1);
        int[] bb = StudioHeal.bbox(grown, ww, wh);
        if (bb == null) return null;
        int bw = bb[2] - bb[0], bh = bb[3] - bb[1];
        int[] piece = new int[bw * bh];
        for (int y = 0; y < bh; y++) for (int x = 0; x < bw; x++) {
            int i = (y + bb[1]) * ww + x + bb[0];
            float al = hole[i] ? 1f : soft[i];
            piece[y * bw + x] = (Math.round(StudioAi.clampf(al, 0, 1) * 255) << 24) | (px[i] & 0xFFFFFF);
        }
        Bitmap pb = Bitmap.createBitmap(piece, bw, bh, Bitmap.Config.ARGB_8888);
        int px0 = x0 + (int) Math.floor(bb[0] / sx), py0 = y0 + (int) Math.floor(bb[1] / sy);
        int pw = Math.max(1, Math.min(W - px0, Math.round(bw / sx))), ph = Math.max(1, Math.min(H - py0, Math.round(bh / sy)));
        if (k < 1) { Bitmap big = Bitmap.createScaledBitmap(pb, pw, ph, true); pb.recycle(); pb = big; }
        return new Patch(px0, py0, pb);
    }

    /** 😊 Each face's skin a little smoother and lighter (eyes, brows and mouth left as they are), through the cut / turn. */
    static void touchUp(Bitmap out, float touch, List<Skin> faces, double[] g, int W, int H) {
        float amount = StudioAi.clampf(touch, 0, 100) / 100f * 0.65f;
        int ow = out.getWidth(), oh = out.getHeight();
        Matrix m = matrix(g);
        for (Skin f : faces) {
            float fl = f.l * W, ft = f.t * H, fr = f.r * W, fb = f.b * H, fw = fr - fl, fh = fb - ft;
            if (fw < 8 || fh < 8) continue;
            float[] cs = {fl - fw * 0.12f, ft - fh * 0.15f, fr + fw * 0.12f, ft - fh * 0.15f, fl - fw * 0.12f, fb + fh * 0.08f, fr + fw * 0.12f, fb + fh * 0.08f};
            m.mapPoints(cs);
            float l = 1e9f, t = 1e9f, r = -1e9f, b = -1e9f;
            for (int i = 0; i < 8; i += 2) { l = Math.min(l, cs[i]); r = Math.max(r, cs[i]); t = Math.min(t, cs[i + 1]); b = Math.max(b, cs[i + 1]); }
            int x0 = Math.max(0, (int) Math.floor(l)), y0 = Math.max(0, (int) Math.floor(t)), x1 = Math.min(ow, (int) Math.ceil(r)), y1 = Math.min(oh, (int) Math.ceil(b));
            int bw = x1 - x0, bh = y1 - y0;
            if (bw < 24 || bh < 24) continue;
            // the skin: an oval over the face, without the eyes, brows and mouth (drawn in the original's pixels, through the turn)
            Bitmap mb = Bitmap.createBitmap(bw, bh, Bitmap.Config.ALPHA_8);
            Canvas c = new Canvas(mb);
            Matrix mm = new Matrix(m);
            mm.postTranslate(-x0, -y0);
            c.concat(mm);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(Color.BLACK);
            float cx = (fl + fr) / 2;
            c.drawOval(new RectF(cx - fw * 0.47f, ft - fh * 0.06f, cx + fw * 0.47f, fb - fh * 0.02f), p);
            p.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR));
            if (f.eyes) {
                float lx = f.lx * W, ly = f.ly * H, rx = f.rx * W, ry = f.ry * H;
                float ed = (float) Math.max(fw * 0.2, Math.hypot(rx - lx, ry - ly));
                for (float[] e : new float[][]{{lx, ly}, {rx, ry}}) {
                    c.drawOval(new RectF(e[0] - ed * 0.31f, e[1] - ed * 0.18f, e[0] + ed * 0.31f, e[1] + ed * 0.17f), p);
                    c.drawOval(new RectF(e[0] - ed * 0.36f, e[1] - ed * 0.47f, e[0] + ed * 0.36f, e[1] - ed * 0.22f), p);
                }
            } else {
                c.drawRect(new RectF(fl + fw * 0.12f, ft + fh * 0.18f, fr - fw * 0.12f, ft + fh * 0.45f), p);
            }
            if (f.mouth) {
                float a = Math.min(f.mlx, f.mrx) * W, z = Math.max(f.mlx, f.mrx) * W, my = (f.mly + f.mry) / 2 * H, bot = f.mby * H;
                float mw = Math.max(z - a, fw * 0.25f);
                c.drawOval(new RectF(a - mw * 0.14f, my - mw * 0.33f, z + mw * 0.14f, Math.max(bot, my) + mw * 0.12f), p);
            } else {
                c.drawRect(new RectF(fl + fw * 0.28f, ft + fh * 0.68f, fr - fw * 0.28f, ft + fh * 0.88f), p);
            }
            int rb = mb.getRowBytes();
            byte[] al = new byte[rb * bh];
            mb.copyPixelsToBuffer(ByteBuffer.wrap(al));
            mb.recycle();
            float[] mask = new float[bw * bh];
            for (int y = 0; y < bh; y++) for (int x = 0; x < bw; x++) mask[y * bw + x] = (al[y * rb + x] & 255) / 255f;
            float faceOut = (float) Math.hypot(cs[2] - cs[0], cs[3] - cs[1]) / 1.24f;
            mask = StudioAi.blur3(mask, bw, bh, Math.max(2, Math.round(faceOut / 36f)));
            int[] px = new int[bw * bh];
            out.getPixels(px, 0, bw, x0, y0, bw, bh);
            StudioAi.smoothSkin(px, bw, bh, mask, amount, StudioAi.skinRadius(faceOut));
            out.setPixels(px, 0, bw, x0, y0, bw, bh);
        }
    }

    /**
     * 🌫️ Portrait blur after the shot: the kept person / thing sharp, the rest blurred from the rest only (no halo); with
     * the depth model, things nearer the kept one get less blur and farther ones more (two blur sizes mixed).
     */
    static void portrait(Bitmap out, StudioDoc d, Aids a, Matrix m, int W, int H) {
        int ow = out.getWidth(), oh = out.getHeight();
        int[] rbo = new int[1];
        byte[] al = through(a.mask.m, a.mask.w, a.mask.h, m, W, H, ow, oh, rbo);
        int rb = rbo[0];
        boolean useDepth = d.pDepth && a.depth != null;
        byte[] dep = null;
        int drb = 0;
        if (useDepth) { dep = through(a.depth.d, a.depth.w, a.depth.h, m, W, H, ow, oh, rbo); drb = rbo[0]; }
        float R = StudioAi.blurRadius(d.portrait, ow, oh);
        int s = Math.max(1, (int) Math.floor(R / 6f));
        int sw = (ow + s - 1) / s, sh = (oh + s - 1) / s, n = sw * sh;
        int[] small = new int[n];
        float[] keep = new float[n], dsm = useDepth ? new float[n] : null;
        int[] rows = new int[ow * s];
        for (int sy = 0; sy < sh; sy++) {
            int y0 = sy * s, nr = Math.min(s, oh - y0);
            out.getPixels(rows, 0, ow, 0, y0, ow, nr);
            for (int sx = 0; sx < sw; sx++) {
                int x0 = sx * s, nc = Math.min(s, ow - x0);
                long r = 0, g = 0, b = 0, kk = 0, dd = 0;
                for (int y = 0; y < nr; y++) for (int x = 0; x < nc; x++) {
                    int c = rows[y * ow + x0 + x];
                    r += (c >> 16) & 255; g += (c >> 8) & 255; b += c & 255;
                    kk += al[(y0 + y) * rb + x0 + x] & 255;
                    if (useDepth) dd += dep[(y0 + y) * drb + x0 + x] & 255;
                }
                int cnt = nr * nc, i = sy * sw + sx;
                small[i] = 0xFF000000 | ((int) (r / cnt) << 16) | ((int) (g / cnt) << 8) | (int) (b / cnt);
                keep[i] = kk / (255f * cnt);
                if (useDepth) dsm[i] = dd / (255f * cnt);
            }
        }
        float[] wgt = new float[n];
        for (int i = 0; i < n; i++) { float v = 1 - keep[i]; wgt[i] = v * v; }
        int rs = Math.max(1, Math.round(R / s));
        int[] far = StudioAi.blurBackground(small, wgt, sw, sh, rs);
        int[] near = useDepth ? StudioAi.blurBackground(small, wgt, sw, sh, Math.max(1, Math.round(rs * 0.4f))) : null;
        float subj = useDepth ? StudioAi.subjectDepth(dsm, keep) : -1;
        final int BAND = 128;
        int[] buf = new int[ow * BAND];
        for (int y0 = 0; y0 < oh; y0 += BAND) {
            int nr = Math.min(BAND, oh - y0);
            out.getPixels(buf, 0, ow, 0, y0, ow, nr);
            for (int y = 0; y < nr; y++) {
                int yy = y0 + y;
                float fy = (yy + 0.5f) / s - 0.5f;
                for (int x = 0; x < ow; x++) {
                    float k = 1 - (al[yy * rb + x] & 255) / 255f;
                    if (useDepth) k *= StudioAi.depthAmount((dep[yy * drb + x] & 255) / 255f, subj);
                    if (k <= 0.004f) continue;
                    int i = y * ow + x;
                    float fx = (x + 0.5f) / s - 0.5f;
                    int b2 = StudioAi.sample(far, sw, sh, fx, fy);
                    if (near == null) buf[i] = StudioAi.mix(buf[i], b2, k);
                    else {
                        int b1 = StudioAi.sample(near, sw, sh, fx, fy);
                        buf[i] = k < 0.5f ? StudioAi.mix(buf[i], b1, k * 2) : StudioAi.mix(b1, b2, (k - 0.5f) * 2);
                    }
                }
            }
            out.setPixels(buf, 0, ow, 0, y0, ow, nr);
        }
    }

    /** 🔍 The picture made bigger (up to 2×, ≤ max pixels; Catmull-Rom, then a gentle sharpening). Same bitmap when not worth it. */
    static Bitmap upscale(Bitmap in, long max) {
        int w = in.getWidth(), h = in.getHeight();
        double f = StudioAi.upFactor(w, h, max);
        if (f <= 1) return in;
        int nw = (int) Math.round(w * f), nh = (int) Math.round(h * f);
        int[] px = new int[w * h];
        in.getPixels(px, 0, w, 0, 0, w, h);
        Bitmap out = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888);
        StudioAi.Resizer rz = new StudioAi.Resizer(px, w, h, nw, nh);
        final int BAND = 128;
        int[] buf = new int[nw * BAND];
        for (int y0 = 0; y0 < nh; y0 += BAND) {
            int y1 = Math.min(nh, y0 + BAND);
            rz.rows(y0, y1, buf);
            out.setPixels(buf, 0, nw, 0, y0, nw, y1 - y0);
        }
        StudioFx.Adj a = new StudioFx.Adj();
        a.sharp = 28;
        pixels(out, a);
        return out;
    }

    /** The JPEG with a short note inside (a COM segment right after the start). */
    static byte[] mark(byte[] jpg, String text) {
        if (jpg == null || jpg.length < 4 || (jpg[0] & 255) != 0xFF || (jpg[1] & 255) != 0xD8) return jpg;
        byte[] t = text.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        int len = t.length + 2;
        byte[] o = new byte[jpg.length + 2 + len];
        o[0] = (byte) 0xFF; o[1] = (byte) 0xD8; o[2] = (byte) 0xFF; o[3] = (byte) 0xFE; o[4] = (byte) (len >> 8); o[5] = (byte) len;
        System.arraycopy(t, 0, o, 6, t.length);
        System.arraycopy(jpg, 2, o, 6 + t.length, jpg.length - 2);
        return o;
    }

    /** A studio copy that had 😊 touch-up or was made by 🖼️ picture AI (its note is in the first bytes). */
    static boolean touched(Context c, Uri u) {
        try (InputStream in = c.getContentResolver().openInputStream(u)) {
            if (in == null) return false;
            byte[] b = new byte[4096];
            int n = 0, k;
            while (n < b.length && (k = in.read(b, n, b.length - n)) > 0) n += k;
            String head = new String(b, 0, n, java.nio.charset.StandardCharsets.ISO_8859_1);
            return head.contains(TOUCH_MARK) || head.contains(PhotoAi.AI_MARK);
        } catch (Exception e) { return false; }
    }

    // ================================================================ ✂️ a new background

    /** A 0..1 map (mw × mh over the upright original) through the cut / turn: one byte per output pixel, rows of rowBytes[0]. */
    static byte[] through(float[] map, int mw, int mh, Matrix m, int W, int H, int ow, int oh, int[] rowBytes) {
        Bitmap a = Bitmap.createBitmap(ow, oh, Bitmap.Config.ALPHA_8);
        Bitmap mb = maskBitmap(new Mask(map, mw, mh));
        Matrix mm = new Matrix();
        mm.setScale(W / (float) mw, H / (float) mh);
        mm.postConcat(m);
        new Canvas(a).drawBitmap(mb, mm, smooth());
        mb.recycle();
        int rb = a.getRowBytes();
        byte[] al = new byte[rb * oh];
        a.copyPixelsToBuffer(ByteBuffer.wrap(al));
        a.recycle();
        rowBytes[0] = rb;
        return al;
    }

    static void background(Context c, Bitmap out, StudioDoc d, Mask mask, Matrix m, int W, int H, Bitmap bgPhoto) {
        int ow = out.getWidth(), oh = out.getHeight();
        int[] rbo = new int[1];
        byte[] al = through(mask.m, mask.w, mask.h, m, W, H, ow, oh, rbo);
        int rb = rbo[0];
        Bitmap bg = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888);
        paintBackground(new Canvas(bg), d.bg, ow, oh, out, bgPhoto);
        final int BAND = 256;
        int[] o = new int[ow * BAND], k = new int[ow * BAND];
        for (int y0 = 0; y0 < oh; y0 += BAND) {
            int rows = Math.min(BAND, oh - y0);
            out.getPixels(o, 0, ow, 0, y0, ow, rows);
            bg.getPixels(k, 0, ow, 0, y0, ow, rows);
            for (int y = 0; y < rows; y++) for (int x = 0; x < ow; x++) {
                int i = y * ow + x, al8 = al[(y0 + y) * rb + x] & 255;
                if (al8 == 255) continue;
                int p = o[i], q = k[i];
                int r = (((p >> 16) & 255) * al8 + ((q >> 16) & 255) * (255 - al8)) / 255;
                int gg = (((p >> 8) & 255) * al8 + ((q >> 8) & 255) * (255 - al8)) / 255;
                int bb = ((p & 255) * al8 + (q & 255) * (255 - al8)) / 255;
                o[i] = 0xFF000000 | (r << 16) | (gg << 8) | bb;
            }
            out.setPixels(o, 0, ow, 0, y0, ow, rows);
        }
        bg.recycle();
    }

    static Bitmap maskBitmap(Mask mask) {
        int[] px = new int[mask.w * mask.h];
        for (int i = 0; i < px.length; i++) px[i] = Math.round(StudioFx.clampf(mask.m[i], 0, 1) * 255) << 24 | 0xFFFFFF;
        return Bitmap.createBitmap(px, mask.w, mask.h, Bitmap.Config.ARGB_8888);
    }

    /** Backgrounds drawn by the phone (our own art): {id, name}. */
    static final String[][] ARTS = {
            {"studio_blue", "స్టూడియో నీలం"}, {"studio_grey", "స్టూడియో బూడిద"}, {"warm_wall", "వెచ్చని గోడ"}, {"sky", "నీలాకాశం"},
            {"sunset", "సూర్యాస్తమయం"}, {"garden", "పచ్చని తోట"}, {"bokeh", "రాత్రి లైట్లు"}, {"festive", "పండుగ మెరుపులు"}};

    /** Plain colours: {name, colour}. */
    static final Object[][] COLOURS = {{"తెలుపు", 0xFFFFFFFF}, {"లేత నీలం", 0xFFD6E9F8}, {"బూడిద", 0xFFB9C0C8}, {"క్రీమ్", 0xFFF4EBDD},
            {"పచ్చ", 0xFF9ED8B0}, {"గులాబీ", 0xFFF6C9D6}, {"నలుపు", 0xFF111317}, {"ముదురు నీలం", 0xFF0F2A4A}};

    static void paintBackground(Canvas c, String bg, int w, int h, Bitmap photoOut, Bitmap bgPhoto) {
        if (bg.equals("white")) { c.drawColor(Color.WHITE); return; }
        if (bg.startsWith("color:")) { try { c.drawColor(Color.parseColor(bg.substring(6))); } catch (Exception e) { c.drawColor(Color.WHITE); } return; }
        if (bg.equals("blur")) {
            int sw = Math.max(8, w / 12), sh = Math.max(8, h / 12);
            Bitmap s = Bitmap.createScaledBitmap(photoOut, sw, sh, true);
            int[] px = new int[sw * sh];
            s.getPixels(px, 0, sw, 0, 0, sw, sh);
            StudioFx.blurAll(px, sw, sh, 2);
            Bitmap s2 = Bitmap.createBitmap(px, sw, sh, Bitmap.Config.ARGB_8888);
            c.drawBitmap(s2, null, new Rect(0, 0, w, h), smooth());
            s.recycle(); s2.recycle();
            return;
        }
        if (bg.equals("photo") && bgPhoto != null) { cover(c, bgPhoto, new RectF(0, 0, w, h), 0, 0); return; }
        if (bg.startsWith("art:")) { art(c, bg.substring(4), w, h); return; }
        c.drawColor(Color.WHITE);
    }

    /** A picture filling a box (cover, panned −1..1). */
    static void cover(Canvas c, Bitmap b, RectF box, float panX, float panY) {
        double[] part = StudioFx.coverPart(b.getWidth(), b.getHeight(), box.width(), box.height(), panX, panY);
        c.drawBitmap(b, new Rect((int) part[0], (int) part[1], (int) Math.ceil(part[2]), (int) Math.ceil(part[3])), box, smooth());
    }

    static void art(Canvas c, String id, int w, int h) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float r = (float) Math.hypot(w, h) * 0.6f;
        Random rnd = new Random(id.hashCode());
        switch (id) {
            case "studio_grey": radial(c, w, h, 0xFFD9DEE4, 0xFF737B86); break;
            case "warm_wall": radial(c, w, h, 0xFFF6DFBD, 0xFFB57C47); break;
            case "sky": {
                p.setShader(new LinearGradient(0, 0, 0, h, 0xFF3F86D6, 0xFFCDE9FF, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, w, h, p);
                p.setShader(null);
                p.setColor(0xCCFFFFFF);
                p.setMaskFilter(new BlurMaskFilter(Math.max(2, w / 60f), BlurMaskFilter.Blur.NORMAL));
                for (int i = 0; i < 6; i++) { float cx = rnd.nextFloat() * w, cy = h * (0.1f + rnd.nextFloat() * 0.45f), s = w * (0.08f + rnd.nextFloat() * 0.1f); c.drawOval(cx - s * 1.8f, cy - s * 0.6f, cx + s * 1.8f, cy + s * 0.6f, p); c.drawOval(cx - s, cy - s, cx + s * 0.6f, cy + s * 0.3f, p); }
                break;
            }
            case "sunset": {
                p.setShader(new LinearGradient(0, 0, 0, h, new int[]{0xFF26345F, 0xFF8E4A74, 0xFFE8795A, 0xFFF6C177}, new float[]{0, 0.45f, 0.75f, 1}, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, w, h, p);
                p.setShader(null);
                p.setColor(0xFFFFE2A8);
                c.drawCircle(w * 0.68f, h * 0.7f, w * 0.09f, p);
                hills(c, w, h, 0.74f, 0xFF4A2F4F, rnd);
                hills(c, w, h, 0.84f, 0xFF2D1E34, rnd);
                break;
            }
            case "garden": {
                p.setShader(new LinearGradient(0, 0, 0, h, 0xFF2F6B3E, 0xFF9CCB7A, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, w, h, p);
                p.setShader(null);
                p.setMaskFilter(new BlurMaskFilter(Math.max(2, w / 40f), BlurMaskFilter.Blur.NORMAL));
                for (int i = 0; i < 28; i++) { p.setColor(rnd.nextBoolean() ? 0x553E8E4C : 0x55C9E58F); float s = w * (0.04f + rnd.nextFloat() * 0.09f); c.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * h, s, p); }
                break;
            }
            case "bokeh": {
                c.drawColor(0xFF0A0F1E);
                p.setMaskFilter(new BlurMaskFilter(Math.max(2, w / 90f), BlurMaskFilter.Blur.NORMAL));
                int[] cs = {0x66FFC46B, 0x55FF8A5B, 0x4486C5FF, 0x55FFE7A8, 0x3376E4FF};
                for (int i = 0; i < 40; i++) { p.setColor(cs[rnd.nextInt(cs.length)]); float s = w * (0.02f + rnd.nextFloat() * 0.06f); c.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * h, s, p); }
                break;
            }
            case "festive": {
                p.setShader(new LinearGradient(0, 0, w, h, 0xFF3A1452, 0xFFA0306E, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, w, h, p);
                p.setShader(null);
                for (int i = 0; i < 90; i++) { p.setColor(rnd.nextBoolean() ? 0xCCFFD27A : 0x99FFFFFF); c.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * h, w * (0.002f + rnd.nextFloat() * 0.006f), p); }
                break;
            }
            default: radial(c, w, h, 0xFF6688B0, 0xFF1C2B40);
        }
    }

    private static void radial(Canvas c, int w, int h, int mid, int edge) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        p.setShader(new RadialGradient(w * 0.5f, h * 0.42f, (float) Math.hypot(w, h) * 0.62f, mid, edge, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
    }

    private static void hills(Canvas c, int w, int h, float y, int color, Random rnd) {
        Path p = new Path();
        p.moveTo(0, h);
        p.lineTo(0, h * y);
        int n = 6;
        for (int i = 1; i <= n; i++) {
            float x = w * i / (float) n, yy = h * (y + (rnd.nextFloat() - 0.5f) * 0.08f);
            p.quadTo(x - w / (2f * n), h * (y - 0.06f + rnd.nextFloat() * 0.04f), x, yy);
        }
        p.lineTo(w, h);
        p.close();
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setColor(color);
        c.drawPath(p, q);
    }

    // ================================================================ frames

    static final String[][] FRAMES = {{"", "ఫ్రేమ్ లేదు"}, {"white", "తెల్ల అంచు"}, {"black", "నల్ల అంచు"}, {"polaroid", "పోలరాయిడ్"},
            {"round", "గుండ్రని మూలలు"}, {"double", "రెండు గీతలు"}, {"film", "ఫిల్మ్"}, {"dots", "రంగు చుక్కలు"},
            {"floral", "పూల మూలలు"}, {"shadow", "నీడతో"}, {"neon", "నియాన్ గీత"}};

    static Bitmap frame(Bitmap in, String id) {
        if (id == null || id.isEmpty()) return in;
        int w = in.getWidth(), h = in.getHeight(), m = Math.min(w, h);
        int s = Math.round(m * 0.045f), top = s, bottom = s, side = s, bgc = Color.WHITE;
        switch (id) {
            case "black": bgc = 0xFF0B0D10; break;
            case "polaroid": bgc = 0xFFFAF9F4; side = Math.round(m * 0.05f); top = side; bottom = Math.round(m * 0.2f); break;
            case "round": s = Math.round(m * 0.03f); top = bottom = side = s; break;
            case "double": s = Math.round(m * 0.06f); top = bottom = side = s; bgc = 0xFFFBF8F1; break;
            case "film": side = Math.round(m * 0.02f); top = bottom = Math.round(m * 0.11f); bgc = 0xFF101010; break;
            case "dots": s = Math.round(m * 0.07f); top = bottom = side = s; break;
            case "floral": s = Math.round(m * 0.08f); top = bottom = side = s; bgc = 0xFFFDF6EC; break;
            case "shadow": s = Math.round(m * 0.07f); top = bottom = side = s; bgc = 0xFFEEF1F4; break;
            case "neon": s = Math.round(m * 0.05f); top = bottom = side = s; bgc = 0xFF060B12; break;
            default: break;
        }
        Bitmap out = Bitmap.createBitmap(w + 2 * side, h + top + bottom, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawColor(bgc);
        RectF box = new RectF(side, top, side + w, top + h);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        if (id.equals("shadow")) {
            p.setColor(0x55000000);
            p.setMaskFilter(new BlurMaskFilter(Math.max(2, m * 0.02f), BlurMaskFilter.Blur.NORMAL));
            c.drawRect(box.left + m * 0.012f, box.top + m * 0.018f, box.right + m * 0.012f, box.bottom + m * 0.018f, p);
            p.setMaskFilter(null);
        }
        if (id.equals("round")) {
            Path clip = new Path();
            clip.addRoundRect(box, m * 0.06f, m * 0.06f, Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            c.drawBitmap(in, side, top, smooth());
            c.restore();
        } else c.drawBitmap(in, side, top, smooth());
        p.setStyle(Paint.Style.STROKE);
        switch (id) {
            case "double":
                p.setColor(0xFF8A7650);
                p.setStrokeWidth(Math.max(1, m * 0.004f));
                float g = s * 0.45f;
                c.drawRect(box.left - g, box.top - g, box.right + g, box.bottom + g, p);
                break;
            case "film": {
                p.setStyle(Paint.Style.FILL);
                p.setColor(0xFFE9E4D8);
                float hw = m * 0.035f, hh = top * 0.38f, step = hw * 1.9f;
                for (float x = side + step * 0.3f; x < out.getWidth() - hw; x += step) {
                    c.drawRoundRect(x, top * 0.31f, x + hw, top * 0.31f + hh, hh * 0.25f, hh * 0.25f, p);
                    c.drawRoundRect(x, out.getHeight() - top * 0.31f - hh, x + hw, out.getHeight() - top * 0.31f, hh * 0.25f, hh * 0.25f, p);
                }
                break;
            }
            case "dots": {
                p.setStyle(Paint.Style.FILL);
                int[] cs = {0xFFF59E0B, 0xFF22D3EE, 0xFFEC4899, 0xFF10B981, 0xFF8B5CF6};
                float rad = s * 0.18f, step = s * 0.6f;
                int k = 0;
                for (float x = s / 2f; x < out.getWidth(); x += step) { p.setColor(cs[k++ % cs.length]); c.drawCircle(x, s / 2f, rad, p); c.drawCircle(x, out.getHeight() - s / 2f, rad, p); }
                for (float y = s / 2f + step; y < out.getHeight() - step; y += step) { p.setColor(cs[k++ % cs.length]); c.drawCircle(s / 2f, y, rad, p); c.drawCircle(out.getWidth() - s / 2f, y, rad, p); }
                break;
            }
            case "floral": {
                p.setStyle(Paint.Style.FILL);
                float[][] corners = {{side, top}, {side + w, top}, {side, top + h}, {side + w, top + h}};
                for (float[] k : corners) flower(c, k[0], k[1], s * 0.9f);
                break;
            }
            case "neon": {
                p.setColor(0xFF74E4FF);
                p.setStrokeWidth(Math.max(2, m * 0.006f));
                p.setMaskFilter(new BlurMaskFilter(Math.max(2, m * 0.01f), BlurMaskFilter.Blur.SOLID));
                c.drawRoundRect(box, m * 0.01f, m * 0.01f, p);
                break;
            }
            default: break;
        }
        return out;
    }

    private static void flower(Canvas c, float x, float y, float s) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF7CB342);
        for (int i = 0; i < 4; i++) { double a = Math.toRadians(45 + i * 90); c.drawOval((float) (x + Math.cos(a) * s * 0.55f - s * 0.22f), (float) (y + Math.sin(a) * s * 0.55f - s * 0.12f), (float) (x + Math.cos(a) * s * 0.55f + s * 0.22f), (float) (y + Math.sin(a) * s * 0.55f + s * 0.12f), p); }
        int[] petals = {0xFFF48FB1, 0xFFF8BBD0};
        for (int i = 0; i < 6; i++) { double a = Math.toRadians(i * 60); p.setColor(petals[i % 2]); c.drawCircle((float) (x + Math.cos(a) * s * 0.28f), (float) (y + Math.sin(a) * s * 0.28f), s * 0.22f, p); }
        p.setColor(0xFFFFD54F);
        c.drawCircle(x, y, s * 0.16f, p);
    }

    // ================================================================ 🎉 greeting cards (our own art; the words are layers he can change)

    static final String[][] CARDS = {{"birthday", "🎂 పుట్టినరోజు"}, {"anniversary", "💞 పెళ్లిరోజు"}, {"festival", "🪔 పండుగ"},
            {"newyear", "🎆 కొత్త సంవత్సరం"}, {"congrats", "🏆 అభినందనలు"}, {"invite", "💌 ఆహ్వానం"}, {"thanks", "🙏 ధన్యవాదాలు"}};

    /** The card's starting words (he can change, move or remove them). */
    static List<StudioDoc.Layer> cardLayers(String id) {
        String[] t;
        int col, edge;
        switch (id) {
            case "anniversary": t = new String[]{"పెళ్లిరోజు శుభాకాంక్షలు", "ఎప్పటికీ ఇలాగే సంతోషంగా ఉండాలి"}; col = 0xFFFFFFFF; edge = 0xFF7A1E3A; break;
            case "festival": t = new String[]{"పండుగ శుభాకాంక్షలు", "మీ ఇంట్లో ఆనందం, సిరి సంపదలు నిండాలి"}; col = 0xFFFFE6A8; edge = 0xFF4A1206; break;
            case "newyear": t = new String[]{"నూతన సంవత్సర శుభాకాంక్షలు", "కొత్త ఏడాది అంతా మంచే జరగాలి"}; col = 0xFFFFFFFF; edge = 0xFF0B1638; break;
            case "congrats": t = new String[]{"అభినందనలు!", "మీ విజయం ఇంకా ఎన్నో విజయాలకు మొదలు"}; col = 0xFF1B2A4A; edge = 0xFFFFFFFF; break;
            case "invite": t = new String[]{"మీకు సాదర ఆహ్వానం", "తేదీ: ______   సమయం: ______\nస్థలం: ______"}; col = 0xFF5A3A12; edge = 0xFFFFF8EA; break;
            case "thanks": t = new String[]{"ధన్యవాదాలు", "మీ ప్రేమకి, సహాయానికి"}; col = 0xFF20472F; edge = 0xFFFFFFFF; break;
            default: t = new String[]{"పుట్టినరోజు శుభాకాంక్షలు!", "ఎన్నో ఆనందాలు, ఆరోగ్యం కలగాలి"}; col = 0xFF7A2E5C; edge = 0xFFFFFFFF; break;
        }
        List<StudioDoc.Layer> out = new ArrayList<>();
        StudioDoc.Layer a = new StudioDoc.Layer();
        a.text = t[0]; a.y = 0.775f; a.size = 0.072f; a.color = col; a.edge = edge; a.font = 1; a.fromCard = true;
        StudioDoc.Layer b = new StudioDoc.Layer();
        b.text = t[1]; b.y = 0.89f; b.size = 0.04f; b.color = col; b.edge = edge; b.shadow = false; b.fromCard = true;
        out.add(a);
        out.add(b);
        return out;
    }

    static Bitmap card(Bitmap photo, String id, boolean full) {
        int W = full ? 1620 : 1080, H = W * 5 / 4;
        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        Random rnd = new Random(id.hashCode());
        RectF slot = new RectF(W * 0.14f, H * 0.07f, W * 0.86f, H * 0.66f);
        String shape = "round";
        switch (id) {
            case "anniversary":
                p.setShader(new LinearGradient(0, 0, 0, H, 0xFFF7C6D3, 0xFFC2416B, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, W, H, p);
                p.setShader(null);
                for (int i = 0; i < 26; i++) { p.setColor(rnd.nextBoolean() ? 0x55FFFFFF : 0x44FF5C8A); heart(c, rnd.nextFloat() * W, rnd.nextFloat() * H, W * (0.02f + rnd.nextFloat() * 0.04f), p); }
                break;
            case "festival": {
                p.setShader(new RadialGradient(W / 2f, H * 0.35f, W * 0.9f, 0xFFB8461B, 0xFF3D0C0A, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, W, H, p);
                p.setShader(null);
                // a rangoli-like ring of petals and a string of marigold-like circles
                float cx = W / 2f, cy = H * 0.365f, R = W * 0.42f;
                for (int i = 0; i < 36; i++) { double a = Math.toRadians(i * 10); p.setColor(i % 2 == 0 ? 0x66FFC94D : 0x55FF8A3D); c.drawCircle((float) (cx + Math.cos(a) * R), (float) (cy + Math.sin(a) * R), W * 0.022f, p); }
                for (int i = 0; i < 24; i++) { p.setColor(i % 2 == 0 ? 0xFFFFA726 : 0xFFFFCA28); c.drawCircle(W * (i + 0.5f) / 24f, H * 0.012f + (float) Math.sin(i / 23.0 * Math.PI) * H * 0.03f, W * 0.022f, p); }
                lamp(c, W * 0.1f, H * 0.95f, W * 0.07f);
                lamp(c, W * 0.9f, H * 0.95f, W * 0.07f);
                break;
            }
            case "newyear":
                c.drawColor(0xFF0A1230);
                for (int k = 0; k < 5; k++) burst(c, W * (0.1f + rnd.nextFloat() * 0.8f), H * (0.05f + rnd.nextFloat() * 0.55f), W * (0.08f + rnd.nextFloat() * 0.08f), rnd);
                p.setColor(0x99FFFFFF);
                for (int i = 0; i < 80; i++) c.drawCircle(rnd.nextFloat() * W, rnd.nextFloat() * H, W * 0.002f, p);
                break;
            case "congrats":
                p.setShader(new LinearGradient(0, 0, W, H, 0xFFFFF3C4, 0xFFFFC86B, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, W, H, p);
                p.setShader(null);
                for (int i = 0; i < 30; i++) { p.setColor(new int[]{0xAA3B82F6, 0xAAEC4899, 0xAA10B981, 0xAAF59E0B}[i % 4]); star(c, rnd.nextFloat() * W, rnd.nextFloat() * H, W * (0.012f + rnd.nextFloat() * 0.02f), p); }
                shape = "circle";
                slot = new RectF(W * 0.2f, H * 0.08f, W * 0.8f, H * 0.08f + W * 0.6f);
                break;
            case "invite":
                c.drawColor(0xFFFFF8EA);
                p.setStyle(Paint.Style.STROKE);
                p.setColor(0xFF9C7A3C);
                p.setStrokeWidth(W * 0.006f);
                c.drawRect(W * 0.04f, W * 0.04f, W * 0.96f, H - W * 0.04f, p);
                p.setStrokeWidth(W * 0.002f);
                c.drawRect(W * 0.06f, W * 0.06f, W * 0.94f, H - W * 0.06f, p);
                p.setStyle(Paint.Style.FILL);
                for (float[] k : new float[][]{{W * 0.06f, W * 0.06f}, {W * 0.94f, W * 0.06f}, {W * 0.06f, H - W * 0.06f}, {W * 0.94f, H - W * 0.06f}}) flower(c, k[0], k[1], W * 0.07f);
                shape = "arch";
                break;
            case "thanks":
                p.setShader(new LinearGradient(0, 0, 0, H, 0xFFEAF6EC, 0xFFB9DDBF, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, W, H, p);
                p.setShader(null);
                for (int i = 0; i < 22; i++) { p.setColor(rnd.nextBoolean() ? 0x5536813F : 0x557CB342); leaf(c, rnd.nextFloat() * W, rnd.nextFloat() * H, W * (0.03f + rnd.nextFloat() * 0.04f), rnd.nextFloat() * 360, p); }
                break;
            default: // birthday
                p.setShader(new LinearGradient(0, 0, 0, H, 0xFFFFF0F6, 0xFFE9D7FF, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, W, H, p);
                p.setShader(null);
                int[] bc = {0xFFFF6B8B, 0xFF60A5FA, 0xFFFBBF24, 0xFF34D399, 0xFFA78BFA};
                for (int i = 0; i < 7; i++) balloon(c, W * (i < 4 ? 0.04f + i * 0.05f : 0.78f + (i - 4) * 0.07f), H * (0.12f + rnd.nextFloat() * 0.3f), W * 0.05f, bc[i % bc.length]);
                for (int i = 0; i < 60; i++) { // confetti
                    p.setColor(bc[rnd.nextInt(bc.length)] & 0xCCFFFFFF);
                    float x = rnd.nextFloat() * W, y = rnd.nextFloat() * H;
                    c.save();
                    c.rotate(rnd.nextFloat() * 180, x, y);
                    c.drawRect(x, y, x + W * 0.014f, y + W * 0.006f, p);
                    c.restore();
                }
                shape = "circle";
                slot = new RectF(W * 0.2f, H * 0.08f, W * 0.8f, H * 0.08f + W * 0.6f);
                break;
        }
        // the photo in its place, with a white edge
        Path clip = new Path();
        if (shape.equals("circle")) clip.addOval(slot, Path.Direction.CW);
        else if (shape.equals("arch")) {
            float r = slot.width() / 2f;
            clip.moveTo(slot.left, slot.bottom);
            clip.lineTo(slot.left, slot.top + r);
            clip.arcTo(new RectF(slot.left, slot.top, slot.right, slot.top + 2 * r), 180, 180);
            clip.lineTo(slot.right, slot.bottom);
            clip.close();
        } else clip.addRoundRect(slot, W * 0.04f, W * 0.04f, Path.Direction.CW);
        Paint sh = new Paint(Paint.ANTI_ALIAS_FLAG);
        sh.setColor(0x44000000);
        sh.setMaskFilter(new BlurMaskFilter(W * 0.02f, BlurMaskFilter.Blur.NORMAL));
        c.save();
        c.translate(0, W * 0.012f);
        c.drawPath(clip, sh);
        c.restore();
        c.save();
        c.clipPath(clip);
        cover(c, photo, slot, 0, -0.3f);
        c.restore();
        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(W * 0.012f);
        ring.setColor(Color.WHITE);
        c.drawPath(clip, ring);
        return out;
    }

    private static void balloon(Canvas c, float x, float y, float r, int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0x88555555);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(r * 0.05f);
        c.drawLine(x, y + r * 1.2f, x + r * 0.2f, y + r * 3.5f, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        c.drawOval(x - r, y - r * 1.2f, x + r, y + r * 1.2f, p);
        p.setColor(0x66FFFFFF);
        c.drawOval(x - r * 0.55f, y - r * 0.8f, x - r * 0.15f, y - r * 0.2f, p);
    }

    static void heart(Canvas c, float x, float y, float s, Paint p) {
        Path h = new Path();
        h.moveTo(x, y + s * 0.9f);
        h.cubicTo(x - s * 1.6f, y - s * 0.2f, x - s * 0.6f, y - s * 1.3f, x, y - s * 0.4f);
        h.cubicTo(x + s * 0.6f, y - s * 1.3f, x + s * 1.6f, y - s * 0.2f, x, y + s * 0.9f);
        h.close();
        c.drawPath(h, p);
    }

    static void star(Canvas c, float x, float y, float r, Paint p) {
        Path s = new Path();
        for (int i = 0; i < 10; i++) {
            double a = Math.toRadians(-90 + i * 36);
            float rr = i % 2 == 0 ? r : r * 0.45f;
            float px = (float) (x + Math.cos(a) * rr), py = (float) (y + Math.sin(a) * rr);
            if (i == 0) s.moveTo(px, py); else s.lineTo(px, py);
        }
        s.close();
        c.drawPath(s, p);
    }

    private static void burst(Canvas c, float x, float y, float r, Random rnd) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStrokeWidth(r * 0.03f);
        p.setStrokeCap(Paint.Cap.ROUND);
        int[] cs = {0xFFFFD166, 0xFF74E4FF, 0xFFFF7AB6, 0xFFB4F8C8};
        int col = cs[rnd.nextInt(cs.length)];
        for (int i = 0; i < 24; i++) {
            double a = Math.toRadians(i * 15);
            p.setColor(col);
            c.drawLine((float) (x + Math.cos(a) * r * 0.25f), (float) (y + Math.sin(a) * r * 0.25f), (float) (x + Math.cos(a) * r), (float) (y + Math.sin(a) * r), p);
            c.drawCircle((float) (x + Math.cos(a) * r * 1.08f), (float) (y + Math.sin(a) * r * 1.08f), r * 0.03f, p);
        }
    }

    private static void lamp(Canvas c, float x, float y, float s) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFB5651D);
        c.drawArc(new RectF(x - s, y - s * 0.6f, x + s, y + s * 0.6f), 0, 180, true, p);
        p.setColor(0xFFFFD54F);
        p.setMaskFilter(new BlurMaskFilter(s * 0.3f, BlurMaskFilter.Blur.NORMAL));
        c.drawOval(x - s * 0.22f, y - s * 1.1f, x + s * 0.22f, y - s * 0.1f, p);
        p.setMaskFilter(null);
        p.setColor(0xFFFFF3C4);
        c.drawOval(x - s * 0.1f, y - s * 0.8f, x + s * 0.1f, y - s * 0.2f, p);
    }

    private static void leaf(Canvas c, float x, float y, float s, float deg, Paint p) {
        c.save();
        c.rotate(deg, x, y);
        Path l = new Path();
        l.moveTo(x - s, y);
        l.quadTo(x, y - s * 0.6f, x + s, y);
        l.quadTo(x, y + s * 0.6f, x - s, y);
        c.drawPath(l, p);
        c.restore();
    }

    // ================================================================ words and stickers

    static final String[] STICKERS = {"❤️", "😍", "😂", "🥳", "🎂", "🎉", "🌸", "🌺", "⭐", "✨", "🔥", "👍", "🙏", "👑", "😎", "💐", "🎁", "🏍️", "🌅", "☀️", "🌙", "🦋", "💯", "🎈"};
    static final String[][] SHAPES = {{"heart", "❤ గుండె"}, {"star", "★ నక్షత్రం"}, {"burst", "✸ మెరుపు"}, {"bubble", "💬 మాట బుడగ"}, {"arrow", "➜ బాణం"}, {"ring", "◯ వలయం"}};
    static final int[] TEXT_COLOURS = {0xFFFFFFFF, 0xFF111111, 0xFFFFD54F, 0xFFFF6B8B, 0xFF74E4FF, 0xFF6BE3A4, 0xFFFF8A3D, 0xFFB39DDB, 0xFF7A2E5C, 0xFF1B2A4A};

    static void layers(Context c, Bitmap b, List<StudioDoc.Layer> ls) {
        if (ls.isEmpty()) return;
        Canvas cv = new Canvas(b);
        for (StudioDoc.Layer l : ls) draw(c, cv, b.getWidth(), b.getHeight(), l);
    }

    /** One layer's box on a W×H picture (for touching / moving). */
    static RectF bounds(Context c, StudioDoc.Layer l, int W, int H) {
        float cx = l.x * W, cy = l.y * H;
        if (l.kind.equals("text")) {
            StaticLayout sl = layout(c, l, W, Paint.Style.FILL);
            float hw = sl.getWidth() / 2f, hh = sl.getHeight() / 2f;
            float lw = 0;
            for (int i = 0; i < sl.getLineCount(); i++) lw = Math.max(lw, sl.getLineWidth(i));
            return new RectF(cx - lw / 2 - W * 0.02f, cy - hh - W * 0.01f, cx + lw / 2 + W * 0.02f, cy + hh + W * 0.01f);
        }
        float s = l.size * W * (l.kind.equals("emoji") ? 0.75f : 1f);
        return new RectF(cx - s, cy - s, cx + s, cy + s);
    }

    private static StaticLayout layout(Context c, StudioDoc.Layer l, int W, Paint.Style style) {
        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        tp.setTypeface(Fonts.get(c, l.font));
        tp.setTextSize(Math.max(6, l.size * W));
        tp.setStyle(style);
        int width = Math.round(W * 0.92f);
        String t = l.text.isEmpty() ? " " : l.text;
        return StaticLayout.Builder.obtain(t, 0, t.length(), tp, width).setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0, 1.05f).build();
    }

    static void draw(Context c, Canvas cv, int W, int H, StudioDoc.Layer l) {
        float cx = l.x * W, cy = l.y * H;
        cv.save();
        cv.rotate(l.rot, cx, cy);
        if (l.kind.equals("text")) {
            StaticLayout fill = layout(c, l, W, Paint.Style.FILL);
            float tx = cx - fill.getWidth() / 2f, ty = cy - fill.getHeight() / 2f;
            if (l.box) {
                float lw = 0;
                for (int i = 0; i < fill.getLineCount(); i++) lw = Math.max(lw, fill.getLineWidth(i));
                Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG);
                bp.setColor(StudioFx.luma(l.color) > 140 ? 0x99000000 : 0xCCFFFFFF);
                float pad = l.size * W * 0.3f;
                cv.drawRoundRect(cx - lw / 2 - pad, ty - pad * 0.5f, cx + lw / 2 + pad, ty + fill.getHeight() + pad * 0.5f, pad, pad, bp);
            }
            cv.translate(tx, ty);
            if (l.outline) {
                StaticLayout st = layout(c, l, W, Paint.Style.STROKE);
                TextPaint sp = st.getPaint();
                sp.setStrokeWidth(Math.max(1.5f, l.size * W * 0.09f));
                sp.setStrokeJoin(Paint.Join.ROUND);
                sp.setColor(l.edge);
                if (l.shadow) sp.setShadowLayer(l.size * W * 0.12f, 0, l.size * W * 0.05f, 0x88000000);
                st.draw(cv);
            }
            TextPaint fp = fill.getPaint();
            fp.setColor(l.color);
            if (l.shadow && !l.outline) fp.setShadowLayer(l.size * W * 0.12f, 0, l.size * W * 0.05f, 0x99000000);
            fill.draw(cv);
        } else if (l.kind.equals("emoji")) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setTextSize(l.size * W * 1.3f);
            p.setTextAlign(Paint.Align.CENTER);
            if (l.shadow) p.setShadowLayer(l.size * W * 0.08f, 0, l.size * W * 0.04f, 0x66000000);
            Paint.FontMetrics fm = p.getFontMetrics();
            cv.drawText(l.text, cx, cy - (fm.ascent + fm.descent) / 2, p);
        } else shape(cv, l, cx, cy, l.size * W);
        cv.restore();
    }

    private static void shape(Canvas c, StudioDoc.Layer l, float x, float y, float s) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(l.color);
        Paint e = new Paint(Paint.ANTI_ALIAS_FLAG);
        e.setStyle(Paint.Style.STROKE);
        e.setStrokeWidth(Math.max(1.5f, s * 0.08f));
        e.setStrokeJoin(Paint.Join.ROUND);
        e.setColor(l.edge);
        if (l.shadow) p.setShadowLayer(s * 0.1f, 0, s * 0.05f, 0x66000000);
        switch (l.shape) {
            case "heart": heart(c, x, y, s * 0.7f, p); if (l.outline) heart(c, x, y, s * 0.7f, e); break;
            case "star": star(c, x, y, s, p); if (l.outline) star(c, x, y, s, e); break;
            case "burst": {
                Path b = new Path();
                for (int i = 0; i < 24; i++) { double a = Math.toRadians(i * 15); float r = i % 2 == 0 ? s : s * 0.72f; float px = (float) (x + Math.cos(a) * r), py = (float) (y + Math.sin(a) * r); if (i == 0) b.moveTo(px, py); else b.lineTo(px, py); }
                b.close();
                c.drawPath(b, p);
                if (l.outline) c.drawPath(b, e);
                break;
            }
            case "bubble": {
                RectF r = new RectF(x - s, y - s * 0.62f, x + s, y + s * 0.42f);
                Path b = new Path();
                b.addRoundRect(r, s * 0.35f, s * 0.35f, Path.Direction.CW);
                Path tail = new Path();
                tail.moveTo(x - s * 0.35f, y + s * 0.35f);
                tail.lineTo(x - s * 0.62f, y + s * 0.85f);
                tail.lineTo(x - s * 0.05f, y + s * 0.38f);
                tail.close();
                b.op(tail, Path.Op.UNION);
                c.drawPath(b, p);
                if (l.outline) c.drawPath(b, e);
                break;
            }
            case "arrow": {
                Path a = new Path();
                a.moveTo(x - s, y - s * 0.2f);
                a.lineTo(x + s * 0.2f, y - s * 0.2f);
                a.lineTo(x + s * 0.2f, y - s * 0.55f);
                a.lineTo(x + s, y);
                a.lineTo(x + s * 0.2f, y + s * 0.55f);
                a.lineTo(x + s * 0.2f, y + s * 0.2f);
                a.lineTo(x - s, y + s * 0.2f);
                a.close();
                c.drawPath(a, p);
                if (l.outline) c.drawPath(a, e);
                break;
            }
            default: { // ring
                Paint r = new Paint(Paint.ANTI_ALIAS_FLAG);
                r.setStyle(Paint.Style.STROKE);
                r.setStrokeWidth(s * 0.14f);
                r.setColor(l.color);
                if (l.shadow) r.setShadowLayer(s * 0.1f, 0, s * 0.05f, 0x66000000);
                c.drawOval(x - s, y - s * 0.75f, x + s, y + s * 0.75f, r);
            }
        }
    }

    /** The studio's fonts: the phone's own two + the free Telugu fonts that came with Jarvis (assets/studio/fonts). */
    static final class Fonts {
        private static List<String> names, files;
        private static final Map<Integer, Typeface> cache = new HashMap<>();
        private static final String[][] NICE = {{"Ramabhadra", "రామభద్ర"}, {"Mandali", "మండలి"}, {"Gidugu", "గిడుగు"}, {"Suranna", "సురన్న"},
                {"TenaliRamakrishna", "తెనాలి రామకృష్ణ"}, {"Mallanna", "మల్లన్న"}, {"NTR", "NTR"}, {"Gurajada", "గురజాడ"}, {"Timmana", "తిమ్మన"},
                {"Dhurjati", "ధూర్జటి"}, {"Sirivennela", "సిరివెన్నెల"}, {"RaviPrakash", "రవి ప్రకాష్"}, {"LakkiReddy", "లక్కి రెడ్డి"},
                {"Ramaraja", "రామరాజ"}, {"Peddana", "పెద్దన"}, {"Ponnala", "పొన్నాల"}, {"Suravaram", "సురవరం"}, {"HindGuntur", "హింద్ గుంటూరు"},
                {"NotoSerifTelugu", "నోటో సెరిఫ్"}, {"NotoSansTelugu", "నోటో"}};

        static synchronized List<String> names(Context c) {
            if (names != null) return names;
            names = new ArrayList<>();
            files = new ArrayList<>();
            names.add("సాదా");
            files.add("");
            names.add("బోల్డ్");
            files.add("");
            try {
                String[] fs = c.getAssets().list("studio/fonts");
                if (fs != null) {
                    Arrays.sort(fs);
                    for (String f : fs) {
                        if (!f.endsWith(".ttf") && !f.endsWith(".otf")) continue;
                        String base = f.replaceAll("[-_\\[].*$", "").replaceAll("\\.(ttf|otf)$", "");
                        String nice = base;
                        for (String[] n : NICE) if (n[0].equalsIgnoreCase(base)) nice = n[1];
                        names.add(nice);
                        files.add("studio/fonts/" + f);
                    }
                }
            } catch (Exception ignored) {}
            return names;
        }

        static synchronized Typeface get(Context c, int i) {
            names(c);
            if (i <= 0 || i >= files.size()) return i == 1 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT;
            Typeface t = cache.get(i);
            if (t != null) return t;
            try { t = Typeface.createFromAsset(c.getAssets(), files.get(i)); } catch (Exception e) { t = Typeface.DEFAULT; }
            cache.put(i, t);
            return t;
        }
    }

    // ================================================================ collage, before / after

    static Bitmap collage(List<Bitmap> photos, String layout, int W, int H, float gap, float radius, int bg, float[][] pans) {
        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawColor(bg);
        double[][] cells = StudioFx.collage(layout);
        float g = gap * Math.min(W, H);
        for (int i = 0; i < cells.length && i < photos.size(); i++) {
            Bitmap b = photos.get(i);
            if (b == null) continue;
            double[] k = cells[i];
            RectF box = new RectF((float) (k[0] * W + g / 2), (float) (k[1] * H + g / 2), (float) (k[2] * W - g / 2), (float) (k[3] * H - g / 2));
            if (k[0] == 0) box.left = g;
            if (k[1] == 0) box.top = g;
            if (k[2] >= 0.999) box.right = W - g;
            if (k[3] >= 0.999) box.bottom = H - g;
            c.save();
            if (radius > 0) {
                Path p = new Path();
                float r = radius * Math.min(box.width(), box.height());
                p.addRoundRect(box, r, r, Path.Direction.CW);
                c.clipPath(p);
            }
            float[] pan = pans != null && i < pans.length && pans[i] != null ? pans[i] : new float[]{0, 0};
            cover(c, b, box, pan[0], pan[1]);
            c.restore();
        }
        return out;
    }

    /** The original and the edit side by side, "ముందు" / "తర్వాత". */
    static Bitmap beforeAfter(Bitmap before, Bitmap after) {
        int h = Math.min(2048, Math.max(before.getHeight(), after.getHeight()));
        int w1 = Math.round(before.getWidth() * h / (float) before.getHeight()), w2 = Math.round(after.getWidth() * h / (float) after.getHeight());
        int gap = Math.max(4, h / 120);
        Bitmap out = Bitmap.createBitmap(w1 + w2 + gap, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawColor(Color.WHITE);
        c.drawBitmap(before, null, new Rect(0, 0, w1, h), smooth());
        c.drawBitmap(after, null, new Rect(w1 + gap, 0, w1 + gap + w2, h), smooth());
        pill(c, "ముందు", w1 / 2f, h * 0.06f, h * 0.035f);
        pill(c, "తర్వాత", w1 + gap + w2 / 2f, h * 0.06f, h * 0.035f);
        return out;
    }

    private static void pill(Canvas c, String s, float x, float y, float size) {
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setTextSize(size);
        t.setColor(Color.WHITE);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        float w = t.measureText(s);
        Paint b = new Paint(Paint.ANTI_ALIAS_FLAG);
        b.setColor(0xAA000000);
        c.drawRoundRect(x - w / 2 - size * 0.7f, y - size * 0.95f, x + w / 2 + size * 0.7f, y + size * 0.55f, size, size, b);
        c.drawText(s, x - w / 2, y, t);
    }

    // ================================================================ saving / sharing

    static String stamp() { return new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(new Date()); }

    static byte[] jpeg(Bitmap b, int q) {
        ByteArrayOutputStream bo = new ByteArrayOutputStream(b.getWidth() * b.getHeight() / 4);
        b.compress(Bitmap.CompressFormat.JPEG, q, bo);
        return bo.toByteArray();
    }

    /** A new photo in Pictures/Jarvis/studio (no place / GPS in it). */
    static Uri save(Context c, byte[] jpg, String name) throws IOException { return save(c, jpg, name, FOLDER); }

    /** The same in another Pictures folder (build 7: Jarvis/batch, Jarvis/wallpaper). */
    static Uri save(Context c, byte[] jpg, String name, String folder) throws IOException {
        ContentResolver cr = c.getContentResolver();
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + folder);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri u = cr.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
            if (u == null) throw new IOException("సేవ్ కాలేదు");
            try (OutputStream o = cr.openOutputStream(u)) { if (o == null) throw new IOException("సేవ్ కాలేదు"); o.write(jpg); }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(u, done, null, null);
            return u;
        }
        @SuppressWarnings("deprecation") java.io.File d = new java.io.File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), folder);
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        java.io.File f = new java.io.File(d, name);
        try (OutputStream o = new java.io.FileOutputStream(f)) { o.write(jpg); }
        android.media.MediaScannerConnection.scanFile(c, new String[]{f.getAbsolutePath()}, null, null);
        return Uri.fromFile(f);
    }

    /** Android's share sheet for a saved picture (he picks the app). */
    static void share(Context c, Uri u, String mime) {
        Intent s = new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        c.startActivity(Intent.createChooser(s, "పంపండి").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION));
    }

    /** The JPEG marked as dpi dots per inch (for printing at the real size). */
    static byte[] withDpi(byte[] jpg, int dpi) {
        if (jpg.length < 20 || (jpg[0] & 255) != 0xFF || (jpg[1] & 255) != 0xD8) return jpg;
        if ((jpg[2] & 255) == 0xFF && (jpg[3] & 255) == 0xE0 && jpg[6] == 'J' && jpg[7] == 'F' && jpg[8] == 'I' && jpg[9] == 'F') {
            byte[] out = jpg.clone();
            out[13] = 1;
            out[14] = (byte) (dpi >> 8); out[15] = (byte) dpi;
            out[16] = (byte) (dpi >> 8); out[17] = (byte) dpi;
            return out;
        }
        byte[] app0 = {(byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F', 0, 1, 1, 1, (byte) (dpi >> 8), (byte) dpi, (byte) (dpi >> 8), (byte) dpi, 0, 0};
        byte[] out = new byte[jpg.length + app0.length];
        out[0] = (byte) 0xFF; out[1] = (byte) 0xD8;
        System.arraycopy(app0, 0, out, 2, app0.length);
        System.arraycopy(jpg, 2, out, 2 + app0.length, jpg.length - 2);
        return out;
    }
}
