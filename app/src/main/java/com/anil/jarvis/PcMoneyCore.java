package com.anil.jarvis;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 🎨 Phase 3.3C (P4 PC Jarvis), the pure half (no Android: tested on a desk against the real laptop code): the laptop's
 * studio AI jobs (made with the laptop's own keys) counted in THIS phone's monthly workshop limit — one limit for both.
 * The laptop sends spend {items: [{sid, at (ms), st: p|c|w|g, inr, one, what}]} (items [] = "tell me your month"); this
 * phone adds each item once to its month (its "💻 ల్యాప్‌టాప్" share; an item of another month is not added) and answers
 * money {month, spent, limit, lap, at, done: [sid], models: {workshop, pcb, lab, game}} (spec: jarvis-pc-plan.md "దశ 3.3C").
 */
final class PcMoneyCore {
    private PcMoneyCore() {}

    private static final Pattern SID = Pattern.compile("^[0-9a-f]{16}$");
    private static final List<String> STUDIOS = Arrays.asList("p", "c", "w", "g");
    private static final int KEEP = 300;

    /** Where the month's money lives on the phone (Workshop.spendLaptop). */
    interface Ledger {
        /** "YYYY-MM" of that time, as this phone counts its months. */
        String monthOf(long ms);
        void add(double rupees, boolean one);
    }

    /** One spend message: each new item added once; returns the sids to answer as done (new, seen before, or another month's). */
    static List<String> apply(PcSyncCore.Kv kv, Ledger ledger, JSONObject m, long nowMs) {
        List<String> done = new ArrayList<>();
        JSONArray items = m == null ? null : m.optJSONArray("items");
        if (items == null) return done;
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (String s : kv.get("spends", "").split(",")) if (!s.isEmpty()) seen.add(s);
        String month = ledger.monthOf(nowMs);
        boolean changed = false;
        for (int i = 0; i < items.length() && i < 60; i++) {
            JSONObject it = items.optJSONObject(i);
            if (it == null) continue;
            String sid = it.optString("sid"), st = it.optString("st");
            double inr = it.optDouble("inr", -1);
            long at = it.optLong("at", 0);
            if (!SID.matcher(sid).matches() || !STUDIOS.contains(st) || !(inr >= 0 && inr <= 10_000) || at <= 0) continue;
            done.add(sid);
            if (seen.contains(sid)) continue;                     // (read twice: counted once)
            seen.add(sid);
            changed = true;
            if (month.equals(ledger.monthOf(at))) ledger.add(inr, it.optBoolean("one")); // (last month's: that month is closed)
        }
        if (changed) {
            List<String> keep = new ArrayList<>(seen);
            if (keep.size() > KEEP) keep = keep.subList(keep.size() - KEEP, keep.size());
            kv.put("spends", String.join(",", keep));
        }
        return done;
    }

    /** The money answer (everything is this phone's own month; the model names are only his own picks, shown as a hint there). */
    static String message(String id, long tSec, String month, double spent, int limit, double lap, long atMs, List<String> done,
                          String workshop, String pcb, String lab, String game) throws JSONException {
        JSONObject o = new JSONObject(PcLink.message("money", id, tSec));
        o.put("month", month).put("spent", round(spent)).put("limit", limit).put("lap", round(lap)).put("at", atMs);
        JSONArray d = new JSONArray();
        for (String s : done) d.put(s);
        o.put("done", d);
        o.put("models", new JSONObject().put("workshop", cap(workshop)).put("pcb", cap(pcb)).put("lab", cap(lab)).put("game", cap(game)));
        return o.toString();
    }

    private static double round(double v) { return Math.round(Math.max(0, v) * 10000) / 10000.0; }

    private static String cap(String s) { s = s == null ? "" : s.trim(); return s.length() > 80 ? s.substring(0, 80) : s; }

    /** "YYYY-MM" (the desk's ledger; the phone's own uses its local time like Workshop.month()). */
    static String month(long ms, java.util.TimeZone tz) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM", Locale.ENGLISH);
        f.setTimeZone(tz);
        return f.format(new java.util.Date(ms));
    }
}
