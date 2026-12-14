package com.anil.jarvis;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 🎬 ఆటో వీడియో (14 Dec 2026, features 1–27): the plain rules behind "one sentence → a finished video" — reading his
 * sentence (day, place / person, length, template, reel, narration, pack, recap), choosing the shots (no blurry, no
 * twins, the best spread over the day), the song's beats and cuts on them, a long clip's best moment, fitting a length,
 * the speed ramp, our own templates, a simple music maker, bursts → stop-motion, one colour look, Telugu words on the
 * beat, edits said in plain words, trip cards and narration lines, route drawing. No Android here (desk-tested).
 */
final class AutoSense {
    private AutoSense() {}

    // ================================================================ 1 · his sentence

    static final String[] MONTHS = {"జనవరి", "ఫిబ్రవరి", "మార్చి", "ఏప్రిల్", "మే", "జూన్", "జూలై", "ఆగస్టు", "సెప్టెంబర్", "అక్టోబర్", "నవంబర్", "డిసెంబర్"};
    private static final String[] MONTHS_EN = {"january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december"};
    private static final String[] WEEKDAYS = {"ఆదివారం", "సోమవారం", "మంగళవారం", "బుధవారం", "గురువారం", "శుక్రవారం", "శనివారం"};

    static final int RECAP_NONE = 0, RECAP_MONTH = 1, RECAP_YEAR = 2, RECAP_WEEK = 3;

    static final class Ask {
        long from, to;               // the days asked (ms; to = exclusive)
        boolean hasDate;
        String dayText = "";         // "నిన్న", "14 డిసెంబర్", "ఈ నెల"
        String rest = "";            // the words left: a place or a person he introduced
        long targetMs = 60_000;
        String lengthText = "1 నిమిషం";
        boolean lengthSaid;
        String template = "";        // vlog | bike | festive | memory | "" (Jarvis picks)
        boolean reel, narrate, pack, privacy, trip;
        int recap = RECAP_NONE;
    }

    private static long dayStart(Calendar c) {
        Calendar d = (Calendar) c.clone();
        d.set(Calendar.HOUR_OF_DAY, 0);
        d.set(Calendar.MINUTE, 0);
        d.set(Calendar.SECOND, 0);
        d.set(Calendar.MILLISECOND, 0);
        return d.getTimeInMillis();
    }

    private static final String[] FILLER = {"వీడియోలు", "వీడియో", "చేయండి", "చెయ్యి", "చేయి", "చెయ్", "చేసి", "చేస్తావా", "తయారు", "చూపించు", "కావాలి", "ఇవ్వు",
            "ఫోటోలతో", "ఫోటోలు", "ఫోటోల", "ఫోటో", "క్లిప్‌లతో", "క్లిప్స్", "హైలైట్స్", "హైలైట్", "జ్ఞాపకాలు", "ట్రిప్పు", "ట్రిప్", "టూర్", "ప్రయాణం", "జర్నీ",
            "మన", "నా", "మా", "ఒక", "ఒక్క", "అన్ని", "అన్నీ", "jarvis", "జార్విస్", "please", "ప్లీజ్", "దయచేసి", "తో", "యొక్క", "అయిన", "వెళ్ళిన", "వెళ్లిన",
            "వెళ్ళాం", "వెళ్ళినప్పటి", "నాటి", "రోజు", "రోజుది", "లోని", "make", "video", "of", "the", "trip", "a", "from", "with", "photos",
            "కలిపి", "అన్నింటితో", "బెస్ట్", "మంచి", "మంచివి", "కొత్త", "ఆటో", "ఆటోమేటిక్‌గా", "తనంతట", "తానే"};

