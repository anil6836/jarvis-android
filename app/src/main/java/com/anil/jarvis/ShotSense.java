package com.anil.jarvis;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 📷 Smart shooting's brain (camera + studio build 3, 4 Dec 2026): pure Java, desk-tested. Our own pose library as
 * stick figures and how a live body (13 points from the on-phone pose model) differs from it, in Telugu ("మీ ఎడమ చేయి
 * కొంచెం పైకి"); feet / joints cut by the frame; a reference photo's look ("ఈ ఫోటో లాగా తీయి": light, warmth,
 * backlight / silhouette, background blur, face size and place, lens) → the camera's settings, live tips and a match %;
 * colour copied from a photo; choosing the reference that suits the light now; sun times (golden / blue hour);
 * scoring and grouping a shoot's photos; event shot lists and video ideas; his own editing taste. Nothing here names
 * a face or sends anything anywhere.
 */
final class ShotSense {
    private ShotSense() {}

    // ================================================================ bodies (13 points)

    static final int NOSE = 0, LS = 1, RS = 2, LE = 3, RE = 4, LW = 5, RW = 6, LH = 7, RH = 8, LK = 9, RK = 10, LA = 11, RA = 12;
    /** MediaPipe pose landmark numbers for our 13 points. */
    static final int[] MP = {0, 11, 12, 13, 14, 15, 16, 23, 24, 25, 26, 27, 28};

    /** A body: x, y = 0..1 of the picture (x to the right, y down, as the photo shows), v = how sure (0..1). */
    static final class Body {
        final float[] x = new float[13], y = new float[13], v = new float[13];

        boolean seen(int i) { return v[i] >= 0.5f; }
        float cx() { return (x[LS] + x[RS] + x[LH] + x[RH]) / 4f; }
        float top() { return y[NOSE] - Math.abs((y[LS] + y[RS]) / 2f - y[NOSE]) * 1.1f; }
        float bottom() { return Math.max(y[LA], y[RA]); }
        float height() { return bottom() - top(); }

        Body copy() { Body b = new Body(); System.arraycopy(x, 0, b.x, 0, 13); System.arraycopy(y, 0, b.y, 0, 13); System.arraycopy(v, 0, b.v, 0, 13); return b; }
    }

    /** A standing body of our library: centre x, height (head top → feet), feet at footY; arms / legs by kind. */
    static Body body(float cx, float tall, float footY, String kind) {
        Body b = new Body();
        float top = footY - tall;
        float[] fy = {0.09f, 0.19f, 0.19f, 0.36f, 0.36f, 0.52f, 0.52f, 0.52f, 0.52f, 0.73f, 0.73f, 0.97f, 0.97f}; // share of the height
        float sh = tall * 0.105f, hp = tall * 0.07f;
        float[] fx = {0, sh, -sh, sh * 1.15f, -sh * 1.15f, sh * 1.1f, -sh * 1.1f, hp, -hp, hp * 0.95f, -hp * 0.95f, hp * 0.9f, -hp * 0.9f};
        for (int i = 0; i < 13; i++) { b.x[i] = cx + fx[i]; b.y[i] = top + fy[i] * tall; b.v[i] = 1; }
        // (the subject's LEFT side shows on the photo's RIGHT: fx > 0 for L*)
        switch (kind) {
            case "crossed": set(b, LE, cx + sh * 0.95f, top + 0.34f * tall); set(b, RE, cx - sh * 0.95f, top + 0.34f * tall);
                set(b, LW, cx - sh * 0.45f, top + 0.31f * tall); set(b, RW, cx + sh * 0.45f, top + 0.31f * tall); break;
            case "pockets": set(b, LE, cx + sh * 1.35f, top + 0.38f * tall); set(b, RE, cx - sh * 1.35f, top + 0.38f * tall);
                set(b, LW, cx + sh * 0.75f, top + 0.5f * tall); set(b, RW, cx - sh * 0.75f, top + 0.5f * tall); break;
            case "hip": set(b, LE, cx + sh * 1.9f, top + 0.37f * tall); set(b, LW, cx + sh * 0.85f, top + 0.48f * tall); break;
            case "namaste": set(b, LE, cx + sh * 0.9f, top + 0.37f * tall); set(b, RE, cx - sh * 0.9f, top + 0.37f * tall);
                set(b, LW, cx + tall * 0.01f, top + 0.3f * tall); set(b, RW, cx - tall * 0.01f, top + 0.3f * tall); break;
            case "open": set(b, LE, cx + sh * 2.1f, top + 0.22f * tall); set(b, RE, cx - sh * 2.1f, top + 0.22f * tall);
                set(b, LW, cx + sh * 3.2f, top + 0.12f * tall); set(b, RW, cx - sh * 3.2f, top + 0.12f * tall); break;
            case "wave": set(b, RE, cx - sh * 1.7f, top + 0.24f * tall); set(b, RW, cx - sh * 1.9f, top + 0.08f * tall); break;
            case "turn": b.x[LS] = cx + sh * 0.45f; b.x[RS] = cx - sh * 0.45f; b.x[LH] = cx + hp * 0.5f; b.x[RH] = cx - hp * 0.5f;
                set(b, LE, cx + sh * 0.6f, top + 0.36f * tall); set(b, LW, cx + sh * 0.5f, top + 0.52f * tall);
                set(b, RE, cx - sh * 0.6f, top + 0.36f * tall); set(b, RW, cx - sh * 0.4f, top + 0.52f * tall);
                set(b, RK, cx - hp * 0.2f, top + 0.72f * tall); set(b, RA, cx - hp * 0.6f, top + 0.97f * tall); break;
            case "lean": set(b, RK, cx + hp * 0.3f, top + 0.73f * tall); set(b, RA, cx + hp * 1.6f, top + 0.97f * tall);
                set(b, RE, cx - sh * 1.6f, top + 0.4f * tall); set(b, RW, cx - sh * 2.4f, top + 0.5f * tall); break;
            case "sit": for (int i : new int[]{LH, RH}) b.y[i] = top + 0.62f * tall;
                set(b, LK, cx + hp * 1.6f, top + 0.66f * tall); set(b, RK, cx - hp * 1.6f, top + 0.66f * tall);
                set(b, LA, cx + hp * 1.5f, top + 0.97f * tall); set(b, RA, cx - hp * 1.5f, top + 0.97f * tall);
                set(b, LW, cx + sh * 1.0f, top + 0.6f * tall); set(b, RW, cx - sh * 1.0f, top + 0.6f * tall); break;
            case "hold": set(b, LE, cx + sh * 0.9f, top + 0.4f * tall); set(b, RE, cx - sh * 0.9f, top + 0.4f * tall);
                set(b, LW, cx + sh * 0.35f, top + 0.33f * tall); set(b, RW, cx - sh * 0.35f, top + 0.33f * tall); break;
            case "bike": set(b, LE, cx + sh * 1.5f, top + 0.4f * tall); set(b, LW, cx + sh * 2.8f, top + 0.5f * tall); break;
            default: break; // "stand": arms down
        }
        return b;
    }

