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

    static Result make(Context c, MovieSense.Project p, boolean preview, Progress pr) throws Exception { return make(c, p, preview, pr, null); }

    /** to: a file of Jarvis's own to write (full quality, not in the gallery), for the 📦 edit kit's pieces; null = the usual. */
    static Result make(Context c, MovieSense.Project p, boolean preview, Progress pr, File to) throws Exception {
        MovieSense.Theme th = MovieSense.theme(p.theme);
        if (p.items.isEmpty()) throw new IllegalStateException("ఫోటోలు / వీడియోలు ఏమీ లేవు");
        int[] size = MovieSense.outSize(p.aspect, preview ? 480 : p.quality);
        final int W = size[0], H = size[1];
        long total = MovieSense.totalMs(p, th);
        if (total > MovieSense.MAX_MS) throw new IllegalStateException("వీడియో 5 నిమిషాల లోపు ఉండాలి (ఇప్పుడు " + MovieSense.clock(total) + "): కొన్ని తీసేయండి / చిన్నవి చేయండి");
        long[] starts = MovieSense.starts(p, th);
        VideoIn.Stop stop = pr::stop;
        boolean reel = "9:16".equals(p.aspect);

        // 0) ✋ steadying: the chosen clips' small moves; 📱 in a reel, where the person is in each wide clip
        Map<Integer, Object[]> steady = new HashMap<>(), follow = new HashMap<>();
        for (int i = 0; i < p.items.size(); i++) {
            MovieSense.Item it = p.items.get(i);
            if (it.kind != MovieSense.CLIP || preview) continue;
            long inUs = it.inMs * 1000, outUs = (it.ramp.isEmpty() ? it.outMs : (long) it.ramp.get(it.ramp.size() - 1)[1]) * 1000;
            if (reel && p.follow && it.wide && it.cine == null) {
                pr.at("📱 క్లిప్ " + (i + 1) + " లో మనిషిని వెతుకుతున్నాను…");
                try { Object[] f = MovieLook.followPath(c, Uri.parse(it.uri), inUs, outUs, stop); if (f != null) follow.put(i, f); } catch (Exception ignored) {}
                if (pr.stop()) throw new InterruptedException();
                if (follow.containsKey(i)) continue;
            }
            if (!it.steady) continue;
            pr.at("✋ క్లిప్ " + (i + 1) + " కుదుపు చూస్తున్నాను…");
            try { steady.put(i, ClipReader.moves(c, Uri.parse(it.uri), inUs, outUs, stop)); } catch (Exception ignored) {}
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
            // 🎙️ his narration first (the music goes low under it)
            if (p.narr != null && !p.narr.isEmpty() && new File(p.narr).isFile()) {
                short[] s = null;
                try { int[] rate = new int[1]; s = MovieSense.toStereo44(WatchVoice.readWav(new File(p.narr), rate), rate[0], 1); } catch (Exception ignored) {}
                if (s != null && s.length / 2 > (total - 600) * MovieSense.RATE / 1000) s = java.util.Arrays.copyOf(s, (int) Math.max(0, (total - 600) * MovieSense.RATE / 1000) * 2);
                if (s != null && s.length > 0) {
                    MovieSense.mixInto(mix, MovieSense.RATE * 6 / 10, s, 1.0f, MovieSense.RATE / 50, MovieSense.RATE / 10);
                    talk.add(new long[]{600, 600 + (long) s.length / 2 * 1000 / MovieSense.RATE});
                    any = true;
                }
            }
            if (p.clipSound) for (int i = 0; i < p.items.size(); i++) {
                MovieSense.Item it = p.items.get(i);
                if (it.kind != MovieSense.CLIP || it.cine != null) continue;
                // (a ramped clip keeps its own sound only where it plays at its own speed)
                List<long[]> parts = new ArrayList<>();
                if (it.ramp.isEmpty()) parts.add(new long[]{it.inMs, it.outMs, 0});
                else {
                    double vt = 0;
                    for (float[] sg : it.ramp) {
                        if (sg[2] == 1f) parts.add(new long[]{(long) sg[0], (long) sg[1], Math.round(vt)});
                        vt += (sg[1] - sg[0]) / sg[2];
                    }
                }
                for (long[] pt : parts) {
                    short[] s = null;
                    try { s = AudioPcm.decode(c, Uri.parse(it.uri), pt[0] * 1000, pt[1] * 1000, stop); } catch (Exception ignored) {}
                    if (pr.stop()) throw new InterruptedException();
                    if (s == null || s.length == 0) continue;
                    if (p.wind) MovieSense.windFilter(s);
                    long at0 = starts[i] + pt[2];
                    int fade = MovieSense.RATE * 15 / 100;
                    MovieSense.mixInto(mix, (int) (at0 * MovieSense.RATE / 1000), s, p.clipVol, fade, fade);
                    talk.add(new long[]{at0, at0 + (pt[1] - pt[0])});
                    any = true;
                }
            }
            short[] song = null;
            if (p.music != null && !p.music.isEmpty()) {
                try { song = AudioPcm.decode(c, Uri.parse(p.music), 0, total * 1000L, stop); } catch (Exception ignored) {}
                if (pr.stop()) throw new InterruptedException();
            } else if (p.gen != null && !p.gen.isEmpty()) {
                pr.at("🎵 మ్యూజిక్ తయారు చేస్తున్నాను…");
                song = AutoSense.music(p.gen, total, p.created);
            }
            if (song != null && song.length > 0) {
                float[] duck = MovieSense.duck(total, talk, 0.3f, 400);
                int n = Math.min(song.length / 2, frames);
                for (int f = 0; f < n; f++) {
                    float g = duck[Math.min(duck.length - 1, (int) ((long) f * 100 / MovieSense.RATE))];
                    song[f * 2] = MovieSense.clip(song[f * 2] * g);
                    song[f * 2 + 1] = MovieSense.clip(song[f * 2 + 1] * g);
                }
                MovieSense.mixInto(mix, 0, java.util.Arrays.copyOf(song, n * 2), p.musicVol, MovieSense.RATE, Math.min(n, MovieSense.RATE * 2));
                any = true;
            }
            if (any) aac = AudioPcm.encode(mix, stop);
        }

        // the trip, for 🏍️ the dash overlay
        List<double[]> route = null;
        long[] tripTs = null;
        float[] tripKmh = null;
        long tripA = 0, tripB = 0;
        if (p.dash && p.trip != null && !p.trip.isEmpty()) {
            try {
                org.json.JSONObject t = new org.json.JSONObject(p.trip);
                route = MapMath.decode(t.optString("line"));
                tripA = t.optLong("start");
                tripB = t.optLong("end");
                org.json.JSONArray ts = t.optJSONArray("ts"), kv = t.optJSONArray("kmh");
                if (ts != null && kv != null && ts.length() == kv.length() && ts.length() >= 2) {
                    tripTs = new long[ts.length()];
                    tripKmh = new float[ts.length()];
                    for (int k = 0; k < ts.length(); k++) { tripTs[k] = tripA + ts.optLong(k) * 1000L; tripKmh[k] = (float) kv.optDouble(k); }
                }
            } catch (Exception ignored) { route = null; }
        }

        // 2) 🎞️ the pictures
        Result res = new Result();
        res.w = W;
        res.h = H;
        res.ms = total;
        ParcelFileDescriptor pfd = null;
        RandomAccessFile raf = null;
        java.io.FileDescriptor fd;
        if (preview || to != null) {
            res.file = to != null ? to : new File(c.getCacheDir(), "movie_preview.mp4");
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
        Map<Integer, Bitmap> photos = new HashMap<>(), cineBase = new HashMap<>(), cineMask = new HashMap<>();
        Map<Integer, ColorMatrixColorFilter> filters = new HashMap<>();
        Map<Integer, float[]> depths = new HashMap<>();
        Map<Integer, List<float[]>> blur = new HashMap<>();
        Map<Integer, Integer> blurAt = new HashMap<>();
        Map<Integer, List<Bitmap>> stops = new HashMap<>();
        Map<Integer, Object[]> grids = new HashMap<>();
        Map<Integer, long[]> kin = new HashMap<>();
        float[][] refCol = {null};
        DepthMap dm = null;
        int[] dmSize = {0, 0};
        MovieLook.Faces faces = null;
        boolean ok = false;
        try {
            out = new VideoOut(fd, W, H, FPS, 0, aac == null ? null : aac.format);
            Bitmap frame = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(frame);
            Paint pic = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
            Typeface tf = Stickers.font(c);
            if (p.privacy) faces = new MovieLook.Faces(c);
            int n = (int) (total * FPS / 1000);
            for (int k = 0; k < n; k++) {
                if (pr.stop()) throw new InterruptedException();
                long t = k * 1000L / FPS;
                List<float[]> act = MovieSense.at(p, th, t);
                cv.drawColor(Color.BLACK);
                MovieSense.Item mainClip = null;
                long mainSrc = 0;
                for (float[] a : act) {
                    int i = (int) a[0];
                    if (i < 0) { endCard(cv, W, H, p.end, th, tf, a[2]); continue; }
                    MovieSense.Item it = p.items.get(i);
                    long len = MovieSense.itemMs(it, th), local = (long) a[1];
                    float alpha = a[2], move = a[3];
                    float al = alpha;
                    cv.save();
                    if (move > 0 && th.transition == MovieSense.T_SLIDE) cv.translate(move * W, 0);
                    if (move > 0 && th.transition == MovieSense.T_ZOOM) { float z = 1 + 0.25f * move; cv.scale(z, z, W / 2f, H / 2f); al *= 1 - 0.7f * move; }
                    al = Math.max(0, Math.min(1, al));
                    if (it.kind == MovieSense.MAP || it.kind == MovieSense.STATS) {
                        int layer = cv.saveLayerAlpha(0, 0, W, H, Math.round(255 * al));
                        if (it.kind == MovieSense.MAP) MovieDraw.mapCard(cv, W, H, it.info, tf, local / (float) Math.max(1, len), th.accent);
                        else MovieDraw.statsCard(cv, W, H, it.info, tf, local / (float) Math.max(1, len), th.accent);
                        cv.restoreToCount(layer);
                    } else if (it.kind == MovieSense.GRID) {
                        drawGrid(c, cv, W, H, it, i, local, len, grids, p, faces, al);
                    } else if (it.kind == MovieSense.STOP) {
                        List<Bitmap> fr = stops.get(i);
                        if (fr == null) {
                            fr = new ArrayList<>();
                            for (String u : it.parts) { if (fr.size() >= 16) break; try { fr.add(StudioRender.decode(c, Uri.parse(u), Math.min(1_200_000L, (long) W * H))); } catch (Exception ignored) {} }
                            stops.put(i, fr);
                        }
                        if (!fr.isEmpty()) {
                            Bitmap b = fr.get((int) ((local / MovieSense.STOP_FRAME_MS) % fr.size()));
                            float[] r = MovieSense.kenBurns(MovieSense.M_NONE, 0, b.getWidth(), b.getHeight(), W, H);
                            pic.setColorFilter(null);
                            pic.setAlpha(Math.round(255 * al));
                            cv.drawBitmap(b, new Rect(Math.round(r[0]), Math.round(r[1]), Math.round(r[2]), Math.round(r[3])), new RectF(0, 0, W, H), pic);
                        }
                    } else {
                        Bitmap src;
                        Rect sr = null;
                        float[] verts = null;
                        if (it.kind == MovieSense.PHOTO) {
                            src = photos.get(i);
                            if (src == null) {
                                src = photo(c, it, W, H);
                                if (faces != null) { // 🙈 strangers' faces blurred once in this copy
                                    List<float[]> bx = faces.unknown(src);
                                    if (!bx.isEmpty()) { if (!src.isMutable()) { Bitmap m = src.copy(Bitmap.Config.ARGB_8888, true); src.recycle(); src = m; } MovieDraw.blurBoxes(new Canvas(src), src, bx); }
                                }
                                photos.put(i, src);
                                if (it.depth && DepthMap.ready(c)) { // 🎞️ the photo's depth, once
                                    try {
                                        if (dm == null) { dm = new DepthMap(c); dmSize[0] = dm.width(); dmSize[1] = dm.height(); }
                                        depths.put(i, Parallax.smooth(dm.runFull(src), dmSize[0], dmSize[1], 2));
                                    } catch (Throwable ignored) {}
                                }
                            }
                            int m = it.motion == MovieSense.M_AUTO ? MovieSense.autoMotion(i) : it.motion;
                            float prog = local / (float) Math.max(1, len);
                            float[] r = MovieSense.kenBurns(depths.containsKey(i) ? MovieSense.M_IN : m, prog, src.getWidth(), src.getHeight(), W, H);
                            if (reel && !Float.isNaN(it.focusX)) { // 📱 the face kept in the reel
                                float w = r[2] - r[0], cx = it.focusX * src.getWidth();
                                float l = Math.max(0, Math.min(src.getWidth() - w, cx - w / 2));
                                r[2] = l + w; r[0] = l;
                            }
                            sr = new Rect(Math.round(r[0]), Math.round(r[1]), Math.round(r[2]), Math.round(r[3]));
                            float[] d = depths.get(i);
                            if (d != null) {
                                float scale = W / (float) Math.max(1, sr.width());
                                float x0 = -sr.left * scale, y0 = -sr.top * scale;
                                float amp = 0.035f * W * (2 * prog - 1);
                                verts = Parallax.verts(d, dmSize[0], dmSize[1], 24, 16, x0, y0, x0 + src.getWidth() * scale, y0 + src.getHeight() * scale,
                                        amp, 0, Parallax.focus(d, dmSize[0], dmSize[1]), 1.04f);
                            }
                        } else {
                            ClipReader rd = readers.get(i);
                            if (rd == null) {
                                try { rd = new ClipReader(c, Uri.parse(it.uri), it.inMs * 1000, W, H); }
                                catch (IOException e) { throw new IllegalStateException("క్లిప్ " + (i + 1) + " చదవలేకపోయాను" + ("hdr".equals(e.getMessage()) ? " (10-bit HDR వీడియో: ఇంకా పని చేయదు)" : "")); }
                                if (follow.containsKey(i)) { Object[] f = follow.get(i); rd.follow((long[]) f[0], (float[]) f[1]); }
                                else if (steady.containsKey(i)) rd.steady(steady.get(i));
                                readers.put(i, rd);
                            }
                            long srcMs = it.ramp.isEmpty() ? it.inMs + local : AutoSense.rampSrc(it.ramp, local);
                            if (it.cine != null && !cineBase.containsKey(i)) { // 🌀 the still picture, once
                                cineBase.put(i, rd.at(it.inMs * 1000).copy(Bitmap.Config.ARGB_8888, false));
                                cineMask.put(i, MovieDraw.softMask(W, H, it.cine));
                            }
                            src = rd.at(srcMs * 1000);
                            mainClip = it;
                            mainSrc = srcMs;
                        }
                        ColorMatrixColorFilter cf = filters.get(i);
                        if (cf == null) { cf = filter(p, th, src, refCol); filters.put(i, cf); }
                        pic.setColorFilter(cf);
                        if (it.horizon != 0) { float s = MovieSense.coverScale(it.horizon, W, H); cv.rotate(-it.horizon, W / 2f, H / 2f); cv.scale(s, s, W / 2f, H / 2f); }
                        pic.setAlpha(Math.round(255 * al));
                        if (verts != null) cv.drawBitmapMesh(src, 24, 16, verts, 0, null, 0, pic);
                        else if (it.cine != null && cineBase.containsKey(i)) {
                            cv.drawBitmap(cineBase.get(i), null, new RectF(0, 0, W, H), pic);
                            int layer = cv.saveLayer(0, 0, W, H, null);
                            cv.drawBitmap(src, null, new RectF(0, 0, W, H), pic);
                            Paint mk = new Paint();
                            mk.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN));
                            cv.drawBitmap(cineMask.get(i), 0, 0, mk);
                            cv.restoreToCount(layer);
                        } else cv.drawBitmap(src, sr, new RectF(0, 0, W, H), pic);
                        if (faces != null && it.kind == MovieSense.CLIP) { // 🙈 a clip: looked at twice a second, the boxes held between
                            Integer last = blurAt.get(i);
                            if (last == null || k - last >= FPS / 2) { blur.put(i, faces.unknown(src)); blurAt.put(i, k); }
                        }
                    }
                    cv.restore();
                    if (faces != null && it.kind == MovieSense.CLIP && blur.get(i) != null) MovieDraw.blurBoxes(cv, frame, blur.get(i));
                    // words: subtitles first (when one is on now), else the caption (popping on the beat when chosen)
                    String sub = subAt(it, local);
                    if (sub != null) MovieDraw.subtitle(cv, W, H, sub, tf, al);
                    else if (it.caption != null && !it.caption.trim().isEmpty()) {
                        if (p.kinetic) {
                            long[] at = kin.get(i);
                            if (at == null) { at = AutoSense.wordTimes(it.caption.trim().split("\\s+").length, starts[i], starts[i] + len, p.beats); kin.put(i, at); }
                            MovieDraw.kinetic(cv, W, H, it.caption.trim(), at, t, tf, MovieSense.textAlpha(local, len) * al);
                        } else caption(cv, W, H, it.caption.trim(), tf, MovieSense.textAlpha(local, len) * al);
                    }
                    if (local + 1000 / FPS >= len) { // (this item is over: free it)
                        Bitmap b = photos.remove(i);
                        if (b != null) b.recycle();
                        ClipReader r = readers.remove(i);
                        if (r != null) r.close();
                        Bitmap cb = cineBase.remove(i);
                        if (cb != null) cb.recycle();
                        Bitmap cm = cineMask.remove(i);
                        if (cm != null) cm.recycle();
                        List<Bitmap> sf = stops.remove(i);
                        if (sf != null) for (Bitmap x : sf) x.recycle();
                        freeGrid(grids.remove(i));
                        depths.remove(i);
                    }
                }
                if (route != null && mainClip != null && mainClip.takenAt > 0) { // 🏍️ speed + where on the route
                    long abs = mainClip.takenAt + mainSrc;
                    if (abs >= tripA - 300_000 && abs <= tripB + 300_000) MovieDraw.dash(cv, W, H, AutoSense.speedAt(tripTs, tripKmh, abs), route, AutoSense.along(tripTs, tripA, tripB, abs), tf);
                }
                if (p.title != null && !p.title.trim().isEmpty() && t < MovieSense.TITLE_MS) title(cv, W, H, p.title.trim(), th, tf, MovieSense.textAlpha(t, MovieSense.TITLE_MS));
                if (p.letterbox) MovieDraw.letterbox(cv, W, H);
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
            for (Bitmap b : cineBase.values()) b.recycle();
            for (Bitmap b : cineMask.values()) b.recycle();
            for (List<Bitmap> l : stops.values()) for (Bitmap b : l) b.recycle();
            for (Object[] g : grids.values()) freeGrid(g);
            if (dm != null) try { dm.close(); } catch (Exception ignored) {}
            if (faces != null) faces.close();
            if (out != null) out.abandon();
            try { if (pfd != null) pfd.close(); } catch (Exception ignored) {}
            try { if (raf != null) raf.close(); } catch (Exception ignored) {}
            if (res.uri != null) {
                if (ok) ProCam.finish(c, res.uri);
                else try { c.getContentResolver().delete(res.uri, null, null); } catch (Exception ignored) {}
            }
        }
    }

    /** ✍️ The subtitle on at local (ms in the item), or null. */
    static String subAt(MovieSense.Item it, long local) {
        for (String s : it.subs) {
            String[] f = s.split("\\|", 3);
            if (f.length < 3) continue;
            try { if (local >= Long.parseLong(f[0]) && local < Long.parseLong(f[1])) return f[2]; } catch (Exception ignored) {}
        }
        return null;
    }

    /** 🔲 2–4 shots at once: photos with a slow zoom, clips playing in their tiles. state = {Bitmap[] or ClipReader per tile}. */
    private static void drawGrid(Context c, Canvas cv, int W, int H, MovieSense.Item it, int i, long local, long len, Map<Integer, Object[]> grids,
                                 MovieSense.Project p, MovieLook.Faces faces, float al) throws IOException {
        int n = Math.min(4, it.parts.size());
        if (n == 0) return;
        double[][] cells = StudioFx.collage(StudioFx.collageFor(n));
        Object[] st = grids.get(i);
        if (st == null) { st = new Object[n]; grids.put(i, st); }
        float gap = Math.min(W, H) * 0.012f;
        Paint pic = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        pic.setAlpha(Math.round(255 * al));
        float prog = local / (float) Math.max(1, len);
        for (int k = 0; k < n; k++) {
            String[] tl = MovieSense.tile(it.parts.get(k));
            if (tl == null) continue;
            RectF box = new RectF((float) cells[k][0] * W + gap, (float) cells[k][1] * H + gap, (float) cells[k][2] * W - gap, (float) cells[k][3] * H - gap);
            int bw = Math.max(16, Math.round(box.width())) & ~1, bh = Math.max(16, Math.round(box.height())) & ~1;
            if ("1".equals(tl[0])) {
                ClipReader rd = st[k] instanceof ClipReader ? (ClipReader) st[k] : null;
                long in = Long.parseLong(tl[2]), outMs = Long.parseLong(tl[3]);
                if (rd == null) { rd = new ClipReader(c, Uri.parse(tl[1]), in * 1000, bw, bh); st[k] = rd; }
                Bitmap b = rd.at(Math.min(outMs, in + local) * 1000);
                cv.drawBitmap(b, null, box, pic);
            } else {
                Bitmap b = st[k] instanceof Bitmap ? (Bitmap) st[k] : null;
                if (b == null) {
                    b = StudioRender.decode(c, Uri.parse(tl[1]), Math.max(300_000L, (long) (bw * (double) bh * 1.6)));
                    if (faces != null) {
                        List<float[]> bx = faces.unknown(b);
                        if (!bx.isEmpty()) { if (!b.isMutable()) { Bitmap m = b.copy(Bitmap.Config.ARGB_8888, true); b.recycle(); b = m; } MovieDraw.blurBoxes(new Canvas(b), b, bx); }
                    }
                    st[k] = b;
                }
                float[] r = MovieSense.kenBurns(k % 2 == 0 ? MovieSense.M_IN : MovieSense.M_OUT, prog, b.getWidth(), b.getHeight(), bw, bh);
                cv.drawBitmap(b, new Rect(Math.round(r[0]), Math.round(r[1]), Math.round(r[2]), Math.round(r[3])), box, pic);
            }
        }
    }

    private static void freeGrid(Object[] st) {
        if (st == null) return;
        for (Object o : st) {
            if (o instanceof ClipReader) try { ((ClipReader) o).close(); } catch (Exception ignored) {}
            else if (o instanceof Bitmap) ((Bitmap) o).recycle();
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

    /** The colour for one item: the look (his, else the theme's), 🎨 one look when chosen, and, when on, the light set from its own picture. */
    private static ColorMatrixColorFilter filter(MovieSense.Project p, MovieSense.Theme th, Bitmap b, float[][] refCol) {
        float[] m = MovieSense.look(p.look > 0 ? p.look : th.look);
        if (p.match && b != null) { // 🎨 one look: each picture's colours moved toward the first one's
            float[] st = MovieLook.colours(b);
            if (refCol[0] == null) refCol[0] = st;
            else m = MovieSense.concat(m, AutoSense.matchMatrix(new float[]{st[0], st[1], st[2]}, new float[]{st[3], st[4], st[5]},
                    new float[]{refCol[0][0], refCol[0][1], refCol[0][2]}, new float[]{refCol[0][3], refCol[0][4], refCol[0][5]}, 0.8f));
        }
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
