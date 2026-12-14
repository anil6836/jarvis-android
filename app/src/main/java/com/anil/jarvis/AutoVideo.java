package com.anil.jarvis;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 🪄 ఆటో వీడియో (14 Dec): his one sentence ("నిన్నటి శ్రీశైలం ట్రిప్ వీడియో చేయి") → a finished video in Movies/Jarvis,
 * made in the background: the days and place from his words (the trip diary, else the photos' place when he allows
 * it), no blurry / repeated / shaky shots, the best moments of long clips, cuts on the song's beat, his song or
 * Jarvis's own music, a route map card and trip numbers, a reel that keeps the person in frame, bursts as stop-motion,
 * grids, 3D photo motion, one look, Telugu words, narration, privacy blur, our own templates, recaps (only on ask) and
 * the full pack (video + photos edited alike + album PDF + collage). Also, from the editor: ✍️ subtitles from speech and
 * 🤖 the AI director (both only on his tap, the cost said first), and 🗣️ edits in plain words.
 * His originals are never changed; strangers are never named; Telugu words are drawn by the phone.
 */
final class AutoVideo {
    private AutoVideo() {}

    static final long DAY = 86_400_000L;
    private static final String SP = "jarvis_auto_video";

    static SharedPreferences sp(Context c) { return c.getSharedPreferences(SP, Context.MODE_PRIVATE); }

