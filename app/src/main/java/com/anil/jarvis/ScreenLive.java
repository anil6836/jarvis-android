package com.anil.jarvis;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 🖥️ ⚡ Gemini Live inside another Jarvis screen (Anil, 17 Dec: "A చేయి"): PCB, the cameras, the studios, the workshop,
 * the video editor… With ⚡ Gemini Live chosen (and the "మిగతా స్క్రీన్‌లలో కూడా Live" switch on), the screen's 🎙️ /
 * "Jarvis" opens the same Live line as the main screen, right here: he talks, Live answers at once in its voice. The
 * screen's own jobs ("ఇక్కడ LED పెట్టు") go to the screen (GeminiLive.ScreenHook → this_screen); its words come back to
 * be said. A small bar at the bottom: 🔴 what Live is doing · 🎙️ mute · ✕ end. Asks first for sends / calls / money,
 * as always (a box to tap). No internet when it starts: the screen listens the usual way, and says so.
 */
final class ScreenLive implements LiveSession.Listener, Tools.Host, GeminiLive.ScreenHook {

    /** The screen Live runs in. */
    interface Host {
        Activity screen();
        /** The screen's Telugu name ("PCB బోర్డ్"). */
        String title();
        /** One English line: what this screen is, for Live. */
        String about();
        /** His words for the screen (main thread): true = taken (its words come through reply()); false = not for it. */
        boolean take(String words);
        /** How long its answer may take (the camera's picture questions take longer). */
        default long replyMs() { return 15_000; }
        /** It is working on his words (an AI answer coming): Live waits up to replyMs; otherwise only a moment. */
        default boolean busy() { return false; }
        /** A line on the screen (what Live hears / says). */
        void line(String text);
        /** Live started / ended here (the screen's own mic stays closed while it runs). */
        default void liveState(boolean on) {}
    }

    /** "మిగతా స్క్రీన్‌లలో కూడా Live" (on by default; only with ⚡ Gemini Live). */
    static boolean switchOn(Prefs p) { return p.sp.getBoolean("live_screens", true); }

    /** Live is to be used in the screens now (his choice; Gemini Live; its key). */
    static boolean wanted(Prefs p) { return p.liveReady() && p.liveGemini() && switchOn(p); }

    private final Host h;
    private final Prefs p;
    private final Handler main = new Handler(Looper.getMainLooper());
    private GeminiLive live;
    private LinearLayout bar;
    private TextView status, said, mute;
    private boolean talkSet;
    private volatile CountDownLatch replyWait;
    private volatile String replyText;

    ScreenLive(Host h, Prefs p) {
        this.h = h;
        this.p = p;
    }

    boolean open() { return live != null && live.isOpen(); }

    /** Starts Live here. false: it can't now (no mic permission / no internet: the screen listens the usual way). */
    boolean start() {
        if (live != null) return true;
        Activity a = h.screen();
        if (a == null || a.isFinishing()) return false;
        if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false;
        if (!Net.online(a)) { // (a toast too: the screen's own "🎙️ చెప్పండి Sir…" line comes right after and covers the line)
            String why = "📴 నెట్ లేదు: Live కాకుండా మామూలుగా వింటున్నాను";
            h.line(why);
            android.widget.Toast.makeText(a, why, android.widget.Toast.LENGTH_LONG).show();
            return false;
        }
        if (CallControl.busyWithCall()) { h.line("📞 కాల్‌లో ఉన్నప్పుడు వినను"); return true; }
        Store store = Store.get(a);
        Tools tools = new Tools(this, store, p);
        Brain brain = new Brain(p, store, tools);
        Tools.takeInterpreter(); // (a stale request from an earlier turn must not start later)
        WorkshopVoice.micInUse = true;
        if (!talkSet && !MainActivity.inConversation) { talkSet = true; MainActivity.talking(true); }
        WakeService.pause(a);
        live = new GeminiLive(a, p, tools, brain, this).screen(this);
        showBar(a);
        h.liveState(true);
        Sfx.chirp(a, p);
        live.start(brain.liveInstructions(store.chat()));
        return true;
    }

