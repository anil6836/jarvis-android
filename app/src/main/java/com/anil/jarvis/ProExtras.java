package com.anil.jarvis;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 📷 Pro camera extras (camera + studio build 8, 4 Dec 2026): the plain number work behind 🌌 long exposure (many
 * frames into one: average for silky water, "brighter wins" for light trails), ⏱️ time-lapse, 🏃 hyperlapse (the
 * least-shaky frames, then the path smoothed), 🎯 following a person (the crop's path), 🎬 "ఈ వీడియో లాగా తీయి" (cuts
 * and camera moves read from a video) and 📱 the remote's page. No Android here (desk-tested).
 */
final class ProExtras {
    private ProExtras() {}

    // ================================================================ 🌌 long exposure

    static final int MEAN = 0, TRAILS = 1;
    static final int[] SECONDS = {4, 8, 15, 30};
    static final String[][] KINDS = {{"trails", "🚗 లైట్ గీతలు (రాత్రి బండ్లు)"}, {"silky", "💧 నీళ్ళు / మేఘాలు మెత్తగా"}};

    /**
     * Frames (NV21) added together: the average of all, and for light trails also the brightest each pixel ever was —
     * where something bright passed (much brighter than the average) the brightest wins, elsewhere the clean average.
     */
    static final class Stack {
        final int w, h, kind;
        int n;
        final int[] sy, svu;   // sums: Y per pixel, V/U per 2×2 block
        final byte[] my, mvu;  // brightest Y, and the V/U of the brightest block
        final int[] bm;        // the brightest 2×2 block's Y sum

        Stack(int w, int h, int kind) {
            this.w = w & ~1;
            this.h = h & ~1;
            this.kind = kind;
            int pix = this.w * this.h, cb = (this.w / 2) * (this.h / 2);
            sy = new int[pix];
            svu = new int[cb * 2];
            if (kind == TRAILS) { my = new byte[pix]; mvu = new byte[cb * 2]; bm = new int[cb]; } else { my = null; mvu = null; bm = null; }
        }

        /** One more frame (NV21 of the size given at the start). */
        void add(byte[] nv) {
            int pix = w * h, cw = w / 2, ch = h / 2;
            n++;
            for (int i = 0; i < pix; i++) sy[i] += nv[i] & 255;
            for (int j = 0; j < cw * ch * 2; j++) svu[j] += nv[pix + j] & 255;
            if (kind != TRAILS) return;
            for (int i = 0; i < pix; i++) { int y = nv[i] & 255; if (y > (my[i] & 255)) my[i] = (byte) y; }
            for (int by = 0; by < ch; by++) for (int bx = 0; bx < cw; bx++) {
                int i0 = by * 2 * w + bx * 2;
                int s = (nv[i0] & 255) + (nv[i0 + 1] & 255) + (nv[i0 + w] & 255) + (nv[i0 + w + 1] & 255);
                int j = by * cw + bx;
                if (s > bm[j] || n == 1) { bm[j] = s; mvu[j * 2] = nv[pix + j * 2]; mvu[j * 2 + 1] = nv[pix + j * 2 + 1]; }
            }
        }

        /** The picture (NV21); null when no frames came. */
        byte[] result() {
            if (n == 0) return null;
            int pix = w * h, cw = w / 2, ch = h / 2;
            byte[] out = new byte[pix * 3 / 2];
            int half = n / 2;
            for (int i = 0; i < pix; i++) {
                int mean = (sy[i] + half) / n;
                int y = mean;
                if (kind == TRAILS) { int mx = my[i] & 255; if (mx - mean > TRAIL_GAP) y = mx; }
                out[i] = (byte) y;
            }
            for (int by = 0; by < ch; by++) for (int bx = 0; bx < cw; bx++) {
                int j = by * cw + bx;
                boolean trail = false;
                if (kind == TRAILS) {
                    int i0 = by * 2 * w + bx * 2;
                    int meanBlock = (sy[i0] + sy[i0 + 1] + sy[i0 + w] + sy[i0 + w + 1] + half) / n;
                    trail = bm[j] - meanBlock > TRAIL_GAP * 4;
                }
                out[pix + j * 2] = trail ? mvu[j * 2] : (byte) ((svu[j * 2] + half) / n);
                out[pix + j * 2 + 1] = trail ? mvu[j * 2 + 1] : (byte) ((svu[j * 2 + 1] + half) / n);
            }
            return out;
        }
    }

