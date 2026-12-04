package com.anil.jarvis;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntUnaryOperator;
import java.util.regex.Pattern;

/**
 * 📸 The photo studio's maths (camera + studio build 2, 4 Dec 2026). Pure Java on ARGB int pixels, tested on the desk:
 * turning / straightening / cutting (one affine for any size), light / contrast / colour / warmth, our own colour looks,
 * ✨ one-touch fix numbers, sharpening (a little blur fix), grain cleaning, 🙈 privacy blur / pixels / black bar, the
 * 📐 picture's tilt, a cut-out edge made neat (guided filter), 🪪 passport cutting and its checks, 🖨️ real-size sheet
 * layout, ✍️ signature cleaning, collage cells, "is this a document?" (IDs / certificates / bills are not edited),
 * number plates / addresses in read text, and the studio's ₹0 voice words. Nothing here touches a face's shape:
 * the passport path only cuts, sizes, evens the light and whitens the background.
 */
final class StudioFx {
    private StudioFx() {}

    static int clamp(int v) { return v < 0 ? 0 : v > 255 ? 255 : v; }

    static float clampf(float v, float lo, float hi) { return v < lo ? lo : v > hi ? hi : v; }

    static int luma(int c) { return (((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 150 + (c & 255) * 29) >> 8; }

    // ================================================================ geometry

    /** Straightening by deg: how much bigger the turned picture must be to cover the whole frame (no empty corners). */
    static double coverZoom(double w, double h, double deg) {
        double a = Math.toRadians(Math.abs(deg)), c = Math.cos(a), s = Math.sin(a);
        return Math.max((w * c + h * s) / w, (w * s + h * c) / h);
    }

    /** The frame after quarter turns (w, h swap on 90 / 270). */
    static int[] turned(int W, int H, int rot90) { return ((rot90 / 90) & 1) == 1 ? new int[]{H, W} : new int[]{W, H}; }

    /**
     * Source pixels → output pixels: {a, b, c, d, e, f, outW, outH} with x' = a·x + b·y + c, y' = d·x + e·y + f
     * (Android Matrix values in the same order). rot90 0/90/180/270 clockwise, flip = mirror left-right first,
     * deg = straighten (clockwise +), crop = {l, t, r, b} 0..1 of the turned frame.
     */
    static double[] geometry(int W, int H, int rot90, boolean flip, double deg, double[] crop) {
        int[] t = turned(W, H, rot90);
        double Wt = t[0], Ht = t[1];
        double z = coverZoom(Wt, Ht, deg);
        double[] m = {1, 0, -W / 2.0, 0, 1, -H / 2.0};
        if (flip) m = mul(new double[]{-1, 0, 0, 0, 1, 0}, m);
        double a = Math.toRadians(rot90 + deg), c = Math.cos(a), s = Math.sin(a);
        m = mul(new double[]{c * z, -s * z, 0, s * z, c * z, 0}, m);
        double l = crop == null ? 0 : crop[0], tp = crop == null ? 0 : crop[1], r = crop == null ? 1 : crop[2], b = crop == null ? 1 : crop[3];
        m = mul(new double[]{1, 0, Wt / 2.0 - l * Wt, 0, 1, Ht / 2.0 - tp * Ht}, m);
        int ow = Math.max(1, (int) Math.round((r - l) * Wt)), oh = Math.max(1, (int) Math.round((b - tp) * Ht));
        return new double[]{m[0], m[1], m[2], m[3], m[4], m[5], ow, oh};
    }

    /** a then b (b applied first). */
    static double[] mul(double[] a, double[] b) {
        return new double[]{
                a[0] * b[0] + a[1] * b[3], a[0] * b[1] + a[1] * b[4], a[0] * b[2] + a[1] * b[5] + a[2],
                a[3] * b[0] + a[4] * b[3], a[3] * b[1] + a[4] * b[4], a[3] * b[2] + a[4] * b[5] + a[5]};
    }

    static double[] map(double[] g, double x, double y) { return new double[]{g[0] * x + g[1] * y + g[2], g[3] * x + g[4] * y + g[5]}; }

    /** The opposite way (output → source). */
    static double[] invert(double[] g) {
        double det = g[0] * g[4] - g[1] * g[3];
        if (Math.abs(det) < 1e-12) return new double[]{1, 0, 0, 0, 1, 0};
        double ia = g[4] / det, ib = -g[1] / det, id = -g[3] / det, ie = g[0] / det;
        return new double[]{ia, ib, -(ia * g[2] + ib * g[5]), id, ie, -(id * g[2] + ie * g[5])};
    }

    /** The biggest middle cut of w×h with the shape aw:ah, as {l, t, r, b} 0..1. */
    static double[] aspectCrop(double w, double h, double aw, double ah) {
        if (aw <= 0 || ah <= 0) return new double[]{0, 0, 1, 1};
        double want = aw / ah, have = w / h;
        if (have > want) { double k = want / have; return new double[]{(1 - k) / 2, 0, (1 + k) / 2, 1}; }
        double k = have / want;
        return new double[]{0, (1 - k) / 2, 1, (1 + k) / 2};
    }

    /** A crop kept inside 0..1 with at least min size (moving it in, not shrinking, when it can). */
    static double[] keepIn(double[] c, double min) {
        double l = c[0], t = c[1], r = c[2], b = c[3];
        if (r - l < min) { double m = (l + r) / 2; l = m - min / 2; r = m + min / 2; }
        if (b - t < min) { double m = (t + b) / 2; t = m - min / 2; b = m + min / 2; }
        if (r - l > 1) { l = 0; r = 1; }
        if (b - t > 1) { t = 0; b = 1; }
        if (l < 0) { r -= l; l = 0; }
        if (t < 0) { b -= t; t = 0; }
        if (r > 1) { l -= r - 1; r = 1; }
        if (b > 1) { t -= b - 1; b = 1; }
        return new double[]{Math.max(0, l), Math.max(0, t), Math.min(1, r), Math.min(1, b)};
    }

    /** The studio's sizes: {name, w, h} (0 = free / as is). */
    static final String[][] SIZES = {
            {"ఫ్రీ", "0", "0"}, {"అసలు ఆకారం", "-1", "-1"}, {"DP 1:1", "1", "1"}, {"స్టేటస్ 9:16", "9", "16"},
            {"4×6 నిలువు", "2", "3"}, {"4×6 అడ్డం", "3", "2"}, {"A4", "210", "297"}, {"4:5 పోస్ట్", "4", "5"}, {"16:9 అడ్డం", "16", "9"}};

    // ================================================================ 📐 the picture's tilt

    /**
     * The tilt of the picture's straight lines (horizon, walls, doors), in degrees: the turn that makes them level
     * (−12..12), or 0 when the picture has no clear lines. gray = w×h brightness 0..255.
     */
    static double autoLevel(int[] gray, int w, int h) {
        final double BIN = 0.25, MAX = 12;
        int nb = (int) (2 * MAX / BIN) + 1;
        double[] hist = new double[nb];
        double total = 0;
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                int gx = (gray[i - w + 1] + 2 * gray[i + 1] + gray[i + w + 1]) - (gray[i - w - 1] + 2 * gray[i - 1] + gray[i + w - 1]);
                int gy = (gray[i + w - 1] + 2 * gray[i + w] + gray[i + w + 1]) - (gray[i - w - 1] + 2 * gray[i - w] + gray[i - w + 1]);
                double mag = Math.sqrt((double) gx * gx + (double) gy * gy);
                if (mag < 60) continue;
                double edge = Math.toDegrees(Math.atan2(gy, gx)) + 90; // the line's own direction
                double e = ((edge % 90) + 90) % 90;                       // 0..90
                if (e >= 45) e -= 90;                                     // −45..45 from level / upright
                total += mag;
                if (Math.abs(e) > MAX) continue;
                int b = (int) Math.round((e + MAX) / BIN);
                if (b >= 0 && b < nb) hist[b] += mag;
            }
        }
        if (total <= 0) return 0;
        double[] sm = new double[nb];
        for (int i = 0; i < nb; i++) { double s = 0; for (int k = -2; k <= 2; k++) { int j = i + k; if (j >= 0 && j < nb) s += hist[j] * (3 - Math.abs(k)); } sm[i] = s; }
        int best = 0;
        double sum = 0;
        for (int i = 0; i < nb; i++) { sum += sm[i]; if (sm[i] > sm[best]) best = i; }
        double avg = sum / nb;
        if (sm[best] < avg * 3.0 || hist[best] < total * 0.04) return 0; // no clear lines
        double tilt = best * BIN - MAX;
        if (Math.abs(tilt) < 0.3) return 0;
        return -tilt;
    }

