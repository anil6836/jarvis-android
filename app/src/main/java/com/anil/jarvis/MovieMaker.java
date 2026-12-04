package com.anil.jarvis;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 🎬 Makes the video from a project (camera + studio build 9), on the phone: the sound first (clips' own sound with
 * soft edges and the wind filter when chosen, his song lowered under clip sound, faded in / out) made into AAC; then
 * every frame drawn — photos with their slow zoom / slide, clips read forward (steadied when chosen), turned level,
 * colour look + auto light, our transitions, his Telugu title / captions / end card drawn by the phone — and encoded
 * to an MP4 in Movies/Jarvis (or a small preview file). His originals are never changed.
 */
final class MovieMaker {
    private MovieMaker() {}

    static final int FPS = 30;

    interface Progress {
        void at(String text);
        boolean stop();
    }

    static final class Result {
        Uri uri;
        File file;
        long ms;
        int w, h;
    }

    static Result make(Context c, MovieSense.Project p, boolean preview, Progress pr) throws Exception {
        MovieSense.Theme th = MovieSense.theme(p.theme);
        if (p.items.isEmpty()) throw new IllegalStateException("ఫోటోలు / వీడియోలు ఏమీ లేవు");
        int[] size = MovieSense.outSize(p.aspect, preview ? 480 : p.quality);
        final int W = size[0], H = size[1];
        long total = MovieSense.totalMs(p, th);
        if (total > MovieSense.MAX_MS) throw new IllegalStateException("వీడియో 5 నిమిషాల లోపు ఉండాలి (ఇప్పుడు " + MovieSense.clock(total) + "): కొన్ని తీసేయండి / చిన్నవి చేయండి");
        long[] starts = MovieSense.starts(p, th);
        VideoIn.Stop stop = pr::stop;

        // 0) ✋ steadying: the chosen clips' small moves
        Map<Integer, Object[]> steady = new HashMap<>();
        for (int i = 0; i < p.items.size(); i++) {
            MovieSense.Item it = p.items.get(i);
            if (it.kind != MovieSense.CLIP || !it.steady || preview) continue;
            pr.at("✋ క్లిప్ " + (i + 1) + " కుదుపు చూస్తున్నాను…");
            try { steady.put(i, ClipReader.moves(c, Uri.parse(it.uri), it.inMs * 1000, it.outMs * 1000, stop)); } catch (Exception ignored) {}
            if (pr.stop()) throw new InterruptedException();
        }

        // 1) 🔊 the sound
        AudioPcm.Aac aac = null;
        {
            pr.at("🔊 శబ్దం కలుపుతున్నాను…");
            int frames = (int) (total * MovieSense.RATE / 1000) + MovieSense.RATE / 10;
            short[] mix = new short[frames * 2];
            boolean any = false;
            List<long[]> talk = new ArrayList<>();
            if (p.clipSound) for (int i = 0; i < p.items.size(); i++) {
                MovieSense.Item it = p.items.get(i);
                if (it.kind != MovieSense.CLIP) continue;
                short[] s = null;
                try { s = AudioPcm.decode(c, Uri.parse(it.uri), it.inMs * 1000, it.outMs * 1000, stop); } catch (Exception ignored) {}
                if (pr.stop()) throw new InterruptedException();
                if (s == null || s.length == 0) continue;
                if (p.wind) MovieSense.windFilter(s);
                int at = (int) (starts[i] * MovieSense.RATE / 1000);
                int fade = MovieSense.RATE * 15 / 100;
                MovieSense.mixInto(mix, at, s, p.clipVol, fade, fade);
                talk.add(new long[]{starts[i], starts[i] + MovieSense.itemMs(it, th)});
                any = true;
            }
            if (p.music != null && !p.music.isEmpty()) {
                short[] s = null;
                try { s = AudioPcm.decode(c, Uri.parse(p.music), 0, total * 1000L, stop); } catch (Exception ignored) {}
                if (pr.stop()) throw new InterruptedException();
                if (s != null && s.length > 0) {
                    float[] duck = MovieSense.duck(total, talk, 0.3f, 400);
                    int n = Math.min(s.length / 2, frames);
                    for (int f = 0; f < n; f++) {
                        float g = duck[Math.min(duck.length - 1, (int) ((long) f * 100 / MovieSense.RATE))];
                        s[f * 2] = MovieSense.clip(s[f * 2] * g);
                        s[f * 2 + 1] = MovieSense.clip(s[f * 2 + 1] * g);
                    }
                    MovieSense.mixInto(mix, 0, java.util.Arrays.copyOf(s, n * 2), p.musicVol, MovieSense.RATE, Math.min(n, MovieSense.RATE * 2));
                    any = true;
                }
            }
            if (any) aac = AudioPcm.encode(mix, stop);
        }

        // 2) 🎞️ the pictures
        Result res = new Result();
        res.w = W;
        res.h = H;
        res.ms = total;
        ParcelFileDescriptor pfd = null;
        RandomAccessFile raf = null;
        java.io.FileDescriptor fd;
        if (preview) {
            res.file = new File(c.getCacheDir(), "movie_preview.mp4");
            //noinspection ResultOfMethodCallIgnored
            res.file.delete();
            raf = new RandomAccessFile(res.file, "rw");
            fd = raf.getFD();
        } else {
            res.uri = newMovie(c, "Jarvis_video_" + ProCam.stamp() + ".mp4");
            if (res.uri == null) throw new IllegalStateException("వీడియో ఫైల్ తయారు కాలేదు");
            pfd = c.getContentResolver().openFileDescriptor(res.uri, "rw");
            if (pfd == null) throw new IllegalStateException("వీడియో ఫైల్ తెరవలేకపోయాను");
            fd = pfd.getFileDescriptor();
        }
        VideoOut out = null;
        Map<Integer, ClipReader> readers = new HashMap<>();
        Map<Integer, Bitmap> photos = new HashMap<>();
        Map<Integer, ColorMatrixColorFilter> filters = new HashMap<>();
        boolean ok = false;
        try {
            out = new VideoOut(fd, W, H, FPS, 0, aac == null ? null : aac.format);
            Bitmap frame = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(frame);
            Paint pic = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
            Typeface tf = Stickers.font(c);
            int n = (int) (total * FPS / 1000);
            for (int k = 0; k < n; k++) {
                if (pr.stop()) throw new InterruptedException();
                long t = k * 1000L / FPS;
                List<float[]> act = MovieSense.at(p, th, t);
                cv.drawColor(Color.BLACK);
                for (float[] a : act) {
                    int i = (int) a[0];
                    if (i < 0) { endCard(cv, W, H, p.end, th, tf, a[2]); continue; }
                    MovieSense.Item it = p.items.get(i);
                    long len = MovieSense.itemMs(it, th), local = (long) a[1];
                    float alpha = a[2], move = a[3];
                    Bitmap src;
                    Rect sr;
                    if (it.kind == MovieSense.PHOTO) {
                        src = photos.get(i);
                        if (src == null) { src = photo(c, it, W, H); photos.put(i, src); }
                        int m = it.motion == MovieSense.M_AUTO ? MovieSense.autoMotion(i) : it.motion;
                        float[] r = MovieSense.kenBurns(m, local / (float) Math.max(1, len), src.getWidth(), src.getHeight(), W, H);
                        sr = new Rect(Math.round(r[0]), Math.round(r[1]), Math.round(r[2]), Math.round(r[3]));
                    } else {
                        ClipReader rd = readers.get(i);
                        if (rd == null) {
                            try { rd = new ClipReader(c, Uri.parse(it.uri), it.inMs * 1000, W, H); }
                            catch (IOException e) { throw new IllegalStateException("క్లిప్ " + (i + 1) + " చదవలేకపోయాను" + ("hdr".equals(e.getMessage()) ? " (10-bit HDR వీడియో: ఇంకా పని చేయదు)" : "")); }
                            if (steady.containsKey(i)) rd.steady(steady.get(i));
                            readers.put(i, rd);
                        }
                        src = rd.at((it.inMs + local) * 1000);
                        sr = null;
                    }
                    ColorMatrixColorFilter cf = filters.get(i);
                    if (cf == null) { cf = filter(p, th, src); filters.put(i, cf); }
                    pic.setColorFilter(cf);
                    float al = alpha;
                    cv.save();
                    if (move > 0 && th.transition == MovieSense.T_SLIDE) cv.translate(move * W, 0);
                    if (move > 0 && th.transition == MovieSense.T_ZOOM) { float z = 1 + 0.25f * move; cv.scale(z, z, W / 2f, H / 2f); al *= 1 - 0.7f * move; }
                    if (it.horizon != 0) { float s = MovieSense.coverScale(it.horizon, W, H); cv.rotate(-it.horizon, W / 2f, H / 2f); cv.scale(s, s, W / 2f, H / 2f); }
                    pic.setAlpha(Math.round(255 * Math.max(0, Math.min(1, al))));
                    cv.drawBitmap(src, sr, new RectF(0, 0, W, H), pic);
                    cv.restore();
                    if (it.caption != null && !it.caption.trim().isEmpty()) caption(cv, W, H, it.caption.trim(), tf, MovieSense.textAlpha(local, len) * Math.max(0, Math.min(1, al)));
                    if (local + 1000 / FPS >= len) { // (this item is over: free it)
                        Bitmap b = photos.remove(i);
                        if (b != null) b.recycle();
                        ClipReader r = readers.remove(i);
                        if (r != null) r.close();
                    }
                }
                if (p.title != null && !p.title.trim().isEmpty() && t < MovieSense.TITLE_MS) title(cv, W, H, p.title.trim(), th, tf, MovieSense.textAlpha(t, MovieSense.TITLE_MS));
                out.frame(frame, t * 1000L);
                if (aac != null) aac.until(out.videoUs(), out);
                if (k % 15 == 0) pr.at((preview ? "▶️ ముందుచూపు " : "🎞️ ") + MovieSense.clock(t) + " / " + MovieSense.clock(total));
            }
            if (aac != null) aac.until(total * 1000L + 300_000, out);
            out.finish();
            out = null;
            ok = true;
            return res;
        } finally {
            for (ClipReader r : readers.values()) try { r.close(); } catch (Exception ignored) {}
            for (Bitmap b : photos.values()) b.recycle();
            if (out != null) out.abandon();
            try { if (pfd != null) pfd.close(); } catch (Exception ignored) {}
            try { if (raf != null) raf.close(); } catch (Exception ignored) {}
            if (res.uri != null) {
                if (ok) ProCam.finish(c, res.uri);
                else try { c.getContentResolver().delete(res.uri, null, null); } catch (Exception ignored) {}
            }
        }
    }