    /** How much brighter than the average a pixel must have been to count as a passing light. */
    static final int TRAIL_GAP = 28;

    // ================================================================ colours (YUV → ARGB)

    /** NV21 (camera, full range) → ARGB. */
    static void nv21ToArgb(byte[] nv, int w, int h, int[] out) {
        int pix = w * h;
        for (int y = 0; y < h; y++) {
            int uvRow = pix + (y >> 1) * w;
            for (int x = 0; x < w; x++) {
                int Y = nv[y * w + x] & 255;
                int k = uvRow + (x & ~1);
                int V = (nv[k] & 255) - 128, U = (nv[k + 1] & 255) - 128;
                out[y * w + x] = argb(Y + 1.402f * V, Y - 0.344f * U - 0.714f * V, Y + 1.772f * U);
            }
        }
    }

    /** A video frame's YUV (limited range, BT.709: phone videos) at (Y, U, V) → ARGB. */
    static int video709(int Y, int U, int V) {
        float y = 1.164f * (Y - 16), u = U - 128, v = V - 128;
        return argb(y + 1.793f * v, y - 0.213f * u - 0.533f * v, y + 2.112f * u);
    }

    static int argb(float r, float g, float b) {
        int R = (int) (r + 0.5f), G = (int) (g + 0.5f), B = (int) (b + 0.5f);
        R = R < 0 ? 0 : R > 255 ? 255 : R;
        G = G < 0 ? 0 : G > 255 ? 255 : G;
        B = B < 0 ? 0 : B > 255 ? 255 : B;
        return 0xFF000000 | (R << 16) | (G << 8) | B;
    }

    // ================================================================ small grey pictures, shifts, cuts

    /** A gw × gh grey picture (box average) from a brightness plane (rowStride, pixelStride). */
    static float[] small(byte[] y, int w, int h, int rowStride, int pixStride, int gw, int gh) {
        float[] g = new float[gw * gh];
        for (int gy = 0; gy < gh; gy++) {
            int y0 = gy * h / gh, y1 = Math.max(y0 + 1, (gy + 1) * h / gh);
            int sy = Math.max(1, (y1 - y0) / 3);
            for (int gx = 0; gx < gw; gx++) {
                int x0 = gx * w / gw, x1 = Math.max(x0 + 1, (gx + 1) * w / gw);
                int sx = Math.max(1, (x1 - x0) / 3);
                int s = 0, n = 0;
                for (int yy = y0; yy < y1; yy += sy) for (int xx = x0; xx < x1; xx += sx) { s += y[yy * rowStride + xx * pixStride] & 255; n++; }
                g[gy * gw + gx] = n == 0 ? 0 : s / (float) n;
            }
        }
        return g;
    }

    /** Mean difference of two grey pictures (a cut when it jumps). */
    static float diff(float[] a, float[] b) {
        double s = 0;
        for (int i = 0; i < a.length; i++) s += Math.abs(a[i] - b[i]);
        return (float) (s / a.length);
    }