    private static void set(Body b, int i, float x, float y) { b.x[i] = x; b.y[i] = y; }

    /** One pose of our library. */
    static final class Pose {
        final String id, name, group, how;
        final Body[] people;
        final boolean bike, product, full;

        Pose(String id, String group, String name, String how, boolean full, boolean bike, boolean product, Body... people) {
            this.id = id; this.group = group; this.name = name; this.how = how; this.full = full; this.bike = bike; this.product = product; this.people = people;
        }
    }

    static final String[] GROUPS = {"ఒక్కరు", "జంట", "కుటుంబం", "గుంపు", "బైక్‌తో", "ఫంక్షన్", "ప్రయాణం", "వస్తువు"};

    static final Pose[] POSES = {
            new Pose("stand", "ఒక్కరు", "నిటారుగా, సహజంగా", "బరువు ఒక కాలిపై, భుజాలు వదులుగా, కెమెరా కళ్ళ ఎత్తులో", true, false, false, body(0.5f, 0.78f, 0.92f, "stand")),
            new Pose("crossed", "ఒక్కరు", "చేతులు కట్టుకుని", "ఛాతీ ముందు చేతులు కట్టుకుని, కొంచెం నవ్వు", true, false, false, body(0.5f, 0.78f, 0.92f, "crossed")),
            new Pose("pockets", "ఒక్కరు", "జేబుల్లో చేతులు", "బొటనవేళ్లు బయట, భుజాలు వెనక్కి", true, false, false, body(0.5f, 0.78f, 0.92f, "pockets")),
            new Pose("hip", "ఒక్కరు", "ఒక చేయి నడుము మీద", "మోచేయి బయటికి, శరీరం కొంచెం పక్కకి", true, false, false, body(0.5f, 0.78f, 0.92f, "hip")),
            new Pose("turn", "ఒక్కరు", "కొంచెం పక్కకి తిరిగి", "శరీరం 30° పక్కకి, ముఖం కెమెరా వైపు", true, false, false, body(0.5f, 0.78f, 0.92f, "turn")),
            new Pose("lean", "ఒక్కరు", "గోడకి ఆనుకుని", "ఒక కాలు మీద ఇంకోటి, భుజం గోడకి", true, false, false, body(0.52f, 0.78f, 0.92f, "lean")),
            new Pose("sit", "ఒక్కరు", "కూర్చుని", "నిటారుగా కూర్చుని, మోకాళ్ళు కొంచెం పక్కకి", true, false, false, body(0.5f, 0.66f, 0.92f, "sit")),
            new Pose("couple", "జంట", "పక్కపక్కన", "భుజాలు దగ్గరగా, ఇద్దరూ కొంచెం లోపలికి తిరిగి", true, false, false,
                    body(0.38f, 0.74f, 0.92f, "stand"), body(0.62f, 0.7f, 0.92f, "stand")),
            new Pose("family3", "కుటుంబం", "ముగ్గురు", "పిల్లలు మధ్యలో ముందు, పెద్దలు వెనక భుజాలపై చేయి", true, false, false,
                    body(0.3f, 0.74f, 0.92f, "stand"), body(0.5f, 0.5f, 0.94f, "stand"), body(0.7f, 0.7f, 0.92f, "stand")),
            new Pose("family4", "కుటుంబం", "నలుగురు", "పొడవాళ్ళు వెనక, పొట్టివాళ్ళు ముందు, ఎవరి ముఖమూ కనపడకుండా ఉండకూడదు", true, false, false,
                    body(0.25f, 0.72f, 0.9f, "stand"), body(0.42f, 0.5f, 0.94f, "stand"), body(0.6f, 0.52f, 0.94f, "stand"), body(0.76f, 0.7f, 0.9f, "stand")),
            new Pose("group", "గుంపు", "గుంపుగా వరుసలో", "అంచుల వాళ్ళు కొంచెం లోపలికి తిరిగి, అందరి ముఖాలు కనపడాలి", true, false, false,
                    body(0.12f, 0.5f, 0.9f, "stand"), body(0.31f, 0.52f, 0.9f, "stand"), body(0.5f, 0.54f, 0.9f, "stand"), body(0.69f, 0.52f, 0.9f, "stand"), body(0.88f, 0.5f, 0.9f, "stand")),
            new Pose("bike_stand", "బైక్‌తో", "బైక్ పక్కన", "బైక్‌ని 3/4 కోణంలో, ముందు చక్రం కొంచెం తిప్పి; ఒక చేయి హ్యాండిల్ మీద", true, true, false, body(0.3f, 0.72f, 0.92f, "bike")),
            new Pose("bike_lean", "బైక్‌తో", "బైక్‌కి ఆనుకుని", "బైక్ సీటు దగ్గర ఆనుకుని, కాళ్ళు ఒకదానిమీద ఒకటి", true, true, false, body(0.32f, 0.72f, 0.92f, "lean")),
            new Pose("namaste", "ఫంక్షన్", "నమస్కారం", "చేతులు ఛాతీ ముందు, చిరునవ్వు", true, false, false, body(0.5f, 0.78f, 0.92f, "namaste")),
            new Pose("guests", "ఫంక్షన్", "అతిథులతో", "ముఖ్యమైనవాళ్ళు మధ్యలో, అందరూ కెమెరా వైపు", true, false, false,
                    body(0.3f, 0.7f, 0.92f, "stand"), body(0.5f, 0.72f, 0.92f, "namaste"), body(0.7f, 0.7f, 0.92f, "stand")),
            new Pose("open", "ప్రయాణం", "చేతులు చాపి", "కొండ / సముద్రం ముందు, చేతులు పైకి చాపి", true, false, false, body(0.5f, 0.7f, 0.92f, "open")),
            new Pose("wave", "ప్రయాణం", "చేయి ఊపుతూ", "ఒక చేయి పైకి, వెనకాల చోటు కనపడేలా పక్కకి నిలబడి", true, false, false, body(0.36f, 0.66f, 0.92f, "wave")),
            new Pose("hold", "వస్తువు", "వస్తువు చేతిలో", "వస్తువు ఛాతీ ఎత్తులో, కెమెరా వైపు; లోగో / అక్షరాలు చేతితో కప్పకండి", false, false, true, body(0.5f, 0.95f, 1.05f, "hold")),
    };

    static Pose pose(String id) {
        for (Pose p : POSES) if (p.id.equals(id)) return p;
        return null;
    }

    // ================================================================ comparing a live body to a pose

    /** What to tell: to the person in the photo, to whoever holds the phone, an arrow, and the match %. */
    static final class Advice {
        int match;
        String subject = "", camera = "";
        int arrow; // 0 none, 1 left, 2 right, 3 up, 4 down, 5 closer, 6 back
        boolean ready;
    }

    static final String[] ARROWS = {"", "⬅️", "➡️", "⬆️", "⬇️", "🔍 దగ్గరగా", "↩️ వెనక్కి"};

