package com.anil.jarvis;

import android.content.Context;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * ⏸️ వార్తలు కాసేపు ఆపు (Anil, 20 Dec): Way2News headlines (and the 8 / 1 / 7 o'clock local news) are not said aloud
 * until a time; then they come back by themselves. Skipped, not kept (he wanted quiet). The switch in ⚙️ stays as it is.
 */
final class NewsPause {
    private NewsPause() {}

    static final String KEY = "news_pause_until";

    static long until(Context c) { return new Prefs(c).sp.getLong(KEY, 0); }

    static boolean paused(Context c) { return System.currentTimeMillis() < until(c); }

    /** Paused for so many minutes (from now); returns the time it ends. */
    static long pause(Context c, int minutes) {
        long end = System.currentTimeMillis() + Math.max(1, Math.min(7 * 24 * 60, minutes)) * 60_000L;
        new Prefs(c).sp.edit().putLong(KEY, end).apply();
        return end;
    }

    /** Paused until a clock time "HH:mm" (today, or tomorrow when that time has gone); -1 when the time can't be read. */
    static long pauseUntil(Context c, String hhmm) {
        long end = endOf(System.currentTimeMillis(), hhmm);
        if (end < 0) return -1;
        new Prefs(c).sp.edit().putLong(KEY, end).apply();
        return end;
    }

    /** The rest of today (until midnight). */
    static long pauseToday(Context c) { return pauseUntil(c, "23:59"); }

    static void resume(Context c) { new Prefs(c).sp.edit().remove(KEY).apply(); }

    /** The next time the clock shows hh:mm after now (pure, desk-tested). */
    static long endOf(long now, String hhmm) {
        if (hhmm == null) return -1;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\s*(\\d{1,2})[:.](\\d{2})\\s*$").matcher(hhmm);
        if (!m.find()) return -1;
        int h = Integer.parseInt(m.group(1)), mi = Integer.parseInt(m.group(2));
        if (h > 23 || mi > 59) return -1;
        Calendar k = Calendar.getInstance();
        k.setTimeInMillis(now);
        k.set(Calendar.HOUR_OF_DAY, h);
        k.set(Calendar.MINUTE, mi);
        k.set(Calendar.SECOND, 0);
        k.set(Calendar.MILLISECOND, 0);
        if (k.getTimeInMillis() <= now) k.add(Calendar.DAY_OF_MONTH, 1);
        return k.getTimeInMillis();
    }

    /** "9:30 PM" (today) / "రేపు 7:00 AM". */
    static String clock(long ms) {
        Calendar a = Calendar.getInstance(), b = Calendar.getInstance();
        b.setTimeInMillis(ms);
        String t = new SimpleDateFormat("h:mm a", Locale.ENGLISH).format(new Date(ms));
        return a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR) && a.get(Calendar.YEAR) == b.get(Calendar.YEAR) ? t : "రేపు " + t;
    }

    /** For Settings: "⏸️ వార్తలు 9:30 PM వరకు ఆగి ఉన్నాయి" or "". */
    static String status(Context c) { return paused(c) ? "⏸️ వార్తలు " + clock(until(c)) + " వరకు ఆగి ఉన్నాయి" : ""; }
}