    /** His gallery (photos and videos) allowed in full. */
    static boolean mediaOk(Context c) {
        if (Build.VERSION.SDK_INT >= 33) return c.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
                && c.checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED;
        return c.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    // ================================================================ what he asked

    /** His sentence and the screen's choices (voice: the defaults). */
    static final class Opts {
        String said = "";
        String template = "";      // "" = from his words / Jarvis picks
        long targetMs;             // 0 = from his words
        int reel = -1;             // -1 = from his words, 0 = 16:9, 1 = 9:16
        boolean narrate, narrCloud, privacy, pack;
        String music = "", musicName = "";   // his song ("" = Jarvis's own music)
        String mood = "";          // own music's mood ("" = the template's)
        String styleUri = "";      // 7 · a video whose cutting pace to follow
        String mode = "";          // "" = make the video, "handoff" = 📤 picks for another editor (A), "kit" = 📦 the edit kit (B)
        String editor = "";        // A / B: the editor app's package ("" = ask when he taps)
        boolean kitVideo = true;   // B: Jarvis's own video too (the rough cut)
        String project = "";       // B from the editor: this saved project (no picking)

        JSONObject pack() {
            try {
                return new JSONObject().put("said", said).put("template", template).put("target", targetMs).put("reel", reel).put("narrate", narrate)
                        .put("cloud", narrCloud).put("privacy", privacy).put("pack", pack).put("music", music).put("music_name", musicName)
                        .put("mood", mood).put("style", styleUri).put("mode", mode).put("editor", editor).put("kit_video", kitVideo).put("project", project);
            } catch (Exception e) { return new JSONObject(); }
        }

        static Opts unpack(String s) {
            Opts o = new Opts();
            try {
                JSONObject j = new JSONObject(s);
                o.said = j.optString("said");
                o.template = j.optString("template");
                o.targetMs = j.optLong("target");
                o.reel = j.optInt("reel", -1);
                o.narrate = j.optBoolean("narrate");
                o.narrCloud = j.optBoolean("cloud");
                o.privacy = j.optBoolean("privacy");
                o.pack = j.optBoolean("pack");
                o.music = j.optString("music");
                o.musicName = j.optString("music_name");
                o.mood = j.optString("mood");
                o.styleUri = j.optString("style");
                o.mode = j.optString("mode");
                o.editor = j.optString("editor");
                o.kitVideo = j.optBoolean("kit_video", true);
                o.project = j.optString("project");
            } catch (Exception ignored) {}
            return o;
        }
    }

    static final class Result {
        MovieSense.Project proj;
        Uri video;
        final List<String> notes = new ArrayList<>();
        Uri pdf, collage;
        final List<Uri> packed = new ArrayList<>();
        String packWhere = "";
        final List<Uri> handUris = new ArrayList<>();     // A: what goes to the other editor, in order
        final List<String> handMimes = new ArrayList<>();
        EditKit.Kit kit;                                   // B
    }

    /** A photo / clip found for the video. */
    static final class Cand {
        Uri uri;
        boolean clip;
        long at, durMs;
        int w, h;
    }

    // ================================================================ the whole job

    static Result run(Context c, Prefs p, Opts o, MovieMaker.Progress pr) throws Exception {
        Result res = new Result();
        long now = System.currentTimeMillis();
        AutoSense.Ask a = AutoSense.parse(o.said, now);
        if (o.targetMs > 0) { a.targetMs = o.targetMs; a.lengthSaid = true; }
        if (!o.template.isEmpty()) a.template = o.template;
        if (o.reel >= 0) a.reel = o.reel == 1;
        if (o.narrate) a.narrate = true;
        if (o.privacy) a.privacy = true;
        if (o.pack) a.pack = true;
        VideoIn.Stop stop = pr::stop;
        final boolean light = "handoff".equals(o.mode); // (A: only the picking: no cards, music, narration, grids)

        // 1) who / where / when
        pr.at("🪄 మీ మాటలు చూస్తున్నాను…");
        String person = null;
        if (!a.rest.isEmpty()) {
            List<People.Person> people = People.all(c);
            person = FacePhotos.known(people, a.rest);
            if (person == null) for (String w : a.rest.split("\\s+")) { person = FacePhotos.known(people, w); if (person != null) break; }
        }
        double[] place = null;
        if (person == null && !a.rest.isEmpty()) place = geocode(c, a.rest);
        JSONObject trip = person == null ? findTrip(c, a, place) : null;
        long from, to;
        if (a.hasDate) { from = a.from; to = a.to; }
        else if (trip != null) {
            from = dayStart(trip.optLong("start"));
            to = dayStart(trip.optLong("end")) + DAY;
            a.dayText = AutoSense.dateText(from) + (to - from > DAY ? " – " + AutoSense.dateText(to - DAY) : "");
        } else if (person != null) { from = now - 3 * 365 * DAY; to = now + 60_000; }
        else if (place != null) {
            from = dayStart(now) - 30 * DAY;
            to = now + 60_000;
            res.notes.add("📅 ఏ రోజో చెప్పలేదు: గత 30 రోజుల్లో \"" + a.rest + "\" దగ్గర తీసినవి వెతికాను.");
        } else { from = dayStart(now); to = now + 60_000; if (a.dayText.isEmpty()) a.dayText = "ఇవాళ"; }

        // 2) the photos / clips of those days
        pr.at("🔎 " + (a.dayText.isEmpty() ? "" : a.dayText + " ") + "ఫోటోలు / వీడియోలు వెతుకుతున్నాను…");
        List<Cand> cands = query(c, from, to, person != null ? 2000 : 900);
        if (person != null) {
            Set<Long> ids = new HashSet<>();
            for (Uri u : FacePhotos.find(c, java.util.Collections.singletonList(person), 2000)) try { ids.add(ContentUris.parseId(u)); } catch (Exception ignored) {}
            List<Cand> keep = new ArrayList<>();
            for (Cand cd : cands) if (!cd.clip && ids.contains(ContentUris.parseId(cd.uri))) keep.add(cd);
            if (keep.isEmpty()) throw new IllegalStateException(person + " ఉన్న ఫోటోలు ఇంకా దొరకలేదు. (ఫోన్ ఛార్జింగ్‌లో ఉన్నప్పుడు ముఖాలు నెమ్మదిగా చూస్తుంది: కొన్ని రోజులు పట్టొచ్చు.)");
            cands = keep;
            res.notes.add("👤 " + person + " ఉన్న ఫోటోలతో చేశాను (వీడియోల్లో ముఖాలు ఇంకా వెతకను).");
        } else if (place != null && trip == null) {
            if (c.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                pr.at("📍 \"" + a.rest + "\" దగ్గర తీసినవి చూస్తున్నాను…");
                List<Cand> keep = new ArrayList<>(), unknown = new ArrayList<>();
                for (Cand cd : cands) {
                    if (pr.stop()) throw new InterruptedException();
                    double[] ll = latLon(c, cd);
                    if (ll == null) unknown.add(cd);
                    else if (AutoSense.km(ll[0], ll[1], place[0], place[1]) <= 30) keep.add(cd);
                }
                if (keep.size() < 5) keep.addAll(unknown);
                if (keep.size() >= 3) cands = keep;
                else res.notes.add("📍 \"" + a.rest + "\" దగ్గర తీసినవి దొరకలేదు: తేదీ బట్టి ఎంచుకున్నాను.");
            } else res.notes.add("📍 ఫోటోల లొకేషన్ చూడడానికి అనుమతి లేదు: \"" + a.rest + "\" కోసం తేదీ బట్టి మాత్రమే ఎంచుకున్నాను. (🪄 ఆటో స్క్రీన్‌లో అనుమతి ఇవ్వొచ్చు.)");
        } else if (!a.rest.isEmpty() && trip == null && place == null)
            res.notes.add("📍 \"" + a.rest + "\" ఏ ఊరో / ఎవరో ఫోన్ కనుక్కోలేకపోయింది: తేదీ బట్టి మాత్రమే ఎంచుకున్నాను.");
        if (cands.isEmpty()) throw new IllegalStateException((a.dayText.isEmpty() ? "ఆ రోజుల్లో" : a.dayText) + " ఫోటోలు / వీడియోలు దొరకలేదు.");
        if (cands.size() > 400) { cands = thin(cands, 400); res.notes.add("📸 చాలా ఉన్నాయి: 400 వరకు చూశాను (రోజంతా సమానంగా)."); }
        int clips = 0;
        for (Cand cd : cands) if (cd.clip) clips++;

        // 3) the template (his, else Jarvis's pick)
        String festival = festival(c, from, to);
        String tid = a.template;
        if (tid.isEmpty()) {
            if (trip != null && "bike".equals(trip.optString("by")) && clips >= 3) tid = "bike";
            else if (festival != null) tid = "festive";
            else if (a.recap != AutoSense.RECAP_NONE || person != null) tid = "memory";
            else tid = "vlog";
        }
        AutoSense.Template T = AutoSense.template(tid);
        if (T == null) T = AutoSense.TEMPLATES[0];
        float photoSec = T.photoSec;
        long win = Math.max(2500, Math.min(6000, Math.round(T.photoSec * 1600)));
        if (!o.styleUri.isEmpty()) { // 7 · the cutting pace of the video he showed (only the pace)
            pr.at("🎬 ఆ వీడియో కట్‌ల వేగం చూస్తున్నాను…");
            try {
                long pace = MovieLook.cutPace(c, Uri.parse(o.styleUri), stop);
                photoSec = Math.max(0.6f, Math.min(6f, pace / 1000f));
                win = Math.max(1500, Math.min(6000, Math.round(pace * 1.5)));
                res.notes.add("🎬 ఆ వీడియోలో సగటున " + AutoSense.trim1(pace / 1000.0) + " సెకన్లకు ఒక కట్: అదే వేగంతో కట్ చేశాను.");
            } catch (InterruptedException e) { throw e; } catch (Exception e) { res.notes.add("🎬 ఆ వీడియోని ఫోన్ చదవలేకపోయింది: మామూలు వేగంతో చేశాను."); }
        }

        // 4) looking at each (photos: sharp / light / eyes / smiles; clips: their best moment)
        List<AutoSense.Media> media = new ArrayList<>();
        Map<Integer, Float> shakeOf = new HashMap<>();
        int looked = 0, hdr = 0;
        for (int i = 0; i < cands.size(); i++) {
            if (pr.stop()) throw new InterruptedException();
            Cand cd = cands.get(i);
            AutoSense.Media m = new AutoSense.Media();
            m.idx = i;
            m.clip = cd.clip;
            m.at = cd.at;
            m.durMs = cd.durMs;
            if (!cd.clip) {
                if (i % 5 == 0) pr.at("📸 ఫోటోలు చూస్తున్నాను " + (i + 1) + " / " + cands.size());
                try {
                    Bitmap b = StudioRender.decode(c, cd.uri, 160_000L);
                    int w = b.getWidth(), h = b.getHeight();
                    int[] px = new int[w * h];
                    b.getPixels(px, 0, w, 0, 0, w, h);
                    ShotSense.Shot s = ShotSense.shot(px, w, h, cd.at);
                    float[] e = StudioSee.eyes(b);
                    s.faces = Math.round(e[0]);
                    s.eyes = e[1];
                    s.smile = e[2];
                    m.score = ShotSense.score(s);
                    m.sharp = s.sharp;
                    m.tiny = s.tiny;
                    m.faces = s.faces > 0;
                    b.recycle();
                } catch (Throwable t) { m.score = -1; }
            } else if (isHdr(c, cd.uri)) { m.score = -1; hdr++; } // (10-bit HDR clips: the phone can't make videos from them yet)
            else if (cd.durMs <= 6000) { m.bestIn = 0; m.bestOut = cd.durMs; m.score = 58; }
            else if (cd.durMs <= 5 * 60_000L && looked < 30) {
                looked++;
                pr.at("🎞️ వీడియో " + looked + " లో మంచి క్షణం వెతుకుతున్నాను…");
                Object[] mo = null;
                try { mo = MovieLook.moments(c, cd.uri, cd.durMs, stop); } catch (InterruptedException e) { throw e; } catch (Throwable ignored) {}
                if (pr.stop()) throw new InterruptedException();
                if (mo != null) {
                    float[] motion = (float[]) mo[0], shake = (float[]) mo[1], faces = (float[]) mo[2];
                    float rate = (Float) mo[3];
                    float[] loud = loudness(c, cd.uri, Math.min(cd.durMs, 180_000L), rate, motion.length, stop);
                    float[] curve = AutoSense.momentCurve(motion, loud, faces, shake);
                    float[] w = AutoSense.bestWindow(curve, rate, win);
                    m.bestIn = (long) w[0];
                    m.bestOut = Math.min(cd.durMs, (long) w[1]);
                    m.score = Math.max(0, Math.min(100, 40 + Math.round(80 * w[2])));
                    m.curve = curve;
                    m.curveRate = rate;
                    float sum = 0;
                    for (float v : shake) sum += v;
                    shakeOf.put(i, sum / Math.max(1, shake.length));
                } else middle(m, cd.durMs, win);
            } else middle(m, cd.durMs, win);
            media.add(m);
        }

        if (hdr > 0) res.notes.add("🎞️ " + hdr + " HDR (10-bit) వీడియోలు వదిలేశాను: వాటితో ఇంకా వీడియో చేయలేను.");
        // 5) choosing
        int days = (int) Math.max(1, (Math.min(to, now) - from + DAY - 1) / DAY);
        int perDay = a.recap != AutoSense.RECAP_NONE ? Math.max(2, (int) Math.ceil(54.0 / days) + 1) : 0;
        List<Integer> pick = AutoSense.choose(media, a.targetMs, photoSec, 54, perDay);
        if (pick.isEmpty()) throw new IllegalStateException("మంచి ఫోటోలు / వీడియోలు దొరకలేదు (అన్నీ మసకగా / తెరవలేనివి).");
        res.notes.add("✅ " + cands.size() + " లో " + pick.size() + " ఎంచుకున్నాను (మసకవి, ఒకేలాంటివి, కుదుపులవి తీసేశాను).");

        // 6) the shots: bursts as stop-motion (21), runs of photos as grids (20)
        List<int[]> slots = new ArrayList<>();
        List<List<Integer>> bursts = AutoSense.bursts(media);
        Set<Integer> used = new HashSet<>();
        int stopsMade = 0;
        for (int k : pick) {
            if (used.contains(k)) continue;
            List<Integer> burst = null;
            if (!light && stopsMade < 2 && !media.get(k).clip) for (List<Integer> b : bursts) if (b.contains(k)) { burst = b; break; }
            if (burst != null) {
                int n = Math.min(16, burst.size());
                int[] s = new int[n + 1];
                s[0] = MovieSense.STOP;
                for (int j = 0; j < n; j++) s[j + 1] = burst.get((int) ((long) j * burst.size() / n));
                used.addAll(burst);
                slots.add(s);
                stopsMade++;
            } else { slots.add(new int[]{-1, k}); used.add(k); }
        }
        if (!light && T.grid && slots.size() >= 10) {
            List<Integer> scores = new ArrayList<>();
            for (int[] s : slots) if (s[0] == -1 && !media.get(s[1]).clip) scores.add(media.get(s[1]).score);
            scores.sort(null);
            int median = scores.isEmpty() ? 0 : scores.get(scores.size() / 2);
            int grids = 0;
            for (int i = 0; i + 2 < slots.size() && grids < 2; i++) {
                int run = 0;
                while (i + run < slots.size() && run < 4) {
                    int[] s = slots.get(i + run);
                    if (s[0] != -1 || media.get(s[1]).clip || media.get(s[1]).score > median) break;
                    if (run > 0 && Math.abs(media.get(s[1]).at - media.get(slots.get(i)[1]).at) > 15 * 60_000L) break;
                    run++;
                }
                if (run >= 3) {
                    int[] g = new int[run + 1];
                    g[0] = MovieSense.GRID;
                    for (int j = 0; j < run; j++) g[j + 1] = slots.get(i + j)[1];
                    for (int j = 0; j < run; j++) slots.remove(i);
                    slots.add(i, g);
                    grids++;
                }
            }
        }

        // 7) the project
        MovieSense.Project pj = new MovieSense.Project();
        pj.id = "a" + now;
        pj.created = now;
        pj.template = T.id;
        pj.theme = T.theme;
        pj.aspect = a.reel ? "9:16" : "16:9";
        pj.follow = true;
        pj.letterbox = T.letterbox && !a.reel;
        pj.kinetic = T.kinetic;
        pj.match = true;
        pj.privacy = a.privacy;
        pj.autoLight = true;
        Set<Integer> depthSet = new HashSet<>();
        if (!light && ("memory".equals(T.id) || "vlog".equals(T.id))) {
            if (DepthMap.ready(c)) {
                List<Integer> ph = new ArrayList<>();
                for (int[] s : slots) if (s[0] == -1 && !media.get(s[1]).clip) ph.add(s[1]);
                ph.sort((x, y) -> media.get(y).score - media.get(x).score);
                for (int j = 0; j < Math.min(2, ph.size()); j++) depthSet.add(ph.get(j));
            } else res.notes.add("🎞️ 3D ఫోటో కదలిక కోసం డెప్త్ మోడల్ ఇంకా ఫోన్‌లో లేదు (🎞️ 3D ఫోటో స్క్రీన్‌లో మీ OK తో డౌన్‌లోడ్ అవుతుంది).");
        }
        int ramps = 0;
        for (int[] s : slots) {
            MovieSense.Item it = new MovieSense.Item();
            if (s[0] == -1) {
                Cand cd = cands.get(s[1]);
                AutoSense.Media m = media.get(s[1]);
                it.uri = cd.uri.toString();
                it.takenAt = cd.at;
                it.wide = cd.w >= cd.h;
                if (cd.clip) {
                    it.kind = MovieSense.CLIP;
                    it.durMs = cd.durMs;
                    it.inMs = m.bestIn;
                    it.outMs = m.bestOut > m.bestIn ? m.bestOut : Math.min(cd.durMs, 4000);
                    Float sh = shakeOf.get(s[1]);
                    it.steady = sh != null && sh > 1.2f;
                    if (T.ramp && m.curve != null && ramps < 3) {
                        List<float[]> r = AutoSense.ramp(m.curve, m.curveRate, it.inMs, it.outMs);
                        if (r != null) { it.ramp.addAll(r); ramps++; }
                    }
                } else {
                    it.kind = MovieSense.PHOTO;
                    it.depth = depthSet.contains(s[1]);
                    if (a.reel && !light) try { Bitmap b = StudioRender.decode(c, cd.uri, 300_000L); it.focusX = MovieLook.focusX(b); b.recycle(); } catch (Exception ignored) {}
                }
            } else if (s[0] == MovieSense.STOP) {
                it.kind = MovieSense.STOP;
                Cand first = cands.get(s[1]);
                it.uri = first.uri.toString();
                it.takenAt = first.at;
                it.wide = first.w >= first.h;
                for (int j = 1; j < s.length; j++) it.parts.add(cands.get(s[j]).uri.toString());
            } else {
                it.kind = MovieSense.GRID;
                Cand first = cands.get(s[1]);
                it.uri = first.uri.toString();
                it.takenAt = first.at;
                for (int j = 1; j < s.length; j++) {
                    MovieSense.Item t = new MovieSense.Item();
                    t.kind = MovieSense.PHOTO;
                    t.uri = cands.get(s[j]).uri.toString();
                    it.parts.add(MovieSense.tileOf(t));
                }
            }
            if (it.kind == MovieSense.PHOTO || it.kind == MovieSense.GRID) it.photoSec = photoSec;
            pj.items.add(it);
        }

        // 8) the trip's cards (6, 13), or a recap's numbers (26)
        int nPhotos = 0, nClips = 0;
        for (MovieSense.Item it : pj.items) if (it.kind == MovieSense.CLIP) nClips++; else nPhotos++;
        String title = title(a, trip, person, festival, from);
        pj.title = title;
        pj.end = endLine(from, to);
        if (!light && trip != null) {
            String tf = trip.optString("from"), tt = trip.optString("to", trip.optString("dest"));
            List<double[]> line = MapMath.decode(trip.optString("line"));
            if (line.size() >= 2) {
                MovieSense.Item map = card(MovieSense.MAP, new JSONObject().put("title", "🗺️ " + (tf.isEmpty() || tt.isEmpty() ? title : tf + " → " + tt))
                        .put("line", trip.optString("line")).put("from", tf).put("to", tt).put("km", trip.optDouble("km", 0)));
                pj.items.add(Math.min(1, pj.items.size()), map);
            }
            JSONArray stops = trip.optJSONArray("stops");
            List<String[]> rows = AutoSense.statsRows(trip.optDouble("km", 0), trip.optLong("minutes"), trip.optInt("max_kmh"), stops == null ? 0 : stops.length(), nPhotos, nClips);
            pj.items.add(card(MovieSense.STATS, new JSONObject().put("title", "📊 " + (a.dayText.isEmpty() ? title : a.dayText)).put("rows", rows(rows))));
            if (T.dash && trip.optJSONArray("ts") != null) { // 14 · speed + route over the clips
                pj.dash = true;
                pj.trip = new JSONObject().put("line", trip.optString("line")).put("start", trip.optLong("start")).put("end", trip.optLong("end"))
                        .put("ts", trip.optJSONArray("ts")).put("kmh", trip.optJSONArray("kmh")).toString();
            } else if (T.dash) res.notes.add("🏍️ ఈ ట్రిప్‌కి వేగం లెక్కలు లేవు (కొత్త ట్రిప్‌లకు ఉంటాయి): డాష్ బోర్డ్ లేకుండా చేశాను.");
            // the place's name where he arrived
            String to2 = tt;
            if (!to2.isEmpty()) for (MovieSense.Item it : pj.items)
                if (it.kind <= MovieSense.CLIP && it.takenAt >= trip.optLong("end") && it.caption.isEmpty()) { it.caption = to2; break; }
        } else if (!light && a.recap != AutoSense.RECAP_NONE) {
            Set<Long> dayset = new HashSet<>();
            for (Cand cd : cands) dayset.add(dayStart(cd.at));
            double km = 0;
            JSONArray all = TripLog.all(c);
            int trips = 0;
            for (int i = 0; i < all.length(); i++) {
                JSONObject t = all.optJSONObject(i);
                if (t != null && t.optLong("start") >= from && t.optLong("start") < to) { km += t.optDouble("km", 0); trips++; }
            }
            List<String[]> rows = new ArrayList<>();
            rows.add(new String[]{String.valueOf(cands.size()), "ఫోటోలు / వీడియోలు"});
            rows.add(new String[]{String.valueOf(dayset.size()), "రోజుల్లో తీశారు"});
            if (trips > 0) { rows.add(new String[]{String.valueOf(trips), "ప్రయాణాలు"}); rows.add(new String[]{AutoSense.trim1(Math.round(km)), "కిలోమీటర్లు"}); }
            pj.items.add(card(MovieSense.STATS, new JSONObject().put("title", "📊 " + a.dayText).put("rows", rows(rows))));
        }
        // a day's name on its first shot (more than one day)
        if (to - from > DAY && a.recap == AutoSense.RECAP_NONE) {
            long lastDay = -1;
            int dayNo = 0;
            for (MovieSense.Item it : pj.items) {
                if (it.kind > MovieSense.CLIP && it.kind != MovieSense.GRID && it.kind != MovieSense.STOP) continue;
                long d = dayStart(it.takenAt);
                if (d != lastDay) { dayNo++; lastDay = d; if (it.caption.isEmpty()) it.caption = dayNo + "వ రోజు · " + AutoSense.dateText(d); }
            }
        }
        if (festival != null) {
            for (int i = pj.items.size() - 1; i >= 0; i--) {
                MovieSense.Item it = pj.items.get(i);
                if (it.kind == MovieSense.PHOTO && it.caption.isEmpty()) { it.caption = festival + " శుభాకాంక్షలు"; break; }
            }
        }

        // 9) lengths (4), the music (1, 19) and its beats (2)
        Map<String, Object> fitted = fitLengths(pj, a.targetMs);
        if (fitted.containsKey("dropped")) res.notes.add("✂️ " + fitted.get("dropped") + " తక్కువ మంచివి తీసేశాను (" + a.lengthText + " లో పట్టేలా).");
        short[] song = null;
        if (light) { /* (A: no music) */ }
        else if (!o.music.isEmpty()) {
            pj.music = o.music;
            pj.musicName = o.musicName;
            try { song = AudioPcm.decode(c, Uri.parse(o.music), 0, (a.targetMs + 15_000) * 1000L, stop); } catch (Exception ignored) {}
            if (pr.stop()) throw new InterruptedException();
            if (song == null || song.length == 0) { res.notes.add("🎵 మీ పాట ఫోన్ చదవలేకపోయింది: Jarvis సొంత మ్యూజిక్ పెట్టాను."); pj.music = ""; pj.musicName = ""; }
        }
        if (pj.music.isEmpty() && !light) {
            pj.gen = o.mood.isEmpty() ? T.mood : o.mood;
            song = AutoSense.music(pj.gen, a.targetMs + 15_000, pj.created);
        }
        long[] beats = song == null ? new long[0] : AutoSense.beats(song, MovieSense.RATE);
        if (beats.length >= 4) {
            pj.beats = beats;
            if (!"memory".equals(T.id)) { pj.cuts = true; snapToBeats(pj); }
        }

        // 10) narration (12): Jarvis's own lines (₹0), the phone's voice (₹0) or his voice company (cost said first on the screen)
        if (a.narrate && !light) {
            pr.at("🎙️ కథనం తయారు చేస్తున్నాను…");
            double km = trip == null ? 0 : trip.optDouble("km", 0);
            JSONArray st = trip == null ? null : trip.optJSONArray("stops");
            List<String> lines = AutoSense.narration(title, a.dayText, trip == null ? "" : trip.optString("from"), trip == null ? "" : trip.optString("to", trip.optString("dest")),
                    km, trip == null ? 0 : trip.optLong("minutes"), trip == null ? 0 : trip.optInt("max_kmh"), st == null ? 0 : st.length());
            String text = String.join(" ", lines);
            try {
                File f = voice(c, p, text, o.narrCloud, pj.id);
                pj.narr = f.getAbsolutePath();
                pj.narrText = text;
            } catch (Exception e) { res.notes.add("🎙️ కథనం గొంతు రాలేదు (" + PhotoAi.why(e) + "): కథనం లేకుండా చేశాను. ఎడిటర్‌లో మళ్ళీ ప్రయత్నించొచ్చు."); }
        }

        res.proj = pj;
        // A) 📤 only the picks, for another editor
        if (light) {
            for (MovieSense.Item it : pj.items) {
                if (it.kind != MovieSense.PHOTO && it.kind != MovieSense.CLIP) continue;
                Uri u = Uri.parse(it.uri);
                String m = null;
                try { m = c.getContentResolver().getType(u); } catch (Exception ignored) {}
                res.handUris.add(u);
                res.handMimes.add(m != null ? m : it.kind == MovieSense.CLIP ? "video/mp4" : "image/jpeg");
            }
            return res;
        }
        // 11) saved, then made
        save(c, pj);
        if (!"kit".equals(o.mode) || o.kitVideo) {
            MovieMaker.Result made = MovieMaker.make(c, pj, false, pr);
            res.video = made.uri;
            sp(c).edit().putString("last_project", pj.id).putString("last_video", made.uri == null ? "" : made.uri.toString()).putLong("last_at", System.currentTimeMillis()).apply();
        }
        // B) 📦 the edit kit
        if ("kit".equals(o.mode)) res.kit = EditKit.make(c, pj, pr);

        // 12) the full pack (27)
        if (a.pack) {
            try { pack(c, pj, cands, media, res, pr); }
            catch (InterruptedException e) { throw e; }
            catch (Throwable e) { res.notes.add("📦 ప్యాక్ పూర్తి కాలేదు: " + (e instanceof Exception ? PhotoAi.why((Exception) e) : "ఫోన్ మెమరీ సరిపోలేదు")); }
        }
        return res;
    }

    private static boolean isHdr(Context c, Uri u) {
        try { return new VideoIn(c, u).hdr; } catch (Exception e) { return false; }
    }

    private static void middle(AutoSense.Media m, long dur, long win) {
        long w = Math.min(dur, win);
        m.bestIn = Math.max(0, dur / 2 - w / 2);
        m.bestOut = Math.min(dur, m.bestIn + w);
        m.score = 55;
    }

    private static MovieSense.Item card(int kind, JSONObject info) {
        MovieSense.Item it = new MovieSense.Item();
        it.kind = kind;
        it.info = info.toString();
        it.uri = "card:" + kind;
        return it;
    }

    private static JSONArray rows(List<String[]> rows) {
        JSONArray a = new JSONArray();
        for (String[] r : rows) a.put(new JSONArray().put(r[0]).put(r[1]));
        return a;
    }

    static long dayStart(long at) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(at);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    private static List<Cand> thin(List<Cand> in, int max) {
        List<Cand> out = new ArrayList<>();
        for (int i = 0; i < max; i++) out.add(in.get((int) ((long) i * in.size() / max)));
        return out;
    }

    /** The Telugu title. */
    static String title(AutoSense.Ask a, JSONObject trip, String person, String festival, long from) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(from);
        if (a.recap == AutoSense.RECAP_YEAR) return c.get(Calendar.YEAR) + " రీక్యాప్";
        if (a.recap == AutoSense.RECAP_MONTH) return AutoSense.MONTHS[c.get(Calendar.MONTH)] + " " + c.get(Calendar.YEAR) + " రీక్యాప్";
        if (a.recap == AutoSense.RECAP_WEEK) return "ఈ వారం జ్ఞాపకాలు";
        if (person != null) return person + " జ్ఞాపకాలు";
        if (festival != null) return festival + " " + c.get(Calendar.YEAR);
        if (trip != null) {
            String to = trip.optString("to", trip.optString("dest"));
            if (!a.rest.isEmpty()) return a.rest + " ట్రిప్";
            if (!to.isEmpty()) return to + " ట్రిప్";
            return AutoSense.dateText(from) + " ప్రయాణం";
        }
        if (!a.rest.isEmpty()) return a.rest + " · " + AutoSense.dateText(from);
        return AutoSense.dateText(from) + " జ్ఞాపకాలు";
    }

