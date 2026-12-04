package com.anil.jarvis;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 👔 Jarvis's dress sense (camera + studio build 6, 4 Dec 2026), pure Java (desk-tested), ₹0, on the phone: a clothes
 * photo's main colour and pattern, which shirt goes with which pant (✅ / ⚠️ with reasons in Telugu), the shoes / belt /
 * watch to match, "ఈ రోజు ఏం వేసుకోవాలి?" for the occasion and the weather (no repeats this week, 🧺 not washed yet),
 * colours that suit him (from a selfie's face tone and the face–hair contrast; nothing said about skin as good or bad),
 * and what one thing to buy next for the most new pairs (advice only; Jarvis never buys or pays).
 */
final class DressSense {
    private DressSense() {}

    // ================================================================ colours

    /** {Telugu name, r, g, b, neutral 1/0}. */
    static final Object[][] COLOURS = {
            {"తెలుపు", 245, 245, 245, 1}, {"క్రీమ్", 238, 228, 202, 1}, {"బీజ్", 212, 192, 158, 1}, {"ఖాకీ", 186, 166, 118, 1},
            {"లేత బూడిద", 192, 192, 194, 1}, {"బూడిద", 128, 128, 130, 1}, {"ముదురు బూడిద", 70, 70, 74, 1}, {"నలుపు", 24, 24, 26, 1},
            {"నేవీ", 30, 40, 78, 1}, {"డెనిమ్", 70, 96, 132, 1}, {"బ్రౌన్", 105, 68, 42, 1}, {"టాన్", 170, 122, 78, 1},
            {"ముదురు నీలం", 40, 62, 140, 0}, {"నీలం", 62, 112, 196, 0}, {"లేత నీలం", 162, 196, 232, 0}, {"టీల్", 20, 128, 128, 0},
            {"పచ్చ", 50, 140, 72, 0}, {"లేత పచ్చ", 162, 210, 160, 0}, {"ఆలివ్", 108, 110, 52, 0}, {"ఎరుపు", 200, 40, 42, 0},
            {"మెరూన్", 110, 26, 40, 0}, {"గులాబీ", 236, 162, 182, 0}, {"ఊదా", 110, 60, 142, 0}, {"లావెండర్", 190, 172, 222, 0},
            {"పసుపు", 236, 202, 60, 0}, {"ఆవాల పసుపు", 196, 152, 40, 0}, {"ఆరెంజ్", 230, 122, 40, 0}};

    static boolean neutral(String name) {
        for (Object[] c : COLOURS) if (c[0].equals(name)) return (Integer) c[4] == 1;
        return false;
    }

    static int rgbOf(String name) {
        for (Object[] c : COLOURS) if (c[0].equals(name)) return 0xFF000000 | ((Integer) c[1] << 16) | ((Integer) c[2] << 8) | (Integer) c[3];
        return 0xFF808080;
    }

    /** CIE Lab of an sRGB colour {L, a, b}. */
    static double[] lab(int rgb) {
        double[] v = {((rgb >> 16) & 255) / 255.0, ((rgb >> 8) & 255) / 255.0, (rgb & 255) / 255.0};
        for (int i = 0; i < 3; i++) v[i] = v[i] <= 0.04045 ? v[i] / 12.92 : Math.pow((v[i] + 0.055) / 1.055, 2.4);
        double x = (v[0] * 0.4124 + v[1] * 0.3576 + v[2] * 0.1805) / 0.95047;
        double y = v[0] * 0.2126 + v[1] * 0.7152 + v[2] * 0.0722;
        double z = (v[0] * 0.0193 + v[1] * 0.1192 + v[2] * 0.9505) / 1.08883;
        double fx = f(x), fy = f(y), fz = f(z);
        return new double[]{116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz)};
    }

    private static double f(double t) { return t > 0.008856 ? Math.cbrt(t) : 7.787 * t + 16 / 116.0; }

    static double dist(double[] p, double[] q) { return Math.sqrt(sq(p[0] - q[0]) + sq(p[1] - q[1]) + sq(p[2] - q[2])); }

    private static double sq(double v) { return v * v; }

    /** The nearest named colour. */
    static String name(int rgb) {
        double[] l = lab(rgb);
        String best = "బూడిద";
        double bd = 1e9;
        for (Object[] c : COLOURS) {
            double d = dist(l, lab(0xFF000000 | ((Integer) c[1] << 16) | ((Integer) c[2] << 8) | (Integer) c[3]));
            if (d < bd) { bd = d; best = (String) c[0]; }
        }
        return best;
    }

    static double lightness(int rgb) { return lab(rgb)[0]; }

    /** Hue angle (degrees) and chroma of a colour in Lab. */
    static double hue(int rgb) { double[] l = lab(rgb); double h = Math.toDegrees(Math.atan2(l[2], l[1])); return h < 0 ? h + 360 : h; }
    static double chroma(int rgb) { double[] l = lab(rgb); return Math.hypot(l[1], l[2]); }

    /** The main colour of the masked pixels (keep[i] > 0.5; null = all): the biggest of the coarse colour boxes, averaged. */
    static int dominant(int[] px, float[] keep) {
        int[] count = new int[4096];
        long[] sr = new long[4096], sg = new long[4096], sb = new long[4096];
        for (int i = 0; i < px.length; i++) {
            if (keep != null && keep[i] <= 0.5f) continue;
            int c = px[i], r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
            int k = (r >> 4) << 8 | (g >> 4) << 4 | (b >> 4);
            count[k]++; sr[k] += r; sg[k] += g; sb[k] += b;
        }
        // the box with the most pixels together with its neighbours (shading splits one colour over boxes)
        int best = -1;
        long bestN = -1;
        for (int k = 0; k < 4096; k++) {
            if (count[k] == 0) continue;
            long n = 0;
            int r = k >> 8, g = (k >> 4) & 15, b = k & 15;
            for (int dr = -1; dr <= 1; dr++) for (int dg = -1; dg <= 1; dg++) for (int db = -1; db <= 1; db++) {
                int rr = r + dr, gg = g + dg, bb = b + db;
                if (rr < 0 || gg < 0 || bb < 0 || rr > 15 || gg > 15 || bb > 15) continue;
                n += count[rr << 8 | gg << 4 | bb];
            }
            if (n > bestN) { bestN = n; best = k; }
        }
        if (best < 0) return 0xFF808080;
        long n = 0, r = 0, g = 0, b = 0;
        int R = best >> 8, G = (best >> 4) & 15, B = best & 15;
        for (int dr = -1; dr <= 1; dr++) for (int dg = -1; dg <= 1; dg++) for (int db = -1; db <= 1; db++) {
            int rr = R + dr, gg = G + dg, bb = B + db;
            if (rr < 0 || gg < 0 || bb < 0 || rr > 15 || gg > 15 || bb > 15) continue;
            int k = rr << 8 | gg << 4 | bb;
            n += count[k]; r += sr[k]; g += sg[k]; b += sb[k];
        }
        return 0xFF000000 | (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
    }

    static final String PLAIN = "plain", STRIPES = "stripes", CHECKS = "checks", PRINT = "print";
    static final String[][] PATTERNS = {{PLAIN, "సాదా"}, {STRIPES, "గీతలు"}, {CHECKS, "గళ్ళు"}, {PRINT, "డిజైన్ / ప్రింట్"}};

    static String patternName(String p) {
        for (String[] x : PATTERNS) if (x[0].equals(p)) return x[1];
        return "సాదా";
    }

    /** Plain / stripes / checks / print from the masked pixels (w × h): how much the brightness changes, and which way. */
    static String pattern(int[] px, float[] keep, int w, int h) {
        double gx = 0, gy = 0;
        int n = 0;
        double sum = 0, sum2 = 0;
        int[] hues = new int[12];
        int colourful = 0;
        for (int y = 1; y < h - 1; y++) for (int x = 1; x < w - 1; x++) {
            int i = y * w + x;
            if (keep != null && (keep[i] <= 0.5f || keep[i - 1] <= 0.5f || keep[i + 1] <= 0.5f || keep[i - w] <= 0.5f || keep[i + w] <= 0.5f)) continue;
            int l = luma(px[i]);
            gx += Math.abs(luma(px[i + 1]) - luma(px[i - 1]));
            gy += Math.abs(luma(px[i + w]) - luma(px[i - w]));
            sum += l; sum2 += l * (double) l;
            n++;
            int c = px[i], r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255, mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
            if (mx - mn > 45) { colourful++; hues[(int) (hueRgb(r, g, b) / 30) % 12]++; }
        }
        if (n < 50) return PLAIN;
        gx /= n; gy /= n;
        double sd = Math.sqrt(Math.max(0, sum2 / n - (sum / n) * (sum / n)));
        double edge = (gx + gy) / 2;
        int bins = 0;
        for (int k : hues) if (k > colourful * 0.12 && k > 30) bins++;
        if (edge < 5 && sd < 22) return PLAIN;
        if (bins >= 3) return PRINT;
        double ratio = (gx + 0.5) / (gy + 0.5);
        if (ratio > 1.9 || ratio < 1 / 1.9) return STRIPES;
        if (edge >= 7) return CHECKS;
        return PLAIN;
    }

    static int luma(int c) { return (((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 150 + (c & 255) * 29) >> 8; }

    private static double hueRgb(int r, int g, int b) {
        double R = r / 255.0, G = g / 255.0, B = b / 255.0, mx = Math.max(R, Math.max(G, B)), mn = Math.min(R, Math.min(G, B)), d = mx - mn;
        if (d < 1e-6) return 0;
        double h = mx == R ? ((G - B) / d) % 6 : mx == G ? (B - R) / d + 2 : (R - G) / d + 4;
        h *= 60;
        return h < 0 ? h + 360 : h;
    }

    // ================================================================ his clothes

    static final String SHIRT = "shirt", TSHIRT = "tshirt", PANT = "pant", JEANS = "jeans", SHOES = "shoes", BELT = "belt", WATCH = "watch";
    static final String[][] KINDS = {{SHIRT, "👔 చొక్కా"}, {TSHIRT, "👕 టీ-షర్ట్"}, {PANT, "👖 ప్యాంటు"}, {JEANS, "👖 జీన్స్"},
            {SHOES, "👞 షూస్ / చెప్పులు"}, {BELT, "🪢 బెల్ట్"}, {WATCH, "⌚ వాచ్"}};

    static String kindName(String k) {
        for (String[] x : KINDS) if (x[0].equals(k)) return x[1];
        return k;
    }

    static boolean top(String k) { return SHIRT.equals(k) || TSHIRT.equals(k); }
    static boolean bottom(String k) { return PANT.equals(k) || JEANS.equals(k); }

    static final class Item {
        String id = "", kind = SHIRT, colour = "బూడిద", pattern = PLAIN, note = "";
        int rgb = 0xFF808080;
        boolean formal = true, wash;
        long added;
        long[] worn = new long[0]; // (newest first)

        Item() {}
        Item(String id, String kind, String colour, String pattern, boolean formal) {
            this.id = id; this.kind = kind; this.colour = colour; this.rgb = rgbOf(colour); this.pattern = pattern; this.formal = formal;
        }

        long lastWorn() { return worn.length == 0 ? 0 : worn[0]; }

        String label() { return colour + " " + kindName(kind).replaceAll("^\\S+ ", "") + (PLAIN.equals(pattern) ? "" : " (" + patternName(pattern) + ")"); }
    }

    /** The colour is a "dark" one for the shoes rule. */
    static boolean darkPant(String c) { return Arrays.asList("నలుపు", "ముదురు బూడిద", "బూడిద", "నేవీ", "ముదురు నీలం").contains(c); }
    static boolean earthPant(String c) { return Arrays.asList("ఖాకీ", "బీజ్", "బ్రౌన్", "టాన్", "క్రీమ్", "ఆలివ్").contains(c); }

    /** Classic shirt colours for each pant colour (well-known safe pairs). */
    static final String[][] CLASSIC = {
            {"తెలుపు", "నేవీ నలుపు బూడిద ముదురు బూడిద ఖాకీ బీజ్ డెనిమ్ బ్రౌన్ ఆలివ్"},
            {"లేత నీలం", "నేవీ బూడిద ముదురు బూడిద ఖాకీ బీజ్ నలుపు డెనిమ్ బ్రౌన్"},
            {"గులాబీ", "బూడిద ముదురు బూడిద నేవీ డెనిమ్ బీజ్ ఖాకీ"},
            {"నలుపు", "బూడిద లేత బూడిద ఖాకీ బీజ్ డెనిమ్ తెలుపు"},
            {"నేవీ", "ఖాకీ బీజ్ బూడిద లేత బూడిద తెలుపు క్రీమ్ డెనిమ్"},
            {"మెరూన్", "బీజ్ ఖాకీ బూడిద నలుపు డెనిమ్ క్రీమ్"},
            {"ఆలివ్", "బీజ్ ఖాకీ నేవీ డెనిమ్ నలుపు క్రీమ్"},
            {"క్రీమ్", "నేవీ బ్రౌన్ ముదురు బూడిద నలుపు ఆలివ్ డెనిమ్"},
            {"లేత బూడిద", "నేవీ నలుపు ముదురు బూడిద డెనిమ్"},
            {"బూడిద", "నలుపు నేవీ డెనిమ్"},
            {"లావెండర్", "బూడిద నేవీ డెనిమ్ ముదురు బూడిద"},
            {"లేత పచ్చ", "ఖాకీ బీజ్ నేవీ డెనిమ్"},
            {"పచ్చ", "ఖాకీ బీజ్ నేవీ డెనిమ్"},
            {"ముదురు నీలం", "ఖాకీ బీజ్ బూడిద డెనిమ్"},
            {"నీలం", "ఖాకీ బీజ్ బూడిద తెలుపు డెనిమ్"},
            {"టీల్", "ఖాకీ బీజ్ బూడిద డెనిమ్"},
            {"పసుపు", "నేవీ డెనిమ్ బూడిద"},
            {"ఆవాల పసుపు", "నేవీ డెనిమ్ బూడిద నలుపు"},
            {"ఊదా", "బూడిద నలుపు డెనిమ్"},
            {"ఎరుపు", "నలుపు నేవీ డెనిమ్ బూడిద"}};

    static boolean classic(String shirt, String pant) {
        for (String[] c : CLASSIC) if (c[0].equals(shirt)) return (" " + c[1] + " ").contains(" " + pant + " ");
        return false;
    }

    /** A pair's verdict: score 0..100 with ✅ good points and ⚠️ problems (Telugu). */
    static final class Verdict {
        int score;
        final List<String> ok = new ArrayList<>(), warn = new ArrayList<>();

        String mark() { return score >= 75 ? "✅" : score >= 55 ? "👍" : "⚠️"; }
    }

    /** Does this top go with this bottom (palette = colours that suit him, may be null). */
    static Verdict pair(Item top, Item bottom, List<String> palette) {
        Verdict v = new Verdict();
        int s = 60;
        double dl = Math.abs(lightness(top.rgb) - lightness(bottom.rgb));
        boolean tn = neutral(top.colour), bn = neutral(bottom.colour);
        if (classic(top.colour, bottom.colour)) { s += 15; v.ok.add(top.colour + " + " + bottom.colour + ": క్లాసిక్ జత"); }
        if (dl >= 25) { s += 10; v.ok.add("చొక్కా, ప్యాంటు మధ్య వెలుగు తేడా బాగుంది"); }
        else if (dl < 10 && dist(lab(top.rgb), lab(bottom.rgb)) < 18) { s -= 18; v.warn.add("రెండూ దాదాపు ఒకే రంగు: కలిసిపోతాయి"); }
        if (bn) { s += 6; if (!classic(top.colour, bottom.colour)) v.ok.add(bottom.colour + " ప్యాంటు చాలా చొక్కాలకి నప్పుతుంది"); }
        if (!tn && !bn) {
            double dh = Math.abs(hue(top.rgb) - hue(bottom.rgb));
            if (dh > 180) dh = 360 - dh;
            if (dh > 95 && chroma(top.rgb) > 35 && chroma(bottom.rgb) > 35) { s -= 22; v.warn.add("రెండు గట్టి రంగులు ఎదురెదురు: గొడవగా కనిపిస్తాయి"); }
            else { s -= 10; v.warn.add("రెండూ రంగు రంగులు: ప్యాంటు సాదా రంగైతే బాగుంటుంది"); }
        }
        if ((top.colour.equals("నలుపు") && bottom.colour.equals("నేవీ")) || (top.colour.equals("నేవీ") && bottom.colour.equals("నలుపు"))) {
            s -= 15; v.warn.add("నలుపు, నేవీ దగ్గరగా ఉండి పొరపాటున కలిపినట్టు కనిపిస్తాయి");
        }
        boolean tp = !PLAIN.equals(top.pattern), bp = !PLAIN.equals(bottom.pattern);
        if (tp && bp) { s -= 20; v.warn.add("రెండిటికీ డిజైన్: ఒకటి సాదాగా ఉండాలి"); }
        else if (tp) { s += 3; v.ok.add("డిజైన్ చొక్కాకి సాదా ప్యాంటు: సరైనది"); }
        if (TSHIRT.equals(top.kind) && PANT.equals(bottom.kind) && bottom.formal) { s -= 10; v.warn.add("టీ-షర్ట్‌కి ఫార్మల్ ప్యాంటు కంటే జీన్స్ / చినోస్ బాగుంటాయి"); }
        if (palette != null && palette.contains(top.colour)) { s += 5; v.ok.add(top.colour + " మీకు నప్పే రంగు"); }
        v.score = Math.max(0, Math.min(100, s));
        return v;
    }

    // ================================================================ shoes, belt, watch

    static String shoeColour(Item s) {
        String c = s.colour;
        if (c.equals("నలుపు") || c.equals("ముదురు బూడిద")) return "black";
        if (c.equals("తెలుపు") || c.equals("లేత బూడిద") || c.equals("క్రీమ్")) return "white";
        if (c.equals("బ్రౌన్") || c.equals("టాన్") || c.equals("ఖాకీ") || c.equals("బీజ్") || c.equals("ఆవాల పసుపు")) return "brown";
        return "other";
    }

    /** How well these shoes go with this bottom for this occasion: score and a reason. */
    static Verdict shoes(Item bottom, Item shoe, String occasion) {
        Verdict v = new Verdict();
        String sc = shoeColour(shoe);
        int s = 60;
        boolean formalDay = "function".equals(occasion) || "wedding".equals(occasion) || "office".equals(occasion);
        if (darkPant(bottom.colour)) {
            if (sc.equals("black")) { s += 25; v.ok.add("ముదురు ప్యాంటుకి నల్ల షూస్"); }
            else if (sc.equals("brown") && !bottom.colour.equals("నలుపు")) { s += 15; v.ok.add(bottom.colour + " ప్యాంటుకి బ్రౌన్ షూస్ కూడా బాగుంటాయి"); }
            else if (sc.equals("brown")) { s -= 10; v.warn.add("నల్ల ప్యాంటుకి నల్ల షూస్ బాగుంటాయి"); }
        } else if (earthPant(bottom.colour)) {
            if (sc.equals("brown")) { s += 25; v.ok.add(bottom.colour + " ప్యాంటుకి బ్రౌన్ / టాన్ షూస్"); }
            else if (sc.equals("black")) { s -= 10; v.warn.add(bottom.colour + " ప్యాంటుకి నల్ల షూస్ కంటే బ్రౌన్ బాగుంటాయి"); }
        } else if (JEANS.equals(bottom.kind) || bottom.colour.equals("డెనిమ్")) {
            if (sc.equals("brown") || sc.equals("white")) { s += 20; v.ok.add("జీన్స్‌కి బ్రౌన్ షూస్ / తెల్ల స్నీకర్స్"); }
            else if (sc.equals("black")) s += 8;
        } else if (sc.equals("black") || sc.equals("brown")) s += 10;
        if (formalDay && !shoe.formal) { s -= 25; v.warn.add("ఈ సందర్భానికి ఫార్మల్ షూస్ బాగుంటాయి"); }
        if (("casual".equals(occasion) || "travel".equals(occasion)) && !shoe.formal) { s += 8; v.ok.add("సౌకర్యంగా"); }
        if ("ride".equals(occasion) && sc.equals("white")) { s -= 10; v.warn.add("బైక్ మీద తెల్ల షూస్ తొందరగా మురికి అవుతాయి"); }
        v.score = Math.max(0, Math.min(100, s));
        return v;
    }

    /** The belt goes with the shoes (black with black, brown with brown). */
    static Verdict belt(Item shoe, Item belt) {
        Verdict v = new Verdict();
        String sc = shoe == null ? "" : shoeColour(shoe), bc = shoeColour(belt);
        int s = 60;
        if (!sc.isEmpty() && sc.equals(bc)) { s += 30; v.ok.add("బెల్ట్, షూస్ ఒకే రంగు"); }
        else if (!sc.isEmpty() && (sc.equals("black") || sc.equals("brown")) && (bc.equals("black") || bc.equals("brown"))) { s -= 20; v.warn.add("బెల్ట్ రంగు షూస్ రంగుతో కలవాలి"); }
        v.score = Math.max(0, Math.min(100, s));
        return v;
    }

    /** The watch: a leather strap like the belt; metal / smart watches go with anything. */
    static Verdict watch(Item belt, Item watch, String occasion) {
        Verdict v = new Verdict();
        int s = 65;
        String wc = shoeColour(watch);
        boolean metal = watch.colour.equals("బూడిద") || watch.colour.equals("లేత బూడిద") || watch.note.contains("metal") || watch.note.contains("smart");
        if (metal) { s += 15; v.ok.add("మెటల్ / స్మార్ట్ వాచ్ దేనికైనా"); }
        else if (belt != null && wc.equals(shoeColour(belt))) { s += 20; v.ok.add("వాచ్ పట్టీ, బెల్ట్ ఒకే రంగు"); }
        if (("wedding".equals(occasion) || "function".equals(occasion)) && watch.note.contains("smart")) { s -= 5; v.warn.add("ఫంక్షన్‌కి సాదా వాచ్ ఇంకా బాగుంటుంది"); }
        v.score = Math.max(0, Math.min(100, s));
        return v;
    }

    // ================================================================ 📅 what to wear today

    static final String[][] OCCASIONS = {{"casual", "🙂 మామూలు / బయటికి"}, {"office", "🏢 డ్యూటీ / ఆఫీస్"}, {"function", "🎉 ఫంక్షన్"},
            {"wedding", "💍 పెళ్ళి"}, {"travel", "🧳 ప్రయాణం"}, {"ride", "🏍️ బైక్ రైడ్"}};

    /** The day's weather that matters: hot (≥ 32 °C), rainy (≥ 50 % chance), cool (≤ 20 °C). */
    static final class Weather {
        double maxC = Double.NaN;
        int rain = -1;
        boolean hot() { return !Double.isNaN(maxC) && maxC >= 32; }
        boolean cool() { return !Double.isNaN(maxC) && maxC <= 20; }
        boolean wet() { return rain >= 50; }
    }

    static final class Outfit {
        Item top, bottom, shoe, belt, watch;
        int score;
        final List<String> ok = new ArrayList<>(), warn = new ArrayList<>();
    }

    static final long DAY = 86_400_000L;

    /** The best outfits (different tops) for the occasion and the weather; not worn this week, not waiting to be washed. */
    static List<Outfit> today(List<Item> all, String occasion, Weather w, long now, List<String> palette, int howMany) {
        List<Item> tops = new ArrayList<>(), bottoms = new ArrayList<>(), shoes = new ArrayList<>(), belts = new ArrayList<>(), watches = new ArrayList<>();
        for (Item it : all) {
            if (it.wash) continue;
            if (top(it.kind)) { if (now - it.lastWorn() >= 7 * DAY || it.lastWorn() == 0) tops.add(it); }
            else if (bottom(it.kind)) bottoms.add(it);
            else if (SHOES.equals(it.kind)) shoes.add(it);
            else if (BELT.equals(it.kind)) belts.add(it);
            else if (WATCH.equals(it.kind)) watches.add(it);
        }
        boolean formalDay = "function".equals(occasion) || "wedding".equals(occasion) || "office".equals(occasion);
        List<Outfit> out = new ArrayList<>();
        for (Item t : tops) for (Item b : bottoms) {
            Verdict v = pair(t, b, palette);
            Outfit o = new Outfit();
            o.top = t; o.bottom = b;
            int s = v.score;
            o.ok.addAll(v.ok); o.warn.addAll(v.warn);
            if (formalDay) {
                if (TSHIRT.equals(t.kind)) { s -= 30; o.warn.add("ఈ సందర్భానికి టీ-షర్ట్ కంటే చొక్కా"); }
                if (JEANS.equals(b.kind)) { s -= 18; o.warn.add("ఈ సందర్భానికి జీన్స్ కంటే ఫార్మల్ ప్యాంటు"); }
                if ("office".equals(occasion) && !neutral(t.colour) && chroma(t.rgb) > 55) { s -= 8; o.warn.add("డ్యూటీకి మరీ గట్టి రంగు"); }
                if (("wedding".equals(occasion) || "function".equals(occasion)) && !neutral(t.colour)) { s += 6; o.ok.add("ఫంక్షన్‌కి రంగు చొక్కా బాగుంటుంది"); }
            }
            if ("casual".equals(occasion) && (TSHIRT.equals(t.kind) || JEANS.equals(b.kind))) s += 4;
            if ("travel".equals(occasion) || "ride".equals(occasion)) {
                if (lightness(b.rgb) > 70) { s -= 15; o.warn.add("ప్రయాణం / బైక్‌కి లేత ప్యాంటు తొందరగా మురికి"); }
                if (JEANS.equals(b.kind) || darkPant(b.colour)) { s += 6; o.ok.add("ముదురు ప్యాంటు / జీన్స్: సౌకర్యం, మురికి కనిపించదు"); }
            }
            if (w != null && w.hot() && lightness(t.rgb) > 70) { s += 8; o.ok.add("వేడి రోజు: లేత రంగు చొక్కా చల్లగా"); }
            if (w != null && w.hot() && lightness(t.rgb) < 30) { s -= 6; o.warn.add("వేడి రోజు: ముదురు చొక్కా వేడిగా"); }
            if (w != null && w.wet() && lightness(b.rgb) > 75) { s -= 15; o.warn.add("వాన అవకాశం: లేత ప్యాంటు మీద బురద కనిపిస్తుంది"); }
            if (b.lastWorn() > 0 && now - b.lastWorn() < 2 * DAY) { s -= 8; o.warn.add("ఈ ప్యాంటు నిన్న / ఇవాళే వేసుకున్నారు"); }
            o.score = Math.max(0, Math.min(100, s));
            out.add(o);
        }
        out.sort((x, y) -> y.score - x.score);
        List<Outfit> picked = new ArrayList<>();
        for (Outfit o : out) {
            boolean dup = false;
            for (Outfit q : picked) if (q.top == o.top) { dup = true; break; }
            if (dup) continue;
            finish(o, shoes, belts, watches, occasion, w);
            picked.add(o);
            if (picked.size() >= howMany) break;
        }
        return picked;
    }

    /** Shoes, belt and watch for an outfit (the best of what he has). */
    static void finish(Outfit o, List<Item> shoes, List<Item> belts, List<Item> watches, String occasion, Weather w) {
        int best = -1;
        for (Item s : shoes) {
            Verdict v = shoes(o.bottom, s, occasion);
            int sc = v.score - (w != null && w.wet() && shoeColour(s).equals("white") ? 15 : 0);
            if (sc > best) { best = sc; o.shoe = s; }
        }
        if (o.shoe != null) o.ok.addAll(shoes(o.bottom, o.shoe, occasion).ok);
        best = -1;
        for (Item b : belts) { int sc = belt(o.shoe, b).score; if (sc > best) { best = sc; o.belt = b; } }
        best = -1;
        for (Item x : watches) { int sc = watch(o.belt, x, occasion).score; if (sc > best) { best = sc; o.watch = x; } }
    }

    /** Every bottom for a top (or every top for a bottom), best first. */
    static List<Object[]> matches(Item it, List<Item> all, List<String> palette) {
        List<Object[]> out = new ArrayList<>();
        for (Item o : all) {
            if (top(it.kind) && bottom(o.kind)) out.add(new Object[]{o, pair(it, o, palette)});
            else if (bottom(it.kind) && top(o.kind)) out.add(new Object[]{o, pair(o, it, palette)});
        }
        out.sort(Comparator.comparingInt(x -> -((Verdict) x[1]).score));
        return out;
    }

    // ================================================================ 🛒 what to buy next (advice only)

    static final String[][] BASICS = {{SHIRT, "తెలుపు"}, {SHIRT, "లేత నీలం"}, {SHIRT, "గులాబీ"}, {PANT, "నేవీ"}, {PANT, "బూడిద"}, {PANT, "ఖాకీ"},
            {PANT, "నలుపు"}, {PANT, "బీజ్"}, {JEANS, "డెనిమ్"}, {SHOES, "నలుపు"}, {SHOES, "బ్రౌన్"}, {SHOES, "తెలుపు"}, {BELT, "నలుపు"}, {BELT, "బ్రౌన్"}};

    /** {label, reason, new good pairs}: the one thing that adds most, best first (at most 3). */
    static List<String[]> buyNext(List<Item> all) {
        List<Object[]> scored = new ArrayList<>();
        int tops = 0, bottoms = 0;
        for (Item it : all) { if (top(it.kind)) tops++; if (bottom(it.kind)) bottoms++; }
        for (String[] b : BASICS) {
            boolean owned = false;
            for (Item it : all) if (it.kind.equals(b[0]) && it.colour.equals(b[1])) { owned = true; break; }
            if (owned) continue;
            Item c = new Item("new", b[0], b[1], PLAIN, !JEANS.equals(b[0]) && !(SHOES.equals(b[0]) && b[1].equals("తెలుపు")));
            int gain = 0;
            String why;
            if (top(b[0]) || bottom(b[0])) {
                for (Item it : all) {
                    if (top(b[0]) && bottom(it.kind) && pair(c, it, null).score >= 75) gain++;
                    if (bottom(b[0]) && top(it.kind) && pair(it, c, null).score >= 75) gain++;
                }
                why = gain > 0 ? "మీ దగ్గర ఉన్నవాటితో కొత్తగా " + gain + " మంచి జతలు" : "అన్నిటికీ నప్పే ప్రాథమిక రంగు";
                if (gain == 0 && (top(b[0]) ? bottoms : tops) == 0) gain = 1; // (an empty side: the basics first)
            } else {
                int need = 0;
                for (Item it : all) if (bottom(it.kind)) {
                    if (SHOES.equals(b[0]) && shoes(it, c, "casual").score >= 80) need++;
                }
                if (BELT.equals(b[0])) {
                    for (Item it : all) if (SHOES.equals(it.kind) && shoeColour(it).equals(shoeColour(c))) need++;
                }
                gain = need;
                why = SHOES.equals(b[0]) ? need + " ప్యాంట్లకి ఇవి సరిగ్గా నప్పుతాయి" : "మీ " + b[1] + " షూస్‌కి సరిపోయే బెల్ట్ లేదు";
                if (BELT.equals(b[0]) && need == 0) continue;
            }
            if (gain <= 0) continue;
            scored.add(new Object[]{gain, new String[]{b[1] + " " + kindName(b[0]).replaceAll("^\\S+ ", ""), why, String.valueOf(gain)}});
        }
        scored.sort((x, y) -> (Integer) y[0] - (Integer) x[0]);
        List<String[]> out = new ArrayList<>();
        for (int i = 0; i < Math.min(3, scored.size()); i++) out.add((String[]) scored.get(i)[1]);
        return out;
    }

    // ================================================================ 🎨 colours that suit him

    static final class Palette {
        String tone = "neutral";   // warm | cool | neutral (the face's undertone)
        String contrast = "medium"; // high | medium | low (face vs hair)
        final List<String> best = new ArrayList<>(), less = new ArrayList<>();
        String advice = "";
    }

    /** From the face's cheek colour and the hair colour (a daylight selfie without filters). */
    static Palette palette(int skin, int hair) {
        Palette p = new Palette();
        double[] s = lab(skin);
        double h = Math.toDegrees(Math.atan2(s[2], s[1]));
        p.tone = h > 62 ? "warm" : h < 50 ? "cool" : "neutral";
        double c = Math.abs(s[0] - lab(hair)[0]);
        p.contrast = c >= 35 ? "high" : c >= 20 ? "medium" : "low";
        String[] warm = {"క్రీమ్", "ఆలివ్", "మెరూన్", "ఆవాల పసుపు", "టీల్", "ఖాకీ", "బ్రౌన్", "తెలుపు"};
        String[] cool = {"నేవీ", "నీలం", "లేత నీలం", "గులాబీ", "లావెండర్", "బూడిద", "ఊదా", "తెలుపు"};
        String[] mid = {"నేవీ", "లేత నీలం", "మెరూన్", "ఆలివ్", "తెలుపు", "టీల్", "బూడిద", "క్రీమ్"};
        p.best.addAll(Arrays.asList(p.tone.equals("warm") ? warm : p.tone.equals("cool") ? cool : mid));
        p.less.addAll(less(p.tone));
        p.advice = contrastAdvice(p.contrast);
        return p;
    }

    /** Colours that suit this undertone a little less (said about the colours, never about his skin). */
    static List<String> less(String tone) {
        return "warm".equals(tone) ? Arrays.asList("లావెండర్", "లేత బూడిద") : "cool".equals(tone) ? Arrays.asList("ఆరెంజ్", "ఆవాల పసుపు") : new ArrayList<>();
    }

    static String contrastAdvice(String contrast) {
        return "high".equals(contrast) ? "ముదురు + లేత కలయికలు (తెలుపు చొక్కా + నేవీ / నలుపు ప్యాంటు) బాగా నప్పుతాయి."
                : "low".equals(contrast) ? "దగ్గర దగ్గర, మెత్తని రంగుల కలయికలు (క్రీమ్ + బ్రౌన్, లేత నీలం + బూడిద) బాగుంటాయి."
                : "మధ్యస్థ తేడా ఉన్న కలయికలు (లేత నీలం + నేవీ, మెరూన్ + బీజ్) బాగుంటాయి.";
    }

    static String contrastName(String contrast) { return "high".equals(contrast) ? "ఎక్కువ" : "low".equals(contrast) ? "తక్కువ" : "మధ్యస్థం"; }

    static String toneName(String t) { return t.equals("warm") ? "వెచ్చని" : t.equals("cool") ? "చల్లని" : "మధ్యస్థ"; }

    // ================================================================ ✂️ hair / beard looks (for the picture AI)

    static final String[][] HAIR = {{"short", "✂️ చిన్న హెయిర్‌కట్", "a neat short haircut"}, {"side", "💈 సైడ్ పార్టింగ్", "a classic side-parted haircut"},
            {"fade", "🔝 ఫేడ్ కట్", "a modern fade haircut, short on the sides"}, {"trim", "🧔 ట్రిమ్ గడ్డం", "a short, neatly trimmed beard"},
            {"full", "🧔‍♂️ ఫుల్ గడ్డం", "a fuller, well-groomed beard"}, {"clean", "😶 గడ్డం లేకుండా", "a clean-shaven face"},
            {"moustache", "👨 మీసం మాత్రమే", "only a neat moustache, no beard"}};

    static String[] hair(String id) {
        for (String[] x : HAIR) if (x[0].equals(id)) return x;
        return HAIR[0];
    }

    static String hairPrompt(String id) {
        return "Show the same person with " + hair(id)[2] + ". Change only the hair / beard as asked: keep the face, identity, skin colour, "
                + "age, expression, clothes, pose and background exactly the same. A real, natural photograph. No text, logos or watermarks.";
    }

    static String tryOnPrompt(int garments) {
        return "The first photo is the owner himself. The " + (garments == 1 ? "second photo shows one of his own clothes" : "other photos show his own clothes")
                + ". Show the same person in the first photo wearing these clothes, as they would really fit him. Keep his face, identity, "
                + "skin colour, body shape, pose, hands and the background exactly the same; change only the clothes. A real, natural photograph. "
                + "No text, logos or watermarks.";
    }

    static String mirrorPrompt() {
        return "This is Anil's mirror selfie of what he is wearing today. Give the outfit a mark out of 10 for an ordinary viewer (colours "
                + "together, fit, neatness, shoes / belt if seen). Then '✅' two good things, '⚠️' what holds it back, and '👉' one change with what "
                + "to wear instead. Talk only about the clothes and how they go together, never about his body, face or skin. Start with '⭐ N/10'.";
    }

    static String safeLower(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT); }
}