    /** Angle (degrees, 0 = to the right, 90 = down) from point a to point b. */
    static float angle(Body b, int a, int c) { return (float) Math.toDegrees(Math.atan2(b.y[c] - b.y[a], b.x[c] - b.x[a])); }

    static float diff(float a, float b) { float d = Math.abs(a - b) % 360; return d > 180 ? 360 - d : d; }

    private static final int[][] LIMBS = {{LS, LE}, {LE, LW}, {RS, RE}, {RE, RW}, {LH, LK}, {LK, LA}, {RH, RK}, {RK, RA}};
    private static final String[] LIMB = {"ఎడమ చేయి (భుజం నుంచి)", "ఎడమ ముంజేయి", "కుడి చేయి (భుజం నుంచి)", "కుడి ముంజేయి", "ఎడమ తొడ", "ఎడమ కాలు", "కుడి తొడ", "కుడి కాలు"};

    /**
     * The live body against the pose's first person: limb angles (the biggest miss → one Telugu tip), then place and
     * size. front = the front (selfie) camera: the screen is a mirror, so his left is the screen's left.
     */
    static Advice compare(Pose p, Body live, boolean front) {
        Advice a = new Advice();
        if (p == null || live == null || p.people.length == 0) return a;
        Body t = p.people[0];
        if (p.people.length > 1) { // (groups: only the place / size of the whole group)
            a.match = 70;
        }
        float worst = 0, sum = 0;
        int n = 0, wi = -1;
        for (int i = 0; i < LIMBS.length; i++) {
            int s = LIMBS[i][0], e = LIMBS[i][1];
            if (!live.seen(s) || !live.seen(e)) continue;
            if (!p.full && i >= 4) continue;
            float d = diff(angle(t, s, e), angle(live, s, e));
            sum += Math.min(d, 90);
            n++;
            if (d > worst) { worst = d; wi = i; }
        }
        float limbScore = n == 0 ? 0.5f : 1f - sum / n / 90f;
        // place and size
        float tcx = t.cx(), lcx = live.cx();
        float th = Math.max(0.05f, t.y[LA] - t.y[NOSE]), lh = Math.max(0.02f, Math.max(live.y[LA], live.y[RA]) - live.y[NOSE]);
        boolean feet = live.seen(LA) || live.seen(RA);
        if (!p.full || !feet) { th = Math.max(0.05f, (t.y[LH] + t.y[RH]) / 2 - t.y[NOSE]); lh = Math.max(0.02f, (live.y[LH] + live.y[RH]) / 2 - live.y[NOSE]); }
        float dx = lcx - tcx, size = lh / th;
        float placeScore = Math.max(0, 1 - Math.abs(dx) * 3) * Math.max(0, 1 - Math.abs(size - 1) * 1.5f);
        a.match = Math.round(100 * (p.people.length > 1 ? 0.3f * limbScore + 0.7f * placeScore : 0.65f * limbScore + 0.35f * placeScore));
        // the one thing to say (the biggest miss first)
        if (size < 0.75f) { a.subject = "కొంచెం దగ్గరగా రండి"; a.camera = "ఇంకా దగ్గరగా వెళ్ళండి (లేదా జూమ్ పెంచండి)"; a.arrow = 5; }
        else if (size > 1.3f) { a.subject = "కొంచెం వెనక్కి వెళ్ళండి"; a.camera = "కొంచెం వెనక్కి వెళ్ళండి (లేదా జూమ్ తగ్గించండి)"; a.arrow = 6; }
        else if (Math.abs(dx) > 0.08f) {
            boolean toScreenLeft = dx > 0; // he is right of where the pose wants him
            // back camera: the screen's left is HIS right; selfie: the same side
            a.subject = (toScreenLeft ^ front ? "మీ కుడివైపుకి" : "మీ ఎడమవైపుకి") + " ఒక అడుగు జరగండి";
            a.camera = toScreenLeft ? "ఫోన్‌ను కొంచెం కుడికి జరపండి" : "ఫోన్‌ను కొంచెం ఎడమకి జరపండి";
            a.arrow = toScreenLeft ? 2 : 1;
        } else if (wi >= 0 && worst > 28 && p.people.length == 1) {
            int s = LIMBS[wi][0], e = LIMBS[wi][1];
            float want = t.y[e] - t.y[s], have = live.y[e] - live.y[s];
            boolean leg = wi >= 4;
            String limb = LIMB[wi];
            if (leg) a.subject = (wi % 2 == 1 ? (want > have ? "మీ " + limb + " కొంచెం నిటారుగా" : "మోకాలు కొంచెం వంచండి") : (want > have ? limb + " కొంచెం కిందికి" : limb + " కొంచెం పైకి / పక్కకి"));
            else a.subject = "మీ " + limb + " కొంచెం " + (want < have ? "పైకి" : "కిందికి");
            a.camera = "చెప్పండి: \"" + a.subject + "\"";
        }
        a.ready = a.match >= 85;
        if (a.ready) { a.subject = "అలాగే ఉండండి, బాగుంది!"; a.camera = "బాగుంది, ఇప్పుడే తీయండి"; a.arrow = 0; }
        return a;
    }

    /** Feet / joints cut by the frame's bottom (only when the body's lower part should show). */
    static String cutTip(Body b) {
        if (b == null) return null;
        boolean knees = b.seen(LK) || b.seen(RK), ankles = b.seen(LA) || b.seen(RA);
        float bottomKnee = Math.max(b.seen(LK) ? b.y[LK] : 0, b.seen(RK) ? b.y[RK] : 0);
        float bottomAnkle = Math.max(b.seen(LA) ? b.y[LA] : 0, b.seen(RA) ? b.y[RA] : 0);
        if (knees && !ankles && bottomKnee > 0.82f) return "కాళ్ళు కట్ అవుతున్నాయి: కొంచెం వెనక్కి వెళ్ళండి లేదా ఫోన్ కొంచెం కిందికి వంచండి";
        if (ankles && bottomAnkle > 0.975f) return "పాదాలు అంచుకి తగులుతున్నాయి: కింద కొంచెం ఖాళీ ఉంచండి";
        if (knees && Math.abs(bottomKnee - 1f) < 0.03f) return "మోకాళ్ళ దగ్గర కట్ కాకూడదు: పూర్తిగా లేదా తొడల మధ్య వరకు తీయండి";
        float elbow = Math.max(b.seen(LE) ? b.y[LE] : 0, b.seen(RE) ? b.y[RE] : 0);
        if (!knees && b.seen(LE) && Math.abs(elbow - 1f) < 0.03f) return "మోచేతుల దగ్గర కట్ కాకూడదు: కొంచెం పైకి లేదా నడుము వరకు";
        return null;
    }

    // ================================================================ 🖼️ "ఈ ఫోటో లాగా తీయి"