    /** A new video in Movies/Jarvis (pending until finished). */
    static Uri newMovie(Context c, String name) {
        if (Build.VERSION.SDK_INT < 29) return null;
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Jarvis");
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        ContentResolver cr = c.getContentResolver();
        return cr.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
    }

    /** The photo, big enough for its slow zoom over the video (upright, at most ~8 MP). */
    private static Bitmap photo(Context c, MovieSense.Item it, int W, int H) throws IOException {
        Uri u = Uri.parse(it.uri);
        int[] s = StudioRender.size(c, u);
        double kp = s[0] / (double) Math.max(1, s[1]), kv = W / (double) H;
        double part = Math.min(kp / kv, kv / kp); // (how much of the photo the video shows)
        long want = (long) Math.min(8_000_000L, W * (double) H * 1.45 / Math.max(0.05, part));
        return StudioRender.decode(c, u, Math.max(400_000L, want));
    }

    /** The colour for one item: the look (his, else the theme's) and, when on, the light set from its own picture. */
    private static ColorMatrixColorFilter filter(MovieSense.Project p, MovieSense.Theme th, Bitmap b) {
        float[] m = MovieSense.look(p.look > 0 ? p.look : th.look);
        if (p.autoLight && b != null) {
            int sw = 48, sh = Math.max(8, Math.round(48f * b.getHeight() / Math.max(1, b.getWidth())));
            Bitmap s = Bitmap.createScaledBitmap(b, sw, sh, true);
            int[] px = new int[sw * sh];
            s.getPixels(px, 0, sw, 0, 0, sw, sh);
            if (s != b) s.recycle();
            int[] hist = new int[256];
            for (int c : px) hist[(((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 150 + (c & 255) * 29) >> 8]++;
            int lo = -1, hi = -1, acc = 0;
            for (int v = 0; v < 256; v++) { acc += hist[v]; if (lo < 0 && acc >= px.length * 0.05) lo = v; if (hi < 0 && acc >= px.length * 0.95) hi = v; }
            float[] g = MovieSense.autoLight(Math.max(0, lo), Math.max(0, hi));
            m = MovieSense.concat(m, MovieSense.light(g[0], g[1]));
        }
        return new ColorMatrixColorFilter(new ColorMatrix(m));
    }

    private static Paint text(Typeface tf, float size, int colour) {
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setTypeface(tf);
        t.setTextSize(size);
        t.setColor(colour);
        t.setTextAlign(Paint.Align.CENTER);
        return t;
    }

    private static void fitText(Paint t, String s, float maxW) {
        float size = t.getTextSize();
        while (t.measureText(s) > maxW && size > 14) { size -= 2; t.setTextSize(size); }
    }

    private static void outlined(Canvas cv, String s, float x, float y, Paint fill, int edgeColour, float alpha) {
        Paint e = new Paint(fill);
        e.setStyle(Paint.Style.STROKE);
        e.setStrokeWidth(Math.max(3, fill.getTextSize() / 9));
        e.setStrokeJoin(Paint.Join.ROUND);
        e.setColor(edgeColour);
        e.setAlpha(Math.round(200 * alpha));
        fill.setAlpha(Math.round(255 * alpha));
        cv.drawText(s, x, y, e);
        cv.drawText(s, x, y, fill);
    }

    /** His title over the start: big, the theme's colour, on a soft dark band. */
    private static void title(Canvas cv, int W, int H, String s, MovieSense.Theme th, Typeface tf, float alpha) {
        if (alpha <= 0) return;
        float short_ = Math.min(W, H);
        Paint band = new Paint();
        band.setShader(new LinearGradient(0, H * 0.3f, 0, H * 0.7f, new int[]{0x00000000, Color.argb(Math.round(150 * alpha), 0, 0, 0), 0x00000000}, null, Shader.TileMode.CLAMP));
        cv.drawRect(0, H * 0.3f, W, H * 0.7f, band);
        Paint t = text(tf, short_ * 0.11f, th.titleColor);
        fitText(t, s, W * 0.88f);
        outlined(cv, s, W / 2f, H / 2f + t.getTextSize() * 0.35f, t, 0xFF101010, alpha);
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setColor(th.accent);
        line.setAlpha(Math.round(255 * alpha));
        float lw = Math.min(W * 0.4f, t.measureText(s) * 0.6f);
        cv.drawRect(W / 2f - lw / 2, H / 2f + t.getTextSize() * 0.6f, W / 2f + lw / 2, H / 2f + t.getTextSize() * 0.6f + Math.max(3, short_ / 160), line);
    }

    /** A caption at the bottom. */
    private static void caption(Canvas cv, int W, int H, String s, Typeface tf, float alpha) {
        if (alpha <= 0) return;
        Paint t = text(tf, Math.min(W, H) * 0.06f, Color.WHITE);
        fitText(t, s, W * 0.9f);
        outlined(cv, s, W / 2f, H - Math.min(W, H) * 0.08f, t, 0xFF000000, alpha);
    }

    /** The end card: his words on dark. */
    private static void endCard(Canvas cv, int W, int H, String s, MovieSense.Theme th, Typeface tf, float alpha) {
        Paint bg = new Paint();
        bg.setColor(Color.argb(Math.round(255 * alpha), 8, 12, 18));
        cv.drawRect(0, 0, W, H, bg);
        Paint t = text(tf, Math.min(W, H) * 0.085f, th.titleColor);
        fitText(t, s.trim(), W * 0.86f);
        outlined(cv, s.trim(), W / 2f, H / 2f + t.getTextSize() * 0.35f, t, 0xFF000000, alpha);
    }
}
