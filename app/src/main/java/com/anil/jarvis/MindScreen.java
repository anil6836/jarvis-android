package com.anil.jarvis;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * 🧠 S31 / S33 / S34 / S35 / S14: Jarvis reads the words on the screen (Android's accessibility text, never a picture;
 * password boxes left out) in two cases:
 * 🧾 a booking / shopping app is in front (IRCTC, redBus, BookMyShow, flights, hotels, Amazon, Flipkart…): at the
 * passenger / seat / review / checkout screen it checks once — right date vs his duty, AM / PM, station, names, count,
 * a cheaper / better option, a too-good-to-be-true seller — and shows ❌ / 💡 / ✅ on a card before he pays. The payment page
 * itself (UPI / card / OTP) is never read. A "booked / PNR" screen is kept so the trip is remembered (S35).
 * 🖥️ "నా స్క్రీన్ చూడు" (his tap / words, 15 minutes at most): any app except bank / payment apps, a tip when something
 * can be done better. One AI look each, on his thinking model and inside his daily limit.
 */
final class MindScreen {
    private MindScreen() {}

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final ExecutorService work = Executors.newSingleThreadExecutor();
    private static volatile String frontPkg = "";
    private static volatile boolean polling;
    private static volatile long coachUntil;
    private static volatile String coachTask = "";
    private static String lastHash = "", checkedHash = "", coachedHash = "";
    private static long lastCheckAt, lastCoachAt;
    private static int coachLooks;
    static final long COACH_GAP_MS = 90_000L;
    static final int COACH_MAX = 8;

    /** Never looked at (pure): the notification panel / lock screen (other people's messages, OTP), home screens, call screens. (Anil, 20 Dec: the coach read systemui) */
    static boolean skipPkg(String pkg) {
        String p = pkg == null ? "" : pkg.toLowerCase(Locale.ROOT);
        return p.isEmpty() || p.equals("com.android.systemui") || p.contains("launcher") || p.contains("incallui") || p.contains("keyguard")
                || p.equals("com.android.server.telecom") || p.contains(".aodservice") || p.equals("android");
    }

    /** Private words on the screen (pure): the payment step, OTP / codes, passwords → never read or sent. */
    static boolean privateScreen(String text) {
        if (payPage(text)) return true;
        String t = text == null ? "" : text.toLowerCase(Locale.ROOT);
        return t.matches("(?s).*(one[- ]?time password|verification code|security code|passcode|password|enter (your |the )?(\\d[- ]digit )?pin|upi pin|atm pin|\\bm-?pin\\b|(set|confirm|new) pin|ఓటీపీ|పాస్‌వర్డ్|వెరిఫికేషన్ కోడ్).*");
    }

    /** Booking / travel apps (S31). */
    static boolean bookingApp(String pkg) {
        String p = pkg == null ? "" : pkg.toLowerCase(Locale.ROOT);
        return p.matches(".*(cris\\.org\\.in|irctc|redbus|abhibus|tsrtc|tgsrtc|apsrtc|ksrtc|confirmtkt|ixigo|makemytrip|goibibo|cleartrip|easemytrip"
                + "|yatra|bookmyshow|\\.bms|paytminsider|district|pvr|inox|cinepolis|indigo|airindia|akasaair|spicejet|oyo|agoda|booking\\.com|airbnb|uber|olacabs|rapido).*");
    }

    /** Shopping apps (S33 / S34). */
    static boolean shopApp(String pkg) {
        String p = pkg == null ? "" : pkg.toLowerCase(Locale.ROOT);
        return p.matches(".*(amazon\\.mshop|in\\.amazon|flipkart|meesho|myntra|ajio|nykaa|tatacliq|croma|reliancedigital|jiomart|snapdeal|shopsy|blinkit|zepto|bigbasket|swiggy\\.instamart).*");
    }

    /** The payment step: never read (pure). */
    static boolean payPage(String text) {
        String t = text == null ? "" : text.toLowerCase(Locale.ROOT);
        return t.matches("(?s).*(\\bupi\\b|upi id|card number|cvv|net ?banking|enter otp|\\botp\\b|debit card|credit card|pay using|choose payment|payment method|\\bvpa\\b|ifsc).*");
    }

    private static final Pattern REVIEW = Pattern.compile("(?is).*(review|confirm|summary|passenger details|traveller details|add passenger|seat selection|"
            + "select seats?|boarding point|proceed to pay|make payment|continue to pay|fare details|fare summary|total fare|total amount|"
            + "order summary|place order|proceed to buy|checkout|deliver to|price details|cart).*");
    private static final Pattern BOOKED = Pattern.compile("(?is).*(booking confirmed|booking successful|ticket booked|your booking is|pnr|booking id|order placed|order confirmed|e-ticket).*");

