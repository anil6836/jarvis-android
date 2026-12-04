package com.anil.jarvis;

import java.util.Arrays;
import java.util.Random;

/**
 * 🧽 / 🩹 Filling a hole from the photo's own surroundings, on the phone (camera + studio build 4, 4 Dec 2026; ₹0, no
 * AI, nothing leaves the phone): patch matching at several sizes (PatchMatch, Barnes et al. 2009) with patch voting
 * (Wexler et al. 2007), started from a smooth "onion peel" fill. Good for small things (a paper on the floor, a spot,
 * a scratch, dust, a small stone); big things (people walking past, wires across the sky) need the picture AI of
 * build 5 — said honestly on the screen. Pure Java (desk-tested), deterministic for a given seed.
 */
final class StudioHeal {
    private StudioHeal() {}

    static final int HALF = 3; // patches of 7 × 7

    // ================================================================ the hole

    /** The hole of a brush stroke: discs of radius r (pixels) along the points (pixels: x, y pairs). */
    static boolean[] strokeHole(int w, int h, float[] pts, float r) {
        boolean[] m = new boolean[w * h];
        if (pts == null || pts.length < 2) return m;
        float step = Math.max(0.5f, r * 0.35f);
        for (int i = 0; i + 1 < pts.length; i += 2) {
            float x0 = pts[i], y0 = pts[i + 1];
            boolean more = i + 3 < pts.length;
            float x1 = more ? pts[i + 2] : x0, y1 = more ? pts[i + 3] : y0;
            int n = Math.max(1, (int) Math.ceil(Math.hypot(x1 - x0, y1 - y0) / step));
            for (int k = 0; k <= n; k++) { float t = k / (float) n; disc(m, w, h, x0 + (x1 - x0) * t, y0 + (y1 - y0) * t, r); }
        }
        return m;
    }

    static void disc(boolean[] m, int w, int h, float cx, float cy, float r) {
        if (r < 0.75f) { int x = (int) Math.floor(cx), y = (int) Math.floor(cy); if (x >= 0 && y >= 0 && x < w && y < h) m[y * w + x] = true; return; }
        int x0 = Math.max(0, (int) Math.floor(cx - r)), x1 = Math.min(w - 1, (int) Math.ceil(cx + r));
        int y0 = Math.max(0, (int) Math.floor(cy - r)), y1 = Math.min(h - 1, (int) Math.ceil(cy + r));
        float r2 = r * r;
        for (int y = y0; y <= y1; y++) {
            float dy = y + 0.5f - cy;
            for (int x = x0; x <= x1; x++) { float dx = x + 0.5f - cx; if (dx * dx + dy * dy <= r2) m[y * w + x] = true; }
        }
    }

    /** Grown by r pixels each way (a square, two passes). */
    static boolean[] dilate(boolean[] m, int w, int h, int r) {
        if (r <= 0) return m.clone();
        boolean[] t = new boolean[w * h], o = new boolean[w * h];
        for (int y = 0; y < h; y++) {
            int row = y * w, last = -1_000_000;
            for (int x = 0; x < w; x++) if (m[row + x]) last = x; else if (x - last <= r) t[row + x] = true;
            for (int x = 0; x < w; x++) if (m[row + x]) t[row + x] = true;
            last = 1_000_000;
            for (int x = w - 1; x >= 0; x--) if (m[row + x]) last = x; else if (last - x <= r) t[row + x] = true;
        }
        for (int x = 0; x < w; x++) {
            int last = -1_000_000;
            for (int y = 0; y < h; y++) if (t[y * w + x]) { last = y; o[y * w + x] = true; } else if (y - last <= r) o[y * w + x] = true;
            last = 1_000_000;
            for (int y = h - 1; y >= 0; y--) if (t[y * w + x]) last = y; else if (last - y <= r) o[y * w + x] = true;
        }
        return o;
    }

