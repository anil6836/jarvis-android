package com.anil.jarvis;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.HandlerThread;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 🔄 Phase 3.1: the phone half of "notes on the laptop too" (the logic is PcSyncCore). Lists: 🧠 memories and 🎯
 * missions (Store), 📝 notes (Notes "notes"), 📔 diary (Diary, own switch). A change here goes to the laptop about
 * 15 seconds later in ONE message; the laptop's changes are picked up when Jarvis opens and every half hour.
 * State in "pc_sync_private" (out of every backup, like the link key). Nothing is sent unless the laptop is paired.
 */
public class PcSync extends JobService {
    static final String PREFS = "pc_sync_private";
    private static final int JOB = 7840;
    private static Context app;
    private static HandlerThread thread;
    private static Handler worker;
    private static final Runnable PUSH = () -> { try { push(app, false, null, null, false); } catch (Exception ignored) {} };

    static SharedPreferences sp(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    static boolean on(Context c) { return sp(c).getBoolean("on", true); }
    static boolean diary(Context c) { return sp(c).getBoolean("diary", true); }

    /** Once, when Jarvis starts: remembers the app (for the change hooks) and keeps the half-hourly check scheduled. */
    static synchronized void init(Context c) {
        if (app == null) app = c.getApplicationContext();
        if (thread == null) {
            thread = new HandlerThread("pc-sync");
            thread.start();
            worker = new Handler(thread.getLooper());
        }
        schedule(app);
    }

    private static synchronized Handler worker() {
        if (worker == null && app != null) init(app);
        return worker;
    }

    /** Something changed in memories / missions / notes / diary: one batch ~15 s later (more changes join it). */
    static void soon() {
        Handler w = worker();
        if (w == null || app == null || !Laptop.paired(app) || !on(app)) return;
        w.removeCallbacks(PUSH);
        w.postDelayed(PUSH, 15_000L);
    }

    static void soon(Context c) { if (app == null && c != null) init(c); soon(); }

    /** Jarvis opened: what the laptop sent meanwhile, then our news (at most every 2 minutes). Background thread. */
    static void opened(Context c) {
        if (app == null) init(c);
        if (!Laptop.paired(c) || !on(c)) return;
        long now = System.currentTimeMillis();
        if (now - sp(c).getLong("openedAt", 0) < 2 * 60_000L) return;
        sp(c).edit().putLong("openedAt", now).apply();
        Handler w = worker();
        if (w != null) w.post(() -> checkNow(c));
    }

    /** The relay first (the laptop's questions and edits are done inside Laptop.take), then anything new from here. */
    static void checkNow(Context c) {
        if (!Laptop.paired(c)) return;
        Laptop.check(c);
        if (on(c)) { try { push(c, false, null, null, false); } catch (Exception ignored) {} }
    }

    /**
     * "🔄 ఇప్పుడే sync" (background thread): the laptop's news first, then our changes (only if there are any — never
     * an empty message: each one costs from the relay's 250 a day), then up to ~24 s for the laptop's "took it" so the
     * card can say ✅ right away. (Before v1.0.278 every tap sent an empty batch, so the card always ended on ⏳.)
     */
    static String syncNow(Context c) {
        if (!Laptop.paired(c)) return "ల్యాప్‌టాప్ జత లేదు.";
        if (!on(c)) return "⏸ sync ఆఫ్‌లో ఉంది.";
        Laptop.check(c);
        boolean sent;
        try { sent = push(c, false, null, null, false); } catch (Exception e) { return "⚠️ ఇప్పుడు పంపలేకపోయాను (ఇంటర్నెట్ చూడండి)."; }
        if (PcSyncCore.seq(kv(c)) == 0) return "⚠️ ఇప్పుడు పంపలేకపోయాను (ఇంటర్నెట్ చూడండి).";
        if (acked(c)) return sent ? "✅ ల్యాప్‌టాప్ తీసుకుంది." : "✅ అన్నీ ఇప్పటికే ల్యాప్‌టాప్‌లో ఉన్నాయి.";
        for (int i = 0; i < 6; i++) {
            try { Thread.sleep(4000); } catch (InterruptedException e) { break; }
            Laptop.check(c);
            if (acked(c)) return "✅ ల్యాప్‌టాప్ తీసుకుంది.";
        }
        return "⏳ పంపాను, ల్యాప్‌టాప్ ఇంకా జవాబివ్వలేదు — ఆఫ్‌లో / నిద్రలో ఉందేమో. ఆన్ అయ్యాక తీసుకుంటుంది.";
    }

    /** The laptop said it took the last batch sent from here. */
    static boolean acked(Context c) {
        PcSyncCore.Kv kv = kv(c);
        int seq = PcSyncCore.seq(kv);
        return seq > 0 && String.valueOf(seq).equals(kv.get("ack", ""));
    }

    // ---------------------------------------------------------------- the lists and the laptop's changes

    static PcSyncCore.Data data(Context c) {
        return new PcSyncCore.Data() {
            @Override public List<JSONObject> list(String l) {
                switch (l) {
                    case "mem": return Store.get(c).memories();
                    case "mis": return Store.get(c).missions();
                    case "note": return Notes.list(c, "notes");
                    case "diary": return Diary.all(c);
                    default: return new ArrayList<>();
                }
            }
            @Override public boolean diaryOn() { return diary(c); }
            @Override public String apply(String l, String op, String id, String text, String date) {
                try {
                    Store s = Store.get(c);
                    switch (l + ":" + op) {
                        case "mem:add": return s.addMemory(text) != null ? null : "సేవ్ కాలేదు";
                        case "mem:del": return s.removeMemory(id) != null ? null : "ఆ జ్ఞాపకం ఫోన్‌లో లేదు";
                        case "mis:add": return s.addMission(text) != null ? null : "సేవ్ కాలేదు";
                        case "mis:del": return s.removeMission(id) != null ? null : "ఆ మిషన్ ఫోన్‌లో లేదు";
                        case "mis:done": return s.setMissionDone(id, true) != null ? null : "ఆ మిషన్ ఫోన్‌లో లేదు";
                        case "mis:undone": return s.setMissionDone(id, false) != null ? null : "ఆ మిషన్ ఫోన్‌లో లేదు";
                        case "note:add":
                            Notes.add(c, "notes", new JSONObject().put("id", Notes.id("n")).put("text", text).put("t", System.currentTimeMillis()), 2000);
                            return null;
                        case "note:del": return Notes.remove(c, "notes", "id", id) ? null : "ఆ నోట్ ఫోన్‌లో లేదు";
                        case "diary:add": return Diary.add(c, text, date.isEmpty() ? null : date) != null ? null : "సేవ్ కాలేదు";
                        case "diary:del": return id.startsWith("dy") && Diary.remove(c, id) ? null : "ఆ డైరీ మాట ఫోన్‌లో లేదు";
                        default: return "ఆ మార్పు ఫోన్‌కి తెలియదు";
                    }
                } catch (Exception e) {
                    return "ఫోన్‌లో పని కాలేదు";
                }
            }
        };
    }

    static PcSyncCore.Kv kv(Context c) {
        SharedPreferences s = sp(c);
        return new PcSyncCore.Kv() {
            @Override public String get(String k, String d) { return s.getString("k_" + k, d); }
            @Override public void put(String k, String v) { s.edit().putString("k_" + k, v).commit(); }
        };
    }

    /** One batch to the laptop (null lists = only what changed). Returns true when one was sent. */
    static synchronized boolean push(Context c, boolean full, List<String> done, JSONArray fail, boolean evenEmpty) throws Exception {
        if (c == null || !Laptop.paired(c) || !on(c)) return false;
        byte[] k = Laptop.key(c);
        if (k == null) return false;
        PcSyncCore.Kv kv = kv(c);
        PcSyncCore.Batch b = PcSyncCore.build(data(c), kv, full, done, fail, evenEmpty, PcCrypto.newId(), System.currentTimeMillis() / 1000);
        if (b == null) return false;
        new PcLink(k).send(b.json);
        PcSyncCore.commit(kv, b, System.currentTimeMillis());
        return true;
    }

    // ---------------------------------------------------------------- what the laptop says (from Laptop.take)

    // Everything read in one look at the relay is answered with ONE batch (afterTake): the free relay allows 250 a day.
    private static final List<String> pDone = new ArrayList<>();
    private static JSONArray pFail = new JSONArray();
    private static boolean pReply, pFull;

    static synchronized void onRequest(Context c, JSONObject m) {
        if (!on(c)) return;
        pReply = true;
        if (PcSyncCore.wantsFull(kv(c), m.optInt("have", -1))) pFull = true;
    }

    static void onAck(Context c, JSONObject m) { PcSyncCore.onAck(kv(c), m.optInt("seq", 0), System.currentTimeMillis()); }

    static synchronized void onEdit(Context c, JSONObject m) {
        try {
            PcSyncCore.onEdits(data(c), kv(c), m.optJSONArray("edits"), on(c), pDone, pFail);
            if (!pDone.isEmpty() || pFail.length() > 0) pReply = true;
        } catch (Exception ignored) {}
    }

    /** After Laptop.take: one answer for the laptop's questions and changes (if a send fails, the laptop asks again). */
    static synchronized void afterTake(Context c) {
        if (!pReply) return;
        try {
            if (on(c)) push(c, pFull, new ArrayList<>(pDone), pFail, true);
            else if (!pDone.isEmpty() || pFail.length() > 0) sendOff(c);
        } catch (Exception ignored) {
        } finally {
            pDone.clear();
            pFail = new JSONArray();
            pReply = pFull = false;
        }
    }

    // ---------------------------------------------------------------- his switches

    /** Sync on / off. Off: the laptop is told to drop its copy. On: everything goes again. Background thread. */
    static void setOn(Context c, boolean v) {
        sp(c).edit().putBoolean("on", v).commit();
        try {
            if (!v) sendOff(c);
            else push(c, true, null, null, true);
        } catch (Exception ignored) {}
    }

    /** 📔 diary on / off: the laptop gets the diary, or drops it. Background thread. */
    static void setDiary(Context c, boolean v) {
        sp(c).edit().putBoolean("diary", v).commit();
        try { push(c, false, null, null, true); } catch (Exception ignored) {}
    }

    private static synchronized void sendOff(Context c) throws Exception {
        byte[] k = Laptop.key(c);
        if (k == null || !Laptop.paired(c)) return;
        PcSyncCore.Kv kv = kv(c);
        PcSyncCore.Batch b = PcSyncCore.off(kv, PcCrypto.newId(), System.currentTimeMillis() / 1000);
        new PcLink(k).send(b.json);
        PcSyncCore.commit(kv, b, System.currentTimeMillis());
    }

    /** Unpaired / a new laptop: the next pairing starts from everything. */
    static void reset(Context c) {
        boolean on = on(c), d = diary(c);
        sp(c).edit().clear().putBoolean("on", on).putBoolean("diary", d).commit();
    }

    /** "✅ ల్యాప్‌టాప్ తీసుకుంది 10:42 · 🧠 120 · 🎯 8 · 📝 45 · 📔 30" for the 💻 screen. */
    static String status(Context c) {
        if (!on(c)) return "⏸ ఆఫ్ — ల్యాప్‌టాప్‌లో కాపీ లేదు.";
        PcSyncCore.Kv kv = kv(c);
        int seq = PcSyncCore.seq(kv);
        if (seq == 0) return "ఇంకా పంపలేదు — \"🔄 ఇప్పుడే sync\" నొక్కండి.";
        long ackAt = parse(kv.get("ackAt", "0")), sentAt = parse(kv.get("sentAt", "0"));
        boolean took = String.valueOf(seq).equals(kv.get("ack", ""));
        java.text.DateFormat f = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT);
        int[] n = PcSyncCore.counts(kv);
        String line = took ? "✅ ల్యాప్‌టాప్ తీసుకుంది " + f.format(new java.util.Date(ackAt))
                : "⏳ పంపాను " + f.format(new java.util.Date(sentAt)) + " — ల్యాప్‌టాప్ ఆన్ అయ్యాక తీసుకుంటుంది";
        return line + "\n🧠 " + n[0] + " · 🎯 " + n[1] + " · 📝 " + n[2] + (diary(c) ? " · 📔 " + n[3] : " · 📔 ఆఫ్");
    }

    private static long parse(String s) { try { return Long.parseLong(s); } catch (Exception e) { return 0; } }

    // ---------------------------------------------------------------- the half-hourly check

    static void schedule(Context c) {
        try {
            JobScheduler js = c.getSystemService(JobScheduler.class);
            if (js == null) return;
            if (!Laptop.paired(c) || !on(c)) { js.cancel(JOB); return; }
            if (js.getPendingJob(JOB) != null) return;
            js.schedule(new JobInfo.Builder(JOB, new ComponentName(c, PcSync.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(30 * 60 * 1000L, 10 * 60 * 1000L)
                    .setPersisted(true)
                    .build());
        } catch (Exception ignored) {}
    }

    @Override public boolean onStartJob(JobParameters p) {
        new Thread(() -> {
            try { if (app == null) init(this); checkNow(this); } catch (Exception ignored) {}
            jobFinished(p, false);
        }, "pc-sync-job").start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters p) { return true; }
}