    /**
     * How far b's picture moved from a's: {dx, dy, cost} in small-picture pixels (b(x + d) ≈ a(x)), searched ±r and
     * refined between pixels.
     */
    static float[] shift(float[] a, float[] b, int w, int h, int r) {
        float[][] cost = new float[2 * r + 1][2 * r + 1];
        float best = Float.MAX_VALUE;
        int bx = 0, by = 0;
        int m = r; // (only the middle part, so every shift sees the same pixels)
        for (int dy = -r; dy <= r; dy++) for (int dx = -r; dx <= r; dx++) {
            double s = 0;
            int n = 0;
            for (int y = m; y < h - m; y += 1) for (int x = m; x < w - m; x += 1) {
                s += Math.abs(a[y * w + x] - b[(y + dy) * w + (x + dx)]);
                n++;
            }
            float c = n == 0 ? Float.MAX_VALUE : (float) (s / n);
            cost[dy + r][dx + r] = c;
            if (c < best) { best = c; bx = dx; by = dy; }
        }
        float fx = bx, fy = by;
        if (bx > -r && bx < r) fx += parabola(cost[by + r][bx + r - 1], best, cost[by + r][bx + r + 1]);
        if (by > -r && by < r) fy += parabola(cost[by + r - 1][bx + r], best, cost[by + r + 1][bx + r]);
        return new float[]{fx, fy, best};
    }

    private static float parabola(float l, float c, float r) {
        float d = l - 2 * c + r;
        if (d <= 1e-6f) return 0;
        return Math.max(-0.5f, Math.min(0.5f, 0.5f * (l - r) / d));
    }

    /** How much bigger b's middle is than a's (1.02 = moved closer / zoomed in), of {0.94 … 1.06}. */
    static float zoom(float[] a, float[] b, int w, int h) {
        float best = 1f, bc = Float.MAX_VALUE;
        for (float s = 0.94f; s <= 1.0601f; s += 0.015f) {
            double c = 0;
            int n = 0;
            float cx = (w - 1) / 2f, cy = (h - 1) / 2f;
            for (int y = h / 6; y < h - h / 6; y++) for (int x = w / 6; x < w - w / 6; x++) {
                float sx = cx + (x - cx) * s, sy = cy + (y - cy) * s; // b at (x) shows a at (cx + (x−cx)/s): compare a(x) with b(scaled)
                c += Math.abs(a[y * w + x] - bilinear(b, w, h, sx, sy));
                n++;
            }
            float cc = (float) (c / Math.max(1, n));
            if (cc < bc) { bc = cc; best = s; }
        }
        return best;
    }

    static float bilinear(float[] g, int w, int h, float x, float y) {
        x = Math.max(0, Math.min(w - 1.001f, x));
        y = Math.max(0, Math.min(h - 1.001f, y));
        int x0 = (int) x, y0 = (int) y;
        float fx = x - x0, fy = y - y0;
        float a = g[y0 * w + x0] * (1 - fx) + g[y0 * w + x0 + 1] * fx, b = g[(y0 + 1) * w + x0] * (1 - fx) + g[(y0 + 1) * w + x0 + 1] * fx;
        return a * (1 - fy) + b * fy;
    }

    // ================================================================ paths (smoothing, gaps, crops)

    /** Moving average of radius r (the ends use what there is). */
    static float[] smooth(float[] v, int r) {
        int n = v.length;
        float[] out = new float[n];
        double[] pre = new double[n + 1];
        for (int i = 0; i < n; i++) pre[i + 1] = pre[i] + v[i];
        for (int i = 0; i < n; i++) {
            int a = Math.max(0, i - r), b = Math.min(n - 1, i + r);
            out[i] = (float) ((pre[b + 1] - pre[a]) / (b - a + 1));
        }
        return out;
    }

    /** Running total (a path from steps). */
    static float[] cumulative(float[] steps) {
        float[] p = new float[steps.length];
        float s = 0;
        for (int i = 0; i < steps.length; i++) { s += steps[i]; p[i] = s; }
        return p;
    }

