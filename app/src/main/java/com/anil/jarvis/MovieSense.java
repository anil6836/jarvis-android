package com.anil.jarvis;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 🎬 Jarvis వీడియో ఎడిటర్ (camera + studio build 9, 4 Dec 2026): the plain rules — a project (photos and clips in
 * order, Telugu title / captions / end card, our own themes, music, fixes), its timeline with transitions, photo
 * motion, his ₹0 voice edits, picking a shoot's highlights, finding shaky parts and a tilted horizon, colour
 * matrices, and the sound's filters / mixing. No Android here (desk-tested).
 */
final class MovieSense {
    private MovieSense() {}

    static final int PHOTO = 0, CLIP = 1;
    /** 🪄 ఆటో వీడియో (14 Dec): 🗺️ the trip's route card, 📊 the trip's numbers card, 🔲 2–4 shots together, 📸 a burst as stop-motion. */
    static final int MAP = 2, STATS = 3, GRID = 4, STOP = 5;
    static final long CARD_MS = 3500, STOP_FRAME_MS = 125;
    static final int M_AUTO = 0, M_IN = 1, M_OUT = 2, M_LEFT = 3, M_RIGHT = 4, M_NONE = 5;
    static final String[] MOTIONS = {"🤖 ఆటో", "🔍 దగ్గరికి", "🔭 దూరంగా", "⬅️ ఎడమకి", "➡️ కుడికి", "✋ కదలకుండా"};
    static final int MAX_ITEMS = 60;
    static final long MAX_MS = 5 * 60_000L, TITLE_MS = 2800, END_MS = 2800;

    static final class Item {
        int kind = PHOTO;
        String uri = "";
        long inMs, outMs, durMs;  // clips: the part used; the whole clip's length
        float photoSec;           // photos: 0 = the theme's
        String caption = "";
        int motion = M_AUTO;
        float horizon;            // degrees (+ turns the picture clockwise)
        boolean steady;
        long takenAt;
        boolean wide = true;
        // 🪄 (14 Dec)
        /** GRID: "kind|uri|inMs|outMs" per tile (2–4); STOP: the burst's photo uris. */
        final List<String> parts = new ArrayList<>();
        /** ⏩ the speed ramp: {srcStartMs, srcEndMs, speed}; empty = as it is. */
        final List<float[]> ramp = new ArrayList<>();
        /** 🎞️ photos: 3D motion (the phone's depth model). */
        boolean depth;
        /** 🌀 cinemagraph: the part of the clip that keeps moving {l, t, r, b} 0..1 of the picture; null = none. */
        float[] cine;
        /** ✍️ subtitles "startMs|endMs|text" (ms from the item's start). */
        final List<String> subs = new ArrayList<>();
        /** MAP / STATS: their data (JSON). */
        String info = "";
        /** 📱 photos in a reel: where the face / person is (0..1 across); NaN = the middle. */
        float focusX = Float.NaN;
    }

    static final class Project {
        String id = "", title = "", end = "", theme = "plain", aspect = "16:9", music = "", musicName = "";
        float musicVol = 0.8f, clipVol = 1f;
        boolean clipSound = true, wind, autoLight = true;
        int look, quality = 1080;
        long created;
        final List<Item> items = new ArrayList<>();
        // 🪄 (14 Dec)
        String template = "";   // vlog | bike | festive | memory
        boolean cuts;           // straight cuts (beat videos): no overlaps
        long[] beats = new long[0];
        boolean kinetic, match, privacy, follow = true, letterbox;
        String gen = "";        // 🎵 no song: Jarvis's own music in this mood
        String narr = "", narrText = "";  // 🎙️ the narration's sound file and its words
        String trip = "";       // the trip (JSON: line, times, speeds, start / end) for 🏍️ the dash overlay
        boolean dash;
    }

    // ================================================================ themes (our own)

    static final int T_CUT = 0, T_FADE = 1, T_SLIDE = 2, T_ZOOM = 3;

    static final class Theme {
        final String id, name;
        final int transition, titleColor, accent;
        final long transMs;
        final float photoSec;
        final int look;

        Theme(String id, String name, int transition, long transMs, float photoSec, int titleColor, int accent, int look) {
            this.id = id; this.name = name; this.transition = transition; this.transMs = transMs; this.photoSec = photoSec;
            this.titleColor = titleColor; this.accent = accent; this.look = look;
        }
    }

