package com.anil.jarvis;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 📸 The Jarvis pro camera's own thinking (build 1 of the camera + photo studio plan, Anil 4 Dec 2026): what a small copy
 * of the picture tells (light, colour, faces, shake), which kind of scene it is (🤖 ప్రో ఆటో), what a good photographer
 * would set for it, the live Telugu tips (one at a time, never nagging, never spoken while a video records), the manual
 * values in words, the white-balance steps, the histogram / zebra / focus-peaking marks, the best of a few shots, the
 * warnings (heat, battery, space) and "ఎందుకు ఇలా పెట్టావు?". Pure Java (no Android), so all of it is desk-tested.
 */
final class ProShot {
    private ProShot() {}

    // ================================================================ one look at the picture

    /** A face the phone found (0..1 of the picture, upright). Nobody is named: only where, eyes, smile, turn. */
    static final class Face {
        float l, t, r, b;
        /** 0..1 how open both eyes are (the lower of the two), -1 unknown. */
        float eyes = -1;
        /** 0..1 smiling, -1 unknown. */
        float smile = -1;
        /** Degrees the head is turned left / right (0 = at the camera). */
        float yaw;
        /** Mean brightness of the face (0..255), -1 unknown. */
        float y = -1;

        Face() {}

        Face(float l, float t, float r, float b) { this.l = l; this.t = t; this.r = r; this.b = b; }

        float w() { return r - l; }
        float h() { return b - t; }
        float cx() { return (l + r) / 2f; }
        float cy() { return (t + b) / 2f; }
    }

    /** What one small copy of the preview says (about 5 times a second), plus the phone's own sensors. */
    static final class Look {
        static final int LW = 80, LH = 60; // the tiny brightness copy kept to compare with the next look

        float meanY, p02, p98;
        /** Parts of the picture blown out (≥ 250) / crushed black (≤ 8). */
        float hi, lo;
        float r, g, b;
        /** Mean brightness of the top third (sky) and the bottom third (ground). */
        float topY, bottomY;
        /** How sharp the picture is (mean brightness step between neighbours). */
        float sharp;
        /** How much the picture changed since the last look (0..1). */
        float motion;
        final List<Face> faces = new ArrayList<>();
        /** The phone's tilt from level (degrees, + = turned clockwise). */
        float roll;
        /** How much the phone shakes (degrees a second). */
        float shake;
        /** How fast the phone turns left / right (degrees a second), for video pans. */
        float panRate;
        /** How far the focus is (metres); 0 unknown; Float.POSITIVE_INFINITY = far away. */
        float focusM;
        /** How long the phone has been completely still (seconds: on a stand). */
        float stillSecs;
        boolean front, video, recording;
        float recSecs;
        /** Sound level 0..1 while recording. */
        float audio;
        /** The hour of the day (0..23), for evening light. */
        int hour = 12;
        byte[] tiny;
    }

