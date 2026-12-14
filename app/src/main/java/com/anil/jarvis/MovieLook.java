package com.anil.jarvis;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.net.Uri;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.face.Face;
import com.google.mlkit.vision.face.FaceDetection;
import com.google.mlkit.vision.face.FaceDetector;
import com.google.mlkit.vision.face.FaceDetectorOptions;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 🪄 ఆటో వీడియో (14 Dec): what the phone looks at before / while making a video — 📱 where the person is in a clip (to
 * keep them in a reel), 🙈 faces that are not people he introduced (blurred), 🎨 a picture's colours (one look). On the
 * phone only; nothing leaves it, nobody is named.
 */
final class MovieLook {
    private MovieLook() {}

    /** 📱 {pts…, cx…}: the person's place across (0..1) in [inUs, outUs], ~8 looks a second, smoothed; null when nobody. */
    static Object[] followPath(Context c, Uri u, long inUs, long outUs, VideoIn.Stop stop) throws Exception {
        if (!PoseSee.available(c)) return null;
        VideoIn v = new VideoIn(c, u);
        if (v.hdr) return null;
        final int Wu = v.uprightW(), Hu = v.uprightH();
        final int step = Math.max(1, Math.round(v.fps / 8f));
        float ks = 256f / Math.max(Wu, Hu);
        final int sw = Math.max(16, Math.round(Wu * ks)), sh = Math.max(16, Math.round(Hu * ks));
        final Bitmap small = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
        final int[] sbuf = new int[sw * sh];
        final List<Long> pts = new ArrayList<>();
        final List<Float> cxs = new ArrayList<>();
        final int[] seen = {0};
        try (PoseSee pose = new PoseSee(c)) {
            v.run((i, t, f) -> {
                if (t < inUs) return true;
                if (outUs > 0 && t > outUs) return false;
                float cx = Float.NaN;
                if (i % step == 0) {
                    f.upright(0, 0, Wu, Hu, small, sbuf);
                    List<ShotSense.Body> bs = pose.bodies(small);
                    if (!bs.isEmpty()) { cx = Math.max(0, Math.min(1, bs.get(0).cx())); seen[0]++; }
                }
                pts.add(t);
                cxs.add(cx);
                return true;
            }, stop);
        } finally {
            small.recycle();
        }
        if (seen[0] == 0) return null;
        int n = pts.size();
        long[] p = new long[n];
        float[] x = new float[n];
        for (int i = 0; i < n; i++) { p[i] = pts.get(i); x[i] = cxs.get(i); }
        int rad = Math.max(3, Math.round(v.fps * 0.8f));
        x = ProExtras.smooth(ProExtras.fillGaps(x, 0.5f), rad);
        return new Object[]{p, x};
    }