    /** Missing values (NaN) filled from their neighbours (straight line between, the ends held); all missing = fill. */
    static float[] fillGaps(float[] v, float fill) {
        int n = v.length;
        float[] out = Arrays.copyOf(v, n);
        int first = -1;
        for (int i = 0; i < n; i++) if (!Float.isNaN(v[i])) { first = i; break; }
        if (first < 0) { Arrays.fill(out, fill); return out; }
        for (int i = 0; i < first; i++) out[i] = v[first];
        int last = first;
        for (int i = first + 1; i < n; i++) {
            if (Float.isNaN(v[i])) continue;
            for (int k = last + 1; k < i; k++) out[k] = v[last] + (v[i] - v[last]) * (k - last) / (float) (i - last);
            last = i;
        }
        for (int i = last + 1; i < n; i++) out[i] = v[last];
        return out;
    }

    /** The crop window's start (0..1−size) that keeps centre c (0..1) in its middle as far as the picture allows. */
    static float cropStart(float c, float size) { return Math.max(0, Math.min(1 - size, c - size / 2)); }

    /** Stabilising offsets: how far each frame's crop moves (path − smooth path), kept within ±max. */
    static float[] offsets(float[] path, float[] smooth, float max) {
        float[] o = new float[path.length];
        for (int i = 0; i < o.length; i++) o[i] = Math.max(-max, Math.min(max, path[i] - smooth[i]));
        return o;
    }

    // ================================================================ 🏃 hyperlapse: the least-shaky frame near each step

    static final int[] SPEEDS = {4, 8, 16};

    /** Picks one frame near every speed-th one: the one that moved least from the last pick. */
    static final class HyperPick {
        final int speed, win, gw, gh;
        int next;
        private float[] last;
        private int best = -1;
        private float bestCost;
        private float[] bestGray, bestShift;
        final List<Integer> chosen = new ArrayList<>();
        final List<float[]> shifts = new ArrayList<>(); // (from the previous pick: dx, dy in small pixels)

        HyperPick(int speed, int gw, int gh) {
            this.speed = Math.max(1, speed);
            this.win = Math.max(0, speed / 4);
            this.gw = gw;
            this.gh = gh;
        }

        /** Is frame i worth looking at (inside a window not yet closed)? Saves turning the others into pictures. */
        boolean wants(int i) {
            int k = Math.round(i / (float) speed);
            return k >= next && Math.abs(i - k * speed) <= win;
        }

        void offer(int i, float[] gray) {
            while (i > next * speed + win) { close(); next++; }
            int t = next * speed;
            if (i < t - win) return;
            float[] s = last == null ? new float[]{0, 0, 0} : shift(last, gray, gw, gh, Math.max(3, gw / 16));
            float cost = (float) Math.hypot(s[0], s[1]) + s[2] * 0.02f;
            if (best < 0 || cost < bestCost) { best = i; bestCost = cost; bestGray = gray; bestShift = s; }
        }

        /** No more frames. */
        void finish() { close(); }

        private void close() {
            if (best < 0) return;
            chosen.add(best);
            shifts.add(new float[]{bestShift[0], bestShift[1]});
            last = bestGray;
            best = -1;
            bestGray = null;
        }
    }

    // ================================================================ ⏱️ time-lapse

    static final int[] INTERVALS = {1, 2, 5, 10}; // seconds between pictures
    static final int LAPSE_FPS = 30;

    /** "⏱️ 120 ఫోటోలు · 4 సెకన్ల వీడియో". */
    static String lapseLine(int frames) {
        float s = frames / (float) LAPSE_FPS;
        return "⏱️ " + frames + " ఫోటోలు · " + (s < 10 ? String.format(Locale.ROOT, "%.1f", s) : String.valueOf(Math.round(s))) + " సెకన్ల వీడియో";
    }

    /** How long to film for a video of this many seconds at this gap: minutes. */
    static float minutesFor(int videoSeconds, int intervalS) { return videoSeconds * LAPSE_FPS * intervalS / 60f; }

    // ================================================================ 🎬 "ఈ వీడియో లాగా తీయి": shots and moves

