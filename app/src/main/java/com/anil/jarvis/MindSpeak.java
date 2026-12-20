package com.anil.jarvis;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.util.List;
import java.util.Set;

/**
 * 🧠 S4 / S8 / S9 / S38 / S41 / S42: how a thought reaches Anil. Every tip comes as a quiet card (notification) with
 * "ఎందుకు" (what Jarvis saw) and 👍 / 👎 / a third button (🚫 ఇలాంటివి వద్దు, 📋 the draft, or the action it offers).
 * Said aloud only when important / safety, he is free (no call, not driving unless safety, not at work unless safety,
 * no video), not in the first learning week, and — for health / money / personal things — only into his earphones.
 * Important / private / safety ones also come on the watch (a buzz and one line), when he wears it.
 */
final class MindSpeak {
    private MindSpeak() {}

    static final String CH = "jarvis_mind", CH_ALERT = "jarvis_mind_alert";
    private static final Handler main = new Handler(Looper.getMainLooper());

    /** A tip from a think: checked against his switches, blocks, today's count and what was said; then given. */
    static boolean consider(Context c, JSONObject t, String slot) {
        String say = t.optString("say", "").trim();
        if (say.isEmpty()) return false;
        String kind = t.optString("kind", "tip"), level = t.optString("level", "normal"), topic = t.optString("topic", "").trim().toLowerCase(java.util.Locale.ROOT);
        if (!Mind.kindAllowed(c, kind)) return false;
        if (topic.isEmpty()) topic = kind;
        Set<String> blocked = MindStore.blocked(c);
        if (!topic.isEmpty() && blocked.contains(topic)) return false;
        for (JSONObject r : MindStore.tips(c, 3)) { // the same topic in the last 3 days: only a one-time follow-up
            if (topic.isEmpty() || !topic.equals(r.optString("topic"))) continue;
            if (!"followup".equals(kind) || r.optBoolean("followed")) return false;
        }
        if (Mind.noDouble(c) && MindStore.alreadySaid(say, MindStore.saidToday(c))) return false;
        boolean safety = "safety".equals(level);
        if (!safety && MindStore.tipsToday(c) >= Mind.maxDay(c)) return false;
        if (!safety && Mind.paused(c)) return false;
        try { t.put("topic", topic).put("slot", slot); } catch (Exception ignored) {}
        if ("followup".equals(kind)) MindStore.markFollowed(c, topic);
        give(c, t);
        return true;
    }

    /** Gives a tip now (also the eyes' own local tips). Returns its id. */
    static long give(Context c, JSONObject t) {
        String say = t.optString("say", "").trim(), why = t.optString("why", "").trim(), level = t.optString("level", "normal");
        boolean priv = t.optBoolean("private", false), safety = "safety".equals(level), important = safety || "important".equals(level);
        long id = MindStore.addTip(c, t);
        card(c, id, t);
        if (important && (!Mind.learning(c) || safety) && canSpeak(c, safety)) {
            boolean ears = Sounds.earphones(c.getSystemService(AudioManager.class));
            if (!priv || !Mind.privateQuiet(c) || ears) {
                if (safety) Announcer.say(c, say); else Announcer.chat(c, say);
            }
        }
        if (Mind.is(c, "watch") && (important || priv)) {
            try {
                if (WatchHub.msgsOn(c) && WatchHub.watchHere(c) && !Boolean.FALSE.equals(WatchHub.worn(c)))
                    main.post(() -> { try { WatchHub.say(c, "🧠 " + say); } catch (Throwable ignored) {} });
            } catch (Throwable ignored) {}
        }
        return id;
    }

    /** Free to hear a word: no call, not talking with Jarvis, not driving / at work / watching (unless safety), not Do Not Disturb (unless safety). */
    static boolean canSpeak(Context c, boolean safety) {
        try {
            if (CallControl.busyWithCall() || MainActivity.busyTalking() || RecorderService.recording) return false;
            Prefs p = new Prefs(c);
            if (safety) return true;
            if (p.driving() || Bike.riding(c) || DutyMode.on(c) || Cinema.quiet(c) || p.night()) return false;
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            return nm == null || nm.getCurrentInterruptionFilter() <= NotificationManager.INTERRUPTION_FILTER_ALL;
        } catch (Throwable e) {
            return false;
        }
    }

    // ---------------------------------------------------------------- the card

    private static void channels(NotificationManager nm) {
        NotificationChannel ch = new NotificationChannel(CH, "Jarvis సొంత ఆలోచన", NotificationManager.IMPORTANCE_DEFAULT);
        ch.setSound(null, null);
        ch.enableVibration(false);
        nm.createNotificationChannel(ch);
        nm.createNotificationChannel(new NotificationChannel(CH_ALERT, "Jarvis సొంత ఆలోచన: జాగ్రత్తలు", NotificationManager.IMPORTANCE_HIGH));
    }