    private static String endLine(long from, long to) {
        Calendar a = Calendar.getInstance(), b = Calendar.getInstance();
        a.setTimeInMillis(from);
        b.setTimeInMillis(Math.max(from, Math.min(to, System.currentTimeMillis()) - 1));
        String y = String.valueOf(b.get(Calendar.YEAR));
        if (dayStart(from) == dayStart(b.getTimeInMillis())) return AutoSense.dateText(from) + " " + y;
        return AutoSense.dateText(from) + " – " + AutoSense.dateText(b.getTimeInMillis()) + " " + y;
    }

    /** A big festival on one of these days (its name), else null. */
    static String festival(Context c, long from, long to) {
        try {
            for (long d = dayStart(from); d < to && d < from + 4 * DAY; d += DAY) {
                java.time.LocalDate ld = java.time.Instant.ofEpochMilli(d + 12 * 3_600_000L).atZone(java.time.ZoneId.systemDefault()).toLocalDate();
                for (Holidays.Day h : Holidays.on(c, ld)) if (Holidays.major(h.name)) return h.name;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    // ================================================================ finding

    /** Photos and clips taken in [from, to) (not screenshots / statuses / Jarvis's own videos and edits), in the order taken. */
    static List<Cand> query(Context c, long from, long to, int max) {
        List<Cand> out = new ArrayList<>();
        StringBuilder sel = new StringBuilder(MediaStore.MediaColumns.DATE_TAKEN + " >= ? AND " + MediaStore.MediaColumns.DATE_TAKEN + " < ?");
        List<String> args = new ArrayList<>();
        args.add(String.valueOf(from));
        args.add(String.valueOf(to));
        if (Build.VERSION.SDK_INT >= 29) {
            for (String no : new String[]{"%Screenshots%", "%Screen recordings%", "%ScreenRecord%", "Movies/Jarvis%", "Pictures/Jarvis%", "%.Statuses%", "%Sticker%"}) {
                sel.append(" AND ").append(MediaStore.MediaColumns.RELATIVE_PATH).append(" NOT LIKE ?");
                args.add(no);
            }
        }
        String[] av = args.toArray(new String[0]);
        for (int pass = 0; pass < 2; pass++) {
            boolean clip = pass == 1;
            Uri base = clip ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL);
            String[] cols = clip ? new String[]{MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT,
                    MediaStore.MediaColumns.ORIENTATION, MediaStore.MediaColumns.DURATION}
                    : new String[]{MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT, MediaStore.MediaColumns.ORIENTATION};
            try (Cursor cu = c.getContentResolver().query(base, cols, sel.toString(), av, MediaStore.MediaColumns.DATE_TAKEN + " ASC")) {
                if (cu != null) while (cu.moveToNext() && out.size() < max * 2) {
                    Cand cd = new Cand();
                    cd.uri = ContentUris.withAppendedId(base, cu.getLong(0));
                    cd.clip = clip;
                    cd.at = cu.getLong(1);
                    int w = cu.getInt(2), h = cu.getInt(3), ori = cu.isNull(4) ? 0 : cu.getInt(4);
                    if (ori % 180 != 0) { int x = w; w = h; h = x; }
                    cd.w = w;
                    cd.h = h;
                    cd.durMs = clip ? cu.getLong(5) : 0;
                    if (clip && cd.durMs < 800) continue;
                    out.add(cd);
                }
            } catch (Exception ignored) {}
        }
        out.sort((x, y) -> Long.compare(x.at, y.at));
        return out.size() > max ? thin(out, max) : out;
    }

    /** A place name → {lat, lon} (the phone's own lookup), null when not found / offline. */
    static double[] geocode(Context c, String name) {
        try {
            List<android.location.Address> as = new android.location.Geocoder(c, new Locale("te", "IN")).getFromLocationName(name, 1);
            if (as == null || as.isEmpty()) as = new android.location.Geocoder(c, Locale.ENGLISH).getFromLocationName(name + ", India", 1);
            if (as != null && !as.isEmpty() && as.get(0).hasLatitude()) return new double[]{as.get(0).getLatitude(), as.get(0).getLongitude()};
        } catch (Exception ignored) {}
        return null;
    }

    /** The trip of the days asked (or, without days, the latest one to the place he named). */
    static JSONObject findTrip(Context c, AutoSense.Ask a, double[] place) {
        JSONArray all = TripLog.all(c);
        String want = a.rest.trim().toLowerCase(Locale.ROOT);
        JSONObject best = null;
        double bestScore = -1;
        for (int i = 0; i < all.length(); i++) {
            JSONObject t = all.optJSONObject(i);
            if (t == null) continue;
            long s = t.optLong("start"), e = t.optLong("end");
            boolean inDays = a.hasDate && s < a.to && e >= a.from;
            boolean named = false;
            if (!want.isEmpty()) {
                for (String k : new String[]{"from", "to", "dest"}) { String v = t.optString(k).toLowerCase(Locale.ROOT); if (!v.isEmpty() && (v.contains(want) || want.contains(v))) named = true; }
                if (!named && place != null) {
                    List<double[]> line = MapMath.decode(t.optString("line"));
                    if (!line.isEmpty()) { double[] end = line.get(line.size() - 1); named = AutoSense.km(end[0], end[1], place[0], place[1]) <= 30; }
                }
            }
            if (a.hasDate && !inDays) continue;
            if (!a.hasDate && !named) continue;
            if (a.hasDate && !want.isEmpty() && !named && place != null) continue; // (he named another place)
            double score = (named ? 1e6 : 0) + (a.hasDate ? t.optDouble("km", 0) : s / 1e7);
            if (score > bestScore) { bestScore = score; best = t; }
        }
        return best;
    }

    /** A photo's / clip's place from its own data (needs his "photo location" permission), null when none. */
    static double[] latLon(Context c, Cand cd) {
        try {
            Uri u = Build.VERSION.SDK_INT >= 29 ? MediaStore.setRequireOriginal(cd.uri) : cd.uri;
            if (!cd.clip) {
                try (InputStream in = c.getContentResolver().openInputStream(u)) {
                    if (in == null) return null;
                    float[] ll = new float[2];
                    return new android.media.ExifInterface(in).getLatLong(ll) ? new double[]{ll[0], ll[1]} : null;
                }
            }
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try {
                r.setDataSource(c, u);
                String loc = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION); // "+17.3850+078.4867/"
                if (loc == null) return null;
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("([+-]\\d+\\.\\d+)([+-]\\d+\\.\\d+)").matcher(loc);
                return m.find() ? new double[]{Double.parseDouble(m.group(1)), Double.parseDouble(m.group(2))} : null;
            } finally { try { r.release(); } catch (Exception ignored) {} }
        } catch (Exception e) { return null; }
    }

    /** Loudness per sample (rate a second) over the first ms of a clip. */
    static float[] loudness(Context c, Uri u, long ms, float rate, int n, VideoIn.Stop stop) {
        float[] out = new float[n];
        try {
            short[] s = AudioPcm.decode(c, u, 0, ms * 1000, stop);
            if (s == null) return out;
            int per = Math.max(1, Math.round(MovieSense.RATE / rate));
            for (int i = 0; i < n; i++) {
                int a0 = i * per, a1 = Math.min(s.length / 2, a0 + per);
                double sum = 0;
                for (int f = a0; f < a1; f++) { int v = (s[2 * f] + s[2 * f + 1]) / 2; sum += (double) v * v; }
                out[i] = a1 > a0 ? (float) Math.sqrt(sum / (a1 - a0)) : 0;
            }
        } catch (Exception ignored) {}
        return out;
    }

    // ================================================================ lengths and beats

    /** Can this item's length change? (photos, grids, plain clips; not cards, ramps, stop-motion) — its upper limit, 0 = fixed. */
    private static long cap(MovieSense.Item it) {
        if (it.kind == MovieSense.PHOTO || it.kind == MovieSense.GRID) return 5000;
        if (it.kind == MovieSense.CLIP && it.ramp.isEmpty() && it.cine == null) return Math.max(1500, Math.min(8000, it.durMs - it.inMs));
        return 0;
    }

    private static void setLen(MovieSense.Item it, long len) {
        if (it.kind == MovieSense.PHOTO || it.kind == MovieSense.GRID) it.photoSec = len / 1000f;
        else if (it.kind == MovieSense.CLIP && it.ramp.isEmpty() && it.cine == null) {
            long want = Math.min(it.durMs, len);
            if (it.inMs + want > it.durMs) it.inMs = Math.max(0, it.durMs - want);
            it.outMs = it.inMs + want;
        }
    }

    /** 4 · Lengths fitted to about targetMs; the weakest photos dropped when even the shortest are too long. */
    static Map<String, Object> fitLengths(MovieSense.Project pj, long targetMs) {
        Map<String, Object> out = new HashMap<>();
        MovieSense.Theme th = MovieSense.theme(pj.theme);
        int dropped = 0;
        for (int round = 0; round < 40; round++) {
            int n = pj.items.size();
            long[] lens = new long[n], maxs = new long[n];
            boolean[] clip = new boolean[n];
            long fixed = 0, flex = 0;
            for (int i = 0; i < n; i++) {
                MovieSense.Item it = pj.items.get(i);
                lens[i] = MovieSense.itemMs(it, th);
                long cp = cap(it);
                clip[i] = it.kind != MovieSense.PHOTO && it.kind != MovieSense.GRID;
                maxs[i] = cp == 0 ? lens[i] : cp;
                if (cp == 0) fixed += lens[i]; else flex += lens[i];
            }
            long[] f = AutoSense.fit(lens, clip, maxs, targetMs);
            long sum = 0;
            for (int i = 0; i < n; i++) { if (cap(pj.items.get(i)) > 0) setLen(pj.items.get(i), f[i]); sum += cap(pj.items.get(i)) > 0 ? f[i] : lens[i]; }
            if (sum <= targetMs * 1.15 || n <= 3) break;
            // too many: the weakest photo out (never a card / the first / the last)
            int drop = -1;
            for (int i = n - 2; i >= 1; i--) if (pj.items.get(i).kind == MovieSense.PHOTO && pj.items.get(i).caption.isEmpty()) { drop = i; break; }
            if (drop < 0) for (int i = n - 2; i >= 1; i--) if (pj.items.get(i).kind <= MovieSense.CLIP) { drop = i; break; }
            if (drop < 0) break;
            pj.items.remove(drop);
            dropped++;
            if (fixed > targetMs && flex == 0) break;
        }
        if (dropped > 0) out.put("dropped", dropped);
        return out;
    }

    /** 2 · Every cut moved to the nearest beat (straight cuts). */
    static void snapToBeats(MovieSense.Project pj) {
        if (pj.beats == null || pj.beats.length < 2) return;
        MovieSense.Theme th = MovieSense.theme(pj.theme);
        int n = pj.items.size();
        long[] lens = new long[n], caps = new long[n];
        for (int i = 0; i < n; i++) { lens[i] = MovieSense.itemMs(pj.items.get(i), th); caps[i] = cap(pj.items.get(i)); }
        long[] b = AutoSense.onBeats(lens, caps, pj.beats, 900, 1.6f);
        for (int i = 0; i < n; i++) if (caps[i] > 0) setLen(pj.items.get(i), b[i]);
    }

    // ================================================================ 🎙️ the narration's voice

    /** The narration as a WAV file: the phone's own voice (₹0), or his voice company's (his tap, cost said first). */
    static File voice(Context c, Prefs p, String text, boolean cloud, String id) throws Exception {
        File f = new File(dir(c), id + "_narr.wav");
        if (!cloud) { phoneVoice(c, p, text, f); return f; }
        CloudVoice cv = CloudVoice.of(p);
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        if (cv != null) {
            if (!cv.ready()) throw new IllegalStateException("గొంతు కీ లేదు (Settings)");
            for (String piece : CloudVoice.pieces(text, CloudVoice.PIECE, CloudVoice.PIECE)) { byte[] b = cv.say(piece); all.write(b, 0, b.length); }
        } else all.write(openAiVoice(p, text));
        byte[] pcm = all.toByteArray();
        try (OutputStream o = new FileOutputStream(f)) { o.write(wavHeader(pcm.length, 24000)); o.write(pcm); }
        return f;
    }

    /** OpenAI's natural voice (his model and voice) as 24 kHz sound. */
    private static byte[] openAiVoice(Prefs p, String text) throws Exception {
        String key = p.openAiKey().trim();
        if (key.isEmpty()) throw new IllegalStateException("OpenAI కీ లేదు (Settings)");
        String model = p.ttsModel();
        JSONObject body = new JSONObject().put("model", model).put("voice", p.naturalVoiceName()).put("input", text).put("response_format", "pcm");
        if (!model.toLowerCase(Locale.ROOT).startsWith("tts-1")) body.put("instructions", NaturalVoice.STYLE);
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection con = (HttpURLConnection) new URL("https://api.openai.com/v1/audio/speech").openConnection();
        try {
            con.setRequestMethod("POST");
            con.setConnectTimeout(15000);
            con.setReadTimeout(60000);
            con.setDoOutput(true);
            con.setRequestProperty("Authorization", "Bearer " + key);
            con.setRequestProperty("Content-Type", "application/json");
            con.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream o = con.getOutputStream()) { o.write(bytes); }
            int st = con.getResponseCode();
            if (st >= 400) {
                String err = "";
                try (InputStream es = con.getErrorStream()) { if (es != null) { byte[] b = new byte[400]; int n = es.read(b); if (n > 0) err = new String(b, 0, n, StandardCharsets.UTF_8); } }
                throw new Http.ApiError(st, err);
            }
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (InputStream in = con.getInputStream()) { byte[] buf = new byte[16384]; int n; while ((n = in.read(buf)) > 0) bo.write(buf, 0, n); }
            return bo.toByteArray();
        } finally { con.disconnect(); }
    }

