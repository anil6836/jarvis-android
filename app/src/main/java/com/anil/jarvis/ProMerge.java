package com.anil.jarvis;

import java.util.List;

/**
 * 📸 Our own "many photos into one" for the pro camera, used only when the phone does not give Samsung's own Night / HDR
 * to other apps (the capability check says which): a few full-size frames (NV21: the brightness plane, then V/U pairs at
 * half size) are lined up against the first (the hand moves a little between them), then
 * <ul>
 *   <li>🌙 night / less noise: averaged, a pixel that differs too much from the first frame (something moved) left out;</li>
 *   <li>🌅 HDR: darker / normal / brighter frames blended, each pixel taken mostly from the frame where it is best lit
 *       (weights smoothed so no seams show).</li>
 * </ul>
 * Pure Java on byte arrays (no Android), desk-tested. Only shifts are matched (not turns): good for a hand-held burst.
 */
final class ProMerge {
    private ProMerge() {}

    /** Brightness at (x, y) of an NV21 frame. */
    private static int y(byte[] f, int w, int x, int yy) { return f[yy * w + x] & 255; }

    /** A brightness picture made `k` times smaller (box average). */
    static int[] small(byte[] f, int w, int h, int k) {
        int sw = w / k, sh = h / k;
        int[] out = new int[sw * sh];
        for (int sy = 0; sy < sh; sy++) for (int sx = 0; sx < sw; sx++) {
            int s = 0;
            for (int j = 0; j < k; j++) {
                int row = (sy * k + j) * w + sx * k;
                for (int i = 0; i < k; i++) s += f[row + i] & 255;
            }
            out[sy * sw + sx] = s / (k * k);
        }
        return out;
    }

    /** The shift (dx, dy) near (cx, cy) within ±r that makes img(x + dx, y + dy) look most like ref(x, y). */
    static int[] search(int[] ref, int[] img, int w, int h, int cx, int cy, int r) {
        int mx = w / 8 + r, my = h / 8 + r; // (compare the middle part, away from the edges)
        long best = Long.MAX_VALUE;
        int bx = cx, by = cy;
        for (int dy = cy - r; dy <= cy + r; dy++) for (int dx = cx - r; dx <= cx + r; dx++) {
            long s = 0;
            int n = 0;
            for (int yy = my; yy < h - my; yy += 2) {
                int y2 = yy + dy;
                if (y2 < 0 || y2 >= h) continue;
                for (int xx = mx; xx < w - mx; xx += 2) {
                    int x2 = xx + dx;
                    if (x2 < 0 || x2 >= w) continue;
                    s += Math.abs(ref[yy * w + xx] - img[y2 * w + x2]);
                    n++;
                }
            }
            if (n == 0) continue;
            long norm = s * 1024 / n;
            if (norm < best || norm == best && Math.abs(dx) + Math.abs(dy) < Math.abs(bx) + Math.abs(by)) { best = norm; bx = dx; by = dy; }
        }
        return new int[]{bx, by};
    }

    /**
     * How far `img` moved against `ref` (full-size pixels, even numbers so the colour half-plane follows): first on an
     * 8× smaller picture (±12 → ±96 px), then refined on a 2× smaller one.
     */
    static int[] shift(byte[] ref, byte[] img, int w, int h) {
        int k1 = 8, k2 = 2;
        if (w / k1 < 16 || h / k1 < 16) return new int[]{0, 0};
        int[] a = small(ref, w, h, k1), b = small(img, w, h, k1);
        int[] c = search(a, b, w / k1, h / k1, 0, 0, 12);
        int[] a2 = small(ref, w, h, k2), b2 = small(img, w, h, k2);
        int f = k1 / k2;
        int[] d = search(a2, b2, w / k2, h / k2, c[0] * f, c[1] * f, 3);
        return new int[]{d[0] * k2, d[1] * k2};
    }

    /**
     * 🌙 Averaged frames (all the same size, NV21), lined up by `shifts` (shift[i] for frame i; frame 0 is {0, 0}). A
     * pixel more than `reject` away from frame 0's is left out (a moving thing stays sharp from frame 0).
     */
    static byte[] average(List<byte[]> frames, int w, int h, int[][] shifts, int reject) {
        int n = frames.size();
        byte[] ref = frames.get(0);
        byte[] out = new byte[w * h * 3 / 2];
        for (int yy = 0; yy < h; yy++) {
            for (int xx = 0; xx < w; xx++) {
                int r = ref[yy * w + xx] & 255, s = r, c = 1;
                for (int i = 1; i < n; i++) {
                    int x2 = xx + shifts[i][0], y2 = yy + shifts[i][1];
                    if (x2 < 0 || y2 < 0 || x2 >= w || y2 >= h) continue;
                    int v = frames.get(i)[y2 * w + x2] & 255;
                    if (Math.abs(v - r) <= reject) { s += v; c++; }
                }
                out[yy * w + xx] = (byte) ((s + c / 2) / c);
            }
        }
        int cw = w / 2, ch = h / 2, base = w * h;
        for (int yy = 0; yy < ch; yy++) {
            for (int xx = 0; xx < cw; xx++) {
                int o = base + yy * w + xx * 2;
                int rv = ref[o] & 255, ru = ref[o + 1] & 255, sv = rv, su = ru, c = 1;
                for (int i = 1; i < n; i++) {
                    int x2 = xx + shifts[i][0] / 2, y2 = yy + shifts[i][1] / 2;
                    if (x2 < 0 || y2 < 0 || x2 >= cw || y2 >= ch) continue;
                    int o2 = base + y2 * w + x2 * 2;
                    byte[] f = frames.get(i);
                    int v = f[o2] & 255, u = f[o2 + 1] & 255;
                    if (Math.abs(v - rv) + Math.abs(u - ru) <= reject) { sv += v; su += u; c++; }
                }
                out[o] = (byte) ((sv + c / 2) / c);
                out[o + 1] = (byte) ((su + c / 2) / c);
            }
        }
        return out;
    }