    static int noteId(long id) { return 52_000 + (int) (id % 40_000); }

    private static void card(Context c, long id, JSONObject t) {
        try {
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            if (nm == null) return;
            channels(nm);
            String say = t.optString("say"), why = t.optString("why"), draft = t.optString("draft", ""), act = t.optString("action", "none");
            boolean safety = "safety".equals(t.optString("level"));
            String body = say + (why.isEmpty() ? "" : "\n\nఎందుకు: " + why) + (draft.isEmpty() ? "" : "\n\n✍️ డ్రాఫ్ట్ (మీరే పంపాలి):\n" + draft);
            PendingIntent open = PendingIntent.getActivity(c, noteId(id), new Intent(c, SettingsActivity.class)
                    .putExtra(SettingsActivity.EXTRA_SEARCH, "సొంత ఆలోచన").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification.Builder b = new Notification.Builder(c, safety ? CH_ALERT : CH)
                    .setSmallIcon(android.R.drawable.ic_menu_agenda)
                    .setContentTitle((safety ? "⚠️ " : "🧠 ") + MindStore.cut(firstSentence(say), 60))
                    .setContentText(say)
                    .setStyle(new Notification.BigTextStyle().bigText(body))
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .addAction(new Notification.Action.Builder(null, "👍", fb(c, id, "up")).build())
                    .addAction(new Notification.Action.Builder(null, "👎", fb(c, id, "down")).build());
            if (!"none".equals(act) && !act.isEmpty()) b.addAction(new Notification.Action.Builder(null, actLabel(act), doIt(c, id, act)).build());
            else if (!draft.isEmpty()) b.addAction(new Notification.Action.Builder(null, "📋 కాపీ", copy(c, id, draft)).build());
            else b.addAction(new Notification.Action.Builder(null, "🚫 ఇలాంటివి వద్దు", fb(c, id, "block")).build());
            nm.notify(noteId(id), b.build());
        } catch (Throwable ignored) {}
    }

    static String firstSentence(String s) {
        if (s == null) return "";
        int i = s.indexOf('.');
        int j = s.indexOf('?');
        int k = i < 0 ? j : j < 0 ? i : Math.min(i, j);
        return k > 10 ? s.substring(0, k + 1) : s;
    }

    static String actLabel(String act) {
        if (act.startsWith("night")) return "🌙 నైట్ మోడ్ పెట్టు";
        if (act.startsWith("nap")) return "⏰ 20 ని. కునుకు";
        if (act.startsWith("alarm")) return "⏰ అలారం " + act.replace("alarm", "").trim();
        if (act.startsWith("faceoff")) return "🙅 ఇవాళ వద్దు";
        return "✅ సరే";
    }

    private static PendingIntent fb(Context c, long id, String kind) {
        return PendingIntent.getBroadcast(c, (int) (id % 100_000) * 10 + kind.length(), new Intent(c, MindReceiver.class).setAction(MindReceiver.FB)
                .putExtra("id", id).putExtra("fb", kind), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static PendingIntent doIt(Context c, long id, String act) {
        return PendingIntent.getBroadcast(c, (int) (id % 100_000) * 10 + 7, new Intent(c, MindReceiver.class).setAction(MindReceiver.DO)
                .putExtra("id", id).putExtra("act", act), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static PendingIntent copy(Context c, long id, String text) {
        return PendingIntent.getBroadcast(c, (int) (id % 100_000) * 10 + 8, new Intent(c, MindReceiver.class).setAction(MindReceiver.COPY)
                .putExtra("id", id).putExtra("text", text), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** A plain note from the mind (the day's limit reached, a coach stopped…). */
    static void notice(Context c, String text) {
        try {
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            if (nm == null) return;
            channels(nm);
            nm.notify(51_999, new Notification.Builder(c, CH).setSmallIcon(android.R.drawable.ic_menu_agenda).setContentTitle("🧠 Jarvis సొంత ఆలోచన")
                    .setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setAutoCancel(true).build());
        } catch (Throwable ignored) {}
    }

    /** For the voice tool: the newest tips, newest first. */
    static String recent(Context c, int n) {
        StringBuilder b = new StringBuilder();
        List<JSONObject> l = MindStore.tips(c, 7);
        for (int i = l.size() - 1; i >= 0 && n-- > 0; i--) {
            JSONObject t = l.get(i);
            b.append(b.length() == 0 ? "" : "\n").append(MindStore.clock(t.optLong("t"))).append(": ").append(t.optString("say"))
                    .append(t.optString("why").isEmpty() ? "" : " (ఎందుకు: " + t.optString("why") + ")");
        }
        return b.toString();
    }
}