    /** The phone's own Telugu voice, made into a file (₹0). */
    private static void phoneVoice(Context c, Prefs p, String text, File f) throws Exception {
        CountDownLatch ready = new CountDownLatch(1);
        final TextToSpeech[] tts = {null};
        final boolean[] ok = {false};
        Handler main = new Handler(Looper.getMainLooper());
        main.post(() -> tts[0] = new TextToSpeech(c.getApplicationContext(), st -> { ok[0] = st == TextToSpeech.SUCCESS; ready.countDown(); }));
        try {
            if (!ready.await(10, TimeUnit.SECONDS) || !ok[0] || tts[0] == null) throw new IllegalStateException("ఫోన్ గొంతు (Text-to-speech) స్పందించలేదు");
            CountDownLatch done = new CountDownLatch(1);
            final boolean[] fine = {false};
            tts[0].setLanguage(Locale.forLanguageTag("te-IN"));
            tts[0].setSpeechRate(Math.max(0.7f, Math.min(1.2f, p.speechRate())));
            tts[0].setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) {}
                @Override public void onDone(String id) { fine[0] = true; done.countDown(); }
                @Override public void onError(String id) { done.countDown(); }
            });
            if (tts[0].synthesizeToFile(text, null, f, "narr") != TextToSpeech.SUCCESS) throw new IllegalStateException("ఫోన్ గొంతు ఫైల్ తయారు కాలేదు");
            if (!done.await(60, TimeUnit.SECONDS) || !fine[0] || f.length() < 1000) throw new IllegalStateException("ఫోన్ గొంతు ఫైల్ తయారు కాలేదు");
        } finally {
            final TextToSpeech t = tts[0];
            if (t != null) main.post(t::shutdown);
        }
    }

    static byte[] wavHeader(int dataLen, int rate) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(44);
        o.write('R'); o.write('I'); o.write('F'); o.write('F'); le(o, 36 + dataLen);
        o.write('W'); o.write('A'); o.write('V'); o.write('E'); o.write('f'); o.write('m'); o.write('t'); o.write(' ');
        le(o, 16); le2(o, 1); le2(o, 1); le(o, rate); le(o, rate * 2); le2(o, 2); le2(o, 16);
        o.write('d'); o.write('a'); o.write('t'); o.write('a'); le(o, dataLen);
        return o.toByteArray();
    }

    private static void le(ByteArrayOutputStream o, int v) { for (int i = 0; i < 4; i++) o.write((v >> (8 * i)) & 0xFF); }

    private static void le2(ByteArrayOutputStream o, int v) { o.write(v & 0xFF); o.write((v >> 8) & 0xFF); }

    /** Roughly what a cloud narration costs (₹), for the line shown before he taps. */
    static double narrRupees(Prefs p, int chars) {
        CloudVoice cv = CloudVoice.of(p);
        double perChar = cv == null ? 0.002 : CloudVoice.GEMINI.equals(cv.provider) ? 0.0012 : 0.003;
        return Math.max(0.1, chars * perChar);
    }

    // ================================================================ projects on the phone

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "movies");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    static void save(Context c, MovieSense.Project pj) {
        if (pj.id.isEmpty()) pj.id = "m" + System.currentTimeMillis();
        if (pj.created == 0) pj.created = System.currentTimeMillis();
        File f = new File(dir(c), pj.id + ".json"), tmp = new File(dir(c), pj.id + ".json.part");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(MovieSense.pack(pj).toString().getBytes(StandardCharsets.UTF_8)); } catch (Exception e) { return; }
        //noinspection ResultOfMethodCallIgnored
        tmp.renameTo(f);
    }

    static MovieSense.Project load(Context c, String id) {
        try { return MovieSense.unpack(new JSONObject(new String(java.nio.file.Files.readAllBytes(new File(dir(c), id + ".json").toPath()), StandardCharsets.UTF_8))); }
        catch (Exception e) { return null; }
    }

    // ================================================================ ✍️ subtitles from speech (9) — his tap, cost first

    /** Rupees a minute of speech, roughly, for his ears company. */
    static double earsPerMinute(Prefs p) {
        String m = Ears.mode(p);
        return "gemini".equals(m) ? 0.2 : "sarvam".equals(m) ? 0.5 : 0.6;
    }

    /** Seconds of clip sound that could go (the most it costs). */
    static long speechSecs(MovieSense.Project pj) {
        long ms = 0;
        for (MovieSense.Item it : pj.items) if (it.kind == MovieSense.CLIP && it.ramp.isEmpty() && it.cine == null) ms += it.outMs - it.inMs;
        return ms / 1000;
    }

    /** Words said in the clips → subtitles (pieces of about 6 s with voice; quiet pieces never go). Returns {pieces with words, seconds sent}. */
    static int[] subtitles(Context c, Prefs p, MovieSense.Project pj, MovieMaker.Progress pr) throws Exception {
        int made = 0, sentMs = 0;
        int k = 0;
        for (MovieSense.Item it : pj.items) {
            k++;
            if (it.kind != MovieSense.CLIP || !it.ramp.isEmpty() || it.cine != null) continue;
            if (pr.stop()) throw new InterruptedException();
            pr.at("✍️ క్లిప్ " + k + " మాటలు వింటున్నాను…");
            short[] s = AudioPcm.decode(c, Uri.parse(it.uri), it.inMs * 1000, it.outMs * 1000, pr::stop);
            it.subs.clear();
            if (s == null || s.length == 0) continue;
            int frames = s.length / 2, piece = MovieSense.RATE * 6;
            for (int f0 = 0; f0 < frames; f0 += piece) {
                if (pr.stop()) throw new InterruptedException();
                int n = Math.min(piece, frames - f0);
                if (n < MovieSense.RATE) break;
                double sum = 0;
                for (int f = f0; f < f0 + n; f++) { int v = (s[2 * f] + s[2 * f + 1]) / 2; sum += (double) v * v; }
                if (Math.sqrt(sum / n) < 600) continue; // (quiet: nothing said)
                byte[] wav = Ears.wavFrom(s, MovieSense.RATE, f0, n);
                sentMs += n * 1000 / MovieSense.RATE;
                String words = Ears.fromWav(c, p, wav);
                if (words.isEmpty()) continue;
                long a = (long) f0 * 1000 / MovieSense.RATE, b = (long) (f0 + n) * 1000 / MovieSense.RATE;
                it.subs.add(a + "|" + b + "|" + words.replace('|', ' ').replace('\n', ' '));
                made++;
            }
        }
        Workshop.spendStudio(c, sentMs / 60_000.0 * earsPerMinute(p), true);
        return new int[]{made, sentMs / 1000};
    }

    // ================================================================ 🤖 the AI director (10) — his tap, cost first

    static final class Direction {
        final List<Integer> order = new ArrayList<>();
        final Set<Integer> drop = new HashSet<>();
        String title = "", mood = "";
        final Map<Integer, String> captions = new LinkedHashMap<>();
        int shown;
    }

    /** The shots (at most 24) as one numbered picture. */
    static Bitmap sheet(Context c, MovieSense.Project pj, int max) {
        int n = Math.min(max, pj.items.size()), cols = 6, rows = (n + cols - 1) / cols, t = 200;
        Bitmap out = Bitmap.createBitmap(cols * t, Math.max(1, rows) * t, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        cv.drawColor(Color.BLACK);
        Paint num = new Paint(Paint.ANTI_ALIAS_FLAG);
        num.setColor(Color.WHITE);
        num.setTextSize(34);
        num.setFakeBoldText(true);
        Paint box = new Paint();
        box.setColor(0xCC000000);
        for (int i = 0; i < n; i++) {
            MovieSense.Item it = pj.items.get(i);
            int x = (i % cols) * t, y = (i / cols) * t;
            Bitmap b = null;
            try {
                String u = it.kind == MovieSense.GRID || it.kind == MovieSense.STOP ? (it.parts.isEmpty() ? "" : it.kind == MovieSense.GRID ? MovieSense.tile(it.parts.get(0))[1] : it.parts.get(0)) : it.uri;
                if (it.kind == MovieSense.CLIP) {
                    MediaMetadataRetriever r = new MediaMetadataRetriever();
                    try { r.setDataSource(c, Uri.parse(u)); b = r.getFrameAtTime((it.inMs + (it.outMs - it.inMs) / 2) * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC); }
                    finally { try { r.release(); } catch (Exception ignored) {} }
                } else if (it.kind == MovieSense.PHOTO || it.kind == MovieSense.GRID || it.kind == MovieSense.STOP) b = StudioRender.decode(c, Uri.parse(u), 90_000L);
            } catch (Exception ignored) {}
            if (b != null) {
                float[] s = MovieSense.kenBurns(MovieSense.M_NONE, 0, b.getWidth(), b.getHeight(), t, t);
                cv.drawBitmap(b, new Rect(Math.round(s[0]), Math.round(s[1]), Math.round(s[2]), Math.round(s[3])), new Rect(x + 2, y + 2, x + t - 2, y + t - 2), null);
                b.recycle();
            } else {
                Paint g = new Paint();
                g.setColor(0xFF223344);
                cv.drawRect(x + 2, y + 2, x + t - 2, y + t - 2, g);
                Paint w = new Paint(Paint.ANTI_ALIAS_FLAG);
                w.setColor(Color.WHITE);
                w.setTextSize(26);
                cv.drawText(it.kind == MovieSense.MAP ? "MAP" : it.kind == MovieSense.STATS ? "NUMBERS" : "?", x + 20, y + t / 2f, w);
            }
            String label = String.valueOf(i + 1);
            cv.drawRect(x + 2, y + 2, x + 16 + num.measureText(label), y + 44, box);
            cv.drawText(label, x + 9, y + 36, num);
        }
        return out;
    }

    static Direction director(Context c, Prefs p, MovieSense.Project pj) throws Exception {
        Bitmap sheet = sheet(c, pj, 24);
        int n = Math.min(24, pj.items.size());
        String prompt = "These numbered pictures (1 to " + n + ") are the shots of a home video he is making, in their current order (MAP / NUMBERS are cards Jarvis drew). "
                + "As a calm, skilled video editor: give the best story order, and drop shots that are weak or repeat another. Reply with JSON only, nothing else: "
                + "{\"order\":[the kept shot numbers in the best order], \"drop\":[shot numbers to drop], \"title\":\"a warm Telugu title, 2 to 5 words, Telugu script\", "
                + "\"captions\":{\"shot number\":\"a 2 to 4 word Telugu caption\"} (at most 4), \"mood\":\"happy|calm|energy|festive\"}. "
                + "Do not name, identify or guess who anyone is. No song lyrics, no brand names.";
        String said;
        try { said = PhotoAi.look(p, prompt, sheet); } finally { sheet.recycle(); }
        int a = said.indexOf('{'), b = said.lastIndexOf('}');
        if (a < 0 || b <= a) throw new IllegalStateException("జవాబు అర్థం కాలేదు: " + (said.length() > 120 ? said.substring(0, 120) : said));
        JSONObject j = new JSONObject(said.substring(a, b + 1));
        Direction d = new Direction();
        d.shown = n;
        JSONArray or = j.optJSONArray("order"), dr = j.optJSONArray("drop");
        Set<Integer> seen = new HashSet<>();
        for (int i = 0; or != null && i < or.length(); i++) { int k = or.optInt(i) - 1; if (k >= 0 && k < n && seen.add(k)) d.order.add(k); }
        for (int i = 0; dr != null && i < dr.length(); i++) { int k = dr.optInt(i) - 1; if (k >= 0 && k < n && pj.items.get(k).kind <= MovieSense.CLIP) d.drop.add(k); }
        if (d.drop.size() > n / 2) d.drop.clear(); // (never most of his video)
        d.title = j.optString("title").replace("\"", "").trim();
        if (d.title.length() > 60) d.title = "";
        String mood = j.optString("mood");
        for (String[] m : AutoSense.MOODS) if (m[0].equals(mood)) d.mood = mood;
        JSONObject cs = j.optJSONObject("captions");
        if (cs != null) for (java.util.Iterator<String> it = cs.keys(); it.hasNext() && d.captions.size() < 4; ) {
            String key = it.next();
            try { int k = Integer.parseInt(key.trim()) - 1; String v = cs.optString(key).trim(); if (k >= 0 && k < n && !v.isEmpty() && v.length() <= 40) d.captions.put(k, v); } catch (Exception ignored) {}
        }
        return d;
    }

    /** What the director would change, in plain words. */
    static String describe(Direction d, MovieSense.Project pj) {
        StringBuilder s = new StringBuilder();
        boolean moved = false;
        int pos = 0;
        for (int k : d.order) { if (d.drop.contains(k)) continue; if (k != pos) { moved = true; break; } pos++; }
        if (moved) s.append("• షాట్ల వరుస మారుస్తుంది\n");
        if (!d.drop.isEmpty()) s.append("• ").append(d.drop.size()).append(" షాట్లు తీసేస్తుంది\n");
        if (!d.title.isEmpty()) s.append("• టైటిల్: ").append(d.title).append('\n');
        for (Map.Entry<Integer, String> e : d.captions.entrySet()) s.append("• షాట్ ").append(e.getKey() + 1).append(" మీద: ").append(e.getValue()).append('\n');
        if (!d.mood.isEmpty() && pj.music.isEmpty()) for (String[] m : AutoSense.MOODS) if (m[0].equals(d.mood)) s.append("• మ్యూజిక్: ").append(m[1]).append('\n');
        return s.toString().trim();
    }

    static void apply(MovieSense.Project pj, Direction d) {
        List<MovieSense.Item> head = new ArrayList<>(pj.items.subList(0, d.shown)), tail = new ArrayList<>(pj.items.subList(d.shown, pj.items.size()));
        for (Map.Entry<Integer, String> e : d.captions.entrySet()) head.get(e.getKey()).caption = e.getValue();
        List<MovieSense.Item> out = new ArrayList<>();
        Set<Integer> placed = new HashSet<>();
        for (int k : d.order) if (!d.drop.contains(k) && placed.add(k)) out.add(head.get(k));
        for (int k = 0; k < head.size(); k++) if (!d.drop.contains(k) && placed.add(k)) out.add(head.get(k));
        out.addAll(tail);
        pj.items.clear();
        pj.items.addAll(out);
        if (!d.title.isEmpty()) pj.title = d.title;
        if (!d.mood.isEmpty() && pj.music.isEmpty()) pj.gen = d.mood;
        if (pj.cuts) snapToBeats(pj);
    }

    // ================================================================ 🗣️ edits in plain words (25)

    /** Applies the edits; returns what changed (one line each), empty when nothing could. */
    static List<String> talk(Context c, MovieSense.Project pj, List<String[]> edits) {
        List<String> did = new ArrayList<>();
        MovieSense.Theme th = MovieSense.theme(pj.theme);
        for (String[] e : edits) {
            String what = e[0], v = e[1];
            switch (what) {
                case "shorter_all": fitLengths(pj, Math.max(10_000, MovieSense.totalMs(pj, th) * 3 / 4)); did.add("✂️ మొత్తం చిన్నది చేశాను"); break;
                case "shorter_middle": {
                    int n = pj.items.size();
                    for (int i = n / 3; i < n * 2 / 3; i++) { MovieSense.Item it = pj.items.get(i); if (cap(it) > 0) setLen(it, Math.max(1200, MovieSense.itemMs(it, th) * 6 / 10)); }
                    did.add("✂️ మధ్య భాగం చిన్నది చేశాను");
                    break;
                }
                case "music_vol": try { pj.musicVol = Float.parseFloat(v); did.add(pj.musicVol < 0.6f ? "🔉 పాట మెల్లగా" : "🔊 పాట పెద్దగా"); } catch (Exception ignored) {} break;
                case "music_gen": pj.music = ""; pj.musicName = ""; pj.gen = v; for (String[] m : AutoSense.MOODS) if (m[0].equals(v)) did.add("🎵 మ్యూజిక్: " + m[1]); break;
                case "fit": try { fitLengths(pj, Long.parseLong(v)); did.add("⏱️ " + MovieSense.clock(Long.parseLong(v)) + " కి సరిపెట్టాను"); } catch (Exception ignored) {} break;
                case "beat":
                    if ("off".equals(v)) { pj.cuts = false; did.add("🥁 బీట్ కట్‌లు తీసేశాను"); }
                    else {
                        if (pj.beats.length < 4) pj.beats = beatsOf(c, pj);
                        if (pj.beats.length >= 4) { pj.cuts = true; snapToBeats(pj); did.add("🥁 కట్‌లు బీట్ మీద"); } else did.add("🥁 పాటలో బీట్ దొరకలేదు");
                    }
                    break;
                case "ramp": {
                    int k = 0;
                    for (MovieSense.Item it : pj.items) {
                        if (it.kind != MovieSense.CLIP) continue;
                        if ("off".equals(v)) { it.ramp.clear(); continue; }
                        if (k >= 2 || !it.ramp.isEmpty() || it.outMs - it.inMs < 3000) continue;
                        long mid = (it.inMs + it.outMs) / 2;
                        it.ramp.add(new float[]{it.inMs, mid - 800, 1});
                        it.ramp.add(new float[]{mid - 800, mid + 800, 0.5f});
                        it.ramp.add(new float[]{mid + 800, it.outMs, 1});
                        k++;
                    }
                    did.add("off".equals(v) ? "⏩ స్లో మోషన్ తీసేశాను" : "⏩ " + k + " క్లిప్‌లలో స్లో మోషన్");
                    break;
                }
                case "match": pj.match = true; did.add("🎨 అన్నీ ఒకే లుక్"); break;
                case "kinetic": pj.kinetic = true; did.add("🔤 అక్షరాలు బీట్ మీద ఎగురుతాయి"); break;
                case "privacy": pj.privacy = true; did.add("🙈 తెలియని ముఖాలు బ్లర్"); break;
                case "map": case "stats": did.add(cardFromTrip(c, pj, what)); break;
                case "grid": did.add(gridFirstRun(pj) ? "🔲 3 ఫోటోలు ఒకే తెరపై" : "🔲 పక్కపక్కన 3 ఫోటోలు దొరకలేదు"); break;
                case "depth": {
                    if (!DepthMap.ready(c)) { did.add("🎞️ డెప్త్ మోడల్ ఇంకా లేదు (🎞️ 3D ఫోటో స్క్రీన్‌లో డౌన్‌లోడ్)"); break; }
                    int k = 0;
                    for (MovieSense.Item it : pj.items) if (it.kind == MovieSense.PHOTO && k < 3) { it.depth = true; k++; }
                    did.add("🎞️ " + k + " ఫోటోలకు 3D కదలిక");
                    break;
                }
                case "template": { AutoSense.Template t = AutoSense.template(v); if (t != null) { applyTemplate(c, pj, t); did.add("🎬 స్టైల్: " + t.name); } break; }
                default: break;
            }
        }
        return did;
    }

    /** His words the ₹0 reading didn't know → his brain's edits (his tap, cost said first). */
    static List<String[]> brainEdits(Prefs p, String said) throws Exception {
        String system = "You turn a Telugu / English request about editing a home video into edits. Allowed edits (what, value): shorter_all \"\"; shorter_middle \"\"; "
                + "music_vol 0.2-1.0; music_gen happy|calm|energy|festive; fit <milliseconds 10000-300000>; beat on|off; ramp on|off; match on; kinetic on; privacy on; "
                + "map on; stats on; grid on; depth on; template vlog|bike|festive|memory. Reply with a JSON array of [what, value] pairs only, [] when none fit.";
        String r = Brain.oneShot(p, system, said, null, false);
        int a = r.indexOf('['), b = r.lastIndexOf(']');
        List<String[]> out = new ArrayList<>();
        if (a < 0 || b <= a) return out;
        JSONArray arr = new JSONArray(r.substring(a, b + 1));
        Set<String> ok = new HashSet<>(java.util.Arrays.asList("shorter_all", "shorter_middle", "music_vol", "music_gen", "fit", "beat", "ramp", "match", "kinetic", "privacy",
                "map", "stats", "grid", "depth", "template"));
        for (int i = 0; i < arr.length() && out.size() < 6; i++) {
            JSONArray e = arr.optJSONArray(i);
            if (e != null && e.length() >= 1 && ok.contains(e.optString(0))) out.add(new String[]{e.optString(0), e.optString(1, "")});
        }
        return out;
    }

    static void applyTemplate(Context c, MovieSense.Project pj, AutoSense.Template t) {
        pj.template = t.id;
        pj.theme = t.theme;
        pj.letterbox = t.letterbox && !"9:16".equals(pj.aspect);
        pj.kinetic = t.kinetic;
        if (pj.music.isEmpty()) pj.gen = t.mood;
        for (MovieSense.Item it : pj.items) if (it.kind == MovieSense.PHOTO || it.kind == MovieSense.GRID) it.photoSec = t.photoSec;
        if (pj.beats.length < 4) pj.beats = beatsOf(c, pj);
        pj.cuts = !"memory".equals(t.id) && pj.beats.length >= 4;
        if (pj.cuts) snapToBeats(pj);
    }

    /** The beats of the project's song (his, else the made one). */
    static long[] beatsOf(Context c, MovieSense.Project pj) {
        try {
            long total = MovieSense.totalMs(pj, MovieSense.theme(pj.theme)) + 15_000;
            short[] s = pj.music.isEmpty() ? AutoSense.music(pj.gen.isEmpty() ? "happy" : pj.gen, total, pj.created) : AudioPcm.decode(c, Uri.parse(pj.music), 0, total * 1000L, () -> false);
            return s == null ? new long[0] : AutoSense.beats(s, MovieSense.RATE);
        } catch (Exception e) { return new long[0]; }
    }

    /** 🗺️ / 📊 from the trip of the project's days (when the diary has one). */
    static String cardFromTrip(Context c, MovieSense.Project pj, String what) {
        int kind = "map".equals(what) ? MovieSense.MAP : MovieSense.STATS;
        for (MovieSense.Item it : pj.items) if (it.kind == kind) return kind == MovieSense.MAP ? "🗺️ మ్యాప్ ఇప్పటికే ఉంది" : "📊 లెక్కలు ఇప్పటికే ఉన్నాయి";
        int ph = 0, cl = 0;
        for (MovieSense.Item it : pj.items) if (it.kind == MovieSense.CLIP) cl++; else if (it.kind == MovieSense.PHOTO) ph++;
        JSONObject t = tripOf(c, pj);
        if (t == null) return "🗺️ ఈ ఫోటోల రోజుల్లో ట్రిప్ డైరీలో ప్రయాణం లేదు";
        try {
            String tf = t.optString("from"), tt = t.optString("to", t.optString("dest"));
            if (kind == MovieSense.MAP) {
                pj.items.add(Math.min(1, pj.items.size()), card(MovieSense.MAP, new JSONObject().put("title", "🗺️ " + (tf.isEmpty() || tt.isEmpty() ? pj.title : tf + " → " + tt))
                        .put("line", t.optString("line")).put("from", tf).put("to", tt).put("km", t.optDouble("km", 0))));
                return "🗺️ దారి మ్యాప్ కలిపాను";
            }
            JSONArray st = t.optJSONArray("stops");
            pj.items.add(card(MovieSense.STATS, new JSONObject().put("title", "📊 " + pj.title)
                    .put("rows", rows(AutoSense.statsRows(t.optDouble("km", 0), t.optLong("minutes"), t.optInt("max_kmh"), st == null ? 0 : st.length(), ph, cl)))));
            return "📊 ప్రయాణం లెక్కలు కలిపాను";
        } catch (Exception e) { return "🗺️ కలపలేకపోయాను"; }
    }

    /** The diary's trip on the project's photos' days, or null. */
    static JSONObject tripOf(Context c, MovieSense.Project pj) {
        long a = Long.MAX_VALUE, b = 0;
        for (MovieSense.Item it : pj.items) if (it.takenAt > 0) { a = Math.min(a, it.takenAt); b = Math.max(b, it.takenAt); }
        if (b == 0) return null;
        AutoSense.Ask q = new AutoSense.Ask();
        q.hasDate = true;
        q.from = dayStart(a);
        q.to = dayStart(b) + DAY;
        return findTrip(c, q, null);
    }

    /** 12 · Jarvis's own narration lines for a project (₹0): its title, days and, when the diary has the trip, the numbers. */
    static String narrationFor(Context c, MovieSense.Project pj) {
        JSONObject t = tripOf(c, pj);
        JSONArray st = t == null ? null : t.optJSONArray("stops");
        return String.join(" ", AutoSense.narration(pj.title.isEmpty() ? "మా జ్ఞాపకాలు" : pj.title, pj.end, t == null ? "" : t.optString("from"),
                t == null ? "" : t.optString("to", t.optString("dest")), t == null ? 0 : t.optDouble("km", 0), t == null ? 0 : t.optLong("minutes"),
                t == null ? 0 : t.optInt("max_kmh"), st == null ? 0 : st.length()));
    }

    /** 12 · His brain writes the narration (his tap, cost said first): from the title, days, captions and trip numbers only. */
    static String aiNarration(Context c, Prefs p, MovieSense.Project pj) throws Exception {
        StringBuilder f = new StringBuilder("Title: ").append(pj.title).append("\nDays: ").append(pj.end).append('\n');
        JSONObject t = tripOf(c, pj);
        if (t != null) f.append("Trip: from ").append(t.optString("from")).append(" to ").append(t.optString("to", t.optString("dest"))).append(", ").append(t.optDouble("km", 0))
                .append(" km, ").append(t.optLong("minutes")).append(" minutes, top speed ").append(t.optInt("max_kmh")).append(" km/h\n");
        int k = 0;
        for (MovieSense.Item it : pj.items) if (!it.caption.isEmpty() && k++ < 8) f.append("Caption: ").append(it.caption).append('\n');
        long ms = MovieSense.totalMs(pj, MovieSense.theme(pj.theme));
        String system = "You write a short, warm narration in natural spoken Telugu (Telugu script) for a family's home video. Plain sentences only: no lists, "
                + "no markdown, no emojis, no song lyrics, no brand names, no names of people unless they are in the captions. About " + Math.max(2, Math.min(8, ms / 9000)) + " sentences.";
        String r = Brain.oneShot(p, system, f.toString(), null, false).replaceAll("[*#_`]+", "").trim();
        if (r.isEmpty()) throw new IllegalStateException("జవాబు ఖాళీగా వచ్చింది");
        return r.length() > 900 ? r.substring(0, 900) : r;
    }

    /** About what one short question to his brain costs (₹). */
    static double brainRupees(Prefs p) { return Math.max(0.05, Usage.cost(p.model(), 1500, 0, 400) * Usage.INR); }

    /** An edit in plain words (for "ఇలా మార్చాలా?"). */
    static String editLabel(String[] e) {
        switch (e[0]) {
            case "shorter_all": return "✂️ మొత్తం చిన్నది";
            case "shorter_middle": return "✂️ మధ్య భాగం చిన్నది";
            case "music_vol": return "🔊 పాట శబ్దం " + e[1];
            case "music_gen": return "🎵 Jarvis మ్యూజిక్: " + e[1];
            case "fit": try { return "⏱️ " + MovieSense.clock(Long.parseLong(e[1])) + " కి"; } catch (Exception x) { return "⏱️ నిడివి"; }
            case "beat": return "off".equals(e[1]) ? "🥁 బీట్ కట్‌లు తీసేయి" : "🥁 బీట్ మీద కట్‌లు";
            case "ramp": return "off".equals(e[1]) ? "⏩ స్లో మోషన్ తీసేయి" : "⏩ స్లో మోషన్";
            case "match": return "🎨 ఒకే లుక్";
            case "kinetic": return "🔤 ఎగిరే అక్షరాలు";
            case "privacy": return "🙈 ముఖాలు బ్లర్";
            case "map": return "🗺️ దారి మ్యాప్";
            case "stats": return "📊 లెక్కల కార్డ్";
            case "grid": return "🔲 గ్రిడ్";
            case "depth": return "🎞️ 3D ఫోటోలు";
            case "template": { AutoSense.Template t = AutoSense.template(e[1]); return "🎬 స్టైల్: " + (t == null ? e[1] : t.name); }
            default: return e[0];
        }
    }

    /** 🔲 The first run of 3 photos side by side → one grid. */
    static boolean gridFirstRun(MovieSense.Project pj) {
        for (int i = 0; i + 2 < pj.items.size(); i++) {
            if (pj.items.get(i).kind == MovieSense.PHOTO && pj.items.get(i + 1).kind == MovieSense.PHOTO && pj.items.get(i + 2).kind == MovieSense.PHOTO) {
                MovieSense.Item g = new MovieSense.Item();
                g.kind = MovieSense.GRID;
                g.uri = pj.items.get(i).uri;
                g.takenAt = pj.items.get(i).takenAt;
                g.photoSec = pj.items.get(i).photoSec;
                for (int j = 0; j < 3; j++) g.parts.add(MovieSense.tileOf(pj.items.get(i + j)));
                for (int j = 0; j < 3; j++) pj.items.remove(i);
                pj.items.add(i, g);
                return true;
            }
        }
        return false;
    }

    // ================================================================ 📦 the full pack (27)

    static void pack(Context c, MovieSense.Project pj, List<Cand> cands, List<AutoSense.Media> media, Result res, MovieMaker.Progress pr) throws Exception {
        List<AutoSense.Media> ph = new ArrayList<>();
        for (AutoSense.Media m : media) if (!m.clip && m.score >= 0 && m.sharp >= AutoSense.BLURRY) ph.add(m);
        if (ph.size() < 3) for (AutoSense.Media m : media) if (!m.clip && m.score >= 0 && !ph.contains(m)) ph.add(m);
        // the best 30, no two of the same moment, in the order taken
        ph.sort((x, y) -> y.score - x.score);
        List<AutoSense.Media> keep = new ArrayList<>();
        for (AutoSense.Media m : ph) {
            if (keep.size() >= 30) break;
            boolean twin = false;
            for (AutoSense.Media k : keep) if (Math.abs(k.at - m.at) < 15_000 && AutoSense.alike(k.tiny, m.tiny)) { twin = true; break; }
            if (!twin) keep.add(m);
        }
        keep.sort((x, y) -> Long.compare(x.at, y.at));
        if (keep.isEmpty()) throw new IllegalStateException("ఫోటోలు లేవు");
        String folder = "Jarvis/pack/" + safe(pj.title) + "_" + StudioRender.stamp();
        res.packWhere = "Pictures/" + folder;
        MovieSense.Theme th = MovieSense.theme(pj.theme);
        float[] look = MovieSense.look(th.look);
        float[] ref = null;
        List<Boolean> wide = new ArrayList<>();
        int n = 0;
        for (AutoSense.Media m : keep) {
            if (pr.stop()) throw new InterruptedException();
            n++;
            pr.at("📦 ఫోటోలు ఒకేలా ఎడిట్ చేస్తున్నాను " + n + " / " + keep.size());
            Bitmap b = StudioRender.decode(c, cands.get(m.idx).uri, 6_000_000L);
            int w = b.getWidth(), h = b.getHeight();
            int[] px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);
            StudioFx.Fix fx = StudioFx.autoFix(px, w, h);
            StudioFx.tone(px, w, h, fx.adj, false);
            Bitmap ed = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            ed.setPixels(px, 0, w, 0, 0, w, h);
            b.recycle();
            float[] st = MovieLook.colours(ed);
            float[] mtx = look;
            if (ref == null) ref = st;
            else mtx = MovieSense.concat(look, AutoSense.matchMatrix(new float[]{st[0], st[1], st[2]}, new float[]{st[3], st[4], st[5]},
                    new float[]{ref[0], ref[1], ref[2]}, new float[]{ref[3], ref[4], ref[5]}, 0.6f));
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Paint pt = new Paint(Paint.FILTER_BITMAP_FLAG);
            pt.setColorFilter(new ColorMatrixColorFilter(new ColorMatrix(mtx)));
            new Canvas(out).drawBitmap(ed, 0, 0, pt);
            ed.recycle();
            byte[] jpg = StudioRender.jpeg(out, 92);
            wide.add(w > h);
            out.recycle();
            res.packed.add(StudioRender.save(c, jpg, "Jarvis_pack_" + String.format(Locale.ROOT, "%02d", n) + ".jpg", folder));
        }
        // 📒 the album PDF
        pr.at("📒 ఆల్బమ్ PDF తయారు చేస్తున్నాను…");
        boolean[] wv = new boolean[wide.size()];
        for (int i = 0; i < wv.length; i++) wv[i] = wide.get(i);
        byte[] pdf = album(c, res.packed, wv, pj.title, pj.end, pr);
        if (pdf != null) { Coder.Made mk = Coder.save(c, "Jarvis/print", "Jarvis_album_" + StudioRender.stamp() + ".pdf", "application/pdf", pdf); res.pdf = mk.uri; }
        // 🖼️ the collage
        pr.at("🖼️ కొలాజ్ తయారు చేస్తున్నాను…");
        res.collage = collage(c, res.packed, pj.title, folder);
    }

    private static String safe(String s) {
        String x = s == null ? "" : s.replaceAll("[\\\\/:*?\"<>|\\n\\r]+", " ").trim().replace(' ', '_');
        return x.isEmpty() ? "video" : x.length() > 40 ? x.substring(0, 40) : x;
    }

    private static final int DPI = 200;
    private static final double A4W = 210, A4H = 297;

    /** A printable album (A4): a cover with the title and dates, then the photos. */
    static byte[] album(Context c, List<Uri> us, boolean[] wide, String title, String range, MovieMaker.Progress pr) throws Exception {
        if (us.isEmpty()) return null;
        List<List<float[]>> layout = ExtrasSense.album(wide, "auto");
        int W = JpegPdf.px(A4W, DPI), H = JpegPdf.px(A4H, DPI);
        ByteArrayOutputStream bo = new ByteArrayOutputStream(4 * 1024 * 1024);
        JpegPdf doc = new JpegPdf(bo);
        Bitmap page = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(page);
        Typeface tf = Stickers.font(c);
        try {
            cv.drawColor(0xFFFBF7F0);
            Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
            t.setTypeface(tf);
            t.setColor(0xFF1B2A4A);
            t.setTextAlign(Paint.Align.CENTER);
            float size = JpegPdf.px(16, DPI);
            t.setTextSize(size);
            while (t.measureText(title) > W * 0.86f && size > 40) { size -= 6; t.setTextSize(size); }
            cv.drawText(title, W / 2f, JpegPdf.px(42, DPI), t);
            Paint s = new Paint(Paint.ANTI_ALIAS_FLAG);
            s.setTypeface(tf);
            s.setColor(0xFF7A6A55);
            s.setTextSize(JpegPdf.px(6, DPI));
            s.setTextAlign(Paint.Align.CENTER);
            if (range != null && !range.isEmpty()) cv.drawText(range, W / 2f, JpegPdf.px(54, DPI), s);
            RectF box = new RectF(JpegPdf.px(22, DPI), JpegPdf.px(66, DPI), W - JpegPdf.px(22, DPI), H - JpegPdf.px(30, DPI));
            Bitmap b = StudioRender.decode(c, us.get(0), (long) (box.width() * box.height()));
            cv.drawBitmap(b, null, fitIn(b.getWidth(), b.getHeight(), box), new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
            b.recycle();
            doc.page(StudioRender.jpeg(page, 88), W, H, JpegPdf.pt(A4W), JpegPdf.pt(A4H));
            int margin = JpegPdf.px(14, DPI);
            RectF area = new RectF(margin, margin, W - margin, H - margin);
            for (int pg = 0; pg < layout.size(); pg++) {
                if (pr.stop()) throw new InterruptedException();
                cv.drawColor(Color.WHITE);
                for (float[] slot : layout.get(pg)) {
                    RectF r = new RectF(area.left + slot[0] * area.width(), area.top + slot[1] * area.height(), area.left + slot[2] * area.width(), area.top + slot[3] * area.height());
                    Bitmap x = StudioRender.decode(c, us.get((int) slot[4]), Math.max(400_000L, (long) (r.width() * r.height() * 1.2)));
                    RectF fit = fitIn(x.getWidth(), x.getHeight(), r);
                    Paint sh = new Paint(Paint.ANTI_ALIAS_FLAG);
                    sh.setColor(0x22000000);
                    RectF shadow = new RectF(fit);
                    shadow.offset(10, 10);
                    cv.drawRect(shadow, sh);
                    cv.drawBitmap(x, null, fit, new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
                    x.recycle();
                }
                doc.page(StudioRender.jpeg(page, 88), W, H, JpegPdf.pt(A4W), JpegPdf.pt(A4H));
            }
            doc.finish();
            return bo.toByteArray();
        } finally { page.recycle(); }
    }

    private static RectF fitIn(int w, int h, RectF box) {
        float k = Math.min(box.width() / w, box.height() / h);
        float fw = w * k, fh = h * k;
        return new RectF(box.centerX() - fw / 2, box.centerY() - fh / 2, box.centerX() + fw / 2, box.centerY() + fh / 2);
    }

    /** 🖼️ Up to 9 of the photos on one square picture, the title under them. */
    static Uri collage(Context c, List<Uri> us, String title, String folder) throws Exception {
        int n = Math.min(9, us.size());
        if (n < 2) return null;
        if (n == 7 || n == 8) n = 6;
        int S = 2160, foot = 220;
        Bitmap out = Bitmap.createBitmap(S, S + foot, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        cv.drawColor(0xFFFBF7F0);
        double[][] cells = StudioFx.collage(StudioFx.collageFor(n));
        float gap = 14;
        Paint pic = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        for (int k = 0; k < Math.min(n, cells.length); k++) {
            int idx = (int) ((long) k * us.size() / n);
            RectF box = new RectF((float) cells[k][0] * S + gap, (float) cells[k][1] * S + gap, (float) cells[k][2] * S - gap, (float) cells[k][3] * S - gap);
            Bitmap b = StudioRender.decode(c, us.get(idx), Math.max(300_000L, (long) (box.width() * box.height())));
            float[] r = MovieSense.kenBurns(MovieSense.M_NONE, 0, b.getWidth(), b.getHeight(), Math.round(box.width()), Math.round(box.height()));
            cv.drawBitmap(b, new Rect(Math.round(r[0]), Math.round(r[1]), Math.round(r[2]), Math.round(r[3])), box, pic);
            b.recycle();
        }
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setTypeface(Stickers.font(c));
        t.setColor(0xFF1B2A4A);
        t.setTextAlign(Paint.Align.CENTER);
        float size = 110;
        t.setTextSize(size);
        while (t.measureText(title) > S * 0.9f && size > 40) { size -= 6; t.setTextSize(size); }
        cv.drawText(title, S / 2f, S + foot * 0.66f, t);
        byte[] jpg = StudioRender.jpeg(out, 92);
        out.recycle();
        return StudioRender.save(c, jpg, "Jarvis_collage.jpg", folder);
    }
}
