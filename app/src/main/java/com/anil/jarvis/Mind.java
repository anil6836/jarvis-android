package com.anil.jarvis;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 🧠 Jarvis సొంత ఆలోచన (Anil, 20 Dec, "A"): Jarvis watches his day on the phone (MindDiary), thinks about it a few times a
 * day with the model he chose (any topic, no list of subjects), and says 0–2 things at the right moment (MindSpeak), learning
 * from his 👍 / 👎. Plus eyes he turns on himself: his face (MindFace), the booking / shopping screens and his screen
 * (MindScreen), Jarvis's own work screens and the camera (MindCoach). Off by default; off = Jarvis exactly as before.
 * Thinking is free; actions keep his rules (never pays, no passwords / OTP, asks before send / call / delete).
 */
final class Mind {
    private Mind() {}

    static final String EYES_PROVIDER = "mind_eyes_provider", EYES_MODEL = "mind_eyes_model";
    static final String ON = "mind_on", PROVIDER = "mind_provider", MODEL = "mind_model", CAP = "mind_cap", FREE = "mind_free",
            MAX = "mind_max", QFROM = "mind_quiet_from", QTO = "mind_quiet_to", PRIVATE = "mind_private", LEARN_UNTIL = "mind_learn_until",
            NODOUBLE = "mind_nodouble", SAVER = "mind_saver", PAUSE = "mind_pause_until";

    /** {id, label, default on}: what it may do (S6–S10, S16–S28). */
    static final String[][] DO = {
            {"tips", "💬 సలహాలు", "1"}, {"ask", "❓ నన్ను ప్రశ్నలు అడుగు (నా గురించి తెలుసుకోవడానికి)", "1"},
            {"goals", "🎯 లక్ష్యాలు గుర్తుచేయి", "1"}, {"watch", "⌚ వాచ్ మీద వైబ్రేషన్ + ఒక లైన్", "1"},
            {"night", "🌙 రాత్రి 3 లైన్లు", "0"}, {"fore", "🔮 రేపటి ముందుచూపు", "1"}, {"dots", "🧩 చుక్కలు కలపడం", "1"},
            {"safety", "⚠️ ముందు జాగ్రత్త", "1"}, {"mood", "🙂 మూడ్ గమనించడం (వాచ్ ఒత్తిడి)", "0"},
            {"opinion", "🗣️ నిజాయితీ అభిప్రాయం", "1"}, {"follow", "🔁 ఫాలో-అప్ (ఒక్కసారే)", "1"},
            {"starter", "💡 తనే మాట కలపడం (మీకు ఇష్టమైన విషయాలు)", "1"}, {"forgot", "🧠 మర్చిపోయినవి గుర్తుచేయి", "1"},
            {"people", "🤝 బంధాలు (చాలా రోజులుగా మాట్లాడని వాళ్ళు)", "1"}, {"draft", "✍️ సిద్ధం చేయడం (పంపడు)", "1"},
            {"learn", "📚 మీ పనికి తగ్గ నేర్పు", "1"}, {"ideas", "💡 మీ ప్రాజెక్టులకు ఐడియాలు", "1"},
            {"weekly", "🗓️ వారం సమీక్ష (సెలవు రోజు ఉదయం)", "1"}, {"monthly", "📄 నెల సమీక్ష (1వ తేదీ)", "0"}};
    /** What it may look at (S1). */
    static final String[][] SEE = {
            {"sleep", "😴 నిద్ర, ఫోన్ వాడకం", "1"}, {"money", "💰 ఖర్చులు", "1"}, {"health", "❤️ వాచ్ ఆరోగ్యం, అడుగులు", "1"},
            {"place", "📍 నేను ఎక్కడ ఉన్నాను (డ్యూటీ / బండి / కారు)", "1"}, {"msgs", "✉️ మెసేజ్‌లలో ఏముంది", "0"}};
    /** Eyes and coaches (S12–S14, S29–S35). */
    static final String[][] EYES = {
            {"coach", "🛠️ Jarvis స్క్రీన్‌లలో సలహా (PCB, స్టూడియోలు, ఎడిటర్…)", "1"},
            {"booking", "🧾 బుకింగ్ సహాయకుడు (ట్రైన్, బస్, సినిమా, ఫ్లైట్, హోటల్)", "1"},
            {"buy", "🛒 పెద్ద కొనుగోలు ముందు ఒక్క క్షణం (షాపింగ్ యాప్స్)", "1"}, {"fake", "⚠️ మోసం / నకిలీ ఆఫర్ హెచ్చరిక", "1"},
            {"trip", "🧳 బుక్ చేశాక ప్రయాణం గుర్తులు", "1"},
            {"face", "😴 ముఖం చూసి అలసట (ఫ్రంట్ కెమెరా, నిమిషానికి ఒకసారి)", "0"},
            {"sleepvid", "💤 చూస్తూ నిద్రపోతే వీడియో ఆపు, స్క్రీన్ ఆఫ్", "0"}, {"near", "📏 ఫోన్ కళ్ళకి దగ్గరగా / చీకట్లో", "0"}};