    static final int STILL = 0, PAN_R = 1, PAN_L = 2, TILT_U = 3, TILT_D = 4, PUSH = 5, PULL = 6;
    static final String[] MOVE = {"📷 కదలకుండా (స్టాండ్ / స్థిరంగా)", "➡️ కుడివైపు తిప్పండి (పాన్)", "⬅️ ఎడమవైపు తిప్పండి (పాన్)",
            "⬆️ పైకి తిప్పండి (టిల్ట్)", "⬇️ కిందికి తిప్పండి (టిల్ట్)", "🚶 ముందుకి నడవండి / దగ్గరికి (పుష్-ఇన్)", "🔙 వెనక్కి నడవండి (పుల్-ఔట్)"};
    static final float FOV_DEG = 66f; // (the main camera's width, about)

    static final class Shot {
        int move = STILL;
        float seconds, degPerSec, zoom = 1f;

        String line(int i, int n) {
            return "షాట్ " + (i + 1) + " / " + n + ": " + MOVE[move] + (move == STILL || move == PUSH || move == PULL ? "" : " · " + speedWord(degPerSec))
                    + " · " + String.format(Locale.ROOT, "%.1f", seconds) + " సె";
        }
    }

    static String speedWord(float degPerSec) { return degPerSec < 6 ? "నెమ్మదిగా" : degPerSec < 15 ? "మామూలు వేగంతో" : "వేగంగా"; }

    /**
     * The shots of a video from its sampled frames (fps a second): cuts where the picture jumps, then each shot's
     * camera move from the summed shifts / zoom. dx, dy (small pixels, upright) and zooms are per sample step (index 0
     * unused); diffs too.
     */
    static List<Shot> shots(float[] dx, float[] dy, float[] zooms, float[] diffs, float fps, int gw) {
        int n = dx.length;
        List<Integer> starts = new ArrayList<>();
        starts.add(0);
        float[] sorted = Arrays.copyOf(diffs, n);
        Arrays.sort(sorted);
        float med = n == 0 ? 0 : sorted[n / 2];
        for (int i = 1; i < n; i++) if (diffs[i] > Math.max(28, med * 3.5f) && i - starts.get(starts.size() - 1) >= Math.max(2, Math.round(fps * 0.6f))) starts.add(i);
        List<Shot> out = new ArrayList<>();
        float degPerPx = FOV_DEG / Math.max(1, gw);
        for (int k = 0; k < starts.size(); k++) {
            int a = starts.get(k), b = k + 1 < starts.size() ? starts.get(k + 1) : n;
            Shot s = new Shot();
            s.seconds = Math.max(0.5f, (b - a) / fps);
            float sx = 0, sy = 0;
            double lz = 0;
            for (int i = a + 1; i < b; i++) { sx += dx[i]; sy += dy[i]; lz += Math.log(Math.max(0.5f, zooms[i])); }
            s.zoom = (float) Math.exp(lz);
            float px = -sx * degPerPx, py = -sy * degPerPx; // (the picture moves left when the camera turns right)
            float dur = Math.max(0.5f, s.seconds);
            if (s.zoom > 1.08f) s.move = PUSH;
            else if (s.zoom < 1 / 1.08f) s.move = PULL;
            else if (Math.max(Math.abs(px), Math.abs(py)) < 4f) s.move = STILL;
            else if (Math.abs(px) >= Math.abs(py)) s.move = px > 0 ? PAN_R : PAN_L;
            else s.move = py > 0 ? TILT_D : TILT_U; // (picture moves up when the camera tilts down)
            s.degPerSec = (float) Math.hypot(px, py) / dur;
            out.add(s);
        }
        return out.size() > 12 ? new ArrayList<>(out.subList(0, 12)) : out;
    }

    /** Rotates a small-picture move into the upright picture (video rotation 0 / 90 / 180 / 270). */
    static float[] upright(float dx, float dy, int rotation) {
        switch (((rotation % 360) + 360) % 360) {
            case 90: return new float[]{-dy, dx};
            case 180: return new float[]{-dx, -dy};
            case 270: return new float[]{dy, -dx};
            default: return new float[]{dx, dy};
        }
    }

