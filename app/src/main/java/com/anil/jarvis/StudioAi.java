package com.anil.jarvis;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 📱 The on-phone "AI" maths of the studio (camera + studio build 4, 4 Dec 2026; ₹0, nothing leaves the phone), pure
 * Java (desk-tested): 🌫️ portrait blur after the shot (the background blurred without the person's colours leaking
 * into it; with the depth model, farther things more), 🔍 2× bigger (Catmull-Rom, row by row: little memory),
 * 🧠 advice when a photo opens, 😊 a light, natural skin smoothing (never on passport photos).
 */
final class StudioAi {
    private StudioAi() {}

    static int clamp(int v) { return v < 0 ? 0 : v > 255 ? 255 : v; }
    static float clampf(float v, float lo, float hi) { return v < lo ? lo : v > hi ? hi : v; }

    // ================================================================ 🌫️ portrait blur

    /** Box blur of radius r (edges held), in a new array. */
    static float[] boxBlur(float[] a, int w, int h, int r) {
        float[] t = new float[w * h], o = new float[w * h];
        if (r < 1) { System.arraycopy(a, 0, o, 0, a.length); return o; }
        float n = 2 * r + 1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            float s = 0;
            for (int k = -r; k <= r; k++) s += a[row + Math.max(0, Math.min(w - 1, k))];
            for (int x = 0; x < w; x++) {
                t[row + x] = s / n;
                s += a[row + Math.min(w - 1, x + r + 1)] - a[row + Math.max(0, x - r)];
            }
        }
        for (int x = 0; x < w; x++) {
            float s = 0;
            for (int k = -r; k <= r; k++) s += t[Math.max(0, Math.min(h - 1, k)) * w + x];
            for (int y = 0; y < h; y++) {
                o[y * w + x] = s / n;
                s += t[Math.min(h - 1, y + r + 1) * w + x] - t[Math.max(0, y - r) * w + x];
            }
        }
        return o;
    }

    /** Three box passes ≈ a soft round blur. */
    static float[] blur3(float[] a, int w, int h, int r) {
        int r1 = Math.max(1, Math.round(r * 0.58f));
        return boxBlur(boxBlur(boxBlur(a, w, h, r1), w, h, r1), w, h, r1);
    }

    /**
     * The background blurred from the background only: each colour counted by its weight (0 = the person / thing kept
     * sharp, 1 = background), so the person's colours do not spread a halo into the blur. Returns ARGB w × h.
     */
    static int[] blurBackground(int[] px, float[] wgt, int w, int h, int r) {
        int n = w * h;
        float[] cr = new float[n], cg = new float[n], cb = new float[n], pr = new float[n], pg = new float[n], pb = new float[n];
        for (int i = 0; i < n; i++) {
            int c = px[i];
            float k = wgt[i];
            pr[i] = ((c >> 16) & 255); pg[i] = ((c >> 8) & 255); pb[i] = (c & 255);
            cr[i] = pr[i] * k; cg[i] = pg[i] * k; cb[i] = pb[i] * k;
        }
        float[] den = blur3(wgt, w, h, r);
        cr = blur3(cr, w, h, r); cg = blur3(cg, w, h, r); cb = blur3(cb, w, h, r);
        float[] qr = null, qg = null, qb = null;
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            float d = den[i];
            if (d > 0.02f) { out[i] = 0xFF000000 | (clamp(Math.round(cr[i] / d)) << 16) | (clamp(Math.round(cg[i] / d)) << 8) | clamp(Math.round(cb[i] / d)); continue; }
            if (qr == null) { qr = blur3(pr, w, h, r); qg = blur3(pg, w, h, r); qb = blur3(pb, w, h, r); }
            out[i] = 0xFF000000 | (clamp(Math.round(qr[i])) << 16) | (clamp(Math.round(qg[i])) << 8) | clamp(Math.round(qb[i])); // (deep inside the person: a plain blur)
        }
        return out;
    }

    /** The kept thing's depth (the middle of its depths), −1 when nothing is kept. */
    static float subjectDepth(float[] depth, float[] keep) {
        int k = 0;
        float[] v = new float[depth.length];
        for (int i = 0; i < depth.length; i++) if (keep[i] > 0.6f) v[k++] = depth[i];
        if (k == 0) return -1;
        Arrays.sort(v, 0, k);
        return v[k / 2];
    }

    /** How much blur a point gets for its depth difference from the kept thing (0..1). */
    static float depthAmount(float d, float subject) {
        if (subject < 0) return 1;
        return clampf((Math.abs(d - subject) - 0.04f) / 0.30f, 0, 1);
    }

    static int mix(int a, int b, float t) {
        if (t <= 0) return a;
        if (t >= 1) return (a & 0xFF000000) | (b & 0xFFFFFF);
        int r = Math.round(((a >> 16) & 255) + (((b >> 16) & 255) - ((a >> 16) & 255)) * t);
        int g = Math.round(((a >> 8) & 255) + (((b >> 8) & 255) - ((a >> 8) & 255)) * t);
        int bl = Math.round((a & 255) + ((b & 255) - (a & 255)) * t);
        return (a & 0xFF000000) | (clamp(r) << 16) | (clamp(g) << 8) | clamp(bl);
    }

    /** A point between pixels (edges held). */
    static int sample(int[] px, int w, int h, float x, float y) {
        x = clampf(x, 0, w - 1); y = clampf(y, 0, h - 1);
        int x0 = (int) x, y0 = (int) y, x1 = Math.min(w - 1, x0 + 1), y1 = Math.min(h - 1, y0 + 1);
        float fx = x - x0, fy = y - y0;
        return mix(mix(px[y0 * w + x0], px[y0 * w + x1], fx), mix(px[y1 * w + x0], px[y1 * w + x1], fx), fy);
    }

    static float sample(float[] a, int w, int h, float x, float y) {
        x = clampf(x, 0, w - 1); y = clampf(y, 0, h - 1);
        int x0 = (int) x, y0 = (int) y, x1 = Math.min(w - 1, x0 + 1), y1 = Math.min(h - 1, y0 + 1);
        float fx = x - x0, fy = y - y0;
        float t = a[y0 * w + x0] + (a[y0 * w + x1] - a[y0 * w + x0]) * fx, b = a[y1 * w + x0] + (a[y1 * w + x1] - a[y1 * w + x0]) * fx;
        return t + (b - t) * fy;
    }

    /** The blur radius in picture pixels for a strength 0..100 (up to ~2.2 % of the long side). */
    static float blurRadius(float strength, int w, int h) { return Math.max(1.5f, clampf(strength, 0, 100) / 100f * 0.022f * Math.max(w, h)); }

    // ================================================================ 🔍 2× bigger

    /** How much bigger the save can be made (up to 2×, the result ≤ max pixels); 1 = not worth it (< 1.2×). */
    static double upFactor(int w, int h, long max) {
        double f = Math.min(2.0, Math.sqrt(max / Math.max(1.0, (double) w * h)));
        return f < 1.2 ? 1 : f;
    }

    /** Catmull-Rom resizing, row by row (rows asked in order: only 4 source rows are kept, already made wide). */
    static final class Resizer {
        private final int[] src;
        private final int w, h, nw, nh;
        private final int[] xi;
        private final float[] xw;
        private final int[][] cache = new int[4][];
        private final int[] cacheRow = {-9, -9, -9, -9};

        Resizer(int[] src, int w, int h, int nw, int nh) {
            this.src = src; this.w = w; this.h = h; this.nw = nw; this.nh = nh;
            xi = new int[nw];
            xw = new float[nw * 4];
            for (int x = 0; x < nw; x++) {
                float sx = (x + 0.5f) * w / (float) nw - 0.5f;
                int i = (int) Math.floor(sx);
                xi[x] = i;
                weights(sx - i, xw, x * 4);
            }
        }

        static void weights(float t, float[] out, int at) {
            float t2 = t * t, t3 = t2 * t;
            out[at] = -0.5f * t3 + t2 - 0.5f * t;
            out[at + 1] = 1.5f * t3 - 2.5f * t2 + 1;
            out[at + 2] = -1.5f * t3 + 2f * t2 + 0.5f * t;
            out[at + 3] = 0.5f * t3 - 0.5f * t2;
        }

        /** Source row y made nw wide: r, g, b (×16, kept as ints). */
        private int[] wide(int y) {
            y = Math.max(0, Math.min(h - 1, y));
            int slot = y & 3;
            if (cacheRow[slot] == y) return cache[slot];
            int[] o = cache[slot] == null ? new int[nw * 3] : cache[slot];
            int row = y * w;
            for (int x = 0; x < nw; x++) {
                float r = 0, g = 0, b = 0;
                int base = xi[x] - 1;
                for (int k = 0; k < 4; k++) {
                    int c = src[row + Math.max(0, Math.min(w - 1, base + k))];
                    float wt = xw[x * 4 + k];
                    r += ((c >> 16) & 255) * wt; g += ((c >> 8) & 255) * wt; b += (c & 255) * wt;
                }
                o[x * 3] = Math.round(r * 16); o[x * 3 + 1] = Math.round(g * 16); o[x * 3 + 2] = Math.round(b * 16);
            }
            cache[slot] = o;
            cacheRow[slot] = y;
            return o;
        }

        /** Output rows y0 … y1−1 into out (nw × (y1 − y0)). */
        void rows(int y0, int y1, int[] out) {
            float[] yw = new float[4];
            for (int y = y0; y < y1; y++) {
                float sy = (y + 0.5f) * h / (float) nh - 0.5f;
                int iy = (int) Math.floor(sy);
                weights(sy - iy, yw, 0);
                int[] a = wide(iy - 1), b = wide(iy), c = wide(iy + 1), d = wide(iy + 2);
                int o = (y - y0) * nw;
                for (int x = 0; x < nw; x++) {
                    int k = x * 3;
                    float r = a[k] * yw[0] + b[k] * yw[1] + c[k] * yw[2] + d[k] * yw[3];
                    float g = a[k + 1] * yw[0] + b[k + 1] * yw[1] + c[k + 1] * yw[2] + d[k + 1] * yw[3];
                    float bl = a[k + 2] * yw[0] + b[k + 2] * yw[1] + c[k + 2] * yw[2] + d[k + 2] * yw[3];
                    out[o + x] = 0xFF000000 | (clamp(Math.round(r / 16)) << 16) | (clamp(Math.round(g / 16)) << 8) | clamp(Math.round(bl / 16));
                }
            }
        }
    }

    // ================================================================ 🧠 advice when a photo opens

    static final class Advice {
        final String id, text;
        Advice(String id, String text) { this.id = id; this.text = text; }
    }

    /** What the photo needs, from its own numbers (✨'s measurements, the level finder, its size). Most useful first. */
    static List<Advice> advice(StudioFx.Fix f, double deg, int origW, int origH) {
        List<Advice> a = new ArrayList<>();
        if (f.meanY < 0.30f) a.add(new Advice("dark", "చీకటిగా ఉంది"));
        else if (f.meanY > 0.74f) a.add(new Advice("bright", "వెలుగు ఎక్కువై తెల్లబారింది"));
        if (Math.abs(deg) >= 0.7) a.add(new Advice("tilt", String.format(Locale.ROOT, "%.1f° వంకరగా ఉంది", Math.abs(deg))));
        if (f.spread < 0.55f) a.add(new Advice("flat", "మసకబారినట్టు ఉంది (కాంట్రాస్ట్ తక్కువ)"));
        if (f.noise > 2.6f) a.add(new Advice("noise", "గింజలు (నాయిస్) ఉన్నాయి"));
        if (f.sharpness < 7f) a.add(new Advice("soft", "కొంచెం మసకగా (బ్లర్) ఉంది"));
        if (Math.abs(f.cast) > 0.07f && f.sat < 0.35f) a.add(new Advice("cast", f.cast > 0 ? "నీలి రంగు ఎక్కువగా ఉంది" : "పసుపు / ఎరుపు రంగు ఎక్కువగా ఉంది"));
        if (origW > 0 && origH > 0 && Math.max(origW, origH) < 1600) a.add(new Advice("small", "చిన్న ఫోటో (" + origW + " × " + origH + ")"));
        return a;
    }

    // ================================================================ 😊 a light, natural touch-up

    /**
     * Skin smoothed along its own edges (guided filter on each colour: blemishes and grain soften, eyes / lips / edges
     * stay) and lifted a little, only where mask > 0. amount 0..1 (the screen gives at most 0.65: never plastic).
     */
    static void smoothSkin(int[] px, int w, int h, float[] mask, float amount, int r) {
        int n = w * h;
        if (amount <= 0.01f || n == 0) return;
        float[][] ch = new float[3][n];
        for (int i = 0; i < n; i++) { int c = px[i]; ch[0][i] = ((c >> 16) & 255) / 255f; ch[1][i] = ((c >> 8) & 255) / 255f; ch[2][i] = (c & 255) / 255f; }
        float[][] q = new float[3][];
        for (int k = 0; k < 3; k++) q[k] = StudioFx.guided(ch[k], ch[k], w, h, Math.max(1, r), 0.0025f);
        for (int i = 0; i < n; i++) {
            float m = mask[i] * amount;
            if (m <= 0.002f) continue;
            int[] v = new int[3];
            for (int k = 0; k < 3; k++) {
                float s = ch[k][i] + (q[k][i] - ch[k][i]) * m;
                s += m * 0.05f * (1 - s); // (a little fill light)
                v[k] = clamp(Math.round(s * 255));
            }
            px[i] = (px[i] & 0xFF000000) | (v[0] << 16) | (v[1] << 8) | v[2];
        }
    }

    /** The smoothing window for a face this wide (pixels). */
    static int skinRadius(float faceWidth) { return Math.max(2, Math.min(24, Math.round(faceWidth / 28f))); }
}