    static final Theme[] THEMES = {
            new Theme("plain", "✨ సాదా", T_FADE, 600, 3f, 0xFFFFFFFF, 0xFF74E4FF, 0),
            new Theme("festive", "🪔 పండుగ", T_FADE, 700, 3f, 0xFFFFE08A, 0xFFF2B24C, 1),
            new Theme("travel", "🏍️ ప్రయాణం", T_SLIDE, 500, 2.5f, 0xFFFFFFFF, 0xFF4FC3F7, 3),
            new Theme("memories", "📷 జ్ఞాపకాలు", T_FADE, 1000, 4f, 0xFFF5E6C8, 0xFFC9A66B, 4),
            new Theme("energy", "⚡ ఉత్సాహం", T_ZOOM, 250, 1.6f, 0xFFFFFFFF, 0xFFFF5A7A, 3)};

    static Theme theme(String id) {
        for (Theme t : THEMES) if (t.id.equals(id)) return t;
        return THEMES[0];
    }

    // ================================================================ sizes

    static final String[][] ASPECTS = {{"16:9", "🖥️ 16:9 (అడ్డం)"}, {"9:16", "📱 9:16 (రీల్ / స్టేటస్)"}, {"1:1", "⬜ 1:1"}};

    /** The video's size for this shape and quality (1080 / 720 / 480 = the short side). */
    static int[] outSize(String aspect, int quality) {
        int s = quality >= 1080 ? 1080 : quality >= 720 ? 720 : 480;
        int l = s * 16 / 9;
        l += l & 1;
        if ("9:16".equals(aspect)) return new int[]{s, l};
        if ("1:1".equals(aspect)) return new int[]{s, s};
        return new int[]{l, s};
    }

    // ================================================================ the timeline

    static long itemMs(Item it, Theme th) {
        if (it.kind == CLIP) return Math.max(300, it.ramp.isEmpty() ? it.outMs - it.inMs : AutoSense.rampMs(it.ramp));
        if (it.kind == MAP || it.kind == STATS) return it.photoSec > 0 ? Math.round(it.photoSec * 1000) : CARD_MS;
        if (it.kind == STOP) return Math.max(1500, it.parts.size() * STOP_FRAME_MS * 2);
        if (it.kind == GRID) {
            long m = Math.round((it.photoSec > 0 ? it.photoSec : th.photoSec + 0.6f) * 1000);
            for (String s : it.parts) { String[] f = s.split("\\|", 4); if (f.length == 4 && "1".equals(f[0])) try { m = Math.max(m, Long.parseLong(f[3]) - Long.parseLong(f[2])); } catch (Exception ignored) {} }
            return Math.min(15_000, m);
        }
        return Math.round((it.photoSec > 0 ? it.photoSec : th.photoSec) * 1000);
    }

    /** The overlap between item i and i+1 (the transition), never more than a third of either. */
    static long overlap(Project p, Theme th, int i) {
        if (th.transition == T_CUT || p.cuts || i + 1 >= p.items.size()) return 0;
        long a = itemMs(p.items.get(i), th), b = itemMs(p.items.get(i + 1), th);
        return Math.min(th.transMs, Math.min(a, b) / 3);
    }

    /** When each item starts (ms). */
    static long[] starts(Project p, Theme th) {
        int n = p.items.size();
        long[] s = new long[n];
        long t = 0;
        for (int i = 0; i < n; i++) {
            s[i] = t;
            t += itemMs(p.items.get(i), th) - overlap(p, th, i);
        }
        return s;
    }

    /** The items' part of the video (without the end card). */
    static long itemsMs(Project p, Theme th) {
        int n = p.items.size();
        if (n == 0) return 0;
        long[] s = starts(p, th);
        return s[n - 1] + itemMs(p.items.get(n - 1), th);
    }

    static long totalMs(Project p, Theme th) { return itemsMs(p, th) + (p.end == null || p.end.trim().isEmpty() ? 0 : END_MS); }

    /** What shows at t: {item index, local ms, alpha 0..1, slide −1..1 (for slide / zoom transitions)}; the end card = index −1. */
    static List<float[]> at(Project p, Theme th, long t) {
        List<float[]> out = new ArrayList<>();
        int n = p.items.size();
        long[] s = starts(p, th);
        for (int i = 0; i < n; i++) {
            long len = itemMs(p.items.get(i), th);
            if (t < s[i] || t >= s[i] + len) continue;
            long local = t - s[i];
            float alpha = 1, move = 0;
            long inO = i > 0 ? overlap(p, th, i - 1) : 0;
            if (inO > 0 && local < inO) {
                float k = local / (float) inO;
                if (th.transition == T_FADE) alpha = k;
                else move = 1 - k; // (coming in from the right / growing)
            }
            out.add(new float[]{i, local, alpha, move});
        }
        long items = itemsMs(p, th);
        if (t >= items && p.end != null && !p.end.trim().isEmpty() && t < items + END_MS) out.add(new float[]{-1, t - items, Math.min(1, (t - items) / 500f), 0});
        return out;
    }