    /** His words → what video he wants. now = the phone's clock (the default zone). */
    static Ask parse(String said, long now) {
        Ask a = new Ask();
        String w = (said == null ? "" : said).toLowerCase(Locale.ROOT).replace('‌', ' ').replaceAll("[,.!?'\"“”‘’]+", " ").replaceAll("\\s+", " ").trim();
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        long today = dayStart(c);
        String rest = " " + w + " ";

        // --- recaps (only when he asks)
        Matcher m;
        if (has(rest, "ఈ సంవత్సరం", "ఈ ఏడాది", "this year")) { Calendar y = (Calendar) c.clone(); y.set(Calendar.DAY_OF_YEAR, 1); a.from = dayStart(y); a.to = now; a.recap = RECAP_YEAR; a.dayText = c.get(Calendar.YEAR) + " సంవత్సరం"; }
        else if (has(rest, "పోయిన సంవత్సరం", "గత సంవత్సరం", "పోయిన ఏడాది", "గత ఏడాది", "last year")) {
            Calendar y = (Calendar) c.clone(); y.add(Calendar.YEAR, -1); y.set(Calendar.DAY_OF_YEAR, 1); a.from = dayStart(y); y.add(Calendar.YEAR, 1); a.to = dayStart(y); a.recap = RECAP_YEAR; a.dayText = (c.get(Calendar.YEAR) - 1) + " సంవత్సరం";
        } else if (has(rest, "ఈ నెల", "this month")) { Calendar y = (Calendar) c.clone(); y.set(Calendar.DAY_OF_MONTH, 1); a.from = dayStart(y); a.to = now; a.recap = RECAP_MONTH; a.dayText = MONTHS[c.get(Calendar.MONTH)] + " నెల"; }
        else if (has(rest, "పోయిన నెల", "గత నెల", "last month")) {
            Calendar y = (Calendar) c.clone(); y.set(Calendar.DAY_OF_MONTH, 1); y.add(Calendar.MONTH, -1); a.from = dayStart(y); a.dayText = MONTHS[y.get(Calendar.MONTH)] + " నెల"; y.add(Calendar.MONTH, 1); a.to = dayStart(y); a.recap = RECAP_MONTH;
        } else if (has(rest, "ఈ వారం", "this week")) { a.from = today - 6 * 86_400_000L; a.to = now; a.recap = RECAP_WEEK; a.dayText = "ఈ వారం"; }
        if (a.recap != RECAP_NONE) a.hasDate = true;
        // "నవంబర్ నెల"
        if (!a.hasDate) for (int i = 0; i < 12; i++) {
            if (rest.contains(MONTHS[i] + " నెల") || rest.contains(MONTHS_EN[i] + " month")) {
                Calendar y = (Calendar) c.clone(); y.set(Calendar.DAY_OF_MONTH, 1); y.set(Calendar.MONTH, i);
                if (dayStart(y) > now) y.add(Calendar.YEAR, -1);
                a.from = dayStart(y); y.add(Calendar.MONTH, 1); a.to = Math.min(now, dayStart(y)); a.recap = RECAP_MONTH; a.hasDate = true; a.dayText = MONTHS[i] + " నెల";
                rest = rest.replace(MONTHS[i] + " నెల", " ").replace(MONTHS_EN[i] + " month", " ");
                break;
            }
        }
        // --- one day
        if (!a.hasDate) {
            int back = -1;
            if (has(rest, "ఇవాళ", "ఈరోజు", "ఈ రోజు", "ఇవాళ్టి", "today")) { back = 0; a.dayText = "ఇవాళ"; }
            else if (has(rest, "నిన్నటి", "నిన్న", "yesterday")) { back = 1; a.dayText = "నిన్న"; }
            else if (has(rest, "మొన్నటి", "మొన్న")) { back = 2; a.dayText = "మొన్న"; }
            else if ((m = Pattern.compile("(\\d{1,2})\\s*(రోజుల|days)").matcher(rest)).find()) { back = Math.min(60, Integer.parseInt(m.group(1))); a.dayText = back + " రోజుల క్రితం"; rest = rest.replace(m.group(0), " "); }
            else for (int d = 0; d < 7; d++) if (rest.contains(WEEKDAYS[d])) {
                int todayDow = c.get(Calendar.DAY_OF_WEEK) - 1;
                back = Math.floorMod(todayDow - d, 7);
                a.dayText = WEEKDAYS[d];
                rest = rest.replace(WEEKDAYS[d], " ");
                break;
            }
            if (back < 0) for (int i = 0; i < 12 && back < 0; i++) {
                Matcher dm = Pattern.compile("(\\d{1,2})\\s*(వ తేదీ\\s*)?(" + MONTHS[i] + "|" + MONTHS_EN[i] + ")|(" + MONTHS[i] + "|" + MONTHS_EN[i] + ")\\s*(\\d{1,2})").matcher(rest);
                if (dm.find()) {
                    int day = Integer.parseInt(dm.group(1) != null ? dm.group(1) : dm.group(5));
                    Calendar y = (Calendar) c.clone();
                    y.set(Calendar.MONTH, i);
                    y.set(Calendar.DAY_OF_MONTH, Math.max(1, Math.min(y.getActualMaximum(Calendar.DAY_OF_MONTH), day)));
                    if (dayStart(y) > now) y.add(Calendar.YEAR, -1);
                    a.from = dayStart(y);
                    a.to = a.from + 86_400_000L;
                    a.hasDate = true;
                    a.dayText = day + " " + MONTHS[i];
                    rest = rest.replace(dm.group(0), " ");
                    back = -2;
                }
            }
            if (back >= 0) { a.from = today - back * 86_400_000L; a.to = a.from + 86_400_000L; a.hasDate = true; }
        }
        // --- length
        if (has(rest, "స్టేటస్", "status")) { a.targetMs = 30_000; a.lengthText = "స్టేటస్ (30 సె.)"; a.lengthSaid = true; a.reel = true; }
        if ((m = Pattern.compile("(\\d{1,3})\\s*(సెకన్ల|సెకన్లు|సెకండ్ల|సె|sec|seconds)").matcher(rest)).find()) {
            int s = Math.max(10, Math.min(300, Integer.parseInt(m.group(1)))); a.targetMs = s * 1000L; a.lengthText = s + " సెకన్లు"; a.lengthSaid = true; rest = rest.replace(m.group(0), " ");
        } else if ((m = Pattern.compile("(\\d)\\s*(నిమిషాల|నిమిషాలు|నిమిషం|నిమిషపు|min|minutes?)").matcher(rest)).find()) {
            int s = Math.max(1, Math.min(5, Integer.parseInt(m.group(1)))); a.targetMs = s * 60_000L; a.lengthText = s + " నిమిషాలు"; a.lengthSaid = true; rest = rest.replace(m.group(0), " ");
        } else if (has(rest, "చిన్న వీడియో", "చిన్నగా", "short")) { a.targetMs = 30_000; a.lengthText = "30 సెకన్లు"; a.lengthSaid = true; }
        else if (has(rest, "పెద్ద వీడియో", "పెద్దగా", "long")) { a.targetMs = 180_000; a.lengthText = "3 నిమిషాలు"; a.lengthSaid = true; }
        if (!a.lengthSaid) {
            if (a.recap == RECAP_YEAR) { a.targetMs = 180_000; a.lengthText = "3 నిమిషాలు"; }
            else if (a.recap == RECAP_MONTH) { a.targetMs = 90_000; a.lengthText = "1.5 నిమిషాలు"; }
        }
        // --- template, flags
        if (has(rest, "బైక్", "రైడ్", "bike", "ride")) a.template = "bike";
        else if (has(rest, "పండుగ", "ఫంక్షన్", "పెళ్లి", "పెళ్ళి", "పుట్టినరోజు", "festival", "function", "wedding", "birthday")) a.template = "festive";
        else if (has(rest, "నెమ్మది", "జ్ఞాపకం", "memories", "slow")) a.template = "memory";
        else if (has(rest, "వ్లాగ్", "vlog", "ట్రావెల్", "travel")) a.template = "vlog";
        a.trip = has(rest, "ట్రిప్", "టూర్", "ప్రయాణం", "trip", "tour", "రైడ్", "ride");
        if (a.template.isEmpty() && a.trip) a.template = "vlog";
        if (has(rest, "రీల్", "నిలువు", "reel", "shorts")) a.reel = true;
        if (has(rest, "వ్యాఖ్యానం", "చెబుతూ", "narration", "కథ చెప్పు", "మాట్లాడుతూ")) a.narrate = true;
        if (has(rest, "పూర్తి ప్యాక్", "ప్యాక్", "pack", "ఆల్బమ్ కూడా")) a.pack = true;
        if (has(rest, "బ్లర్", "ముఖాలు దాచు", "ప్రైవసీ", "privacy")) a.privacy = true;

        // --- the place / person: what is left after the known words
        String r = rest;
        String[] known = {"ఈ సంవత్సరం", "ఈ ఏడాది", "పోయిన సంవత్సరం", "గత సంవత్సరం", "పోయిన ఏడాది", "గత ఏడాది", "ఈ నెల", "పోయిన నెల", "గత నెల", "ఈ వారం",
                "ఇవాళ్టి", "ఇవాళ", "ఈరోజు", "ఈ రోజు", "నిన్నటి", "నిన్న", "మొన్నటి", "మొన్న", "స్టేటస్", "చిన్న వీడియో", "పెద్ద వీడియో", "చిన్నగా", "పెద్దగా",
                "పూర్తి ప్యాక్", "ప్యాక్", "ఆల్బమ్ కూడా", "ముఖాలు దాచు", "బ్లర్", "ప్రైవసీ", "వ్యాఖ్యానం", "చెబుతూ", "కథ చెప్పు", "మాట్లాడుతూ", "రీల్", "నిలువు",
                "బైక్", "రైడ్", "పండుగ", "ఫంక్షన్", "నెమ్మది", "జ్ఞాపకం", "వ్లాగ్", "ట్రావెల్", "today", "yesterday", "this year", "this month", "last month",
                "last year", "this week", "status", "short", "long", "reel", "shorts", "narration", "pack", "privacy", "bike", "ride", "vlog", "travel", "festival"};
        for (String k : known) r = r.replace(k, " ");
        List<String> left = new ArrayList<>();
        for (String t : r.trim().split("\\s+")) {
            if (t.isEmpty()) continue;
            String x = t;
            boolean drop = false;
            for (String f : FILLER) if (x.equals(f)) { drop = true; break; }
            if (drop || x.matches("\\d+")) continue;
            x = x.replaceFirst("(లోని|లో|కి|కు|నుంచి|నుండి|టి|ది|తో|కెళ్ళిన|కి వెళ్ళిన)$", "");
            if (x.length() >= 2) left.add(x);
        }
        a.rest = String.join(" ", left).trim();
        return a;
    }