    // ================================================================ light, colour, looks

    /** The sliders (−100..100; sharp / noise 0..100) and the look. */
    static final class Adj {
        float light, contrast, color, warmth, sharp, noise, shadows, highlights;
        int look;
        float lookAmt = 1f;
        boolean night;

        boolean none() {
            return light == 0 && contrast == 0 && color == 0 && warmth == 0 && sharp == 0 && noise == 0 && shadows == 0 && highlights == 0 && look == 0 && !night;
        }

        Adj copy() {
            Adj a = new Adj();
            a.light = light; a.contrast = contrast; a.color = color; a.warmth = warmth; a.sharp = sharp; a.noise = noise;
            a.shadows = shadows; a.highlights = highlights; a.look = look; a.lookAmt = lookAmt; a.night = night;
            return a;
        }
    }

    /** Our own colour looks (no copied app filters): {name, …numbers}. */
    static final class Look {
        final String name;
        float[] lift = {0, 0, 0}, gain = {1, 1, 1}, sh = {0, 0, 0}, hl = {0, 0, 0};
        float gamma = 1f, sat = 1f, fade, contrast, vignette;
        boolean bw;
        float[] tint = {1, 1, 1};

        Look(String n) { name = n; }
        Look gain(float r, float g, float b) { gain = new float[]{r, g, b}; return this; }
        Look lift(float r, float g, float b) { lift = new float[]{r, g, b}; return this; }
        Look split(float sr, float sg, float sb, float hr, float hg, float hb) { sh = new float[]{sr, sg, sb}; hl = new float[]{hr, hg, hb}; return this; }
        Look sat(float s) { sat = s; return this; }
        Look fade(float f) { fade = f; return this; }
        Look con(float c) { contrast = c; return this; }
        Look vig(float v) { vignette = v; return this; }
        Look gamma(float g) { gamma = g; return this; }
        Look bw(float r, float g, float b) { bw = true; tint = new float[]{r, g, b}; return this; }
    }

    static final Look[] LOOKS = {
            new Look("సహజం"),
            new Look("బంగారు సాయంత్రం").gain(1.08f, 1.0f, 0.86f).lift(0.02f, 0.01f, 0).sat(1.12f).vig(0.18f),
            new Look("చల్లని నీలం").gain(0.92f, 0.98f, 1.08f).lift(0, 0.01f, 0.03f).sat(0.95f),
            new Look("పాత సినిమా").gain(1.05f, 1.0f, 0.88f).fade(0.08f).sat(0.72f).con(-0.15f).vig(0.28f),
            new Look("నలుపు-తెలుపు").bw(1, 1, 1).con(0.1f),
            new Look("గాఢ నలుపు-తెలుపు").bw(1, 1, 1).con(0.45f).vig(0.22f),
            new Look("పాత ఫోటో (సెపియా)").bw(1.07f, 0.98f, 0.82f).fade(0.05f).vig(0.2f),
            new Look("పచ్చదనం").gain(0.98f, 1.06f, 0.96f).sat(1.2f),
            new Look("మెత్తని పాస్టెల్").gain(1.03f, 1.03f, 1.03f).fade(0.1f).sat(0.8f).con(-0.2f),
            new Look("మెరుపు").sat(1.35f).con(0.25f),
            new Look("సినిమా రంగు").split(-0.04f, 0.02f, 0.06f, 0.06f, 0.02f, -0.05f).sat(1.08f).con(0.15f).vig(0.15f),
            new Look("రాత్రి నియాన్").split(0.0f, 0.04f, 0.08f, 0.07f, -0.02f, 0.05f).sat(1.2f).con(0.2f),
            new Look("పండుగ వెలుగు").gain(1.07f, 1.02f, 0.92f).gamma(0.92f).sat(1.15f),
            new Look("మబ్బు రోజు").gain(0.98f, 1.0f, 1.02f).fade(0.04f).sat(0.88f).con(-0.08f),
    };

    /** The tone curve for one slider set (same for all colours). */
    static int[] toneLut(Adj a) {
        int[] lut = new int[256];
        float L = a.light / 100f * 1.2f, C = a.contrast / 100f, S = a.shadows / 100f, Hh = a.highlights / 100f;
        for (int v = 0; v < 256; v++) {
            float x = v / 255f;
            if (a.night) x = (float) Math.pow(x, 0.78) * 0.96f + 0.04f * x;
            if (L > 0) x = 1f - (float) Math.pow(1f - x, 1f + L);
            else if (L < 0) x = (float) Math.pow(x, 1f - L);
            if (S != 0) x += S * 0.35f * x * (1 - x) * (1 - x) * 4f;         // shadows up / down
            if (Hh != 0) x += Hh * 0.35f * x * x * (1 - x) * 4f;            // highlights up / down
            x = clampf(x, 0, 1);
            if (C != 0) { float s = x * x * (3 - 2 * x); x = x + C * (s - x) * (C > 0 ? 1.2f : 1f); }
            lut[v] = clamp(Math.round(clampf(x, 0, 1) * 255f));
        }
        return lut;
    }

    /** One look's own curves for red, green, blue. */
    static int[][] lookLuts(Look k) {
        int[][] out = new int[3][256];
        for (int c = 0; c < 3; c++) {
            float lo = k.lift[c] + k.fade, hi = k.gain[c];
            for (int v = 0; v < 256; v++) {
                float x = v / 255f;
                if (k.gamma != 1f) x = (float) Math.pow(x, k.gamma);
                if (k.contrast != 0) { float s = x * x * (3 - 2 * x); x = x + k.contrast * (s - x); }
                float y = lo + x * (hi - lo);
                y += k.sh[c] * (1 - x) * (1 - x) + k.hl[c] * x * x;
                out[c][v] = clamp(Math.round(clampf(y, 0, 1) * 255f));
            }
        }
        return out;
    }

    /** Light, contrast, warmth, colour and the look, on every pixel (in place). */
    static void tone(int[] px, int w, int h, Adj a) { tone(px, w, h, a, true); }

