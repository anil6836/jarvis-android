package com.anil.jarvis;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 🎁 Studio extras (camera + studio build 7, 4 Dec 2026): the plain rules behind 📦 many photos at once, 📒 the album
 * and 📅 calendar pages, 🏷️ WhatsApp sticker packs and 🖼️ wallpaper crops. No Android here (desk-tested).
 */
final class ExtrasSense {
    private ExtrasSense() {}

    // ================================================================ 📦 many photos at once

    static final int BATCH_MAX = 50;

    /** {id, label, longest side px (0 = as it is), KB limit (0 = none)}. */
    static final String[][] SIZES = {
            {"full", "📐 పెద్దది (12 MP వరకు)", "0", "0"},
            {"whatsapp", "💬 WhatsApp (1600 px)", "1600", "0"},
            {"small", "📱 చిన్నది (1080 px)", "1080", "0"},
            {"kb500", "📄 ≤ 500 KB", "2048", "500"},
            {"kb200", "📄 ఫారమ్ ≤ 200 KB", "1600", "200"},
            {"kb100", "📄 ఫారమ్ ≤ 100 KB", "1280", "100"},
            {"kb50", "📄 ఫారమ్ ≤ 50 KB", "900", "50"}};

    static String[] size(String id) {
        for (String[] s : SIZES) if (s[0].equals(id)) return s;
        return SIZES[1];
    }

    static int longSide(String id) { return Integer.parseInt(size(id)[2]); }

    static int kb(String id) { return Integer.parseInt(size(id)[3]); }

    /** w×h made no bigger than longSide on its longest side (never made bigger; 0 = as it is). */
    static int[] fitLong(int w, int h, int longSide) {
        if (w <= 0 || h <= 0) return new int[]{Math.max(1, w), Math.max(1, h)};
        int m = Math.max(w, h);
        if (longSide <= 0 || m <= longSide) return new int[]{w, h};
        double k = longSide / (double) m;
        return new int[]{Math.max(1, (int) Math.round(w * k)), Math.max(1, (int) Math.round(h * k))};
    }

    /** One step smaller (when even the lowest JPEG quality is over the KB limit): 85 %, never under minSide. */
    static int[] smaller(int w, int h, int minSide) {
        int m = Math.max(w, h);
        if (m <= minSide) return null;
        int next = Math.max(minSide, (int) Math.floor(m * 0.85));
        return fitLong(w, h, next);
    }

    /** jarvis_20261204_193512_07.jpg (numbered so they stay in his order). */
    static String batchName(String stamp, int i, int n) {
        int digits = String.valueOf(Math.max(1, n)).length();
        return "jarvis_" + stamp + "_" + String.format(Locale.ROOT, "%0" + digits + "d", i + 1) + ".jpg";
    }