    /**
     * 🌅 Frames taken darker / normal / brighter, blended: each pixel mostly from the frame where it is nearest the
     * middle brightness. The weights are worked out on a 16× smaller picture and smoothed, so the change from frame to
     * frame is gentle (no seams).
     */
    static byte[] fuse(List<byte[]> frames, int w, int h, int[][] shifts) {
        int n = frames.size(), k = 16, sw = Math.max(1, w / k), sh = Math.max(1, h / k);
        float[][] wt = new float[n][];
        for (int i = 0; i < n; i++) {
            int[] s = small(frames.get(i), w, h, k);
            float[] m = new float[sw * sh];
            for (int yy = 0; yy < sh; yy++) for (int xx = 0; xx < sw; xx++) {
                int x2 = xx + Math.round(shifts[i][0] / (float) k), y2 = yy + Math.round(shifts[i][1] / (float) k);
                x2 = Math.max(0, Math.min(sw - 1, x2));
                y2 = Math.max(0, Math.min(sh - 1, y2));
                float v = (s[y2 * sw + x2] - 128f) / 51f;
                m[yy * sw + xx] = (float) Math.exp(-0.5 * v * v) + 1e-3f;
            }
            wt[i] = blur(blur(m, sw, sh, 2), sw, sh, 2);
        }
        // normalise
        for (int p = 0; p < sw * sh; p++) {
            float t = 0;
            for (int i = 0; i < n; i++) t += wt[i][p];
            for (int i = 0; i < n; i++) wt[i][p] /= t;
        }
        byte[] out = new byte[w * h * 3 / 2];
        float[] wp = new float[n];
        for (int yy = 0; yy < h; yy++) {
            float fy = Math.max(0, Math.min(sh - 1.001f, (yy + 0.5f) / k - 0.5f));
            int y0 = (int) fy;
            float ay = fy - y0;
            for (int xx = 0; xx < w; xx++) {
                float fx = Math.max(0, Math.min(sw - 1.001f, (xx + 0.5f) / k - 0.5f));
                int x0 = (int) fx;
                float ax = fx - x0;
                float acc = 0, tot = 0;
                for (int i = 0; i < n; i++) {
                    float[] m = wt[i];
                    int y1 = Math.min(sh - 1, y0 + 1), x1 = Math.min(sw - 1, x0 + 1);
                    float v = (m[y0 * sw + x0] * (1 - ax) + m[y0 * sw + x1] * ax) * (1 - ay) + (m[y1 * sw + x0] * (1 - ax) + m[y1 * sw + x1] * ax) * ay;
                    int x2 = xx + shifts[i][0], y2 = yy + shifts[i][1];
                    if (x2 < 0 || y2 < 0 || x2 >= w || y2 >= h) { x2 = xx; y2 = yy; }
                    acc += v * (frames.get(i)[y2 * w + x2] & 255);
                    tot += v;
                    if ((yy & 1) == 0 && (xx & 1) == 0) wp[i] = v;
                }
                out[yy * w + xx] = (byte) Math.max(0, Math.min(255, Math.round(acc / Math.max(1e-6f, tot))));
                if ((yy & 1) == 0 && (xx & 1) == 0) { // the colour pair for this 2 × 2 block, with the same weights
                    int cx = xx / 2, cy = yy / 2, base = w * h;
                    float sv = 0, su = 0, st = 0;
                    for (int i = 0; i < n; i++) {
                        int x2 = cx + shifts[i][0] / 2, y2 = cy + shifts[i][1] / 2;
                        if (x2 < 0 || y2 < 0 || x2 >= w / 2 || y2 >= h / 2) { x2 = cx; y2 = cy; }
                        int o2 = base + y2 * w + x2 * 2;
                        byte[] f = frames.get(i);
                        sv += wp[i] * (f[o2] & 255);
                        su += wp[i] * (f[o2 + 1] & 255);
                        st += wp[i];
                    }
                    int o = base + cy * w + cx * 2;
                    out[o] = (byte) Math.round(sv / Math.max(1e-6f, st));
                    out[o + 1] = (byte) Math.round(su / Math.max(1e-6f, st));
                }
            }
        }
        return out;
    }

    /** A box blur of radius r. */
    static float[] blur(float[] m, int w, int h, int r) {
        float[] t = new float[m.length], o = new float[m.length];
        for (int yy = 0; yy < h; yy++) for (int xx = 0; xx < w; xx++) {
            float s = 0; int c = 0;
            for (int i = -r; i <= r; i++) { int x2 = xx + i; if (x2 < 0 || x2 >= w) continue; s += m[yy * w + x2]; c++; }
            t[yy * w + xx] = s / c;
        }
        for (int yy = 0; yy < h; yy++) for (int xx = 0; xx < w; xx++) {
            float s = 0; int c = 0;
            for (int i = -r; i <= r; i++) { int y2 = yy + i; if (y2 < 0 || y2 >= h) continue; s += t[y2 * w + xx]; c++; }
            o[yy * w + xx] = s / c;
        }
        return o;
    }
}