    /** (withVignette false: a band of a bigger picture; its dark corners are drawn over the whole later.) */
    static void tone(int[] px, int w, int h, Adj a, boolean withVignette) {
        int[] lut = toneLut(a);
        float W = a.warmth / 100f;
        float wr = 1 + W * 0.12f, wg = 1 + W * 0.02f, wb = 1 - W * 0.12f;
        float S = a.color / 100f;
        Look k = LOOKS[Math.max(0, Math.min(LOOKS.length - 1, a.look))];
        boolean look = a.look > 0 && a.lookAmt > 0.001f;
        int[][] ll = look ? lookLuts(k) : null;
        int amt = Math.round(clampf(a.lookAmt, 0, 1) * 256);
        float vig = look && withVignette ? k.vignette * clampf(a.lookAmt, 0, 1) : 0;
        float cx = w / 2f, cy = h / 2f, rr = 1f / (cx * cx + cy * cy);
        for (int y = 0; y < h; y++) {
            float dy2 = (y - cy) * (y - cy);
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int i = row + x, c = px[i];
                int r = lut[(c >> 16) & 255], g = lut[(c >> 8) & 255], b = lut[c & 255];
                if (W != 0) { r = clamp(Math.round(r * wr)); g = clamp(Math.round(g * wg)); b = clamp(Math.round(b * wb)); }
                if (S != 0) {
                    int Y = (r * 77 + g * 150 + b * 29) >> 8;
                    int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
                    float f = 1 + S * (S > 0 ? (1 - (mx - mn) / 255f * 0.6f) : 1f);
                    r = clamp(Math.round(Y + (r - Y) * f)); g = clamp(Math.round(Y + (g - Y) * f)); b = clamp(Math.round(Y + (b - Y) * f));
                }
                if (look) {
                    int r2, g2, b2;
                    if (k.bw) {
                        int Y = ll[1][(r * 77 + g * 150 + b * 29) >> 8];
                        r2 = clamp(Math.round(Y * k.tint[0])); g2 = clamp(Math.round(Y * k.tint[1])); b2 = clamp(Math.round(Y * k.tint[2]));
                    } else {
                        r2 = ll[0][r]; g2 = ll[1][g]; b2 = ll[2][b];
                        if (k.sat != 1f) {
                            int Y = (r2 * 77 + g2 * 150 + b2 * 29) >> 8;
                            r2 = clamp(Math.round(Y + (r2 - Y) * k.sat)); g2 = clamp(Math.round(Y + (g2 - Y) * k.sat)); b2 = clamp(Math.round(Y + (b2 - Y) * k.sat));
                        }
                    }
                    if (vig > 0) {
                        float d = ((x - cx) * (x - cx) + dy2) * rr;
                        float f = 1 - vig * d * d * 1.6f;
                        r2 = clamp(Math.round(r2 * f)); g2 = clamp(Math.round(g2 * f)); b2 = clamp(Math.round(b2 * f));
                    }
                    r += ((r2 - r) * amt) >> 8; g += ((g2 - g) * amt) >> 8; b += ((b2 - b) * amt) >> 8;
                }
                px[i] = (c & 0xFF000000) | (r << 16) | (g << 8) | b;
            }
        }
    }

    // ================================================================ ✨ one touch

    /** What ✨ found and set (its Telugu words for the line under the picture). */
    static final class Fix {
        final Adj adj = new Adj();
        final List<String> did = new ArrayList<>();
        float meanY, spread, noise, sharpness, cast, sat;
    }

    /** ✨ One touch: the picture's own numbers (light, spread, colour cast, grain, softness) → slider values. */
    static Fix autoFix(int[] px, int w, int h) {
        Fix f = new Fix();
        int n = w * h;
        if (n == 0) return f;
        int[] hist = new int[256];
        long sr = 0, sg = 0, sb = 0, satSum = 0;
        for (int c : px) {
            int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
            hist[(r * 77 + g * 150 + b * 29) >> 8]++;
            sr += r; sg += g; sb += b;
            satSum += Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
        }
        int p01 = pct(hist, n, 0.01), p50 = pct(hist, n, 0.5), p99 = pct(hist, n, 0.99);
        double mean = 0;
        for (int v = 0; v < 256; v++) mean += v * (double) hist[v];
        mean /= n;
        f.meanY = (float) (mean / 255);
        f.spread = (p99 - p01) / 255f;
        float med = p50 / 255f;
        Adj a = f.adj;
        if (med < 0.36f) { a.light = Math.min(65, (0.46f - med) * 220); f.did.add("వెలుగు"); }
        else if (med > 0.7f) { a.light = -Math.min(40, (med - 0.6f) * 160); f.did.add("వెలుగు"); }
        if (p01 < 6 && f.meanY < 0.4f) { a.shadows = 25; if (!f.did.contains("వెలుగు")) f.did.add("నీడలు"); }
        if (p99 > 250 && hist[255] > n * 0.01) { a.highlights = -30; f.did.add("మెరుపు తగ్గింపు"); }
        if (f.spread < 0.72f) { a.contrast = Math.min(40, (0.86f - f.spread) * 120); f.did.add("కాంట్రాస్ట్"); }
        // colour cast (grey-world, gently; sunsets keep their warmth)
        double mr = sr / (double) n, mg = sg / (double) n, mb = sb / (double) n;
        f.cast = (float) ((mb - mr) / Math.max(1, mg));
        float sat = satSum / (float) n / 255f;
        f.sat = sat;
        if (Math.abs(f.cast) > 0.06f && sat < 0.35f) { a.warmth = clampf(f.cast * 160, -25, 25); f.did.add(a.warmth > 0 ? "నీలి రంగు తగ్గింపు" : "పసుపు రంగు తగ్గింపు"); }
        if (sat < 0.16f) { a.color = 22; f.did.add("రంగు"); } else if (sat < 0.3f) a.color = 10;
        f.noise = noiseLevel(px, w, h);
        if (f.noise > 2.6f) { a.noise = clampf((f.noise - 1.8f) * 14, 10, 70); f.did.add("గింజలు తగ్గింపు"); }
        f.sharpness = sharpness(px, w, h);
        a.sharp = f.sharpness < 7 ? 45 : f.sharpness < 12 ? 30 : 15;
        if (a.noise > 30) a.sharp = Math.min(a.sharp, 15);
        f.did.add("పదును");
        if (f.meanY < 0.22f) { a.night = true; f.did.add(0, "🌙 రాత్రి ఫోటో"); }
        return f;
    }

    static int pct(int[] hist, int n, double p) {
        long want = Math.round(n * p), s = 0;
        for (int v = 0; v < 256; v++) { s += hist[v]; if (s >= want) return v; }
        return 255;
    }

    /** Grain: the middle of how much each pixel differs from its neighbours where the picture is flat. */
    static float noiseLevel(int[] px, int w, int h) {
        int[] d = new int[64];
        int cnt = 0;
        int step = Math.max(1, (w * h) / 60000);
        for (int i = w + 1; i < w * (h - 1) - 1; i += step) {
            int x = i % w;
            if (x == 0 || x == w - 1) continue;
            int c = luma(px[i]), l = luma(px[i - 1]), r = luma(px[i + 1]), u = luma(px[i - w]), dn = luma(px[i + w]);
            int grad = Math.abs(l - r) + Math.abs(u - dn);
            if (grad > 24) continue;
            int lap = Math.abs(4 * c - l - r - u - dn) / 4;
            d[Math.min(63, lap)]++;
            cnt++;
        }
        if (cnt < 50) return 0;
        long half = cnt / 2, s = 0;
        for (int v = 0; v < 64; v++) { s += d[v]; if (s >= half) return v + 0.5f; }
        return 63;
    }

    /** Softness: the mean edge strength of the strongest tenth (low = blurry). */
    static float sharpness(int[] px, int w, int h) {
        int[] hist = new int[256];
        int n = 0;
        int step = Math.max(1, (w * h) / 80000);
        for (int i = w + 1; i < w * (h - 1) - 1; i += step) {
            int x = i % w;
            if (x == 0 || x == w - 1) continue;
            int g = Math.abs(luma(px[i + 1]) - luma(px[i - 1])) + Math.abs(luma(px[i + w]) - luma(px[i - w]));
            hist[Math.min(255, g)]++;
            n++;
        }
        if (n == 0) return 0;
        long top = n / 10, s = 0;
        double sum = 0;
        for (int v = 255; v >= 0 && s < top; v--) { int k = (int) Math.min(hist[v], top - s); sum += v * (double) k; s += k; }
        return (float) (sum / Math.max(1, s)) / 2f;
    }

    // ================================================================ sharpen / clean grain (row by row: little memory)

    /** A 3×3 / 5×5 job done row by row on the pixels in place (the rows it needs are kept as they were). */
    private interface Kernel { int at(int[][] rows, int r, int x, int w); }

    private static void rows(int[] px, int w, int h, int R, Kernel k) {
        int win = 2 * R + 1;
        int[][] ring = new int[win][]; // the original rows y−R … y+R (kept before they are written)
        for (int j = 0; j < win; j++) { ring[j] = new int[w]; System.arraycopy(px, Math.max(0, Math.min(h - 1, j - R)) * w, ring[j], 0, w); }
        int[] out = new int[w];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) out[x] = k.at(ring, R, x, w);
            System.arraycopy(out, 0, px, y * w, w);
            int[] first = ring[0];
            System.arraycopy(ring, 1, ring, 0, win - 1);
            int ny = Math.min(h - 1, y + R + 1);
            if (ny > y) System.arraycopy(px, ny * w, first, 0, w); // (rows below y are still the original ones)
            else System.arraycopy(ring[win - 2], 0, first, 0, w); // past the bottom: the last row again
            ring[win - 1] = first;
        }
    }

    /** Unsharp mask on brightness only (no colour fringes): amount 0..100. */
    static void sharpen(int[] px, int w, int h, float amount) {
        if (amount <= 0.5f || w < 3 || h < 3) return;
        final float k = amount / 100f * 1.6f;
        rows(px, w, h, 1, (rows, R, x, W) -> {
            int[] mid = rows[R];
            int c = mid[x];
            int xl = Math.max(0, x - 1), xr = Math.min(W - 1, x + 1);
            int sum = 0;
            for (int[] row : rows) sum += luma(row[xl]) + luma(row[x]) + luma(row[xr]);
            int Y = luma(c);
            int d = Y - sum / 9;
            if (Math.abs(d) < 2) return c;
            int add = Math.round(d * k);
            return (c & 0xFF000000) | (clamp(((c >> 16) & 255) + add) << 16) | (clamp(((c >> 8) & 255) + add) << 8) | clamp((c & 255) + add);
        });
    }

    /** Grain cleaning that keeps edges: each pixel averaged with the near ones that look like it (strength 0..100). */
    static void denoise(int[] px, int w, int h, float strength) {
        if (strength <= 0.5f || w < 5 || h < 5) return;
        final int T = Math.round(6 + strength * 0.28f);
        final int mix = Math.round(Math.min(1f, 0.35f + strength / 100f * 0.65f) * 256);
        rows(px, w, h, 2, (rows, R, x, W) -> {
            int c = rows[R][x];
            int cr = (c >> 16) & 255, cg = (c >> 8) & 255, cb = c & 255;
            int sr = 0, sg = 0, sb = 0, n = 0;
            for (int[] row : rows) {
                for (int dx = -2; dx <= 2; dx++) {
                    int q = row[Math.max(0, Math.min(W - 1, x + dx))];
                    int r = (q >> 16) & 255, g = (q >> 8) & 255, b = q & 255;
                    if (Math.abs(r - cr) + Math.abs(g - cg) + Math.abs(b - cb) > T * 3) continue;
                    sr += r; sg += g; sb += b; n++;
                }
            }
            if (n <= 1) return c;
            int r = cr + (((sr / n - cr) * mix) >> 8), g = cg + (((sg / n - cg) * mix) >> 8), b = cb + (((sb / n - cb) * mix) >> 8);
            return (c & 0xFF000000) | (r << 16) | (g << 8) | b;
        });
    }

    // ================================================================ 🙈 privacy

    static final int BLUR = 0, PIXELS = 1, BLACK = 2;
    static final String[] HIDE_NAME = {"బ్లర్", "చిన్న గళ్ళు", "నల్ల పట్టీ"};

    /** One area hidden for good (in place): blur, big pixels or a black bar. */
    static void hide(int[] px, int w, int h, int x0, int y0, int x1, int y1, int style) {
        x0 = Math.max(0, x0); y0 = Math.max(0, y0); x1 = Math.min(w, x1); y1 = Math.min(h, y1);
        int bw = x1 - x0, bh = y1 - y0;
        if (bw <= 1 || bh <= 1) return;
        if (style == BLACK) { for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) px[y * w + x] = 0xFF101418; return; }
        int block = Math.max(4, Math.max(bw, bh) / 10);
        if (style == PIXELS) { pixelate(px, w, x0, y0, x1, y1, block); return; }
        // blur: big pixels first (nothing can be read back), then smoothed
        pixelate(px, w, x0, y0, x1, y1, Math.max(3, block / 2));
        int r = Math.max(2, block / 2);
        for (int pass = 0; pass < 3; pass++) boxRegion(px, w, x0, y0, x1, y1, r);
    }

    static void pixelate(int[] px, int w, int x0, int y0, int x1, int y1, int block) {
        for (int by = y0; by < y1; by += block) for (int bx = x0; bx < x1; bx += block) {
            int ex = Math.min(x1, bx + block), ey = Math.min(y1, by + block);
            long r = 0, g = 0, b = 0, n = 0;
            for (int y = by; y < ey; y++) for (int x = bx; x < ex; x++) { int c = px[y * w + x]; r += (c >> 16) & 255; g += (c >> 8) & 255; b += c & 255; n++; }
            if (n == 0) continue;
            int c = 0xFF000000 | ((int) (r / n) << 16) | ((int) (g / n) << 8) | (int) (b / n);
            for (int y = by; y < ey; y++) for (int x = bx; x < ex; x++) px[y * w + x] = c;
        }
    }

    /** A box blur of radius r inside the area only. */
    static void boxRegion(int[] px, int w, int x0, int y0, int x1, int y1, int r) {
        int bw = x1 - x0, bh = y1 - y0;
        int[] tmp = new int[bw * bh];
        for (int y = 0; y < bh; y++) { // across
            long sr = 0, sg = 0, sb = 0;
            int row = (y + y0) * w + x0;
            for (int k = -r; k <= r; k++) { int c = px[row + Math.max(0, Math.min(bw - 1, k))]; sr += (c >> 16) & 255; sg += (c >> 8) & 255; sb += c & 255; }
            for (int x = 0; x < bw; x++) {
                int n = 2 * r + 1;
                tmp[y * bw + x] = 0xFF000000 | ((int) (sr / n) << 16) | ((int) (sg / n) << 8) | (int) (sb / n);
                int out = px[row + Math.max(0, Math.min(bw - 1, x - r))], in = px[row + Math.max(0, Math.min(bw - 1, x + r + 1))];
                sr += ((in >> 16) & 255) - ((out >> 16) & 255); sg += ((in >> 8) & 255) - ((out >> 8) & 255); sb += (in & 255) - (out & 255);
            }
        }
        for (int x = 0; x < bw; x++) { // down
            long sr = 0, sg = 0, sb = 0;
            for (int k = -r; k <= r; k++) { int c = tmp[Math.max(0, Math.min(bh - 1, k)) * bw + x]; sr += (c >> 16) & 255; sg += (c >> 8) & 255; sb += c & 255; }
            for (int y = 0; y < bh; y++) {
                int n = 2 * r + 1;
                px[(y + y0) * w + x + x0] = 0xFF000000 | ((int) (sr / n) << 16) | ((int) (sg / n) << 8) | (int) (sb / n);
                int out = tmp[Math.max(0, Math.min(bh - 1, y - r)) * bw + x], in = tmp[Math.max(0, Math.min(bh - 1, y + r + 1)) * bw + x];
                sr += ((in >> 16) & 255) - ((out >> 16) & 255); sg += ((in >> 8) & 255) - ((out >> 8) & 255); sb += (in & 255) - (out & 255);
            }
        }
    }

    /** A whole-picture blur (for a blurred background): box blur radius r, three passes (in place). */
    static void blurAll(int[] px, int w, int h, int r) {
        for (int pass = 0; pass < 3; pass++) boxRegion(px, w, 0, 0, w, h, Math.max(1, r));
    }

    // ================================================================ ✂️ cut-out edge

    /**
     * A cut-out made neat along the picture's own edges (guided filter, He et al.): guide = brightness 0..1, p = the
     * model's 0..1 mask (same size), r = window radius, eps = smoothness. Returns the new mask (0..1).
     */
    static float[] guided(float[] I, float[] p, int w, int h, int r, float eps) {
        int n = w * h;
        float[] mI = box(I, w, h, r), mP = box(p, w, h, r);
        float[] t = new float[n];
        for (int i = 0; i < n; i++) t[i] = I[i] * p[i];
        float[] mIp = box(t, w, h, r);
        for (int i = 0; i < n; i++) t[i] = I[i] * I[i];
        float[] mII = box(t, w, h, r);
        float[] a = t; // reuse
        float[] b = new float[n];
        for (int i = 0; i < n; i++) {
            float cov = mIp[i] - mI[i] * mP[i], var = mII[i] - mI[i] * mI[i];
            a[i] = cov / (var + eps);
            b[i] = mP[i] - a[i] * mI[i];
        }
        float[] ma = box(a, w, h, r), mb = box(b, w, h, r);
        float[] q = mIp; // reuse
        for (int i = 0; i < n; i++) q[i] = clampf(ma[i] * I[i] + mb[i], 0, 1);
        return q;
    }

    /** Mean in a (2r+1)² window (summed-area table). */
    static float[] box(float[] s, int w, int h, int r) {
        double[] sat = new double[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) {
            double row = 0;
            for (int x = 0; x < w; x++) { row += s[y * w + x]; sat[(y + 1) * (w + 1) + x + 1] = sat[y * (w + 1) + x + 1] + row; }
        }
        float[] out = new float[w * h];
        for (int y = 0; y < h; y++) {
            int y0 = Math.max(0, y - r), y1 = Math.min(h, y + r + 1);
            for (int x = 0; x < w; x++) {
                int x0 = Math.max(0, x - r), x1 = Math.min(w, x + r + 1);
                double sum = sat[y1 * (w + 1) + x1] - sat[y0 * (w + 1) + x1] - sat[y1 * (w + 1) + x0] + sat[y0 * (w + 1) + x0];
                out[y * w + x] = (float) (sum / ((x1 - x0) * (y1 - y0)));
            }
        }
        return out;
    }

    /** The mask's edge made hard-ish (soft only within ±band of 0.5) so hair keeps a little softness but no fog. */
    static void firm(float[] m, float band) {
        for (int i = 0; i < m.length; i++) { float v = (m[i] - 0.5f) / band * 0.5f + 0.5f; m[i] = clampf(v, 0, 1); }
    }

    // ================================================================ 🪪 passport / visa / form photos

    /** One photo size: real mm, pixels, the head's share of the height (chin → top of head), the eye line, a KB limit. */
    static final class Preset {
        final String id, name, note;
        double wmm, hmm;
        int wpx, hpx;
        double faceMin, faceMax, eyeFromTop; // eyeFromTop 0 = from the head's place
        int kb;

        Preset(String id, String name, double wmm, double hmm, int wpx, int hpx, double fMin, double fMax, double eye, int kb, String note) {
            this.id = id; this.name = name; this.wmm = wmm; this.hmm = hmm; this.wpx = wpx; this.hpx = hpx;
            faceMin = fMin; faceMax = fMax; eyeFromTop = eye; this.kb = kb; this.note = note;
        }

        double face() { return (faceMin + faceMax) / 2; }
    }

    static final Preset[] PRESETS = {
            new Preset("in_mission", "🇮🇳 భారత పాస్‌పోర్ట్ / వీసా / OCI (విదేశాల్లో)", 35, 45, 630, 810, 0.80, 0.85, 0, 0,
                    "630 × 810 px, తెల్లని నేపథ్యం, ముఖం (గడ్డం నుంచి తల పైవరకు) 80–85%, రంగు ఫోటో, సాఫ్ట్‌వేర్‌తో మార్చనిది."),
            new Preset("35x45", "35 × 45 మి.మీ (సాధారణ ఫారమ్‌లు, చాలా దేశాల వీసా)", 35, 45, 413, 531, 0.70, 0.80, 0, 0,
                    "300 dpi, తెల్లని నేపథ్యం, తల 32–36 మి.మీ."),
            new Preset("2x2", "2 × 2 అంగుళాలు (అమెరికా వీసా)", 50.8, 50.8, 600, 600, 0.50, 0.69, 0.38, 240,
                    "600 × 600 px, తల 50–69%, కళ్ళు కింద నుంచి 56–69% ఎత్తులో, 240 KB లోపు."),
            new Preset("form", "ఆన్‌లైన్ ఫారమ్ (పరీక్షలు, ఉద్యోగాలు)", 35, 45, 200, 230, 0.62, 0.75, 0, 50,
                    "చాలా ఫారమ్‌లు 200 × 230 px, 20–50 KB అడుగుతాయి. ఫారమ్ చెప్పిన సైజు ⚙️ లో మార్చుకోండి."),
            new Preset("stamp", "స్టాంప్ సైజు 20 × 25 మి.మీ", 20, 25, 236, 295, 0.65, 0.78, 0, 0, "300 dpi."),
    };

    static Preset preset(String id) {
        for (Preset p : PRESETS) if (p.id.equals(id)) return p;
        return PRESETS[0];
    }

    /** What the face finder gave (picture pixels, upright). */
    static final class Face {
        double lx, ly, rx, ry;     // eyes
        double chinY, crownY = -1; // crownY < 0 = estimate from the eyes
        double fl, ft, fr, fb;     // face box
        float yaw, pitch;
        Float leftOpen, rightOpen, smile;
    }

    /** The cut for one preset: turn by angle (around the eyes' middle), then the box (picture px, after the turn). */
    static final class Cut {
        double angle, cx, cy;      // turn (degrees, clockwise +) about (cx, cy)
        double l, t, r, b;         // the box in the turned picture
        double headPx, scale;      // head height in the picture; output px per picture px
        boolean outside;           // the box goes past the picture (filled white when the background is white)
    }

    static Cut passportCut(Face f, int W, int H, Preset p) {
        Cut c = new Cut();
        double ex = (f.lx + f.rx) / 2, ey = (f.ly + f.ry) / 2;
        c.angle = -Math.toDegrees(Math.atan2(f.ry - f.ly, f.rx - f.lx));
        c.cx = ex; c.cy = ey;
        // after the turn the eyes are level at ey; chin / crown move with the turn (small angles: their distance stays)
        double chin = ey + Math.max(1, f.chinY - ey);
        double crown = f.crownY >= 0 ? Math.min(f.crownY, ey - 1) : ey - (chin - ey) * 1.12;
        double head = chin - crown;
        double cropH = head / p.face();
        double cropW = cropH * p.wpx / (double) p.hpx;
        double top = p.eyeFromTop > 0 ? ey - cropH * p.eyeFromTop : crown - (cropH - head) * 0.42;
        c.l = ex - cropW / 2; c.r = ex + cropW / 2; c.t = top; c.b = top + cropH;
        c.headPx = head;
        c.scale = p.hpx / cropH;
        c.outside = c.l < 0 || c.t < 0 || c.r > W || c.b > H;
        return c;
    }

    /** One check line: 1 ✅, 0 ⚠️, −1 ❌. */
    static final class Check {
        final int level;
        final String text;
        Check(int l, String t) { level = l; text = t; }
        String line() { return (level > 0 ? "✅ " : level == 0 ? "⚠️ " : "❌ ") + text; }
    }

    /**
     * The passport checklist from the numbers: eyes, looking straight, the head's size and place, shadow (left vs
     * right face light), sharpness, a big smile, glasses glare, enough pixels.
     */
    static List<Check> passportChecks(Face f, Cut c, Preset p, float leftLight, float rightLight, float faceSharp, float glare, boolean bgWhite) {
        List<Check> l = new ArrayList<>();
        if (f.leftOpen != null && f.rightOpen != null) {
            boolean open = f.leftOpen >= 0.5f && f.rightOpen >= 0.5f;
            l.add(new Check(open ? 1 : -1, open ? "కళ్ళు తెరిచి ఉన్నాయి" : "కళ్ళు మూసినట్టు ఉన్నాయి, మళ్ళీ తీయండి"));
        }
        boolean straight = Math.abs(f.yaw) <= 8 && Math.abs(f.pitch) <= 10;
        l.add(new Check(straight ? 1 : 0, straight ? "ముఖం నేరుగా కెమెరా వైపు" : "ముఖం కొంచెం పక్కకి / పైకి తిరిగింది, నేరుగా చూడండి"));
        if (Math.abs(c.angle) >= 0.5) l.add(new Check(1, String.format(Locale.ROOT, "తల వంపు %.1f° నిటారుగా చేశాను", Math.abs(c.angle))));
        l.add(new Check(1, String.format(Locale.ROOT, "తల ఎత్తు ఫోటోలో %d%% (కావాల్సింది %d–%d%%)", Math.round(p.face() * 100), Math.round(p.faceMin * 100), Math.round(p.faceMax * 100))));
        if (c.outside) l.add(new Check(bgWhite ? 0 : -1, bgWhite ? "తల / భుజాల చుట్టూ ఫోటో సరిపోలేదు, తెల్లగా నింపాను. దూరం నుంచి తీస్తే మంచిది" : "తల / భుజాలు ఫోటోలో పూర్తిగా లేవు, కొంచెం దూరం నుంచి తీయండి"));
        float hi = Math.max(leftLight, rightLight), lo = Math.min(leftLight, rightLight);
        if (hi > 0) {
            float d = (hi - lo) / hi;
            l.add(new Check(d < 0.12f ? 1 : d < 0.25f ? 0 : -1, d < 0.12f ? "ముఖం మీద వెలుగు సమంగా ఉంది" : d < 0.25f ? "ముఖం ఒక వైపు కొంచెం నీడ, సమం చేశాను" : "ముఖం ఒక వైపు గాఢమైన నీడ, వెలుగుకి ఎదురుగా నిలబడి తీయండి"));
        }
        l.add(new Check(faceSharp >= 6 ? 1 : 0, faceSharp >= 6 ? "ఫోటో స్పష్టంగా ఉంది" : "ఫోటో కొంచెం మసకగా ఉంది, కదలకుండా మళ్ళీ తీస్తే మంచిది"));
        if (f.smile != null && f.smile > 0.6f) l.add(new Check(0, "పెద్ద నవ్వు: చాలా పాస్‌పోర్ట్‌లకి నోరు మూసి సహజంగా ఉండాలి"));
        if (glare > 0.03f) l.add(new Check(0, "కళ్లద్దాలపై మెరుపు ఉండొచ్చు, అద్దాలు తీసి తీయడం మంచిది"));
        double need = p.hpx * p.face();
        l.add(new Check(c.headPx >= need * 0.8 ? 1 : 0, c.headPx >= need * 0.8 ? "పిక్సెల్స్ సరిపోతాయి" : "ఫోటో చిన్నది, పెద్దది చేస్తే కొంచెం మసకగా రావొచ్చు"));
        l.add(new Check(bgWhite ? 1 : 0, bgWhite ? "తెల్లని నేపథ్యం" : "నేపథ్యం తెల్లగా చేయలేదు"));
        return l;
    }

    /** Even light for a passport photo: a gentle left → right brightness ramp only (no face change). */
    static void evenLight(int[] px, int w, int h, float leftGain, float rightGain) {
        leftGain = clampf(leftGain, 0.85f, 1.18f);
        rightGain = clampf(rightGain, 0.85f, 1.18f);
        for (int x = 0; x < w; x++) {
            float g = leftGain + (rightGain - leftGain) * x / Math.max(1f, w - 1f);
            for (int y = 0; y < h; y++) {
                int i = y * w + x, c = px[i];
                px[i] = (c & 0xFF000000) | (clamp(Math.round(((c >> 16) & 255) * g)) << 16) | (clamp(Math.round(((c >> 8) & 255) * g)) << 8) | clamp(Math.round((c & 255) * g));
            }
        }
    }

    /** Bright, nearly white pixels share in an area (glasses glare). */
    static float glare(int[] px, int w, int h, int x0, int y0, int x1, int y1) {
        int n = 0, hot = 0;
        for (int y = Math.max(0, y0); y < Math.min(h, y1); y++) for (int x = Math.max(0, x0); x < Math.min(w, x1); x++) {
            int c = px[y * w + x];
            n++;
            if (((c >> 16) & 255) > 245 && ((c >> 8) & 255) > 245 && (c & 255) > 245) hot++;
        }
        return n == 0 ? 0 : hot / (float) n;
    }

    /** Mean brightness of an area. */
    static float meanLuma(int[] px, int w, int h, int x0, int y0, int x1, int y1) {
        long s = 0, n = 0;
        for (int y = Math.max(0, y0); y < Math.min(h, y1); y++) for (int x = Math.max(0, x0); x < Math.min(w, x1); x++) { s += luma(px[y * w + x]); n++; }
        return n == 0 ? 0 : s / (float) n;
    }

    /** The best JPEG quality under a KB limit (sizeAt(q) = bytes at quality q): −1 when even 30 is too big. */
    static int fitQuality(IntUnaryOperator sizeAt, int maxBytes) {
        if (maxBytes <= 0) return 95;
        if (sizeAt.applyAsInt(95) <= maxBytes) return 95;
        int lo = 30, hi = 94, best = -1;
        while (lo <= hi) {
            int mid = (lo + hi) / 2;
            if (sizeAt.applyAsInt(mid) <= maxBytes) { best = mid; lo = mid + 1; } else hi = mid - 1;
        }
        return best;
    }

    // ================================================================ 🖨️ real-size sheets

    /** Photos of pw×ph mm on a sheet (mm), in rows: {l, t, w, h} each, centred; the most that fit (≤ max). */
    static List<double[]> layout(double sheetW, double sheetH, double pw, double ph, double margin, double gap, int max) {
        List<double[]> out = new ArrayList<>();
        int cols = (int) Math.floor((sheetW - 2 * margin + gap + 1e-6) / (pw + gap));
        int rows = (int) Math.floor((sheetH - 2 * margin + gap + 1e-6) / (ph + gap));
        if (cols <= 0 || rows <= 0) return out;
        double usedW = cols * pw + (cols - 1) * gap, usedH = rows * ph + (rows - 1) * gap;
        double x0 = (sheetW - usedW) / 2, y0 = (sheetH - usedH) / 2;
        for (int r = 0; r < rows; r++) for (int c = 0; c < cols; c++) {
            if (max > 0 && out.size() >= max) return out;
            out.add(new double[]{x0 + c * (pw + gap), y0 + r * (ph + gap), pw, ph});
        }
        return out;
    }

    /** The sheet way round that fits more: {landscape (1/0), count}. */
    static int[] bestWay(double sheetW, double sheetH, double pw, double ph, double margin, double gap) {
        int up = layout(sheetW, sheetH, pw, ph, margin, gap, 0).size();
        int side = layout(sheetH, sheetW, pw, ph, margin, gap, 0).size();
        return side > up ? new int[]{1, side} : new int[]{0, up};
    }

    /** Sheets: {name, w mm, h mm}. */
    static final String[][] SHEETS = {{"4 × 6 అంగుళాలు (ఫోటో పేపర్)", "101.6", "152.4"}, {"A4", "210", "297"}, {"5 × 7 అంగుళాలు", "127", "177.8"}};

    // ================================================================ ✍️ signature

    /**
     * A photo of his signature on paper → clean ink on white: the paper's own light is measured around each spot
     * (so shadows and yellow paper go), ink becomes one colour. bounds gets {l, t, r, b} of the ink (with a margin).
     */
    static int[] signature(int[] px, int w, int h, int ink, int[] bounds) {
        int n = w * h;
        float[] Y = new float[n];
        for (int i = 0; i < n; i++) Y[i] = luma(px[i]);
        float[] bg = box(Y, w, h, Math.max(8, Math.max(w, h) / 20));
        int[] out = new int[n];
        int l = w, t = h, r = -1, b = -1;
        int ir = (ink >> 16) & 255, ig = (ink >> 8) & 255, ib = ink & 255;
        for (int i = 0; i < n; i++) {
            float k = Y[i] / Math.max(1f, bg[i]);
            float a = clampf((0.86f - k) / 0.22f, 0, 1);
            int x = i % w, y = i / w;
            if (a > 0.35f) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y; }
            out[i] = 0xFF000000 | (clamp(Math.round(255 + (ir - 255) * a)) << 16) | (clamp(Math.round(255 + (ig - 255) * a)) << 8) | clamp(Math.round(255 + (ib - 255) * a));
        }
        if (bounds != null && bounds.length >= 4) {
            if (r < 0) { bounds[0] = 0; bounds[1] = 0; bounds[2] = w; bounds[3] = h; }
            else {
                int m = Math.max(6, Math.max(r - l, b - t) / 14);
                bounds[0] = Math.max(0, l - m); bounds[1] = Math.max(0, t - m); bounds[2] = Math.min(w, r + m + 1); bounds[3] = Math.min(h, b + m + 1);
            }
        }
        return out;
    }

    // ================================================================ 🧩 collage

    /** Layouts: {id, name, cells as l,t,r,b 0..1 …}. */
    static final String[] COLLAGE_IDS = {"2h", "2v", "3a", "3h", "4", "1+3", "5", "6", "9"};
    static final String[] COLLAGE_NAMES = {"2 పక్కపక్కన", "2 పైన-కింద", "1 పెద్దది + 2", "3 వరుసలో", "4 గళ్ళు", "1 పైన + 3", "5 (2 + 3)", "6 గళ్ళు", "9 గళ్ళు"};

    static double[][] collage(String id) {
        switch (id) {
            case "2h": return new double[][]{{0, 0, .5, 1}, {.5, 0, 1, 1}};
            case "2v": return new double[][]{{0, 0, 1, .5}, {0, .5, 1, 1}};
            case "3a": return new double[][]{{0, 0, .6, 1}, {.6, 0, 1, .5}, {.6, .5, 1, 1}};
            case "3h": return new double[][]{{0, 0, 1 / 3.0, 1}, {1 / 3.0, 0, 2 / 3.0, 1}, {2 / 3.0, 0, 1, 1}};
            case "1+3": return new double[][]{{0, 0, 1, .6}, {0, .6, 1 / 3.0, 1}, {1 / 3.0, .6, 2 / 3.0, 1}, {2 / 3.0, .6, 1, 1}};
            case "5": return new double[][]{{0, 0, .5, .5}, {.5, 0, 1, .5}, {0, .5, 1 / 3.0, 1}, {1 / 3.0, .5, 2 / 3.0, 1}, {2 / 3.0, .5, 1, 1}};
            case "6": return grid(2, 3);
            case "9": return grid(3, 3);
            default: return grid(2, 2);
        }
    }

    static double[][] grid(int cols, int rows) {
        double[][] c = new double[cols * rows][];
        for (int r = 0; r < rows; r++) for (int k = 0; k < cols; k++) c[r * cols + k] = new double[]{k / (double) cols, r / (double) rows, (k + 1) / (double) cols, (r + 1) / (double) rows};
        return c;
    }

    /** The layout that fits n photos best. */
    static String collageFor(int n) {
        return n <= 2 ? "2h" : n == 3 ? "3a" : n == 4 ? "4" : n == 5 ? "5" : n <= 6 ? "6" : "9";
    }

    /** A photo w×h filling a cell cw×ch (cover), panned by px, py (−1..1): the source part {l, t, r, b} in pixels. */
    static double[] coverPart(double w, double h, double cw, double ch, double panX, double panY) {
        double k = Math.max(cw / w, ch / h);
        double sw = cw / k, sh = ch / k;
        double fx = (w - sw) / 2 * (1 + clampf((float) panX, -1, 1)), fy = (h - sh) / 2 * (1 + clampf((float) panY, -1, 1));
        return new double[]{fx, fy, fx + sw, fy + sh};
    }

    // ================================================================ is this a document? number plates? addresses?

    private static final String[] DOC_WORDS = {"government", "govt", "aadhaar", "unique identification", "income tax", "permanent account",
            "date of birth", "dob", "certificate", "certify", "certified", "university", "board of", "invoice", "tax invoice", "gstin", "gst",
            "receipt", "licence", "license", "passport", "republic of", "registration", "bank", "account no", "ifsc", "marks", "grade",
            "enrolment", "voter", "election commission", "driving", "signature", "authority", "issued", "valid", "amount", "total", "bill no", "challan"};

    /** Read text that looks like an ID / certificate / bill: the reason, or null. */
    static String documentReason(String text, int lines, float textArea) {
        if (text == null) return null;
        String t = text.toLowerCase(Locale.ROOT);
        int hits = 0;
        List<String> found = new ArrayList<>();
        for (String k : DOC_WORDS) if (t.contains(k)) { hits++; if (found.size() < 3) found.add(k); }
        if (hits >= 2) return "పత్రం పదాలు: " + String.join(", ", found);
        if (lines >= 10 && textArea > 0.3f) return "ఎక్కువ అక్షరాలు ఉన్న పత్రం";
        return null;
    }

    private static final Pattern PLATE = Pattern.compile("\\b([A-Z]{2}\\s?[0-9O]{1,2}\\s?[A-Z]{0,3}\\s?[0-9O]{3,4}|[0-9]{2}\\s?BH\\s?[0-9]{4}\\s?[A-Z]{1,2})\\b");

    /** Read text like an Indian number plate (KA 01 AB 1234, 22 BH 1234 AA). */
    static boolean isPlate(String s) {
        if (s == null) return false;
        String u = s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9 ]", " ").replaceAll("\\s+", " ").trim();
        return PLATE.matcher(u).find() && u.length() <= 16;
    }

    private static final String[] ADDR = {"road", " rd", "street", " st.", "nagar", "colony", "h.no", "h no", "house no", "flat", "door no", "d.no",
            "plot", "village", "mandal", "dist", "pin", "lane", "cross", "apartment", "apts", "block", "sector", "near ", "opp", "చిరునామా", "ఇంటి నెం", "రోడ్డు", "నగర్", "కాలనీ"};

    /** Read text that looks like an address (a PIN code or address words). */
    static boolean isAddress(String s) {
        if (s == null) return false;
        String t = " " + s.toLowerCase(Locale.ROOT) + " ";
        if (Pattern.compile("(?<![0-9])[1-9][0-9]{5}(?![0-9])").matcher(t).find()) return true;
        int hits = 0;
        for (String k : ADDR) if (t.contains(k)) hits++;
        return hits >= 1 && Pattern.compile("[0-9]").matcher(t).find();
    }

    // ================================================================ 🗣️ ₹0 studio words

    /** His words → {what, value} for the studio, or null (not a studio word). */
    static String[] command(String said) {
        if (said == null) return null;
        String w = " " + said.toLowerCase(Locale.ROOT).replaceAll("[.,!?।]", " ").replaceAll("\\s+", " ").trim() + " ";
        boolean up = has(w, "పెంచు", "ఎక్కువ", "పెంచి", "more", "increase", "up ");
        boolean down = has(w, "తగ్గించు", "తక్కువ", "తగ్గించి", "less", "decrease", "down ");
        if (has(w, "వెనక్కి", "అన్‌డు", "అన్డు", "undo")) return new String[]{"undo", ""};
        if (has(w, "మళ్ళీ ముందుకి", "రీడు", "redo")) return new String[]{"redo", ""};
        java.util.regex.Matcher m = Pattern.compile("(?:రాయి|అక్షరాలు|టెక్స్ట్|text|write)\\s*[:：]?\\s*(.+)").matcher(w.trim());
        if (m.find() && !m.group(1).trim().isEmpty() && m.start() == 0) return new String[]{"text", m.group(1).trim()};
        // 📱 build 4 (on-phone AI)
        if (has(w, " 3d ", "3డి", "త్రీడీ", "త్రీ డీ")) return new String[]{"photo3d", ""};
        if (has(w, "పోర్ట్రెయిట్", "పోర్ట్రైట్", "portrait", "బోకే", "bokeh")) return new String[]{"portrait", ""};
        if (has(w, "చెరుపు", "చెరిపి", "చెరిపే", "erase", "remove object", "వస్తువు తీసేయి")) return new String[]{"erase", ""};
        if (has(w, "మచ్చ", "గీతలు", "దుమ్ము", "scratch", "spot", "blemish")) return new String[]{"spot", ""};
        if (has(w, "టచ్ అప్", "టచ్-అప్", "టచప్", "touch up", "touch-up", "touchup", "ముఖం మెరుగు", "స్కిన్ స్మూత్", "చర్మం")) return new String[]{"touch", ""};
        if (has(w, " 2x ", "2×", "రెండు రెట్లు", "పెద్దది చేయి", "పెద్దగా చేయి", "upscale", "enlarge")) return new String[]{"big", ""};
        if (has(w, "సలహా", "advice", "ఏం సరిచేయాలి")) return new String[]{"advice", ""};
        if (has(w, "పాస్‌పోర్ట్", "పాస్ పోర్ట్", "passport", "వీసా ఫోటో", "visa photo")) return new String[]{"passport", ""};
        if (has(w, "ప్రింట్", "print")) return new String[]{"print", ""};
        if (has(w, "కొలాజ్", "collage")) return new String[]{"collage", ""};
        if (has(w, "కార్డు", "శుభాకాంక్షలు", "greeting", "card")) return new String[]{"card", ""};
        if (has(w, "ఫ్రేమ్", "frame")) return new String[]{"frame", ""};
        if (has(w, "ముందు తర్వాత", "ముందు-తర్వాత", "before after", "compare", "పోల్చు")) return new String[]{"compare", ""};
        if (has(w, "సేవ్", "దాచు ", "save")) {
            if (!has(w, "ముఖం", "ముఖాలు", "ప్లేట్", "చిరునామా")) return new String[]{"save", ""};
        }
        if (has(w, "షేర్", "పంపు", "share", "send")) return new String[]{"share", ""};
        if (has(w, "ముఖం", "ముఖాలు", "faces", "face") && has(w, "దాచు", "బ్లర్", "blur", "hide", "కనిపించకుండా")) return new String[]{"hide_faces", ""};
        if (has(w, "నంబర్ ప్లేట్", "ప్లేట్", "plate")) return new String[]{"hide_plates", ""};
        if (has(w, "చిరునామా", "అడ్రస్", "address")) return new String[]{"hide_address", ""};
        if (has(w, "నేపథ్యం", "బ్యాక్‌గ్రౌండ్", "బ్యాక్ గ్రౌండ్", "background")) {
            if (has(w, "తెలుపు", "తెల్ల", "white")) return new String[]{"bg", "white"};
            if (has(w, "బ్లర్", "blur", "మసక")) return new String[]{"bg", "blur"};
            return new String[]{"bg", ""};
        }
        if (has(w, "నలుపు తెలుపు", "నలుపు-తెలుపు", "బ్లాక్ అండ్ వైట్", "black and white", "black & white", "b&w")) return new String[]{"look", "4"};
        if (has(w, "సెపియా", "sepia", "పాత ఫోటో")) return new String[]{"look", "6"};
        for (int i = 1; i < LOOKS.length; i++) if (w.contains(LOOKS[i].name.toLowerCase(Locale.ROOT))) return new String[]{"look", String.valueOf(i)};
        if (has(w, "లుక్ తీసేయి", "సహజం", "no look", "లుక్ వద్దు")) return new String[]{"look", "0"};
        if (has(w, "సరిచేయి", "బాగు చేయి", "బాగా చేయి", "ఆటో", "auto", "fix", "enhance", "మెరుగు")) return new String[]{"fix", ""};
        if (has(w, "వెలుగు", "బ్రైట్", "bright", "light", "కాంతి")) return new String[]{"light", up ? "+" : down ? "-" : "+"};
        if (has(w, "చీకటి", "dark")) return new String[]{"light", "-"};
        if (has(w, "కాంట్రాస్ట్", "contrast")) return new String[]{"contrast", down ? "-" : "+"};
        if (has(w, "వెచ్చ", "warm")) return new String[]{"warmth", "+"};
        if (has(w, "చల్ల", "cool", "cold")) return new String[]{"warmth", "-"};
        if (has(w, "పదును", "షార్ప్", "sharp", "బ్లర్ సరి", "మసక సరి")) return new String[]{"sharp", "+"};
        if (has(w, "గింజలు", "నాయిస్", "noise", "grain")) return new String[]{"noise", "+"};
        if (has(w, "రంగు", "color", "colour", "saturation")) return new String[]{"color", down ? "-" : "+"};
        if (has(w, "నిటారు", "straight", "level")) return new String[]{"straight", ""};
        if (has(w, "తిప్పు", "rotate", "turn")) return new String[]{"rotate", ""};
        if (has(w, "అద్దం", "mirror", "flip")) return new String[]{"flip", ""};
        if (has(w, "dp", "డీపీ", "చతురస్రం", "square", "ప్రొఫైల్")) return new String[]{"size", "2"};
        if (has(w, "స్టేటస్", "status", "స్టోరీ", "story")) return new String[]{"size", "3"};
        if (has(w, "4x6", "4×6", "4 బై 6", "4 by 6", "పోస్ట్ కార్డ్")) return new String[]{"size", "4"};
        if (has(w, "a4", "ఏ4", "ఏ 4")) return new String[]{"size", "6"};
        if (has(w, "కట్", "crop", "కత్తిరించు")) return new String[]{"crop", ""};
        m = Pattern.compile("(.+?)\\s+(?:అని రాయి|అని రాసి|అని టెక్స్ట్)").matcher(w.trim());
        if (m.find() && !m.group(1).trim().isEmpty()) return new String[]{"text", m.group(1).trim()};
        return null;
    }

    static boolean has(String w, String... any) {
        for (String a : any) if (w.contains(a)) return true;
        return false;
    }
}