    /** The step: "review" (check it), "booked" (remember it), or "" (pure). */
    static String stage(String text) {
        if (text == null || text.length() < 40 || payPage(text)) return "";
        if (BOOKED.matcher(text).matches()) return "booked";
        if (REVIEW.matcher(text).matches()) return "review";
        return "";
    }

    private static final Pattern WHEN = Pattern.compile("(?is).*(\\b\\d{1,2}[:.]\\d{2}\\s?(am|pm)\\b|\\b\\d{1,2}:\\d{2}\\b"
            + "|\\b\\d{1,2}(st|nd|rd|th)?\\s?(jan(uary)?|feb(ruary)?|mar(ch)?|apr(il)?|may|june?|july?|aug(ust)?|sep(t|tember)?|oct(ober)?|nov(ember)?|dec(ember)?)\\b|\\b(jan(uary)?|feb(ruary)?|mar(ch)?|apr(il)?|may|june?|july?|aug(ust)?|sep(t|tember)?|oct(ober)?|nov(ember)?|dec(ember)?)\\s?\\d{1,2}\\b"
            + "|\\b\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}\\b|\\b(mon(day)?|tue(s|sday)?|wed(nesday)?|thu(r|rs|rsday)?|fri(day)?|sat(urday)?|sun(day)?),?\\s?\\d{1,2}\\b|\\btoday\\b|\\btomorrow\\b).*");

    /** The screen says when (a time, a date, a weekday with a day, today / tomorrow) — a booking is checked only then (pure). */
    static boolean hasWhen(String text) { return text != null && WHEN.matcher(text).matches(); }

    // ---------------------------------------------------------------- the app in front (JarvisAccessibility)

    static void front(Context c, String pkg) {
        frontPkg = pkg == null ? "" : pkg;
        if (pkg == null || pkg.equals(c.getPackageName())) return;
        boolean want = Mind.on(c) && ((Mind.is(c, "booking") && bookingApp(pkg)) || ((Mind.is(c, "buy") || Mind.is(c, "fake")) && shopApp(pkg))
                || System.currentTimeMillis() < coachUntil);
        if (want && !polling) { polling = true; main.postDelayed(() -> poll(c.getApplicationContext()), 2500); }
    }

    private static void poll(Context c) {
        try {
            long now = System.currentTimeMillis();
            boolean coach = now < coachUntil;
            String pkg = frontPkg;
            boolean book = Mind.on(c) && ((Mind.is(c, "booking") && bookingApp(pkg)) || ((Mind.is(c, "buy") || Mind.is(c, "fake")) && shopApp(pkg)));
            if (!book && !coach) { polling = false; if (coachUntil > 0 && now >= coachUntil) stopCoach(c); return; }
            String[] ft = JarvisAccessibility.frontText(3500);
            if (ft != null && !ft[0].equals(c.getPackageName()) && !skipPkg(ft[0]) && !CarBox.payApp(ft[0], "") && !privateScreen(ft[1])) {
                String text = ft[1], hash = Integer.toHexString(text.replaceAll("\\d{1,2}:\\d{2}", "").hashCode());
                boolean changed = !hash.equals(lastHash);
                lastHash = hash;
                if (book && changed) {
                    String st = stage(text);
                    if ("booked".equals(st) && Mind.is(c, "trip")) MindStore.addTrip(c, ft[0], text);
                    // (Anil, 20 Dec: BookMyShow was checked on "How many seats?", with no date / time on it) a booking is checked on a screen that shows when
                    else if ("review".equals(st) && (shopApp(ft[0]) || hasWhen(text)) && !hash.equals(checkedHash) && now - lastCheckAt > 180_000) {
                        checkedHash = hash;
                        lastCheckAt = now;
                        final String p0 = ft[0];
                        work.execute(() -> check(c, p0, text, shopApp(p0)));
                    }
                } else if (coach && !changed && !hash.equals(coachedHash) && now - lastCoachAt > COACH_GAP_MS && coachLooks < COACH_MAX) {
                    // (a screen that stayed still one poll: he is reading / working, not scrolling; each look costs his AI)
                    lastCoachAt = now;
                    coachedHash = hash;
                    coachLooks++;
                    final String p0 = ft[0];
                    work.execute(() -> coach(c, p0, text));
                }
            }
        } catch (Throwable ignored) {}
        main.postDelayed(() -> poll(c), 4000);
    }