    /** Ends it (✕, the screen went behind, the 🎙️ tapped again). */
    void stop(String why) {
        GeminiLive l = live;
        if (l != null) l.stop(why == null ? "bye" : why);
        else ended();
    }

    private static final String NOT_MINE = "\u0001not-mine";

    /** The screen took his words but they are not its job after all: Live answers them. True = Live was waiting. */
    boolean notMine() {
        CountDownLatch w = replyWait;
        if (!open() || w == null) return false;
        replyText = NOT_MINE;
        w.countDown();
        return true;
    }

    /** The screen's own words while Live runs: to the waiting this_screen, else said by Live. True = taken here. */
    boolean reply(String text) {
        if (!open() || text == null || text.trim().isEmpty()) return false;
        CountDownLatch w = replyWait;
        if (w != null) { replyText = text.trim(); w.countDown(); return true; }
        live.sendText("SCREEN: " + Otp.spoken(text.trim()));
        return true;
    }

    // ================================================================ GeminiLive.ScreenHook

    @Override public String title() { return h.title(); }

    @Override public String about() { return h.about(); }

    @Override public String run(String words) {
        if (words == null || words.trim().isEmpty()) return null;
        final CountDownLatch w = new CountDownLatch(1);
        replyText = null;
        replyWait = w;
        final boolean[] took = {false};
        final CountDownLatch done = new CountDownLatch(1);
        main.post(() -> {
            try { took[0] = h.take(words.trim()); } catch (Throwable ignored) {}
            done.countDown();
        });
        try {
            if (!done.await(4, TimeUnit.SECONDS) || !took[0]) { replyWait = null; return null; }
            long t0 = System.currentTimeMillis();
            boolean got = false;
            while (!got) { // its words, or: done quietly (not busy after a moment), or still working (later)
                got = w.await(250, TimeUnit.MILLISECONDS);
                long el = System.currentTimeMillis() - t0;
                if (got || !open()) break;
                if (el > 2500 && !h.busy()) { replyWait = null; return ""; }
                if (el > h.replyMs()) { replyWait = null; return GeminiLive.LATER; }
            }
            replyWait = null;
            String r = replyText;
            if (NOT_MINE.equals(r)) return null;
            return r == null ? "" : Otp.spoken(r);
        } catch (InterruptedException e) {
            replyWait = null;
            Thread.currentThread().interrupt();
            return GeminiLive.LATER;
        }
    }

    // ================================================================ the bar

    private void showBar(Activity a) {
        hideBar();
        bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(Ui.round(a, 0xEE0A1622, Ui.alpha(Ui.CYAN, 0xAA), 22));
        int pad = Ui.dp(a, 10);
        bar.setPadding(pad, Ui.dp(a, 6), Ui.dp(a, 6), Ui.dp(a, 6));
        bar.setElevation(Ui.dp(a, 8));
        bar.setClickable(true); // (taps on the bar don't fall through to the screen)
        LinearLayout words = new LinearLayout(a);
        words.setOrientation(LinearLayout.VERTICAL);
        status = Ui.text(a, "🔴 Live · కలుపుతున్నాను…", 13.5f, Ui.TEXT);
        status.setSingleLine(true);
        status.setEllipsize(TextUtils.TruncateAt.END);
        said = Ui.text(a, "", 12.5f, Ui.MUTED);
        said.setMaxLines(2);
        said.setEllipsize(TextUtils.TruncateAt.END);
        said.setVisibility(View.GONE);
        words.addView(status);
        words.addView(said);
        bar.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        mute = button(a, "🎙️", v -> {
            GeminiLive l = live;
            if (l == null) return;
            l.setMuted(!l.isMuted());
            mute.setText(l.isMuted() ? "🔇" : "🎙️");
            status.setText(l.isMuted() ? "🔇 Live · మైక్ మ్యూట్" : "🔴 Live · వింటున్నాను");
        });
        bar.addView(mute);
        bar.addView(button(a, "✕", v -> stop("bye")));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        int m = Ui.dp(a, 12);
        lp.setMargins(m, 0, m, Ui.dp(a, 92)); // (above the screens' bottom buttons)
        try { a.addContentView(bar, lp); } catch (Exception e) { bar = null; }
    }

