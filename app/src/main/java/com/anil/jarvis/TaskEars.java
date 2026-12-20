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
    private static volatile boolean on, pausedWake, once;
    private static final Object QUIET = new Object(); // (MicQuiet's holder for the one listen)
    private static SpeechRecognizer sr;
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

    /** A one-time listen (🎙️ on the top bar / "Jarvis") is open now. */
    static boolean listening() { return once; }

    private static void next(Context app) {
        if (!on) return;
        final Ears e = new Ears(app, new Prefs(app));
        cur = e;
        e.start(30_000, false, new Ears.Callback() {
            private boolean mine() { return on && cur == e; }
            @Override public void opened() {}
            @Override public void level(float level) { if (mine() && level > 0.3f) Tools.holdTask(3000); } // (he is talking: Jarvis's hands wait)
            @Override public void understanding() { if (mine()) { Tools.holdTask(8000); JarvisAccessibility.updateControl("🎙️ వింటున్నాను…"); } }
            @Override public void heard(String text) {
                if (!mine()) return;
                fails = 0;
                String t = text == null ? "" : text.trim();
                if (!t.isEmpty()) Tools.heardDuringTask(app, t, false);
                Tools.holdTask(0);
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

    /**
     * 🎙️ C (Anil, 21 Dec "C చేయి"): one listen into the running task — the 🎙️ on the top bar, or "Jarvis" called while Jarvis
     * works an app (no panel over the app). The phone's speech service (one beep, kept quiet where it safely can) or Jarvis's
     * own mic (no beep), whichever he chose. Jarvis's hands wait while he talks (at most ~12 s). fromWake: the wake word's
     * mic was already let go.
     */
    static void listenOnce(Context c, boolean fromWake) {
        Context app = c.getApplicationContext();
        main.post(() -> {
            if (!Tools.taskBusy() || once) return;
            if (on) { // Jarvis's own mic already listens all through this task
                Tools.holdTask(6000);
                JarvisAccessibility.updateControl("🎙️ వింటున్నాను… చెప్పండి");
                return;
            }
            if (app.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                JarvisAccessibility.updateControl("🎙️ మైక్ అనుమతి లేదు");
                return;
            }
            Prefs p = new Prefs(app);
            once = true;
            Tools.holdTask(12_000);
            if (!fromWake) {
                WakeService.pauseNow(); // ("Jarvis" listening lets the mic go now)
                try {
                    android.os.Vibrator v = app.getSystemService(android.os.Vibrator.class);
                    if (v != null) v.vibrate(android.os.VibrationEffect.createOneShot(40, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
                } catch (Throwable ignored) {}
            }
            JarvisAccessibility.updateControl("🎙️ వింటున్నాను…");
            if (Ears.chosen(p)) onceWithEars(app); else onceWithGoogle(app, p);
        });
    }

    private static void onceDone(Context app, String words, String why) {
        if (!once) return;
        once = false;
        MicQuiet.release(QUIET);
        SpeechRecognizer r = sr;
        sr = null;
        if (r != null) main.post(() -> { try { r.destroy(); } catch (Exception ignored) {} });
        boolean took = words != null && !words.trim().isEmpty() && Tools.heardDuringTask(app, words.trim(), false);
        if (!took) JarvisAccessibility.updateControl(why != null ? why : "🎙️ వినిపించలేదు: మళ్ళీ \"Jarvis\" అనండి / 🎙️ నొక్కండి");
        Tools.holdTask(0);
        if (new Prefs(app).wakeReady()) WakeService.resume(app); // ("Jarvis" is heard again while the task goes on)
    }

    private static void onceWithEars(Context app) {
        final Ears e = new Ears(app, new Prefs(app));
        e.start(8000, false, new Ears.Callback() {
            @Override public void opened() {}
            @Override public void level(float level) {}
            @Override public void understanding() { JarvisAccessibility.updateControl("🎙️ అర్థం చేసుకుంటున్నాను…"); }
            @Override public void heard(String text) { onceDone(app, text, null); }
            @Override public void failed(int error) { onceDone(app, null, null); }
        });
    }

    private static void onceWithGoogle(Context app, Prefs p) {
        if (!SpeechRecognizer.isRecognitionAvailable(app)) { onceDone(app, null, "🎙️ ఈ ఫోన్‌లో Google మాటల సేవ దొరకలేదు"); return; }
        Context sc = JarvisAccessibility.context(); // (the screen service: it may use the mic over another app)
        final SpeechRecognizer r;
        try { r = SpeechRecognizer.createSpeechRecognizer(sc != null ? sc : app); }
        catch (Exception e) { onceDone(app, null, "🎙️ మైక్ తెరవలేకపోయాను"); return; }
        sr = r;
        r.setRecognitionListener(new android.speech.RecognitionListener() {
            private boolean mine() { return sr == r && once; }
            @Override public void onReadyForSpeech(android.os.Bundle b) { if (mine()) JarvisAccessibility.updateControl("🎙️ వింటున్నాను… చెప్పండి"); }
            @Override public void onBeginningOfSpeech() { if (mine()) Tools.holdTask(12_000); }
            @Override public void onRmsChanged(float db) {}
            @Override public void onBufferReceived(byte[] b) {}
            @Override public void onEndOfSpeech() {}
            @Override public void onError(int error) {
                if (!mine()) return;
                boolean net = error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT;
                boolean mic = error == SpeechRecognizer.ERROR_AUDIO || error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS;
                onceDone(app, null, net ? "🎙️ నెట్ లేదు: మాట అర్థం కాలేదు" : mic ? "🎙️ మైక్ దొరకలేదు: కాసేపాగి 🎙️ నొక్కండి" : null);
            }
            @Override public void onResults(android.os.Bundle b) { if (mine()) onceDone(app, first(b), null); }
            @Override public void onPartialResults(android.os.Bundle b) {
                if (!mine()) return;
                String q = first(b);
                if (!q.isEmpty()) JarvisAccessibility.updateControl("🎙️ " + q);
            }
            @Override public void onEvent(int t, android.os.Bundle b) {}
        });
        String lang = p.listenLang();
        android.content.Intent i = new android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, lang);
        i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang);
        i.putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        i.putExtra(android.speech.RecognizerIntent.EXTRA_CALLING_PACKAGE, app.getPackageName());
        MicQuiet.hold(app, QUIET); // (the beeps kept quiet where it safely can)
        try { r.startListening(i); }
        catch (Exception e) { onceDone(app, null, "🎙️ మైక్ తెరవలేకపోయాను"); }
    }

    private static String first(android.os.Bundle r) {
        java.util.ArrayList<String> l = r == null ? null : r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return l == null || l.isEmpty() || l.get(0) == null ? "" : l.get(0).trim();
    }

    /** The task ended (done, a question for him, stopped): the mic is let go, "Jarvis" listening comes back. */
    static void stop(Context c) {
        if (once) main.post(() -> { if (once) { once = false; MicQuiet.release(QUIET); SpeechRecognizer r = sr; sr = null;
            if (r != null) try { r.destroy(); } catch (Exception ignored) {} } });
        boolean was = on || cur != null;
        on = false;
        Ears e = cur;
        cur = null;
        if (e != null) main.post(e::cancel);
        if (was && pausedWake && new Prefs(c.getApplicationContext()).wakeReady()) WakeService.resume(c.getApplicationContext());
        pausedWake = false;
    }
}
