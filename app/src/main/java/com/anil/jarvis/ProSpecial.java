package com.anil.jarvis;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 📷 The pro camera's special shots (camera + studio build 8, 4 Dec 2026), all on the phone, ₹0:
 * 🌌 long exposure (on a stand: frames for 4–30 s added into one ~5 MP photo — light trails or silky water),
 * ⏱️ time-lapse (one frame every 1–10 s into a 30 fps 1080p video, until he stops) and
 * 🎬 "ఈ వీడియో లాగా తీయి" (a video's shots one by one: what to do, a 3-2-1, the recording started and stopped for
 * him, his turning speed shown while filming). The shutter starts them; the bar shows what is on and ✕ ends it.
 */
final class ProSpecial {
    interface Host {
        Activity act();
        ProCam cam();
        String aspect();
        int deviceDeg();
        float panRate();   // deg/s now (turning left-right)
        float tiltRate();  // deg/s now (turning up-down)
        float shake();
        void toast(String s);
        void say(String s);
        void beep();
        void count(int n); // the big number on the screen (0 = none)
        void video(boolean on);
        void record(boolean on);
        boolean recording();
    }

    private static final int NONE = 0, LONG = 1, LAPSE = 2, RECIPE = 3;

    private final Host h;
    private final Activity a;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private LinearLayout bar, chips;
    private TextView line;
    private int what = NONE;
    private volatile boolean running;

    // 🌌
    private int longKind = ProExtras.TRAILS, longSecs = 8;
    private volatile ProExtras.Stack stack;
    private volatile boolean adding;
    private volatile int added;
    private long longStart;
    private int longDeg;

    // ⏱️
    private int lapseSecs = 2;
    private volatile VideoOut out;
    private volatile Uri outUri;
    private volatile ParcelFileDescriptor outFd;
    private volatile long lastTs;
    private volatile int frames;
    private long lapseStart;
    private int lapseDeg;
    private Bitmap lapseBmp;
    private int[] lapsePx;

    // 🎬
    private List<ProExtras.Shot> shots = new ArrayList<>();
    private String recipeName = "";
    private int shot;
    private long shotStart;
    private boolean shotRecording;

    ProSpecial(Host h) {
        this.h = h;
        a = h.act();
    }

    private int dp(float v) { return Ui.dp(a, v); }