    // ---------------------------------------------------------------- 🧾 the check before paying

    private static void check(Context c, String pkg, String screen, boolean shop) {
        Prefs mp = Prefs.eyes(c);
        if (mp == null || Mind.spentToday(c) >= Mind.cap(c)) return;
        StringBuilder ctx = new StringBuilder("App: ").append(pkg).append("\nThe screen now (words only):\n").append(MindStore.cut(screen, 3000)).append("\n\n");
        try {
            Duty.Roster r = Duty.load(c);
            if (Duty.ready(r)) {
                StringBuilder d = new StringBuilder();
                java.time.LocalDate t = java.time.LocalDate.now();
                for (int i = 0; i < 21; i++) if (r.isOn(Duty.ME, t.plusDays(i))) d.append(d.length() == 0 ? "" : ", ").append(t.plusDays(i));
                ctx.append("His duty days (next 3 weeks): ").append(d).append("\n");
            }
        } catch (Throwable ignored) {}
        try {
            Tools tools = new Tools(new Mind.Host(c), Store.get(c), new Prefs(c));
            String cal = tools.execute("calendar_events", new JSONObject().put("days", 14));
            if (cal != null && cal.contains("\"ok\":true")) ctx.append("Calendar (2 weeks): ").append(MindStore.cut(cal, 900)).append("\n");
            if (shop && Mind.is(c, "buy")) {
                String b = tools.execute("budget", new JSONObject());
                if (b != null && b.contains("\"ok\":true")) ctx.append("Budget: ").append(MindStore.cut(b, 500)).append("\n");
            }
        } catch (Throwable ignored) {}
        JSONArray trips = MindStore.trips(c, 30);
        if (trips.length() > 0) ctx.append("Bookings already made lately: ").append(MindStore.cut(trips.toString(), 800)).append("\n");
        ctx.append("His name: ").append(new Prefs(c).name()).append(". Today: ").append(java.time.LocalDate.now()).append(" (").append(java.time.LocalDate.now().getDayOfWeek()).append(").\n");
        String sys = "You are Jarvis checking Anil's " + (shop ? "shopping cart / checkout" : "booking") + " screen before he pays. Using ONLY the screen words and the facts given, "
                + "list in simple Telugu: wrong = clear mistakes (date on a duty day or a calendar clash, AM / PM, a station / city that looks wrong, passenger count / "
                + "name spelling, the same booking already made, arriving at an odd hour like 2 am); tips = a clearly better choice visible on the screen "
                + "(another train / bus / show / seat / date, waitlist risk — say it is a guess), fees that add up, refund rules; ok = what looks right. "
                + (shop ? "Also: is this a big spend for his budget, the return policy, and whether the seller / price looks too good to be true (fake = true). " : "")
                + "Never ask for payment details, never tell him to pay. Short lines. Reply ONLY JSON: "
                + "{\"wrong\":[\"…\"],\"tips\":[\"…\"],\"ok\":[\"…\"],\"fake\":false,\"say\":\"one short Telugu sentence: the most important thing\"}";
        double before = Usage.monthUsd(mp.provider());
        String reply;
        try { reply = Brain.oneShot(mp, sys, ctx.toString(), null, false, 900); }
        catch (Exception e) { MindStore.log(c, "booking check · " + mp.model(), ctx.toString(), "error: " + e.getMessage(), 0); return; }
        double rs = Math.max(0, Usage.monthUsd(mp.provider()) - before) * Usage.INR;
        addSpend(c, rs);
        MindStore.log(c, (shop ? "shopping check" : "booking check") + " · " + mp.model(), ctx.toString(), reply, rs);
        JSONObject j = MindStore.json(reply);
        if (j == null) return;
        JSONArray wrong = j.optJSONArray("wrong"), tips = j.optJSONArray("tips"), ok = j.optJSONArray("ok");
        boolean fake = j.optBoolean("fake") && Mind.is(c, "fake");
        StringBuilder body = new StringBuilder();
        for (int i = 0; wrong != null && i < wrong.length(); i++) body.append("❌ ").append(wrong.optString(i)).append('\n');
        if (fake) body.append("⚠️ ఈ ఆఫర్ / సెల్లర్ అనుమానంగా ఉంది: జాగ్రత్తగా చూడండి\n");
        for (int i = 0; tips != null && i < tips.length(); i++) body.append("💡 ").append(tips.optString(i)).append('\n');
        for (int i = 0; ok != null && i < ok.length(); i++) body.append("✅ ").append(ok.optString(i)).append('\n');
        if (body.length() == 0) return;
        boolean bad = (wrong != null && wrong.length() > 0) || fake;
        try {
            JSONObject t = new JSONObject().put("say", j.optString("say", bad ? "ఒక తప్పు కనిపించింది, కార్డ్ చూడండి." : "చెక్ చేశాను, కార్డ్ చూడండి."))
                    .put("why", body.toString().trim()).put("kind", "tip").put("level", bad ? "important" : "normal").put("private", shop)
                    .put("topic", shop ? "shopping check" : "booking check").put("slot", "screen");
            MindSpeak.give(c, t);
        } catch (Exception ignored) {}
    }