    private static boolean has(String s, String... words) {
        for (String w : words) if (s.contains(w)) return true;
        return false;
    }

    // ================================================================ choosing the shots (1, 3, 4, 21, 26)

    static final class Media {
        int idx;
        boolean clip;
        long at, durMs;
        int score = -1;            // photos 0..100; clips: their best moment's 0..100
        float sharp = 10;
        int[] tiny;                // 16 × 16 brightness (photos)
        double lat = Double.NaN, lon = Double.NaN;
        long bestIn, bestOut;      // clips: the best window (ms in the clip)
        float[] curve;             // clips: moment score per sample (for the speed ramp)
        float curveRate;           // samples a second
        boolean faces;
    }

    static final float BLURRY = 3.5f;

    /** Two photos of the same moment: their 16 × 16 brightness nearly the same. */
    static boolean alike(int[] a, int[] b) {
        if (a == null || b == null || a.length != b.length) return false;
        long d = 0;
        for (int i = 0; i < a.length; i++) d += Math.abs(a[i] - b[i]);
        return d / (float) a.length < 14;
    }

    /** Roughly how long an item lasts in the video. */
    static long guessMs(Media m, float photoSec) {
        if (!m.clip) return Math.round(photoSec * 1000);
        long w = m.bestOut > m.bestIn ? m.bestOut - m.bestIn : Math.min(5000, m.durMs);
        return Math.max(1500, Math.min(6000, w));
    }

    /**
     * The shots for a video of about targetMs: no blurry photos (unless too few are left), no two of the same moment,
     * the best first but spread over the time (perDayCap > 0: at most that many from one day — recaps), at most
     * maxItems; returned as indexes into all, in the order taken.
     */
    static List<Integer> choose(List<Media> all, long targetMs, float photoSec, int maxItems, int perDayCap) {
        List<Media> ok = new ArrayList<>();
        int sharpCount = 0;
        for (Media m : all) if (m.score >= 0 && (m.clip || m.sharp >= BLURRY)) sharpCount++;
        boolean allowBlur = sharpCount < 3;
        for (Media m : all) if (m.score >= 0 && (m.clip || allowBlur || m.sharp >= BLURRY)) ok.add(m);
        ok.sort((x, y) -> Long.compare(x.at, y.at));
        // twins: the better one stays
        List<Media> uniq = new ArrayList<>();
        for (Media m : ok) {
            Media twin = null;
            for (int k = uniq.size() - 1; k >= 0; k--) {
                Media u = uniq.get(k);
                if (Math.abs(m.at - u.at) > 15_000) break;
                if (!m.clip && !u.clip && alike(m.tiny, u.tiny)) { twin = u; break; }
            }
            if (twin == null) uniq.add(m);
            else if (m.score > twin.score) uniq.set(uniq.indexOf(twin), m);
        }
        List<Media> byScore = new ArrayList<>(uniq);
        byScore.sort((x, y) -> y.score != x.score ? y.score - x.score : Long.compare(x.at, y.at));
        List<Media> keep = new ArrayList<>();
        java.util.Map<Long, Integer> perDay = new java.util.HashMap<>();
        long sum = 0;
        for (int pass = 0; pass < 2 && sum < targetMs; pass++) {
            for (Media m : byScore) {
                if (keep.size() >= maxItems || sum >= targetMs) break;
                if (keep.contains(m)) continue;
                long day = Math.floorDiv(m.at, 86_400_000L);
                if (perDayCap > 0 && perDay.getOrDefault(day, 0) >= perDayCap) continue;
                if (pass == 0) { // first: spread out (not two within 20 s)
                    boolean near = false;
                    for (Media k : keep) if (Math.abs(k.at - m.at) < 20_000) { near = true; break; }
                    if (near) continue;
                }
                keep.add(m);
                perDay.merge(day, 1, Integer::sum);
                sum += guessMs(m, photoSec);
            }
        }
        keep.sort((x, y) -> Long.compare(x.at, y.at));
        List<Integer> out = new ArrayList<>();
        for (Media m : keep) out.add(m.idx);
        return out;
    }

