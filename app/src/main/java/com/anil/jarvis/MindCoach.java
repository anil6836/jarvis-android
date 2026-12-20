package com.anil.jarvis;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.View;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 🧠 S12 / S13: a coach beside him while he works.
 * 🛠️ In Jarvis's own work screens (PCB, circuit lab, workshop, app / game studio, library, photo studio, video editor,
 * pro camera): every few minutes, only when the screen changed, a picture of Jarvis's own screen goes to his thinking
 * model → one practical tip or nothing, shown on the screen's line and as a quiet card.
 * 👀 In the Jarvis camera, "నా పని చూడు" (his words, each time): every ~20 s the camera's picture → a short tip by voice
 * when something looks wrong (soldering, repair, cooking, exercise), until "ఆపు" / he leaves the camera.
 */
final class MindCoach {
    private static final ExecutorService work = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final WorkshopVoice.Owner owner;
    private final Context app;
    private long lastAt;
    private long lastSig;
    private int given;
    private boolean alive = true;

    MindCoach(Context c, WorkshopVoice.Owner o) {
        app = c.getApplicationContext();
        owner = o;
        main.postDelayed(this::tick, 90_000);
    }

    void stop() { alive = false; main.removeCallbacksAndMessages(null); }

    private void tick() {
        if (!alive) return;
        try {
            Activity a = owner.screen();
            if (a != null && !a.isFinishing() && owner.front() && Mind.on(app) && Mind.is(app, "coach") && Prefs.eyes(app) != null
                    && !Mind.paused(app) && given < 6 && System.currentTimeMillis() - lastAt > 5 * 60_000L && Mind.spentToday(app) < Mind.cap(app)) {
                snap(a);
            }
        } catch (Throwable ignored) {}
        main.postDelayed(this::tick, 60_000);
    }

    private void snap(Activity a) {
        View v = a.getWindow().getDecorView();
        int w = v.getWidth(), h = v.getHeight();
        if (w <= 0 || h <= 0) return;
        float s = Math.min(1f, 960f / Math.max(w, h));
        final Bitmap b = Bitmap.createBitmap(Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s)), Bitmap.Config.ARGB_8888);
        try {
            PixelCopy.request(a.getWindow(), b, r -> {
                if (r != PixelCopy.SUCCESS) return;
                long sig = signature(b);
                if (Math.abs(sig - lastSig) < 6) return; // (nothing changed since the last look)
                lastSig = sig;
                lastAt = System.currentTimeMillis();
                final String title = WorkshopVoice.titleOf(a), about = WorkshopVoice.aboutOf(a);
                work.execute(() -> ask(title, about, b));
            }, main);
        } catch (Throwable ignored) {}
    }

    /** A rough picture signature (mean brightness of a 6x6 grid, packed): changes when the work changes. Pure-ish. */
    static long signature(Bitmap b) {
        long sig = 0;
        int W = b.getWidth(), H = b.getHeight();
        for (int gy = 0; gy < 6; gy++) for (int gx = 0; gx < 6; gx++) {
            int px = b.getPixel(Math.min(W - 1, gx * W / 6 + W / 12), Math.min(H - 1, gy * H / 6 + H / 12));
            int lum = ((px >> 16 & 0xFF) + (px >> 8 & 0xFF) + (px & 0xFF)) / 3;
            sig += (long) lum * (gx + 1 + gy * 6);
        }
        return sig / 64;
    }

    private void ask(String title, String about, Bitmap b) {
        String tip = tip(app, "You are Jarvis looking at Anil's own work in the Jarvis app screen '" + title + "' (" + about + "). "
                + "If something in this work is clearly wrong or can be done clearly better (a design rule, a wiring mistake, a weak layout, a cut that is too slow), "
                + "give ONE short practical tip in simple Telugu. If nothing important, reply NONE. Never act. Reply ONLY JSON {\"say\":\"…\",\"why\":\"…\"} or {\"say\":\"NONE\"}.",
                "Screen: " + title, b, "coach " + title);
        if (tip == null) return;
        given++;
        main.post(() -> { try { owner.line("🧠 " + tip); } catch (Throwable ignored) {} });
    }

    /** One picture to his thinking model; the tip or null (NONE / an error / the day's limit). Background thread. */
    static String tip(Context c, String system, String prompt, Bitmap pic, String what) {
        Prefs mp = Prefs.eyes(c);
        if (mp == null || Mind.spentToday(c) >= Mind.cap(c)) return null;
        double before = Usage.monthUsd(mp.provider());
        String reply;
        try { reply = Brain.oneShot(mp, system, prompt, JarvisCamera.jpeg(pic, 960, 70), false, 400); }
        catch (Exception e) { MindStore.log(c, what + " · " + mp.model(), prompt, "error: " + e.getMessage(), 0); return null; }
        double rs = Math.max(0, Usage.monthUsd(mp.provider()) - before) * Usage.INR;
        Prefs p = new Prefs(c);
        p.sp.edit().putString("mind_spent_day", MindStore.today()).putFloat("mind_spent", (float) (Mind.spentToday(c) + rs)).apply();
        MindStore.log(c, what + " · " + mp.model(), prompt + " (+ a picture)", reply, rs);
        JSONObject j = MindStore.json(reply);
        String say = j == null ? "" : j.optString("say", "").trim();
        if (say.isEmpty() || say.equalsIgnoreCase("NONE")) return null;
        try {
            MindSpeak.give(c, new JSONObject().put("say", say).put("why", j.optString("why")).put("kind", "tip").put("level", "normal")
                    .put("topic", what.startsWith("camera") ? "work coach" : "screen coach").put("slot", "coach"));
        } catch (Exception ignored) {}
        return say;
    }

    /** 👀 the camera coach: one look at the camera's picture of his work (background thread). */
    static String cameraLook(Context c, String task, Bitmap pic) {
        return tip(c, "You are Jarvis watching Anil's hands-on work through the phone camera" + (task.isEmpty() ? "" : " (he said: " + task + ")")
                        + ". If something is wrong or unsafe or can be done clearly better right now, ONE short Telugu tip he can act on at once "
                        + "(e.g. 'ఆ వైరు ఎరుపు కాదు, నలుపు GND కి'). Otherwise NONE. Never identify people. Reply ONLY JSON {\"say\":\"…\",\"why\":\"…\"} or {\"say\":\"NONE\"}.",
                "Camera picture of his work now.", pic, "camera coach");
    }
}