    private static final ExecutorService work = Executors.newSingleThreadExecutor();
    private static SharedPreferences sp(Context c) { return new Prefs(c).sp; }

    // ---------------------------------------------------------------- switches

    static boolean on(Context c) { return sp(c).getBoolean(ON, false); }

    static boolean is(Context c, String id) {
        for (String[][] t : new String[][][]{DO, SEE, EYES}) for (String[] r : t) if (r[0].equals(id)) return sp(c).getBoolean("mind_do_" + id, "1".equals(r[2]));
        return false;
    }

    static void set(Context c, String id, boolean v) {
        sp(c).edit().putBoolean("mind_do_" + id, v).apply();
        if (id.equals("face") || id.equals("sleepvid") || id.equals("near")) MindFace.refresh(c);
    }

    static void turnOn(Context c, boolean v) {
        SharedPreferences s = sp(c);
        SharedPreferences.Editor e = s.edit().putBoolean(ON, v);
        if (v && !s.contains(LEARN_UNTIL)) e.putLong(LEARN_UNTIL, System.currentTimeMillis() + 7 * 86_400_000L); // S41: the first week
        e.apply();
        if (!v) { MindFace.stop(c); MindScreen.stopCoach(c); }
        else MindFace.refresh(c);
    }

    static String model(Context c) {
        String pr = sp(c).getString(PROVIDER, ""), m = sp(c).getString(MODEL, "").trim();
        return pr.isEmpty() || m.isEmpty() ? "" : pr + " · " + m;
    }

    static boolean learning(Context c) { return System.currentTimeMillis() < sp(c).getLong(LEARN_UNTIL, 0); }

    static void endLearning(Context c) { sp(c).edit().putLong(LEARN_UNTIL, 1).apply(); }

    static void startLearning(Context c) { sp(c).edit().putLong(LEARN_UNTIL, System.currentTimeMillis() + 7 * 86_400_000L).apply(); }

    /** 1 important only · 2 medium · 3 full freedom; the first week is 1 (S41). */
    static int freedom(Context c) { return learning(c) ? 1 : Math.max(1, Math.min(3, sp(c).getInt(FREE, 2))); }

    static int maxDay(Context c) { return Math.max(1, Math.min(20, sp(c).getInt(MAX, 5))); }

    static int quietFrom(Context c) { return sp(c).getInt(QFROM, 22 * 60); }

    static int quietTo(Context c) { return sp(c).getInt(QTO, 7 * 60); }

    static boolean privateQuiet(Context c) { return sp(c).getBoolean(PRIVATE, true); }

    static boolean noDouble(Context c) { return sp(c).getBoolean(NODOUBLE, true); }

    static boolean saverOn(Context c) { return sp(c).getBoolean(SAVER, true); }

    static float cap(Context c) { return Math.max(1f, sp(c).getFloat(CAP, 10f)); }

    static double spentToday(Context c) {
        SharedPreferences s = sp(c);
        return MindStore.today().equals(s.getString("mind_spent_day", "")) ? s.getFloat("mind_spent", 0) : 0;
    }

    private static void addSpent(Context c, double rs) {
        SharedPreferences s = sp(c);
        double now = spentToday(c) + Math.max(0, rs);
        s.edit().putString("mind_spent_day", MindStore.today()).putFloat("mind_spent", (float) now).apply();
    }

    static boolean paused(Context c) { return System.currentTimeMillis() < sp(c).getLong(PAUSE, 0); }

    static long pauseHours(Context c, double h) {
        long end = System.currentTimeMillis() + Math.round(Math.max(0.25, Math.min(72, h)) * 3_600_000L);
        sp(c).edit().putLong(PAUSE, end).apply();
        return end;
    }

