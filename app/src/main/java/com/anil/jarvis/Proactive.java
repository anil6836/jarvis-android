package com.anil.jarvis;

import android.Manifest;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.os.Handler;
import android.os.Looper;
import android.provider.CalendarContract;
import android.provider.CallLog;
import android.provider.ContactsContract;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Jarvis speaking up on his own, about every 15 minutes: meetings coming up, rain this morning,
 * someone close not called for a while, a usual habit, water breaks, price alerts, and the
 * weekly notes summary. Quiet at night, during calls and in Do Not Disturb.
 */
public class Proactive extends BroadcastReceiver {
    static final String ACTION = "com.anil.jarvis.PROACTIVE";

    static void schedule(Context c) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am == null) return;
        PendingIntent pi = PendingIntent.getBroadcast(c, 77, new Intent(c, Proactive.class).setAction(ACTION),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        am.setInexactRepeating(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 60000,
                AlarmManager.INTERVAL_FIFTEEN_MINUTES, pi);
    }

    @Override public void onReceive(Context c, Intent i) {
        PendingResult pr = goAsync();
        Context app = c.getApplicationContext();
        // tick() can do slow network work (prices, weather, cricket); a broadcast held past ~60 s gets the
        // whole process killed (taking the wake-word service with it), so let go of it after 8 s and
        // let the work thread carry on by itself.
        AtomicBoolean finished = new AtomicBoolean(false);
        Runnable finishOnce = () -> { if (finished.compareAndSet(false, true)) pr.finish(); };
        new Handler(Looper.getMainLooper()).postDelayed(finishOnce, 8000);
        new Thread(() -> {
            try { tick(app); } catch (Throwable ignored) {} finally { finishOnce.run(); }
        }, "jarvis-proactive").start();
    }

    private static SharedPreferences state(Context c) {
        return c.getSharedPreferences("jarvis_proactive", Context.MODE_PRIVATE);
    }

    private static boolean has(Context c, String perm) {
        return c.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    private static String today() {
        Calendar k = Calendar.getInstance();
        return k.get(Calendar.YEAR) + "-" + k.get(Calendar.DAY_OF_YEAR);
    }

    /** Once a day per key. */
    private static boolean onceToday(Context c, String key) {
        SharedPreferences s = state(c);
        String t = today();
        if (t.equals(s.getString(key, ""))) return false;
        s.edit().putString(key, t).apply();
        return true;
    }

    static void tick(Context c) {
        if (CarBox.on(c)) return; // 🚗 the car's box: no remarks of the phone's own (his day, prices, diary: on his phone, C8)
        pruneSeen(c);
        // 📷 B7 first, while the alarm still holds the phone awake (it takes its own hold for its few minutes): on the charger with
        // the screen off, reading his photos' printed words on the phone
        // (📷 words and 👤 people take turns each quarter hour; whichever starts, the other waits)
        if ((System.currentTimeMillis() / (15 * 60_000L)) % 2 == 0) { try { PhotoText.tick(c); } catch (Throwable ignored) {} try { FacePhotos.tick(c); } catch (Throwable ignored) {} }
        else { try { FacePhotos.tick(c); } catch (Throwable ignored) {} try { PhotoText.tick(c); } catch (Throwable ignored) {} }
        try { Automations.tick(c); } catch (Throwable ignored) {} // his own rules first (before the slow fetches), even with Jarvis's own ideas off
        try { Guard.watch(c); } catch (Throwable ignored) {}       // on the phone at home: tell him if the guard stopped
        Prefs p = new Prefs(c);
        Health.recordStepBaseline(c);
        JarvisWidget.refresh(c);
        try { Weekly.maybeNotify(c, p); } catch (Throwable ignored) {}
        boolean hush = p.night() || CallControl.busyWithCall() || dnd(c) || Rest.resting(c);
        try { Birthdays.tick(c, p, hush); } catch (Throwable ignored) {}
        try { Duty.tick(c, p, hush); } catch (Throwable ignored) {}
        try { Rest.tick(c, p, hush); } catch (Throwable ignored) {}
        try { CoughLog.remedyTick(c, p, hush); } catch (Throwable ignored) {} // home remedies on cough days
        try { CoughLog.morningTick(c, p); } catch (Throwable ignored) {}         // the night's coughs / snoring, once in the morning
        try { Plans.tick(c, p, hush || MainActivity.busyTalking()); } catch (Throwable ignored) {}
        try { Ride.tick(c, p, hush || MainActivity.busyTalking()); } catch (Throwable ignored) {}
        try { Exercise.tick(c, p, hush || MainActivity.busyTalking()); } catch (Throwable ignored) {}
        try { Debts.tick(c, p, hush); } catch (Throwable ignored) {}
        try { House.tick(c, p, hush); } catch (Throwable ignored) {}         // 🥛 the milk bill on the 1st, the 5th / 10th; the tablet's entries
        try { Car.tick(c, p, hush); } catch (Throwable ignored) {}           // 🚗 the car's service before it is due; last month's note on the 1st
        try { Expiry.tick(c, p, hush); } catch (Throwable ignored) {}
        try { LeaveJobs.tick(c, p, hush); } catch (Throwable ignored) {}    // 🗓️ B5: a leave day's jobs in the morning, "అయ్యాయా?" in the evening
        try { Lent.tick(c, p, hush); } catch (Throwable ignored) {}         // a thing lent a month ago, once
        try { AutoAsk.tick(c, hush || MainActivity.busyTalking()); } catch (Throwable ignored) {} // 🪄 after a trip / a festival's evening: "వీడియో చేయాలా?" once
        try { DutyMode.tick(c); } catch (Throwable ignored) {}              // duty mode by itself when a duty starts (his choice)
        try { HealthWeek.tick(c); } catch (Throwable ignored) {}            // W49: Sunday evening's health graph
        try { Wellness.monthlyBodyTick(c); } catch (Throwable ignored) {}   // W45: the month's weight / body fat, once early in the month
        try { Wellness.refreshHeight(c, false); } catch (Throwable ignored) {} // his height from Samsung Health (the step length), once a day
        try { DataUse.tick(c, p, hush); } catch (Throwable ignored) {}
        try { Monthly.maybeMake(c); } catch (Throwable ignored) {} // last month's PDF on the 1st
        try { Diary.tick(c, p, hush || MainActivity.busyTalking()); } catch (Throwable ignored) {}
        // these fetch from the internet, so after the quick ones
        try { Holidays.tick(c, p, hush); } catch (Throwable ignored) {}
        try { LocalNews.tick(c, p, hush || MainActivity.busyTalking()); } catch (Throwable ignored) {}
        try { Prices.tick(c, p, hush || MainActivity.busyTalking()); } catch (Throwable ignored) {}
        try { WebLook.tick(c, p, hush || MainActivity.busyTalking()); } catch (Throwable ignored) {}
        try { Everyday.tick(c, p, hush || MainActivity.busyTalking()); } catch (Throwable ignored) {} // storm check fetches too
        try { Travel.weatherTick(c); } catch (Throwable ignored) {}          // phase 5 (W53 / W69): rain in ~30 minutes, great heat (his own switches)
        try { Travel.serviceTick(c); } catch (Throwable ignored) {}          // O44: the bike's service is near / due
        try { HomeArrival.arm(c); } catch (Throwable ignored) {}            // W64: the circle around his home (kept set)
        try { WatchExtras.calTick(c); } catch (Throwable ignored) {}        // W55: his duty days in the phone's calendar (his choice)
        try { Day5.sleepTick(c); } catch (Throwable ignored) {}             // W67: sleep owed after a duty, a nap on the wrist
        try { Day5.diaryTick(c); } catch (Throwable ignored) {}             // W72: the night diary card on the wrist
        try { Journey.tick(c); } catch (Throwable ignored) {}               // W81: the journey guard's checks (also its own alarms)
        try { Power.sample(c); } catch (Throwable ignored) {}               // V12: what has been running (camera, GPS, mic...) since the last look
        try { Companion.tick(c, p, hush || MainActivity.busyTalking()); } catch (Throwable ignored) {} // V14: a caring word after a duty / a long ride
        try { Forecast.tick(c, p, hush); } catch (Throwable ignored) {}     // V15: "ఇలాగే కొనసాగితే", evenings, only when something is red
        if (!hush) { try { LaterBox.remindTick(c, p); } catch (Throwable ignored) {} } // 📬 waited an hour and he is free: one "చదవమంటారా?" (its own switch)
        try { Mind.tick(c, p, hush); } catch (Throwable ignored) {}         // 🧠 Jarvis సొంత ఆలోచన (its own switch, off by default)
        if (!p.proactive()) return;
        try { HabitAuto.tick(c, p, hush); } catch (Throwable ignored) {} // 🔁 E: "రోజూ నేనే చేయనా?" (once per habit)
        boolean quiet = hush;
        Calendar now = Calendar.getInstance();
        int hour = now.get(Calendar.HOUR_OF_DAY);

        if (!quiet) meetingSoon(c, p);
        if (!quiet && hour >= 7 && hour < 10) rainToday(c, p);
        if (!quiet && hour >= 19 && hour < 21) callNudge(c, p);
        if (!quiet) habit(c, p, now);
        if (!quiet) { try { Patterns.evening(c, p); } catch (Throwable ignored) {} } // a routine learnt from his calls, offered as an automation
        if (!quiet) Health.waterTick(c, p);
        priceAlerts(c, p, quiet);
        if (now.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY && hour >= 19 && hour < 22) weeklyNotes(c);
        if (!quiet && hour >= 9 && hour < 12) billsDue(c, p);
        if (!quiet && hour >= 19 && hour < 21 && onceToday(c, "budget")) Life.budgetCheck(c, p);
        if (!quiet && hour >= 19 && hour < 21 && onceToday(c, "savings")) Life.savingsCheck(c, p);
        if (!quiet) Life.limitTick(c, p);
        if (!quiet) Life.cricketTick(c, p);
        if (!quiet && p.nightSummary() && (hour == 21 && now.get(Calendar.MINUTE) >= 30 || hour == 22) && onceToday(c, "night_summary")) {
            runOrLater(c, "రాత్రి సారాంశం: day_summary తో ఈరోజు ఏం జరిగిందో, calendar_events మరియు list_reminders తో రేపు ఏం ఉందో 4-5 వాక్యాల్లో చెప్పు.");
        }
    }

    /** "Already told" marks for bills (bill_…) and meetings (ev_…) hold the time they were set; drop ones older than 2 days. */
    private static void pruneSeen(Context c) {
        try {
            SharedPreferences s = state(c);
            long now = System.currentTimeMillis();
            SharedPreferences.Editor e = null;
            for (Map.Entry<String, ?> en : s.getAll().entrySet()) {
                String k = en.getKey();
                if (!k.startsWith("bill_") && !k.startsWith("ev_")) continue;
                Object v = en.getValue();
                if (e == null) e = s.edit();
                if (v instanceof Long) {
                    if (now - (Long) v > 2 * 86400000L) e.remove(k);
                } else {
                    e.putLong(k, now); // older marks were plain true: date them now so they age out
                }
            }
            if (e != null) e.apply();
        } catch (Exception ignored) {}
    }

    /**
     * Jarvis can ask him now and take his spoken answer: on his phone the top card (Jarvis's screen access on) or the panel
     * he already has open; on the home tablet the panel.
     */
    static boolean canAsk(Context c) {
        if (new Prefs(c).homeMode()) return android.provider.Settings.canDrawOverlays(c);
        return JarvisAccessibility.enabled() || SheetActivity.idleOpen() && android.provider.Settings.canDrawOverlays(c);
    }

    /**
     * Jarvis does something on his own (nightly summary, arriving somewhere, an automation): on the top card (voice only
     * when locked); the panel only on the tablet, or when he has it open already. False: not now (the caller leaves it).
     */
    static boolean run(Context c, String command) {
        if (MainActivity.busyTalking()) return false;
        if (new Prefs(c).homeMode() || SheetActivity.idleOpen()) { // (the tablet, or the panel he opened and is quiet: as before)
            if (!android.provider.Settings.canDrawOverlays(c)) return false;
            try {
                c.startActivity(new Intent(c, SheetActivity.class).putExtra(SheetActivity.EXTRA_RUN, command)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                return true;
            } catch (Exception e) {
                return false;
            }
        }
        return TopCard.jarvis(c, TopCard.RUN, command, null, null, () -> runLater(c, command, null, command.hashCode()));
    }

    /** run(), else a notification that has Jarvis do it when he taps it. */
    static void runOrLater(Context c, String command) {
        if (!run(c, command)) runLater(c, command, null, command.hashCode());
    }

    /** A job left for later: its notification, tapped, opens Jarvis and he does it (label: what it shows). */
    static void runLater(Context c, String command, String label, int id) {
        try {
            Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra(MainActivity.EXTRA_ASK, command).putExtra(MainActivity.EXTRA_LABEL, label == null ? "🤖 " + command : label);
            PendingIntent pi = PendingIntent.getActivity(c, id, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            android.app.NotificationManager nm = c.getSystemService(android.app.NotificationManager.class);
            nm.createNotificationChannel(new android.app.NotificationChannel("jarvis_auto", "Jarvis ఆటోమేషన్లు", android.app.NotificationManager.IMPORTANCE_DEFAULT));
            String title = label == null ? "🤖 Jarvis" : label;
            nm.notify(id, new android.app.Notification.Builder(c, "jarvis_auto")
                    .setSmallIcon(android.R.drawable.ic_popup_reminder).setContentTitle(title)
                    .setContentText(label == null ? command : "నొక్కితే Jarvis చేస్తాడు")
                    .setStyle(new android.app.Notification.BigTextStyle().bigText((label == null ? command + "\n" : "") + "నొక్కితే Jarvis చేస్తాడు"))
                    .setContentIntent(pi).setAutoCancel(true).build());
        } catch (Exception ignored) {}
    }

    /** A question left for later: its notification, tapped, has the panel ask it again (his tap, so the panel may open). */
    static void askLater(Context c, String text, String question, String context) {
        String all = (text + (question == null || question.isEmpty() ? "" : " " + question)).trim();
        Intent tap = null;
        if (question != null && !question.isEmpty())
            tap = new Intent(c, SheetActivity.class).putExtra(SheetActivity.EXTRA_ANNOUNCE, text)
                    .putExtra(SheetActivity.EXTRA_ANNOUNCE_ASK, question)
                    .putExtra(SheetActivity.EXTRA_ANNOUNCE_CONTEXT, context == null ? "" : context)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try { Reminders.notify(c, "Jarvis", all, all.hashCode(), tap); } catch (Exception ignored) {}
    }

    /** Bills due today or tomorrow, found in SMS: said once per bill. */
    private static void billsDue(Context c, Prefs p) {
        if (!onceToday(c, "bills")) return;
        JSONArray due = Life.billsDue(c);
        long tomorrowEnd = Life.dayStart() + 2 * 86400000L;
        int told = 0;
        for (int i = 0; i < due.length() && told < 3; i++) {
            JSONObject b = due.optJSONObject(i);
            if (b == null || b.optLong("due_ms") >= tomorrowEnd) continue;
            String key = "bill_" + b.optString("from") + b.optLong("due_ms");
            if (state(c).contains(key)) continue;
            state(c).edit().putLong(key, System.currentTimeMillis()).apply();
            boolean today = b.optLong("due_ms") < Life.dayStart() + 86400000L;
            say(c, p.name() + ", " + b.optString("from") + " బిల్ " + (b.optString("amount").isEmpty() ? "" : b.optString("amount") + " రూపాయలు ")
                    + (today ? "ఈరోజే" : "రేపు") + " కట్టాలి.", null, null);
            told++;
        }
    }

    private static boolean dnd(Context c) {
        android.app.NotificationManager nm = c.getSystemService(android.app.NotificationManager.class);
        return nm != null && nm.getCurrentInterruptionFilter() > android.app.NotificationManager.INTERRUPTION_FILTER_ALL;
    }

    /** Speaks up. With a question, the top card asks it (voice only when locked) so Anil can answer by voice. */
    /** Returns true when the card (or the voice-only talk, or the panel he has open) took it; false when only told. */
    static boolean say(Context c, String text, String question, String context) {
        MindStore.said(c, text + (question == null ? "" : " " + question)); // 🧠 S42
        // (Anil, 22 Oct: the panel only when he calls "Jarvis"; a question comes as the top card, or by voice when locked)
        if (question != null && !MainActivity.busyTalking() && !DutyMode.on(c)) {
            if (new Prefs(c).homeMode() || SheetActivity.idleOpen()) { // (the tablet, or the panel he opened and is quiet: it asks there)
                if (android.provider.Settings.canDrawOverlays(c)) {
                    try {
                        c.startActivity(new Intent(c, SheetActivity.class)
                                .putExtra(SheetActivity.EXTRA_ANNOUNCE, text)
                                .putExtra(SheetActivity.EXTRA_ANNOUNCE_ASK, question)
                                .putExtra(SheetActivity.EXTRA_ANNOUNCE_CONTEXT, context == null ? "" : context)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                        return true;
                    } catch (Exception ignored) {}
                }
            } else if (TopCard.jarvis(c, TopCard.ASK, text, question, context == null ? "" : context,
                    () -> told(c, text, question, context))) return true;
        }
        told(c, text, question, context);
        return false;
    }

    /** Not asked now: a notification (a question: tapped, the panel asks it) and, unless at work, said once. */
    private static void told(Context c, String text, String question, String context) {
        askLater(c, text, question, context);
        if (!DutyMode.on(c)) Announcer.chat(c, text + (question == null ? "" : " " + question)); // (at work: the notification only)
    }

    // ---------------------------------------------------------------- meetings

    private static void meetingSoon(Context c, Prefs p) {
        if (!has(c, Manifest.permission.READ_CALENDAR)) return;
        long now = System.currentTimeMillis();
        long from = now + 15 * 60000L, to = now + 40 * 60000L;
        android.net.Uri.Builder b = CalendarContract.Instances.CONTENT_URI.buildUpon();
        android.content.ContentUris.appendId(b, from);
        android.content.ContentUris.appendId(b, to);
        try (Cursor cur = c.getContentResolver().query(b.build(),
                new String[]{CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE,
                        CalendarContract.Instances.BEGIN, CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.ALL_DAY},
                null, null, CalendarContract.Instances.BEGIN)) {
            while (cur != null && cur.moveToNext()) {
                if (cur.getInt(4) == 1) continue;
                long begin = cur.getLong(2);
                if (begin < from) continue;
                String key = "ev_" + cur.getLong(0) + "_" + begin;
                if (state(c).contains(key)) continue;
                state(c).edit().putLong(key, System.currentTimeMillis()).apply();
                int mins = Math.round((begin - now) / 60000f);
                String where = cur.getString(3);
                say(c, p.name() + ", " + mins + " నిమిషాల్లో \"" + cur.getString(1) + "\""
                        + (where == null || where.isEmpty() ? "." : ", " + where + " లో."), null, null);
                return;
            }
        } catch (Exception ignored) {}
    }

    // ---------------------------------------------------------------- rain

    private static void rainToday(Context c, Prefs p) {
        if (!onceToday(c, "rain")) return;
        try {
            JSONObject w = new JSONObject(Tools.weatherJson(c, ""));
            JSONArray days = w.optJSONArray("forecast");
            if (days == null || days.length() == 0) return;
            int chance = days.getJSONObject(0).optInt("rain_chance_pct", 0);
            StringBuilder b = new StringBuilder();
            if (chance >= 50) b.append("ఈరోజు వర్షం పడే అవకాశం ").append(chance).append(" శాతం ఉంది. బయటికి వెళ్తే గొడుగు తీసుకెళ్లండి. ");
            String severe = Life.severeToday(c);
            if (severe != null) b.append(severe).append(" ");
            JSONObject air = Life.air(c);
            if (air != null && air.optInt("us_aqi") > 150) {
                b.append("గాలి నాణ్యత బాగాలేదు (AQI ").append(air.optInt("us_aqi")).append("). బయటికి వెళ్తే మాస్క్ పెట్టుకోండి.");
            }
            if (b.length() > 0) say(c, p.name() + ", " + b.toString().trim(), null, null);
        } catch (Exception ignored) {}
    }

    // ---------------------------------------------------------------- people

    private static String last10(String n) {
        String d = n == null ? "" : n.replaceAll("[^0-9]", "");
        return d.length() > 10 ? d.substring(d.length() - 10) : d;
    }

    /** A starred (favourite) contact not called for 7+ days: offer to call. */
    private static void callNudge(Context c, Prefs p) {
        if (!has(c, Manifest.permission.READ_CONTACTS) || !has(c, Manifest.permission.READ_CALL_LOG)) return;
        if (!onceToday(c, "call_nudge")) return;
        Map<String, String> starred = new HashMap<>();
        try (Cursor cur = c.getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER},
                ContactsContract.CommonDataKinds.Phone.STARRED + " = 1", null, null)) {
            while (cur != null && cur.moveToNext()) starred.put(last10(cur.getString(1)), cur.getString(0));
        } catch (Exception ignored) {}
        if (starred.isEmpty()) return;
        Map<String, Long> lastCall = new HashMap<>();
        long oldest = Long.MAX_VALUE;
        try (Cursor cur = c.getContentResolver().query(CallLog.Calls.CONTENT_URI,
                new String[]{CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.DURATION}, null, null, CallLog.Calls.DATE + " DESC")) {
            while (cur != null && cur.moveToNext()) {
                long d = cur.getLong(1);
                oldest = Math.min(oldest, d);
                if (cur.getLong(2) <= 0) continue; // unanswered calls don't count
                String k = last10(cur.getString(0));
                if (!lastCall.containsKey(k)) lastCall.put(k, d);
            }
        } catch (Exception ignored) {}
        long now = System.currentTimeMillis();
        String who = null;
        long longest = 0;
        for (Map.Entry<String, String> e : starred.entrySet()) {
            Long d = lastCall.get(e.getKey());
            if (d == null) continue; // not in the log at all: no reliable date
            long gap = now - d;
            if (gap > 7 * 86400000L && gap > longest) { longest = gap; who = e.getValue(); }
        }
        if (who == null) return;
        long days = longest / 86400000L;
        say(c, p.name() + ", " + who + " తో " + days + " రోజులుగా మాట్లాడలేదు.", "కాల్ చేయమంటారా?",
                " [suggestion: call " + who + " with call_contact if he says yes]");
    }

    // ---------------------------------------------------------------- habits

    private static void habit(Context c, Prefs p, Calendar now) {
        JSONObject h = Habits.suggestion(c, now);
        if (h == null) return;
        String key = "habit_" + h.optString("key");
        if (!onceToday(c, key)) return;
        say(c, p.name() + ", " + h.optString("text"), h.optString("question"), " [suggestion: " + h.optString("action") + " if he says yes]");
    }

    // ---------------------------------------------------------------- prices

    private static final Pattern FIRST_NUMBER = Pattern.compile("\\d[\\d,]*(?:\\.\\d+)?");

    private static void priceAlerts(Context c, Prefs p, boolean quiet) {
        List<JSONObject> alerts = Notes.list(c, "price_alerts");
        if (alerts.isEmpty() || p.apiKey().isEmpty()) return;
        long last = state(c).getLong("price_check", 0);
        if (System.currentTimeMillis() - last < 3 * 3600000L) return;
        // at most 3 look-ups per check, taking turns so every alert gets checked, not only the first 3
        int n = alerts.size();
        int start = Math.floorMod(state(c).getInt("price_offset", 0), n);
        int count = Math.min(3, n);
        state(c).edit().putLong("price_check", System.currentTimeMillis())
                .putInt("price_offset", (start + count) % n).apply();
        for (int j = 0; j < count; j++) {
            JSONObject a = alerts.get((start + j) % n);
            try {
                String item = a.optString("item");
                String ans = Brain.oneShot(p, "You look up live prices on the web. Reply with only the number, no words, no currency sign.",
                        "Current price in India, in INR, of: " + item + ". Only the number.", null, true);
                // first number only: "₹7,150 per gram (22K)" is 7150, not 715022
                Matcher num = FIRST_NUMBER.matcher(ans == null ? "" : ans);
                if (!num.find()) continue;
                double price = Double.parseDouble(num.group().replace(",", ""));
                double target = a.optDouble("target");
                boolean below = "below".equals(a.optString("when"));
                if (below ? price <= target : price >= target) {
                    Notes.remove(c, "price_alerts", "id", a.optString("id"));
                    String t = p.name() + ", " + item + " ధర ఇప్పుడు " + Math.round(price) + " రూపాయలు. మీరు చెప్పిన "
                            + Math.round(target) + (below ? " కి తగ్గింది." : " దాటింది.");
                    if (quiet) Reminders.notify(c, "ధర హెచ్చరిక", t, t.hashCode());
                    else say(c, t, null, null);
                }
            } catch (Exception ignored) {}
        }
    }

    // ---------------------------------------------------------------- weekly notes

    private static void weeklyNotes(Context c) {
        Calendar k = Calendar.getInstance();
        String week = k.get(Calendar.YEAR) + "-" + k.get(Calendar.WEEK_OF_YEAR);
        if (week.equals(state(c).getString("notes_week", ""))) return;
        long since = System.currentTimeMillis() - 7 * 86400000L;
        int n = 0;
        for (JSONObject o : Notes.list(c, "notes")) if (o.optLong("t") >= since) n++;
        if (n == 0) return;
        state(c).edit().putString("notes_week", week).apply();
        android.app.NotificationManager nm = c.getSystemService(android.app.NotificationManager.class);
        if (nm == null) return;
        nm.createNotificationChannel(new android.app.NotificationChannel("jarvis_reminders", "Jarvis రిమైండర్లు",
                android.app.NotificationManager.IMPORTANCE_HIGH));
        PendingIntent open = PendingIntent.getActivity(c, 78, new Intent(c, MainActivity.class)
                        .putExtra(MainActivity.EXTRA_ASK, "ఈ వారం నా నోట్స్ సారాంశం చెప్పు").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(78, new android.app.Notification.Builder(c, "jarvis_reminders")
                .setSmallIcon(android.R.drawable.ic_menu_agenda)
                .setContentTitle("ఈ వారం " + n + " నోట్స్")
                .setContentText("సారాంశం వినడానికి నొక్కండి")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build());
    }
}
