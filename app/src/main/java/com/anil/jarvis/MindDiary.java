package com.anil.jarvis;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 🧠 S1 / S2 / S17: the day diary and the patterns in it — on the phone only, nothing sent unless a think sends its
 * short summary. Each quarter hour a small snapshot (screen, where-kind, battery); once a day a roll-up of the day
 * before (sleep from the screen's off time or the watch, late-night phone minutes, steps, spending, coughs, duty).
 * Kept 30 days, then gone by itself.
 */
final class MindDiary {
    private MindDiary() {}

    static final int KEEP_DAYS = 30;

    // ---------------------------------------------------------------- the quarter-hour snapshot

    static void sample(Context c, Prefs p) {
        try {
            JSONObject s = new JSONObject().put("t", System.currentTimeMillis());
            android.os.PowerManager pm = c.getSystemService(android.os.PowerManager.class);
            s.put("scr", pm != null && pm.isInteractive());
            s.put("where", whereKind(c, p));
            int[] b = battery(c);
            s.put("bat", b[0]).put("chg", b[1] == 1);
            JSONArray a = MindStore.arr(c, "snap.json");
            JSONArray out = new JSONArray();
            long from = System.currentTimeMillis() - 2 * 86_400_000L; // (snapshots: the last two days are enough; the roll-ups keep 30)
            for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null && o.optLong("t") >= from) out.put(o); }
            out.put(s);
            MindStore.put(c, "snap.json", out);
        } catch (Exception ignored) {}
    }

    static String whereKind(Context c, Prefs p) {
        try {
            if (Bike.riding(c)) return "riding his bike";
            if (p.driving()) return "driving";
            if (DutyMode.on(c)) return "on duty";
            if (CarBox.on(c)) return "car";
        } catch (Throwable ignored) {}
        return "not riding / driving / on duty";
    }

    static int[] battery(Context c) {
        try {
            android.os.BatteryManager bm = c.getSystemService(android.os.BatteryManager.class);
            int pct = bm == null ? -1 : bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
            boolean ch = bm != null && bm.isCharging();
            return new int[]{pct, ch ? 1 : 0};
        } catch (Exception e) {
            return new int[]{-1, 0};
        }
    }

    // ---------------------------------------------------------------- the daily roll-up

    /** The roll-ups of the last days (oldest first), made the first time each day is asked for. */
    static final int ROLL_V = 2;

    static synchronized List<JSONObject> days(Context c, int n) {
        List<JSONObject> out = new ArrayList<>();
        try {
            JSONArray a = MindStore.arr(c, "days.json");
            JSONObject by = new JSONObject();
            for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null) by.put(o.optString("d"), o); }
            LocalDate today = LocalDate.now();
            boolean changed = false;
            for (int k = n; k >= 1; k--) {
                LocalDate d = today.minusDays(k);
                JSONObject o = by.optJSONObject(d.toString());
                if (o == null || o.optInt("v") < ROLL_V) { o = rollup(c, d); by.put(d.toString(), o); changed = true; } // (v2: sleep with short glances joined)
                out.add(o);
            }
            if (changed) {
                JSONArray keep = new JSONArray();
                for (java.util.Iterator<String> it = by.keys(); it.hasNext(); ) {
                    String k = it.next();
                    try { if (!LocalDate.parse(k).isBefore(today.minusDays(KEEP_DAYS))) keep.put(by.getJSONObject(k)); } catch (Exception ignored) {}
                }
                MindStore.put(c, "days.json", keep);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static JSONObject rollup(Context c, LocalDate d) throws Exception {
        JSONObject o = new JSONObject().put("v", ROLL_V).put("d", d.toString()).put("wd", d.getDayOfWeek().getValue());
        ZoneId z = ZoneId.systemDefault();
        long start = d.atStartOfDay(z).toInstant().toEpochMilli(), end = start + 86_400_000L;
        List<long[]> ev = screenEvents(c, start - 6 * 3_600_000L, end); // (from 6 pm the evening before: the night's sleep)
        double sleep = sleepHours(ev, start);
        try { // the watch's sleep, when Samsung Health has it, is better than the screen's guess
            JSONArray sl = HealthData.sleeps(c, 3);
            for (int i = 0; sl != null && i < sl.length(); i++) {
                JSONObject s = sl.optJSONObject(i);
                if (s == null) continue;
                long se = s.optLong("end", 0);
                double h = s.optLong("minutes", 0) / 60.0;
                if (se >= start && se < start + 14 * 3_600_000L && h > 1) { sleep = h; o.put("sleep_src", "watch"); }
            }
        } catch (Throwable ignored) {}
        if (sleep > 0) o.put("sleep_h", Math.round(sleep * 10) / 10.0);
        o.put("late_min", lateMinutes(ev, start));
        o.put("phone_min", onMinutes(ev, start, end));
        try { long st = HealthData.steps(c, start, end); if (st > 0) o.put("steps", st); } catch (Throwable ignored) {}
        try {
            double sp = 0;
            for (JSONObject e : Money.expenses(c)) { long t = e.optLong("t"); if (t >= start && t < end) sp += e.optDouble("amount"); }
            o.put("spent", Math.round(sp));
        } catch (Throwable ignored) {}
        try { o.put("coughs", CoughLog.count(c, d, "cough")); } catch (Throwable ignored) {}
        try { Duty.Roster r = Duty.load(c); if (Duty.ready(r)) o.put("duty", r.isOn(Duty.ME, d)); } catch (Throwable ignored) {}
        return o;
    }

    /** Screen on (1) / off (0) moments, oldest first, from Android's usage events (needs the usage permission). */
    static List<long[]> screenEvents(Context c, long from, long to) {
        List<long[]> out = new ArrayList<>();
        if (android.os.Build.VERSION.SDK_INT < 28) return out;
        try {
            UsageStatsManager um = c.getSystemService(UsageStatsManager.class);
            if (um == null) return out;
            UsageEvents e = um.queryEvents(from, to);
            UsageEvents.Event x = new UsageEvents.Event();
            while (e != null && e.hasNextEvent()) {
                e.getNextEvent(x);
                int t = x.getEventType();
                if (t == UsageEvents.Event.SCREEN_INTERACTIVE) out.add(new long[]{x.getTimeStamp(), 1});
                else if (t == UsageEvents.Event.SCREEN_NON_INTERACTIVE) out.add(new long[]{x.getTimeStamp(), 0});
            }
        } catch (Exception ignored) {}
        return out;
    }

    // ---------------------------------------------------------------- pure (desk-tested)

    /** The night's sleep from 9 pm before the day to noon of the day, in hours (0 when unknown): the biggest run of screen-off time, short glances joined. */
    static final long WAKE_MS = 10 * 60_000L;

    static double sleepHours(List<long[]> ev, long dayStart) {
        long from = dayStart - 3 * 3_600_000L, to = dayStart + 12 * 3_600_000L, best = 0, block = 0, lastEnd = -1;
        long offAt = -1;
        for (long[] e : ev) {
            if (e[1] == 0) { if (offAt < 0) offAt = e[0]; }
            else if (offAt >= 0) {
                long a = Math.max(offAt, from), b = Math.min(e[0], to);
                if (b > a) {
                    // (Anil, 20 Dec: 3.1 h looked too short) a glance under 10 min (time, a notification) does not end the night; its minutes are not counted
                    block = lastEnd >= 0 && a - lastEnd < WAKE_MS ? block + (b - a) : b - a;
                    lastEnd = b;
                    best = Math.max(best, block);
                }
                offAt = -1;
            }
        }
        if (best < 2 * 3_600_000L) return 0; // (no real sleep stretch seen: unknown, not "no sleep")
        return Math.min(14, best / 3_600_000.0);
    }

    /** Screen-on minutes between 11 pm the night before and 4 am of the day. */
    static long lateMinutes(List<long[]> ev, long dayStart) {
        return onBetween(ev, dayStart - 3_600_000L, dayStart + 4 * 3_600_000L) / 60_000L;
    }

    static long onMinutes(List<long[]> ev, long from, long to) { return onBetween(ev, from, to) / 60_000L; }

    private static long onBetween(List<long[]> ev, long from, long to) {
        long sum = 0, onAt = -1;
        for (long[] e : ev) {
            if (e[1] == 1) { if (onAt < 0) onAt = e[0]; }
            else if (onAt >= 0) {
                long a = Math.max(onAt, from), b = Math.min(e[0], to);
                if (b > a) sum += b - a;
                onAt = -1;
            }
        }
        return sum;
    }

    /** S2 / S17: short lines about his last days for the think (English, for the AI). Only what the numbers show clearly. */
    static List<String> patterns(List<JSONObject> days, boolean sleepOn, boolean moneyOn, boolean healthOn) {
        List<String> out = new ArrayList<>();
        List<JSONObject> week = days.size() > 7 ? days.subList(days.size() - 7, days.size()) : days;
        if (sleepOn) {
            double sum = 0; int n = 0; double before = 0; int nb = 0, nOther = 0; double other = 0;
            for (int i = 0; i < days.size(); i++) {
                JSONObject d = days.get(i);
                if (!d.has("sleep_h")) continue;
                double h = d.optDouble("sleep_h");
                if (week.contains(d)) { sum += h; n++; }
                boolean dutyDay = d.optBoolean("duty", false);
                if (dutyDay) { before += h; nb++; } else if (d.has("duty")) { other += h; nOther++; }
            }
            if (n >= 3) out.add(String.format(Locale.ENGLISH, "sleep: about %.1f h a night over the last %d nights", sum / n, n));
            if (nb >= 2 && nOther >= 2 && other / nOther - before / nb >= 0.8)
                out.add(String.format(Locale.ENGLISH, "sleep before duty days is shorter: %.1f h vs %.1f h on other days", before / nb, other / nOther));
            int late = 0;
            for (JSONObject d : week) if (d.optLong("late_min") >= 30) late++;
            if (late >= 3) out.add("phone used after 11 pm (30+ min) on " + late + " of the last " + week.size() + " nights");
        }
        if (healthOn) {
            int since = 0;
            for (int i = days.size() - 1; i >= 0; i--) {
                JSONObject d = days.get(i);
                if (!d.has("steps")) { since = -1; break; }
                if (d.optLong("steps") >= 4000) break;
                since++;
            }
            if (since >= 3) out.add("fewer than 4000 steps on each of the last " + since + " days");
            int cough = 0;
            for (JSONObject d : week) if (d.optInt("coughs") >= 10) cough++;
            if (cough >= 3) out.add("many coughs (10+) on " + cough + " of the last " + week.size() + " days");
        }
        if (moneyOn) {
            double we = 0, wd = 0; int nwe = 0, nwd = 0;
            for (JSONObject d : days) {
                if (!d.has("spent")) continue;
                int w = d.optInt("wd");
                if (w >= 6) { we += d.optDouble("spent"); nwe++; } else { wd += d.optDouble("spent"); nwd++; }
            }
            if (nwe >= 2 && nwd >= 3 && wd > 0 && (we / nwe) >= 1.5 * (wd / nwd) && we / nwe >= 300)
                out.add(String.format(Locale.ENGLISH, "weekend spending is high: about Rs %.0f a weekend day vs Rs %.0f a weekday", we / nwe, wd / nwd));
        }
        if (sleepOn && moneyOn) { // S17: one thing joined with another, only when clear
            double sShort = 0, sOk = 0; int nShort = 0, nOk = 0;
            for (JSONObject d : days) {
                if (!d.has("sleep_h") || !d.has("spent")) continue;
                if (d.optDouble("sleep_h") < 6) { sShort += d.optDouble("spent"); nShort++; } else { sOk += d.optDouble("spent"); nOk++; }
            }
            if (nShort >= 2 && nOk >= 2 && sOk > 0 && sShort / nShort >= 1.4 * (sOk / nOk) && sShort / nShort >= 300)
                out.add(String.format(Locale.ENGLISH, "on short-sleep days (<6 h) he spends more: Rs %.0f vs Rs %.0f", sShort / nShort, sOk / nOk));
        }
        if (sleepOn && healthOn) {
            double stShort = 0, stOk = 0; int nShort = 0, nOk = 0;
            for (JSONObject d : days) {
                if (!d.has("sleep_h") || !d.has("steps")) continue;
                if (d.optDouble("sleep_h") < 6) { stShort += d.optLong("steps"); nShort++; } else { stOk += d.optLong("steps"); nOk++; }
            }
            if (nShort >= 2 && nOk >= 2 && stOk > 0 && stShort / nShort <= 0.7 * (stOk / nOk))
                out.add(String.format(Locale.ENGLISH, "on short-sleep days he walks less: %.0f vs %.0f steps", stShort / nShort, stOk / nOk));
        }
        return out;
    }

    /** Today so far, one line for the think: screen-on minutes, late use last night, battery. */
    static String todayLine(Context c) {
        try {
            ZoneId z = ZoneId.systemDefault();
            long start = LocalDate.now().atStartOfDay(z).toInstant().toEpochMilli();
            List<long[]> ev = screenEvents(c, start - 6 * 3_600_000L, System.currentTimeMillis());
            ev.add(new long[]{System.currentTimeMillis(), 0}); // (an open "on" counts till now)
            int[] b = battery(c);
            double sl = sleepHours(ev, start);
            return "today: phone screen on " + onMinutes(ev, start, System.currentTimeMillis()) + " min so far; after 11 pm last night "
                    + lateMinutes(ev, start) + " min" + (sl > 0 ? String.format(Locale.ENGLISH, "; last night's sleep by the screen ≈ %.1f h", sl) : "")
                    + "; battery " + b[0] + "%" + (b[1] == 1 ? " (charging)" : "");
        } catch (Exception e) {
            return "";
        }
    }
}
