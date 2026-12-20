package com.anil.jarvis;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.speech.SpeechRecognizer;

/**
 * 🎙️ (Anil, 20 Dec: "మూవీ Ticket booking చేసేటప్పుడు మధ్యలో నేను మాట్లాడితే వినడం లేదు… మిగతా వాటిలో కూడా Jarvis వినాలి")
 * While Jarvis works an app for him the usual way (phone_task: booking, ordering, typing into apps, travel search), Jarvis's
 * own mic (no beeps) keeps listening, phrase by phrase, until the task ends or asks him something. Each phrase goes to
 * Tools.heardDuringTask: the next step follows it, "ఆపు" stops. (In a Gemini Live talk the live mic already hears him, so
 * this is not started.) Needs Jarvis's own ears (Settings → గొంతు, వినడం: OpenAI / Gemini / Sarvam); with the phone's
 * beeping speech service it does not run.
 */
final class TaskEars {
    private TaskEars() {}

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static volatile boolean on, pausedWake;
    private static volatile Ears cur;
    private static int fails;

    /** Starts listening for the length of a phone task. True when it runs. */
    static boolean start(Context c) {
        Context app = c.getApplicationContext();
        Prefs p = new Prefs(app);
        if (on || !Ears.chosen(p)) return false;
        on = true;
        fails = 0;
        pausedWake = p.wakeReady();
        if (pausedWake) WakeService.pause(app); // ("Jarvis" listening gives the mic to the task)
        main.post(() -> next(app));
        return true;
    }

    static boolean running() { return on; }

    private static void next(Context app) {
        if (!on) return;
        final Ears e = new Ears(app, new Prefs(app));
        cur = e;
        e.start(30_000, false, new Ears.Callback() {
            private boolean mine() { return on && cur == e; }
            @Override public void opened() {}
            @Override public void level(float level) {}
            @Override public void understanding() { if (mine()) JarvisAccessibility.updateControl("🎙️ వింటున్నాను…"); }
            @Override public void heard(String text) {
                if (!mine()) return;
                fails = 0;
                String t = text == null ? "" : text.trim();
                if (!t.isEmpty()) Tools.heardDuringTask(app, t, false);
                main.postDelayed(() -> next(app), 250);
            }
            @Override public void failed(int error) {
                if (!mine()) return;
                boolean quiet = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT;
                if (error == Ears.ERROR_NO_KEY || error == Ears.ERROR_BAD_KEY || error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                        || (!quiet && ++fails >= 3)) { // (no key / no mic / failing again and again: stop, never loop on an error)
                    on = false;
                    cur = null;
                    return;
                }
                main.postDelayed(() -> next(app), quiet ? 150 : 1500);
            }
        });
    }

    /** The task ended (done, a question for him, stopped): the mic is let go, "Jarvis" listening comes back. */
    static void stop(Context c) {
        boolean was = on || cur != null;
        on = false;
        Ears e = cur;
        cur = null;
        if (e != null) main.post(e::cancel);
        if (was && pausedWake && new Prefs(c.getApplicationContext()).wakeReady()) WakeService.resume(c.getApplicationContext());
        pausedWake = false;
    }
}