    /** A photo's look: light, colour, face place / size / light side, background, shape, lens. */
    static final class Ref {
        float meanY, spread, warmth, sat, bgY = -1, faceY = -1, faceSide, bgBlur, aspect = 0.75f, tilt;
        float fl = -1, ft, fr, fb; // face box (0..1), fl < 0 = none
        int faces, focal35, iso;
        float expS, ev;
        boolean flash, silhouette, backlit;
        Body body;

        boolean hasFace() { return fl >= 0; }
        float faceH() { return fb - ft; }
        float faceCx() { return (fl + fr) / 2; }
        float faceCy() { return (ft + fb) / 2; }
    }

    /** The look of a picture (px = w×h ARGB, small is fine); face = {l, t, r, b} 0..1 or null; faces = how many. */
    static Ref ref(int[] px, int w, int h, float[] face, int faces, Body body) {
        Ref r = new Ref();
        int n = w * h;
        if (n == 0) return r;
        int[] hist = new int[256];
        double sr = 0, sb = 0, sat = 0;
        for (int c : px) {
            int R = (c >> 16) & 255, G = (c >> 8) & 255, B = c & 255;
            hist[(R * 77 + G * 150 + B * 29) >> 8]++;
            sr += R; sb += B;
            sat += Math.max(R, Math.max(G, B)) - Math.min(R, Math.min(G, B));
        }
        double m = 0;
        for (int v = 0; v < 256; v++) m += v * (double) hist[v];
        r.meanY = (float) (m / n / 255);
        r.spread = (StudioFx.pct(hist, n, 0.98) - StudioFx.pct(hist, n, 0.02)) / 255f;
        r.warmth = (float) ((sr - sb) / Math.max(1, sr + sb));
        r.sat = (float) (sat / n / 255);
        r.aspect = w / (float) h;
        r.faces = faces;
        r.body = body;
        if (face != null) {
            r.fl = face[0]; r.ft = face[1]; r.fr = face[2]; r.fb = face[3];
            int x0 = (int) (face[0] * w), x1 = (int) (face[2] * w), y0 = (int) (face[1] * h), y1 = (int) (face[3] * h);
            r.faceY = StudioFx.meanLuma(px, w, h, x0, y0, x1, y1) / 255f;
            int mid = (x0 + x1) / 2;
            float L = StudioFx.meanLuma(px, w, h, x0, y0, mid, y1), Rr = StudioFx.meanLuma(px, w, h, mid, y0, x1, y1);
            r.faceSide = (Rr - L) / Math.max(1f, Math.max(L, Rr)); // + = light from the photo's right
            // the background: the top corners and sides away from the face
            float bg = 0;
            int k = 0;
            int[][] boxes = {{0, 0, w / 4, h / 3}, {w - w / 4, 0, w, h / 3}, {0, h / 3, w / 6, 2 * h / 3}, {w - w / 6, h / 3, w, 2 * h / 3}};
            for (int[] b : boxes) { if (b[2] < x0 || b[0] > x1 || b[3] < y0) { bg += StudioFx.meanLuma(px, w, h, b[0], b[1], b[2], b[3]); k++; } }
            r.bgY = k == 0 ? r.meanY : bg / k / 255f;
            r.backlit = r.bgY - r.faceY > 0.22f;
            r.silhouette = r.faceY < 0.12f && r.bgY > 0.45f;
            // background blur: edge strength around vs on the face
            float fs = edge(px, w, h, x0, y0, x1, y1), bs = 0;
            k = 0;
            for (int[] b : boxes) { if (b[2] < x0 || b[0] > x1 || b[3] < y0) { bs += edge(px, w, h, b[0], b[1], b[2], b[3]); k++; } }
            bs = k == 0 ? fs : bs / k;
            r.bgBlur = fs <= 0 ? 0 : Math.max(0, Math.min(1, 1 - bs / fs));
        } else if (body == null) {
            // no face: the subject = the middle
            r.silhouette = r.meanY < 0.25f && StudioFx.pct(hist, n, 0.95) > 200;
        }
        int[] g = new int[n];
        for (int i = 0; i < n; i++) g[i] = StudioFx.luma(px[i]);
        r.tilt = (float) StudioFx.autoLevel(g, w, h);
        return r;
    }