    static long pauseToday(Context c) {
        long end = LocalDate.now().plusDays(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
        sp(c).edit().putLong(PAUSE, end).apply();
        return end;
    }

    static void resume(Context c) { sp(c).edit().remove(PAUSE).apply(); }

    /** Within his quiet hours (from–to, across midnight). Pure. */
    static boolean inQuiet(int minuteOfDay, int from, int to) {
        if (from == to) return false;
        return from < to ? minuteOfDay >= from && minuteOfDay < to : minuteOfDay >= from || minuteOfDay < to;
    }

    static boolean quietNow(Context c) {
        LocalDateTime n = LocalDateTime.now();
        return inQuiet(n.getHour() * 60 + n.getMinute(), quietFrom(c), quietTo(c));
    }

    /** S39: battery under 20 % or the phone's battery saver (when his saver switch is on). */
    static boolean saving(Context c) {
        if (!saverOn(c)) return false;
        try {
            int[] b = MindDiary.battery(c);
            android.os.PowerManager pm = c.getSystemService(android.os.PowerManager.class);
            return (b[0] >= 0 && b[0] < 20 && b[1] == 0) || (pm != null && pm.isPowerSaveMode());
        } catch (Exception e) {
            return false;
        }
    }

    /** 📋 The model list's cost line: about one think and a day of 3–4 (a prompt of ~3–6K tokens, an answer of ~250–900). */
    static String costSaid(String model) {
        double lo = Workshop.rupees(model, 3000, 0, 250), hi = Workshop.rupees(model, 6000, 0, 900);
        return "ఒక ఆలోచన " + Workshop.fine(new double[]{lo, hi}) + " · రోజుకు " + Workshop.fine(new double[]{lo * 3, hi * 4})
                + (Usage.knownPrice(model) ? "" : " (ధర అంచనా)");
    }

    /** 📋 👀 The list's cost line for one look (a screen's words or a picture: ~1.5–4K tokens in, a short answer) and a 15-minute screen session (8 looks). */
    static String lookCostSaid(String model) {
        double lo = Workshop.rupees(model, 1500, 0, 50), hi = Workshop.rupees(model, 4000, 0, 200);
        return "ఒక చూపు " + Workshop.fine(new double[]{lo, hi}) + " · 🖥️ 15 ని. (8 చూపులు) " + Workshop.fine(new double[]{lo * 8, hi * 8})
                + (Usage.knownPrice(model) ? "" : " (ధర అంచనా)");
    }

    /** The eyes' own model, if he chose one (else ""). */
    static String eyesModel(Context c) {
        return sp(c).getString(EYES_PROVIDER, "").trim().isEmpty() ? "" : sp(c).getString(EYES_MODEL, "").trim();
    }

    /** On mobile data (a metered network). */
    static boolean metered(Context c) {
        try {
            android.net.ConnectivityManager cm = c.getSystemService(android.net.ConnectivityManager.class);
            return cm != null && cm.isActiveNetworkMetered();
        } catch (Exception e) {
            return false;
        }
    }

    /** The card's top line: on / off, today's tips and spend, the model, learning / pause. */
    static String status(Context c) {
        if (!on(c)) return "ఆఫ్ · ఆన్ చేస్తే Jarvis తనే గమనించి, ఆలోచించి చెబుతాడు (AI ఖర్చు మీరు పెట్టిన పరిమితి లోపలే)";
        StringBuilder b = new StringBuilder("ఆన్ · ఈరోజు " + MindStore.tipsToday(c) + " సలహాలు · ఖర్చు ₹"
                + String.format(Locale.ENGLISH, "%.1f", spentToday(c)) + " / ₹" + Math.round(cap(c)));
        if (model(c).isEmpty()) b.append("\n⚠️ ఆలోచన మెదడు మోడల్ ఇంకా ఎంచుకోలేదు: అది పెట్టే వరకు ఆలోచించను");
        if (!model(c).isEmpty()) b.append("\n🧠 ఆలోచన: ").append(model(c)).append(" · 👀 కళ్ళు: ").append(eyesModel(c).isEmpty() ? "అదే మోడల్" : eyesModel(c));
        if (learning(c)) b.append("\n🐣 మొదటి వారం నేర్చుకునే మోడ్: తక్కువ మాటలు, కార్డులు మాత్రమే");
        if (paused(c)) b.append("\n⏸️ ").append(MindStore.clock(sp(c).getLong(PAUSE, 0))).append(" వరకు ఆగి ఉంది");
        String last = sp(c).getString("mind_last_err", "");
        if (!last.isEmpty()) b.append("\n").append(last);
        return b.toString();
    }

    // ---------------------------------------------------------------- the schedule (from Proactive's quarter-hour check)

    static void tick(Context c, Prefs p, boolean hush) {
        if (!on(c) || p.homeMode() || CarBox.on(c)) return;
        MindDiary.sample(c, p);
        learningOver(c);
        if (paused(c) || quietNow(c)) return;
        String slot = slotNow(c, LocalDateTime.now());
        SharedPreferences s = sp(c);
        String pending = s.getString("mind_pending", "");
        long pendingAt = s.getLong("mind_pending_at", 0);
        if (slot == null && !pending.isEmpty() && System.currentTimeMillis() - pendingAt < 3 * 3_600_000L) slot = pending; // S40: a think that waited
        if (slot == null) return;
        if (hush || !Net.online(c)) { // S40: no net / resting: kept for up to 3 hours
            if (!slot.equals(pending)) s.edit().putString("mind_pending", slot).putLong("mind_pending_at", System.currentTimeMillis()).apply();
            markDone(c, slot);
            return;
        }
        s.edit().remove("mind_pending").remove("mind_pending_at").apply();
        markDone(c, slot);
        final String sl = slot;
        work.execute(() -> { try { thinkNow(c, sl, ""); } catch (Throwable ignored) {} });
    }

    /** S41: the first week just ended → one card asking whether to give more freedom. */
    private static void learningOver(Context c) {
        SharedPreferences s = sp(c);
        long until = s.getLong(LEARN_UNTIL, 0);
        long now = System.currentTimeMillis();
        if (until <= 1 || now < until || now - until > 2 * 86_400_000L || s.getBoolean("mind_learn_told", false) || quietNow(c)) return;
        s.edit().putBoolean("mind_learn_told", true).apply();
        try {
            MindSpeak.give(c, new JSONObject().put("say", "🐣 నేర్చుకునే వారం అయింది. మీ 👍 / 👎 నుంచి నేర్చుకున్నాను. ఇక స్వేచ్ఛ పెంచనా? \"స్వేచ్ఛ 2 పెట్టు\" లేదా \"స్వేచ్ఛ 3 పెట్టు\" అనండి (⚙️ → 💭 సొంత ఆలోచన లో కూడా).")
                    .put("why", "మొదటి 7 రోజులు తక్కువగా, కార్డులుగా మాత్రమే చెప్పాను").put("kind", "question").put("level", "normal").put("topic", "learning week").put("slot", "learn"));
        } catch (Exception ignored) {}
    }

    private static void markDone(Context c, String slot) { sp(c).edit().putString("mind_done_" + slot, MindStore.today()).apply(); }

    private static boolean done(Context c, String slot) { return MindStore.today().equals(sp(c).getString("mind_done_" + slot, "")); }

    /** Which think is due now (once a day each), or null. */
    static String slotNow(Context c, LocalDateTime now) {
        int m = now.getHour() * 60 + now.getMinute();
        boolean save = saving(c);
        if (is(c, "monthly") && now.getDayOfMonth() == 1 && m >= 600 && m < 720 && !done(c, "monthly")) return "monthly";
        if (is(c, "weekly") && m >= 570 && m < 690 && leaveDayThisWeek(c, now.toLocalDate()) && !done(c, "weekly")) return "weekly";
        if (m >= 450 && m < 570 && !done(c, "morning")) return "morning";
        if (!save && m >= 780 && m < 870 && !done(c, "lunch")) return "lunch";
        if (m >= 1110 && m < 1200 && !done(c, "evening")) return "evening";
        if (!save && is(c, "night") && m >= 1275 && m < 1320 && !done(c, "night")) return "night";
        return null;
    }

    /** The week's first day without duty (his leave day); Sunday when there is no roster. Marked once per week. */
    private static boolean leaveDayThisWeek(Context c, LocalDate d) {
        String wk = d.with(DayOfWeek.MONDAY).toString();
        if (wk.equals(sp(c).getString("mind_weekly_wk", ""))) return false;
        boolean leave;
        try {
            Duty.Roster r = Duty.load(c);
            leave = Duty.ready(r) ? Duty.homeAllDay(r, d) : d.getDayOfWeek() == DayOfWeek.SUNDAY;
        } catch (Throwable t) {
            leave = d.getDayOfWeek() == DayOfWeek.SUNDAY;
        }
        if (leave) sp(c).edit().putString("mind_weekly_wk", wk).apply();
        return leave;
    }

    // ---------------------------------------------------------------- one think

    static void thinkAsync(Context c, String slot, String focus) { work.execute(() -> { try { thinkNow(c, slot, focus); } catch (Throwable ignored) {} }); }

    /** Runs a think now (background thread). Returns a short note for the voice tool. */
    static String thinkNow(Context c, String slot, String focus) {
        Context app = c.getApplicationContext();
        Prefs mp = Prefs.mind(app);
        if (mp == null) { err(app, "⚠️ ఆలోచన మెదడు మోడల్ ఎంచుకోలేదు (⚙️ → 🧠 సొంత ఆలోచన)"); return "no_model"; }
        if (spentToday(app) >= cap(app)) {
            if (!MindStore.today().equals(sp(app).getString("mind_cap_told", ""))) {
                sp(app).edit().putString("mind_cap_told", MindStore.today()).apply();
                MindSpeak.notice(app, "🧠 ఈరోజు ఆలోచన ఖర్చు పరిమితి (₹" + Math.round(cap(app)) + ") చేరింది. రేపు మళ్ళీ మొదలుపెడతాను. (⚙️ → 🧠 లో పెంచొచ్చు)");
            }
            return "cap";
        }
        String ctx = collect(app, slot, focus);
        String system = system(app, slot, focus);
        boolean web = "evening".equals(slot) && is(app, "starter") && !(saverOn(app) && metered(app)); // (S39: no web search on mobile data)
        String reply;
        double before = Usage.monthUsd(mp.provider());
        try {
            reply = Brain.oneShot(mp, system, ctx, null, web, 1400);
        } catch (Http.ApiError e) {
            err(app, "⚠️ ఆలోచించలేకపోయాను: " + e.getMessage());
            MindStore.log(app, slot + " · " + mp.model(), ctx, "error: " + e.getMessage(), 0);
            return "error";
        } catch (Exception e) {
            err(app, "⚠️ ఆలోచించలేకపోయాను: " + e.getClass().getSimpleName());
            return "error";
        }
        double rs = Math.max(0, Usage.monthUsd(mp.provider()) - before) * Usage.INR;
        addSpent(app, rs);
        MindStore.log(app, slot + (focus.isEmpty() ? "" : " · " + focus) + " · " + mp.model(), ctx, reply, rs);
        sp(app).edit().remove("mind_last_err").apply();
        JSONObject j = MindStore.json(reply);
        JSONArray tips = j == null ? null : j.optJSONArray("tips");
        int given = 0;
        for (int i = 0; tips != null && i < tips.length(); i++) {
            JSONObject t = tips.optJSONObject(i);
            if (t != null && MindSpeak.consider(app, t, slot)) given++;
        }
        return given == 0 ? "nothing_worth_saying" : "told_" + given;
    }

    private static void err(Context c, String s) { sp(c).edit().putString("mind_last_err", s).apply(); }

    // ---------------------------------------------------------------- what the think is told

    static String system(Context c, String slot, String focus) {
        int f = freedom(c);
        StringBuilder b = new StringBuilder();
        b.append("You are Jarvis, the personal assistant in Anil's phone, thinking on your own like a caring elder brother who sits beside him. ")
                .append("You are given what the phone noticed about his day. Decide if anything is truly worth telling him now: a care, a caution, ")
                .append("an idea, a better way, a question to know him better, a follow-up. ANY topic is allowed; you are not limited to a list. ")
                .append("Most of the time the right answer is to say nothing: return {\"tips\":[]}. At most 2 tips.\n")
                .append("Freedom level ").append(f).append(": ")
                .append(f == 1 ? "only clearly important or useful things; no small talk, no opinions."
                        : f == 2 ? "important and useful things, and now and then a friendly idea."
                        : "full freedom: your own opinions, gently disagreeing with him when you honestly think so, new ideas, a light joke.")
                .append("\nRules: speak Telugu (simple everyday words; English only for app / product names). Each 'say' is 1-2 short sentences that he can act on. ")
                .append("Use ONLY the facts given; never invent numbers. Never diagnose; health and money are information, not orders (suggest a doctor / expert for big things). ")
                .append("Never ask him to pay, never ask for passwords / OTP / PIN, never send or call anyone: at most offer a draft he sends himself. ")
                .append("Never say a thing that is in 'Already said today'. Never repeat a tip from 'Recent tips' unless it is a one-time follow-up (kind=followup) 1-3 days later. ")
                .append("Never touch a topic in 'Blocked topics'. Prefer topics in 'He likes'. Never talk about other people's private matters.\n")
                .append("level: normal = a quiet card; important = worth saying at a good moment; safety = a real risk soon (heavy rain / storm before he rides, phone almost dead before night duty, ")
                .append("very tired before driving) — use safety rarely and only with facts. private = true for health, money, relationships or anything personal.\n")
                .append("kind (only the ones allowed below): tip, question, goal, followup, foresight, dots, safety, mood, starter, forgot, people, draft, learn, idea, night, weekly, monthly.\n")
                .append("Allowed now: ").append(allowedKinds(c)).append(".\n")
                .append("Reply ONLY JSON: {\"tips\":[{\"say\":\"…\",\"why\":\"one short Telugu line: what you saw\",\"kind\":\"…\",\"level\":\"normal|important|safety\",")
                .append("\"private\":false,\"topic\":\"2-4 English words, e.g. sleep before duty\",\"draft\":\"only for kind=draft: the message text\",")
                .append("\"action\":\"none | night_mode | nap20 | alarm HH:mm (24h)\"}]}\n");
        switch (slot) {
            case "morning": b.append("This is the morning think: today's day ahead (duty, weather, plans, bike charge)."); break;
            case "lunch": b.append("This is the midday think: only if something changed or matters this afternoon."); break;
            case "evening": b.append("This is the evening think: tomorrow's foresight (duty, weather, charge, calendar, trips) and anything for tonight.")
                    .append(is(c, "starter") ? " If he is free at home and nothing else matters, one interesting new thing in his interests (you may search the web)." : ""); break;
            case "night": b.append("This is the night think (kind=night): exactly one tip with 3 short lines: one good thing today, one thing to improve, one tip for tomorrow."); break;
            case "weekly": b.append("This is the weekly review on his leave day (kind=weekly): one tip: 3 good things this week, 1 to improve, 1 plan for next week."); break;
            case "monthly": b.append("This is the monthly review (kind=monthly): one tip with the month's sleep, walking, spending and duty in plain words + one plan."); break;
            default: b.append("This is a think he asked for now.");
        }
        if (!focus.isEmpty()) b.append(" Focus: ").append(focus).append('.');
        return b.toString();
    }

    private static String allowedKinds(Context c) {
        StringBuilder b = new StringBuilder();
        String[][] map = {{"tips", "tip"}, {"ask", "question"}, {"goals", "goal"}, {"follow", "followup"}, {"fore", "foresight"}, {"dots", "dots"},
                {"safety", "safety"}, {"mood", "mood"}, {"starter", "starter"}, {"forgot", "forgot"}, {"people", "people"}, {"draft", "draft"},
                {"learn", "learn"}, {"ideas", "idea"}, {"night", "night"}, {"weekly", "weekly"}, {"monthly", "monthly"}};
        for (String[] m : map) if (is(c, m[0])) b.append(b.length() == 0 ? "" : ", ").append(m[1]);
        return b.length() == 0 ? "none" : b.toString();
    }

    /** A kind the switches allow (the model's answer is checked again here). Pure-ish. */
    static boolean kindAllowed(Context c, String kind) {
        switch (kind == null ? "" : kind) {
            case "tip": return is(c, "tips");
            case "question": return is(c, "ask");
            case "goal": return is(c, "goals");
            case "followup": return is(c, "follow");
            case "foresight": return is(c, "fore");
            case "dots": return is(c, "dots");
            case "safety": return is(c, "safety");
            case "mood": return is(c, "mood");
            case "starter": return is(c, "starter");
            case "forgot": return is(c, "forgot");
            case "people": return is(c, "people");
            case "draft": return is(c, "draft");
            case "learn": return is(c, "learn");
            case "idea": return is(c, "ideas");
            case "night": return is(c, "night");
            case "weekly": return is(c, "weekly");
            case "monthly": return is(c, "monthly");
            default: return is(c, "tips");
        }
    }

    static String collect(Context c, String slot, String focus) {
        StringBuilder b = new StringBuilder();
        Prefs p = new Prefs(c);
        LocalDateTime now = LocalDateTime.now();
        b.append("Now: ").append(now.getDayOfWeek()).append(' ').append(now.toLocalDate()).append(", ")
                .append(String.format(Locale.ENGLISH, "%d:%02d", now.getHour(), now.getMinute())).append(". His name: ").append(p.name()).append(".\n");
        if (is(c, "place")) b.append("Where / what now: ").append(MindDiary.whereKind(c, p)).append(".\n");
        try {
            Duty.Roster r = Duty.load(c);
            if (Duty.ready(r)) {
                LocalDate d = now.toLocalDate();
                b.append("Duty: yesterday ").append(r.isOn(Duty.ME, d.minusDays(1)) ? "ON" : "off").append(", today ").append(r.isOn(Duty.ME, d) ? "ON" : "off")
                        .append(", tomorrow ").append(r.isOn(Duty.ME, d.plusDays(1)) ? "ON" : "off").append(".\n");
            }
        } catch (Throwable ignored) {}
        if (is(c, "sleep")) { String t = MindDiary.todayLine(c); if (!t.isEmpty()) b.append(t).append(".\n"); }
        List<JSONObject> days = MindDiary.days(c, 14);
        List<String> pat = MindDiary.patterns(days, is(c, "sleep"), is(c, "money"), is(c, "health"));
        if (!pat.isEmpty()) b.append("Patterns: ").append(String.join("; ", pat)).append(".\n");
        Tools tools = new Tools(new Host(c), Store.get(c), p);
        boolean big = "morning".equals(slot) || "evening".equals(slot) || "weekly".equals(slot) || "monthly".equals(slot) || !focus.isEmpty();

        add(b, "Day summary", tools, "day_summary", new JSONObject(), 2200);
        if (big) {
            add(b, "Calendar (2 days)", tools, "calendar_events", obj("days", 2), 900);
            add(b, "Reminders", tools, "list_reminders", new JSONObject(), 700);
            add(b, "Weather", tools, "get_weather", obj("place", ""), 700);
            add(b, "Bike", tools, "bike_range", new JSONObject(), 350);
            if (is(c, "forgot")) { add(b, "Bills due", tools, "bills_due", new JSONObject(), 500); add(b, "Debts", tools, "debts", obj("action", "list"), 500); }
            if (is(c, "trip")) add(b, "Trips", tools, "my_trips", new JSONObject(), 600);
        }
        if (is(c, "health")) add(b, "Steps today", tools, "steps_today", new JSONObject(), 250);
        if (is(c, "mood") && is(c, "health")) { // S19: the watch's stress today (no label is ever kept)
            try {
                List<JSONObject> hl = HeartLog.all(c);
                long now0 = System.currentTimeMillis(), dayStart = LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
                int[] base = HeartLog.baseline(hl, now0);
                if (!hl.isEmpty() && base != null) b.append("Watch stress today: about ").append(HeartLog.stressPct(hl, base, dayStart, now0))
                        .append("% of the day (stressed right now: ").append(HeartLog.stressed(hl, base, now0) ? "yes" : "no").append(").\n");
            } catch (Throwable ignored) {}
        }
        try { // missions (his to-dos) for S23
            StringBuilder m = new StringBuilder();
            for (JSONObject o : Store.get(c).missions()) if (!o.optBoolean("done")) m.append(m.length() == 0 ? "" : "; ").append(MindStore.cut(o.optString("text"), 80));
            if (m.length() > 0) b.append("His open to-dos: ").append(MindStore.cut(m.toString(), 600)).append(".\n");
        } catch (Throwable ignored) {}
        try { // what he keeps in Jarvis's memory (his own facts, projects)
            StringBuilder m = new StringBuilder();
            List<JSONObject> mem = Store.get(c).memories();
            for (int i = Math.max(0, mem.size() - 25); i < mem.size(); i++) m.append(m.length() == 0 ? "" : "; ").append(MindStore.cut(mem.get(i).optString("text"), 90));
            if (m.length() > 0) b.append("What he told Jarvis to remember: ").append(MindStore.cut(m.toString(), 1600)).append(".\n");
        } catch (Throwable ignored) {}
        try { // what he asked Jarvis lately
            StringBuilder m = new StringBuilder();
            List<JSONObject> ch = Store.get(c).chat();
            int n = 0;
            for (int i = ch.size() - 1; i >= 0 && n < 6; i--) if ("user".equals(ch.get(i).optString("role"))) { m.append(m.length() == 0 ? "" : " | ").append(MindStore.cut(ch.get(i).optString("content"), 110)); n++; }
            if (m.length() > 0) b.append("He asked Jarvis lately: ").append(m).append(".\n");
        } catch (Throwable ignored) {}
        try { // messages: who / when only, unless he allowed their words
            List<NotifyListener.Item> it = NotifyListener.recent(null, 8);
            if (!it.isEmpty()) {
                StringBuilder m = new StringBuilder();
                for (NotifyListener.Item x : it) m.append(m.length() == 0 ? "" : " | ").append(x.app).append(": ").append(x.from == null ? "" : x.from)
                        .append(is(c, "msgs") ? " — " + MindStore.cut(x.text, 90) : "");
                b.append(is(c, "msgs") ? "Recent messages: " : "Recent messages (who only): ").append(MindStore.cut(m.toString(), 900)).append(".\n");
            }
        } catch (Throwable ignored) {}
        if (is(c, "people")) { String pl = MindPeople.line(c); if (!pl.isEmpty()) b.append("People: ").append(pl).append(".\n"); }
        JSONArray goals = MindStore.goals(c);
        if (goals.length() > 0 && is(c, "goals")) {
            StringBuilder g = new StringBuilder();
            for (int i = 0; i < goals.length(); i++) g.append(g.length() == 0 ? "" : "; ").append(goals.optJSONObject(i).optString("goal"));
            b.append("His goals: ").append(g).append(".\n");
        }
        JSONArray trips = MindStore.trips(c, 20);
        if (trips.length() > 0 && is(c, "trip")) {
            StringBuilder g = new StringBuilder();
            for (int i = 0; i < trips.length(); i++) g.append(g.length() == 0 ? "" : " | ").append(MindStore.cut(trips.optJSONObject(i).optString("text"), 220));
            b.append("Bookings seen on his phone: ").append(MindStore.cut(g.toString(), 900)).append(".\n");
        }
        int tired = sp(c).getInt("mind_face_tired_" + MindStore.today(), 0);
        if (tired > 0) b.append("Front camera today: looked tired / sleepy ").append(tired).append(" time(s).\n");
        StringBuilder rt = new StringBuilder();
        for (JSONObject t : MindStore.tips(c, 5)) rt.append(rt.length() == 0 ? "" : " | ").append(MindStore.clock(t.optLong("t"))).append(": ").append(MindStore.cut(t.optString("say"), 90))
                .append(t.has("fb") ? " [" + t.optString("fb") + "]" : "");
        if (rt.length() > 0) b.append("Recent tips (yours): ").append(MindStore.cut(rt.toString(), 1500)).append(".\n");
        Set<String> blocked = MindStore.blocked(c);
        if (!blocked.isEmpty()) b.append("Blocked topics: ").append(String.join(", ", blocked)).append(".\n");
        JSONObject sc = MindStore.learned(c).optJSONObject("score");
        if (sc != null) {
            StringBuilder lk = new StringBuilder();
            for (java.util.Iterator<String> k = sc.keys(); k.hasNext(); ) { String t = k.next(); if (sc.optInt(t) >= 2) lk.append(lk.length() == 0 ? "" : ", ").append(t); }
            if (lk.length() > 0) b.append("He likes tips about: ").append(lk).append(".\n");
        }
        List<String> said = MindStore.saidToday(c);
        if (!said.isEmpty() && noDouble(c)) b.append("Already said today (by Jarvis): ").append(MindStore.cut(String.join(" | ", said.subList(Math.max(0, said.size() - 20), said.size())), 1600)).append(".\n");
        return b.toString();
    }

    private static JSONObject obj(String k, Object v) { try { return new JSONObject().put(k, v); } catch (Exception e) { return new JSONObject(); } }

    private static void add(StringBuilder b, String label, Tools t, String tool, JSONObject args, int max) {
        try {
            String r = t.execute(tool, args);
            if (r == null || r.isEmpty() || r.startsWith("{\"error\"") || r.contains("\"ok\":false")) return;
            b.append(label).append(": ").append(MindStore.cut(r, max)).append("\n");
        } catch (Throwable ignored) {}
    }

    /** Tools run quietly for the think: read jobs only (no screen, never a yes). */
    static final class Host implements Tools.Host {
        private final Context ctx;
        Host(Context c) { ctx = c.getApplicationContext(); }
        @Override public Activity activity() { return null; }
        @Override public Context context() { return ctx; }
        @Override public boolean confirm(String title, String message, String yes, int autoSeconds) { return false; }
        @Override public void askPermissions(String[] permissions) {}
        @Override public void notice(String text) {}
    }
}