    /** 21 · Bursts: 5 or more photos one after another, each within 2.5 s → indexes (in all) of each burst, in time order. */
    static List<List<Integer>> bursts(List<Media> all) {
        List<Media> ph = new ArrayList<>();
        for (Media m : all) if (!m.clip) ph.add(m);
        ph.sort((x, y) -> Long.compare(x.at, y.at));
        List<List<Integer>> out = new ArrayList<>();
        List<Integer> cur = new ArrayList<>();
        long last = Long.MIN_VALUE / 2;
        for (Media m : ph) {
            if (m.at - last > 2500) { if (cur.size() >= 5) out.add(cur); cur = new ArrayList<>(); }
            cur.add(m.idx);
            last = m.at;
        }
        if (cur.size() >= 5) out.add(cur);
        return out;
    }

    /** Within km of a place (photos without a location are kept only when keepUnknown). */
    static boolean near(Media m, double lat, double lon, double km, boolean keepUnknown) {
        if (Double.isNaN(m.lat) || Double.isNaN(m.lon)) return keepUnknown;
        return km(m.lat, m.lon, lat, lon) <= km;
    }

    static double km(double a1, double o1, double a2, double o2) {
        double r = 6371, da = Math.toRadians(a2 - a1), dobj = Math.toRadians(o2 - o1);
        double h = Math.sin(da / 2) * Math.sin(da / 2) + Math.cos(Math.toRadians(a1)) * Math.cos(Math.toRadians(a2)) * Math.sin(dobj / 2) * Math.sin(dobj / 2);
        return 2 * r * Math.asin(Math.min(1, Math.sqrt(h)));
    }

    // ================================================================ 3 · a long clip's best moment

    /**
     * Per sample: motion (0..), loudness (0..), faces / smiles (0..1, sparse: NaN when not looked), shake (0..) →
     * one score 0..1 (lively, laughing / clapping, faces, steady).
     */
    static float[] momentCurve(float[] motion, float[] loud, float[] faces, float[] shake) {
        int n = motion.length;
        float mm = max(motion), ml = max(loud), ms = max(shake);
        float[] f = fillNaN(faces);
        float[] out = new float[n];
        for (int i = 0; i < n; i++) {
            float m = mm > 0 ? Math.min(1, motion[i] / mm) : 0;
            float l = i < loud.length && ml > 0 ? loud[i] / ml : 0;
            float s = i < shake.length && ms > 0 ? shake[i] / ms : 0;
            float fc = i < f.length ? f[i] : 0;
            // motion: lively but not a wild swing (the middle of the range is best)
            float live = m < 0.8f ? m / 0.8f : 1 - (m - 0.8f) * 2;
            out[i] = Math.max(0, 0.32f * live + 0.33f * l + 0.35f * fc - 0.5f * Math.max(0, s - 0.35f));
        }
        return smooth(out, 2);
    }

    private static float[] fillNaN(float[] a) {
        float[] o = new float[a.length];
        float last = 0;
        for (int i = 0; i < a.length; i++) { if (!Float.isNaN(a[i])) last = a[i]; o[i] = last; }
        return o;
    }

    static float max(float[] a) { float m = 0; for (float v : a) if (v > m) m = v; return m; }

    static float[] smooth(float[] a, int r) {
        float[] o = new float[a.length];
        for (int i = 0; i < a.length; i++) {
            float s = 0;
            int c = 0;
            for (int k = Math.max(0, i - r); k <= Math.min(a.length - 1, i + r); k++) { s += a[k]; c++; }
            o[i] = c == 0 ? 0 : s / c;
        }
        return o;
    }

    /** The best stretch of winMs in a curve sampled rate a second: {startMs, endMs, average 0..1}. */
    static float[] bestWindow(float[] curve, float rate, long winMs) {
        int n = curve.length;
        int w = Math.max(1, Math.round(winMs / 1000f * rate));
        if (n <= w) return new float[]{0, Math.round(n * 1000 / rate), avg(curve, 0, n)};
        float s = 0;
        for (int i = 0; i < w; i++) s += curve[i];
        float best = s;
        int at = 0;
        for (int i = w; i < n; i++) {
            s += curve[i] - curve[i - w];
            if (s > best) { best = s; at = i - w + 1; }
        }
        return new float[]{Math.round(at * 1000 / rate), Math.round((at + w) * 1000 / rate), best / w};
    }

    private static float avg(float[] a, int from, int to) { float s = 0; for (int i = from; i < to; i++) s += a[i]; return to > from ? s / (to - from) : 0; }

    // ================================================================ 15 · the speed ramp