    /** {x0, y0, x1, y1} (x1 / y1 past the end) of the true pixels, or null. */
    static int[] bbox(boolean[] m, int w, int h) {
        int x0 = w, y0 = h, x1 = -1, y1 = -1;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) if (m[y * w + x]) { if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y; }
        return x1 < 0 ? null : new int[]{x0, y0, x1 + 1, y1 + 1};
    }

    static int count(boolean[] m) { int n = 0; for (boolean b : m) if (b) n++; return n; }

    // ================================================================ the fill

    private static final class Lv {
        final int w, h;
        final int[] r, g, b;
        final boolean[] hole;
        int[] nn; // per pixel: the matching source centre (index) for target centres, −1 otherwise

        Lv(int w, int h) { this.w = w; this.h = h; r = new int[w * h]; g = new int[w * h]; b = new int[w * h]; hole = new boolean[w * h]; }
    }

    /**
     * Fills the hole (true = to be made) in px (ARGB, w × h) from the rest of px. Only hole pixels change. Returns
     * false when nothing could be used (no known pixels at all).
     */
    static boolean fill(int[] px, int w, int h, boolean[] hole, long seed) {
        int n = w * h;
        if (n == 0 || count(hole) == 0) return true;
        if (count(hole) == n) return false;
        Lv top = new Lv(w, h);
        for (int i = 0; i < n; i++) { int c = px[i]; top.r[i] = (c >> 16) & 255; top.g[i] = (c >> 8) & 255; top.b[i] = c & 255; top.hole[i] = hole[i]; }
        // the sizes: halve while the hole is bigger than a few patches and the picture still has room for patches
        java.util.List<Lv> pyr = new java.util.ArrayList<>();
        pyr.add(top);
        while (pyr.size() < 9) {
            Lv l = pyr.get(pyr.size() - 1);
            int[] bb = bbox(l.hole, l.w, l.h);
            if (bb == null) break;
            if (Math.max(bb[2] - bb[0], bb[3] - bb[1]) <= 4 * HALF + 2) break;
            if (Math.min(l.w, l.h) / 2 < 4 * HALF + 4) break;
            pyr.add(down(l));
        }
        Random rnd = new Random(seed);
        Lv coarse = pyr.get(pyr.size() - 1);
        if (!peel(coarse)) return false;
        for (int li = pyr.size() - 1; li >= 0; li--) {
            Lv l = pyr.get(li);
            if (li < pyr.size() - 1) up(pyr.get(li + 1), l);
            int iters = li == pyr.size() - 1 ? 7 : li == 0 ? 3 : 5;
            solve(l, li < pyr.size() - 1 ? pyr.get(li + 1) : null, iters, rnd);
            if (li < pyr.size() - 1) pyr.get(li + 1).nn = null;
        }
        for (int i = 0; i < n; i++) if (hole[i]) px[i] = (px[i] & 0xFF000000) | (top.r[i] << 16) | (top.g[i] << 8) | top.b[i];
        return true;
    }

    /** Half the size: known children averaged; a pixel is hole when any child is. */
    private static Lv down(Lv a) {
        Lv o = new Lv((a.w + 1) / 2, (a.h + 1) / 2);
        for (int y = 0; y < o.h; y++) for (int x = 0; x < o.w; x++) {
            int sr = 0, sg = 0, sb = 0, k = 0;
            boolean hl = false;
            for (int dy = 0; dy < 2; dy++) for (int dx = 0; dx < 2; dx++) {
                int cx = 2 * x + dx, cy = 2 * y + dy;
                if (cx >= a.w || cy >= a.h) continue;
                int i = cy * a.w + cx;
                if (a.hole[i]) { hl = true; continue; }
                sr += a.r[i]; sg += a.g[i]; sb += a.b[i]; k++;
            }
            int j = y * o.w + x;
            o.hole[j] = hl || k == 0;
            if (k > 0) { o.r[j] = sr / k; o.g[j] = sg / k; o.b[j] = sb / k; }
        }
        return o;
    }

    /** The first guess on the smallest size: the hole filled ring by ring from its edge (averages of filled neighbours). */
    private static boolean peel(Lv l) {
        int w = l.w, h = l.h, n = w * h;
        boolean[] done = new boolean[n];
        int left = 0;
        for (int i = 0; i < n; i++) { done[i] = !l.hole[i]; if (l.hole[i]) left++; }
        if (left == n) return false;
        int[] ring = new int[n];
        while (left > 0) {
            int k = 0;
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (done[i]) continue;
                boolean near = false;
                for (int dy = -1; dy <= 1 && !near; dy++) for (int dx = -1; dx <= 1; dx++) {
                    int xx = x + dx, yy = y + dy;
                    if (xx >= 0 && yy >= 0 && xx < w && yy < h && done[yy * w + xx]) { near = true; break; }
                }
                if (near) ring[k++] = i;
            }
            if (k == 0) return false;
            for (int t = 0; t < k; t++) {
                int i = ring[t], x = i % w, y = i / w, sr = 0, sg = 0, sb = 0, c = 0;
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                    int xx = x + dx, yy = y + dy;
                    if (xx < 0 || yy < 0 || xx >= w || yy >= h) continue;
                    int j = yy * w + xx;
                    if (!done[j]) continue;
                    sr += l.r[j]; sg += l.g[j]; sb += l.b[j]; c++;
                }
                l.r[i] = sr / c; l.g[i] = sg / c; l.b[i] = sb / c;
            }
            for (int t = 0; t < k; t++) done[ring[t]] = true;
            left -= k;
        }
        return true;
    }

    /** The finer size's hole starts from the coarser answer (smoothly enlarged). */
    private static void up(Lv c, Lv f) {
        for (int y = 0; y < f.h; y++) for (int x = 0; x < f.w; x++) {
            int i = y * f.w + x;
            if (!f.hole[i]) continue;
            float cx = Math.max(0, Math.min(c.w - 1, (x - 0.5f) / 2f)), cy = Math.max(0, Math.min(c.h - 1, (y - 0.5f) / 2f));
            int x0 = (int) cx, y0 = (int) cy, x1 = Math.min(c.w - 1, x0 + 1), y1 = Math.min(c.h - 1, y0 + 1);
            float fx = cx - x0, fy = cy - y0;
            int a = y0 * c.w + x0, b = y0 * c.w + x1, d = y1 * c.w + x0, e = y1 * c.w + x1;
            f.r[i] = Math.round(lerp(lerp(c.r[a], c.r[b], fx), lerp(c.r[d], c.r[e], fx), fy));
            f.g[i] = Math.round(lerp(lerp(c.g[a], c.g[b], fx), lerp(c.g[d], c.g[e], fx), fy));
            f.b[i] = Math.round(lerp(lerp(c.b[a], c.b[b], fx), lerp(c.b[d], c.b[e], fx), fy));
        }
    }

    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }

    /** Matching + voting on one size. */
    private static void solve(Lv l, Lv coarser, int iters, Random rnd) {
        int w = l.w, h = l.h, n = w * h;
        // sources: patches that lie wholly in the known part
        int[] integ = new int[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) {
            int row = 0;
            for (int x = 0; x < w; x++) { row += l.hole[y * w + x] ? 1 : 0; integ[(y + 1) * (w + 1) + x + 1] = integ[y * (w + 1) + x + 1] + row; }
        }
        boolean[] valid = new boolean[n];
        int nv = 0;
        for (int y = HALF; y < h - HALF; y++) for (int x = HALF; x < w - HALF; x++) {
            int x0 = x - HALF, y0 = y - HALF, x1 = x + HALF + 1, y1 = y + HALF + 1;
            int s = integ[y1 * (w + 1) + x1] - integ[y0 * (w + 1) + x1] - integ[y1 * (w + 1) + x0] + integ[y0 * (w + 1) + x0];
            if (s == 0) { valid[y * w + x] = true; nv++; }
        }
        if (nv == 0) return; // (no whole patch to copy from: the smooth guess stays)
        int[] srcList = new int[nv];
        for (int i = 0, k = 0; i < n; i++) if (valid[i]) srcList[k++] = i;
        // targets: every patch that touches the hole
        boolean[] tgt = dilate(l.hole, w, h, HALF);
        int[] bb = bbox(tgt, w, h);
        if (bb == null) return;
        int nt = 0;
        for (boolean t : tgt) if (t) nt++;
        int[] tList = new int[nt];
        for (int y = bb[1], k = 0; y < bb[3]; y++) for (int x = bb[0]; x < bb[2]; x++) if (tgt[y * w + x]) tList[k++] = y * w + x;
        int[] nn = new int[n];
        Arrays.fill(nn, -1);
        int[] dist = new int[n];
        for (int p : tList) {
            int q = -1;
            if (coarser != null && coarser.nn != null) {
                int x = p % w, y = p / w, cx = Math.min(coarser.w - 1, x / 2), cy = Math.min(coarser.h - 1, y / 2);
                int cq = coarser.nn[cy * coarser.w + cx];
                if (cq >= 0) {
                    int qx = 2 * (cq % coarser.w) + (x & 1), qy = 2 * (cq / coarser.w) + (y & 1);
                    if (qx >= 0 && qy >= 0 && qx < w && qy < h && valid[qy * w + qx]) q = qy * w + qx;
                }
            }
            if (q < 0) q = srcList[rnd.nextInt(nv)];
            nn[p] = q;
            dist[p] = dist(l, p, q, Integer.MAX_VALUE);
        }
        for (int it = 0; it < iters; it++) {
            for (int pass = 0; pass < 2; pass++) {
                boolean fwd = (pass & 1) == 0;
                for (int k = 0; k < nt; k++) {
                    int p = tList[fwd ? k : nt - 1 - k];
                    int x = p % w, y = p / w;
                    int best = nn[p], bd = dist[p];
                    // propagation from the neighbour already done
                    int nx = fwd ? x - 1 : x + 1, ny = fwd ? y - 1 : y + 1;
                    if (nx >= 0 && nx < w && nn[y * w + nx] >= 0) {
                        int q = nn[y * w + nx] + (fwd ? 1 : -1);
                        if (q >= 0 && q < n && valid[q] && q != best && Math.abs((q % w) - (nn[y * w + nx] % w)) == 1) {
                            int d = dist(l, p, q, bd);
                            if (d < bd) { bd = d; best = q; }
                        }
                    }
                    if (ny >= 0 && ny < h && nn[ny * w + x] >= 0) {
                        int q = nn[ny * w + x] + (fwd ? w : -w);
                        if (q >= 0 && q < n && valid[q] && q != best) {
                            int d = dist(l, p, q, bd);
                            if (d < bd) { bd = d; best = q; }
                        }
                    }
                    // random search around the best, closer and closer
                    int bx = best % w, by = best / w;
                    for (int R = Math.max(w, h); R >= 1; R /= 2) {
                        int qx = bx + rnd.nextInt(2 * R + 1) - R, qy = by + rnd.nextInt(2 * R + 1) - R;
                        if (qx < HALF || qy < HALF || qx >= w - HALF || qy >= h - HALF) continue;
                        int q = qy * w + qx;
                        if (!valid[q] || q == best) continue;
                        int d = dist(l, p, q, bd);
                        if (d < bd) { bd = d; best = q; bx = qx; by = qy; }
                    }
                    nn[p] = best;
                    dist[p] = bd;
                }
            }
            // voting: each hole pixel = the patches over it, closer matches counting more
            int[] ds = new int[nt];
            for (int k = 0; k < nt; k++) ds[k] = dist[tList[k]];
            Arrays.sort(ds);
            double sigma2 = 2.0 * ds[nt / 2] + 49.0 * 3 * 4; // (a little floor: flat areas vote evenly)
            int[] nr = new int[n], ng = new int[n], nb = new int[n];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (!l.hole[i]) continue;
                double wr = 0, wg = 0, wb = 0, ws = 0;
                for (int dy = -HALF; dy <= HALF; dy++) {
                    int py = y - dy;
                    if (py < 0 || py >= h) continue;
                    for (int dx = -HALF; dx <= HALF; dx++) {
                        int pxx = x - dx;
                        if (pxx < 0 || pxx >= w) continue;
                        int p = py * w + pxx, q = nn[p];
                        if (q < 0) continue;
                        int s = q + dy * w + dx;
                        double wt = Math.exp(-dist[p] / sigma2);
                        wr += wt * l.r[s]; wg += wt * l.g[s]; wb += wt * l.b[s]; ws += wt;
                    }
                }
                if (ws > 0) { nr[i] = (int) Math.round(wr / ws); ng[i] = (int) Math.round(wg / ws); nb[i] = (int) Math.round(wb / ws); }
                else { nr[i] = l.r[i]; ng[i] = l.g[i]; nb[i] = l.b[i]; }
            }
            for (int i = 0; i < n; i++) if (l.hole[i]) { l.r[i] = nr[i]; l.g[i] = ng[i]; l.b[i] = nb[i]; }
            // the patches changed: their distances again
            for (int p : tList) dist[p] = dist(l, p, nn[p], Integer.MAX_VALUE);
        }
        l.nn = nn;
    }

    /** Squared colour difference of the patch at p (clamped at the picture's edge) and the patch at q (stops past 'stop'). */
    private static int dist(Lv l, int p, int q, int stop) {
        int w = l.w, h = l.h, px = p % w, py = p / w, qx = q % w, qy = q / w;
        int d = 0;
        for (int dy = -HALF; dy <= HALF; dy++) {
            int ty = py + dy;
            if (ty < 0) ty = 0; else if (ty >= h) ty = h - 1;
            int trow = ty * w, srow = (qy + dy) * w + qx;
            for (int dx = -HALF; dx <= HALF; dx++) {
                int tx = px + dx;
                if (tx < 0) tx = 0; else if (tx >= w) tx = w - 1;
                int i = trow + tx, j = srow + dx;
                int a = l.r[i] - l.r[j], b = l.g[i] - l.g[j], c = l.b[i] - l.b[j];
                d += a * a + b * b + c * c;
            }
            if (d >= stop) return d;
        }
        return d;
    }
}
