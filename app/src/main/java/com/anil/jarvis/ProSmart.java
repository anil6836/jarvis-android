package com.anil.jarvis;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.location.Location;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 🪄 The pro camera's smart shooting (camera + studio build 3, 4 Dec 2026; ₹0, on the phone): our pose library as a
 * ghost figure with Telugu tips and a match %, the feet / joints cut tip, 🧑‍🎤 director mode (phone on a stand,
 * Jarvis directs by voice, shoots when ready), 🗣️ friend mode (big arrows + voice for whoever holds the phone),
 * 🖼️ "ఈ ఫోటో లాగా తీయి" (a reference's settings set, tips, match %, shoots itself at ≥ 90 % + smile, then 🎨 the
 * reference's colour on a copy), 📁 saved references + 🗂️ "which suits the light now", ✨ after-shot fix (🤖 / 🙋 / ✋)
 * with blur / closed-eyes warnings, 🏍️ bike shoot mode, 🌇 golden / blue hour + weather + reminder, 🎬 video ideas,
 * ✅ event shot lists, 🏆 the shoot's best photos, 🧠 his editing habit. Copies only; originals stay as they are.
 */
final class ProSmart {
    interface Host {
        Activity act();
        ProCam cam();
        ProShot.Settings set();
        Prefs prefs();
        void shoot();
        void countdown(int secs);
        void say(String text);
        void toast(String text);
        void zoom(float z);
        void applySet();
        void ext(int e);
        void video(boolean on);
        float roll();
        float shake();
        float still();
        void redraw();
        /** (build 5) What the screen shows now, about w wide (null when not ready). */
        Bitmap frame(int w);
        /** (build 8) The 🌌 ⏱️ 🎬 special shots' menu. */
        void special();
    }

    static final int REQ_REF = 71;
    static final String K_AFTER = "procam_after", K_FEET = "procam_feet", K_GHOST = "procam_ghost", K_AUTO_REF = "procam_refauto",
            K_SHOTS = "procam_shots", K_TASTE = "studio_taste", K_EVENT = "procam_event_";

    private final Host h;
    private final Activity a;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();

    // what is on
    private ShotSense.Pose pose;
    private ShotSense.Ref ref, liveRef;
    private Bitmap refPic;
    private Uri refUri;
    private boolean director, helper, bike;
    private String videoIdea;
    private ShotSense.Advice advice;
    private String cutTip;
    private volatile List<ShotSense.Body> bodies = new ArrayList<>();
    private PoseSee poses;
    private boolean poseFailed;
    private int poseTick;
    private long lastSpoke, lastShot, readySince;
    private String lastSaid = "";
    private Uri lastShotUri;

    // the bar under the camera's line
    private LinearLayout bar, fixRow;
    private TextView line, fixText;
    private ImageView thumb;
    private SeekBar ghost;
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG), dash = new Paint(Paint.ANTI_ALIAS_FLAG), big = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;

    ProSmart(Host h) {
        this.h = h;
        a = h.act();
        dp = a.getResources().getDisplayMetrics().density;
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeWidth(4 * dp);
        dash.setStyle(Paint.Style.STROKE);
        dash.setStrokeWidth(2 * dp);
        dash.setPathEffect(new DashPathEffect(new float[]{10 * dp, 8 * dp}, 0));
        big.setTextAlign(Paint.Align.CENTER);
        big.setColor(Color.WHITE);
        big.setTextSize(44 * dp);
        big.setShadowLayer(8 * dp, 0, 2 * dp, 0xCC000000);
    }

    private int dpi(float v) { return Math.round(v * dp); }

    // ================================================================ the views

    /** The bar under the camera's line (hidden until something is on). */
    View bar() {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        bar = new LinearLayout(a);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(Ui.round(a, 0xCC0C1D29, 0xAA74E4FF, 12));
        bar.setPadding(dpi(6), dpi(4), dpi(6), dpi(4));
        thumb = new ImageView(a);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setVisibility(View.GONE);
        thumb.setOnClickListener(v -> showRef());
        bar.addView(thumb, new LinearLayout.LayoutParams(dpi(44), dpi(56)));
        LinearLayout mid = new LinearLayout(a);
        mid.setOrientation(LinearLayout.VERTICAL);
        line = Ui.text(a, "", 13, Color.WHITE);
        line.setPadding(dpi(6), 0, dpi(6), 0);
        line.setMaxLines(3);
        mid.addView(line);
        ghost = new SeekBar(a);
        ghost.setMax(100);
        ghost.setProgress(Math.round(h.prefs().sp.getFloat(K_GHOST, 0.4f) * 100));
        ghost.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean user) { if (user) { h.prefs().sp.edit().putFloat(K_GHOST, v / 100f).apply(); h.redraw(); } }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        mid.addView(ghost);
        bar.addView(mid, new LinearLayout.LayoutParams(0, -2, 1));
        TextView x = Ui.text(a, "✕", 16, Color.WHITE);
        x.setPadding(dpi(8), dpi(4), dpi(6), dpi(4));
        x.setOnClickListener(v -> stopAll(true));
        bar.addView(x);
        bar.setVisibility(View.GONE);
        col.addView(bar);
        fixRow = new LinearLayout(a);
        fixRow.setGravity(Gravity.CENTER_VERTICAL);
        fixRow.setBackground(Ui.round(a, 0xDD221502, 0xCCF2B24C, 12));
        fixRow.setPadding(dpi(10), dpi(4), dpi(6), dpi(4));
        fixText = Ui.text(a, "", 13, Color.WHITE);
        fixRow.addView(fixText, new LinearLayout.LayoutParams(0, -2, 1));
        fixRow.setVisibility(View.GONE);
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, -2);
        fl.topMargin = dpi(6);
        col.addView(fixRow, fl);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
        bl.topMargin = dpi(6);
        col.setLayoutParams(bl);
        return col;
    }

    boolean refOn() { return ref != null; }

    private boolean on() { return pose != null || ref != null || director || helper || videoIdea != null; }

    private void showBar() {
        if (bar == null) return;
        bar.setVisibility(on() ? View.VISIBLE : View.GONE);
        thumb.setVisibility(refPic != null ? View.VISIBLE : View.GONE);
        if (refPic != null) thumb.setImageBitmap(refPic);
        ghost.setVisibility(pose != null || ref != null ? View.VISIBLE : View.GONE);
        line();
    }

    private void line() {
        if (line == null) return;
        StringBuilder b = new StringBuilder();
        if (director) b.append("🧑‍🎤 డైరెక్టర్ · ");
        if (helper) b.append("🗣️ ఫ్రెండ్ మోడ్ · ");
        if (bike) b.append("🏍️ బైక్ · ");
        if (pose != null) b.append("🧍 ").append(pose.name);
        if (ref != null) b.append("🖼️ ఈ ఫోటో లాగా");
        if (advice != null && (pose != null || ref != null)) b.append(" · ").append(advice.match).append("%");
        String tip = advice == null ? null : helper ? advice.camera : advice.subject;
        if (tip != null && !tip.isEmpty()) b.append("\n").append(tip);
        if (cutTip != null) b.append("\n🦶 ").append(cutTip);
        if (videoIdea != null) b.append(b.length() > 0 ? "\n" : "").append("🎬 ").append(videoIdea);
        line.setText(b.toString().replaceFirst("^ · ", "").replaceAll(" · $", ""));
    }

    // ================================================================ the 🪄 menu

    void menu() {
        List<String> items = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        items.add("📷 ప్రత్యేక షాట్లు: 🌌 లాంగ్ ఎక్స్‌పోజర్ · ⏱️ టైమ్-లాప్స్ · 🎬 ఈ వీడియో లాగా · 🏃 హైపర్‌లాప్స్"); acts.add(h::special);
        items.add("🧍 పోజులు (గీత + సలహాలు)"); acts.add(this::pickPose);
        items.add("🖼️ ఈ ఫోటో లాగా తీయి (గ్యాలరీ నుంచి)"); acts.add(this::pickRef);
        items.add("📁 నా రెఫరెన్స్‌లు"); acts.add(this::myRefs);
        items.add("🗂️ ఇప్పటి వెలుగుకి ఏ రెఫరెన్స్?"); acts.add(this::chooseRef);
        items.add("🤖 AI: ఈ చోట ఎలా తీయాలి? (మెదడు, ఖర్చుతో)"); acts.add(() -> aiLook("coach", h.frame(1280)));
        if (ref != null && refPic != null) { items.add("🤖 AI: ఈ రెఫరెన్స్ ఎలా తీయాలి? (రెసిపీ)"); acts.add(() -> aiLook("recipe", refPic)); }
        items.add((director ? "✓ " : "") + "🧑‍🎤 డైరెక్టర్ మోడ్ (స్టాండ్ మీద ఫోన్)"); acts.add(this::toggleDirector);
        items.add((helper ? "✓ " : "") + "🗣️ ఫ్రెండ్ మోడ్ (వేరేవాళ్ళు తీస్తుంటే)"); acts.add(this::toggleHelper);
        items.add((bike ? "✓ " : "") + "🏍️ బైక్ షూట్ మోడ్"); acts.add(this::bikeMode);
        items.add("🌇 బంగారు వెలుగు సమయం"); acts.add(this::golden);
        items.add("🎬 వీడియో ఐడియాలు"); acts.add(this::ideas);
        items.add("✅ షూట్ లిస్ట్ (ఫంక్షన్ / ప్రయాణం…)"); acts.add(this::events);
        items.add("🏆 ఈ షూట్‌లో బెస్ట్ ఫోటోలు"); acts.add(() -> a.startActivity(new Intent(a, BestShotsActivity.class)));
        items.add("✨ తీశాక సరిచేయడం: " + afterName()); acts.add(this::afterMode);
        items.add("🦶 కాళ్ళు / కీళ్ళు కట్ సలహా: " + (h.prefs().sp.getBoolean(K_FEET, true) ? "ఆన్" : "ఆఫ్")); acts.add(() -> { boolean v = !h.prefs().sp.getBoolean(K_FEET, true); h.prefs().sp.edit().putBoolean(K_FEET, v).apply(); h.toast("🦶 " + (v ? "ఆన్" : "ఆఫ్")); });
        items.add("🧠 నా ఎడిటింగ్ అలవాటు"); acts.add(this::taste);
        if (on()) { items.add("✕ స్మార్ట్ అన్నీ ఆపు"); acts.add(() -> stopAll(true)); }
        new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("🪄 స్మార్ట్ షూటింగ్")
                .setItems(items.toArray(new String[0]), (d, i) -> acts.get(i).run()).show();
    }

    void stopAll(boolean resetSettings) {
        boolean hadRef = ref != null;
        pose = null; ref = null; refPic = null; refUri = null; director = false; helper = false; bike = false; videoIdea = null; advice = null; cutTip = null;
        if (hadRef && resetSettings) { ProShot.Settings s = h.set(); s.ev = 0; s.kelvin = 0; s.shutterNs = 0; h.applySet(); }
        showBar();
        h.redraw();
    }

    // ================================================================ 🤖 (build 5) his brain looks: this place / a reference / which reference

    /** Cost first, his tap; one picture to his own brain model; the answer in Telugu (nobody is named). */
    private void aiLook(String what, Bitmap pic) {
        if (pic == null) { h.toast("బొమ్మ ఇంకా రాలేదు, ఒక క్షణం ఆగి మళ్ళీ"); return; }
        Prefs p = h.prefs();
        String over = Workshop.overLimit(a, p);
        if (over != null) { new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setMessage(over).setPositiveButton("సరే", null).show(); return; }
        double est = PhotoAi.estimate(a, p, "", PhotoAiJobs.job("score"), 0, 0, 1);
        String title = what.equals("coach") ? "🤖 ఈ చోట ఎలా తీయాలి?" : what.equals("recipe") ? "🤖 ఈ ఫోటో ఎలా తీయాలి?" : "🤖 ఏ రెఫరెన్స్ సరిపోతుంది?";
        new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle(title)
                .setMessage("మీ Jarvis మెదడు (" + p.model() + ") ఈ బొమ్మ చూసి తెలుగులో చెబుతుంది.\nఖర్చు: సుమారు " + PhotoAiJobs.rupees(est)
                        + " (వర్క్‌షాప్ నెల హద్దులో 📸)\nఈ ఒక్క బొమ్మ మీ మెదడు AI కి మాత్రమే వెళ్తుంది; ఎవరి పేరూ చెప్పదు.")
                .setPositiveButton("▶️ అడుగు", (d, w) -> {
                    h.toast("🤖 చూస్తోంది…");
                    work.execute(() -> {
                        try {
                            String said = PhotoAi.see(p, what, pic);
                            Workshop.spendStudio(a, Math.max(0, est), true);
                            ui.post(() -> { if (!a.isFinishing()) new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle(title).setMessage(said).setPositiveButton("సరే", null).show(); });
                        } catch (Exception e) {
                            ui.post(() -> { if (!a.isFinishing()) new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("🤖 జవాబు రాలేదు").setMessage(PhotoAi.why(e)).setPositiveButton("సరే", null).show(); });
                        }
                    });
                }).setNegativeButton("వద్దు", null).show();
    }

    /** 🗂️ → 🤖: the screen now (0) beside the top references (1–3) in one picture, numbered. */
    private void aiChoose(List<File> refs) {
        Bitmap now = h.frame(640);
        if (now == null) { h.toast("బొమ్మ ఇంకా రాలేదు"); return; }
        int cell = 512;
        Bitmap all = Bitmap.createBitmap(cell * 2, cell * 2, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(all);
        c.drawColor(Color.BLACK);
        Paint num = new Paint(Paint.ANTI_ALIAS_FLAG);
        num.setColor(Color.YELLOW);
        num.setTextSize(64);
        num.setFakeBoldText(true);
        num.setShadowLayer(6, 0, 0, Color.BLACK);
        for (int i = 0; i < 4; i++) {
            Bitmap b = i == 0 ? now : (i - 1 < refs.size() ? BitmapFactory.decodeFile(refs.get(i - 1).getAbsolutePath()) : null);
            RectF box = new RectF((i % 2) * cell, (i / 2) * cell, (i % 2) * cell + cell, (i / 2) * cell + cell);
            if (b != null) {
                float k = Math.min(cell / (float) b.getWidth(), cell / (float) b.getHeight());
                float w = b.getWidth() * k, hh = b.getHeight() * k;
                c.drawBitmap(b, null, new RectF(box.centerX() - w / 2, box.centerY() - hh / 2, box.centerX() + w / 2, box.centerY() + hh / 2), new Paint(Paint.FILTER_BITMAP_FLAG));
                if (b != now) b.recycle();
            }
            c.drawText(String.valueOf(i), box.left + 18, box.top + 70, num);
        }
        now.recycle();
        aiLook("choose", all);
    }

    // ================================================================ 🧍 poses

    private void pickPose() {
        new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("🧍 ఏ రకం?")
                .setItems(ShotSense.GROUPS, (d, g) -> {
                    List<ShotSense.Pose> ps = new ArrayList<>();
                    for (ShotSense.Pose p : ShotSense.POSES) if (p.group.equals(ShotSense.GROUPS[g])) ps.add(p);
                    String[] names = new String[ps.size()];
                    for (int i = 0; i < names.length; i++) names[i] = ps.get(i).name + "\n   " + ps.get(i).how;
                    new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("🧍 " + ShotSense.GROUPS[g])
                            .setItems(names, (d2, i) -> setPose(ps.get(i))).setNegativeButton("వెనక్కి", null).show();
                }).setNegativeButton("వద్దు", null).show();
    }

    void setPose(ShotSense.Pose p) {
        pose = p;
        advice = null;
        if (!PoseSee.available(a)) h.toast("🧍 పోజు మోడల్ ఈ బిల్డ్‌లో రాలేదు: గీత మాత్రమే, సలహాలు రావు");
        else h.toast("🧍 " + p.name + ": " + p.how);
        showBar();
        h.redraw();
    }

    // ================================================================ the eye thread: bodies, live look

    /** Run the pose model on this frame? (only when something needs it; about 2 a second) */
    boolean wantsPose(boolean facesNow) {
        if (poseFailed || !PoseSee.available(a)) return false;
        boolean need = pose != null || director || helper || ref != null && ref.body != null || h.prefs().sp.getBoolean(K_FEET, true) && facesNow;
        return need && (++poseTick % 2 == 0);
    }

    /** (eye thread) The bodies in this frame. */
    void see(Bitmap small) {
        synchronized (poseLock) {
            if (closed) return;
            seeLocked(small);
        }
    }

    private final Object poseLock = new Object();
    private boolean closed;

    private void seeLocked(Bitmap small) {
        try {
            if (poses == null) poses = new PoseSee(a);
            bodies = poses.bodies(small);
        } catch (Throwable t) {
            poseFailed = true;
        }
    }

    /** (eye thread) The frame's look for comparing with a reference. */
    void live(int[] px, int w, int hgt, ProShot.Look k) {
        if (ref == null) return;
        float[] face = null;
        ProShot.Face f = ProShot.biggest(k);
        if (f != null) face = new float[]{f.l, f.t, f.r, f.b};
        List<ShotSense.Body> bs = bodies;
        liveRef = ShotSense.ref(px, w, hgt, face, k.faces.size(), bs.isEmpty() ? null : bs.get(0));
    }

    // ================================================================ the UI thread: tips, director, auto shot

    void seen(ProShot.Look k, long now) {
        if (h.cam() == null) return;
        boolean front = h.cam().isFront();
        List<ShotSense.Body> bs = bodies;
        ShotSense.Body body = bs.isEmpty() ? null : bs.get(0);
        cutTip = h.prefs().sp.getBoolean(K_FEET, true) && body != null ? ShotSense.cutTip(body) : null;
        if (ref != null && liveRef != null) advice = ShotSense.compare(ref, liveRef, front, h.roll());
        else if (pose != null && body != null) advice = ShotSense.compare(pose, body, front);
        else if ((director || helper) && !k.faces.isEmpty()) advice = framing(k, front);
        else if (pose != null) { advice = new ShotSense.Advice(); advice.subject = "మనిషి పూర్తిగా కనపడాలి"; advice.camera = advice.subject; }
        else advice = null;
        if (bar != null) line();
        boolean smile = k.faces.isEmpty() || ProShot.biggest(k) != null && ProShot.biggest(k).smile >= 0.5f;
        boolean eyes = true;
        for (ProShot.Face f : k.faces) if (f.eyes >= 0 && f.eyes < 0.4f) eyes = false;
        boolean ready = advice != null && advice.ready && smile && eyes && cutTip == null;
        if (ready) { if (readySince == 0) readySince = now; } else readySince = 0;
        // speaking: director to the person, friend mode to the phone holder (one line every 4 s, not while recording)
        if ((director || helper || ref != null) && advice != null && !h.cam().recording && now - lastSpoke > (director || helper ? 4000 : 6000)) {
            String say = cutTip != null && !director ? cutTip : helper || !director && ref != null ? advice.camera : advice.subject;
            if (director && h.shake() > 0.6f) say = "ఫోన్ కదులుతోంది: స్టాండ్ మీద స్థిరంగా పెట్టండి";
            if (say != null && !say.isEmpty() && (!say.equals(lastSaid) || now - lastSpoke > 9000)) { h.say(say); lastSaid = say; lastSpoke = now; }
        }
        // shooting by itself: director (pose / framing ready + smile) or reference ≥ 90 % (when he allowed it)
        boolean auto = director || ref != null && h.prefs().sp.getBoolean(K_AUTO_REF, true);
        if (auto && ready && now - readySince > 700 && now - lastShot > 8000 && !h.cam().busy() && h.cam().mode() == ProCam.PHOTO) {
            lastShot = now;
            h.say(director ? "రెడీ! 3, 2, 1" : "అచ్చం అలాగే ఉంది: క్లిక్!");
            if (director) h.countdown(3); else h.shoot();
        }
    }

    /** No pose / reference: rule-of-thirds framing for the biggest face (director / friend mode). */
    private ShotSense.Advice framing(ProShot.Look k, boolean front) {
        ShotSense.Advice ad = new ShotSense.Advice();
        ProShot.Face f = ProShot.biggest(k);
        if (f == null) return ad;
        float cx = (f.l + f.r) / 2, top = f.t, fh = f.b - f.t;
        int score = 100;
        if (top < 0.06f) { ad.camera = "తల పైన కొంచెం ఖాళీ ఉంచండి: ఫోన్ కొంచెం పైకి"; ad.subject = "కొంచెం కిందికి కూర్చోండి / వంగండి"; ad.arrow = 3; score -= 30; }
        else if (top > 0.45f) { ad.camera = "ఫోన్ కొంచెం కిందికి వంచండి"; ad.subject = ad.camera; ad.arrow = 4; score -= 25; }
        else if (Math.abs(cx - 0.5f) > 0.2f) { boolean right = cx > 0.5f; ad.camera = right ? "ఫోన్‌ను కొంచెం కుడికి తిప్పండి" : "ఫోన్‌ను కొంచెం ఎడమకి తిప్పండి"; ad.subject = (right ^ front ? "మీ కుడివైపుకి" : "మీ ఎడమవైపుకి") + " కొంచెం జరగండి"; ad.arrow = right ? 2 : 1; score -= 25; }
        else if (fh < 0.05f) { ad.camera = "దగ్గరగా వెళ్ళండి"; ad.subject = "దగ్గరగా రండి"; ad.arrow = 5; score -= 20; }
        if (f.smile >= 0 && f.smile < 0.4f && ad.subject.isEmpty()) ad.subject = "చిరునవ్వు!";
        ad.match = Math.max(0, score);
        ad.ready = score >= 90;
        if (ad.ready && ad.camera.isEmpty()) ad.camera = "బాగుంది, తీయండి";
        return ad;
    }

    // ================================================================ drawing on the picture

    void draw(Canvas c, int W, int H) {
        float alpha = h.prefs().sp.getFloat(K_GHOST, 0.4f);
        if (ref != null && refPic != null && alpha > 0.02f) {
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
            p.setAlpha(Math.round(alpha * 255));
            float k = Math.min(W / (float) refPic.getWidth(), H / (float) refPic.getHeight());
            float w = refPic.getWidth() * k, hh = refPic.getHeight() * k;
            c.drawBitmap(refPic, null, new RectF((W - w) / 2, (H - hh) / 2, (W + w) / 2, (H + hh) / 2), p);
        }
        if (pose != null && alpha > 0.02f) {
            int col = advice != null && advice.ready ? 0xFF6BE3A4 : 0xFF74E4FF;
            pen.setColor(col);
            pen.setAlpha(Math.round(Math.min(1f, alpha + 0.25f) * 255));
            for (ShotSense.Body b : pose.people) stick(c, b, W, H, pen, h.cam() != null && h.cam().isFront());
            if (pose.bike) bikeShape(c, W, H, pen);
            if (pose.product) { dash.setColor(col); c.drawRect(W * 0.38f, H * 0.36f, W * 0.62f, H * 0.52f, dash); }
        }
        // the live body (thin), so he sees what the phone sees
        List<ShotSense.Body> bs = bodies;
        if ((pose != null || director || helper) && !bs.isEmpty()) {
            Paint thin = new Paint(pen);
            thin.setStrokeWidth(2 * dp);
            thin.setColor(0xCCF2B24C);
            stick(c, bs.get(0), W, H, thin, false);
        }
        if (helper && advice != null && advice.arrow > 0) {
            big.setTextSize(advice.arrow >= 5 ? 30 * dp : 64 * dp);
            c.drawText(ShotSense.ARROWS[advice.arrow], W / 2f, H * 0.62f, big);
        }
        if ((pose != null || ref != null) && advice != null) {
            Paint t = new Paint(big);
            t.setTextSize(22 * dp);
            t.setColor(advice.ready ? 0xFF6BE3A4 : Color.WHITE);
            c.drawText(advice.match + "%", W - 44 * dp, H * 0.42f, t);
        }
    }

    private void stick(Canvas c, ShotSense.Body b, int W, int H, Paint p, boolean mirror) {
        int[][] bones = {{ShotSense.LS, ShotSense.RS}, {ShotSense.LS, ShotSense.LE}, {ShotSense.LE, ShotSense.LW}, {ShotSense.RS, ShotSense.RE}, {ShotSense.RE, ShotSense.RW},
                {ShotSense.LS, ShotSense.LH}, {ShotSense.RS, ShotSense.RH}, {ShotSense.LH, ShotSense.RH}, {ShotSense.LH, ShotSense.LK}, {ShotSense.LK, ShotSense.LA}, {ShotSense.RH, ShotSense.RK}, {ShotSense.RK, ShotSense.RA}};
        for (int[] bn : bones) {
            if (b.v[bn[0]] < 0.4f || b.v[bn[1]] < 0.4f) continue;
            c.drawLine(X(b.x[bn[0]], W, mirror), b.y[bn[0]] * H, X(b.x[bn[1]], W, mirror), b.y[bn[1]] * H, p);
        }
        if (b.v[ShotSense.NOSE] >= 0.4f) {
            float r = Math.abs(b.x[ShotSense.LS] - b.x[ShotSense.RS]) * W * 0.38f;
            c.drawCircle(X(b.x[ShotSense.NOSE], W, mirror), b.y[ShotSense.NOSE] * H - r * 0.25f, Math.max(8 * dp, r), p);
        }
    }

    private static float X(float x, int W, boolean mirror) { return (mirror ? 1 - x : x) * W; }

    /** A plain motorbike side outline (our own drawing, no badge): wheels, frame, seat, handle. */
    private void bikeShape(Canvas c, int W, int H, Paint p) {
        float r = W * 0.1f, y = H * 0.84f, x1 = W * 0.52f, x2 = W * 0.86f;
        c.drawCircle(x1, y, r, p);
        c.drawCircle(x2, y, r, p);
        c.drawLine(x1, y, W * 0.64f, H * 0.74f, p);
        c.drawLine(W * 0.64f, H * 0.74f, W * 0.78f, H * 0.74f, p);
        c.drawLine(W * 0.78f, H * 0.74f, x2, y, p);
        c.drawLine(W * 0.6f, H * 0.72f, W * 0.72f, H * 0.71f, p);
        c.drawLine(W * 0.8f, H * 0.74f, W * 0.82f, H * 0.66f, p);
        c.drawLine(W * 0.79f, H * 0.66f, W * 0.86f, H * 0.65f, p);
    }

    // ================================================================ 🖼️ "ఈ ఫోటో లాగా తీయి"

    private void pickRef() {
        Intent i = Build.VERSION.SDK_INT >= 33 ? new Intent(MediaStore.ACTION_PICK_IMAGES)
                : new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        try { a.startActivityForResult(i, REQ_REF); } catch (Exception e) { h.toast("ఫోటోలు ఎంచుకునే యాప్ తెరవలేకపోయాను"); }
    }

    /** The activity hands its results here; true = it was ours. */
    boolean result(int req, int res, Intent data) {
        if (req != REQ_REF) return false;
        if (res == Activity.RESULT_OK && data != null && data.getData() != null) useRef(data.getData(), true);
        return true;
    }

    /** A reference photo: read its EXIF and look, set the camera, show the ghost. */
    void useRef(Uri u, boolean offerSave) {
        h.toast("🖼️ ఆ ఫోటోను చదువుతున్నాను…");
        work.execute(() -> {
            try {
                Bitmap b = StudioRender.decode(a, u, 1_400_000L);
                ShotSense.Ref r = analyse(b);
                exif(u, r);
                ui.post(() -> {
                    refUri = u;
                    refPic = b;
                    ref = r;
                    pose = null;
                    applySetup(r);
                    showBar();
                    h.redraw();
                    if (offerSave) offerSaveRef(b, r);
                });
            } catch (Throwable t) { ui.post(() -> h.toast("ఆ ఫోటో చదవలేకపోయాను")); }
        });
    }

    /** (worker) A picture's look: faces (boxes only), body, light, colour. */
    private ShotSense.Ref analyse(Bitmap b) {
        Bitmap s = scaled(b, 320);
        int w = s.getWidth(), hh = s.getHeight();
        int[] px = new int[w * hh];
        s.getPixels(px, 0, w, 0, 0, w, hh);
        List<float[]> fs = StudioSee.faces(s);
        float[] face = null;
        for (float[] f : fs) if (face == null || (f[2] - f[0]) > (face[2] - face[0])) face = f;
        ShotSense.Body body = null;
        if (PoseSee.available(a)) {
            try (PoseSee ps = new PoseSee(a)) { List<ShotSense.Body> bs = ps.bodies(s); if (!bs.isEmpty()) body = bs.get(0); } catch (Throwable ignored) {}
        }
        ShotSense.Ref r = ShotSense.ref(px, w, hh, face, fs.size(), body);
        if (s != b) s.recycle();
        return r;
    }

    private void exif(Uri u, ShotSense.Ref r) {
        try (InputStream in = a.getContentResolver().openInputStream(u)) {
            if (in == null) return;
            ExifInterface e = new ExifInterface(in);
            r.focal35 = e.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0);
            r.iso = e.getAttributeInt(ExifInterface.TAG_ISO_SPEED_RATINGS, 0);
            r.expS = (float) e.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0);
            r.flash = (e.getAttributeInt(ExifInterface.TAG_FLASH, 0) & 1) == 1;
            r.ev = (float) e.getAttributeDouble(ExifInterface.TAG_EXPOSURE_BIAS_VALUE, 0);
        } catch (Exception ignored) {}
    }

    private void applySetup(ShotSense.Ref r) {
        ProCam cam = h.cam();
        List<float[]> ls = cam.power.caps.lenses;
        float[] lenses = new float[ls.size()];
        for (int i = 0; i < lenses.length; i++) lenses[i] = ls.get(i)[0];
        ShotSense.Setup s = ShotSense.setup(r, lenses, cam.isFront() ? new boolean[5] : cam.power.caps.ext, liveRef);
        ProShot.Settings set = h.set();
        set.ev = Math.round(s.ev * 3) / 3f;
        set.kelvin = s.kelvin;
        set.shutterNs = 0;
        if (r.expS > 0 && cam.power.caps.manualSensor && (r.expS <= 1 / 800f || r.expS >= 1 / 20f)) { // (frozen action / soft motion on purpose)
            long ns = Math.max(cam.power.caps.shutterMin, Math.min(cam.power.caps.shutterMax, (long) (r.expS * 1e9)));
            set.shutterNs = ns;
            s.lines.add("⏱️ షట్టర్ " + ProShot.shutterText(ns) + (r.expS <= 1 / 800f ? " (కదలిక ఆపేలా)" : " (కదలిక మెత్తగా; స్టాండ్ మీద)"));
        }
        if (!s.aspect.equals(set.aspect)) { set.aspect = s.aspect; h.cam().reshape(); }
        h.applySet();
        if (s.zoom > 0 && !cam.isFront()) h.zoom(s.zoom);
        if (s.ext != ProShot.EXT_NONE) h.ext(s.ext);
        StringBuilder b = new StringBuilder("🖼️ ఆ ఫోటోలాగే సెట్ చేశాను:\n");
        for (String l : s.lines) b.append("• ").append(l).append('\n');
        b.append("స్క్రీన్‌పై ఆ ఫోటో మసకగా కనిపిస్తుంది (స్లైడర్‌తో తక్కువ / ఎక్కువ). ").append(h.prefs().sp.getBoolean(K_AUTO_REF, true) ? "90% దాటి నవ్వితే నేనే తీస్తాను." : "");
        new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setMessage(b.toString().trim())
                .setPositiveButton("సరే", null)
                .setNeutralButton(h.prefs().sp.getBoolean(K_AUTO_REF, true) ? "నేనే తీస్తాను (ఆటో ఆఫ్)" : "ఆటోగా తీయి", (d, w) -> h.prefs().sp.edit().putBoolean(K_AUTO_REF, !h.prefs().sp.getBoolean(K_AUTO_REF, true)).apply())
                .show();
    }

    private void showRef() {
        if (refPic == null) return;
        ImageView iv = new ImageView(a);
        iv.setImageBitmap(refPic);
        iv.setAdjustViewBounds(true);
        new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setView(iv).setPositiveButton("సరే", null)
                .setNegativeButton("✕ రెఫరెన్స్ తీసేయి", (d, w) -> stopAll(true)).show();
    }

    // ---- 📁 my references

    private File refDir() { File d = new File(a.getFilesDir(), "refs"); //noinspection ResultOfMethodCallIgnored
        d.mkdirs(); return d; }

    private static final String[] FOLDERS = {"బైక్", "ఫంక్షన్", "ప్రయాణం", "మనుషులు", "ఇతర"};

    private void offerSaveRef(Bitmap b, ShotSense.Ref r) {
        new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("📁 నా రెఫరెన్స్‌ల్లో దాచాలా? (ఫోన్‌లోనే)")
                .setItems(FOLDERS, (d, i) -> saveRef(b, r, FOLDERS[i])).setNegativeButton("వద్దు", null).show();
    }

    private void saveRef(Bitmap b, ShotSense.Ref r, String folder) {
        work.execute(() -> {
            try {
                String id = String.valueOf(System.currentTimeMillis());
                File f = new File(refDir(), id + ".jpg");
                Bitmap s = scaled(b, 1280);
                try (FileOutputStream o = new FileOutputStream(f)) { s.compress(Bitmap.CompressFormat.JPEG, 88, o); }
                JSONArray all = refList();
                all.put(new JSONObject().put("id", id).put("folder", folder).put("focal35", r.focal35).put("flash", r.flash));
                h.prefs().sp.edit().putString("procam_refs", all.toString()).apply();
                ui.post(() -> h.toast("📁 \"" + folder + "\" లో దాచాను"));
            } catch (Exception e) { ui.post(() -> h.toast("దాచలేకపోయాను")); }
        });
    }

    private JSONArray refList() { try { return new JSONArray(h.prefs().sp.getString("procam_refs", "[]")); } catch (Exception e) { return new JSONArray(); } }

    private void myRefs() {
        JSONArray all = refList();
        if (all.length() == 0) { h.toast("📁 ఇంకా ఏమీ దాచలేదు: 🖼️ తో ఫోటో ఎంచుకుని దాచండి"); return; }
        new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("📁 ఏ ఫోల్డర్?")
                .setItems(FOLDERS, (d, fi) -> {
                    List<JSONObject> in = new ArrayList<>();
                    for (int i = all.length() - 1; i >= 0; i--) { JSONObject o = all.optJSONObject(i); if (o != null && FOLDERS[fi].equals(o.optString("folder"))) in.add(o); }
                    if (in.isEmpty()) { h.toast("ఈ ఫోల్డర్ ఖాళీ"); return; }
                    String[] names = new String[in.size()];
                    for (int i = 0; i < names.length; i++) names[i] = "🖼️ " + new SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH).format(new Date(Long.parseLong(in.get(i).optString("id"))));
                    new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("📁 " + FOLDERS[fi])
                            .setItems(names, (d2, i) -> useRef(Uri.fromFile(new File(refDir(), in.get(i).optString("id") + ".jpg")), false))
                            .setNeutralButton("🗑️ ఖాళీ చేయి", (d2, w) -> confirmClear(FOLDERS[fi]))
                            .setNegativeButton("వెనక్కి", null).show();
                }).show();
    }

    private void confirmClear(String folder) {
        new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setMessage("\"" + folder + "\" లోని రెఫరెన్స్‌లు తీసేయాలా? (మీ గ్యాలరీ ఫోటోలు అలాగే ఉంటాయి)")
                .setPositiveButton("తీసేయి", (d, w) -> {
                    JSONArray all = refList(), keep = new JSONArray();
                    for (int i = 0; i < all.length(); i++) {
                        JSONObject o = all.optJSONObject(i);
                        if (o == null) continue;
                        if (folder.equals(o.optString("folder"))) { //noinspection ResultOfMethodCallIgnored
                            new File(refDir(), o.optString("id") + ".jpg").delete(); }
                        else keep.put(o);
                    }
                    h.prefs().sp.edit().putString("procam_refs", keep.toString()).apply();
                    h.toast("తీసేశాను");
                }).setNegativeButton("వద్దు", null).show();
    }

    /** 🗂️ Which saved reference suits the light, the warmth, the people and the sun now: top 3 with reasons. */
    private void chooseRef() {
        JSONArray all = refList();
        if (all.length() == 0) { h.toast("📁 ఇంకా రెఫరెన్స్‌లు దాచలేదు"); return; }
        final ShotSense.Ref live = liveRef != null ? liveRef : lastLook;
        h.toast("🗂️ " + all.length() + " రెఫరెన్స్‌లు ఇప్పటి వెలుగుతో పోలుస్తున్నాను…");
        work.execute(() -> {
            List<ShotSense.Ref> refs = new ArrayList<>();
            List<String> ids = new ArrayList<>();
            for (int i = 0; i < all.length() && refs.size() < 40; i++) {
                JSONObject o = all.optJSONObject(i);
                if (o == null) continue;
                Bitmap b = BitmapFactory.decodeFile(new File(refDir(), o.optString("id") + ".jpg").getAbsolutePath());
                if (b == null) continue;
                ShotSense.Ref r = analyse(b);
                b.recycle();
                refs.add(r);
                ids.add(o.optString("id") + "|" + o.optString("folder"));
            }
            double elev = 30;
            int mins = -1;
            Location l = Tools.lastLocation(a);
            if (l != null) {
                long now = System.currentTimeMillis();
                elev = ShotSense.sunElevation(l.getLatitude(), l.getLongitude(), now);
                mins = ShotSense.minutesToGolden(ShotSense.sunDay(l.getLatitude(), l.getLongitude(), now, TimeZone.getDefault()), now);
            }
            ShotSense.Ref liveNow = live == null ? new ShotSense.Ref() : live;
            if (live == null) liveNow.meanY = 0.45f;
            List<ShotSense.Pick> picks = ShotSense.choose(refs, liveNow, Math.max(liveNow.faces, liveNow.body != null ? 1 : 0), elev, mins);
            ui.post(() -> {
                int n = Math.min(3, picks.size());
                String[] items = new String[n];
                for (int i = 0; i < n; i++) {
                    ShotSense.Pick p = picks.get(i);
                    StringBuilder b = new StringBuilder((i + 1) + ". " + ids.get(p.index).split("\\|")[1] + " · " + p.score + "%");
                    for (String s : p.ok) b.append("\n   ✅ ").append(s);
                    for (String s : p.warn) b.append("\n   ⚠️ ").append(s);
                    items[i] = b.toString();
                }
                List<File> top = new ArrayList<>();
                for (int i = 0; i < n; i++) top.add(new File(refDir(), ids.get(picks.get(i).index).split("\\|")[0] + ".jpg"));
                new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("🗂️ ఇప్పటి వెలుగుకి బాగా సరిపోయేవి")
                        .setItems(items, (d, i) -> useRef(Uri.fromFile(new File(refDir(), ids.get(picks.get(i).index).split("\\|")[0] + ".jpg")), false))
                        .setNeutralButton("🤖 AI అభిప్రాయం", (d, w) -> aiChoose(top))
                        .setNegativeButton("మూసేయి", null).show();
            });
        });
    }

    private ShotSense.Ref lastLook;

    /** (eye thread) The scene's look even without a reference (for 🗂️). */
    void scene(int[] px, int w, int hgt, ProShot.Look k) {
        if (ref != null) return;
        if (++sceneTick % 10 != 0) return;
        ProShot.Face f = ProShot.biggest(k);
        lastLook = ShotSense.ref(px, w, hgt, f == null ? null : new float[]{f.l, f.t, f.r, f.b}, k.faces.size(), null);
    }

    private int sceneTick;

    // ================================================================ after a photo: check, fix, side-by-side

    private String afterName() {
        String m = h.prefs().sp.getString(K_AFTER, "ask");
        return m.equals("auto") ? "🤖 ఆటో" : m.equals("off") ? "✋ ఆఫ్" : "🙋 అడిగి";
    }

    private void afterMode() {
        String[] items = {"🤖 ఆటో: సరిచేసిన కాపీ నేనే చేస్తాను", "🙋 అడిగి: సరిచేయనా అని అడుగుతాను", "✋ ఆఫ్: ఏమీ చేయను (బ్లర్ / కళ్ళు మూసినప్పుడు మాత్రం చెబుతాను)"};
        String[] ids = {"auto", "ask", "off"};
        new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("✨ తీశాక సరిచేయడం")
                .setItems(items, (d, i) -> { h.prefs().sp.edit().putString(K_AFTER, ids[i]).apply(); h.toast("✨ " + afterName()); }).show();
    }

    /** (main) A photo / video was saved. */
    void saved(Uri u, boolean video) {
        if (u == null || video) return;
        lastShotUri = u;
        remember(u);
        final float shakeNow = h.shake();
        final String mode = h.prefs().sp.getString(K_AFTER, "ask");
        final boolean withRef = ref != null && refPic != null;
        work.execute(() -> {
            try {
                Bitmap b = StudioRender.decode(a, u, 1_000_000L);
                int w = b.getWidth(), hh = b.getHeight();
                int[] px = new int[w * hh];
                b.getPixels(px, 0, w, 0, 0, w, hh);
                float sharp = StudioFx.sharpness(px, w, hh);
                float[] eyes = StudioSee.eyes(b);
                StudioFx.Fix fix = StudioFx.autoFix(px, w, hh);
                int[] g = new int[px.length];
                for (int i = 0; i < px.length; i++) g[i] = StudioFx.luma(px[i]);
                double tilt = StudioFx.autoLevel(g, w, hh);
                String warn = ShotSense.blurry(sharp, shakeNow) ? "బ్లర్ అయింది, మళ్ళీ తీయండి" : eyes[0] > 0 && eyes[1] >= 0 && eyes[1] < 0.25f ? "ఎవరో కళ్ళు మూశారు, మళ్ళీ తీయండి" : null;
                StudioFx.Adj adj = ShotSense.withTaste(fix.adj, ShotSense.unpack(h.prefs().sp.getString(K_TASTE, "")));
                List<String> what = new ArrayList<>();
                if (Math.abs(adj.light) >= 10 || adj.shadows != 0) what.add("వెలుగు");
                if (adj.contrast >= 15) what.add("కాంట్రాస్ట్");
                if (Math.abs(adj.warmth) >= 10) what.add("రంగు");
                if (adj.noise >= 20) what.add("గింజలు");
                if (Math.abs(tilt) >= 0.8) what.add(String.format(Locale.ROOT, "వంకర %.1f°", Math.abs(tilt)));
                if (adj.night) what.add("రాత్రి");
                b.recycle();
                ui.post(() -> {
                    if (warn != null) h.say(warn);
                    if (withRef) sideBySide(u);
                    if (warn != null || what.isEmpty() || mode.equals("off")) return;
                    String text = "✨ " + String.join(", ", what);
                    if (mode.equals("auto")) fixCopy(u, adj, tilt, text);
                    else askFix(u, adj, tilt, text);
                });
            } catch (Throwable ignored) {}
        });
    }

    private void askFix(Uri u, StudioFx.Adj adj, double tilt, String text) {
        fixText.setText(text + " సరిచేయనా? (కాపీగా)");
        fixRow.removeViews(1, Math.max(0, fixRow.getChildCount() - 1));
        TextView yes = Ui.text(a, "✅", 20, Color.WHITE), no = Ui.text(a, "✕", 18, Color.WHITE);
        yes.setPadding(dpi(10), 0, dpi(10), 0);
        no.setPadding(dpi(10), 0, dpi(6), 0);
        yes.setOnClickListener(v -> { fixRow.setVisibility(View.GONE); fixCopy(u, adj, tilt, text); });
        no.setOnClickListener(v -> fixRow.setVisibility(View.GONE));
        fixRow.addView(yes);
        fixRow.addView(no);
        fixRow.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideFix);
        ui.postDelayed(hideFix, 9000);
    }

    private final Runnable hideFix = () -> { if (fixRow != null) fixRow.setVisibility(View.GONE); };

    /** The fixed copy at full size in Pictures/Jarvis/studio (the camera's photo stays as it is). */
    private void fixCopy(Uri u, StudioFx.Adj adj, double tilt, String text) {
        h.toast(text + ": సరిచేసిన కాపీ చేస్తున్నాను…");
        work.execute(() -> {
            try {
                Bitmap full = StudioRender.decode(a, u, StudioRender.FULL_MAX);
                StudioDoc d = new StudioDoc();
                d.adj = adj;
                d.deg = tilt;
                Bitmap out = StudioRender.render(a, full, d, null, null, true, true);
                Uri saved = StudioRender.save(a, StudioRender.jpeg(out, 95), "auto_" + StudioRender.stamp() + ".jpg");
                out.recycle();
                remember(saved);
                ui.post(() -> h.toast(text + " ✓ కాపీ Pictures/Jarvis/studio లో (అసలు DCIM/Jarvis లో అలాగే)"));
            } catch (Throwable t) { ui.post(() -> h.toast("సరిచేసిన కాపీ చేయలేకపోయాను")); }
        });
    }

    /** After a reference shot: the two side by side, and 🎨 the reference's colour on a copy. */
    private void sideBySide(Uri shot) {
        if (refPic == null) return;
        final Bitmap rp = refPic;
        work.execute(() -> {
            try {
                Bitmap s = StudioRender.decode(a, shot, 900_000L);
                ui.post(() -> {
                    LinearLayout row = new LinearLayout(a);
                    row.setPadding(dpi(8), dpi(8), dpi(8), dpi(8));
                    for (Bitmap b : new Bitmap[]{rp, s}) {
                        ImageView iv = new ImageView(a);
                        iv.setImageBitmap(b);
                        iv.setAdjustViewBounds(true);
                        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dpi(260), 1);
                        lp.leftMargin = lp.rightMargin = dpi(3);
                        row.addView(iv, lp);
                    }
                    new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("ఎడమ: ఆ ఫోటో · కుడి: మీరు తీసింది" + (advice != null ? " (" + advice.match + "%)" : ""))
                            .setView(row)
                            .setPositiveButton("🎨 రంగు కూడా అలాగే", (d, w) -> colourLike(shot, rp))
                            .setNegativeButton("సరే", null).show();
                });
            } catch (Throwable ignored) {}
        });
    }

    private void colourLike(Uri shot, Bitmap refB) {
        h.toast("🎨 ఆ ఫోటో రంగులు వేస్తున్నాను (కాపీగా)…");
        work.execute(() -> {
            try {
                Bitmap r = scaled(refB, 400);
                int[] rp = new int[r.getWidth() * r.getHeight()];
                r.getPixels(rp, 0, r.getWidth(), 0, 0, r.getWidth(), r.getHeight());
                float[] to = ShotSense.colorStats(rp);
                Bitmap full = StudioRender.decode(a, shot, StudioRender.FULL_MAX);
                Bitmap sm = scaled(full, 400);
                int[] sp = new int[sm.getWidth() * sm.getHeight()];
                sm.getPixels(sp, 0, sm.getWidth(), 0, 0, sm.getWidth(), sm.getHeight());
                float[] from = ShotSense.colorStats(sp);
                if (sm != full) sm.recycle();
                Bitmap out = full.copy(Bitmap.Config.ARGB_8888, true);
                full.recycle();
                int w = out.getWidth(), hh = out.getHeight();
                int[] row = new int[w * 128];
                for (int y0 = 0; y0 < hh; y0 += 128) {
                    int rows = Math.min(128, hh - y0);
                    out.getPixels(row, 0, w, 0, y0, w, rows);
                    int[] band = rows == 128 ? row : java.util.Arrays.copyOf(row, w * rows);
                    ShotSense.transfer(band, from, to, 0.85f);
                    out.setPixels(band, 0, w, 0, y0, w, rows);
                }
                Uri saved = StudioRender.save(a, StudioRender.jpeg(out, 95), "like_" + StudioRender.stamp() + ".jpg");
                out.recycle();
                remember(saved);
                ui.post(() -> h.toast("🎨 రంగు కాపీ Pictures/Jarvis/studio లో"));
            } catch (Throwable t) { ui.post(() -> h.toast("రంగు వేయలేకపోయాను")); }
        });
    }

    /** This shoot's photos (for 🏆 best photos). */
    private void remember(Uri u) {
        try {
            JSONArray a0 = new JSONArray(h.prefs().sp.getString(K_SHOTS, "[]"));
            JSONArray out = new JSONArray();
            out.put(new JSONObject().put("u", u.toString()).put("t", System.currentTimeMillis()));
            for (int i = 0; i < a0.length() && out.length() < 300; i++) out.put(a0.get(i));
            h.prefs().sp.edit().putString(K_SHOTS, out.toString()).apply();
        } catch (Exception ignored) {}
    }

    // ================================================================ 🧑‍🎤 director, 🗣️ friend, 🏍️ bike

    private void toggleDirector() {
        director = !director;
        if (director) {
            helper = false;
            h.say("ఫోన్ స్టాండ్ మీద పెట్టి ఫ్రేమ్‌లోకి రండి. " + (pose == null && ref == null ? "నేను ఫ్రేమ్ చూసి చెబుతాను; పోజు కావాలంటే 🧍 ఎంచుకోండి." : "పోజు సరిగ్గా వచ్చి నవ్వగానే నేనే తీస్తాను."));
        } else h.toast("🧑‍🎤 డైరెక్టర్ ఆఫ్");
        lastSpoke = 0;
        showBar();
    }

    private void toggleHelper() {
        helper = !helper;
        if (helper) { director = false; h.say("ఫ్రెండ్ మోడ్: ఫోన్ పట్టుకున్నవారికి బాణాలు, మాటలతో చెబుతాను."); }
        else h.toast("🗣️ ఫ్రెండ్ మోడ్ ఆఫ్");
        lastSpoke = 0;
        showBar();
        h.redraw();
    }

    private void bikeMode() {
        bike = !bike;
        if (!bike) { showBar(); return; }
        ShotSense.Pose p = ShotSense.pose("bike_stand");
        if (p != null) setPose(p);
        ProCam cam = h.cam();
        if (!cam.isFront()) for (float[] l : cam.power.caps.lenses) if (Math.abs(l[0] - 2.7f) < 0.4f) h.zoom(l[0]);
        StringBuilder b = new StringBuilder();
        for (String t : ShotSense.BIKE_TIPS) b.append("• ").append(t).append("\n\n");
        new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("🏍️ బైక్ షూట్")
                .setMessage(b.toString().trim()).setPositiveButton("సరే", null)
                .setNeutralButton("🌇 వెలుగు సమయం", (d, w) -> golden()).show();
        showBar();
    }

    // ================================================================ 🌇 golden / blue hour

    private void golden() {
        Location l = Tools.lastLocation(a);
        if (l == null) { h.toast("📍 లొకేషన్ దొరకలేదు: లొకేషన్ ఆన్ చేసి మళ్ళీ"); return; }
        long now = System.currentTimeMillis();
        TimeZone tz = TimeZone.getDefault();
        ShotSense.SunDay s = ShotSense.sunDay(l.getLatitude(), l.getLongitude(), now, tz);
        SimpleDateFormat f = new SimpleDateFormat("h:mm a", Locale.ENGLISH);
        StringBuilder b = new StringBuilder();
        if (s.goldenAmStart > 0) b.append("🌅 ఉదయం బంగారు వెలుగు: ").append(f.format(new Date(s.goldenAmStart))).append(" – ").append(f.format(new Date(s.goldenAmEnd))).append('\n');
        if (s.goldenPmStart > 0) b.append("🌇 సాయంత్రం బంగారు వెలుగు: ").append(f.format(new Date(s.goldenPmStart))).append(" – ").append(f.format(new Date(s.goldenPmEnd))).append('\n');
        if (s.sunset > 0) b.append("☀️ సూర్యాస్తమయం: ").append(f.format(new Date(s.sunset))).append('\n');
        if (s.bluePmStart > 0) b.append("🔵 నీలి సమయం: ").append(f.format(new Date(s.bluePmStart))).append(" – ").append(f.format(new Date(s.bluePmEnd))).append('\n');
        int m = ShotSense.minutesToGolden(s, now);
        b.append(m == 0 ? "\n✨ ఇప్పుడే బంగారు వెలుగు ఉంది!" : m > 0 ? "\n⏳ ఇంకా " + (m >= 60 ? m / 60 + " గం " : "") + m % 60 + " నిమిషాల్లో" : "\nఈరోజు సాయంత్రం వెలుగు అయిపోయింది; రేపు ఉదయం చూడండి.");
        TextView tv = Ui.text(a, b.toString() + "\n☁️ వాతావరణం చూస్తున్నాను…", 14.5f, Color.WHITE);
        tv.setPadding(dpi(20), dpi(12), dpi(20), 0);
        AlertDialog.Builder db = new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("🌇 ఈరోజు వెలుగు").setView(tv).setPositiveButton("సరే", null);
        if (m > 25) db.setNeutralButton("⏰ 20 నిమిషాల ముందు గుర్తు చేయి", (d, w) -> {
            org.json.JSONObject r = Store.get(a).addReminder("🌇 బంగారు వెలుగు 20 నిమిషాల్లో: ఫోటోలకి రెడీ అవ్వండి", s.goldenPmStart - 20 * 60000L);
            if (r != null) { Reminders.schedule(a, r); h.toast("⏰ " + f.format(new Date(s.goldenPmStart - 20 * 60000L)) + " కి గుర్తు చేస్తాను"); }
        });
        db.show();
        final long at = m >= 0 ? s.goldenPmStart : s.goldenAmStart + 86400000L;
        final String base = b.toString();
        work.execute(() -> {
            String wline;
            try {
                JSONObject w = Http.get(String.format(Locale.ENGLISH, "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f&hourly=cloud_cover,precipitation_probability&forecast_hours=36&timezone=UTC",
                        l.getLatitude(), l.getLongitude()));
                JSONObject hr = w.getJSONObject("hourly");
                JSONArray times = hr.getJSONArray("time"), cc = hr.getJSONArray("cloud_cover"), pp = hr.getJSONArray("precipitation_probability");
                SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.ROOT);
                iso.setTimeZone(TimeZone.getTimeZone("UTC"));
                int best = 0;
                long bestD = Long.MAX_VALUE;
                for (int i = 0; i < times.length(); i++) { long t = iso.parse(times.getString(i)).getTime(); if (Math.abs(t - at) < bestD) { bestD = Math.abs(t - at); best = i; } }
                int cloud = cc.optInt(best), rain = pp.optInt(best);
                wline = "☁️ ఆ సమయానికి మబ్బులు " + cloud + "%, వాన అవకాశం " + rain + "%: " + (rain > 50 ? "వాన రావచ్చు" : cloud > 80 ? "మబ్బులు ఎక్కువ, బంగారు రంగు తక్కువ" : cloud > 30 ? "కొన్ని మబ్బులు: ఆకాశం రంగులు అందంగా ఉండొచ్చు" : "ఆకాశం తెరిచి ఉంది: మంచి బంగారు వెలుగు");
            } catch (Exception e) { wline = "☁️ వాతావరణం తెలుసుకోలేకపోయాను (నెట్?)"; }
            final String fw = wline;
            ui.post(() -> tv.setText(base + "\n" + fw));
        });
    }

    // ================================================================ 🎬 ideas, ✅ lists

    private void ideas() {
        String[] names = new String[ShotSense.VIDEO_IDEAS.length];
        for (int i = 0; i < names.length; i++) names[i] = ShotSense.VIDEO_IDEAS[i][0];
        new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("🎬 వీడియో ఐడియాలు")
                .setItems(names, (d, i) -> {
                    String[] v = ShotSense.VIDEO_IDEAS[i];
                    new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle(v[0]).setMessage(v[1] + "\n\n🎥 " + v[2])
                            .setPositiveButton("🎥 వీడియోకి మార్చు", (d2, w) -> { videoIdea = v[0] + ": " + v[1]; h.video(true); showBar(); })
                            .setNegativeButton("వెనక్కి", null).show();
                }).show();
    }

    private void events() {
        String[] names = new String[ShotSense.EVENTS.length];
        for (int i = 0; i < names.length; i++) names[i] = ShotSense.EVENTS[i][0];
        new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("✅ ఏ షూట్?")
                .setItems(names, (d, e) -> eventList(e)).show();
    }

    private void eventList(int e) {
        String[] ev = ShotSense.EVENTS[e];
        String[] shots = java.util.Arrays.copyOfRange(ev, 1, ev.length);
        int mask = h.prefs().sp.getInt(K_EVENT + e, 0);
        boolean[] done = new boolean[shots.length];
        for (int i = 0; i < done.length; i++) done[i] = (mask & (1 << i)) != 0;
        new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle(ev[0] + ": తీయాల్సినవి")
                .setMultiChoiceItems(shots, done, (d, i, on) -> {
                    int m = h.prefs().sp.getInt(K_EVENT + e, 0);
                    m = on ? m | (1 << i) : m & ~(1 << i);
                    h.prefs().sp.edit().putInt(K_EVENT + e, m).apply();
                })
                .setPositiveButton("సరే", null)
                .setNeutralButton("🔄 కొత్త షూట్", (d, w) -> { h.prefs().sp.edit().putInt(K_EVENT + e, 0).apply(); h.toast("✅ లిస్ట్ మళ్ళీ మొదటి నుంచి"); })
                .show();
    }

    // ================================================================ 🧠 his habit

    private void taste() {
        float[] t = ShotSense.unpack(h.prefs().sp.getString(K_TASTE, ""));
        new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("🧠 నా ఎడిటింగ్ అలవాటు")
                .setMessage("స్టూడియోలో మీరు సేవ్ చేసిన ఫోటోల స్లైడర్ల నుంచి ఫోన్‌లోనే నేర్చుకుంటాను (3 సేవ్‌ల తర్వాత ✨ సరిచేయడంలో కలుపుతాను).\n\n" + ShotSense.tasteLine(t))
                .setPositiveButton("సరే", null)
                .setNeutralButton("↺ రీసెట్", (d, w) -> { h.prefs().sp.edit().remove(K_TASTE).apply(); h.toast("🧠 మర్చిపోయాను, మళ్ళీ మొదటి నుంచి నేర్చుకుంటాను"); })
                .show();
    }

    // ================================================================ voice

    /** ₹0 camera words for smart shooting; true = taken. */
    boolean heard(String w) {
        if (has(w, "పోజు", "pose", "స్టిల్స్")) { pickPose(); return true; }
        if (has(w, "ఈ ఫోటో లాగా", "ఆ ఫోటో లాగా", "ఫోటో లాగే", "like this photo")) { pickRef(); return true; }
        if (has(w, "డైరెక్టర్", "director")) { if (!director) toggleDirector(); return true; }
        if (has(w, "ఫ్రెండ్ మోడ్", "friend mode")) { if (!helper) toggleHelper(); return true; }
        if (has(w, "బైక్ షూట్", "బైక్ మోడ్", "bike mode")) { if (!bike) bikeMode(); return true; }
        if (has(w, "బంగారు వెలుగు", "గోల్డెన్", "golden hour", "సూర్యాస్తమయం ఎప్పుడు")) { golden(); return true; }
        if (has(w, "బెస్ట్ ఫోటో", "best photo")) { a.startActivity(new Intent(a, BestShotsActivity.class)); return true; }
        if (has(w, "వీడియో ఐడియా", "video idea")) { ideas(); return true; }
        if (has(w, "షూట్ లిస్ట్", "shot list")) { events(); return true; }
        if (has(w, "స్మార్ట్ ఆపు", "పోజు వద్దు", "రెఫరెన్స్ వద్దు")) { stopAll(true); return true; }
        return false;
    }

    private static boolean has(String w, String... any) { for (String s : any) if (w.contains(s)) return true; return false; }

    private static Bitmap scaled(Bitmap b, int bigSide) {
        int m = Math.max(b.getWidth(), b.getHeight());
        if (m <= bigSide) return b;
        float k = bigSide / (float) m;
        return Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * k)), Math.max(1, Math.round(b.getHeight() * k)), true);
    }

    void close() {
        work.shutdownNow();
        synchronized (poseLock) { // (waits for a pose look that is running)
            closed = true;
            PoseSee p = poses;
            poses = null;
            if (p != null) p.close();
        }
    }

    /** (ProCam's worker) A burst: the frame where every face has its eyes open, then the sharpest; −1 = no opinion. */
    int pickBurst(List<byte[]> jpgs) {
        int best = -1;
        float bestScore = -1;
        for (int i = 0; i < jpgs.size(); i++) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 8;
            byte[] j = jpgs.get(i);
            Bitmap b = BitmapFactory.decodeByteArray(j, 0, j.length, o);
            if (b == null) continue;
            float[] e = StudioSee.eyes(b);
            int w = b.getWidth(), hh = b.getHeight();
            int[] px = new int[w * hh];
            b.getPixels(px, 0, w, 0, 0, w, hh);
            float sharp = StudioFx.sharpness(px, w, hh);
            b.recycle();
            float score = sharp + (e[0] > 0 ? (e[1] >= 0.5f ? 50 : 0) : 0);
            if (score > bestScore) { bestScore = score; best = i; }
        }
        return best;
    }
}