    /**
     * Segments {srcStartMs, srcEndMs, speed} over [inMs, outMs] of a clip: its liveliest 1.6 s at half speed, long dull
     * stretches (3 s or more under a fifth of the top) at 3×, the rest as it is. null when nothing changes.
     */
    static List<float[]> ramp(float[] curve, float rate, long inMs, long outMs) {
        if (curve == null || curve.length < 4 || rate <= 0) return null;
        int a = (int) Math.max(0, Math.floor(inMs / 1000f * rate)), b = (int) Math.min(curve.length, Math.ceil(outMs / 1000f * rate));
        if (b - a < 4) return null;
        float[] part = Arrays.copyOfRange(curve, a, b);
        float top = max(part);
        if (top <= 0) return null;
        float[] slow = bestWindow(part, rate, 1600);
        List<float[]> segs = new ArrayList<>();
        int n = part.length;
        float[] speed = new float[n];
        Arrays.fill(speed, 1);
        int s0 = Math.round(slow[0] / 1000f * rate), s1 = Math.min(n, Math.round(slow[1] / 1000f * rate));
        if (slow[2] >= top * 0.6f) for (int i = s0; i < s1; i++) speed[i] = 0.5f;
        int i = 0;
        while (i < n) {
            if (part[i] >= top * 0.2f || speed[i] != 1) { i++; continue; }
            int j = i;
            while (j < n && part[j] < top * 0.2f && speed[j] == 1) j++;
            if ((j - i) / rate >= 3) for (int k = i; k < j; k++) speed[k] = 3;
            i = j;
        }
        boolean any = false;
        for (float v : speed) if (v != 1) { any = true; break; }
        if (!any) return null;
        int st = 0;
        for (int k = 1; k <= n; k++) {
            if (k == n || speed[k] != speed[st]) {
                long sa = inMs + Math.round(st * 1000 / rate), sb = k == n ? outMs : inMs + Math.round(k * 1000 / rate);
                if (sb > sa) segs.add(new float[]{sa, sb, speed[st]});
                st = k;
            }
        }
        return segs;
    }

    /** How long the ramped clip plays. */
    static long rampMs(List<float[]> segs) {
        double t = 0;
        for (float[] s : segs) t += (s[1] - s[0]) / s[2];
        return Math.round(t);
    }

    /** The clip's own time (ms) at video time local (ms from the item's start). */
    static long rampSrc(List<float[]> segs, long local) {
        double t = 0;
        for (float[] s : segs) {
            double len = (s[1] - s[0]) / s[2];
            if (local < t + len) return Math.round(s[0] + (local - t) * s[2]);
            t += len;
        }
        return segs.isEmpty() ? local : Math.round(segs.get(segs.size() - 1)[1]);
    }

    /** The speed at video time local (1 = as it is; others: the clip's own sound is left out there). */
    static float rampSpeed(List<float[]> segs, long local) {
        double t = 0;
        for (float[] s : segs) {
            double len = (s[1] - s[0]) / s[2];
            if (local < t + len) return s[2];
            t += len;
        }
        return 1;
    }

    // ================================================================ 2 · the song's beats

