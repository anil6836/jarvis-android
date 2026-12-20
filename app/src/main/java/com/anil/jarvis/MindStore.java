package com.anil.jarvis;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 🧠 What the own-thinking keeps, all on the phone (files/mind/): the tips it gave (with his 👍 / 👎), what it learnt
 * about him (topics he likes / blocked), his goals, the log of each think (S37), the trips it saw booked (S35), and
 * what Jarvis already said today (S42). "అన్నీ తుడిచేయి" (S36) deletes the folder.
 */
final class MindStore {
    private MindStore() {}

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "mind");
        if (!d.exists()) //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
        return d;
    }

    static synchronized JSONArray arr(Context c, String name) {
        try {
            File f = new File(dir(c), name);
            if (!f.exists()) return new JSONArray();
            return new JSONArray(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    static synchronized void put(Context c, String name, JSONArray a) {
        try {
            File f = new File(dir(c), name), tmp = new File(dir(c), name + ".tmp");
            java.nio.file.Files.write(tmp.toPath(), a.toString().getBytes(StandardCharsets.UTF_8));
            if (!tmp.renameTo(f)) java.nio.file.Files.write(f.toPath(), a.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }

    private static JSONArray tail(JSONArray a, int keep) {
        if (a.length() <= keep) return a;
        JSONArray out = new JSONArray();
        for (int i = a.length() - keep; i < a.length(); i++) out.put(a.opt(i));
        return out;
    }

    static String today() { return new SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH).format(new Date()); }

    static String clock(long ms) { return new SimpleDateFormat("d MMM h:mm a", Locale.ENGLISH).format(new Date(ms)); }

    // ---------------------------------------------------------------- tips given (S4 why, S11 feedback, S21 follow-ups)

    /** A tip given: returns its id. */
    static synchronized long addTip(Context c, JSONObject tip) {
        long id = System.currentTimeMillis();
        try {
            JSONArray a = arr(c, "tips.json");
            tip.put("id", id).put("t", id);
            a.put(tip);
            put(c, "tips.json", tail(a, 300));
        } catch (Exception ignored) {}
        return id;
    }

    static JSONObject tip(Context c, long id) {
        JSONArray a = arr(c, "tips.json");
        for (int i = a.length() - 1; i >= 0; i--) { JSONObject o = a.optJSONObject(i); if (o != null && o.optLong("id") == id) return o; }
        return null;
    }

    /** The earlier tips of a topic have had their one follow-up (S21). */
    static synchronized void markFollowed(Context c, String topic) {
        try {
            JSONArray a = arr(c, "tips.json");
            for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null && topic.equals(o.optString("topic"))) o.put("followed", true); }
            put(c, "tips.json", a);
        } catch (Exception ignored) {}
    }

    static JSONObject lastTip(Context c) {
        JSONArray a = arr(c, "tips.json");
        return a.length() == 0 ? null : a.optJSONObject(a.length() - 1);
    }

    /** The tips of the last days (newest last). */
    static List<JSONObject> tips(Context c, int days) {
        List<JSONObject> out = new ArrayList<>();
        long from = System.currentTimeMillis() - days * 86_400_000L;
        JSONArray a = arr(c, "tips.json");
        for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null && o.optLong("t") >= from) out.add(o); }
        return out;
    }

    static int tipsToday(Context c) {
        int n = 0;
        String d = today();
        for (JSONObject o : tips(c, 1)) if (d.equals(new SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH).format(new Date(o.optLong("t"))))) n++;
        return n;
    }

    /** 👍 up / 👎 down / 🚫 block (that topic never again). */
    static synchronized void feedback(Context c, long id, String kind) {
        try {
            JSONArray a = arr(c, "tips.json");
            String topic = "", say = "";
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && o.optLong("id") == id) { o.put("fb", kind); topic = o.optString("topic"); say = o.optString("say"); }
            }
            put(c, "tips.json", a);
            if (topic.isEmpty()) return;
            JSONObject l = learned(c);
            JSONObject score = l.optJSONObject("score");
            if (score == null) score = new JSONObject();
            int s = score.optInt(topic) + ("up".equals(kind) ? 1 : -1);
            score.put(topic, s);
            l.put("score", score);
            if ("block".equals(kind)) {
                JSONArray b = l.optJSONArray("blocked");
                if (b == null) b = new JSONArray();
                boolean have = false;
                for (int i = 0; i < b.length(); i++) if (topic.equals(b.optString(i))) have = true;
                if (!have) b.put(topic);
                l.put("blocked", b);
            }
            JSONArray notes = l.optJSONArray("notes");
            if (notes == null) notes = new JSONArray();
            notes.put(("up".equals(kind) ? "👍 " : "block".equals(kind) ? "🚫 " : "👎 ") + topic + ": " + cut(say, 60));
            l.put("notes", tail(notes, 60));
            putObj(c, "learned.json", l);
        } catch (Exception ignored) {}
    }

    static JSONObject learned(Context c) {
        JSONArray a = arr(c, "learned.json");
        JSONObject o = a.optJSONObject(0);
        return o == null ? new JSONObject() : o;
    }

    private static void putObj(Context c, String name, JSONObject o) { put(c, name, new JSONArray().put(o)); }

    static Set<String> blocked(Context c) {
        Set<String> s = new HashSet<>();
        JSONArray b = learned(c).optJSONArray("blocked");
        for (int i = 0; b != null && i < b.length(); i++) s.add(b.optString(i));
        return s;
    }

    /** "Jarvis నేర్చుకున్నవి" lines (S11 / S36), newest first; with the index of each for deleting. */
    static List<String> learnedLines(Context c) {
        List<String> out = new ArrayList<>();
        JSONObject l = learned(c);
        JSONArray b = l.optJSONArray("blocked");
        for (int i = 0; b != null && i < b.length(); i++) out.add("🚫 వద్దు: " + b.optString(i));
        JSONObject sc = l.optJSONObject("score");
        if (sc != null) for (java.util.Iterator<String> it = sc.keys(); it.hasNext(); ) {
            String k = it.next();
            int v = sc.optInt(k);
            if (v >= 2) out.add("👍 నచ్చేవి: " + k);
            else if (v <= -2) out.add("👎 తక్కువ: " + k);
        }
        JSONArray g = arr(c, "goals.json");
        for (int i = 0; i < g.length(); i++) { JSONObject o = g.optJSONObject(i); if (o != null && !o.optBoolean("done")) out.add("🎯 లక్ష్యం: " + o.optString("goal")); }
        return out;
    }

    /** Takes one learnt line away (as learnedLines lists it). */
    static synchronized void forgetLine(Context c, String line) {
        try {
            JSONObject l = learned(c);
            if (line.startsWith("🚫 వద్దు: ")) {
                String t = line.substring("🚫 వద్దు: ".length());
                JSONArray b = l.optJSONArray("blocked"), out = new JSONArray();
                for (int i = 0; b != null && i < b.length(); i++) if (!t.equals(b.optString(i))) out.put(b.optString(i));
                l.put("blocked", out);
            } else if (line.contains(": ") && (line.startsWith("👍") || line.startsWith("👎"))) {
                JSONObject sc = l.optJSONObject("score");
                if (sc != null) sc.remove(line.substring(line.indexOf(": ") + 2));
            } else if (line.startsWith("🎯 లక్ష్యం: ")) {
                goalDone(c, line.substring("🎯 లక్ష్యం: ".length()), true);
                return;
            }
            putObj(c, "learned.json", l);
        } catch (Exception ignored) {}
    }

    // ---------------------------------------------------------------- 🎯 goals (S7)

    static synchronized void addGoal(Context c, String goal, String why) {
        try {
            JSONArray a = arr(c, "goals.json");
            a.put(new JSONObject().put("goal", goal).put("why", why == null ? "" : why).put("t", System.currentTimeMillis()));
            put(c, "goals.json", tail(a, 30));
        } catch (Exception ignored) {}
    }

    /** Done (true) or removed (remove=true); matched by words. Returns the goal or "". */
    static synchronized String goalDone(Context c, String words, boolean remove) {
        try {
            JSONArray a = arr(c, "goals.json"), out = new JSONArray();
            String hit = "";
            String w = words == null ? "" : words.trim().toLowerCase(Locale.ROOT);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                String g = o.optString("goal");
                if (hit.isEmpty() && !w.isEmpty() && g.toLowerCase(Locale.ROOT).contains(w)) {
                    hit = g;
                    if (remove) continue;
                    o.put("done", true).put("done_t", System.currentTimeMillis());
                }
                out.put(o);
            }
            put(c, "goals.json", out);
            return hit;
        } catch (Exception e) {
            return "";
        }
    }

    static JSONArray goals(Context c) {
        JSONArray a = arr(c, "goals.json"), out = new JSONArray();
        for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null && !o.optBoolean("done")) out.put(o); }
        return out;
    }

    // ---------------------------------------------------------------- 🔍 the log of each think (S37)

    static synchronized void log(Context c, String what, String sent, String reply, double rupees) {
        try {
            JSONArray a = arr(c, "log.json");
            a.put(new JSONObject().put("t", System.currentTimeMillis()).put("what", what).put("sent", cut(sent, 1500))
                    .put("reply", cut(reply, 800)).put("rs", Math.round(rupees * 100) / 100.0));
            put(c, "log.json", tail(a, 150));
        } catch (Exception ignored) {}
    }

    static List<String> logLines(Context c, int max) {
        List<String> out = new ArrayList<>();
        JSONArray a = arr(c, "log.json");
        for (int i = a.length() - 1; i >= 0 && out.size() < max; i--) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            out.add("🕘 " + clock(o.optLong("t")) + " · " + o.optString("what") + " · ₹" + o.optDouble("rs")
                    + "\n📤 పంపింది: " + cut(o.optString("sent"), 400) + "\n📥 వచ్చింది: " + cut(o.optString("reply"), 300));
        }
        return out;
    }

    // ---------------------------------------------------------------- 🧳 trips seen booked (S35)

    static synchronized void addTrip(Context c, String app, String text) {
        try {
            JSONArray a = arr(c, "trips.json");
            String key = cut(text.replaceAll("\\s+", " "), 120);
            for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null && key.equals(o.optString("key"))) return; }
            a.put(new JSONObject().put("t", System.currentTimeMillis()).put("app", app).put("key", key).put("text", cut(text, 700)));
            put(c, "trips.json", tail(a, 20));
        } catch (Exception ignored) {}
    }

    static JSONArray trips(Context c, int days) {
        JSONArray a = arr(c, "trips.json"), out = new JSONArray();
        long from = System.currentTimeMillis() - days * 86_400_000L;
        for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null && o.optLong("t") >= from) out.put(o); }
        return out;
    }

    // ---------------------------------------------------------------- what Jarvis said today (S42)

    private static final Object saidLock = new Object();

    /** Every line Jarvis says aloud or asks on a card (Announcer / Proactive); kept for today only. */
    static void said(Context c, String text) {
        if (c == null || text == null || text.trim().length() < 6) return;
        try {
            synchronized (saidLock) {
                JSONArray a = arr(c, "said.json");
                String d = today();
                JSONArray out = new JSONArray();
                for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null && d.equals(o.optString("d"))) out.put(o); }
                out.put(new JSONObject().put("d", d).put("s", cut(text.trim(), 200)));
                put(c, "said.json", tail(out, 50));
            }
        } catch (Exception ignored) {}
    }

    static List<String> saidToday(Context c) {
        List<String> out = new ArrayList<>();
        JSONArray a = arr(c, "said.json");
        String d = today();
        for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null && d.equals(o.optString("d"))) out.add(o.optString("s")); }
        return out;
    }

    // ---------------------------------------------------------------- 🗑️ S36

    /** Everything the own-thinking kept (tips, learnt, goals, log, trips, diary) gone. */
    static synchronized void wipe(Context c) {
        File d = new File(c.getFilesDir(), "mind");
        deleteTree(d);
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] k = f.listFiles();
        if (k != null) for (File x : k) deleteTree(x);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    // ---------------------------------------------------------------- pure helpers (desk-tested)

    static String cut(String s, int n) { return s == null ? "" : s.length() <= n ? s : s.substring(0, n) + "…"; }

    /** Words of a line (Telugu / English letters and digits), lower case, 2+ letters. */
    static Set<String> words(String s) {
        Set<String> out = new HashSet<>();
        if (s == null) return out;
        for (String w : s.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{M}\\p{N}]+")) if (w.length() >= 2) out.add(w);
        return out;
    }

    /** How much of a's words are in b (0..1). */
    static double overlap(String a, String b) {
        Set<String> x = words(a), y = words(b);
        if (x.isEmpty() || y.isEmpty()) return 0;
        int n = 0;
        for (String w : x) if (y.contains(w)) n++;
        return n / (double) Math.min(x.size(), y.size());
    }

    /** The same thing said already (S42): a line that shares most of its words with one of these. */
    static boolean alreadySaid(String tip, List<String> said) {
        for (String s : said) if (overlap(tip, s) >= 0.6) return true;
        return false;
    }

    /** The JSON object in a model's reply (a ```json fence or words around it are fine); null when none. */
    static JSONObject json(String reply) {
        if (reply == null) return null;
        int a = reply.indexOf('{'), b = reply.lastIndexOf('}');
        if (a < 0 || b <= a) return null;
        try { return new JSONObject(reply.substring(a, b + 1)); } catch (Exception e) { return null; }
    }
}