    // ================================================================ photo motion (slow zoom / slide)

    static int autoMotion(int index) { int[] c = {M_IN, M_LEFT, M_OUT, M_RIGHT}; return c[Math.floorMod(index, 4)]; }

    /** The part of a sw × sh photo shown at progress 0..1, for an ow × oh video: {l, t, r, b}. */
    static float[] kenBurns(int motion, float prog, int sw, int sh, int ow, int oh) {
        prog = Math.max(0, Math.min(1, prog));
        float e = prog * prog * (3 - 2 * prog); // (gentle start and end)
        double kd = ow / (double) oh;
        double cw = sw, ch = sh;
        if (sw / (double) sh > kd) cw = sh * kd; else ch = sw / kd;
        float zoom = 1f, px = 0;
        switch (motion) {
            case M_IN: zoom = 1 + 0.12f * e; break;
            case M_OUT: zoom = 1.12f - 0.12f * e; break;
            case M_LEFT: zoom = 1.08f; px = 1 - 2 * e; break;
            case M_RIGHT: zoom = 1.08f; px = -1 + 2 * e; break;
            default: break;
        }
        double w = cw / zoom, h = ch / zoom;
        double ex = (sw - w) / 2, ey = (sh - h) / 2;
        double cx = sw / 2.0 + px * Math.min(ex, (cw - w) / 2 + Math.max(0, (sw - cw) / 2)), cy = sh / 2.0;
        cx = Math.max(w / 2, Math.min(sw - w / 2, cx));
        return new float[]{(float) (cx - w / 2), (float) (cy - h / 2), (float) (cx + w / 2), (float) (cy + h / 2)};
    }

    /** Words fade in and out (0..1) over an item of lenMs. */
    static float textAlpha(long local, long len) {
        float a = Math.min(1, local / 400f), b = Math.min(1, (len - local) / 400f);
        return Math.max(0, Math.min(a, b));
    }

    // ================================================================ 🗣️ his words (₹0)

    static final class Cmd {
        String what = "";
        String text = "";
        int index = -1;

        Cmd(String w) { what = w; }
    }

    private static final String[][] ORD = {{"మొదటి", "1"}, {"ఒకటో", "1"}, {"రెండో", "2"}, {"రెండవ", "2"}, {"మూడో", "3"}, {"మూడవ", "3"}, {"నాలుగో", "4"}, {"నాలుగవ", "4"},
            {"ఐదో", "5"}, {"ఐదవ", "5"}, {"ఆరో", "6"}, {"ఏడో", "7"}, {"ఎనిమిదో", "8"}, {"తొమ్మిదో", "9"}, {"పదో", "10"}};

