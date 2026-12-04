package com.anil.jarvis;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 🎞️ వీడియో పనులు (camera + studio build 8, 4 Dec 2026), on the phone, ₹0, his original video never changed:
 * 🏃 hyperlapse (a long walk / ride video 4× / 8× / 16× faster, the least-shaky frames picked and the path smoothed),
 * 🎯 follow a person (a 9:16 reel or a closer 16:9 crop that follows the main person, the sound kept) and
 * 🎬 "ఈ వీడియో లాగా తీయి" (a video's shots and camera moves read → a recipe the pro camera guides him through).
 * New videos go to DCIM/Jarvis.
 */
public class ProVideoActivity extends Activity {
    static final String EXTRA_SECTION = "section", K_RECIPE = "procam_vrecipe";
    private static final int REQ_HYPER = 61, REQ_FOLLOW = 62, REQ_LIKE = 63;
    private static final String HDR_MSG = "ఇది 10-bit HDR వీడియో: ఇంకా దీనికి పని చేయదు. మామూలు (HDR ఆఫ్) వీడియోతో ప్రయత్నించండి.";

    static void open(Context c, String section) {
        Intent i = new Intent(c, ProVideoActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (section != null) i.putExtra(EXTRA_SECTION, section);
        c.startActivity(i);
    }

    private static final String[][] SECTIONS = {{"hyper", "🏃 హైపర్‌లాప్స్"}, {"follow", "🎯 మనిషిని అనుసరించు"}, {"like", "🎬 ఈ వీడియో లాగా"}};

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private Prefs p;
    private LinearLayout box, tabs, busyBox;
    private TextView busyView;
    private View stopView;
    private volatile boolean stop;
    private boolean destroyed;
    private String section = "hyper";

    private Uri hyperIn, followIn, likeIn;
    private int speed = 8;
    private boolean portrait = true;
    private Uri lastOut;
    private String lastLine = "", lastFor = "";

    private int dp(float v) { return Ui.dp(this, v); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        p = new Prefs(this);
        getWindow().setStatusBarColor(Ui.INK);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.INK);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(6), dp(8), dp(6), dp(6));
        top.setBackgroundColor(Ui.DEEP);
        TextView back = Ui.text(this, "‹", 22, Ui.TEXT);
        back.setPadding(dp(10), 0, dp(12), 0);
        back.setOnClickListener(v -> finish());
        top.addView(back);
        top.addView(Ui.text(this, "🎞️ వీడియో పనులు", 17, Ui.TEXT), new LinearLayout.LayoutParams(0, -2, 1));
        col.addView(top);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setBackgroundColor(Ui.DEEP);
        tabs = new LinearLayout(this);
        tabs.setPadding(dp(6), dp(2), dp(6), dp(8));
        hs.addView(tabs);
        col.addView(hs);
        ScrollView sv = new ScrollView(this);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(10), dp(14), dp(28));
        sv.addView(box);
        col.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        busyBox = new LinearLayout(this);
        busyBox.setOrientation(LinearLayout.VERTICAL);
        busyBox.setGravity(Gravity.CENTER_HORIZONTAL);
        busyBox.setBackground(Ui.round(this, 0xE6000000, 0x6674E4FF, 14));
        busyBox.setPadding(dp(16), dp(10), dp(16), dp(10));
        busyView = Ui.text(this, "", 15, Color.WHITE);
        busyView.setGravity(Gravity.CENTER);
        busyBox.addView(busyView);
        stopView = chip("✋ ఆపు", false, v -> { stop = true; busyView.setText("ఆపుతున్నాను…"); });
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
        sl.topMargin = dp(8);
        busyBox.addView(stopView, sl);
        busyBox.setVisibility(View.GONE);
        root.addView(busyBox, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(root);
        String s = getIntent().getStringExtra(EXTRA_SECTION);
        show(s == null || s.isEmpty() ? "hyper" : s);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        String s = i.getStringExtra(EXTRA_SECTION);
        if (s != null && !s.isEmpty()) show(s);
    }

    @Override protected void onDestroy() {
        destroyed = true;
        stop = true;
        work.shutdownNow();
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ================================================================ helpers

    private void busy(String s, boolean canStop) {
        busyView.setText(s == null ? "" : s);
        stopView.setVisibility(canStop ? View.VISIBLE : View.GONE);
        busyBox.setVisibility(s == null ? View.GONE : View.VISIBLE);
    }

    private void progress(String s) { ui.post(() -> { if (!destroyed && busyBox.getVisibility() == View.VISIBLE && !stop) busyView.setText(s); }); }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private void message(String s) {
        if (destroyed) return;
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setMessage(s).setPositiveButton("సరే", null).show();
    }

    private TextView chip(String s, boolean on, View.OnClickListener l) {
        TextView t = Ui.text(this, s, 13, on ? 0xFF05202A : Ui.TEXT);
        t.setPadding(dp(11), dp(6), dp(11), dp(6));
        t.setBackground(Ui.round(this, on ? Ui.CYAN : Ui.PANEL2, on ? 0 : Ui.LINE2, 999));
        t.setOnClickListener(l);
        return t;
    }

    private TextView gold(String s, View.OnClickListener l) {
        TextView t = chip(s, false, l);
        t.setTextSize(15);
        t.setBackground(Ui.round(this, Ui.GOLD, 0, 999));
        t.setTextColor(Ui.GOLD_INK);
        return t;
    }

    private LinearLayout row() {
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.setHorizontalScrollBarEnabled(false);
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(4), 0, dp(4));
        h.addView(r);
        box.addView(h, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    private void add(LinearLayout r, View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(6);
        r.addView(v, lp);
    }

    private void note(String s) {
        TextView t = Ui.text(this, s, 12.5f, Ui.MUTED);
        t.setPadding(dp(2), dp(6), dp(2), dp(4));
        box.addView(t);
    }

    private void head(String s) {
        TextView t = Ui.text(this, s, 15, Ui.GOLD);
        t.setPadding(dp(2), dp(14), dp(2), dp(4));
        box.addView(t);
    }

    private void line(String s) {
        TextView t = Ui.text(this, s, 13.5f, Ui.TEXT);
        t.setPadding(dp(2), dp(2), dp(2), dp(2));
        box.addView(t);
    }

    private void pickVideo(int req) {
        Intent i;
        if (Build.VERSION.SDK_INT >= 33) i = new Intent(MediaStore.ACTION_PICK_IMAGES).setType("video/*");
        else i = new Intent(Intent.ACTION_GET_CONTENT).setType("video/*").addCategory(Intent.CATEGORY_OPENABLE);
        try { startActivityForResult(i, req); } catch (Exception e) { toast("వీడియో ఎంచుకునే యాప్ తెరవలేకపోయాను"); }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        if (req == REQ_HYPER) { hyperIn = u; show("hyper"); }
        else if (req == REQ_FOLLOW) { followIn = u; show("follow"); }
        else if (req == REQ_LIKE) { likeIn = u; show("like"); }
    }

    private static String pct(int i, int n) { return Math.min(100, Math.round(i * 100f / Math.max(1, n))) + "%"; }

    // ================================================================ sections

    private void show(String s) {
        section = s;
        tabs.removeAllViews();
        for (String[] x : SECTIONS) {
            TextView c = chip(x[1], x[0].equals(section), v -> show(x[0]));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(6);
            tabs.addView(c, lp);
        }
        box.removeAllViews();
        switch (section) {
            case "follow": follow(); break;
            case "like": like(); break;
            default: hyper();
        }
    }

    private void result(String what) {
        if (!what.equals(lastFor) || lastOut == null) return;
        head("✅ అయింది");
        line(lastLine);
        LinearLayout r = row();
        add(r, chip("▶️ చూడు", false, v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(lastOut, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); }
            catch (Exception e) { toast("వీడియో చూపే యాప్ లేదు"); }
        }));
        add(r, chip("📤 పంపు", false, v -> StudioRender.share(this, lastOut, "video/mp4")));
    }

    // ---- 🏃 hyperlapse

    private void hyper() {
        note("నడుస్తూ / బైక్ మీద తీసిన పొడవాటి వీడియోని 4× / 8× / 16× వేగంగా: కుదుపు తక్కువ ఉన్న ఫ్రేమ్‌లు ఎంచుకుని, కదలిక మెత్తగా చేస్తాను (అంచులు కొంచెం కత్తిరిస్తాను). "
                + "కొత్త వీడియో DCIM/Jarvis లో; అసలు వీడియో మారదు. శబ్దం ఉండదు. ఖర్చు లేదు.");
        add(row(), gold(hyperIn == null ? "🎞️ వీడియో ఎంచుకోండి" : "🔄 వేరే వీడియో", v -> pickVideo(REQ_HYPER)));
        if (hyperIn != null) line("🎞️ వీడియో ఎంచుకున్నారు");
        head("⏩ వేగం");
        LinearLayout r = row();
        for (int s : ProExtras.SPEEDS) add(r, chip(s + "× " + (s == 4 ? "(నడక)" : s == 8 ? "(బైక్ / కారు)" : "(చాలా పొడవైనది)"), s == speed, v -> { speed = s; show("hyper"); }));
        note("ఉదా: 4 నిమిషాల బైక్ వీడియో 8× → 30 సెకన్లు.");
        if (hyperIn != null) add(row(), gold("▶️ హైపర్‌లాప్స్ చేయి", v -> runHyper(hyperIn, speed)));
        result("hyper");
    }

    private void runHyper(Uri u, int sp) {
        stop = false;
        busy("🏃 1 / 2: వీడియో చూస్తున్నాను…", true);
        work.execute(() -> {
            String err = null;
            Uri made = null;
            String line = "";
            VideoOut out = null;
            ParcelFileDescriptor fd = null;
            try {
                VideoIn v = new VideoIn(this, u);
                if (v.hdr) throw new IllegalStateException(HDR_MSG);
                final int gw = v.w >= v.h ? 128 : 72, gh = v.w >= v.h ? 72 : 128;
                ProExtras.HyperPick pick = new ProExtras.HyperPick(sp, gw, gh);
                final int total = v.frameCount();
                v.run((i, pts, f) -> {
                    if (i % 30 == 0) progress("🏃 1 / 2: ఫ్రేమ్‌లు ఎంచుకుంటున్నాను " + pct(i, total));
                    if (pick.wants(i)) pick.offer(i, f.gray(gw, gh));
                    return true;
                }, () -> stop);
                pick.finish();
                if (stop) throw new InterruptedException();
                int n = pick.chosen.size();
                if (n < 10) throw new IllegalStateException("వీడియో చాలా చిన్నది: " + sp + "× కి కనీసం " + Math.round(10f * sp / v.fps) + " సెకన్ల వీడియో కావాలి");
                float[] dx = new float[n], dy = new float[n];
                for (int k = 0; k < n; k++) { dx[k] = pick.shifts.get(k)[0]; dy[k] = pick.shifts.get(k)[1]; }
                float[] px = ProExtras.cumulative(dx), py = ProExtras.cumulative(dy);
                float[] ox = ProExtras.offsets(px, ProExtras.smooth(px, 8), 0.06f * gw), oy = ProExtras.offsets(py, ProExtras.smooth(py, 8), 0.06f * gh);
                Map<Integer, Integer> at = new HashMap<>();
                for (int k = 0; k < n; k++) at.put(pick.chosen.get(k), k);
                final int Wu = v.uprightW(), Hu = v.uprightH();
                final float cw = Wu * 0.88f, ch = Hu * 0.88f;
                float k0 = Math.min(1f, 1920f / Math.max(cw, ch));
                final int ow = Math.max(2, Math.round(cw * k0)) & ~1, oh = Math.max(2, Math.round(ch * k0)) & ~1;
                made = ProCam.newItem(this, ProCam.stamp() + "_hyperlapse.mp4", "video/mp4", true);
                if (made == null) throw new IllegalStateException("వీడియో ఫైల్ తయారు కాలేదు");
                fd = getContentResolver().openFileDescriptor(made, "rw");
                if (fd == null) throw new IllegalStateException("వీడియో ఫైల్ తెరవలేకపోయాను");
                final VideoOut o = new VideoOut(fd.getFileDescriptor(), ow, oh, 30, 0, null);
                out = o;
                final Bitmap bmp = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888);
                final int[] buf = new int[ow * oh];
                final float sxd = v.w / (float) gw, syd = v.h / (float) gh;
                v.run((i, pts, f) -> {
                    Integer k = at.get(i);
                    if (k == null) return !stop;
                    float[] d = ProExtras.upright(ox[k] * sxd, oy[k] * syd, v.rotation);
                    float l = Math.max(0, Math.min(Wu - cw, (Wu - cw) / 2 + d[0])), t = Math.max(0, Math.min(Hu - ch, (Hu - ch) / 2 + d[1]));
                    f.upright(l, t, cw, ch, bmp, buf);
                    o.frame(bmp, k * 1_000_000L / 30);
                    if (k % 10 == 0) progress("🏃 2 / 2: వీడియో తయారు చేస్తున్నాను " + pct(k, n));
                    return !stop && k < n - 1;
                }, () -> stop);
                if (stop) throw new InterruptedException();
                o.finish();
                out = null;
                fd.close();
                fd = null;
                ProCam.finish(this, made);
                line = "🏃 " + sp + "× హైపర్‌లాప్స్ · " + n + " ఫ్రేమ్‌లు · " + Math.round(n / 30f) + " సెకన్లు · DCIM/Jarvis";
            } catch (InterruptedException e) {
                err = "✋ ఆపారు";
            } catch (Throwable e) {
                err = e instanceof IllegalStateException && e.getMessage() != null ? e.getMessage() : e instanceof OutOfMemoryError ? "ఫోన్ మెమరీ సరిపోలేదు" : "హైపర్‌లాప్స్ తయారు కాలేదు (ఈ వీడియోని ఫోన్ చదవలేకపోయింది)";
            }
            done(err, made, line, out, fd, "hyper");
        });
    }

    /** The end of a job: the file kept (or removed when it failed), the result shown. */
    private void done(String err, Uri made, String line, VideoOut out, ParcelFileDescriptor fd, String what) {
        if (err != null) {
            if (out != null) out.abandon();
            try { if (fd != null) fd.close(); } catch (Exception ignored) {}
            if (made != null) try { getContentResolver().delete(made, null, null); } catch (Exception ignored) {}
        }
        final String fe = err;
        final Uri fm = made;
        ui.post(() -> {
            busy(null, false);
            if (fe != null) { message(fe); return; }
            lastOut = fm;
            lastLine = line;
            lastFor = what;
            if (!destroyed) show(what);
        });
    }

    // ---- 🎯 follow a person

    private void follow() {
        note("మనిషి నడుస్తూ / ఆడుతూ ఉన్న వీడియో (4K అయితే బెస్ట్): ఆ మనిషిని ఫోన్‌లోనే గుర్తించి (ఎవరో చెప్పను), ఫ్రేమ్ వాళ్ళని అనుసరించేలా కత్తిరిస్తాను. శబ్దం అలాగే ఉంటుంది. "
                + "కొత్త వీడియో DCIM/Jarvis లో. ఖర్చు లేదు.");
        add(row(), gold(followIn == null ? "🎞️ వీడియో ఎంచుకోండి" : "🔄 వేరే వీడియో", v -> pickVideo(REQ_FOLLOW)));
        if (followIn != null) line("🎞️ వీడియో ఎంచుకున్నారు");
        head("📐 ఆకారం");
        LinearLayout r = row();
        add(r, chip("📱 9:16 (రీల్స్ / స్టేటస్)", portrait, v -> { portrait = true; show("follow"); }));
        add(r, chip("🖥️ 16:9 (దగ్గరగా)", !portrait, v -> { portrait = false; show("follow"); }));
        note("ఒక్కరే ముఖ్యంగా కనిపించే వీడియోలకి బాగా పనిచేస్తుంది. చాలా మంది ఉంటే పెద్దగా కనిపించేవారిని అనుసరిస్తాను.");
        if (followIn != null) add(row(), gold("▶️ అనుసరించే వీడియో చేయి", v -> runFollow(followIn, portrait)));
        result("follow");
    }

    private void runFollow(Uri u, boolean tall) {
        stop = false;
        busy("🎯 1 / 2: మనిషిని వెతుకుతున్నాను…", true);
        work.execute(() -> {
            String err = null;
            Uri made = null;
            String line = "";
            VideoOut out = null;
            ParcelFileDescriptor fd = null;
            try {
                if (!PoseSee.available(this)) throw new IllegalStateException("మనిషిని గుర్తించే మోడల్ ఈ బిల్డ్‌లో లేదు");
                VideoIn v = new VideoIn(this, u);
                if (v.hdr) throw new IllegalStateException(HDR_MSG);
                final int Wu = v.uprightW(), Hu = v.uprightH();
                float cw, ch;
                if (tall) { ch = Hu; cw = Hu * 9f / 16f; if (cw > Wu) { cw = Wu; ch = Math.min(Hu, Wu * 16f / 9f); } }
                else { cw = Wu * 2f / 3f; ch = cw * 9f / 16f; if (ch > Hu) { ch = Hu * 2f / 3f; cw = Math.min(Wu, ch * 16f / 9f); } }
                final float fcw = cw, fch = ch;
                float k0 = Math.min(1f, Math.min((tall ? 1080f : 1920f) / cw, (tall ? 1920f : 1080f) / ch));
                final int ow = Math.max(2, Math.round(cw * k0)) & ~1, oh = Math.max(2, Math.round(ch * k0)) & ~1;
                final int step = Math.max(1, Math.round(v.fps / 8f));
                float ks = 256f / Math.max(Wu, Hu);
                final int sw = Math.max(16, Math.round(Wu * ks)), sh = Math.max(16, Math.round(Hu * ks));
                final Bitmap small = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
                final int[] sbuf = new int[sw * sh];
                final List<Float> cxs = new ArrayList<>(), cys = new ArrayList<>();
                final long[] first = {-1};
                final int[] seen = {0};
                final int total = v.frameCount();
                try (PoseSee pose = new PoseSee(this)) {
                    v.run((i, pts, f) -> {
                        if (first[0] < 0) first[0] = pts;
                        float cx = Float.NaN, cy = Float.NaN;
                        if (i % step == 0) {
                            f.upright(0, 0, Wu, Hu, small, sbuf);
                            List<ShotSense.Body> bs = pose.bodies(small);
                            if (!bs.isEmpty()) {
                                ShotSense.Body b = bs.get(0);
                                cx = Math.max(0, Math.min(1, b.cx()));
                                cy = Math.max(0, Math.min(1, (b.top() + b.bottom()) / 2f));
                                seen[0]++;
                            }
                            if (i % (step * 8) == 0) progress("🎯 1 / 2: మనిషిని వెతుకుతున్నాను " + pct(i, total));
                        }
                        cxs.add(cx);
                        cys.add(cy);
                        return true;
                    }, () -> stop);
                }
                if (stop) throw new InterruptedException();
                if (seen[0] == 0) throw new IllegalStateException("ఈ వీడియోలో మనిషి కనిపించలేదు");
                int n = cxs.size();
                float[] cx = new float[n], cy = new float[n];
                for (int i = 0; i < n; i++) { cx[i] = cxs.get(i); cy[i] = cys.get(i); }
                int rad = Math.max(3, Math.round(v.fps * 0.8f));
                cx = ProExtras.smooth(ProExtras.fillGaps(cx, 0.5f), rad);
                cy = ProExtras.smooth(ProExtras.fillGaps(cy, 0.5f), rad);
                final float[] fx = cx, fy = cy;
                made = ProCam.newItem(this, ProCam.stamp() + "_follow.mp4", "video/mp4", true);
                if (made == null) throw new IllegalStateException("వీడియో ఫైల్ తయారు కాలేదు");
                fd = getContentResolver().openFileDescriptor(made, "rw");
                if (fd == null) throw new IllegalStateException("వీడియో ఫైల్ తెరవలేకపోయాను");
                final VideoOut o = new VideoOut(fd.getFileDescriptor(), ow, oh, Math.round(v.fps), 0, v.audioFormat);
                out = o;
                final Bitmap bmp = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888);
                final int[] buf = new int[ow * oh];
                final long start = Math.max(0, first[0]);
                final long[] lastPts = {0};
                try (VideoIn.Sound sound = v.new Sound(start)) {
                    v.run((i, pts, f) -> {
                        int k = Math.min(n - 1, i);
                        float l = ProExtras.cropStart(fx[k], fcw / Wu) * Wu, t = ProExtras.cropStart(fy[k], fch / Hu) * Hu;
                        f.upright(l, t, fcw, fch, bmp, buf);
                        long rel = Math.max(0, pts - start);
                        o.frame(bmp, rel);
                        lastPts[0] = rel;
                        sound.until(o.videoUs(), o);
                        if (i % 15 == 0) progress("🎯 2 / 2: వీడియో తయారు చేస్తున్నాను " + pct(i, n));
                        return !stop;
                    }, () -> stop);
                    if (stop) throw new InterruptedException();
                    sound.until(lastPts[0] + 100_000, o);
                }
                o.finish();
                out = null;
                fd.close();
                fd = null;
                ProCam.finish(this, made);
                line = "🎯 " + (tall ? "9:16" : "16:9") + " · " + ow + "×" + oh + " · శబ్దంతో · DCIM/Jarvis";
            } catch (InterruptedException e) {
                err = "✋ ఆపారు";
            } catch (Throwable e) {
                err = e instanceof IllegalStateException && e.getMessage() != null ? e.getMessage() : e instanceof OutOfMemoryError ? "ఫోన్ మెమరీ సరిపోలేదు" : "వీడియో తయారు కాలేదు (ఈ వీడియోని ఫోన్ చదవలేకపోయింది)";
            }
            done(err, made, line, out, fd, "follow");
        });
    }

    // ---- 🎬 "ఈ వీడియో లాగా తీయి"

    private void like() {
        note("మీకు నచ్చిన వీడియో (రీల్ / ట్రైలర్ / ఫ్రెండ్ వీడియో) ఎంచుకోండి: దాని షాట్లు (ఎక్కడ కట్), ప్రతి షాట్‌లో కెమెరా ఎలా కదిలిందో (పాన్ / టిల్ట్ / ముందుకి / కదలకుండా), ఎంత సేపు అనేది ఫోన్‌లోనే చూస్తాను. "
                + "తర్వాత 📸 ప్రో కెమెరా ఒక్కో షాట్ చెప్పి, 3-2-1 తో రికార్డ్ చేయిస్తుంది. ఆ వీడియో ఏమీ కాపీ చేయను, ఎక్కడికీ పంపను. ఖర్చు లేదు.");
        add(row(), gold(likeIn == null ? "🎞️ వీడియో ఎంచుకోండి" : "🔄 వేరే వీడియో", v -> pickVideo(REQ_LIKE)));
        if (likeIn != null) add(row(), gold("🔍 షాట్లు చూడు", v -> runLike(likeIn)));
        List<ProExtras.Shot> saved = ProSpecial.saved(p);
        if (saved != null && !saved.isEmpty()) {
            head("🎬 రెసిపీ: " + ProSpecial.savedName(p));
            for (int i = 0; i < saved.size(); i++) line(saved.get(i).line(i, saved.size()));
            add(row(), gold("🎥 కెమెరాలో ఈ రెసిపీతో తీయి", v -> ProCameraActivity.openRecipe(this)));
            note("కెమెరాలో 📸 / ▶️ నొక్కితే ఒక్కో షాట్: చెప్పి, 3-2-1, రికార్డ్, సమయానికి ఆపుతుంది. తిప్పుతున్నప్పుడు 🐢 / 🐇 / 👍 స్క్రీన్ మీద.");
        }
    }

    private void runLike(Uri u) {
        stop = false;
        busy("🎬 షాట్లు చూస్తున్నాను…", true);
        work.execute(() -> {
            String err = null;
            try {
                VideoIn v = new VideoIn(this, u);
                if (v.hdr) throw new IllegalStateException(HDR_MSG);
                final int gw = v.w >= v.h ? 96 : 54, gh = v.w >= v.h ? 54 : 96;
                final int step = Math.max(1, Math.round(v.fps / 6f));
                final float fpsS = v.fps / step;
                final List<float[]> rows = new ArrayList<>(); // dx, dy, zoom, diff (upright)
                final float[][] prev = {null};
                final int total = v.frameCount();
                v.run((i, pts, f) -> {
                    if (i % step != 0) return true;
                    float[] g = f.gray(gw, gh);
                    if (prev[0] == null) rows.add(new float[]{0, 0, 1, 0});
                    else {
                        float[] sh = ProExtras.shift(prev[0], g, gw, gh, 6);
                        float[] d = ProExtras.upright(sh[0], sh[1], v.rotation);
                        rows.add(new float[]{d[0], d[1], ProExtras.zoom(prev[0], g, gw, gh), ProExtras.diff(prev[0], g)});
                    }
                    prev[0] = g;
                    if (rows.size() % 6 == 0) progress("🎬 షాట్లు చూస్తున్నాను " + pct(i, total));
                    return rows.size() < 6 * 180; // (the first 3 minutes are enough)
                }, () -> stop);
                if (stop) throw new InterruptedException();
                int n = rows.size();
                if (n < 4) throw new IllegalStateException("వీడియో చాలా చిన్నది");
                float[] dx = new float[n], dy = new float[n], zz = new float[n], df = new float[n];
                for (int i = 0; i < n; i++) { float[] r = rows.get(i); dx[i] = r[0]; dy[i] = r[1]; zz[i] = r[2]; df[i] = r[3]; }
                int uprightGw = v.rotation % 180 == 0 ? gw : gh;
                List<ProExtras.Shot> shots = ProExtras.shots(dx, dy, zz, df, fpsS, uprightGw);
                String name = "వీడియో రెసిపీ (" + shots.size() + " షాట్లు)";
                p.sp.edit().putString(K_RECIPE, ProExtras.pack(shots, name).toString()).apply();
            } catch (InterruptedException e) {
                err = "✋ ఆపారు";
            } catch (Throwable e) {
                err = e instanceof IllegalStateException && e.getMessage() != null ? e.getMessage() : "ఈ వీడియోని ఫోన్ చదవలేకపోయింది";
            }
            final String fe = err;
            ui.post(() -> {
                busy(null, false);
                if (fe != null) { message(fe); return; }
                if (!destroyed) show("like");
            });
        });
    }
}