    /**
     * 3 · A clip's moments, 4 looks a second over its first maxMs: {motion[], shake[], faces[] (NaN between looks),
     * samples a second}. Faces / smiles are looked at once a second (fast detector); nobody is named.
     */
    static Object[] moments(Context c, Uri u, long maxMs, VideoIn.Stop stop) throws Exception {
        VideoIn v = new VideoIn(c, u);
        if (v.hdr) return null;
        final int gw = v.w >= v.h ? 64 : 36, gh = v.w >= v.h ? 36 : 64;
        final int Wu = v.uprightW(), Hu = v.uprightH();
        float ks = 320f / Math.max(Wu, Hu);
        final int sw = Math.max(16, Math.round(Wu * ks)), sh = Math.max(16, Math.round(Hu * ks));
        final Bitmap small = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
        final int[] sbuf = new int[sw * sh];
        final List<float[]> rows = new ArrayList<>();
        final float[][] prev = {null};
        final long[] lastSlot = {-1};
        FaceDetector det = FaceDetection.getClient(new FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL).setMinFaceSize(0.08f).build());
        try {
            v.run((i, t, f) -> {
                if (maxMs > 0 && t > maxMs * 1000) return false;
                long slot = t / 250_000;
                if (slot <= lastSlot[0]) return true;
                lastSlot[0] = slot;
                float[] g = f.gray(gw, gh);
                float motion = 0, shake = 0;
                if (prev[0] != null) {
                    float[] d = ProExtras.shift(prev[0], g, gw, gh, 4);
                    shake = (float) Math.hypot(d[0], d[1]);
                    motion = ProExtras.diff(prev[0], g);
                }
                prev[0] = g;
                float face = Float.NaN;
                if (rows.size() % 4 == 0) {
                    face = 0;
                    try {
                        f.upright(0, 0, Wu, Hu, small, sbuf);
                        List<Face> fs = Tasks.await(det.process(InputImage.fromBitmap(small, 0)), 5, TimeUnit.SECONDS);
                        for (Face x : fs) { Float sm = x.getSmilingProbability(); face = Math.max(face, 0.5f + 0.5f * (sm == null ? 0 : sm)); }
                    } catch (Exception ignored) {}
                }
                rows.add(new float[]{motion, shake, face});
                return true;
            }, stop);
        } finally {
            small.recycle();
            try { det.close(); } catch (Exception ignored) {}
        }
        int n = rows.size();
        if (n < 2) return null;
        float[] m = new float[n], k = new float[n], fc = new float[n];
        for (int i = 0; i < n; i++) { float[] r = rows.get(i); m[i] = r[0]; k[i] = r[1]; fc[i] = r[2]; }
        return new Object[]{m, k, fc, 4f};
    }

    /** 7 · A video's cutting pace: its average shot length (ms) from its first 3 minutes (the cuts only; nothing else is copied). */
    static long cutPace(Context c, Uri u, VideoIn.Stop stop) throws Exception {
        VideoIn v = new VideoIn(c, u);
        if (v.hdr) throw new java.io.IOException("hdr");
        final int gw = v.w >= v.h ? 96 : 54, gh = v.w >= v.h ? 54 : 96;
        final int step = Math.max(1, Math.round(v.fps / 6f));
        final float fpsS = v.fps / step;
        final List<float[]> rows = new ArrayList<>();
        final float[][] prev = {null};
        v.run((i, pts, f) -> {
            if (i % step != 0) return true;
            float[] g = f.gray(gw, gh);
            if (prev[0] == null) rows.add(new float[]{0, 0, 1, 0});
            else {
                float[] sh = ProExtras.shift(prev[0], g, gw, gh, 6);
                float[] d = ProExtras.upright(sh[0], sh[1], v.rotation);
                rows.add(new float[]{d[0], d[1], ProExtras.zoom(prev[0], g, gw, gh), ProExtras.diff(prev[0], g)});
            }
            prev[0] = g;
            return rows.size() < 6 * 180;
        }, stop);
        int n = rows.size();
        if (n < 4) throw new IllegalStateException("short");
        float[] dx = new float[n], dy = new float[n], zz = new float[n], df = new float[n];
        for (int i = 0; i < n; i++) { float[] r = rows.get(i); dx[i] = r[0]; dy[i] = r[1]; zz[i] = r[2]; df[i] = r[3]; }
        List<ProExtras.Shot> shots = ProExtras.shots(dx, dy, zz, df, fpsS, v.rotation % 180 == 0 ? gw : gh);
        float sum = 0;
        for (ProExtras.Shot x : shots) sum += x.seconds;
        return shots.isEmpty() ? 3000 : Math.max(500, Math.min(8000, Math.round(sum / shots.size() * 1000)));
    }

    /** 📱 Where the main face / person is across a photo (0..1), NaN when none. */
    static float focusX(Bitmap b) {
        try {
            List<float[]> fs = StudioSee.faces(b);
            if (fs.isEmpty()) return Float.NaN;
            float best = 0, cx = Float.NaN;
            for (float[] f : fs) { float a = (f[2] - f[0]) * (f[3] - f[1]); if (a > best) { best = a; cx = (f[0] + f[2]) / 2; } }
            return cx;
        } catch (Throwable t) { return Float.NaN; }
    }

    /** 🎨 A picture's {meanR, meanG, meanB, sdR, sdG, sdB} from a small copy. */
    static float[] colours(Bitmap b) {
        if (b == null) return null;
        int sw = 48, sh = Math.max(8, Math.round(48f * b.getHeight() / Math.max(1, b.getWidth())));
        Bitmap s = Bitmap.createScaledBitmap(b, sw, sh, true);
        int[] px = new int[sw * sh];
        s.getPixels(px, 0, sw, 0, 0, sw, sh);
        if (s != b) s.recycle();
        return AutoSense.stats(px);
    }

    /** 🙈 Faces that are not people he introduced (fast detector; FaceNet when it is on the phone). */
    static final class Faces implements AutoCloseable {
        private final FaceDetector det;
        private FaceNet net;
        private final List<People.Person> people;
        final boolean knowsPeople;

        Faces(Context c) {
            det = FaceDetection.getClient(new FaceDetectorOptions.Builder()
                    .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST).setMinFaceSize(0.05f).build());
            people = People.all(c);
            FaceNet n = null;
            if (!people.isEmpty() && FaceNet.ready(c)) try { n = new FaceNet(c); } catch (Throwable ignored) {}
            net = n;
            knowsPeople = net != null;
        }

        /** Boxes (0..1, a little bigger than the face) of the faces to blur in b. */
        List<float[]> unknown(Bitmap b) {
            List<float[]> out = new ArrayList<>();
            List<Face> fs;
            try { fs = Tasks.await(det.process(InputImage.fromBitmap(b, 0)), 8, TimeUnit.SECONDS); } catch (Exception e) { return out; }
            int W = b.getWidth(), H = b.getHeight();
            for (Face f : fs) {
                Rect r = f.getBoundingBox();
                if (net != null && Math.min(r.width(), r.height()) >= 40) {
                    Bitmap face = FacePhotos.crop(b, r);
                    if (face != null) {
                        try {
                            People.Match m = People.match(people, net.embed(face));
                            if (m.name != null) continue; // (someone he introduced: stays clear)
                        } catch (Throwable ignored) {
                        } finally { face.recycle(); }
                    }
                }
                float pad = r.width() * 0.2f;
                out.add(new float[]{Math.max(0, (r.left - pad) / W), Math.max(0, (r.top - pad * 1.4f) / H), Math.min(1, (r.right + pad) / W), Math.min(1, (r.bottom + pad) / H)});
            }
            return out;
        }

        @Override public void close() {
            try { det.close(); } catch (Exception ignored) {}
            if (net != null) try { net.close(); } catch (Throwable ignored) {}
            net = null;
        }
    }
}