    // ---------------------------------------------------------------- 🖥️ "నా స్క్రీన్ చూడు"

    /** Starts the screen coach for 15 minutes (his tap / words). task: what he is doing, if he said. */
    static String startCoach(Context c, String task) {
        if (!JarvisAccessibility.enabled()) return "no_access";
        if (Prefs.eyes(c) == null) return "no_model";
        coachUntil = System.currentTimeMillis() + 15 * 60_000L;
        coachTask = task == null ? "" : task.trim();
        lastCoachAt = 0;
        lastHash = "";
        coachedHash = "";
        coachLooks = 0;
        try {
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("jarvis_mind_screen", "Jarvis స్క్రీన్ చూడటం", NotificationManager.IMPORTANCE_LOW));
            PendingIntent stop = PendingIntent.getBroadcast(c, 51_995, new Intent(c, MindReceiver.class).setAction(MindReceiver.STOP), PendingIntent.FLAG_IMMUTABLE);
            nm.notify(51_994, new Notification.Builder(c, "jarvis_mind_screen").setSmallIcon(android.R.drawable.ic_menu_view)
                    .setContentTitle("🖥️ Jarvis మీ స్క్రీన్ చూస్తోంది (15 నిమిషాలు)")
                    .setContentText("బ్యాంక్ / పేమెంట్ / పాస్‌వర్డ్ స్క్రీన్‌లు చూడదు · ఏదీ సేవ్ చేయదు")
                    .addAction(new Notification.Action.Builder(null, "⏹ ఆపు", stop).build()).setOngoing(true).build());
        } catch (Exception ignored) {}
        if (!polling) { polling = true; main.postDelayed(() -> poll(c.getApplicationContext()), 3000); }
        return "ok";
    }

    static void stopCoach(Context c) {
        coachUntil = 0;
        try { c.getSystemService(NotificationManager.class).cancel(51_994); } catch (Exception ignored) {}
    }

    static boolean coaching() { return System.currentTimeMillis() < coachUntil; }

    private static void coach(Context c, String pkg, String screen) {
        Prefs mp = Prefs.eyes(c);
        if (mp == null || Mind.spentToday(c) >= Mind.cap(c)) return;
        String sys = "You are Jarvis looking at Anil's phone screen while he works" + (coachTask.isEmpty() ? "" : " (he said: " + coachTask + ")")
                + ". If something is clearly wrong or can be done clearly better, give ONE short practical tip in simple Telugu; else reply NONE. "
                + "Never ask for passwords / OTP / payment; never act. Reply ONLY JSON {\"say\":\"…\",\"why\":\"…\"} or {\"say\":\"NONE\"}.";
        double before = Usage.monthUsd(mp.provider());
        String reply;
        try { reply = Brain.oneShot(mp, sys, "App: " + pkg + "\nScreen words:\n" + MindStore.cut(screen, 3000), null, false, 400); }
        catch (Exception e) { return; }
        double rs = Math.max(0, Usage.monthUsd(mp.provider()) - before) * Usage.INR;
        addSpend(c, rs);
        MindStore.log(c, "screen coach · " + mp.model(), "App: " + pkg + " · " + MindStore.cut(screen, 400), reply, rs);
        JSONObject j = MindStore.json(reply);
        if (j == null || j.optString("say", "NONE").trim().equalsIgnoreCase("NONE") || j.optString("say").isEmpty()) return;
        try {
            MindSpeak.give(c, new JSONObject().put("say", j.optString("say")).put("why", j.optString("why")).put("kind", "tip")
                    .put("level", "normal").put("topic", "screen coach").put("slot", "screen"));
        } catch (Exception ignored) {}
    }

    private static void addSpend(Context c, double rs) {
        Prefs p = new Prefs(c);
        double now = Mind.spentToday(c) + rs;
        p.sp.edit().putString("mind_spent_day", MindStore.today()).putFloat("mind_spent", (float) now).apply();
    }
}