    static String mb(long bytes) {
        if (bytes < 1024 * 1024) return Math.max(1, Math.round(bytes / 1024.0)) + " KB";
        return String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0);
    }

    // ================================================================ 📅 calendar

    static final String[] MONTHS = {"జనవరి", "ఫిబ్రవరి", "మార్చి", "ఏప్రిల్", "మే", "జూన్", "జూలై", "ఆగస్టు", "సెప్టెంబర్", "అక్టోబర్", "నవంబర్", "డిసెంబర్"};
    static final String[] DAYS = {"ఆది", "సోమ", "మంగళ", "బుధ", "గురు", "శుక్ర", "శని"};

    static boolean leap(int y) { return (y % 4 == 0 && y % 100 != 0) || y % 400 == 0; }

    /** m = 0..11. */
    static int daysIn(int y, int m) {
        int[] d = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
        return m == 1 && leap(y) ? 29 : d[m];
    }

    /** 0 = Sunday … 6 = Saturday (m = 0..11, d = 1..31). */
    static int weekday(int y, int m, int d) {
        int[] t = {0, 3, 2, 5, 0, 3, 5, 1, 4, 6, 2, 4};
        int yy = m < 2 ? y - 1 : y;
        return (yy + yy / 4 - yy / 100 + yy / 400 + t[m] + d) % 7;
    }

    /** The month as weeks (Sunday first): day numbers, 0 = empty box. 4–6 rows. */
    static int[][] grid(int y, int m) {
        int first = weekday(y, m, 1), n = daysIn(y, m);
        int rows = (first + n + 6) / 7;
        int[][] g = new int[rows][7];
        for (int d = 1; d <= n; d++) {
            int k = first + d - 1;
            g[k / 7][k % 7] = d;
        }
        return g;
    }

    /** The calendar's year: next year from October on (a calendar is made before the year starts). */
    static int calendarYear(int nowYear, int nowMonth0) { return nowMonth0 >= 9 ? nowYear + 1 : nowYear; }

    /** Which photo goes on which month (12 months; a 13th photo is the cover; fewer photos are used again in turn). */
    static int[] monthPhotos(int photos) {
        int[] out = new int[13]; // [0] = cover, [1..12] = months
        if (photos <= 0) return out;
        boolean cover = photos >= 13;
        out[0] = 0;
        for (int m = 0; m < 12; m++) out[m + 1] = cover ? (m + 1) : m % photos;
        return out;
    }

    // ================================================================ 📒 album pages

    /**
     * Pages of {left, top, right, bottom, photo index} boxes (0..1 of the page's photo area).
     * mode: "auto" (two wide photos one above the other, two tall ones side by side, else one), "1", "2", "4".
     */
    static List<List<float[]>> album(boolean[] wide, String mode) {
        List<List<float[]>> pages = new ArrayList<>();
        int n = wide.length;
        float g = 0.025f;
        if ("1".equals(mode)) {
            for (int i = 0; i < n; i++) { List<float[]> p = new ArrayList<>(); p.add(new float[]{0, 0, 1, 1, i}); pages.add(p); }
            return pages;
        }
        if ("4".equals(mode)) {
            for (int i = 0; i < n; i += 4) {
                List<float[]> p = new ArrayList<>();
                for (int k = 0; k < 4 && i + k < n; k++) {
                    int c = k % 2, r = k / 2;
                    p.add(new float[]{c == 0 ? 0 : 0.5f + g / 2, r == 0 ? 0 : 0.5f + g / 2, c == 0 ? 0.5f - g / 2 : 1, r == 0 ? 0.5f - g / 2 : 1, i + k});
                }
                pages.add(p);
            }
            return pages;
        }
        if ("2".equals(mode)) {
            for (int i = 0; i < n; i += 2) {
                List<float[]> p = new ArrayList<>();
                p.add(new float[]{0, 0, 1, i + 1 < n ? 0.5f - g / 2 : 1, i});
                if (i + 1 < n) p.add(new float[]{0, 0.5f + g / 2, 1, 1, i + 1});
                pages.add(p);
            }
            return pages;
        }
        // auto
        int i = 0;
        while (i < n) {
            List<float[]> p = new ArrayList<>();
            if (i + 1 < n && wide[i] && wide[i + 1]) {
                p.add(new float[]{0, 0, 1, 0.5f - g / 2, i});
                p.add(new float[]{0, 0.5f + g / 2, 1, 1, i + 1});
                i += 2;
            } else if (i + 1 < n && !wide[i] && !wide[i + 1]) {
                p.add(new float[]{0, 0.12f, 0.5f - g / 2, 0.88f, i});
                p.add(new float[]{0.5f + g / 2, 0.12f, 1, 0.88f, i + 1});
                i += 2;
            } else {
                p.add(new float[]{0, 0, 1, 1, i});
                i++;
            }
            pages.add(p);
        }
        return pages;
    }

    // ================================================================ dates (from the photo's EXIF)

    /** "2026:12:04 10:22:11" → {2026, 11, 4} (month 0..11), or null. */
    static int[] exifDate(String s) {
        if (s == null || s.length() < 10) return null;
        try {
            int y = Integer.parseInt(s.substring(0, 4)), m = Integer.parseInt(s.substring(5, 7)), d = Integer.parseInt(s.substring(8, 10));
            if (y < 1900 || m < 1 || m > 12 || d < 1 || d > 31) return null;
            return new int[]{y, m - 1, d};
        } catch (Exception e) { return null; }
    }

    /** "4 డిసెంబర్ 2026" (empty when unknown). */
    static String teluguDate(String exif) {
        int[] d = exifDate(exif);
        return d == null ? "" : d[2] + " " + MONTHS[d[1]] + " " + d[0];
    }

    /** "డిసెంబర్ 2026", "అక్టోబర్ – డిసెంబర్ 2026", "డిసెంబర్ 2025 – జనవరి 2026" (from the first and last dates; empty when unknown). */
    static String range(List<String> exifs) {
        int[] a = null, b = null;
        for (String s : exifs) {
            int[] d = exifDate(s);
            if (d == null) continue;
            if (a == null || cmp(d, a) < 0) a = d;
            if (b == null || cmp(d, b) > 0) b = d;
        }
        if (a == null) return "";
        if (a[0] == b[0] && a[1] == b[1]) return MONTHS[a[1]] + " " + a[0];
        if (a[0] == b[0]) return MONTHS[a[1]] + " – " + MONTHS[b[1]] + " " + a[0];
        return MONTHS[a[1]] + " " + a[0] + " – " + MONTHS[b[1]] + " " + b[0];
    }

    private static int cmp(int[] x, int[] y) { return x[0] != y[0] ? x[0] - y[0] : x[1] != y[1] ? x[1] - y[1] : x[2] - y[2]; }

    /** Photo order by date taken (unknown dates keep their place after the known ones, in his order). */
    static int[] byDate(List<String> exifs) {
        int n = exifs.size();
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) idx[i] = i;
        java.util.Arrays.sort(idx, (p, q) -> {
            int[] a = exifDate(exifs.get(p)), b = exifDate(exifs.get(q));
            if (a == null && b == null) return p - q;
            if (a == null) return 1;
            if (b == null) return -1;
            String sa = exifs.get(p), sb = exifs.get(q);
            int c = sa.compareTo(sb);
            return c != 0 ? c : p - q;
        });
        int[] out = new int[n];
        for (int i = 0; i < n; i++) out[i] = idx[i];
        return out;
    }

    // ================================================================ 🏷️ WhatsApp stickers (WhatsApp's rules)

    static final int STICKER_SIDE = 512, STICKER_MAX_BYTES = 100 * 1024, TRAY_SIDE = 96, TRAY_MAX_BYTES = 50 * 1024;
    static final int PACK_MIN = 3, PACK_MAX = 30;

    /** {words drawn on the sticker, its label, the emoji WhatsApp asks for}. */
    static final String[][] WORDS = {{"", "✖️ మాటలు లేవు", "🙂"}, {"సూపర్!", "👍 సూపర్!", "👍"}, {"థాంక్స్", "🙏 థాంక్స్", "🙏"},
            {"శుభోదయం", "☀️ శుభోదయం", "☀️"}, {"శుభరాత్రి", "🌙 శుభరాత్రి", "🌙"}, {"హహ్హహ్హ", "😂 హహ్హహ్హ", "😂"}, {"సరే", "👌 సరే", "👌"},
            {"వస్తున్నా!", "🏃 వస్తున్నా!", "🏃"}, {"హ్యాపీ బర్త్‌డే", "🎂 హ్యాపీ బర్త్‌డే", "🎂"}, {"అభినందనలు", "🎉 అభినందనలు", "🎉"},
            {"ఏంటి?", "🤔 ఏంటి?", "🤔"}, {"లవ్ యూ", "❤️ లవ్ యూ", "❤️"}, {"జై!", "🙌 జై!", "🙌"}};

    static String emojiFor(String words) {
        if (words == null || words.trim().isEmpty()) return "🙂";
        for (String[] w : WORDS) if (!w[0].isEmpty() && w[0].equals(words.trim())) return w[2];
        return "😀";
    }

    /** A pack's id: a–z, 0–9, "_", "-", "." and space only, at most 128 (WhatsApp's rule). */
    static boolean validId(String id) { return id != null && !id.isEmpty() && id.length() <= 128 && id.matches("[A-Za-z0-9_.\\- ]+"); }

    static String packId(long n) { return "jarvis_pack_" + n; }

    /** The name WhatsApp shows (at most 128 letters; never empty). */
    static String packName(String s, int n) {
        String t = s == null ? "" : s.trim().replaceAll("\\s+", " ");
        if (t.isEmpty()) t = "Jarvis స్టిక్కర్లు " + n;
        return t.length() > 128 ? t.substring(0, 128) : t;
    }

    /** Is this pack ready for WhatsApp (3–30 stickers)? null = yes, else the Telugu reason. */
    static String packProblem(int stickers) {
        if (stickers < PACK_MIN) return "కనీసం " + PACK_MIN + " స్టిక్కర్లు కావాలి (ఇప్పుడు " + stickers + ")";
        if (stickers > PACK_MAX) return "ఒక ప్యాక్‌లో " + PACK_MAX + " వరకే (ఇప్పుడు " + stickers + ")";
        return null;
    }

    /** A sticker file name inside its pack: s01.webp … (only these and tray.png are ever served). */
    static String stickerFile(int i) { return String.format(Locale.ROOT, "s%02d.webp", i + 1); }

    static boolean safeFile(String name) { return name != null && name.matches("(s\\d{2}\\.webp|tray\\.png)"); }

    /** The box for the cut-out on a 512 sticker: {l, t, r, b} (room at the bottom for words). */
    static float[] stickerBox(boolean words) {
        float m = 22;
        return new float[]{m, m, STICKER_SIDE - m, STICKER_SIDE - m - (words ? 118 : 0)};
    }

    // ================================================================ 🖼️ wallpaper crops

    /** The part of a sw×sh photo that fills a dw×dh screen: {l, t, r, b} in photo pixels; pan −1..1 moves it. */
    static float[] cover(int sw, int sh, int dw, int dh, float panX, float panY) {
        double ks = sw / (double) sh, kd = dw / (double) dh;
        double cw = sw, ch = sh;
        if (ks > kd) cw = sh * kd; else ch = sw / kd;
        double ex = (sw - cw) / 2, ey = (sh - ch) / 2;
        double cx = sw / 2.0 + clamp(panX) * ex, cy = sh / 2.0 + clamp(panY) * ey;
        return new float[]{(float) (cx - cw / 2), (float) (cy - ch / 2), (float) (cx + cw / 2), (float) (cy + ch / 2)};
    }

    /** The whole photo inside a dw×dh screen: {l, t, r, b} in screen pixels (centred). */
    static float[] fit(int sw, int sh, int dw, int dh) {
        double k = Math.min(dw / (double) sw, dh / (double) sh);
        double w = sw * k, h = sh * k;
        return new float[]{(float) ((dw - w) / 2), (float) ((dh - h) / 2), (float) ((dw + w) / 2), (float) ((dh + h) / 2)};
    }

    static float clamp(float v) { return Math.max(-1, Math.min(1, v)); }

    /** Galaxy Watch 4 (44 mm) screen: 450 × 450 (the 40 mm one is 396, so 450 suits both). */
    static final int WATCH_SIDE = 450;
}