    private TextView button(Activity a, String label, View.OnClickListener l) {
        TextView b = Ui.text(a, label, 18, Ui.TEXT);
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.round(a, 0x33FFFFFF, 0, 18));
        int s = Ui.dp(a, 40);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
        lp.setMargins(Ui.dp(a, 6), 0, 0, 0);
        b.setLayoutParams(lp);
        b.setOnClickListener(l);
        return b;
    }

    private void hideBar() {
        LinearLayout b = bar;
        bar = null;
        if (b != null && b.getParent() instanceof ViewGroup) try { ((ViewGroup) b.getParent()).removeView(b); } catch (Exception ignored) {}
    }

    private void ended() {
        live = null;
        CountDownLatch w = replyWait;
        if (w != null) w.countDown();
        hideBar();
        WorkshopVoice.micInUse = false;
        if (talkSet) { talkSet = false; MainActivity.talking(false); }
        Activity a = h.screen();
        if (a != null && p.wakeReady()) WakeService.resume(a);
        h.liveState(false);
    }

    // ================================================================ LiveSession.Listener (main thread or not: all moved to main)

    @Override public void onLiveState(int orbState, String text) {
        main.post(() -> {
            if (status == null) return;
            String t = text == null || text.trim().isEmpty() ? orbState == OrbView.LISTENING ? "వింటున్నాను" : orbState == OrbView.SPEAKING ? "మాట్లాడుతున్నాను"
                    : orbState == OrbView.THINKING ? "ఆలోచిస్తున్నాను…" : "Live" : text.trim();
            GeminiLive l = live;
            status.setText((l != null && l.isMuted() ? "🔇 " : "🔴 ") + "Live · " + t);
        });
    }

    @Override public void onLiveUser(String text) {
        main.post(() -> { showSaid("🎙️ “" + text + "”"); h.line("🎙️ “" + text + "”"); });
    }

    @Override public void onLiveUserPartial(String text) { main.post(() -> showSaid("🎙️ “" + text + "”")); }

    @Override public void onLiveJarvisPartial(String text) { main.post(() -> showSaid("💬 " + text)); }

    @Override public void onLiveJarvis(String text) {
        main.post(() -> {
            showSaid("💬 " + text);
            h.line("💬 " + Otp.shown(text));
            try { Store.get(h.screen()).addChat("assistant", text, false); } catch (Exception ignored) {}
        });
    }

    private void showSaid(String t) {
        if (said == null) return;
        said.setText(t);
        said.setVisibility(t == null || t.trim().isEmpty() ? View.GONE : View.VISIBLE);
    }

    @Override public void onLiveLevel(float level) {}

    @Override public void onLiveError(String message) {
        main.post(() -> {
            String m = String.valueOf(message);
            String te = m.startsWith("Gemini Live") ? m : "Live లో సమస్య: " + (m.length() > 140 ? m.substring(0, 140) : m);
            if (status != null) status.setText("⚠️ " + te);
            h.line("⚠️ " + te);
        });
    }

    @Override public void onLiveEnded(LiveTalk session, String reason) {
        main.post(() -> {
            if (session != live && live != null) return; // (an older talk)
            ended();
            if ("idle".equals(reason)) h.line("🔴 Live ఆగింది (నిశ్శబ్దం). మళ్ళీ 🎙️ నొక్కండి / \"Jarvis\" అనండి");
        });
    }

    // ================================================================ Tools.Host: the jobs Live / the brain run from this screen

    @Override public Activity activity() { return h.screen(); }

    @Override public boolean confirm(String title, String message, String yes, int autoSeconds) {
        Activity a = h.screen();
        return a != null && Dialogs.confirm(a, title, message, yes, autoSeconds);
    }

    @Override public void askPermissions(String[] permissions) {
        main.post(() -> { Activity a = h.screen(); if (a != null) try { a.requestPermissions(permissions, 41); } catch (Exception ignored) {} });
    }

    @Override public void notice(String text) { main.post(() -> h.line(text)); }
}