    private static float edge(int[] px, int w, int h, int x0, int y0, int x1, int y1) {
        x0 = Math.max(1, x0); y0 = Math.max(1, y0); x1 = Math.min(w - 1, x1); y1 = Math.min(h - 1, y1);
        long s = 0, n = 0;
        for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
            int i = y * w + x;
            s += Math.abs(StudioFx.luma(px[i + 1]) - StudioFx.luma(px[i - 1])) + Math.abs(StudioFx.luma(px[i + w]) - StudioFx.luma(px[i - w]));
            n++;
        }
        return n == 0 ? 0 : s / (float) n;
    }

    /** The camera's settings for a reference: zoom, EV, white balance, Samsung mode, shape, and why. */
    static final class Setup {
        float zoom = 1, ev;
        int kelvin, ext = ProShot.EXT_NONE;
        String aspect = "4:3";
        final List<String> lines = new ArrayList<>();
    }

    /** lenses = the zoom steps this phone has; ext = Samsung modes open to apps; live = the scene now (may be null). */
    static Setup setup(Ref r, float[] lenses, boolean[] ext, Ref live) {
        Setup s = new Setup();
        if (r.focal35 > 0) {
            float z = r.focal35 / 24f;
            s.zoom = nearest(lenses, z);
            s.lines.add("📏 అసలు లెన్స్ " + r.focal35 + "mm → " + ProShot.trimZoom(s.zoom) + "×");
        } else if (r.hasFace() && live != null && live.hasFace()) {
            s.zoom = 0; // (from the face size, live)
        } else if (r.hasFace()) {
            float fh = r.faceH();
            s.zoom = fh > 0.35f ? nearest(lenses, 2.7f) : fh > 0.15f ? nearest(lenses, 2f) : 1f;
            s.lines.add(fh > 0.35f ? "🙂 దగ్గరి ముఖం ఫోటో: " + ProShot.trimZoom(s.zoom) + "× (ముఖం సహజంగా వస్తుంది)" : "🧍 " + ProShot.trimZoom(s.zoom) + "×");
        }
        float ar = r.aspect < 1 ? 1 / r.aspect : r.aspect;
        s.aspect = Math.abs(ar - 1) < 0.12f ? "1:1" : ar > 1.55f ? "16:9" : "4:3";
        s.lines.add("🖼️ ఆకారం " + s.aspect + (r.aspect < 1 ? " (నిలువు)" : r.aspect > 1.05f ? " (అడ్డం: ఫోన్ తిప్పండి)" : ""));
        if (r.silhouette) { s.ev = -1.7f; s.lines.add("🌑 సిల్హౌట్: వెలుగు తగ్గించి మనిషి నల్లగా, ఆకాశం రంగుగా"); }
        else {
            float target = r.hasFace() && r.faceY >= 0 ? r.faceY : r.meanY;
            float now = live == null ? 0.45f : live.hasFace() && live.faceY >= 0 ? live.faceY : live.meanY;
            s.ev = Math.max(-2f, Math.min(2f, (float) (Math.log(Math.max(0.03, target) / Math.max(0.03, now)) / Math.log(2) * 1.2)));
            if (Math.abs(s.ev) >= 0.3f) s.lines.add(String.format(Locale.ROOT, "☀️ వెలుగు %+.1f EV (ఆ ఫోటో అంత %s)", s.ev, s.ev > 0 ? "కాంతిగా" : "ముదురుగా"));
        }
        if (r.warmth > 0.12f) { s.kelvin = 6500; s.lines.add("🔥 వెచ్చని రంగు (వైట్ బ్యాలెన్స్ 6500K)"); }
        else if (r.warmth < -0.06f) { s.kelvin = 4200; s.lines.add("❄️ చల్లని నీలి రంగు (వైట్ బ్యాలెన్స్ 4200K)"); }
        if (r.bgBlur > 0.55f && r.hasFace() && ext.length > ProShot.EXT_BOKEH && ext[ProShot.EXT_BOKEH]) { s.ext = ProShot.EXT_BOKEH; s.lines.add("🧑 వెనకాల బ్లర్ (Samsung Bokeh)"); }
        else if (r.bgBlur > 0.55f && r.hasFace()) s.lines.add("🧑 వెనకాల బ్లర్: మనిషి గోడకి దూరంగా, 2.7× లో దగ్గరగా తీయండి");
        if (r.meanY < 0.18f && !r.silhouette && ext.length > ProShot.EXT_NIGHT && ext[ProShot.EXT_NIGHT]) { s.ext = ProShot.EXT_NIGHT; s.lines.add("🌙 రాత్రి ఫోటో (Samsung Night)"); }
        if (r.backlit && !r.silhouette) s.lines.add("🌅 వెనక వెలుగు ఉన్న ఫోటో: ముఖం మీద వెలుగు కొలుస్తాను");
        if (Math.abs(r.tilt) > 4) s.lines.add(String.format(Locale.ROOT, "📐 ఆ ఫోటో %.0f° వంపుగా తీశారు", Math.abs(r.tilt)));
        if (r.flash) s.lines.add("⚡ ఫ్లాష్‌తో తీశారు");
        return s;
    }

    static float nearest(float[] lenses, float z) {
        if (lenses == null || lenses.length == 0) return Math.max(1, z);
        float best = lenses[0];
        for (float l : lenses) if (Math.abs(Math.log(l / z)) < Math.abs(Math.log(best / z))) best = l;
        return Math.abs(best - z) / z < 0.25f ? best : z;
    }

    /**
     * Live against the reference: framing (face place / size), light (brightness, light side, warmth), tilt and pose
     * → a match % and the one thing to say (to the person, to the phone holder) with an arrow.
     */
    static Advice compare(Ref r, Ref live, boolean front, float rollDeg) {
        Advice a = new Advice();
        if (r == null || live == null) return a;
        float frame = 0.6f, light, tilt = 1f, pose = 1f;
        String tipS = "", tipC = "";
        int arrow = 0;
        if (r.hasFace() && live.hasFace()) {
            float ds = live.faceH() / Math.max(0.02f, r.faceH());
            float dx = live.faceCx() - r.faceCx(), dy = live.faceCy() - r.faceCy();
            frame = Math.max(0, 1 - Math.abs(ds - 1) * 1.6f) * Math.max(0, 1 - (Math.abs(dx) + Math.abs(dy)) * 2.5f);
            if (ds < 0.8f) { tipS = "కొంచెం దగ్గరగా రండి"; tipC = "ఫోన్‌తో కొంచెం దగ్గరగా వెళ్ళండి"; arrow = 5; }
            else if (ds > 1.25f) { tipS = "కొంచెం వెనక్కి"; tipC = "కొంచెం వెనక్కి వెళ్ళండి"; arrow = 6; }
            else if (Math.abs(dx) > 0.07f) {
                boolean moveLeft = dx > 0; // face too far right on the screen → frame moves right (phone right) or person moves
                tipC = moveLeft ? "ఫోన్‌ను కొంచెం కుడికి తిప్పండి" : "ఫోన్‌ను కొంచెం ఎడమకి తిప్పండి";
                tipS = (moveLeft ^ front ? "మీ కుడివైపుకి" : "మీ ఎడమవైపుకి") + " కొంచెం జరగండి";
                arrow = moveLeft ? 2 : 1;
            } else if (Math.abs(dy) > 0.07f) {
                boolean faceLow = dy > 0;
                tipC = faceLow ? "ఫోన్ కొంచెం కిందికి వంచండి" : "ఫోన్ కొంచెం పైకి ఎత్తండి";
                tipS = tipC;
                arrow = faceLow ? 4 : 3;
            }
        } else if (r.hasFace() != live.hasFace()) {
            frame = 0.3f;
            tipS = r.hasFace() ? "ఆ ఫోటోలో ముఖం ఉంది: కెమెరా వైపు చూడండి" : "";
            tipC = r.hasFace() ? "మనిషి ముఖం ఫ్రేమ్‌లో రావాలి" : "";
        }
        float dY = Math.abs(live.meanY - r.meanY), dW = Math.abs(live.warmth - r.warmth);
        light = Math.max(0, 1 - dY * 2.5f) * Math.max(0, 1 - dW * 3);
        if (r.hasFace() && live.hasFace() && Math.abs(r.faceSide) > 0.1f && Math.signum(r.faceSide) != Math.signum(live.faceSide) && Math.abs(live.faceSide) > 0.08f) {
            light *= 0.7f;
            if (tipS.isEmpty()) { tipS = "వెలుగు ఇంకో వైపు నుంచి రావాలి: కొంచెం తిరగండి"; tipC = "వెలుగు వైపు మార్చండి (మనిషి కొంచెం తిరగాలి)"; }
        }
        if (r.backlit && !live.backlit && tipS.isEmpty()) { tipS = "సూర్యుడు / వెలుగు మీ వెనక ఉండాలి"; tipC = "వెలుగు మనిషి వెనక వచ్చేలా తిరగండి"; light *= 0.8f; }
        float rt = r.tilt, lt = -rollDeg;
        tilt = Math.max(0, 1 - diff(rt, lt) / 20f);
        if (tipS.isEmpty() && diff(rt, lt) > 5) { tipC = Math.abs(rt) > 4 ? "ఆ ఫోటోలాగే ఫోన్ కొంచెం వంచండి" : "ఫోన్ నిటారుగా పట్టుకోండి"; tipS = tipC; }
        if (r.body != null && live.body != null) {
            Pose p = new Pose("ref", "", "", "", true, false, false, r.body);
            Advice pa = compare(p, live.body, front);
            pose = pa.match / 100f;
            if (tipS.isEmpty() && !pa.subject.isEmpty() && !pa.ready) { tipS = pa.subject; tipC = pa.camera; arrow = pa.arrow; }
        }
        a.match = Math.round(100 * (0.4f * frame + 0.25f * light + 0.1f * tilt + 0.25f * pose));
        a.subject = tipS;
        a.camera = tipC;
        a.arrow = arrow;
        a.ready = a.match >= 90;
        if (a.ready) { a.subject = "అలాగే ఉండండి!"; a.camera = "అచ్చం అలాగే ఉంది, తీయండి"; a.arrow = 0; }
        return a;
    }

    // ================================================================ 🎨 colour like the reference

    /** Mean and spread of brightness and the two colour axes: {mY, mCb, mCr, sY, sCb, sCr}. */
    static float[] colorStats(int[] px) {
        double[] s = new double[3], q = new double[3];
        for (int c : px) {
            double[] v = ycc(c);
            for (int k = 0; k < 3; k++) { s[k] += v[k]; q[k] += v[k] * v[k]; }
        }
        int n = Math.max(1, px.length);
        float[] o = new float[6];
        for (int k = 0; k < 3; k++) { double m = s[k] / n; o[k] = (float) m; o[3 + k] = (float) Math.sqrt(Math.max(1e-6, q[k] / n - m * m)); }
        return o;
    }

    private static double[] ycc(int c) {
        double r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        return new double[]{0.299 * r + 0.587 * g + 0.114 * b, 128 - 0.168736 * r - 0.331264 * g + 0.5 * b, 128 + 0.5 * r - 0.418688 * g - 0.081312 * b};
    }

    /** The picture's colours moved toward the reference's (amount 0..1), in place. */
    static void transfer(int[] px, float[] from, float[] to, float amount) {
        float a = StudioFx.clampf(amount, 0, 1);
        for (int i = 0; i < px.length; i++) {
            double[] v = ycc(px[i]);
            double[] o = new double[3];
            for (int k = 0; k < 3; k++) {
                double z = (v[k] - from[k]) / Math.max(1e-3, from[3 + k]);
                double ratio = Math.min(1.8, Math.max(0.55, to[3 + k] / Math.max(1e-3, from[3 + k])));
                double t = from[k] + (to[k] - from[k]) + z * from[3 + k] * ratio;
                o[k] = v[k] + (t - v[k]) * a;
            }
            double Y = o[0], cb = o[1] - 128, cr = o[2] - 128;
            int r = StudioFx.clamp((int) Math.round(Y + 1.402 * cr)), g = StudioFx.clamp((int) Math.round(Y - 0.344136 * cb - 0.714136 * cr)), b = StudioFx.clamp((int) Math.round(Y + 1.772 * cb));
            px[i] = (px[i] & 0xFF000000) | (r << 16) | (g << 8) | b;
        }
    }

    // ================================================================ 🗂️ which reference suits now

    static final class Pick {
        int index, score;
        final List<String> ok = new ArrayList<>(), warn = new ArrayList<>();
    }

    /**
     * Each reference against the scene now (light, warmth, backlight, people) and the sun: the best first, with ✅
     * reasons and ⚠️ "not now" reasons (minutesToGolden ≥ 0: golden light comes in that many minutes).
     */
    static List<Pick> choose(List<Ref> refs, Ref live, int peopleNow, double sunElev, int minutesToGolden) {
        List<Pick> out = new ArrayList<>();
        for (int i = 0; i < refs.size(); i++) {
            Ref r = refs.get(i);
            Pick p = new Pick();
            p.index = i;
            float s = 100;
            boolean refGolden = r.warmth > 0.12f && r.meanY > 0.2f && r.meanY < 0.6f;
            boolean refNight = r.meanY < 0.18f;
            boolean nowNight = live.meanY < 0.18f || sunElev < -6;
            boolean nowGolden = sunElev > -4 && sunElev < 8;
            if (refNight && !nowNight) { s -= 45; p.warn.add("ఇది రాత్రి ఫోటో, ఇప్పుడు పగలు"); }
            else if (!refNight && nowNight) { s -= 40; p.warn.add("ఇది పగటి / వెలుగు ఫోటో, ఇప్పుడు చీకటి"); }
            else if (refNight) p.ok.add("రాత్రి వెలుగు సరిపోతుంది");
            if (refGolden && !nowGolden && !nowNight) {
                s -= 30;
                p.warn.add(minutesToGolden > 0 ? "ఇది బంగారు సాయంత్రం వెలుగు ఫోటో: ఇంకా " + minutesToGolden + " నిమిషాల్లో వెలుగు సరిపోతుంది" : "ఇది బంగారు వెలుగు ఫోటో: ఇప్పుడు వెలుగు తెల్లగా ఉంది");
            } else if (refGolden) p.ok.add("బంగారు వెలుగు ఇప్పుడే ఉంది");
            float dw = Math.abs(r.warmth - live.warmth);
            if (dw < 0.06f && !refGolden) p.ok.add("రంగు వెచ్చదనం ఒకేలా"); else if (dw > 0.15f) s -= 10;
            if (r.backlit && live.backlit) p.ok.add("వెనక వెలుగు ఇప్పుడూ ఉంది");
            else if (r.backlit) { s -= 12; p.warn.add("ఇది వెనక వెలుగు ఫోటో: సూర్యుడిని మనిషి వెనక ఉంచాలి"); }
            int need = Math.max(r.faces, r.body != null ? 1 : 0);
            if (need > 0 && peopleNow >= need) p.ok.add(need == 1 ? "ఒక్కరి ఫోటో, మనిషి ఉన్నారు" : need + " మంది ఫోటో, అంతమంది ఉన్నారు");
            else if (need > 1 && peopleNow < need) { s -= 15; p.warn.add(need + " మంది కావాలి, ఇప్పుడు " + peopleNow); }
            if (Math.abs(r.meanY - live.meanY) < 0.12f) p.ok.add("వెలుగు దాదాపు అంతే");
            p.score = Math.max(0, Math.round(s));
            out.add(p);
        }
        out.sort((x, y) -> y.score - x.score);
        return out;
    }

    // ================================================================ 🌇 sun: golden and blue hours

    /** The sun's height over the horizon (degrees) at a place and moment (NOAA's simple formulas). */
    static double sunElevation(double lat, double lon, long utcMillis) {
        double jd = utcMillis / 86400000.0 + 2440587.5;
        double t = (jd - 2451545.0) / 36525.0;
        double L0 = (280.46646 + t * (36000.76983 + t * 0.0003032)) % 360;
        double M = 357.52911 + t * (35999.05029 - 0.0001537 * t);
        double e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t);
        double Mr = Math.toRadians(M);
        double C = Math.sin(Mr) * (1.914602 - t * (0.004817 + 0.000014 * t)) + Math.sin(2 * Mr) * (0.019993 - 0.000101 * t) + Math.sin(3 * Mr) * 0.000289;
        double trueLong = L0 + C;
        double omega = 125.04 - 1934.136 * t;
        double lambda = trueLong - 0.00569 - 0.00478 * Math.sin(Math.toRadians(omega));
        double eps0 = 23 + (26 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60) / 60;
        double eps = eps0 + 0.00256 * Math.cos(Math.toRadians(omega));
        double decl = Math.asin(Math.sin(Math.toRadians(eps)) * Math.sin(Math.toRadians(lambda)));
        double y = Math.tan(Math.toRadians(eps / 2));
        y *= y;
        double L0r = Math.toRadians(L0);
        double eqTime = 4 * Math.toDegrees(y * Math.sin(2 * L0r) - 2 * e * Math.sin(Mr) + 4 * e * y * Math.sin(Mr) * Math.cos(2 * L0r)
                - 0.5 * y * y * Math.sin(4 * L0r) - 1.25 * e * e * Math.sin(2 * Mr));
        double minutes = (utcMillis % 86400000L) / 60000.0;
        double tst = (minutes + eqTime + 4 * lon) % 1440;
        if (tst < 0) tst += 1440;
        double ha = tst / 4 < 0 ? tst / 4 + 180 : tst / 4 - 180;
        double latR = Math.toRadians(lat);
        double cosZ = Math.sin(latR) * Math.sin(decl) + Math.cos(latR) * Math.cos(decl) * Math.cos(Math.toRadians(ha));
        return 90 - Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, cosZ))));
    }

    /** One day's light: times (epoch ms; 0 = does not happen). Golden = sun 6° … −4°, blue = −4° … −6°. */
    static final class SunDay {
        long sunrise, sunset, goldenAmStart, goldenAmEnd, goldenPmStart, goldenPmEnd, blueAmStart, blueAmEnd, bluePmStart, bluePmEnd;
    }

    /** The day that holds 'at' in this time zone. */
    static SunDay sunDay(double lat, double lon, long at, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz);
        c.setTimeInMillis(at);
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        long day = c.getTimeInMillis();
        SunDay s = new SunDay();
        double prev = sunElevation(lat, lon, day);
        for (int m = 1; m <= 1440; m++) {
            long t = day + m * 60000L;
            double e = sunElevation(lat, lon, t);
            if (prev < -6 && e >= -6) s.blueAmStart = t;
            if (prev < -4 && e >= -4) { s.blueAmEnd = t; s.goldenAmStart = t; }
            if (prev < -0.833 && e >= -0.833) s.sunrise = t;
            if (prev < 6 && e >= 6) s.goldenAmEnd = t;
            if (prev >= 6 && e < 6) s.goldenPmStart = t;
            if (prev >= -0.833 && e < -0.833) s.sunset = t;
            if (prev >= -4 && e < -4) { s.goldenPmEnd = t; s.bluePmStart = t; }
            if (prev >= -6 && e < -6) s.bluePmEnd = t;
            prev = e;
        }
        return s;
    }

    /** Minutes until the evening golden light starts (0 = now / already, −1 = past for today). */
    static int minutesToGolden(SunDay s, long now) {
        if (s.goldenPmStart == 0) return -1;
        if (now >= s.goldenPmStart && now <= s.goldenPmEnd) return 0;
        if (now < s.goldenPmStart) return (int) ((s.goldenPmStart - now) / 60000);
        return -1;
    }

    // ================================================================ 🏆 a shoot's best photos

    /** One photo's numbers (from a small copy). */
    static final class Shot {
        long at;
        float sharp, meanY, clipHi, clipLo, eyes = -1, smile = -1;
        int faces;
        int[] tiny; // 16×16 brightness
        int score;
    }

    static Shot shot(int[] px, int w, int h, long at) {
        Shot s = new Shot();
        s.at = at;
        s.sharp = StudioFx.sharpness(px, w, h);
        int n = w * h, hi = 0, lo = 0;
        long sum = 0;
        for (int c : px) { int y = StudioFx.luma(c); sum += y; if (y > 250) hi++; if (y < 5) lo++; }
        s.meanY = sum / (float) Math.max(1, n) / 255f;
        s.clipHi = hi / (float) Math.max(1, n);
        s.clipLo = lo / (float) Math.max(1, n);
        s.tiny = new int[256];
        for (int gy = 0; gy < 16; gy++) for (int gx = 0; gx < 16; gx++) {
            int x0 = gx * w / 16, x1 = Math.max(x0 + 1, (gx + 1) * w / 16), y0 = gy * h / 16, y1 = Math.max(y0 + 1, (gy + 1) * h / 16);
            s.tiny[gy * 16 + gx] = Math.round(StudioFx.meanLuma(px, w, h, x0, y0, x1, y1));
        }
        return s;
    }

    /** 0..100: sharp, well lit, eyes open, smiling. */
    static int score(Shot s) {
        float sc = Math.min(1f, s.sharp / 14f) * 45;
        sc += (1 - Math.min(1f, Math.abs(s.meanY - 0.47f) * 2.2f)) * 20;
        sc -= Math.min(15, (s.clipHi + s.clipLo) * 150);
        if (s.faces > 0) {
            sc += s.eyes < 0 ? 10 : s.eyes >= 0.5f ? 20 : 0;
            sc += s.smile < 0 ? 5 : s.smile * 15;
        } else sc += 22;
        s.score = Math.max(0, Math.min(100, Math.round(sc)));
        return s.score;
    }

    /** Photos of the same moment together (within 30 s and looking alike); the input in time order. */
    static List<List<Integer>> groups(List<Shot> shots) {
        List<List<Integer>> out = new ArrayList<>();
        List<Integer> cur = null;
        for (int i = 0; i < shots.size(); i++) {
            Shot s = shots.get(i);
            if (cur != null) {
                Shot p = shots.get(cur.get(cur.size() - 1));
                if (Math.abs(s.at - p.at) <= 30_000 && alike(s.tiny, p.tiny)) { cur.add(i); continue; }
            }
            cur = new ArrayList<>();
            cur.add(i);
            out.add(cur);
        }
        return out;
    }

    static boolean alike(int[] a, int[] b) {
        if (a == null || b == null) return false;
        long d = 0;
        for (int i = 0; i < a.length; i++) d += Math.abs(a[i] - b[i]);
        return d / (float) a.length < 18;
    }

    /** A blurred shot: soft picture and a shaking phone (or very soft whatever). */
    static boolean blurry(float sharp, float shake) { return sharp < 3.2f || sharp < 5.5f && shake > 0.6f; }

    // ================================================================ 🎬 ideas, ✅ event shot lists, 🏍️ bike tips

    /** {name, how, the camera to use}. */
    static final String[][] VIDEO_IDEAS = {
            {"🐢 నెమ్మదిగా తిప్పడం (పాన్)", "ఫోన్ రెండు చేతులతో, మోచేతులు శరీరానికి ఆనించి, నడుము నుంచి తిరగండి. 10 సెకన్లలో 90° మాత్రమే. ముందు 2 సె ఆగి మొదలు, చివర 2 సె ఆగండి.", "1080p 30 / 4K 30, 1×"},
            {"🚶 నడుస్తూ ఫ్రేమ్‌లోకి", "ఫోన్ స్టాండ్ మీద, ఖాళీ ఫ్రేమ్‌తో రికార్డ్ మొదలు; 2 సె తర్వాత మనిషి పక్క నుంచి నడుస్తూ మధ్యకి వచ్చి కెమెరా వైపు చూడాలి.", "1080p 60 (నెమ్మది చేయొచ్చు)"},
            {"⬇️ కింద నుంచి (లో యాంగిల్)", "ఫోన్ మోకాలి ఎత్తులో, కొంచెం పైకి వంచి; మనిషి / బైక్ పెద్దగా, శక్తివంతంగా కనిపిస్తుంది. 0.6× వద్దు (ముఖం సాగుతుంది).", "4K 30, 1×"},
            {"🔄 చుట్టూ తిరుగుతూ (ఆర్బిట్)", "మనిషి / బైక్ మధ్యలో; మీరు పక్కకి చిన్న అడుగులతో అర్ధ వృత్తం నడవండి, ఫోన్ ఎప్పుడూ మధ్య వైపే. మోకాళ్ళు కొంచెం వంచి నడిస్తే ఊగదు.", "4K 30, 1×"},
            {"🏍️ బైక్ దాటిపోవడం", "మీరు రోడ్డు పక్కన స్థిరంగా; బైక్ దూరం నుంచి వచ్చి దాటిపోయే వరకు నెమ్మదిగా తిప్పుతూ వెంబడించండి. ముందే రికార్డ్ మొదలు.", "1080p 60, 1× / 2.7×"},
    };

    /** {event, shot, shot, …}. */
    static final String[][] EVENTS = {
            {"💍 పెళ్ళి / ఫంక్షన్", "వేదిక పూర్తి ఫోటో (వెడల్పుగా)", "అలంకరణ దగ్గరగా", "ముఖ్యమైనవారు ఒక్కొక్కరిగా", "కుటుంబ గుంపు ఫోటో", "ఆశీర్వాదం క్షణం", "అతిథులతో", "భోజనం / వంటకాలు", "నవ్వులు (సహజ క్షణాలు)", "వెళ్ళేటప్పుడు వీడ్కోలు"},
            {"🎂 పుట్టినరోజు", "కేక్ ఒక్కటే (దగ్గరగా)", "కొవ్వొత్తులు ఊదే క్షణం", "కేక్ కట్ చేసేటప్పుడు", "మొదటి ముక్క తినిపించడం", "కుటుంబంతో గుంపు", "బహుమతులు తెరవడం", "అలంకరణ"},
            {"🏠 గృహప్రవేశం", "ఇంటి ముందు భాగం పూర్తిగా", "గుమ్మం అలంకరణ", "లోపలికి మొదటి అడుగు", "పూజ / వేడుక క్షణం", "కుటుంబం ఇంటి ముందు", "అతిథులు", "గదులు (వెడల్పుగా, 0.6×)"},
            {"🏍️ బండి డెలివరీ", "బండి 3/4 ముందు కోణం", "తాళాలు అందుకునే క్షణం", "మీరు బండితో", "బండి పక్క నుంచి పూర్తిగా", "డాష్‌బోర్డ్ దగ్గరగా", "మొదటి రైడ్ వీడియో"},
            {"🧳 ప్రయాణం", "చోటు పేరు బోర్డు", "అక్కడి దృశ్యం వెడల్పుగా", "మీరు చోటుతో (చేతులు చాపి)", "స్థానిక భోజనం", "దారిలో", "సూర్యాస్తమయం", "బృందం ఫోటో"},
            {"📦 అమ్మకానికి వస్తువు", "ముందు నుంచి (తెల్ల / సాదా వెనకాల)", "పక్క నుంచి", "వెనక నుంచి", "లోపాలు / గీతలు ఉంటే దగ్గరగా (నిజాయితీగా)", "సైజు తెలిసేలా చేతిలో", "బిల్లు / బాక్స్ (నంబర్లు దాచి)"},
    };

    static final String[] BIKE_TIPS = {
            "బైక్‌ని 3/4 కోణంలో పెట్టండి (ముందు, ఒక పక్క రెండూ కనపడేలా), ముందు చక్రం కెమెరా వైపు కొంచెం తిప్పండి.",
            "ఫోన్ హెడ్‌లైట్ ఎత్తులో లేదా కొంచెం కింద: బైక్ శక్తివంతంగా కనిపిస్తుంది.",
            "2.7× లో కొంచెం దూరం నుంచి తీస్తే బైక్ ఆకారం సాగదు (0.6× వద్దు).",
            "వెనకాల శుభ్రంగా: స్తంభాలు, చెత్త డబ్బాలు, ఇతర బండ్లు లేకుండా.",
            "సూర్యాస్తమయం బంగారు వెలుగు లేదా మబ్బు రోజు: మెరుపులు తక్కువ, రంగు బాగుంటుంది.",
            "సైడ్ స్టాండ్ మీద, హ్యాండిల్ స్టాండ్ వైపు తిప్పితే బైక్ నిలకడగా అందంగా ఉంటుంది.",
    };

    // ================================================================ 🧠 his own editing taste

    /** His usual changes (averaged): light, contrast, colour, warmth, sharp; n = how many saves. */
    static float[] learn(float[] taste, StudioFx.Adj a) {
        float[] t = taste == null || taste.length < 6 ? new float[6] : taste.clone();
        float n = Math.min(t[5] + 1, 20);
        float k = 1f / n;
        float[] v = {a.light, a.contrast, a.color, a.warmth, a.sharp};
        for (int i = 0; i < 5; i++) t[i] = t[i] + (v[i] - t[i]) * k;
        t[5] = t[5] + 1;
        return t;
    }

    /** ✨'s numbers moved halfway toward his habit (after 3 saves at least). */
    static StudioFx.Adj withTaste(StudioFx.Adj fix, float[] taste) {
        StudioFx.Adj a = fix.copy();
        if (taste == null || taste.length < 6 || taste[5] < 3) return a;
        a.light = (a.light + taste[0]) / 2; a.contrast = (a.contrast + taste[1]) / 2; a.color = (a.color + taste[2]) / 2;
        a.warmth = (a.warmth + taste[3]) / 2; a.sharp = (a.sharp + taste[4]) / 2;
        return a;
    }

    static String tasteLine(float[] t) {
        if (t == null || t.length < 6 || t[5] < 1) return "ఇంకా నేర్చుకోలేదు";
        return String.format(Locale.ROOT, "%d సేవ్‌ల నుంచి: వెలుగు %+.0f, కాంట్రాస్ట్ %+.0f, రంగు %+.0f, వెచ్చదనం %+.0f, పదును %.0f", Math.round(t[5]), t[0], t[1], t[2], t[3], t[4]);
    }

    static String pack(float[] t) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < t.length; i++) { if (i > 0) b.append(','); b.append(t[i]); }
        return b.toString();
    }

    static float[] unpack(String s) {
        if (s == null || s.isEmpty()) return null;
        String[] p = s.split(",");
        float[] t = new float[p.length];
        try { for (int i = 0; i < p.length; i++) t[i] = Float.parseFloat(p[i]); } catch (Exception e) { return null; }
        return t;
    }
}