    /** Which item his words name (0-based), or −1. */
    static int which(String w, int items) {
        if (w.contains("చివరి") || w.contains("last")) return items - 1;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,2})\\s*(వ|వది|వది|th|st|nd|rd)?\\s*(క్లిప్|ఫోటో|బొమ్మ|వీడియో|clip|photo)").matcher(w);
        if (m.find()) { int k = Integer.parseInt(m.group(1)) - 1; return k >= 0 && k < items ? k : -1; }
        for (String[] o : ORD) if (w.contains(o[0])) { int k = Integer.parseInt(o[1]) - 1; return k < items ? k : -1; }
        return -1;
    }

    /** What his words ask (null = not an editor word). */
    static Cmd command(String said, int items) {
        if (said == null) return null;
        String w = said.trim().toLowerCase(Locale.ROOT);
        if (w.isEmpty()) return null;
        String[] titleWords = {"టైటిల్ మార్చు", "టైటిల్", "title"};
        for (String t : titleWords) if (w.startsWith(t)) {
            Cmd c = new Cmd("title");
            c.text = said.trim().substring(t.length()).replaceFirst("^[\\s:–-]+", "").replaceFirst("\\s*(పెట్టు|పెట్టండి)$", "").trim();
            return c.text.isEmpty() ? new Cmd("ask_title") : c;
        }
        if (w.startsWith("చివర ") || w.startsWith("ఎండ్ ")) { Cmd c = new Cmd("end"); c.text = said.trim().substring(w.indexOf(' ') + 1).trim(); return c; }
        if ((w.contains("పాట") || w.contains("మ్యూజిక్") || w.contains("music")) && (w.contains("తీసేయి") || w.contains("వద్దు") || w.contains("remove"))) return new Cmd("music_off");
        if ((w.contains("పాట") || w.contains("మ్యూజిక్")) && (w.contains("పెట్టు") || w.contains("కావాలి") || w.contains("ఎంచుకో"))) return new Cmd("music_pick");
        if (w.contains("గాలి")) return new Cmd("wind_on");
        if ((w.contains("శబ్దం") || w.contains("సౌండ్")) && (w.contains("తీసేయి") || w.contains("వద్దు") || w.contains("ఆఫ్"))) return new Cmd("clip_sound_off");
        if ((w.contains("శబ్దం") || w.contains("సౌండ్")) && (w.contains("పెట్టు") || w.contains("ఆన్") || w.contains("కావాలి"))) return new Cmd("clip_sound_on");
        int k = which(w, items);
        if (k >= 0 && (w.contains("తీసేయి") || w.contains("remove") || w.contains("delete"))) { Cmd c = new Cmd("remove"); c.index = k; return c; }
        if (k >= 0 && (w.contains("చిన్నది") || w.contains("తగ్గించు") || w.contains("shorter"))) { Cmd c = new Cmd("shorter"); c.index = k; return c; }
        if (k >= 0 && (w.contains("పెద్దది") || w.contains("పెంచు") || w.contains("longer"))) { Cmd c = new Cmd("longer"); c.index = k; return c; }
        if (w.contains("రీల్") || w.contains("నిలువు") || w.contains("9:16") || w.contains("స్టేటస్")) return new Cmd("aspect_9:16");
        if (w.contains("అడ్డం") || w.contains("16:9")) return new Cmd("aspect_16:9");
        if (w.contains("చతురస్ర") || w.contains("1:1") || w.contains("square")) return new Cmd("aspect_1:1");
        for (Theme t : THEMES) { String nm = t.name.substring(t.name.indexOf(' ') + 1); if (w.contains(nm)) { Cmd c = new Cmd("theme"); c.text = t.id; return c; } }
        if (w.contains("1080")) return new Cmd("q_1080");
        if (w.contains("720")) return new Cmd("q_720");
        if (w.contains("నెమ్మది") || w.contains("slow")) return new Cmd("slower");
        if (w.contains("వేగం") || w.contains("fast")) return new Cmd("faster");
        if (w.contains("ముందుచూపు") || w.contains("ప్రివ్యూ") || w.contains("చూపించు") || w.equals("ప్లే") || w.contains("preview")) return new Cmd("preview");
        if (w.contains("సేవ్") || w.contains("save") || w.contains("తయారు చేయి")) return new Cmd("save");
        return null;
    }

    // ================================================================ 🎞️ a shoot's highlights

    static final class Cand {
        final int idx;
        final boolean clip;
        final long at;
        final int score;

        Cand(int idx, boolean clip, long at, int score) { this.idx = idx; this.clip = clip; this.at = at; this.score = score; }
    }

    /**
     * The best photos and clips, not two of the same moment (closer than gapMs: the better one stays), at most
     * maxPhotos / maxClips; returned in the order they were taken.
     */
    static List<Integer> highlights(List<Cand> all, int maxPhotos, int maxClips, long gapMs) {
        List<Cand> sorted = new ArrayList<>(all);
        sorted.sort((a, b) -> b.score != a.score ? b.score - a.score : Long.compare(a.at, b.at));
        List<Cand> keep = new ArrayList<>();
        int ph = 0, cl = 0;
        for (Cand c : sorted) {
            if (c.clip ? cl >= maxClips : ph >= maxPhotos) continue;
            boolean near = false;
            for (Cand k : keep) if (k.clip == c.clip && Math.abs(k.at - c.at) < gapMs) { near = true; break; }
            if (near) continue;
            keep.add(c);
            if (c.clip) cl++; else ph++;
        }
        keep.sort((a, b) -> Long.compare(a.at, b.at));
        List<Integer> out = new ArrayList<>();
        for (Cand c : keep) out.add(c.idx);
        return out;
    }

    // ================================================================ ✂️ shaky parts

    /** Shake per frame: how far each step is from the smoothed path (small pixels). */
    static float[] jitter(float[] dx, float[] dy, int radius) {
        float[] px = ProExtras.cumulative(dx), py = ProExtras.cumulative(dy);
        float[] sx = ProExtras.smooth(px, radius), sy = ProExtras.smooth(py, radius);
        float[] j = new float[dx.length];
        for (int i = 0; i < j.length; i++) j[i] = (float) Math.hypot(px[i] - sx[i], py[i] - sy[i]);
        return j;
    }

    /** Shaky stretches {startMs, endMs} (relative) where the shake stays over thresh for at least minMs. */
    static List<long[]> shaky(float[] jitter, float fps, float thresh, long minMs) {
        List<long[]> out = new ArrayList<>();
        int n = jitter.length, i = 0;
        while (i < n) {
            if (jitter[i] <= thresh) { i++; continue; }
            int j = i;
            while (j < n && jitter[j] > thresh * 0.7f) j++;
            long a = Math.round(i * 1000 / fps), b = Math.round(j * 1000 / fps);
            if (b - a >= minMs) {
                if (!out.isEmpty() && a - out.get(out.size() - 1)[1] < 300) out.get(out.size() - 1)[1] = b;
                else out.add(new long[]{a, b});
            }
            i = j;
        }
        return out;
    }

    /** The good parts of [in, out] after the shaky stretches (absolute ms), each at least minKeep long. */
    static List<long[]> keep(long in, long out, List<long[]> bad, long minKeep) {
        List<long[]> res = new ArrayList<>();
        long cur = in;
        for (long[] b : bad) {
            long a = in + b[0], e = in + b[1];
            if (a - cur >= minKeep) res.add(new long[]{cur, Math.min(a, out)});
            cur = Math.max(cur, e);
        }
        if (out - cur >= minKeep) res.add(new long[]{cur, out});
        return res;
    }

    // ================================================================ 📐 a tilted horizon

    /**
     * The tilt (degrees, + = the level lines go down to the right, so turn the picture by −angle) of the strongest
     * nearly-level lines in a grey picture, by summing along tilted rows (the right tilt gives the sharpest rows);
     * NaN when nothing clear. Only within ±12°.
     */
    static float horizon(float[] g, int w, int h) {
        int steps = 49; // −12 … +12 in 0.5°
        double[] energy = new double[steps];
        double cx = (w - 1) / 2.0;
        int pad = (int) Math.ceil(w * Math.tan(Math.toRadians(12))) + 2, rows = h + 2 * pad;
        double[] sum = new double[rows];
        int[] cnt = new int[rows];
        for (int k = 0; k < steps; k++) {
            double t = Math.tan(Math.toRadians(k / 2.0 - 12));
            Arrays.fill(sum, 0);
            Arrays.fill(cnt, 0);
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int r = (int) Math.round(y - (x - cx) * t) + pad;
                if (r < 0 || r >= rows) continue;
                sum[r] += g[y * w + x];
                cnt[r]++;
            }
            double e = 0, prev = Double.NaN;
            for (int r = 0; r < rows; r++) {
                if (cnt[r] < w * 0.6) { prev = Double.NaN; continue; }
                double v = sum[r] / cnt[r];
                if (!Double.isNaN(prev)) e += (v - prev) * (v - prev);
                prev = v;
            }
            energy[k] = e;
        }
        int best = 0;
        for (int k = 1; k < steps; k++) if (energy[k] > energy[best]) best = k;
        double[] sorted = Arrays.copyOf(energy, steps);
        Arrays.sort(sorted);
        double med = sorted[steps / 2];
        if (energy[best] <= 1e-6 || energy[best] < med * 1.3) return Float.NaN;
        float ang = best / 2f - 12;
        if (best > 0 && best < steps - 1) { // (between the steps)
            double l = energy[best - 1], c = energy[best], r = energy[best + 1], d = l - 2 * c + r;
            if (d < 0) ang += (float) (0.5 * 0.5 * (l - r) / d);
        }
        return ang;
    }

    /** How much a picture turned by deg must be enlarged so no corners show (w × h). */
    static float coverScale(float deg, int w, int h) {
        double a = Math.toRadians(Math.abs(deg));
        double c = Math.cos(a), s = Math.sin(a);
        return (float) Math.max((w * c + h * s) / w, (w * s + h * c) / h);
    }

    // ================================================================ 🎨 colour (Android ColorMatrix 4 × 5)

    static final String[] LOOKS = {"✖️ ఏమీ లేదు", "🌅 వెచ్చగా", "❄️ చల్లగా", "🌈 జీవంగా", "🎞️ పాత సినిమా", "⚫ నలుపు-తెలుపు"};

    static float[] identity() { return new float[]{1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0}; }

    /** a after b (b first, then a). */
    static float[] concat(float[] a, float[] b) {
        float[] r = new float[20];
        for (int i = 0; i < 4; i++) {
            for (int j = 0; j < 4; j++) {
                float s = 0;
                for (int k = 0; k < 4; k++) s += a[i * 5 + k] * b[k * 5 + j];
                r[i * 5 + j] = s;
            }
            float t = a[i * 5 + 4];
            for (int k = 0; k < 4; k++) t += a[i * 5 + k] * b[k * 5 + 4];
            r[i * 5 + 4] = t;
        }
        return r;
    }

    static float[] saturation(float s) {
        float lr = 0.213f * (1 - s), lg = 0.715f * (1 - s), lb = 0.072f * (1 - s);
        return new float[]{lr + s, lg, lb, 0, 0, lr, lg + s, lb, 0, 0, lr, lg, lb + s, 0, 0, 0, 0, 0, 1, 0};
    }

    static float[] light(float gain, float offset) { return new float[]{gain, 0, 0, 0, offset, 0, gain, 0, 0, offset, 0, 0, gain, 0, offset, 0, 0, 0, 1, 0}; }

    static float[] look(int look) {
        switch (look) {
            case 1: return new float[]{1.06f, 0, 0, 0, 8, 0, 1.0f, 0, 0, 2, 0, 0, 0.92f, 0, -6, 0, 0, 0, 1, 0};
            case 2: return new float[]{0.94f, 0, 0, 0, -4, 0, 1.0f, 0, 0, 0, 0, 0, 1.07f, 0, 8, 0, 0, 0, 1, 0};
            case 3: return concat(light(1.05f, -6), saturation(1.3f));
            case 4: return concat(new float[]{0.95f, 0.05f, 0, 0, 18, 0.03f, 0.9f, 0.02f, 0, 12, 0, 0.05f, 0.78f, 0, 10, 0, 0, 0, 1, 0}, saturation(0.7f));
            case 5: return concat(light(1.05f, -4), saturation(0));
            default: return identity();
        }
    }

    /** Brightness fixed gently: {gain, offset} moving the dark (p5) and bright (p95) ends toward 12..243. */
    static float[] autoLight(float p5, float p95) {
        if (p95 - p5 < 20) return new float[]{1, 0};
        float gain = (243 - 12) / (p95 - p5);
        gain = Math.max(0.85f, Math.min(1.45f, gain));
        float off = 12 - p5 * gain;
        off = Math.max(-40, Math.min(40, off));
        return new float[]{gain, off};
    }

    // ================================================================ 🔊 sound (44.1 kHz stereo shorts)

    static final int RATE = 44100;

    /** A two-pole high-pass filter (wind rumble away below fc). */
    static final class Biquad {
        final double b0, b1, b2, a1, a2;
        double x1, x2, y1, y2;

        Biquad(double b0, double b1, double b2, double a1, double a2) { this.b0 = b0; this.b1 = b1; this.b2 = b2; this.a1 = a1; this.a2 = a2; }

        static Biquad highPass(double fs, double fc, double q) {
            double w = 2 * Math.PI * fc / fs, c = Math.cos(w), al = Math.sin(w) / (2 * q), a0 = 1 + al;
            return new Biquad((1 + c) / 2 / a0, -(1 + c) / a0, (1 + c) / 2 / a0, -2 * c / a0, (1 - al) / a0);
        }

        double run(double x) {
            double y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
            x2 = x1; x1 = x; y2 = y1; y1 = y;
            return y;
        }
    }

    /** Wind filter on stereo shorts: 2 × high-pass at 120 Hz (24 dB / octave below). */
    static void windFilter(short[] st) {
        Biquad[] f = {Biquad.highPass(RATE, 120, 0.707), Biquad.highPass(RATE, 120, 0.707), Biquad.highPass(RATE, 120, 0.707), Biquad.highPass(RATE, 120, 0.707)};
        for (int i = 0; i + 1 < st.length; i += 2) {
            st[i] = clip(f[1].run(f[0].run(st[i])));
            st[i + 1] = clip(f[3].run(f[2].run(st[i + 1])));
        }
    }

    static short clip(double v) { return (short) Math.max(-32768, Math.min(32767, Math.round(v))); }

    /** Any rate / 1–2 channels → 44.1 kHz stereo (straight-line between samples). */
    static short[] toStereo44(short[] in, int rate, int ch) {
        ch = Math.max(1, ch);
        int frames = in.length / ch;
        if (frames == 0) return new short[0];
        long outFrames = (long) Math.floor((frames - 1) * (double) RATE / rate) + 1;
        short[] out = new short[(int) outFrames * 2];
        double step = rate / (double) RATE;
        for (int o = 0; o < outFrames; o++) {
            double pos = o * step;
            int i0 = (int) pos, i1 = Math.min(frames - 1, i0 + 1);
            double f = pos - i0;
            for (int c = 0; c < 2; c++) {
                int cc = Math.min(c, ch - 1);
                double v = in[i0 * ch + cc] * (1 - f) + in[i1 * ch + cc] * f;
                out[o * 2 + c] = clip(v);
            }
        }
        return out;
    }

    /** Adds src (stereo) into dst (stereo) from frame at, with gain and fades (frames), clipped. */
    static void mixInto(short[] dst, int at, short[] src, float gain, int fadeIn, int fadeOut) {
        int n = src.length / 2;
        for (int i = 0; i < n; i++) {
            int d = (at + i) * 2;
            if (d < 0) continue;
            if (d + 1 >= dst.length) break;
            float g = gain;
            if (fadeIn > 0 && i < fadeIn) g *= i / (float) fadeIn;
            if (fadeOut > 0 && n - i < fadeOut) g *= (n - i) / (float) fadeOut;
            dst[d] = clip(dst[d] + src[i * 2] * g);
            dst[d + 1] = clip(dst[d + 1] + src[i * 2 + 1] * g);
        }
    }

    /** Music's gain every 10 ms: low while clips with sound play (smooth ramps), full otherwise. */
    static float[] duck(long totalMs, List<long[]> talk, float low, long rampMs) {
        int n = (int) (totalMs / 10) + 1;
        float[] g = new float[n];
        Arrays.fill(g, 1f);
        for (int i = 0; i < n; i++) {
            long t = i * 10L;
            for (long[] s : talk) {
                float v;
                if (t >= s[0] && t <= s[1]) v = low;
                else if (t < s[0] && s[0] - t < rampMs) v = low + (1 - low) * (s[0] - t) / (float) rampMs;
                else if (t > s[1] && t - s[1] < rampMs) v = low + (1 - low) * (t - s[1]) / (float) rampMs;
                else continue;
                g[i] = Math.min(g[i], v);
            }
        }
        return g;
    }

    // ================================================================ saving

    static JSONObject pack(Project p) {
        JSONObject o = new JSONObject();
        try {
            JSONArray a = new JSONArray();
            for (Item it : p.items) a.put(new JSONObject().put("k", it.kind).put("u", it.uri).put("in", it.inMs).put("out", it.outMs).put("dur", it.durMs)
                    .put("ps", (double) it.photoSec).put("cap", it.caption).put("m", it.motion).put("hz", (double) it.horizon).put("st", it.steady)
                    .put("at", it.takenAt).put("w", it.wide).put("parts", new JSONArray(it.parts)).put("ramp", floats(it.ramp)).put("d3", it.depth)
                    .put("cine", it.cine == null ? null : new JSONArray(new double[]{it.cine[0], it.cine[1], it.cine[2], it.cine[3]}))
                    .put("subs", new JSONArray(it.subs)).put("info", it.info).put("fx", Float.isNaN(it.focusX) ? -1 : it.focusX));
            o.put("id", p.id).put("title", p.title).put("end", p.end).put("theme", p.theme).put("aspect", p.aspect).put("music", p.music).put("musicName", p.musicName)
                    .put("mv", (double) p.musicVol).put("cv", (double) p.clipVol).put("cs", p.clipSound).put("wind", p.wind).put("al", p.autoLight).put("look", p.look)
                    .put("q", p.quality).put("created", p.created).put("items", a)
                    .put("tpl", p.template).put("cuts", p.cuts).put("beats", longs(p.beats)).put("kin", p.kinetic).put("match", p.match).put("priv", p.privacy)
                    .put("follow", p.follow).put("lbox", p.letterbox).put("gen", p.gen).put("narr", p.narr).put("narrText", p.narrText).put("trip", p.trip).put("dash", p.dash);
        } catch (Exception ignored) {}
        return o;
    }

    static Project unpack(JSONObject o) {
        Project p = new Project();
        if (o == null) return p;
        p.id = o.optString("id");
        p.title = o.optString("title");
        p.end = o.optString("end");
        p.theme = o.optString("theme", "plain");
        p.aspect = o.optString("aspect", "16:9");
        p.music = o.optString("music");
        p.musicName = o.optString("musicName");
        p.musicVol = (float) o.optDouble("mv", 0.8);
        p.clipVol = (float) o.optDouble("cv", 1);
        p.clipSound = o.optBoolean("cs", true);
        p.wind = o.optBoolean("wind");
        p.autoLight = o.optBoolean("al", true);
        p.look = o.optInt("look");
        p.quality = o.optInt("q", 1080);
        p.created = o.optLong("created");
        p.template = o.optString("tpl");
        p.cuts = o.optBoolean("cuts");
        JSONArray bt = o.optJSONArray("beats");
        if (bt != null) { p.beats = new long[bt.length()]; for (int i = 0; i < bt.length(); i++) p.beats[i] = bt.optLong(i); }
        p.kinetic = o.optBoolean("kin");
        p.match = o.optBoolean("match");
        p.privacy = o.optBoolean("priv");
        p.follow = o.optBoolean("follow", true);
        p.letterbox = o.optBoolean("lbox");
        p.gen = o.optString("gen");
        p.narr = o.optString("narr");
        p.narrText = o.optString("narrText");
        p.trip = o.optString("trip");
        p.dash = o.optBoolean("dash");
        JSONArray a = o.optJSONArray("items");
        if (a != null) for (int i = 0; i < a.length() && p.items.size() < MAX_ITEMS; i++) {
            JSONObject x = a.optJSONObject(i);
            if (x == null) continue;
            Item it = new Item();
            it.kind = x.optInt("k");
            it.uri = x.optString("u");
            it.inMs = x.optLong("in");
            it.outMs = x.optLong("out");
            it.durMs = x.optLong("dur");
            it.photoSec = (float) x.optDouble("ps", 0);
            it.caption = x.optString("cap");
            it.motion = x.optInt("m");
            it.horizon = (float) x.optDouble("hz", 0);
            it.steady = x.optBoolean("st");
            it.takenAt = x.optLong("at");
            it.wide = x.optBoolean("w", true);
            JSONArray pa = x.optJSONArray("parts");
            if (pa != null) for (int k = 0; k < pa.length(); k++) it.parts.add(pa.optString(k));
            JSONArray ra = x.optJSONArray("ramp");
            if (ra != null) for (int k = 0; k + 2 < ra.length(); k += 3) it.ramp.add(new float[]{(float) ra.optDouble(k), (float) ra.optDouble(k + 1), (float) ra.optDouble(k + 2)});
            it.depth = x.optBoolean("d3");
            JSONArray ca = x.optJSONArray("cine");
            if (ca != null && ca.length() == 4) it.cine = new float[]{(float) ca.optDouble(0), (float) ca.optDouble(1), (float) ca.optDouble(2), (float) ca.optDouble(3)};
            JSONArray sa = x.optJSONArray("subs");
            if (sa != null) for (int k = 0; k < sa.length(); k++) it.subs.add(sa.optString(k));
            it.info = x.optString("info");
            double fx = x.optDouble("fx", -1);
            it.focusX = fx < 0 ? Float.NaN : (float) fx;
            p.items.add(it);
        }
        return p;
    }

    private static JSONArray floats(List<float[]> segs) {
        JSONArray a = new JSONArray();
        try { for (float[] s : segs) for (float v : s) a.put((double) v); } catch (Exception ignored) {}
        return a;
    }

    private static JSONArray longs(long[] v) {
        JSONArray a = new JSONArray();
        if (v != null) for (long x : v) a.put(x);
        return a;
    }

    /** A grid tile "kind|uri|inMs|outMs" → {kind, uri, in, out} (null when broken). */
    static String[] tile(String s) {
        String[] f = s == null ? new String[0] : s.split("\\|", 4);
        return f.length == 4 ? f : null;
    }

    static String tileOf(Item it) { return it.kind + "|" + it.uri + "|" + it.inMs + "|" + it.outMs; }

    /** "4:05" / "0:45". */
    static String clock(long ms) {
        long s = Math.round(ms / 1000.0);
        return (s / 60) + ":" + String.format(Locale.ROOT, "%02d", s % 60);
    }
}