    /** Reads the picture (ARGB pixels, w × h, upright). The faces and the sensors are added by the screen. */
    static Look read(int[] px, int w, int h, Look last) {
        Look k = new Look();
        if (px == null || w <= 0 || h <= 0 || px.length < w * h) return k;
        int[] hist = new int[256];
        long sr = 0, sg = 0, sb = 0, sy = 0, top = 0, bot = 0, grad = 0;
        int nTop = 0, nBot = 0, nGrad = 0;
        int third = Math.max(1, h / 3);
        int[] lum = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int c = px[y * w + x];
                int R = (c >> 16) & 255, G = (c >> 8) & 255, B = c & 255;
                int Y = (R * 77 + G * 150 + B * 29) >> 8;
                lum[y * w + x] = Y;
                hist[Y]++;
                sr += R; sg += G; sb += B; sy += Y;
                if (y < third) { top += Y; nTop++; } else if (y >= h - third) { bot += Y; nBot++; }
            }
        }
        for (int y = 1; y < h; y++) for (int x = 1; x < w; x++) {
            int i = y * w + x;
            grad += Math.abs(lum[i] - lum[i - 1]) + Math.abs(lum[i] - lum[i - w]);
            nGrad += 2;
        }
        int n = w * h;
        k.meanY = sy / (float) n;
        k.r = sr / (float) n; k.g = sg / (float) n; k.b = sb / (float) n;
        k.topY = nTop == 0 ? k.meanY : top / (float) nTop;
        k.bottomY = nBot == 0 ? k.meanY : bot / (float) nBot;
        k.sharp = nGrad == 0 ? 0 : grad / (float) nGrad;
        int hiN = 0, loN = 0;
        for (int i = 250; i < 256; i++) hiN += hist[i];
        for (int i = 0; i <= 8; i++) loN += hist[i];
        k.hi = hiN / (float) n;
        k.lo = loN / (float) n;
        k.p02 = percentile(hist, n, 0.02f);
        k.p98 = percentile(hist, n, 0.98f);
        k.tiny = shrink(lum, w, h, Look.LW, Look.LH);
        if (last != null && last.tiny != null && last.tiny.length == k.tiny.length) {
            long d = 0;
            for (int i = 0; i < k.tiny.length; i++) d += Math.abs((k.tiny[i] & 255) - (last.tiny[i] & 255));
            k.motion = d / (float) (k.tiny.length * 255);
        }
        return k;
    }

    /** The mean brightness inside each face (call after the faces are added). */
    static void faceLight(Look k, int[] px, int w, int h) {
        if (px == null) return;
        for (Face f : k.faces) {
            int x0 = clampI(Math.round(f.l * w), 0, w - 1), x1 = clampI(Math.round(f.r * w), x0 + 1, w);
            int y0 = clampI(Math.round(f.t * h), 0, h - 1), y1 = clampI(Math.round(f.b * h), y0 + 1, h);
            long s = 0; int c = 0;
            for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
                int p = px[y * w + x];
                s += (((p >> 16) & 255) * 77 + ((p >> 8) & 255) * 150 + (p & 255) * 29) >> 8;
                c++;
            }
            f.y = c == 0 ? -1 : s / (float) c;
        }
    }

    static float percentile(int[] hist, int n, float q) {
        long want = (long) Math.ceil(n * q), run = 0;
        for (int i = 0; i < hist.length; i++) { run += hist[i]; if (run >= want) return i; }
        return 255;
    }

    private static byte[] shrink(int[] lum, int w, int h, int ow, int oh) {
        byte[] out = new byte[ow * oh];
        for (int y = 0; y < oh; y++) for (int x = 0; x < ow; x++) {
            int sx0 = x * w / ow, sx1 = Math.max(sx0 + 1, (x + 1) * w / ow), sy0 = y * h / oh, sy1 = Math.max(sy0 + 1, (y + 1) * h / oh);
            long s = 0; int c = 0;
            for (int yy = sy0; yy < sy1 && yy < h; yy++) for (int xx = sx0; xx < sx1 && xx < w; xx++) { s += lum[yy * w + xx]; c++; }
            out[y * ow + x] = (byte) (c == 0 ? 0 : s / c);
        }
        return out;
    }

    // ================================================================ 🤖 ప్రో ఆటో: which scene, what to set

    static final int NORMAL = 0, PORTRAIT = 1, BACKLIT = 2, LANDSCAPE = 3, NIGHT = 4, ACTION = 5, CLOSE = 6, SUNSET = 7, GROUP = 8;
    static final String[] SCENE = {"మామూలు", "పోర్ట్రెయిట్", "వెనకాల ఎండ", "ప్రకృతి", "రాత్రి", "కదిలేవి", "దగ్గరి ఫోటో", "సూర్యాస్తమయం", "గ్రూప్"};
    static final String[] SCENE_ICON = {"📷", "🧑", "🌅", "🏞️", "🌙", "🏍️", "🍛", "🌇", "👨‍👩‍👦"};

    /** Samsung's own photo modes it lets other apps use (Camera2 extensions); NONE = our own way. */
    static final int EXT_NONE = -1, EXT_AUTOMATIC = 0, EXT_FACE = 1, EXT_BOKEH = 2, EXT_HDR = 3, EXT_NIGHT = 4;
    static final String[] EXT_NAME = {"ఆటో", "ముఖం మెరుగు", "వెనకాల బ్లర్", "HDR", "నైట్"};

    /** The scene from one look (no memory; {@link Auto} adds the steadiness). */
    static int sceneOf(Look k) {
        boolean dark = k.meanY < 48 && k.p98 < 170;
        if (dark) return NIGHT;
        int faces = 0;
        Face big = null;
        for (Face f : k.faces) {
            if (f.w() * f.h() >= 0.004f) faces++;
            if (big == null || f.w() * f.h() > big.w() * big.h()) big = f;
        }
        if (faces >= 3) return GROUP;
        if (big != null && big.w() * big.h() >= 0.012f) {
            boolean faceDark = big.y >= 0 && big.y < k.meanY * 0.72f;
            boolean brightBack = k.hi > 0.06f || k.topY > 175 || k.p98 > 245;
            if (faceDark && brightBack) return BACKLIT;
            return PORTRAIT;
        }
        if (k.focusM > 0 && k.focusM < 0.25f) return CLOSE;
        if (k.motion > 0.05f && k.shake < 12) return ACTION;
        boolean warm = k.r > k.b * 1.35f && k.r > k.g * 1.08f;
        boolean evening = (k.hour >= 16 && k.hour <= 19) || (k.hour >= 5 && k.hour <= 7);
        if (warm && evening && k.topY >= k.meanY * 0.95f) return SUNSET;
        boolean far = k.focusM == Float.POSITIVE_INFINITY || k.focusM > 8;
        if ((far || k.focusM == 0) && k.topY > k.bottomY * 1.12f && k.topY > 120) return LANDSCAPE;
        return NORMAL;
    }

    /** What a photographer would set for this scene. */
    static final class Plan {
        int scene = NORMAL;
        /** Exposure change in EV steps (+ brighter). */
        float ev;
        /** Measure the light on the faces. */
        boolean faceMeter;
        /** Samsung's mode to use when the photo is taken (EXT_NONE = none). */
        int ext = EXT_NONE;
        /** A zoom worth suggesting (0 = none). */
        float zoomHint;
        /** Short exposures (moving things) / a few shots, the sharpest kept. */
        boolean fast, burst;
        /** Keep the sky's warm colour (daylight white balance, not auto). */
        boolean keepWarm;
        /** A longer, cleaner exposure is fine (the phone is on a stand). */
        boolean longOk;
        int videoFps = 30;
        String line = "";
        String why = "";
    }

    static Plan plan(int scene, Look k, float zoomNow, boolean[] extOk) {
        Plan p = new Plan();
        p.scene = scene;
        Face big = biggest(k);
        List<String> bits = new ArrayList<>();
        List<String> why = new ArrayList<>();
        switch (scene) {
            case PORTRAIT:
                p.faceMeter = true;
                p.ev = big != null && big.y > 0 ? faceEv(big.y) : 0;
                bits.add("ముఖం మీద వెలుగు");
                why.add("ముఖం మీద వెలుగు కొలిచాను, అందుకే ముఖం సరిగ్గా వస్తుంది");
                if (big != null && big.h() < 0.14f && zoomNow < 1.9f) { p.zoomHint = 2f; bits.add("2× బాగుంటుంది"); why.add("ముఖం చిన్నగా ఉంది, 2× తో దగ్గరగా బాగుంటుంది (దూరం నుంచి 2× లో ముఖం అందంగా వస్తుంది)"); }
                if (has(extOk, EXT_BOKEH)) { p.ext = EXT_BOKEH; bits.add("వెనకాల బ్లర్"); why.add("వెనకాల బ్లర్ చేస్తే మనిషి ప్రత్యేకంగా కనిపిస్తాడు"); }
                break;
            case BACKLIT:
                p.faceMeter = true;
                p.ev = Math.max(0.7f, big != null && big.y > 0 ? faceEv(big.y) : 1f);
                bits.add("ముఖం వెలుగు పెంచాను");
                why.add("వెలుగు వెనకాల నుంచి వస్తోంది, అందుకే ముఖం వెలుగు పెంచాను");
                if (has(extOk, EXT_HDR)) { p.ext = EXT_HDR; bits.add("HDR"); why.add("HDR తో ఆకాశం తెల్లబడకుండా ముఖం కూడా కనిపిస్తుంది"); }
                break;
            case NIGHT:
                p.longOk = k.stillSecs >= 1.5f;
                p.videoFps = 24;
                if (has(extOk, EXT_NIGHT)) { p.ext = EXT_NIGHT; bits.add("నైట్ మోడ్"); why.add("చీకటి: Samsung నైట్ మోడ్ చాలా ఫోటోలు కలిపి శుభ్రంగా చేస్తుంది"); }
                else { bits.add("చాలా ఫోటోలు కలిపి"); why.add("చీకటి: వరుసగా కొన్ని ఫోటోలు తీసి కలిపితే నాయిస్ తగ్గుతుంది"); }
                if (p.longOk) { bits.add("స్టాండ్ మీద: ఎక్కువ సేపు"); why.add("ఫోన్ కదలకుండా ఉంది, ఎక్కువ సేపు వెలుగు తీసుకుని శుభ్రంగా తీస్తాను"); }
                break;
            case ACTION:
                p.fast = true;
                p.burst = true;
                p.videoFps = 60;
                bits.add("వేగమైన షట్టర్");
                bits.add("వరుస ఫోటోలు");
                why.add("కదులుతున్నవి బ్లర్ అవ్వకుండా వేగమైన షట్టర్, వరుసగా తీసి బాగా షార్ప్‌గా ఉన్నది ఉంచుతాను");
                break;
            case CLOSE:
                p.zoomHint = zoomNow > 0.7f ? 0.6f : 0;
                bits.add("దగ్గరి ఫోకస్");
                why.add("చాలా దగ్గరగా ఉంది: ఫోకస్ దగ్గర పెట్టాను" + (p.zoomHint > 0 ? "; 0.6× లెన్స్ దగ్గర బాగా ఫోకస్ అవుతుంది" : ""));
                break;
            case SUNSET:
                p.ev = -0.7f;
                p.keepWarm = true;
                bits.add("ఆకాశం రంగు ఉంచాను");
                why.add("సూర్యాస్తమయం: వెలుగు కొంచెం తగ్గించి, బంగారు రంగు పోకుండా ఉంచాను");
                break;
            case LANDSCAPE:
                p.ev = k.hi > 0.08f ? -0.3f : 0;
                bits.add("అంతా షార్ప్");
                why.add("దూరం దృశ్యం: ఫోకస్ దూరం, అంతా షార్ప్‌గా");
                if (k.hi > 0.05f && has(extOk, EXT_HDR)) { p.ext = EXT_HDR; bits.add("HDR"); why.add("ఆకాశం బాగా వెలుగుగా ఉంది, HDR తో మేఘాలు కూడా కనిపిస్తాయి"); }
                break;
            case GROUP:
                p.faceMeter = true;
                p.burst = true;
                bits.add("అందరి ముఖాలు");
                bits.add("వరుస ఫోటోలు");
                why.add("గ్రూప్: అందరి ముఖాల మీద వెలుగు కొలిచాను, వరుసగా తీసి షార్ప్‌గా ఉన్నది ఉంచుతాను");
                break;
            default:
                bits.add("ఆటో");
                why.add("మామూలు దృశ్యం: ఫోన్ సొంత వెలుగు, రంగు సరిపోతాయి");
        }
        p.line = SCENE_ICON[scene] + " " + SCENE[scene] + ": " + join(bits, ", ");
        p.why = join(why, ". ") + ".";
        return p;
    }

    /** EV to bring a face of brightness y near 118 (kept between −1 and +1.5). */
    static float faceEv(float y) {
        if (y <= 1) return 1f;
        float ev = (float) (Math.log(118.0 / y) / Math.log(2));
        return Math.round(Math.max(-1f, Math.min(1.5f, ev)) * 3) / 3f;
    }

    static Face biggest(Look k) {
        Face big = null;
        for (Face f : k.faces) if (big == null || f.w() * f.h() > big.w() * big.h()) big = f;
        return big;
    }

    private static boolean has(boolean[] ok, int ext) { return ok != null && ext >= 0 && ext < ok.length && ok[ext]; }

    /** Keeps the scene steady: a new scene must hold for HOLD_MS before it is used (no jumping back and forth). */
    static final class Auto {
        static final long HOLD_MS = 900;
        int scene = NORMAL;
        private int cand = NORMAL;
        private long since;

        int feed(Look k, long now) {
            int s = sceneOf(k);
            if (s == scene) { cand = s; return scene; }
            if (s != cand) { cand = s; since = now; return scene; }
            if (now - since >= HOLD_MS) scene = s;
            return scene;
        }
    }

    // ================================================================ 🎙️ the live coach

    static final int ARROW_NONE = 0, ARROW_UP = 1, ARROW_DOWN = 2, ARROW_LEFT = 3, ARROW_RIGHT = 4, TURN_LEFT = 5, TURN_RIGHT = 6;

    static final class Tip {
        final String key, text;
        final int arrow;
        /** Said aloud (false while a video records: the mic would take it in; and in 🔇 quiet mode). */
        boolean speak;

        Tip(String key, String text, int arrow) { this.key = key; this.text = text; this.arrow = arrow; }
    }

    /** One tip at a time; the same tip waits its own time; nothing while the picture is steady and fine. */
    static final class Coach {
        static final long GAP_MS = 3500;
        private final Map<String, Long> said = new HashMap<>();
        private long lastAny = -1_000_000;
        private long smileSince = -1;
        private boolean clipSaid;
        boolean quiet;

        void newClip() { clipSaid = false; }

        Tip next(Look k, Plan p, long now) {
            if (now - lastAny < GAP_MS) return null;
            Tip t = pick(k, p, now);
            if (t == null) return null;
            lastAny = now;
            said.put(t.key, now);
            t.speak = !quiet && !k.recording;
            return t;
        }

        private boolean ready(String key, long now, long every) {
            Long l = said.get(key);
            return l == null || now - l >= every;
        }

        private Tip pick(Look k, Plan p, long now) {
            List<Face> fs = k.faces;
            if (k.recording) {
                if (k.panRate > 35 && ready("pan", now, 6000)) return new Tip("pan", "నెమ్మదిగా తిప్పండి, వీడియో కుదుపుగా వస్తోంది", ARROW_NONE);
                if (k.audio > 0.95f && ready("loud", now, 15000)) return new Tip("loud", "శబ్దం చాలా ఎక్కువగా ఉంది", ARROW_NONE);
                if (k.shake > 30 && ready("shake", now, 10000)) return new Tip("shake", "చేయి కదులుతోంది, ఫోన్ రెండు చేతులతో పట్టుకోండి", ARROW_NONE);
                if (k.recSecs > 15 && !clipSaid) { clipSaid = true; return new Tip("clip", "ఈ షాట్ చాలు, తర్వాతి షాట్ తీయండి", ARROW_NONE); }
            }
            if (Math.abs(k.roll) > 2.5f && Math.abs(k.roll) < 45 && ready("tilt", now, 10000))
                return new Tip("tilt", "ఫోన్ కొంచెం వంకరగా ఉంది, " + (k.roll > 0 ? "ఎడమ" : "కుడి") + " వైపు కొంచెం తిప్పండి", k.roll > 0 ? TURN_LEFT : TURN_RIGHT);
            for (Face f : fs) if (f.eyes >= 0 && f.eyes < 0.25f && ready("eyes", now, 6000))
                return new Tip("eyes", fs.size() > 1 ? "ఒకరు కళ్ళు మూశారు" : "కళ్ళు తెరవండి", ARROW_NONE);
            for (Face f : fs) {
                if (f.t < 0.015f && f.h() < 0.6f && ready("headcut", now, 8000)) return new Tip("headcut", "తల పైన కట్ అవుతోంది, ఫోన్ కొంచెం పైకి వంచండి", ARROW_UP);
                if (f.l < 0.01f && ready("edge", now, 8000)) return new Tip("edge", fs.size() > 1 ? "ఎడమ వైపు ఒకరు సగం కట్ అవుతున్నారు" : "మీరు ఎడమ అంచున ఉన్నారు, కొంచెం మధ్యకి", ARROW_LEFT);
                if (f.r > 0.99f && ready("edge", now, 8000)) return new Tip("edge", fs.size() > 1 ? "కుడి వైపు ఒకరు సగం కట్ అవుతున్నారు" : "మీరు కుడి అంచున ఉన్నారు, కొంచెం మధ్యకి", ARROW_RIGHT);
            }
            if (p.scene == BACKLIT && ready("backlit", now, 20000)) return new Tip("backlit", "వెలుగు మీ వెనకాల ఉంది. కొంచెం తిరిగితే ముఖం బాగా వస్తుంది", ARROW_NONE);
            Face big = biggest(k);
            if (big != null && big.y >= 0 && big.y < 55 && p.scene != NIGHT && p.scene != BACKLIT && ready("darkface", now, 15000))
                return new Tip("darkface", "ముఖం చీకటిగా ఉంది, వెలుగు వైపు తిరగండి", ARROW_NONE);
            if (big != null && big.y > 215 && k.hi > 0.15f && ready("sun", now, 25000))
                return new Tip("sun", "ఎండ చాలా గట్టిగా ఉంది, నీడలో తీస్తే ముఖం బాగా వస్తుంది", ARROW_NONE);
            if (fs.size() == 1 && big != null && big.t > 0.38f && big.h() < 0.2f && ready("room", now, 15000))
                return new Tip("room", "తల పైన ఖాళీ ఎక్కువ, ఫోన్ కొంచెం కిందకి వంచండి", ARROW_DOWN);
            if (fs.size() == 1 && big != null && Math.abs(big.yaw) > 35 && ready("look", now, 12000))
                return new Tip("look", "కెమెరా వైపు చూడండి", ARROW_NONE);
            if (p.scene == NIGHT && k.stillSecs < 1 && k.shake > 6 && ready("night", now, 20000))
                return new Tip("night", "రాత్రి ఫోటో: ఫోన్ కదలకుండా పట్టుకోండి, స్టాండ్ ఉంటే ఇంకా బాగుంటుంది", ARROW_NONE);
            if (!k.recording && k.shake > 30 && ready("shake", now, 12000))
                return new Tip("shake", "చేయి కదులుతోంది, ఫోన్ గట్టిగా పట్టుకోండి", ARROW_NONE);
            if (p.scene == PORTRAIT && fs.size() == 1 && big != null && big.smile >= 0 && big.smile < 0.15f) {
                if (smileSince < 0) smileSince = now;
                if (now - smileSince > 3000 && ready("smile", now, 20000)) return new Tip("smile", "కొంచెం నవ్వండి 🙂", ARROW_NONE);
            } else smileSince = -1;
            return null;
        }
    }

    // ================================================================ 🎛️ manual values in words

    static final long[] SHUTTERS_NS = {
            125_000L, 250_000L, 500_000L, 1_000_000L, 2_000_000L, 4_000_000L, 8_000_000L, 16_666_667L, 33_333_333L,
            66_666_667L, 125_000_000L, 250_000_000L, 500_000_000L, 1_000_000_000L, 2_000_000_000L, 4_000_000_000L};
    static final int[] ISOS = {50, 64, 100, 125, 200, 250, 400, 500, 800, 1000, 1600, 2000, 3200, 4000, 6400};

    /** "1/250", "1/30", "1 సె", "2 సె". */
    static String shutterText(long ns) {
        if (ns <= 0) return "ఆటో";
        if (ns >= 1_000_000_000L) {
            double s = ns / 1e9;
            return (s == Math.floor(s) ? String.valueOf((long) s) : String.format(Locale.ROOT, "%.1f", s)) + " సె";
        }
        return "1/" + Math.round(1e9 / ns);
    }

    /** The steps the camera allows (inside its range). */
    static long[] shutterSteps(long min, long max) {
        List<Long> l = new ArrayList<>();
        for (long s : SHUTTERS_NS) if (s >= min && s <= max) l.add(s);
        if (l.isEmpty()) { l.add(Math.max(min, Math.min(max, 16_666_667L))); }
        long[] out = new long[l.size()];
        for (int i = 0; i < out.length; i++) out[i] = l.get(i);
        return out;
    }

    static int[] isoSteps(int min, int max) {
        List<Integer> l = new ArrayList<>();
        for (int s : ISOS) if (s >= min && s <= max) l.add(s);
        if (l.isEmpty()) l.add(Math.max(min, Math.min(max, 100)));
        int[] out = new int[l.size()];
        for (int i = 0; i < out.length; i++) out[i] = l.get(i);
        return out;
    }

    /** Focus in words from diopters (1 / metres): 0 = far away. */
    static String focusText(float diopters) {
        if (diopters <= 0.05f) return "దూరం (∞)";
        float m = 1f / diopters;
        return m < 1 ? Math.round(m * 100) + " సెం.మీ." : String.format(Locale.ROOT, "%.1f మీ.", m);
    }

    // white balance: Camera2's own steps (CONTROL_AWB_MODE_*), picked by colour temperature
    static final int AWB_AUTO = 1, AWB_INCANDESCENT = 2, AWB_FLUORESCENT = 3, AWB_WARM_FLUORESCENT = 4, AWB_DAYLIGHT = 5,
            AWB_CLOUDY = 6, AWB_TWILIGHT = 7, AWB_SHADE = 8;

    /** The camera's white-balance step nearest to this many Kelvin (0 = auto). */
    static int awbFor(int kelvin) {
        if (kelvin <= 0) return AWB_AUTO;
        if (kelvin <= 3000) return AWB_INCANDESCENT;
        if (kelvin <= 3700) return AWB_WARM_FLUORESCENT;
        if (kelvin <= 4600) return AWB_FLUORESCENT;
        if (kelvin <= 5800) return AWB_DAYLIGHT;
        if (kelvin <= 7000) return AWB_CLOUDY;
        return AWB_SHADE;
    }

    static String awbText(int kelvin) {
        switch (awbFor(kelvin)) {
            case AWB_INCANDESCENT: return "🏠 బల్బు (~" + kelvin + "K)";
            case AWB_WARM_FLUORESCENT: return "🕯️ వెచ్చని లైట్ (~" + kelvin + "K)";
            case AWB_FLUORESCENT: return "💡 ట్యూబ్‌లైట్ (~" + kelvin + "K)";
            case AWB_DAYLIGHT: return "☀️ ఎండ (~" + kelvin + "K)";
            case AWB_CLOUDY: return "☁️ మబ్బు (~" + kelvin + "K)";
            case AWB_SHADE: return "🌳 నీడ (~" + kelvin + "K)";
            default: return "ఆటో";
        }
    }

    // ================================================================ marks on the picture

    /** 64-step brightness histogram of the tiny copy. */
    static int[] histogram(byte[] tiny) {
        int[] h = new int[64];
        if (tiny == null) return h;
        for (byte b : tiny) h[(b & 255) >> 2]++;
        return h;
    }

    /** Zebra: the tiny copy's cells that are blown out (true = stripes there). */
    static boolean[] zebra(byte[] tiny, int limit) {
        boolean[] z = new boolean[tiny == null ? 0 : tiny.length];
        for (int i = 0; i < z.length; i++) z[i] = (tiny[i] & 255) >= limit;
        return z;
    }

    /** Focus peaking on a brightness picture (w × h): true where an edge is sharp (top `share` of edges, at least `min`). */
    static boolean[] peaking(int[] lum, int w, int h, float share, int min) {
        boolean[] out = new boolean[w * h];
        if (lum == null || w < 3 || h < 3) return out;
        int[] mag = new int[w * h];
        int[] hist = new int[1024];
        for (int y = 1; y < h - 1; y++) for (int x = 1; x < w - 1; x++) {
            int i = y * w + x;
            int gx = lum[i + 1] - lum[i - 1], gy = lum[i + w] - lum[i - w];
            int m = Math.min(1023, Math.abs(gx) + Math.abs(gy));
            mag[i] = m;
            hist[m]++;
        }
        int total = (w - 2) * (h - 2), want = Math.max(1, Math.round(total * share)), run = 0, cut = 1023;
        for (int m = 1023; m >= 0; m--) { run += hist[m]; if (run >= want) { cut = m; break; } }
        cut = Math.max(cut, min);
        for (int i = 0; i < mag.length; i++) out[i] = mag[i] >= cut;
        return out;
    }

    // ================================================================ the best of a few shots

    /** How good one shot's light is (higher = better): little blown out, little crushed, middle brightness. */
    static float lightScore(float meanY, float hi, float lo) {
        float mid = 1f - Math.abs(meanY - 118f) / 118f;
        return mid - hi * 4f - lo * 2.5f;
    }

    /** Index of the best-lit shot (🛟 safety shots: darker / normal / brighter). */
    static int bestLit(float[] meanY, float[] hi, float[] lo) {
        int best = 0;
        float score = -1e9f;
        for (int i = 0; i < meanY.length; i++) {
            float s = lightScore(meanY[i], hi[i], lo[i]);
            if (s > score) { score = s; best = i; }
        }
        return best;
    }

    /** Index of the sharpest shot (a burst of a moving thing). */
    static int sharpest(float[] sharp) {
        int best = 0;
        for (int i = 1; i < sharp.length; i++) if (sharp[i] > sharp[best]) best = i;
        return best;
    }

    // ================================================================ 🌡️ warnings

    /** Heat (PowerManager.THERMAL_STATUS_*), battery %, charging, free bytes, the video's bits a second (0 = photo). One line or null. */
    static String warning(int thermal, int battery, boolean charging, long freeBytes, long videoBitsPerSec, boolean recording) {
        if (thermal >= 4) return "🌡️ ఫోన్ చాలా వేడెక్కింది. కొంచెం సేపు ఆపి చల్లారనివ్వండి" + (recording ? " (వీడియో ఆపుతాను)" : "");
        if (thermal >= 3) return "🌡️ ఫోన్ వేడెక్కుతోంది. 4K / 60 బదులు 1080p తీస్తే మంచిది";
        if (!charging && battery >= 0 && battery <= 8) return "🔋 బ్యాటరీ " + battery + "% మాత్రమే. ఛార్జింగ్ పెట్టండి";
        if (freeBytes >= 0 && freeBytes < 300L * 1024 * 1024) return "💾 ఫోన్‌లో చోటు దాదాపు లేదు (" + (freeBytes >> 20) + " MB)";
        if (videoBitsPerSec > 0 && freeBytes > 0) {
            long mins = freeBytes * 8 / videoBitsPerSec / 60;
            if (mins < 10) return "💾 ఈ వీడియోకి ఇంకా సుమారు " + mins + " నిమిషాలకే చోటు ఉంది";
        }
        if (!charging && battery >= 0 && battery <= 15 && recording) return "🔋 బ్యాటరీ " + battery + "%: పొడవైన వీడియోకి సరిపోకపోవచ్చు";
        return null;
    }

    /** Video bits a second for a size and speed (HEVC a little smaller). */
    static long videoBitrate(int w, int h, int fps, boolean hevc) {
        long px = (long) w * h;
        long base = px >= 3840L * 2160 ? 48_000_000L : px >= 1920L * 1080 ? 17_000_000L : 8_000_000L;
        if (fps >= 50) base = base * 3 / 2;
        if (hevc) base = base * 7 / 10;
        return base;
    }

    // ================================================================ 💾 "నా సెట్టింగ్": a setting kept with a name

    static final int MODE_AUTO = 0, MODE_TELL = 1, MODE_MANUAL = 2;
    static final String[] MODE_NAME = {"🤖 పూర్తి ఆటో", "🙋 చెప్పి ఆటో", "🎛️ మాన్యువల్"};

    /** The camera's settings (the manual ones 0 = auto). */
    static final class Settings {
        String name = "";
        int mode = MODE_AUTO;
        int iso;          // 0 auto
        long shutterNs;   // 0 auto
        float focusD = -1; // diopters; -1 auto
        int kelvin;       // 0 auto
        float ev;
        float zoom = 1f;
        boolean raw, grid = true, level = true, hist, zebra, peaking, safety, quiet;
        int timer;        // seconds
        String aspect = "4:3";

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("name", name).put("mode", mode).put("iso", iso).put("shutter", shutterNs).put("focus", (double) focusD)
                        .put("kelvin", kelvin).put("ev", (double) ev).put("zoom", (double) zoom).put("raw", raw).put("grid", grid)
                        .put("level", level).put("hist", hist).put("zebra", zebra).put("peaking", peaking).put("safety", safety)
                        .put("quiet", quiet).put("timer", timer).put("aspect", aspect);
            } catch (Exception ignored) {}
            return o;
        }

        static Settings fromJson(JSONObject o) {
            Settings s = new Settings();
            if (o == null) return s;
            s.name = o.optString("name", "");
            s.mode = clampI(o.optInt("mode", MODE_AUTO), 0, 2);
            s.iso = Math.max(0, o.optInt("iso", 0));
            s.shutterNs = Math.max(0, o.optLong("shutter", 0));
            s.focusD = (float) o.optDouble("focus", -1);
            s.kelvin = Math.max(0, o.optInt("kelvin", 0));
            s.ev = (float) Math.max(-3, Math.min(3, o.optDouble("ev", 0)));
            s.zoom = (float) Math.max(0.5, Math.min(100, o.optDouble("zoom", 1)));
            s.raw = o.optBoolean("raw");
            s.grid = o.optBoolean("grid", true);
            s.level = o.optBoolean("level", true);
            s.hist = o.optBoolean("hist");
            s.zebra = o.optBoolean("zebra");
            s.peaking = o.optBoolean("peaking");
            s.safety = o.optBoolean("safety");
            s.quiet = o.optBoolean("quiet");
            s.timer = clampI(o.optInt("timer", 0), 0, 10);
            String a = o.optString("aspect", "4:3");
            s.aspect = a.equals("16:9") || a.equals("1:1") || a.equals("4:3") ? a : "4:3";
            return s;
        }

        /** One line of what it keeps. */
        String line() {
            List<String> l = new ArrayList<>();
            l.add(MODE_NAME[mode]);
            if (iso > 0) l.add("ISO " + iso);
            if (shutterNs > 0) l.add(shutterText(shutterNs));
            if (focusD >= 0) l.add("ఫోకస్ " + focusText(focusD));
            if (kelvin > 0) l.add(awbText(kelvin));
            if (Math.abs(ev) > 0.01f) l.add(String.format(Locale.ROOT, "%+.1f EV", ev));
            if (Math.abs(zoom - 1) > 0.01f) l.add(trimZoom(zoom) + "×");
            if (raw) l.add("RAW");
            if (safety) l.add("🛟");
            return join(l, " · ");
        }
    }

    static String trimZoom(float z) {
        return Math.abs(z - Math.round(z)) < 0.05f ? String.valueOf(Math.round(z)) : String.format(Locale.ROOT, "%.1f", z);
    }

    // ================================================================ 📋 what this phone's camera allows (filled by ProCaps)

    static final class Caps {
        /** {zoom ratio, 35-mm equivalent mm} of each lens the phone opens to other apps. */
        final List<float[]> lenses = new ArrayList<>();
        float zoomMin = 1f, zoomMax = 1f;
        boolean raw, manualSensor, manualWb, ois, videoStab, previewStab, flash, front, heic, hdrVideo, antiBanding50;
        int jpegMp, isoMin, isoMax;
        long shutterMin, shutterMax;
        float minFocusM;
        boolean v4k30, v4k60, v1080_60;
        /** Samsung's modes: EXT_AUTOMATIC..EXT_NIGHT open to other apps. */
        final boolean[] ext = new boolean[5];
        String level = "";

        /** The check's lines: ✅ / ❌ and what it means for him. */
        List<String> lines() {
            List<String> l = new ArrayList<>();
            StringBuilder ln = new StringBuilder();
            for (float[] x : lenses) { if (ln.length() > 0) ln.append(", "); ln.append(trimZoom(x[0])).append("×"); if (x[1] > 0) ln.append(" (").append(Math.round(x[1])).append("mm)"); }
            l.add((lenses.size() > 1 ? "✅" : "⚠️") + " లెన్సులు: " + (ln.length() == 0 ? "1× మాత్రమే" : ln) + " · జూమ్ " + trimZoom(zoomMin) + "× – " + trimZoom(zoomMax) + "×");
            if (zoomMax < 100f) l.add("🔍 Jarvis జూమ్: " + trimZoom(zoomMax) + "× దాటాక 100× వరకు (వెనక కెమెరా ఫోటోలకి మాత్రమే; 4 ఫోటోలు కలిపి మధ్య భాగం పెద్దది చేస్తాను, కొంచెం మెత్తగా వస్తుంది. వీడియో, RAW " + trimZoom(zoomMax) + "× వరకే)");
            l.add("✅ ఫోటో సైజ్: సుమారు " + jpegMp + " MP" + (heic ? " (HEIF కూడా)" : ""));
            l.add((raw ? "✅" : "❌") + " RAW (DNG) ఫోటో" + (raw ? "" : ": ఈ ఫోన్ వేరే యాప్‌లకి ఇవ్వడం లేదు"));
            l.add((manualSensor ? "✅" : "❌") + " మాన్యువల్ ISO / షట్టర్ / ఫోకస్" + (manualSensor ? " (ISO " + isoMin + "–" + isoMax + ", " + shutterText(shutterMin) + " – " + shutterText(shutterMax) + ")" : ": ఆటో మాత్రమే, EV మార్చొచ్చు"));
            l.add((manualWb ? "✅" : "⚠️") + " వైట్ బ్యాలెన్స్ ఎంపిక");
            String[] nm = {"ఆటో", "ముఖం మెరుగు", "వెనకాల బ్లర్ (Bokeh)", "HDR", "నైట్"};
            for (int i = 0; i < ext.length; i++) l.add((ext[i] ? "✅" : "❌") + " Samsung " + nm[i] + " (ఫోటోకి మాత్రమే)");
            l.add((v4k60 ? "✅ 4K 60" : v4k30 ? "✅ 4K 30 (60 కాదు)" : "❌ 4K") + " వీడియో" + (v1080_60 ? " · ✅ 1080p 60" : ""));
            l.add((hdrVideo ? "✅" : "❌") + " 10-bit HDR వీడియో");
            l.add((ois ? "✅" : "❌") + " లెన్స్ స్టెడీ (OIS) · " + (videoStab ? "✅" : "❌") + " వీడియో స్టెడీ" + (previewStab ? " · ✅ ప్రివ్యూ స్టెడీ" : ""));
            l.add((antiBanding50 ? "✅" : "⚠️") + " ట్యూబ్‌లైట్ మిణుకు (50 Hz) సరిచేయడం");
            l.add((flash ? "✅" : "❌") + " ఫ్లాష్ · " + (front ? "✅" : "❌") + " ముందు కెమెరా");
            if (minFocusM > 0) l.add("ℹ️ దగ్గరగా ఫోకస్: సుమారు " + Math.round(minFocusM * 100) + " సెం.మీ. వరకు");
            if (!level.isEmpty()) l.add("ℹ️ కెమెరా స్థాయి: " + level);
            l.add("ℹ️ 200MP, 8K, Samsung సొంత వీడియో స్టెడీ లాంటివి Samsung కెమెరా యాప్‌కే; ఇక్కడ కనిపించనిది మన కెమెరా వాడదు.");
            return l;
        }
    }

    // ================================================================ small helpers

    static int clampI(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    static String join(List<String> l, String sep) {
        StringBuilder b = new StringBuilder();
        for (String s : l) { if (s == null || s.isEmpty()) continue; if (b.length() > 0) b.append(sep); b.append(s); }
        return b.toString();
    }
}