    View bar() {
        bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackground(Ui.round(a, 0xDD0C1D29, 0xCC74E4FF, 12));
        bar.setPadding(dp(10), dp(6), dp(8), dp(6));
        line = Ui.text(a, "", 13.5f, Color.WHITE);
        bar.addView(line);
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        chips = new LinearLayout(a);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        chips.setPadding(0, dp(4), 0, 0);
        hs.addView(chips);
        bar.addView(hs);
        bar.setVisibility(View.GONE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(6);
        bar.setLayoutParams(lp);
        return bar;
    }

    boolean on() { return what != NONE; }

    /** Busy with frames / a shot (photos and other shutters wait). */
    boolean running() { return running; }

    private void chip(String s, boolean on, View.OnClickListener l) {
        TextView t = Ui.text(a, s, 13, on ? 0xFF05202A : Color.WHITE);
        t.setPadding(dp(10), dp(5), dp(10), dp(5));
        t.setBackground(Ui.round(a, on ? 0xFF74E4FF : 0x66000000, on ? 0 : 0x55FFFFFF, 999));
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(6);
        chips.addView(t, lp);
    }

    private void show() {
        if (bar == null) return;
        bar.setVisibility(what == NONE ? View.GONE : View.VISIBLE);
        chips.removeAllViews();
        switch (what) {
            case LONG:
                line.setText(running ? longLine() : "🌌 లాంగ్ ఎక్స్‌పోజర్: " + kindName() + " · " + longSecs + " సె\nఫోన్ స్టాండ్ మీద / గోడకి ఆనించి పెట్టి 📸 నొక్కండి (2 సె తర్వాత మొదలు).");
                if (!running) {
                    for (String[] k : ProExtras.KINDS) { int kind = k[0].equals("trails") ? ProExtras.TRAILS : ProExtras.MEAN; chip(k[1], kind == longKind, v -> { longKind = kind; show(); }); }
                    for (int s : ProExtras.SECONDS) chip(s + " సె", s == longSecs, v -> { longSecs = s; show(); });
                } else chip("✋ ఇప్పుడే ముగించు", false, v -> finishLong());
                chip("✕", false, v -> end());
                break;
            case LAPSE:
                line.setText(running ? lapseLine() : "⏱️ టైమ్-లాప్స్: ప్రతి " + lapseSecs + " సెకన్లకి ఒక ఫోటో → 30 fps వీడియో\n📸 నొక్కితే మొదలు, మళ్ళీ నొక్కితే ఆపి వీడియో సేవ్. (10 సెకన్ల వీడియోకి " + mins(ProExtras.minutesFor(10, lapseSecs)) + ")");
                if (!running) for (int s : ProExtras.INTERVALS) chip(s + " సె", s == lapseSecs, v -> { lapseSecs = s; show(); });
                else chip("⏹️ ఆపి సేవ్", false, v -> stopLapse());
                chip("✕", false, v -> end());
                break;
            case RECIPE:
                if (shot >= shots.size()) {
                    line.setText("🎬 " + recipeName + ": అన్ని " + shots.size() + " షాట్లు అయ్యాయి ✅\nవీడియోలు గ్యాలరీలో (DCIM/Jarvis). కలిపి ఒకే వీడియో: 🎞️ నొక్కండి.");
                    chip("🎞️ ఈ షాట్లు కలిపి వీడియో", true, v -> MovieActivity.open(a, "today"));
                    chip("🔁 మళ్ళీ మొదటి నుంచి", false, v -> { shot = 0; show(); });
                } else {
                    ProExtras.Shot s = shots.get(shot);
                    line.setText(running ? recipeLine() : "🎬 " + s.line(shot, shots.size()) + "\n▶️ నొక్కితే చెప్పి, 3-2-1 తర్వాత నేనే రికార్డ్ మొదలు పెట్టి " + Math.round(s.seconds) + " సెకన్లకి ఆపుతాను.");
                    if (!running) {
                        chip("▶️ ఈ షాట్ తీయి", true, v -> startShot());
                        if (shot > 0) chip("⏮️", false, v -> { shot--; show(); });
                        if (shot < shots.size() - 1) chip("⏭️", false, v -> { shot++; show(); });
                    } else chip("⏹️ ఆపు", false, v -> stopShot(false));
                }
                chip("✕", false, v -> end());
                break;
            default:
        }
    }

    private static String mins(float m) { return m < 1 ? Math.round(m * 60) + " సెకన్లు తీయాలి" : (m < 10 ? String.format(java.util.Locale.ROOT, "%.1f", m) : String.valueOf(Math.round(m))) + " నిమిషాలు తీయాలి"; }

    private String kindName() { return longKind == ProExtras.TRAILS ? ProExtras.KINDS[0][1] : ProExtras.KINDS[1][1]; }

    /** The shutter: true = it was ours. */
    boolean press() {
        switch (what) {
            case LONG: if (!running) startLong(); return true;
            case LAPSE: if (running) stopLapse(); else startLapse(); return true;
            case RECIPE: if (!running && shot < shots.size()) startShot(); else if (running) stopShot(false); return true;
            default: return false;
        }
    }

    // ================================================================ starting / ending

    void armLong() { if (running) return; what = LONG; show(); h.say("లాంగ్ ఎక్స్‌పోజర్: ఫోన్ కదలకుండా పెట్టి షట్టర్ నొక్కండి"); }

    void armLapse() { if (running) return; what = LAPSE; show(); h.say("టైమ్-లాప్స్: ఫోన్ కదలకుండా పెట్టి షట్టర్ నొక్కండి"); }

    void recipe(List<ProExtras.Shot> list, String name) {
        if (running || list == null || list.isEmpty()) return;
        shots = list;
        recipeName = name == null || name.isEmpty() ? "వీడియో రెసిపీ" : name;
        shot = 0;
        what = RECIPE;
        h.video(true);
        show();
        h.say(shots.size() + " షాట్లు. మొదటిది: " + ProExtras.MOVE[shots.get(0).move]);
    }

    /** ✕ / leaving the screen: whatever runs is finished properly (a time-lapse is saved). */
    void end() {
        if (what == LONG && running) finishLong();
        if (what == LAPSE && running) stopLapse();
        if (what == RECIPE && running) stopShot(true);
        what = NONE;
        show();
    }

    /** Leaving the screen: what runs is finished properly (a time-lapse saved); the mode itself stays. */
    void pause() {
        if (what == LONG && running) finishLong();
        if (what == LAPSE && running) stopLapse();
        if (what == RECIPE && running) stopShot(true);
        show();
    }

    void close() { end(); work.shutdown(); }

    // ================================================================ 🌌 long exposure

    private void startLong() {
        ProCam cam = h.cam();
        if (cam.mode() != ProCam.PHOTO || !cam.open() || cam.busy()) { h.toast("ఫోటో మోడ్‌లో, కెమెరా సిద్ధమయ్యాక"); return; }
        running = true;
        cam.deviceDeg = h.deviceDeg();
        longDeg = cam.turnDeg();
        added = 0;
        stack = null;
        show();
        line.setText("🌌 2 సెకన్లలో మొదలు… ఫోన్ ముట్టుకోకండి");
        ui.postDelayed(() -> {
            if (!running || what != LONG) return;
            int[] asp = aspect();
            longStart = System.currentTimeMillis() + 900; // (the new session settles, then the light is held)
            ui.postDelayed(() -> { if (running && what == LONG) cam.aeLock(true); }, 700);
            cam.frames(5_200_000L, asp[0], asp[1], new ProCam.FrameSink() {
                @Override public boolean want(long ts) { return running && !adding && System.currentTimeMillis() >= longStart; }
                @Override public void frame(byte[] nv, int w, int hh, long ts) {
                    adding = true;
                    work.execute(() -> {
                        try {
                            if (stack == null) stack = new ProExtras.Stack(w, hh, longKind);
                            if (stack.w == (w & ~1) && stack.h == (hh & ~1)) { stack.add(nv); added = stack.n; }
                        } catch (Throwable t) { running = false; }
                        adding = false;
                    });
                }
            });
            ui.post(longTick);
        }, 2000);
    }

    private final Runnable longTick = new Runnable() {
        @Override public void run() {
            if (!running || what != LONG) return;
            long el = System.currentTimeMillis() - longStart;
            if (el >= longSecs * 1000L) { finishLong(); return; }
            line.setText(longLine());
            ui.postDelayed(this, 250);
        }
    };

    private String longLine() {
        long el = Math.max(0, System.currentTimeMillis() - longStart);
        return "🌌 " + Math.min(longSecs, el / 1000) + " / " + longSecs + " సె · " + added + " ఫోటోలు కలిపాను" + (h.shake() > 3 ? "\n📳 ఫోన్ కదులుతోంది: స్టాండ్ మీద పెట్టండి" : "\nఫోన్ ముట్టుకోకండి");
    }

    private void finishLong() {
        if (!running) return;
        running = false;
        ui.removeCallbacks(longTick);
        ProCam cam = h.cam();
        cam.stopFrames();
        line.setText("🌌 " + added + " ఫోటోలు ఒకటిగా చేస్తున్నాను…");
        final int deg = longDeg;
        final String note = "🌌 లాంగ్ ఎక్స్‌పోజర్ · " + kindName() + " · " + longSecs + " సె";
        work.execute(() -> {
            ProExtras.Stack s = stack;
            stack = null;
            byte[] nv = s == null ? null : s.result();
            if (nv == null || s.n < 3) { ui.post(() -> { h.toast("ఫోటోలు సరిగ్గా రాలేదు, మళ్ళీ ప్రయత్నించండి"); show(); }); return; }
            cam.saveFrame(nv, s.w, s.h, note + " (" + s.n + " ఫోటోలు)", deg);
            ui.post(this::show);
        });
    }

    // ================================================================ ⏱️ time-lapse

    private void startLapse() {
        ProCam cam = h.cam();
        if (cam.mode() != ProCam.PHOTO || !cam.open() || cam.busy()) { h.toast("ఫోటో మోడ్‌లో, కెమెరా సిద్ధమయ్యాక"); return; }
        cam.deviceDeg = h.deviceDeg();
        lapseDeg = cam.turnDeg();
        String name = ProCam.stamp() + "_timelapse.mp4";
        Uri u = ProCam.newItem(a, name, "video/mp4", true);
        if (u == null) { h.toast("వీడియో ఫైల్ తయారు కాలేదు"); return; }
        try { outFd = a.getContentResolver().openFileDescriptor(u, "rw"); } catch (Exception e) { outFd = null; }
        if (outFd == null) { try { a.getContentResolver().delete(u, null, null); } catch (Exception ignored) {} h.toast("వీడియో ఫైల్ తెరవలేకపోయాను"); return; }
        outUri = u;
        out = null;
        frames = 0;
        lastTs = 0;
        running = true;
        lapseStart = System.currentTimeMillis();
        show();
        final long gap = lapseSecs * 1_000_000_000L;
        cam.frames(2_100_000L, 16, 9, new ProCam.FrameSink() {
            @Override public boolean want(long ts) { return running && !adding && (lastTs == 0 || ts - lastTs >= gap); }
            @Override public void frame(byte[] nv, int w, int hh, long ts) {
                lastTs = ts;
                adding = true;
                work.execute(() -> {
                    try {
                        int W = w & ~1, H = hh & ~1;
                        if (out == null) out = new VideoOut(outFd.getFileDescriptor(), W, H, ProExtras.LAPSE_FPS, lapseDeg, null);
                        if (lapseBmp == null || lapseBmp.getWidth() != W || lapseBmp.getHeight() != H) {
                            lapseBmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
                            lapsePx = new int[W * H];
                        }
                        ProExtras.nv21ToArgb(nv, W, H, lapsePx);
                        lapseBmp.setPixels(lapsePx, 0, W, 0, 0, W, H);
                        out.frame(lapseBmp, frames * 1_000_000L / ProExtras.LAPSE_FPS);
                        frames++;
                    } catch (Throwable t) {
                        running = false;
                        ui.post(() -> { h.toast("టైమ్-లాప్స్ ఆగిపోయింది"); stopLapse(); });
                    }
                    adding = false;
                });
            }
        });
        ui.post(lapseTick);
    }

    private final Runnable lapseTick = new Runnable() {
        @Override public void run() {
            if (!running || what != LAPSE) return;
            line.setText(lapseLine());
            ui.postDelayed(this, 500);
        }
    };

    private String lapseLine() {
        long s = (System.currentTimeMillis() - lapseStart) / 1000;
        return ProExtras.lapseLine(frames) + " · " + (s / 60) + ":" + String.format(java.util.Locale.ROOT, "%02d", s % 60) + " తీస్తున్నాను\n📸 / ⏹️ నొక్కితే ఆపి సేవ్. ఫోన్ కదలకుండా ఉంచండి.";
    }

    private boolean stopping;

    private void stopLapse() {
        if (stopping) return;
        stopping = true;
        running = false;
        ui.removeCallbacks(lapseTick);
        h.cam().stopFrames();
        line.setText("⏱️ వీడియో సేవ్ చేస్తున్నాను…");
        final Uri u = outUri;
        work.execute(() -> {
            VideoOut o = out;
            out = null;
            int n = frames;
            boolean ok = false;
            try {
                if (o != null && n >= 2) { o.finish(); ok = true; }
                else if (o != null) o.abandon();
            } catch (Throwable t) { ok = false; }
            try { if (outFd != null) outFd.close(); } catch (Exception ignored) {}
            outFd = null;
            if (u != null) {
                if (ok) {
                    ProCam.finish(a, u);
                    h.cam().tellSaved(u, "⏱️ టైమ్-లాప్స్ · " + n + " ఫోటోలు · ప్రతి " + lapseSecs + " సె", thumb(u));
                } else try { a.getContentResolver().delete(u, null, null); } catch (Exception ignored) {}
            }
            final boolean fok = ok;
            final int fn = n;
            ui.post(() -> {
                stopping = false;
                h.toast(fok ? "⏱️ టైమ్-లాప్స్ సేవ్ చేశాను (" + fn + " ఫోటోలు)" : "టైమ్-లాప్స్‌కి కనీసం 2 ఫోటోలు కావాలి");
                show();
            });
        });
    }

    private Bitmap thumb(Uri u) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(a, u);
            Bitmap b = r.getFrameAtTime(0);
            if (b == null) return null;
            float k = 160f / Math.max(b.getWidth(), b.getHeight());
            Bitmap s = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * k)), Math.max(1, Math.round(b.getHeight() * k)), true);
            if (s != b) b.recycle();
            return s;
        } catch (Exception e) { return null; } finally { try { r.release(); } catch (Exception ignored) {} }
    }

    private int[] aspect() {
        String s = h.aspect();
        return "16:9".equals(s) ? new int[]{16, 9} : new int[]{4, 3};
    }

    // ================================================================ 🎬 a video's shots, one by one

    private void startShot() {
        if (shot >= shots.size() || running) return;
        if (h.cam().mode() != ProCam.VIDEO) { h.video(true); ui.postDelayed(this::startShot, 900); return; }
        ProExtras.Shot s = shots.get(shot);
        running = true;
        show();
        h.say(ProExtras.MOVE[s.move] + (s.move == ProExtras.STILL || s.move == ProExtras.PUSH || s.move == ProExtras.PULL ? "" : ", " + ProExtras.speedWord(s.degPerSec)) + ". " + Math.round(s.seconds) + " సెకన్లు.");
        final int[] n = {3};
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (!running || what != RECIPE) { h.count(0); return; }
                if (n[0] > 0) { h.count(n[0]); h.beep(); n[0]--; ui.postDelayed(this, 1000); return; }
                h.count(0);
                shotRecording = true;
                shotStart = System.currentTimeMillis();
                h.record(true);
                ui.post(shotTick);
            }
        }, 2600);
    }

    private final Runnable shotTick = new Runnable() {
        @Override public void run() {
            if (!running || what != RECIPE || shot >= shots.size()) return;
            ProExtras.Shot s = shots.get(shot);
            long el = System.currentTimeMillis() - shotStart;
            if (el >= s.seconds * 1000 + 700) { stopShot(false); return; } // (the recorder takes a moment to start)
            line.setText(recipeLine());
            ui.postDelayed(this, 200);
        }
    };

    private String recipeLine() {
        ProExtras.Shot s = shots.get(Math.min(shot, shots.size() - 1));
        if (!shotRecording) return "🎬 " + s.line(shot, shots.size()) + "\nసిద్ధం…";
        float left = Math.max(0, s.seconds - (System.currentTimeMillis() - shotStart) / 1000f);
        float speed = s.move == ProExtras.TILT_U || s.move == ProExtras.TILT_D ? h.tiltRate() : h.panRate();
        String pace = s.move == ProExtras.PUSH ? "🚶 నెమ్మదిగా ముందుకి" : s.move == ProExtras.PULL ? "🔙 నెమ్మదిగా వెనక్కి" : ProExtras.pace(speed, s.move == ProExtras.STILL ? 0 : s.degPerSec);
        return "🔴 " + ProExtras.MOVE[s.move] + " · " + String.format(java.util.Locale.ROOT, "%.1f", left) + " సె\n" + pace;
    }

    private void stopShot(boolean quiet) {
        ui.removeCallbacks(shotTick);
        boolean was = shotRecording;
        shotRecording = false;
        running = false;
        h.count(0);
        if (was && h.recording()) h.record(false);
        if (was) shot++;
        if (!quiet) {
            show();
            if (shot < shots.size()) h.toast("✅ షాట్ " + shot + " అయింది. తర్వాతది: " + ProExtras.MOVE[shots.get(shot).move]);
        }
    }

    /** The recipe saved by the video tools (or null). */
    static List<ProExtras.Shot> saved(Prefs p) {
        try { return ProExtras.unpack(new org.json.JSONObject(p.sp.getString(ProVideoActivity.K_RECIPE, "{}"))); } catch (Exception e) { return null; }
    }

    static String savedName(Prefs p) {
        try { return new org.json.JSONObject(p.sp.getString(ProVideoActivity.K_RECIPE, "{}")).optString("name"); } catch (Exception e) { return ""; }
    }

    /** The 🪄 choices for these (from the smart menu). */
    void menu(Prefs p) {
        List<String> items = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        items.add("🌌 లాంగ్ ఎక్స్‌పోజర్ (లైట్ గీతలు / నీళ్ళు మెత్తగా)"); acts.add(this::armLong);
        items.add("⏱️ టైమ్-లాప్స్ (నెమ్మదిగా జరిగేది వేగంగా)"); acts.add(this::armLapse);
        List<ProExtras.Shot> r = saved(p);
        if (r != null && !r.isEmpty()) { items.add("🎬 వీడియో రెసిపీతో తీయి: " + savedName(p) + " (" + r.size() + " షాట్లు)"); acts.add(() -> recipe(r, savedName(p))); }
        items.add("🎞️ వీడియో పనులు: హైపర్‌లాప్స్ / అనుసరించు / ఈ వీడియో లాగా"); acts.add(() -> ProVideoActivity.open(a, null));
        new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("📷 ప్రత్యేక షాట్లు")
                .setItems(items.toArray(new String[0]), (d, i) -> acts.get(i).run()).show();
    }
}
