package com.anil.jarvis;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;

/**
 * 🎙️ (17 Dec) One sentence heard for a box (📁 case boards' filter, 🧊 360°, 🗺️ Jarvis Maps' search), the way he chose
 * in Settings → "మీ మాటలు వినే పద్ధతి" (Jarvis's own mic: no beeps), instead of Google's voice typing pop-up with its
 * beeps. A small box shows what is heard; ✕ stops it.
 */
final class Dictate implements VoiceIO.Listener {
    private final Activity a;
    private final Prefs p;
    private final java.util.function.Consumer<String> then;
    private final Handler main = new Handler(Looper.getMainLooper());
    private VoiceIO voice;
    private AlertDialog dlg;
    private TextView line;
    private boolean ready, done, talkSet;

    private Dictate(Activity a, java.util.function.Consumer<String> then) {
        this.a = a;
        this.p = new Prefs(a);
        this.then = then;
    }

    /** Listens once; his words go to then (nothing when nothing clear was heard or he closed it). */
    static void once(Activity a, String prompt, java.util.function.Consumer<String> then) {
        if (a == null || a.isFinishing()) return;
        if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 47);
            android.widget.Toast.makeText(a, "🎙️ మైక్ అనుమతి ఇచ్చి మళ్ళీ నొక్కండి", android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        new Dictate(a, then).go(prompt);
    }

    private void go(String prompt) {
        line = Ui.text(a, "🎙️ వింటున్నాను…", 16, Ui.TEXT);
        int pad = Ui.dp(a, 20);
        line.setPadding(pad, Ui.dp(a, 12), pad, Ui.dp(a, 6));
        try {
            dlg = new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("🎙️ " + (prompt == null ? "చెప్పండి" : prompt)).setView(line)
                    .setNegativeButton("✕ వద్దు", (d, w) -> finish(null))
                    .setOnCancelListener(d -> finish(null)).show();
        } catch (Exception e) { return; }
        if (!MainActivity.inConversation) { talkSet = true; MainActivity.talking(true); }
        WakeService.pause(a);
        voice = new VoiceIO(a, p, this);
        Sfx.chirp(a, p);
        main.postDelayed(() -> { if (!ready && !done) onVoiceReady(); }, 1500); // (in case the voice is ready before this listens)
    }

    private void finish(String words) {
        if (done) return;
        done = true;
        try { if (dlg != null) dlg.dismiss(); } catch (Exception ignored) {}
        if (voice != null) { try { voice.cancelListening(); } catch (Exception ignored) {} voice.shutdown(); }
        if (talkSet) { talkSet = false; MainActivity.talking(false); }
        if (p.wakeReady()) WakeService.resume(a);
        if (words != null && !words.trim().isEmpty()) then.accept(words.trim());
    }

    @Override public void onVoiceReady() {
        if (ready || done) return;
        ready = true;
        VoiceIO.yieldOthers(voice);
        voice.listen(p.listenLang());
    }

    @Override public void onListening() { if (!done) line.setText("🎙️ వింటున్నాను…"); }

    @Override public void onUnderstanding() { if (!done) line.setText("🎙️ అర్థం చేసుకుంటున్నాను…"); }

    @Override public void onPartial(String text) { if (!done && text != null && !text.trim().isEmpty()) line.setText("🎙️ “" + text.trim() + "”"); }

    @Override public void onHeard(String text) { finish(text); }

    @Override public void onListenFailed(int error) {
        if (done) return;
        line.setText(error == Ears.ERROR_NO_KEY ? "మాటలు వినే AI కి key లేదు (Settings → వాయిస్)" : "ఏమీ స్పష్టంగా వినిపించలేదు");
        main.postDelayed(() -> finish(null), 1400);
    }

    @Override public void onMicTaken() { if (!done) finish(null); }

    @Override public void onLevel(float level) {}

    @Override public void onSpeakStart() {}

    @Override public void onSpeakDone() {}

    @Override public void onBargeIn() {}
}
