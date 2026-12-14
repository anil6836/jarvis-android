package com.anil.jarvis;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

/**
 * 🪄 ఆటో వీడియో, 8 (14 Dec): after a trip (the diary's, 2 km+) or on a big festival's evening, when he took plenty of
 * photos / videos that day, Jarvis asks ONCE in a note: "వీడియో చేయాలా?" — 🎬 చేయి / వద్దు / 🔕 ఇక అడగకు. Only that
 * day's; never old memories. His switch (🪄 ఆటో స్క్రీన్), on by default; quiet at night / on calls / while resting.
 */
final class AutoAsk {
    private AutoAsk() {}

    static final int NOTE = 0xA17F;
    static final String OP_MAKE = "auto_make", OP_NO = "auto_no", OP_OFF = "auto_off";

    static boolean on(Context c) { return AutoVideo.sp(c).getBoolean("ask_after", true); }

    static void set(Context c, boolean v) { AutoVideo.sp(c).edit().putBoolean("ask_after", v).apply(); }

    private static boolean asked(Context c, String key) { return AutoVideo.sp(c).getBoolean("asked_" + key, false); }

    private static void mark(Context c, String key) { AutoVideo.sp(c).edit().putBoolean("asked_" + key, true).apply(); }

    private static boolean media(Context c) { return AutoVideo.mediaOk(c); }

    /** From Proactive's quarter-hour check. */
    static void tick(Context c, boolean hush) {
        if (!on(c) || hush || AutoVideoService.running || !media(c)) return;
        long now = System.currentTimeMillis();
        // a trip that ended 20 minutes to 3 hours ago
        JSONArray all = TripLog.all(c);
        JSONObject t = all.length() == 0 ? null : all.optJSONObject(all.length() - 1);
        for (int i = all.length() - 1; i >= 0; i--) { JSONObject x = all.optJSONObject(i); if (x != null && (t == null || x.optLong("end") > t.optLong("end"))) t = x; }
        if (t != null) {
            long end = t.optLong("end");
            String id = "t" + t.optString("id");
            if (now - end > 20 * 60_000L && now - end < 3 * 3_600_000L && !asked(c, id)) {
                int n = AutoVideo.query(c, t.optLong("start"), Math.min(now, end + 2 * 3_600_000L), 200).size();
                if (n >= 12) {
                    mark(c, id);
                    String to = t.optString("to", t.optString("dest"));
                    String said = AutoSense.dateText(t.optLong("start")) + " " + (to.isEmpty() ? "" : to + " ") + "ట్రిప్ వీడియో";
                    note(c, "🪄 " + (to.isEmpty() ? "ఇవాళ్టి ట్రిప్" : to + " ట్రిప్") + " వీడియో చేయాలా?",
                            "ఈ ప్రయాణంలో " + n + " ఫోటోలు / వీడియోలు తీశారు. ఒక నిమిషం వీడియో (మ్యాప్, లెక్కలతో) బ్యాక్‌గ్రౌండ్‌లో చేయమంటారా?", said);
                    return;
                }
            }
        }
        // a big festival's evening (20:00–22:30)
        Calendar cal = Calendar.getInstance();
        int hm = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        if (hm < 20 * 60 || hm > 22 * 60 + 30) return;
        long today = AutoVideo.dayStart(now);
        String key = "f" + today;
        if (asked(c, key)) return;
        String fest = AutoVideo.festival(c, today, today + AutoVideo.DAY);
        if (fest == null) return;
        int n = AutoVideo.query(c, today, now, 200).size();
        if (n < 15) return;
        mark(c, key);
        note(c, "🪄 " + fest + " వీడియో చేయాలా?", "ఇవాళ " + n + " ఫోటోలు / వీడియోలు తీశారు. పండుగ వీడియో బ్యాక్‌గ్రౌండ్‌లో చేయమంటారా?", "ఇవాళ పండుగ వీడియో");
    }

    private static void note(Context c, String title, String text, String said) {
        try {
            AutoVideoService.channel(c);
            Notification.Builder b = new Notification.Builder(c, AutoVideoService.CHANNEL).setSmallIcon(android.R.drawable.ic_media_play)
                    .setContentTitle(title).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setAutoCancel(true)
                    .setContentIntent(PendingIntent.getActivity(c, 7, new Intent(c, MovieActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            .putExtra(MovieActivity.EXTRA_START, "auto:" + said), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                    .addAction(new Notification.Action.Builder(null, "🎬 చేయి", op(c, OP_MAKE, said)).build())
                    .addAction(new Notification.Action.Builder(null, "వద్దు", op(c, OP_NO, "")).build())
                    .addAction(new Notification.Action.Builder(null, "🔕 ఇక అడగకు", op(c, OP_OFF, "")).build());
            c.getSystemService(NotificationManager.class).notify(NOTE, b.build());
        } catch (Exception ignored) {}
    }

    private static PendingIntent op(Context c, String op, String said) {
        Intent i = new Intent(c, CardShade.class).setAction(CardShade.ACTION).putExtra("op", op).putExtra("said", said)
                .setData(android.net.Uri.parse("jarvis-auto://" + op));
        return PendingIntent.getBroadcast(c, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** From the note's buttons (main thread). */
    static void action(Context c, String op, String said) {
        c.getSystemService(NotificationManager.class).cancel(NOTE);
        if (OP_OFF.equals(op)) set(c, false);
        else if (OP_MAKE.equals(op) && said != null && !said.isEmpty()) {
            AutoVideo.Opts o = new AutoVideo.Opts();
            o.said = said;
            if (!AutoVideoService.start(c, o)) android.widget.Toast.makeText(c, "ఇప్పటికే ఒక వీడియో తయారవుతోంది", android.widget.Toast.LENGTH_LONG).show();
        }
    }
}