    /** While filming a pan / tilt: his turning speed against the shot's. */
    static String pace(float measuredDegPerSec, float targetDegPerSec) {
        if (targetDegPerSec <= 0.5f) return measuredDegPerSec > 6 ? "✋ కదలకండి" : "👍 స్థిరంగా";
        float r = measuredDegPerSec / targetDegPerSec;
        return r < 0.55f ? "🐇 ఇంకా వేగంగా" : r > 1.7f ? "🐢 ఇంకా నెమ్మదిగా" : "👍 సరిగ్గా";
    }

    static JSONObject pack(List<Shot> shots, String name) {
        JSONObject o = new JSONObject();
        try {
            JSONArray a = new JSONArray();
            for (Shot s : shots) a.put(new JSONObject().put("move", s.move).put("sec", (double) s.seconds).put("speed", (double) s.degPerSec).put("zoom", (double) s.zoom));
            o.put("name", name == null ? "" : name).put("shots", a);
        } catch (Exception ignored) {}
        return o;
    }

    static List<Shot> unpack(JSONObject o) {
        List<Shot> out = new ArrayList<>();
        JSONArray a = o == null ? null : o.optJSONArray("shots");
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x == null) continue;
            Shot s = new Shot();
            s.move = Math.max(0, Math.min(MOVE.length - 1, x.optInt("move")));
            s.seconds = (float) Math.max(0.5, x.optDouble("sec", 2));
            s.degPerSec = (float) x.optDouble("speed", 0);
            s.zoom = (float) x.optDouble("zoom", 1);
            out.add(s);
        }
        return out;
    }

    // ================================================================ 📱 the remote's page (another phone's browser, same Wi-Fi)

    /** A 6-digit key for the page's address (only who sees the camera screen can open it). */
    static String key(java.util.Random r) { return String.format(Locale.ROOT, "%06d", r.nextInt(1_000_000)); }

    static boolean keyOk(String query, String key) {
        if (query == null || key == null || key.isEmpty()) return false;
        for (String part : query.split("&")) if (part.equals("k=" + key)) return true;
        return false;
    }

    /** What a remote button asks for (null = not one of ours). */
    static String action(String query) {
        if (query == null) return null;
        for (String part : query.split("&")) {
            if (!part.startsWith("a=")) continue;
            String a = part.substring(2);
            return a.matches("shot|timer|rec|zin|zout") ? a : null;
        }
        return null;
    }

    static String page(String key) {
        return "<!doctype html><html lang=\"te\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<title>Jarvis కెమెరా రిమోట్</title><style>body{margin:0;background:#0b1520;color:#e8f1f8;font-family:sans-serif;text-align:center}"
                + "img{width:100%;max-height:70vh;object-fit:contain;background:#000}.row{display:flex;gap:8px;justify-content:center;padding:10px;flex-wrap:wrap}"
                + "button{font-size:20px;padding:14px 18px;border-radius:14px;border:0;background:#1d3a52;color:#fff}button.big{background:#f2b24c;color:#2a1a00;font-weight:bold}"
                + "#s{font-size:14px;color:#9fb3c8;padding:4px}</style></head><body>"
                + "<img id=\"v\" src=\"live?k=" + key + "\" alt=\"\"><div id=\"s\">Jarvis ప్రో కెమెరా · ఇదే Wi-Fi లో మాత్రమే</div>"
                + "<div class=\"row\"><button class=\"big\" onclick=\"go('shot')\">📸 తీయి</button><button onclick=\"go('timer')\">⏱️ 3 సె</button>"
                + "<button onclick=\"go('rec')\">🎬 వీడియో</button><button onclick=\"go('zout')\">➖</button><button onclick=\"go('zin')\">➕</button></div>"
                + "<script>function go(a){fetch('do?k=" + key + "&a='+a).then(r=>r.text()).then(t=>{document.getElementById('s').textContent=t}).catch(()=>{})}"
                + "</script></body></html>";
    }
}
