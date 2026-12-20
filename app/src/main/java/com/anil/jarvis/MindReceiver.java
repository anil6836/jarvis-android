package com.anil.jarvis;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import org.json.JSONObject;

/** 🧠 The buttons on a thought's card: 👍 / 👎 / 🚫, the action it offered (only on his tap), 📋 copy the draft, ⏹ stop a coach. */
public class MindReceiver extends BroadcastReceiver {
    static final String FB = "com.anil.jarvis.MIND_FB", DO = "com.anil.jarvis.MIND_DO", COPY = "com.anil.jarvis.MIND_COPY",
            STOP = "com.anil.jarvis.MIND_STOP";

    @Override public void onReceive(Context c, Intent i) {
        if (i == null || i.getAction() == null) return;
        final Context app = c.getApplicationContext();
        long id = i.getLongExtra("id", 0);
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        switch (i.getAction()) {
            case FB: {
                String kind = i.getStringExtra("fb");
                MindStore.feedback(app, id, kind == null ? "up" : kind);
                if (nm != null) nm.cancel(MindSpeak.noteId(id));
                Toast.makeText(app, "up".equals(kind) ? "👍 సరే, ఇలాంటివి ఇంకా చెబుతాను" : "block".equals(kind) ? "🚫 సరే, ఈ విషయం ఇక చెప్పను"
                        : "👎 సరే, ఇలాంటివి తగ్గిస్తాను", Toast.LENGTH_SHORT).show();
                break;
            }
            case COPY: {
                ClipboardManager cm = app.getSystemService(ClipboardManager.class);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Jarvis", i.getStringExtra("text")));
                Toast.makeText(app, "📋 డ్రాఫ్ట్ కాపీ అయింది: మీరే చూసి పంపండి", Toast.LENGTH_SHORT).show();
                break;
            }
            case STOP: {
                MindScreen.stopCoach(app);
                break;
            }
            case DO: {
                final String act = i.getStringExtra("act") == null ? "" : i.getStringExtra("act");
                if (nm != null) nm.cancel(MindSpeak.noteId(id));
                MindStore.feedback(app, id, "up"); // (he took it: a good tip)
                if (act.startsWith("faceoff")) {
                    new Prefs(app).sp.edit().putString("mind_face_off_day", MindStore.today()).apply();
                    Toast.makeText(app, "🙅 సరే, ఇవాళ ముఖం చూసి చెప్పను", Toast.LENGTH_SHORT).show();
                    break;
                }
                final PendingResult pr = goAsync();
                new Thread(() -> {
                    try {
                        Tools t = new Tools(new Mind.Host(app), Store.get(app), new Prefs(app));
                        String r;
                        if (act.startsWith("night")) r = t.execute("night_mode", new JSONObject().put("on", true));
                        else if (act.startsWith("nap")) r = t.execute("set_timer", new JSONObject().put("seconds", 1200).put("label", "కునుకు"));
                        else if (act.startsWith("alarm")) {
                            String[] hm = act.replace("alarm", "").trim().split("[:.]");
                            r = t.execute("set_alarm", new JSONObject().put("hour", Integer.parseInt(hm[0].trim())).put("minute", Integer.parseInt(hm[1].trim())));
                        } else r = "";
                        final boolean ok = r != null && r.contains("\"ok\":true");
                        new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                                Toast.makeText(app, ok ? "✅ చేశాను" : "⚠️ చేయలేకపోయాను: Jarvis తెరిచి మళ్ళీ చెప్పండి", Toast.LENGTH_SHORT).show());
                    } catch (Throwable ignored) {
                    } finally {
                        pr.finish();
                    }
                }, "jarvis-mind-do").start();
                break;
            }
            default:
        }
    }
}