    /**
     * The beats of a song (stereo shorts at rate): loudness rises every 10 ms → the steadiest gap between 60 and 180
     * beats a minute (preferring 90–140) → the grid that hits the strongest rises. Empty when too short / quiet.
     */
    static long[] beats(short[] st, int rate) {
        int hop = Math.max(1, rate / 100);
        int frames = st.length / 2;
        int n = frames / hop;
        if (n < 400) return new long[0];
        float[] e = new float[n];
        for (int i = 0; i < n; i++) {
            double s = 0;
            for (int k = i * hop; k < (i + 1) * hop; k++) { double v = (st[k * 2] + st[k * 2 + 1]) / 65536.0; s += v * v; }
            e[i] = (float) Math.log1p(s * 1000);
        }
        float[] on = new float[n];
        for (int i = 1; i < n; i++) on[i] = Math.max(0, e[i] - e[i - 1]);
        float mean = 0;
        for (float v : on) mean += v;
        mean /= n;
        if (mean < 1e-4) return new long[0];
        int bestLag = 0;
        double bestV = -1;
        for (int lag = 33; lag <= 100; lag++) {
            double v = 0;
            for (int i = lag; i < n; i++) v += on[i] * on[i - lag];
            double bpm = 6000.0 / lag;
            double pref = bpm >= 90 && bpm <= 140 ? 1.15 : 1.0;
            v = v / (n - lag) * pref;
            if (v > bestV) { bestV = v; bestLag = lag; }
        }
        int bestOff = 0;
        double bestS = -1;
        for (int off = 0; off < bestLag; off++) {
            double s = 0;
            for (int i = off; i < n; i += bestLag) s += on[i];
            if (s > bestS) { bestS = s; bestOff = off; }
        }
        List<Long> out = new ArrayList<>();
        for (int i = bestOff; i < n; i += bestLag) out.add(i * 10L);
        long[] r = new long[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }

    /**
     * Item lengths moved so each cut lands on a beat (cuts, no overlaps): every cut goes to the nearest beat after
     * at least minMs, never more than maxStretch × the old length; lengths unchanged where no beat fits.
     */
    static long[] onBeats(long[] lens, long[] beats, long minMs, float maxStretch) { return onBeats(lens, null, beats, minMs, maxStretch); }

    /** The same, where caps[i] is item i's longest (0 = it can't change: it keeps its length and the next cut moves on from there). */
    static long[] onBeats(long[] lens, long[] caps, long[] beats, long minMs, float maxStretch) {
        long[] out = lens.clone();
        if (beats == null || beats.length < 2) return out;
        long t = 0;
        int b = 0;
        for (int i = 0; i < lens.length; i++) {
            if (caps != null && caps[i] <= 0) { t += out[i]; continue; }
            long want = t + lens[i];
            long lo = t + Math.min(minMs, lens[i]), hi = t + Math.min(Math.round(lens[i] * maxStretch), caps == null ? Long.MAX_VALUE : Math.max(lens[i], caps[i]));
            long best = -1, bestD = Long.MAX_VALUE;
            while (b < beats.length && beats[b] < lo) b++;
            for (int k = b; k < beats.length && beats[k] <= hi; k++) {
                long d = Math.abs(beats[k] - want);
                if (d < bestD) { bestD = d; best = beats[k]; }
            }
            if (best > 0) out[i] = best - t;
            t += out[i];
        }
        return out;
    }

    // ================================================================ 4 · a length

    /**
     * Lengths fitted to targetMs: photos between 1.2 s and 5 s, clips between 1.5 s and their max (maxLens); when even
     * the shortest is longer than the target, the shortest is returned (the caller drops items).
     */
    static long[] fit(long[] lens, boolean[] clip, long[] maxLens, long targetMs) {
        int n = lens.length;
        long[] out = lens.clone();
        for (int iter = 0; iter < 6; iter++) {
            long sum = 0;
            for (long v : out) sum += v;
            if (Math.abs(sum - targetMs) < 400 || sum == 0) break;
            double k = targetMs / (double) sum;
            for (int i = 0; i < n; i++) {
                long lo = clip[i] ? 1500 : 1200, hi = clip[i] ? Math.max(1500, maxLens[i]) : 5000;
                out[i] = Math.max(lo, Math.min(hi, Math.round(out[i] * k)));
            }
        }
        return out;
    }

    // ================================================================ 23 · our own templates

    static final class Template {
        final String id, name, theme, mood;
        final boolean letterbox, kinetic, ramp, grid, dash, cuts;
        final float photoSec;

        Template(String id, String name, String theme, String mood, float photoSec, boolean letterbox, boolean kinetic, boolean ramp, boolean grid, boolean dash, boolean cuts) {
            this.id = id; this.name = name; this.theme = theme; this.mood = mood; this.photoSec = photoSec;
            this.letterbox = letterbox; this.kinetic = kinetic; this.ramp = ramp; this.grid = grid; this.dash = dash; this.cuts = cuts;
        }
    }

    static final Template[] TEMPLATES = {
            new Template("vlog", "🧳 ట్రావెల్ వ్లాగ్", "travel", "happy", 2.4f, false, true, true, true, false, false),
            new Template("bike", "🏍️ బైక్ యాక్షన్", "energy", "energy", 1.8f, true, true, true, false, true, true),
            new Template("festive", "🪔 పండుగ", "festive", "festive", 2.8f, false, true, false, true, false, false),
            new Template("memory", "🌅 నెమ్మది జ్ఞాపకం", "memories", "calm", 3.8f, true, false, false, false, false, false)};

    static Template template(String id) {
        for (Template t : TEMPLATES) if (t.id.equals(id)) return t;
        return null;
    }

    // ================================================================ 19 · simple music made on the phone

    static final String[][] MOODS = {{"happy", "😊 సంతోషం"}, {"calm", "🌙 ప్రశాంతం"}, {"energy", "⚡ ఉత్సాహం"}, {"festive", "🪔 పండుగ"}};

    /** {bpm, root midi note, minor?} per mood. */
    private static int[] moodSpec(String mood) {
        switch (mood == null ? "" : mood) {
            case "calm": return new int[]{76, 57, 1};
            case "energy": return new int[]{128, 52, 1};
            case "festive": return new int[]{104, 50, 0};
            default: return new int[]{110, 48, 0};
        }
    }

    private static double hz(int midi) { return 440 * Math.pow(2, (midi - 69) / 12.0); }

    /**
     * Plain background music (our own, made here; stereo shorts at 44.1 kHz): soft chords, a bass, a gentle plucked
     * tune on the chord's notes, and a light beat (stronger for ⚡), faded in and out. Not a film song: simple on purpose.
     */
    static short[] music(String mood, long ms, long seed) {
        int[] sp = moodSpec(mood);
        int rate = MovieSense.RATE, bpm = sp[0], root = sp[1];
        boolean minor = sp[2] == 1, energy = "energy".equals(mood), calm = "calm".equals(mood);
        int frames = (int) (ms * rate / 1000);
        short[] out = new short[frames * 2];
        // chord steps (scale degrees): major I–V–vi–IV, minor i–VI–III–VII
        int[][] prog = minor ? new int[][]{{0, 3, 7}, {-4, 0, 3}, {3, 7, 10}, {-2, 2, 5}} : new int[][]{{0, 4, 7}, {7, 11, 14}, {9, 12, 16}, {5, 9, 12}};
        double beat = 60.0 / bpm;
        double bar = beat * 4;
        Random rnd = new Random(seed);
        int[] tune = new int[64];
        for (int i = 0; i < tune.length; i++) tune[i] = rnd.nextInt(3);
        double noiseHp = 0, lastN = 0;
        for (int f = 0; f < frames; f++) {
            double t = f / (double) rate;
            int barI = (int) (t / bar);
            int[] ch = prog[barI % 4];
            double inBar = t - barI * bar;
            double inBeat = t % beat;
            int beatI = (int) (inBar / beat);
            // pad: three soft notes, slow swell each bar
            double env = Math.min(1, inBar / 0.6) * (0.85 + 0.15 * Math.cos(2 * Math.PI * t / bar));
            double pad = 0;
            for (int k = 0; k < 3; k++) {
                double fq = hz(root + 12 + ch[k]);
                pad += Math.sin(2 * Math.PI * fq * t) * 0.5 + Math.sin(2 * Math.PI * fq * 2 * t) * 0.12;
            }
            pad *= env * (calm ? 0.16 : 0.11);
            // bass on beats 1 and 3
            double bass = 0;
            if (beatI % 2 == 0) bass = Math.sin(2 * Math.PI * hz(root + ch[0] - 12) * t) * Math.exp(-inBeat * 5) * 0.32;
            // plucked tune (8th notes) on chord notes
            double eighth = beat / 2;
            int stepI = (int) (t / eighth);
            double inStep = t - stepI * eighth;
            int note = root + 24 + ch[tune[stepI % tune.length]];
            boolean play = calm ? stepI % 4 == 0 : stepI % 2 == 0 || tune[(stepI * 7) % tune.length] == 1;
            double pluck = play ? Math.sin(2 * Math.PI * hz(note) * t) * Math.exp(-inStep * 9) * 0.16 : 0;
            // beat: kick on every beat (⚡ / 😊 / 🪔), hat on the off-beats
            double drum = 0;
            if (!calm) {
                double kf = 50 + 70 * Math.exp(-inBeat * 30);
                drum += Math.sin(2 * Math.PI * kf * inBeat) * Math.exp(-inBeat * (energy ? 9 : 12)) * (energy ? 0.5 : 0.34);
                double off = (t + beat / 2) % beat;
                double n = rnd.nextDouble() * 2 - 1;
                noiseHp = 0.6 * (noiseHp + n - lastN);
                lastN = n;
                drum += noiseHp * Math.exp(-off * 60) * (energy ? 0.12 : 0.07);
            }
            double l = pad + bass + pluck * 0.8 + drum, r = pad + bass + pluck * 1.2 + drum;
            double fade = Math.min(1, t / 1.5) * Math.min(1, (ms / 1000.0 - t) / 2.5);
            out[f * 2] = MovieSense.clip(l * fade * 22000);
            out[f * 2 + 1] = MovieSense.clip(r * fade * 22000);
        }
        return out;
    }

    // ================================================================ 17 · one colour look

    /**
     * A colour matrix (Android 4 × 5) that moves a picture's per-channel mean / spread toward the reference's, softly
     * (strength 0..1). means / spreads in 0..255, R G B.
     */
    static float[] matchMatrix(float[] mean, float[] sd, float[] refMean, float[] refSd, float strength) {
        float[] m = MovieSense.identity();
        for (int c = 0; c < 3; c++) {
            float g = sd[c] > 1 ? refSd[c] / sd[c] : 1;
            g = Math.max(0.75f, Math.min(1.35f, g));
            float o = refMean[c] - g * mean[c];
            o = Math.max(-45, Math.min(45, o));
            g = 1 + (g - 1) * strength;
            o *= strength;
            m[c * 5 + c] = g;
            m[c * 5 + 4] = o;
        }
        return m;
    }

    /** {meanR, meanG, meanB, sdR, sdG, sdB} of ARGB pixels. */
    static float[] stats(int[] px) {
        double[] s = new double[3], q = new double[3];
        for (int c : px) {
            int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
            s[0] += r; s[1] += g; s[2] += b;
            q[0] += r * r; q[1] += g * g; q[2] += b * b;
        }
        int n = Math.max(1, px.length);
        float[] o = new float[6];
        for (int c = 0; c < 3; c++) {
            double mu = s[c] / n;
            o[c] = (float) mu;
            o[3 + c] = (float) Math.sqrt(Math.max(0, q[c] / n - mu * mu));
        }
        return o;
    }

    // ================================================================ 18 · Telugu words on the beat

    /** When each of n words pops up within [start, end): on the beats there, else every 280 ms. */
    static long[] wordTimes(int n, long start, long end, long[] beats) {
        long[] out = new long[n];
        List<Long> in = new ArrayList<>();
        if (beats != null) for (long b : beats) if (b >= start + 150 && b <= end - 700) in.add(b);
        for (int i = 0; i < n; i++) out[i] = i < in.size() ? in.get(i) : (i == 0 ? start + 150 : out[i - 1] + 280);
        return out;
    }

    /** A word's size at time t after it popped at at: 0 before, a quick grow past 1, then 1. */
    static float pop(long t, long at) {
        if (t < at) return 0;
        float k = (t - at) / 220f;
        if (k >= 1) return 1;
        return (float) (1 + 0.25 * Math.sin(Math.PI * k)) * Math.min(1, k * 2.5f);
    }

    // ================================================================ 25 · edits said in plain words (₹0)

    /** His words → edits {what, value}; empty when not one of these (then his brain is asked, cost said first). */
    static List<String[]> talk(String said) {
        List<String[]> out = new ArrayList<>();
        if (said == null) return out;
        String w = said.toLowerCase(Locale.ROOT);
        Matcher m;
        if (has(w, "బోర్", "boring", "పొడవుగా ఉంది", "లాగుతోంది", "చాలా పొడవు", "సాగదీ")) out.add(new String[]{w.contains("మధ్య") ? "shorter_middle" : "shorter_all", ""});
        if (has(w, "పాట", "మ్యూజిక్", "music")) {
            if (has(w, "మెల్లగా", "తక్కువ", "తగ్గించు", "softer", "low")) out.add(new String[]{"music_vol", "0.4"});
            else if (has(w, "పెద్దగా", "ఎక్కువ", "పెంచు", "louder")) out.add(new String[]{"music_vol", "1.0"});
        }
        for (String[] md : MOODS) {
            String nm = md[1].substring(md[1].indexOf(' ') + 1);
            if ((w.contains("మ్యూజిక్") || w.contains("సంగీతం")) && w.contains(nm.substring(0, Math.min(nm.length(), 4)))) out.add(new String[]{"music_gen", md[0]});
        }
        if ((m = Pattern.compile("(\\d{1,3})\\s*(సెకన్ల|సెకన్లు|seconds|sec)").matcher(w)).find()) out.add(new String[]{"fit", String.valueOf(Math.max(10, Math.min(300, Integer.parseInt(m.group(1)))) * 1000L)});
        else if ((m = Pattern.compile("(\\d)\\s*(నిమిష|minute)").matcher(w)).find()) out.add(new String[]{"fit", String.valueOf(Math.max(1, Math.min(5, Integer.parseInt(m.group(1)))) * 60_000L)});
        else if (has(w, "స్టేటస్ కి", "స్టేటస్‌కి", "status")) out.add(new String[]{"fit", "30000"});
        if (has(w, "బీట్", "beat")) out.add(new String[]{"beat", has(w, "వద్దు", "తీసేయి", "off") ? "off" : "on"});
        if (has(w, "స్లో మోషన్", "slow motion", "స్పీడ్ ర్యాంప్")) out.add(new String[]{"ramp", has(w, "వద్దు", "తీసేయి", "off") ? "off" : "on"});
        if (has(w, "రంగులు ఒకేలా", "ఒకే లుక్", "ఒకే రంగు", "same look")) out.add(new String[]{"match", "on"});
        if (has(w, "కదిలే అక్షరాలు", "అక్షరాలు డాన్స్", "అక్షరాలు బీట్", "kinetic")) out.add(new String[]{"kinetic", "on"});
        if (has(w, "ముఖాలు బ్లర్", "ముఖాలు దాచు", "privacy", "తెలియని వాళ్ళ ముఖాలు")) out.add(new String[]{"privacy", "on"});
        if (has(w, "మ్యాప్", "map")) out.add(new String[]{"map", "on"});
        if (has(w, "లెక్కలు", "కిలోమీటర్లు చూపించు", "stats")) out.add(new String[]{"stats", "on"});
        if (has(w, "గ్రిడ్", "స్ప్లిట్", "split")) out.add(new String[]{"grid", "on"});
        if (has(w, "3d", "త్రీడీ", "3డి")) out.add(new String[]{"depth", "on"});
        for (Template t : TEMPLATES) { String nm = t.name.substring(t.name.indexOf(' ') + 1); if (w.contains(nm)) out.add(new String[]{"template", t.id}); }
        return out;
    }

    // ================================================================ 12 / 13 · trip cards and narration lines

    /** "2 గం. 15 ని." */
    static String hours(long minutes) {
        long h = minutes / 60, m = minutes % 60;
        return h > 0 ? h + " గం. " + m + " ని." : m + " ని.";
    }

    /** 13 · The stats card's rows {big value, small label}. */
    static List<String[]> statsRows(double km, long minutes, int maxKmh, int stops, int photos, int clips) {
        List<String[]> r = new ArrayList<>();
        if (km > 0) r.add(new String[]{trim1(km), "కిలోమీటర్లు"});
        if (minutes > 0) r.add(new String[]{hours(minutes), "ప్రయాణం"});
        if (maxKmh > 0) r.add(new String[]{String.valueOf(maxKmh), "ఎక్కువ వేగం (కి.మీ./గం.)"});
        if (stops > 0) r.add(new String[]{String.valueOf(stops), "చోట్ల ఆగాం"});
        if (photos + clips > 0) r.add(new String[]{String.valueOf(photos + clips), "ఫోటోలు / వీడియోలు"});
        return r;
    }

    static String trim1(double v) { return v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.1f", v); }

    /** 12 · Narration lines (₹0) from what Jarvis knows; empty values are skipped. */
    static List<String> narration(String title, String dayText, String from, String to, double km, long minutes, int maxKmh, int stops) {
        List<String> out = new ArrayList<>();
        out.add((dayText.isEmpty() ? "" : dayText + ", ") + title + ".");
        if (!from.isEmpty() && !to.isEmpty() && !from.equals(to)) out.add(from + " నుంచి " + to + " వరకు" + (km > 0 ? ", " + trim1(km) + " కిలోమీటర్లు." : "."));
        else if (km > 0) out.add(trim1(km) + " కిలోమీటర్ల ప్రయాణం.");
        if (minutes > 0) out.add("మొత్తం " + hours(minutes).replace("గం.", "గంటల").replace("ని.", "నిమిషాలు") + " పట్టింది.");
        if (stops > 0) out.add("దారిలో " + stops + " చోట్ల ఆగాం.");
        if (maxKmh > 0) out.add("ఎక్కువ వేగం గంటకు " + maxKmh + " కిలోమీటర్లు.");
        out.add("ఇవే ఆ రోజు మంచి క్షణాలు.");
        return out;
    }

    // ================================================================ 6 / 14 · drawing a route

    /** Route points (lat, lon) → x, y pairs inside w × h with pad, north up, true shape (longitude shrunk by cos lat). */
    static float[] fitRoute(List<double[]> pts, float w, float h, float pad) {
        float[] out = new float[pts.size() * 2];
        if (pts.isEmpty()) return out;
        double minA = 90, maxA = -90, minO = 180, maxO = -180, mid = 0;
        for (double[] p : pts) { minA = Math.min(minA, p[0]); maxA = Math.max(maxA, p[0]); minO = Math.min(minO, p[1]); maxO = Math.max(maxO, p[1]); mid += p[0]; }
        mid /= pts.size();
        double kx = Math.cos(Math.toRadians(mid));
        double spanX = Math.max(1e-6, (maxO - minO) * kx), spanY = Math.max(1e-6, maxA - minA);
        double s = Math.min((w - 2 * pad) / spanX, (h - 2 * pad) / spanY);
        double ox = (w - spanX * s) / 2, oy = (h - spanY * s) / 2;
        for (int i = 0; i < pts.size(); i++) {
            double[] p = pts.get(i);
            out[i * 2] = (float) (ox + (p[1] - minO) * kx * s);
            out[i * 2 + 1] = (float) (oy + (maxA - p[0]) * s);
        }
        return out;
    }

    /** Speed (km/h) at time t from the trip's times (ms) and speeds; NaN outside. */
    static float speedAt(long[] ts, float[] kmh, long t) {
        if (ts == null || kmh == null || ts.length == 0 || t < ts[0] || t > ts[ts.length - 1]) return Float.NaN;
        for (int i = 1; i < ts.length; i++) if (t <= ts[i]) {
            float k = ts[i] == ts[i - 1] ? 0 : (t - ts[i - 1]) / (float) (ts[i] - ts[i - 1]);
            return kmh[i - 1] + (kmh[i] - kmh[i - 1]) * k;
        }
        return kmh[kmh.length - 1];
    }

    /** Where along the trip (0..1) time t is, by its times (or evenly between start and end when no times). */
    static float along(long[] ts, long start, long end, long t) {
        if (ts != null && ts.length >= 2) {
            if (t <= ts[0]) return 0;
            for (int i = 1; i < ts.length; i++) if (t <= ts[i]) return (i - 1 + (t - ts[i - 1]) / (float) Math.max(1, ts[i] - ts[i - 1])) / (ts.length - 1);
            return 1;
        }
        if (end <= start) return Float.NaN;
        return Math.max(0, Math.min(1, (t - start) / (float) (end - start)));
    }

    /** A Telugu date line: "14 డిసెంబర్". */
    static String dateText(long at) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(at);
        return c.get(Calendar.DAY_OF_MONTH) + " " + MONTHS[c.get(Calendar.MONTH)];
    }
}
