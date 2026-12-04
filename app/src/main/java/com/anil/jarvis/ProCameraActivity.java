package com.anil.jarvis;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.StatFs;
import android.text.InputType;
import android.util.Base64;
import android.util.Size;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.face.FaceDetection;
import com.google.mlkit.vision.face.FaceDetector;
import com.google.mlkit.vision.face.FaceDetectorOptions;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 📷 Jarvis ప్రో కెమెరా (Anil 4 Dec 2026, build 1 of the camera + photo studio plan): its own screen — the old Jarvis
 * camera stays as it is. Photos and videos as good as this phone lets other apps take them (ProCam), 🤖 ప్రో ఆటో (the
 * scene → what a photographer would set, shown in one line, "❓ ఎందుకు?"), three levels (పూర్తి ఆటో / చెప్పి ఆటో /
 * మాన్యువల్), the live Telugu coach (one tip at a time; only arrows in 🔇 quiet mode and while a video records), manual
 * ISO / shutter / focus / white balance / EV with histogram, zebra and focus peaking, Samsung's own modes, 🛟 safety
 * shots, shutters by voice ("ఫోటో తీయి"), ✋ palm, 🙂 smile, ⏱️ timer, the volume keys and ⌚ the watch, 🤳 a white
 * screen for selfies in the dark, heat / battery / space warnings, 📋 the camera-power check and 💾 "నా సెట్టింగ్".
 * Faces are only boxes (nobody named); the recording dot always shows; nothing leaves the phone.
 */
public class ProCameraActivity extends Activity implements ProCam.Listener, SensorEventListener {
    static final String EXTRA_VIDEO = "video", EXTRA_FRONT = "front", EXTRA_POWER = "power", EXTRA_RECIPE = "vrecipe", EXTRA_SPECIAL = "special";
    private static final int REQ = 71;
    private static final String K_SET = "procam_set", K_RECIPES = "procam_recipes", K_EXT = "procam_ext", K_VQ = "procam_vq",
            K_HDR = "procam_hdr", K_PALM = "procam_palm", K_SMILE = "procam_smile", K_WATCH = "procam_watch", K_MIC = "procam_mic",
            K_SPEAK = "procam_speak";

    /** The screen open now (for the watch's buttons). */
    static volatile ProCameraActivity current;

    /** (build 8) The camera with the saved 🎬 video recipe ready. */
    static void openRecipe(Context c) {
        c.startActivity(new Intent(c, ProCameraActivity.class).putExtra(EXTRA_VIDEO, true).putExtra(EXTRA_RECIPE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    /** (build 8) The camera with 🌌 long / ⏱️ lapse / 📱 remote ready. */
    static void openSpecial(Context c, String what) {
        c.startActivity(new Intent(c, ProCameraActivity.class).putExtra(EXTRA_SPECIAL, what)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    static void open(Context c, boolean video, boolean front) {
        c.startActivity(new Intent(c, ProCameraActivity.class).putExtra(EXTRA_VIDEO, video).putExtra(EXTRA_FRONT, front)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService eye = Executors.newSingleThreadExecutor();
    private Prefs p;
    private ProCam cam;
    private ProShot.Settings set;
    private final ProShot.Auto auto = new ProShot.Auto();
    private final ProShot.Coach coach = new ProShot.Coach();
    private volatile ProShot.Look look = new ProShot.Look();
    private ProShot.Plan plan = new ProShot.Plan();
    private int lastScene = -1;
    private float lastEv;
    private boolean front0, video0, resumed, destroyed;

    // views
    private FrameLayout root;
    private TextureView tex;
    private Marks marks;
    private TextView autoLine, tipView, warnView, recView, levelChip, zoomHint, shutter, busyView, savedView, jzView;
    private ProSmart smart; // 🪄 smart shooting (build 3)
    private ProSpecial special; // 🌌 ⏱️ 🎬 (build 8)
    private LanRemote remote;   // 📱 (build 8)
    private volatile byte[] remotePic;
    private TextView remoteChip;
    private final ExecutorService remoteEnc = Executors.newSingleThreadExecutor();
    private float gyroX, gyroY;
    private ImageView thumb;
    private LinearLayout zoomRow, extRow, manualRow, seekBox;
    private TextView photoTab, videoTab, micBtn;
    private View flashScreen;
    private Uri lastUri;
    private boolean lastVideo;

    // sensors
    private SensorManager sm;
    private float roll, shake, pan, still;
    private long lastGyro;
    private boolean flat;

    // shutters
    private int countdown;
    private long smileArmedAt, palmSeenAt;
    private int palmHits;
    private Object gesture; // MediaPipe GestureRecognizer (only when ✋ is on)
    private FaceDetector faces;
    private ToneGenerator beep;

    // voice
    private WorkshopVoice ear;
    private final Runnable wakeR = () -> { if (ear != null && resumed && !destroyed && !cam.recording) ear.wake(); };

    // watch
    private long watchUntil;

    // ================================================================ life

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        current = this;
        p = new Prefs(this);
        set = ProShot.Settings.fromJson(json(p.sp.getString(K_SET, "")));
        front0 = getIntent().getBooleanExtra(EXTRA_FRONT, false);
        video0 = getIntent().getBooleanExtra(EXTRA_VIDEO, false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        smart = new ProSmart(host());
        special = new ProSpecial(specialHost());
        build();
        cam = new ProCam(this, tex, this);
        cam.picker = smart::pickBurst; // (a burst keeps the eyes-open, sharp one)
        cam.set = set;
        cam.setZoom(set.zoom);
        int ext = p.sp.getInt(K_EXT, -2); // -2 = Jarvis picks; -1 = never Samsung's; ≥ 0 pinned
        if (ext >= 0 && ext < 5 && cam.power.caps.ext[ext]) cam.pinnedExt = ext;
        coach.quiet = set.quiet;
        sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        faces = FaceDetection.getClient(new FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
                .setMinFaceSize(0.06f)
                .build());
        try { beep = new ToneGenerator(AudioManager.STREAM_MUSIC, 55); } catch (Exception ignored) {}
        ear = new WorkshopVoice(owner(), p);
        refreshRows();
        if (needPerms()) requestPermissions(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO}, REQ);
    }

    /** Asked again while open ("వీడియో తీయాలి", "సెల్ఫీ"): the mode / camera follow. */
    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        boolean v = i.getBooleanExtra(EXTRA_VIDEO, false), f = i.getBooleanExtra(EXTRA_FRONT, false);
        if (cam.recording) return;
        if (special != null && special.running()) return;
        if (f != cam.isFront()) { cam.switchFacing(); zoomButtons(); }
        cam.setMode(v ? ProCam.VIDEO : ProCam.PHOTO);
        tab(v);
        if (i.getBooleanExtra(EXTRA_POWER, false) && cam.open()) { i.removeExtra(EXTRA_POWER); power(); }
        if (cam.open()) specialFromIntent();
    }

    /** (build 8) What the intent asked for: the 🎬 recipe / 🌌 / ⏱️ / 📱 (once, when the camera is open). */
    private void specialFromIntent() {
        Intent i = getIntent();
        if (i.getBooleanExtra(EXTRA_RECIPE, false)) {
            i.removeExtra(EXTRA_RECIPE);
            List<ProExtras.Shot> r = ProSpecial.saved(p);
            if (r == null || r.isEmpty()) say("వీడియో రెసిపీ ఇంకా లేదు: 🎞️ వీడియో పనులు → 🎬 లో ఒక వీడియో చూపించండి", true);
            else special.recipe(r, ProSpecial.savedName(p));
        }
        String sp = i.getStringExtra(EXTRA_SPECIAL);
        if (sp != null) {
            i.removeExtra(EXTRA_SPECIAL);
            if (sp.startsWith("long")) { if (cam.mode() != ProCam.PHOTO) { cam.setMode(ProCam.PHOTO); tab(false); } special.armLong(); }
            else if (sp.startsWith("lapse") || sp.startsWith("time")) { if (cam.mode() != ProCam.PHOTO) { cam.setMode(ProCam.PHOTO); tab(false); } special.armLapse(); }
            else if (sp.startsWith("remote")) { if (remote == null) toggleRemote(); }
        }
    }

    private boolean needPerms() {
        return checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED;
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ && !needPerms() && resumed) cam.start(front0, video0 ? ProCam.VIDEO : ProCam.PHOTO);
        else if (req == REQ && needPerms()) say("కెమెరా అనుమతి లేకుండా కెమెరా తెరవలేను.", true);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        current = this;
        if (!needPerms()) cam.start(front0, video0 ? ProCam.VIDEO : ProCam.PHOTO);
        tab(video0);
        Sensor g = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_GRAVITY);
        if (g == null && sm != null) g = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        Sensor gy = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        if (g != null) sm.registerListener(this, g, SensorManager.SENSOR_DELAY_UI);
        if (gy != null) sm.registerListener(this, gy, SensorManager.SENSOR_DELAY_GAME);
        WakeService.workshopWake = wakeR;
        JarvisAccessibility.bubbleAside(true);
        ui.post(tick);
        ui.postDelayed(warnTick, 1500);
        if (p.sp.getBoolean(K_WATCH, false)) watchOpen();
    }

    @Override protected void onPause() {
        super.onPause();
        resumed = false;
        special.pause(); // (a time-lapse running is saved; long exposure / a recipe shot stopped)
        stopRemote();
        if (cam.recording) cam.stopVideo();
        front0 = cam.isFront();
        video0 = cam.mode() == ProCam.VIDEO;
        cam.stop();
        if (sm != null) sm.unregisterListener(this);
        if (WakeService.workshopWake == wakeR) WakeService.workshopWake = null;
        JarvisAccessibility.bubbleAside(false);
        if (ear != null) ear.away();
        ui.removeCallbacks(tick);
        ui.removeCallbacks(warnTick);
        countdown = 0;
        saveSettings();
    }

    @Override protected void onDestroy() {
        destroyed = true;
        if (current == this) current = null;
        if (ear != null) ear.shutdown();
        smart.close();
        special.close();
        stopRemote();
        remoteEnc.shutdownNow();
        cam.release();
        eye.shutdownNow();
        try { faces.close(); } catch (Exception ignored) {}
        closeGesture();
        if (beep != null) beep.release();
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void saveSettings() {
        set.zoom = cam.total();
        ProShot.Settings keep = set;
        if (smart != null && smart.refOn()) { // (a reference's light / colour / shutter are for that shot only)
            keep = ProShot.Settings.fromJson(set.toJson());
            keep.ev = 0;
            keep.kelvin = 0;
            keep.shutterNs = 0;
        }
        p.sp.edit().putString(K_SET, keep.toJson().toString()).apply();
    }

    private static JSONObject json(String s) {
        try { return s == null || s.isEmpty() ? null : new JSONObject(s); } catch (Exception e) { return null; }
    }

    private int dp(float v) { return Ui.dp(this, v); }

    // ================================================================ the screen

    private void build() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        tex = new TextureView(this);
        tex.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) { cam.surfaceReady(); }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) {}
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture s) { return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture s) {}
        });
        root.addView(tex, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        marks = new Marks(this);
        root.addView(marks, new FrameLayout.LayoutParams(-1, -1));
        touch();

        flashScreen = new View(this);
        flashScreen.setBackgroundColor(Color.WHITE);
        flashScreen.setVisibility(View.GONE);
        root.addView(flashScreen, new FrameLayout.LayoutParams(-1, -1));

        // top: back, flash, timer, shape, 🛟, ⋯
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(10), dp(28), dp(10), dp(6));
        top.setBackgroundColor(0x66000000);
        top.addView(icon("←", v -> finish()));
        top.addView(icon(flashText(), v -> { cam.flashMode = (cam.flashMode + 1) % 3; ((TextView) v).setText(flashText()); cam.apply(); toast(cam.flashMode == 0 ? "ఫ్లాష్ ఆఫ్" : cam.flashMode == 1 ? "ఫ్లాష్ ఆటో" : "ఫ్లాష్ ఆన్"); }));
        top.addView(icon(timerText(), v -> { set.timer = set.timer == 0 ? 3 : set.timer == 3 ? 10 : 0; ((TextView) v).setText(timerText()); toast(set.timer == 0 ? "టైమర్ ఆఫ్" : "టైమర్ " + set.timer + " సెకన్లు"); }));
        top.addView(icon(set.aspect, v -> { set.aspect = "4:3".equals(set.aspect) ? "16:9" : "16:9".equals(set.aspect) ? "1:1" : "4:3"; ((TextView) v).setText(set.aspect); cam.reshape(); }));
        top.addView(icon(set.safety ? "🛟✓" : "🛟", v -> { set.safety = !set.safety; ((TextView) v).setText(set.safety ? "🛟✓" : "🛟"); toast(set.safety ? "🛟 సేఫ్టీ షాట్స్: ఒక్క నొక్కుకి 3, బెస్ట్ ఉంచుతాను" : "🛟 సేఫ్టీ షాట్స్ ఆఫ్"); }));
        View gap = new View(this);
        top.addView(gap, new LinearLayout.LayoutParams(0, 1, 1));
        top.addView(icon("🪄", v -> smart.menu()));
        micBtn = icon("🎙️", v -> { if (ear != null && !cam.recording) ear.tap(); });
        top.addView(micBtn);
        top.addView(icon("⋯", v -> more()));
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        LinearLayout under = new LinearLayout(this);
        under.setOrientation(LinearLayout.VERTICAL);
        under.setPadding(dp(12), dp(84), dp(12), 0);
        LinearLayout lineRow = new LinearLayout(this);
        lineRow.setGravity(Gravity.CENTER_VERTICAL);
        levelChip = chip(ProShot.MODE_NAME[set.mode], v -> cycleLevel());
        lineRow.addView(levelChip);
        autoLine = Ui.text(this, "", 13, Color.WHITE);
        autoLine.setPadding(dp(8), dp(4), dp(8), dp(4));
        autoLine.setBackground(Ui.round(this, 0x88000000, 0, 10));
        autoLine.setMaxLines(2);
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(0, -2, 1);
        al.leftMargin = dp(6);
        lineRow.addView(autoLine, al);
        TextView why = chip("❓", v -> explain());
        lineRow.addView(why);
        under.addView(lineRow);
        warnView = Ui.text(this, "", 13, Color.WHITE);
        warnView.setBackground(Ui.round(this, 0xCCB45309, 0, 10));
        warnView.setPadding(dp(10), dp(5), dp(10), dp(5));
        warnView.setVisibility(View.GONE);
        LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(-2, -2);
        wl.topMargin = dp(6);
        under.addView(warnView, wl);
        zoomHint = chip("", v -> { if (plan.zoomHint > 0) { setZoom(plan.zoomHint); zoomHint.setVisibility(View.GONE); } });
        zoomHint.setVisibility(View.GONE);
        LinearLayout.LayoutParams zl = new LinearLayout.LayoutParams(-2, -2);
        zl.topMargin = dp(6);
        under.addView(zoomHint, zl);
        jzView = Ui.text(this, "", 12.5f, Color.WHITE);
        jzView.setBackground(Ui.round(this, 0xCC0C1D29, 0xCCF2B24C, 10));
        jzView.setPadding(dp(10), dp(4), dp(10), dp(4));
        jzView.setVisibility(View.GONE);
        LinearLayout.LayoutParams jl = new LinearLayout.LayoutParams(-2, -2);
        jl.topMargin = dp(6);
        under.addView(jzView, jl);
        under.addView(smart.bar());
        under.addView(special.bar());
        remoteChip = chip("", v -> remoteInfo());
        remoteChip.setBackground(Ui.round(this, 0xCC0B3D2E, 0xCC6BE3A4, 999));
        remoteChip.setVisibility(View.GONE);
        LinearLayout.LayoutParams remL = new LinearLayout.LayoutParams(-2, -2);
        remL.topMargin = dp(6);
        under.addView(remoteChip, remL);
        root.addView(under, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        tipView = Ui.text(this, "", 16, Color.WHITE);
        tipView.setGravity(Gravity.CENTER);
        tipView.setBackground(Ui.round(this, 0xAA0C1D29, 0x6674E4FF, 14));
        tipView.setPadding(dp(14), dp(8), dp(14), dp(8));
        tipView.setVisibility(View.GONE);
        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        tl.topMargin = dp(190);
        tl.leftMargin = tl.rightMargin = dp(20);
        root.addView(tipView, tl);

        busyView = Ui.text(this, "", 15, Color.WHITE);
        busyView.setBackground(Ui.round(this, 0xCC000000, 0, 14));
        busyView.setPadding(dp(14), dp(8), dp(14), dp(8));
        busyView.setVisibility(View.GONE);
        root.addView(busyView, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        recView = Ui.text(this, "", 15, Color.WHITE);
        recView.setBackground(Ui.round(this, 0xCCB91C1C, 0, 999));
        recView.setPadding(dp(12), dp(4), dp(12), dp(4));
        recView.setVisibility(View.GONE);
        FrameLayout.LayoutParams rl = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        rl.topMargin = dp(150);
        root.addView(recView, rl);

        // bottom
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setBackgroundColor(0x88000000);
        bottom.setPadding(0, dp(6), 0, dp(18));

        savedView = Ui.text(this, "", 12.5f, Ui.OK);
        savedView.setGravity(Gravity.CENTER);
        savedView.setVisibility(View.GONE);
        bottom.addView(savedView, new LinearLayout.LayoutParams(-1, -2));

        manualRow = row();
        bottom.addView(scroll(manualRow));
        seekBox = new LinearLayout(this);
        seekBox.setOrientation(LinearLayout.VERTICAL);
        seekBox.setPadding(dp(14), 0, dp(14), 0);
        seekBox.setVisibility(View.GONE);
        bottom.addView(seekBox);
        extRow = row();
        bottom.addView(scroll(extRow));
        zoomRow = row();
        zoomRow.setGravity(Gravity.CENTER);
        HorizontalScrollView zs = scroll(zoomRow);
        zs.setFillViewport(true);
        bottom.addView(zs, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout tabs = new LinearLayout(this);
        tabs.setGravity(Gravity.CENTER);
        photoTab = Ui.text(this, "ఫోటో", 15, Color.WHITE);
        videoTab = Ui.text(this, "వీడియో", 15, Color.WHITE);
        for (TextView t : new TextView[]{photoTab, videoTab}) { t.setPadding(dp(16), dp(6), dp(16), dp(6)); tabs.addView(t); }
        photoTab.setOnClickListener(v -> { if (!cam.recording) { cam.setMode(ProCam.PHOTO); tab(false); } });
        videoTab.setOnClickListener(v -> { if (!cam.busy()) { cam.setMode(ProCam.VIDEO); tab(true); } });
        bottom.addView(tabs, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout shoot = new LinearLayout(this);
        shoot.setGravity(Gravity.CENTER_VERTICAL);
        shoot.setPadding(dp(24), dp(6), dp(24), 0);
        thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setBackground(Ui.round(this, 0x33FFFFFF, 0x66FFFFFF, 12));
        thumb.setClipToOutline(true);
        thumb.setOnClickListener(v -> openLast());
        thumb.setOnLongClickListener(v -> { // ✏️ the last photo in the 📸 studio (build 2)
            if (lastUri == null || lastVideo) { toast(lastUri == null ? "ఇంకా ఏమీ తీయలేదు" : "స్టూడియో ఫోటోలకి మాత్రమే (వీడియో ఎడిటింగ్ బిల్డ్ 9 లో)"); return true; }
            StudioActivity.open(this, lastUri, null);
            return true;
        });
        shoot.addView(thumb, new LinearLayout.LayoutParams(dp(54), dp(54)));
        View g1 = new View(this);
        shoot.addView(g1, new LinearLayout.LayoutParams(0, 1, 1));
        shutter = Ui.text(this, "", 30, Color.WHITE);
        shutter.setGravity(Gravity.CENTER);
        shutter.setOnClickListener(v -> press());
        shoot.addView(shutter, new LinearLayout.LayoutParams(dp(80), dp(80)));
        View g2 = new View(this);
        shoot.addView(g2, new LinearLayout.LayoutParams(0, 1, 1));
        TextView flip = Ui.text(this, "🔄", 26, Color.WHITE);
        flip.setGravity(Gravity.CENTER);
        flip.setBackground(Ui.round(this, 0x33FFFFFF, 0, 999));
        flip.setOnClickListener(v -> { cam.switchFacing(); zoomButtons(); });
        shoot.addView(flip, new LinearLayout.LayoutParams(dp(54), dp(54)));
        bottom.addView(shoot);
        root.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        setContentView(root);
    }

    private HorizontalScrollView scroll(LinearLayout row) {
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.setHorizontalScrollBarEnabled(false);
        h.addView(row);
        return h;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setPadding(dp(10), dp(3), dp(10), dp(3));
        return r;
    }

    private TextView icon(String s, View.OnClickListener l) {
        TextView t = Ui.text(this, s, 19, Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(9), dp(4), dp(9), dp(4));
        t.setMinWidth(dp(40));
        t.setOnClickListener(l);
        return t;
    }

    private TextView chip(String s, View.OnClickListener l) {
        TextView t = Ui.text(this, s, 13, Color.WHITE);
        t.setPadding(dp(10), dp(5), dp(10), dp(5));
        t.setBackground(Ui.round(this, 0x66000000, 0x55FFFFFF, 999));
        t.setOnClickListener(l);
        return t;
    }

    private void addChip(LinearLayout r, String s, boolean on, View.OnClickListener l) {
        TextView t = chip(s, l);
        t.setBackground(Ui.round(this, on ? 0xCC74E4FF : 0x66000000, on ? 0 : 0x55FFFFFF, 999));
        t.setTextColor(on ? 0xFF05202A : Color.WHITE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(6);
        r.addView(t, lp);
    }

    private String flashText() { return cam == null || cam.flashMode == 0 ? "⚡✕" : cam.flashMode == 1 ? "⚡A" : "⚡"; }

    private String timerText() { return set.timer == 0 ? "⏱️" : "⏱️" + set.timer; }

    private void tab(boolean video) {
        photoTab.setTextColor(video ? 0x99FFFFFF : Ui.CYAN);
        videoTab.setTextColor(video ? Ui.CYAN : 0x99FFFFFF);
        shutterLook();
        refreshRows();
    }

    private void shutterLook() {
        boolean video = cam != null && cam.mode() == ProCam.VIDEO;
        boolean rec = cam != null && cam.recording;
        shutter.setText(rec ? "⏹" : "");
        shutter.setBackground(Ui.round(this, video ? (rec ? 0xFFFFFFFF : 0xFFDC2626) : 0xFFFFFFFF, 0x66FFFFFF, 999));
        shutter.setTextColor(0xFFDC2626);
    }

    /** The zoom, Samsung-mode and manual rows for the mode now. */
    private void refreshRows() {
        if (cam == null) return;
        zoomButtons();
        extRow.removeAllViews();
        boolean video = cam.mode() == ProCam.VIDEO;
        if (!video && !cam.isFront()) {
            int ext = p.sp.getInt(K_EXT, -2);
            addChip(extRow, "🤖 Jarvis ఎంపిక", ext == -2, v -> pickExt(-2));
            addChip(extRow, "✨ మామూలు", ext == -1, v -> pickExt(-1));
            String[] names = {"🅰️ Samsung ఆటో", "😊 ముఖం", "🧑 బ్లర్", "🌅 HDR", "🌙 నైట్"};
            for (int i = 0; i < 5; i++) { final int e = i; if (cam.power.caps.ext[i]) addChip(extRow, names[i], ext == i, v -> pickExt(e)); }
        } else if (video) {
            String vq = p.sp.getString(K_VQ, "auto");
            addChip(extRow, "🤖 ఆటో", vq.equals("auto"), v -> pickVq("auto"));
            addChip(extRow, "1080p 30", vq.equals("1080_30"), v -> pickVq("1080_30"));
            if (cam.power.caps.v1080_60) addChip(extRow, "1080p 60", vq.equals("1080_60"), v -> pickVq("1080_60"));
            if (cam.power.caps.v4k30) addChip(extRow, "4K 30", vq.equals("4k30"), v -> pickVq("4k30"));
            if (cam.power.caps.v4k60) addChip(extRow, "4K 60", vq.equals("4k60"), v -> pickVq("4k60"));
            if (cam.power.caps.hdrVideo) addChip(extRow, "HDR 10-bit", p.sp.getBoolean(K_HDR, false), v -> { p.sp.edit().putBoolean(K_HDR, !p.sp.getBoolean(K_HDR, false)).apply(); refreshRows(); });
        }
        manualRow.removeAllViews();
        seekBox.setVisibility(View.GONE);
        if (set.mode == ProShot.MODE_MANUAL) {
            ProShot.Caps c = cam.power.caps;
            if (c.manualSensor) {
                addChip(manualRow, "ISO " + (set.iso > 0 ? set.iso : "ఆటో"), set.iso > 0, v -> seekIso());
                addChip(manualRow, "షట్టర్ " + (set.shutterNs > 0 ? ProShot.shutterText(set.shutterNs) : "ఆటో"), set.shutterNs > 0, v -> seekShutter());
                addChip(manualRow, "ఫోకస్ " + (set.focusD >= 0 ? ProShot.focusText(set.focusD) : "ఆటో"), set.focusD >= 0, v -> seekFocus());
            }
            addChip(manualRow, "WB " + (set.kelvin > 0 ? set.kelvin + "K" : "ఆటో"), set.kelvin > 0, v -> seekWb());
            addChip(manualRow, String.format(Locale.ROOT, "EV %+.1f", set.ev), Math.abs(set.ev) > 0.01f, v -> seekEv());
            addChip(manualRow, "📊", set.hist, v -> { set.hist = !set.hist; refreshRows(); });
            addChip(manualRow, "🦓", set.zebra, v -> { set.zebra = !set.zebra; refreshRows(); });
            addChip(manualRow, "🎯 పీకింగ్", set.peaking, v -> { set.peaking = !set.peaking; refreshRows(); });
        }
    }

    private void zoomButtons() {
        zoomRow.removeAllViews();
        jz();
        if (cam.isFront()) return;
        float now = cam.total();
        List<Float> steps = new ArrayList<>();
        for (float[] l : cam.power.caps.lenses) steps.add(l[0]);
        float top = cam.power.caps.zoomMax; // (the camera's own top zoom: 10× on his phone)
        boolean have = false;
        for (float z : steps) if (Math.abs(z - top) < 0.2f) have = true;
        if (!have && top >= 1.5f) steps.add(top);
        int lensCount = steps.size();
        for (float z : new float[]{30f, 100f}) if (z > top * 1.05f && z <= cam.maxTotal() + 0.01f) steps.add(z); // 🔍 Jarvis zoom (photos)
        for (int i = 0; i < steps.size(); i++) {
            final float z = steps.get(i);
            boolean on = Math.abs(now - z) < Math.max(0.05f, z * 0.02f);
            addChip(zoomRow, (i >= lensCount ? "🔍" : "") + ProShot.trimZoom(z) + "×", on, v -> setZoom(z));
        }
    }

    private void setZoom(float z) {
        cam.setZoom(z);
        set.zoom = cam.total();
        zoomButtons();
    }

    /** 🔍 Jarvis zoom on the screen: the preview made bigger from its middle, the camera told which part shows, a line. */
    private void jz() {
        if (cam == null || tex == null) return;
        float d = cam.digital();
        tex.setScaleX(d);
        tex.setScaleY(d);
        int W = root.getWidth(), tw = tex.getWidth(), th = tex.getHeight(), H = root.getHeight();
        if (W > 0 && tw > 0 && th > 0) { cam.visX = W / (tw * d); cam.visY = H / (th * d); }
        if (jzView == null) return;
        if (d > 1.01f) {
            jzView.setText("🔍 Jarvis జూమ్ " + ProShot.trimZoom(cam.total()) + "× · కెమెరా " + ProShot.trimZoom(cam.zoom()) + "× దాటాక పెద్దది చేస్తున్నాను (కొంచెం మెత్తగా). ఫోటో: 4 ఫోటోలు కలిపి");
            jzView.setVisibility(View.VISIBLE);
        } else jzView.setVisibility(View.GONE);
    }

    private void pickExt(int e) {
        p.sp.edit().putInt(K_EXT, e).apply();
        cam.pinExt(e >= 0 ? e : ProShot.EXT_NONE);
        refreshRows();
        if (e >= 0) toast("Samsung మోడ్ ఆన్: లైవ్ సలహాలు, మాన్యువల్ ఈ మోడ్‌లో పరిమితం");
    }

    private void pickVq(String vq) { p.sp.edit().putString(K_VQ, vq).apply(); refreshRows(); }

    private void cycleLevel() {
        set.mode = (set.mode + 1) % 3;
        levelChip.setText(ProShot.MODE_NAME[set.mode]);
        if (set.mode != ProShot.MODE_MANUAL) { set.iso = 0; set.shutterNs = 0; set.focusD = -1; set.kelvin = 0; }
        cam.set = set;
        cam.apply();
        refreshRows();
        toast(set.mode == ProShot.MODE_AUTO ? "🤖 పూర్తి ఆటో: అన్నీ నేనే సెట్ చేస్తాను" : set.mode == ProShot.MODE_TELL ? "🙋 చెప్పి ఆటో: పెద్ద మార్పుల ముందు చెబుతాను" : "🎛️ మాన్యువల్: మీరే సెట్ చేయండి, నేను సలహాలు మాత్రమే");
    }

    // ---------------------------------------------------------------- manual sliders

    private void seekRow(String title, int max, int at, java.util.function.IntFunction<String> label, java.util.function.IntConsumer onSet, Runnable onAuto) {
        seekBox.removeAllViews();
        seekBox.setVisibility(View.VISIBLE);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = Ui.text(this, title + ": " + label.apply(at), 13.5f, Color.WHITE);
        head.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(chip("ఆటో", v -> { onAuto.run(); cam.set = set; cam.apply(); refreshRows(); }));
        head.addView(chip("✕", v -> seekBox.setVisibility(View.GONE)));
        seekBox.addView(head);
        SeekBar sb = new SeekBar(this);
        sb.setMax(max);
        sb.setProgress(at);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean user) { if (!user) return; t.setText(title + ": " + label.apply(v)); onSet.accept(v); cam.set = set; cam.apply(); }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) { refreshKeepSeek(); }
        });
        seekBox.addView(sb);
    }

    /** The chips' numbers again, the slider stays. */
    private void refreshKeepSeek() {
        View keep = seekBox.getChildCount() > 0 ? seekBox : null;
        int vis = seekBox.getVisibility();
        List<View> kids = new ArrayList<>();
        for (int i = 0; i < seekBox.getChildCount(); i++) kids.add(seekBox.getChildAt(i));
        refreshRows();
        if (keep != null) { seekBox.removeAllViews(); for (View k : kids) seekBox.addView(k); seekBox.setVisibility(vis); }
    }

    private void seekIso() {
        ProShot.Caps c = cam.power.caps;
        int[] st = ProShot.isoSteps(c.isoMin, c.isoMax);
        int at = 0;
        for (int i = 0; i < st.length; i++) if (st[i] <= (set.iso > 0 ? set.iso : cam.lastIso)) at = i;
        seekRow("ISO (తక్కువ = శుభ్రం)", st.length - 1, at, i -> String.valueOf(st[i]), i -> set.iso = st[i], () -> set.iso = 0);
    }

    private void seekShutter() {
        ProShot.Caps c = cam.power.caps;
        long[] st = ProShot.shutterSteps(c.shutterMin, c.shutterMax);
        int at = 0;
        for (int i = 0; i < st.length; i++) if (st[i] <= (set.shutterNs > 0 ? set.shutterNs : cam.lastExp)) at = i;
        seekRow("షట్టర్ (వేగం = కదలిక ఆగుతుంది)", st.length - 1, at, i -> ProShot.shutterText(st[i]), i -> set.shutterNs = st[i], () -> set.shutterNs = 0);
    }

    private void seekFocus() {
        float min = cam.power.caps.minFocusM;
        final float maxD = min > 0 ? 1f / min : 10f;
        int at = set.focusD >= 0 ? Math.round(set.focusD / maxD * 100) : 0;
        seekRow("ఫోకస్ (🎯 పీకింగ్ ఆన్ చేస్తే షార్ప్ చోట్లు మెరుస్తాయి)", 100, at, i -> ProShot.focusText(i / 100f * maxD), i -> set.focusD = i / 100f * maxD, () -> set.focusD = -1);
    }

    private void seekWb() {
        int at = set.kelvin > 0 ? (set.kelvin - 2500) / 100 : 30;
        seekRow("వైట్ బ్యాలెన్స్", 55, at, i -> ProShot.awbText(2500 + i * 100), i -> set.kelvin = 2500 + i * 100, () -> set.kelvin = 0);
    }

    private void seekEv() {
        int at = Math.round((set.ev + 3) * 3);
        seekRow("వెలుగు (EV)", 18, at, i -> String.format(Locale.ROOT, "%+.1f", i / 3f - 3), i -> set.ev = i / 3f - 3, () -> set.ev = 0);
    }

    // ---------------------------------------------------------------- touch: tap to focus, pinch to zoom

    private void touch() {
        ScaleGestureDetector sg = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                cam.setZoom(cam.total() * d.getScaleFactor());
                set.zoom = cam.total();
                marks.zoomText = (cam.digital() > 1.01f ? "🔍 " : "") + ProShot.trimZoom(cam.total()) + "×";
                jz();
                marks.invalidate();
                return true;
            }
            @Override public void onScaleEnd(ScaleGestureDetector d) { marks.zoomText = null; zoomButtons(); }
        });
        marks.setOnTouchListener((v, e) -> {
            sg.onTouchEvent(e);
            if (e.getActionMasked() == MotionEvent.ACTION_UP && !sg.isInProgress() && e.getPointerCount() == 1 && e.getEventTime() - e.getDownTime() < 300) {
                float u = e.getX() / v.getWidth(), w = e.getY() / v.getHeight();
                cam.tapFocus(new RectF(Math.max(0, u - 0.08f), Math.max(0, w - 0.06f), Math.min(1, u + 0.08f), Math.min(1, w + 0.06f)));
                marks.ring(e.getX(), e.getY());
                tapHoldUntil = System.currentTimeMillis() + 5000;
            }
            return true;
        });
    }

    private long tapHoldUntil;

    // ================================================================ the camera tells

    @Override public void onOpen(boolean ok, String problem) {
        if (!ok) { if (problem != null) say(problem, false); return; }
        fit();
        refreshRows();
        shutterLook();
        if (getIntent().getBooleanExtra(EXTRA_POWER, false)) { getIntent().removeExtra(EXTRA_POWER); power(); }
        specialFromIntent();
    }

    /** The preview fills the screen without stretching; the camera is told which part shows. */
    private void fit() {
        int W = root.getWidth(), H = root.getHeight();
        Size s = cam.previewSize;
        if (W == 0 || H == 0 || s == null) { ui.postDelayed(this::fit, 100); return; }
        boolean turned = cam.sensorDeg() == 90 || cam.sensorDeg() == 270;
        float pw = turned ? s.getHeight() : s.getWidth(), ph = turned ? s.getWidth() : s.getHeight();
        float k = Math.max(W / pw, H / ph);
        int tw = Math.round(pw * k), th = Math.round(ph * k);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) tex.getLayoutParams();
        if (lp.width != tw || lp.height != th) { lp.width = tw; lp.height = th; lp.gravity = Gravity.CENTER; tex.setLayoutParams(lp); }
        cam.visX = W / (float) tw;
        cam.visY = H / (float) th;
        jz();
    }

    @Override public void onResult(int iso, long exposureNs, float focusD, boolean focused) {
        marks.camLine = "ISO " + iso + " · " + ProShot.shutterText(exposureNs) + (focusD >= 0 ? " · " + ProShot.focusText(focusD) : "");
        float m = focusD > 0 ? 1f / focusD : focusD == 0 ? Float.POSITIVE_INFINITY : 0;
        look.focusM = m;
        focusM = m;
        if (set.mode == ProShot.MODE_MANUAL) marks.invalidate();
    }

    private volatile float focusM;

    @Override public void onBusy(String text) {
        busyView.setText(text == null ? "" : text);
        busyView.setVisibility(text == null ? View.GONE : View.VISIBLE);
        if (text == null) shutter.setAlpha(1f); else shutter.setAlpha(0.5f);
    }

    @Override public void onSaved(Uri uri, boolean video, String note, Bitmap th) {
        smart.saved(uri, video); // ✨ after-shot check / fix, 🖼️ side by side (build 3)
        lastUri = uri;
        lastVideo = video;
        if (th != null) thumb.setImageBitmap(th);
        savedView.setText("✅ " + (video ? "వీడియో" : "ఫోటో") + " గ్యాలరీలో (DCIM/Jarvis)" + (note == null || note.isEmpty() ? "" : " · " + note) + (video ? "" : " · ✏️ ఫోటోను నొక్కి పట్టుకుంటే స్టూడియో"));
        savedView.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideSaved);
        ui.postDelayed(hideSaved, 4500);
        if (flashScreen.getVisibility() == View.VISIBLE) screenFlash(false);
    }

    private final Runnable hideSaved = () -> savedView.setVisibility(View.GONE);

    @Override public void onRecording(boolean on) {
        recView.setVisibility(on ? View.VISIBLE : View.GONE);
        shutterLook();
        if (on) { coach.newClip(); WakeService.pause(this); if (ear != null) ear.away(); }
        else WakeService.resume(this);
        ui.removeCallbacks(recTick);
        if (on) ui.post(recTick);
    }

    private final Runnable recTick = new Runnable() {
        @Override public void run() {
            if (!cam.recording) return;
            long s = (System.currentTimeMillis() - cam.recStart) / 1000;
            float a = cam.audioLevel();
            marks.audio = a;
            look.audio = a;
            recView.setText(String.format(Locale.ROOT, "● %d:%02d  🎤%s", s / 60, s % 60, bars(a)));
            ui.postDelayed(this, 250);
        }
    };

    private static String bars(float a) {
        int n = Math.round(a * 6);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 6; i++) b.append(i < n ? "▮" : "▯");
        return b.toString();
    }

    @Override public void onProblem(String text) { say(text, false); }

    // ================================================================ looking at the picture (5 times a second)

    private boolean looking;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            ui.postDelayed(this, 200);
            if (looking || !cam.open() || tex.getWidth() == 0) return;
            Bitmap small = grab(224);
            if (small == null) return;
            looking = true;
            final ProShot.Look last = look;
            final boolean faceNow = (++faceTick % 2) == 0;
            final boolean palm = p.sp.getBoolean(K_PALM, false);
            eye.execute(() -> {
                try {
                    int w = small.getWidth(), h = small.getHeight();
                    int[] px = new int[w * h];
                    small.getPixels(px, 0, w, 0, 0, w, h);
                    ProShot.Look k = ProShot.read(px, w, h, last);
                    if (faceNow) {
                        try {
                            List<com.google.mlkit.vision.face.Face> fs = com.google.android.gms.tasks.Tasks.await(faces.process(InputImage.fromBitmap(small, 0)));
                            for (com.google.mlkit.vision.face.Face f : fs) {
                                android.graphics.Rect r = f.getBoundingBox();
                                ProShot.Face pf = new ProShot.Face(r.left / (float) w, r.top / (float) h, r.right / (float) w, r.bottom / (float) h);
                                Float le = f.getLeftEyeOpenProbability(), re = f.getRightEyeOpenProbability(), sm2 = f.getSmilingProbability();
                                pf.eyes = le == null || re == null ? -1 : Math.min(le, re);
                                pf.smile = sm2 == null ? -1 : sm2;
                                pf.yaw = f.getHeadEulerAngleY();
                                k.faces.add(pf);
                            }
                        } catch (Exception ignored) {}
                        ProShot.faceLight(k, px, w, h);
                    } else k.faces.addAll(last.faces);
                    if (smart.wantsPose(!k.faces.isEmpty())) smart.see(small); // 🧍 bodies (build 3)
                    smart.live(px, w, h, k);
                    smart.scene(px, w, h, k);
                    boolean[] peak = null;
                    if (set.mode == ProShot.MODE_MANUAL && set.peaking) {
                        int sw = 112, sh = Math.max(1, h * sw / w);
                        Bitmap s2 = Bitmap.createScaledBitmap(small, sw, sh, true);
                        int[] q = new int[sw * sh];
                        s2.getPixels(q, 0, sw, 0, 0, sw, sh);
                        for (int i = 0; i < q.length; i++) { int c = q[i]; q[i] = (((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 150 + (c & 255) * 29) >> 8; }
                        peak = ProShot.peaking(q, sw, sh, 0.06f, 40);
                        marks.peakW = sw;
                        marks.peakH = sh;
                        if (s2 != small) s2.recycle();
                    }
                    boolean palmUp = palm && palmSeen(small);
                    final boolean[] pk = peak;
                    ui.post(() -> { looking = false; seen(k, pk, palmUp); });
                } catch (Throwable t) {
                    ui.post(() -> looking = false);
                } finally { small.recycle(); }
            });
            if (watchUntil > System.currentTimeMillis()) watchFrame();
        }
    };
    private int faceTick;

    /** What the screen shows now, outW wide (the visible part of the picture). */
    private Bitmap grab(int outW) {
        int W = root.getWidth(), H = root.getHeight(), tw = tex.getWidth(), th = tex.getHeight();
        if (W == 0 || H == 0 || tw == 0 || th == 0) return null;
        float d = cam == null ? 1f : Math.max(1f, cam.digital()); // (🔍 Jarvis zoom: only the middle 1/d of the picture shows)
        float sw = W / d, sh = H / d;
        float k = Math.min(outW / sw, 1600f / tw);
        int bw = Math.max(1, Math.round(tw * k)), bh = Math.max(1, Math.round(th * k));
        Bitmap all;
        try { all = tex.getBitmap(bw, bh); } catch (Throwable t) { return null; }
        if (all == null) return null;
        int x = Math.max(0, Math.round((tw - sw) / 2f * k)), y = Math.max(0, Math.round((th - sh) / 2f * k));
        int w = Math.min(bw - x, Math.max(1, Math.round(sw * k))), h = Math.min(bh - y, Math.max(1, Math.round(sh * k)));
        if (w <= 0 || h <= 0) return all;
        Bitmap cut = Bitmap.createBitmap(all, x, y, w, h);
        if (cut != all) all.recycle();
        if (w < outW * 0.9f) { // (far in: the small middle made outW wide again for the looks)
            Bitmap big = Bitmap.createScaledBitmap(cut, outW, Math.max(1, Math.round(h * outW / (float) w)), true);
            if (big != cut) cut.recycle();
            return big;
        }
        return cut;
    }

    /** (main) One look done: the scene, the plan, the coach, the smile / palm shutters. */
    private void seen(ProShot.Look k, boolean[] peak, boolean palmUp) {
        k.roll = flat ? 0 : roll - Math.round(roll / 90f) * 90f;
        k.shake = shake;
        k.panRate = pan;
        k.stillSecs = still;
        k.front = cam.isFront();
        k.video = cam.mode() == ProCam.VIDEO;
        k.recording = cam.recording;
        k.recSecs = cam.recording ? (System.currentTimeMillis() - cam.recStart) / 1000f : 0;
        k.audio = marks.audio;
        k.focusM = focusM;
        k.hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        look = k;
        long now = System.currentTimeMillis();
        int scene = auto.feed(k, now);
        boolean[] extOk = cam.isFront() ? new boolean[5] : cam.power.caps.ext;
        plan = ProShot.plan(scene, k, cam.total(), extOk);
        if (set.mode != ProShot.MODE_MANUAL) {
            ProShot.Face big = ProShot.biggest(k);
            RectF m = plan.faceMeter && big != null ? new RectF(big.l, big.t, big.r, big.b) : null;
            boolean changed = scene != lastScene || Math.abs(plan.ev - lastEv) > 0.3f || (m == null) != (cam.meter == null) || m != null && cam.meter != null && Math.abs(m.centerX() - cam.meter.centerX()) > 0.08f;
            if (changed && now > tapHoldUntil) {
                if (set.mode == ProShot.MODE_TELL && scene != lastScene && lastScene >= 0 && resumed && !cam.recording)
                    say(ProShot.SCENE_ICON[scene] + " " + ProShot.SCENE[scene] + ": " + plan.line.substring(plan.line.indexOf(':') + 1).trim(), false);
                cam.plan = plan;
                cam.meter = m;
                cam.apply();
                lastScene = scene;
                lastEv = plan.ev;
            }
        }
        autoLine.setText(set.mode == ProShot.MODE_MANUAL ? "🎛️ మాన్యువల్ · " + (marks.camLine == null ? "" : marks.camLine) : plan.line);
        if (plan.zoomHint > 0 && !cam.isFront() && Math.abs(cam.total() - plan.zoomHint) > 0.2f && !cam.recording) {
            zoomHint.setText("🔍 " + ProShot.trimZoom(plan.zoomHint) + "× కి మార్చనా?");
            zoomHint.setVisibility(View.VISIBLE);
        } else zoomHint.setVisibility(View.GONE);
        ProShot.Tip t = coach.next(k, plan, now);
        if (t != null) showTip(t);
        marks.look = k;
        marks.peak = peak;
        marks.invalidate();
        // 🙂 smile shutter: everyone smiling with eyes open (armed again 4 s after)
        if (p.sp.getBoolean(K_SMILE, false) && cam.mode() == ProCam.PHOTO && !cam.busy() && countdown == 0 && now - smileArmedAt > 4000 && !k.faces.isEmpty()) {
            boolean all = true;
            for (ProShot.Face f : k.faces) if (f.smile < 0.7f || f.eyes >= 0 && f.eyes < 0.5f) { all = false; break; }
            if (all) { smileArmedAt = now; toast("🙂 నవ్వారు: క్లిక్!"); shootNow(); }
        }
        // ✋ palm: two looks in a row → a 3-second timer
        if (palmUp) { palmHits++; if (palmHits >= 2 && now - palmSeenAt > 5000 && countdown == 0 && !cam.busy()) { palmSeenAt = now; palmHits = 0; startCountdown(3); } }
        else palmHits = 0;
        smart.seen(k, now); // 🪄 poses, reference, director, friend mode
    }

    private void showTip(ProShot.Tip t) {
        tipView.setText(t.text);
        tipView.setVisibility(View.VISIBLE);
        marks.arrow = t.arrow;
        ui.removeCallbacks(hideTip);
        ui.postDelayed(hideTip, 4000);
        if (t.speak && p.sp.getBoolean(K_SPEAK, true) && (ear == null || !ear.hearing())) Announcer.say(this, t.text);
        if (!t.speak && cam.recording && watchUntil > System.currentTimeMillis()) WatchHub.send(this, "/jarvis/cam", watchMsg(null, t.text));
    }

    private final Runnable hideTip = () -> { tipView.setVisibility(View.GONE); marks.arrow = ProShot.ARROW_NONE; marks.invalidate(); };

    // ================================================================ taking photos and videos

    private void press() {
        if (special.press()) return; // 🌌 ⏱️ 🎬 (build 8)
        if (cam.mode() == ProCam.VIDEO) { toggleVideo(); return; }
        if (cam.busy() || countdown > 0) return;
        if (set.timer > 0) startCountdown(set.timer); else shootNow();
    }

    private void startCountdown(int secs) {
        countdown = secs;
        ui.post(new Runnable() {
            @Override public void run() {
                if (countdown <= 0 || !resumed) { countdown = 0; marks.count = 0; marks.invalidate(); return; }
                marks.count = countdown;
                marks.invalidate();
                if (beep != null) try { beep.startTone(ToneGenerator.TONE_PROP_BEEP, 120); } catch (Exception ignored) {}
                countdown--;
                if (countdown == 0) { marks.count = 0; marks.invalidate(); shootNow(); return; }
                ui.postDelayed(this, 1000);
            }
        });
    }

    /** The shot: Jarvis's pick of Samsung's mode / our own merge / 🛟 / burst, by the level and the scene. */
    private void shootNow() {
        if (cam.busy() || !cam.open() || special.running() || cam.streaming()) return;
        ProCam.Shot s = new ProCam.Shot();
        int extPref = p.sp.getInt(K_EXT, -2);
        boolean manual = set.mode == ProShot.MODE_MANUAL;
        if (!cam.isFront()) {
            if (extPref >= 0 && cam.power.caps.ext[extPref]) s.ext = extPref;
            else if (extPref == -2 && !manual) {
                if (plan.ext >= 0) s.ext = plan.ext;
                else if (plan.scene == ProShot.NIGHT) s.mergeNight = true;
                else if ((plan.scene == ProShot.BACKLIT || plan.scene == ProShot.LANDSCAPE && look.hi > 0.08f) && !cam.power.caps.ext[ProShot.EXT_HDR]) s.mergeHdr = true;
                if (set.mode == ProShot.MODE_TELL && (s.ext >= 0 || s.mergeHdr || s.mergeNight))
                    say(s.ext >= 0 ? "Samsung " + ProShot.EXT_NAME[s.ext] + " వాడుతున్నాను" : s.mergeNight ? "4 ఫోటోలు కలిపి రాత్రి ఫోటో, కదలకండి" : "3 ఫోటోలు కలిపి HDR, కదలకండి", false);
            }
        }
        if (cam.digital() > 1.01f && !cam.isFront()) { // 🔍 Jarvis zoom: 4 frames added, the middle made bigger (no Samsung mode / HDR / RAW)
            s.digital = cam.digital();
            s.ext = ProShot.EXT_NONE;
            s.mergeHdr = false;
        }
        boolean plain = s.ext < 0 && !s.mergeNight && !s.mergeHdr && s.digital <= 1.01f;
        s.safety = plain && set.safety;
        s.burst = plain && !s.safety && !manual && plan.burst;
        s.raw = plain && !s.safety && !s.burst && set.raw;
        s.note = manual ? "" : ProShot.SCENE_ICON[plan.scene] + " " + ProShot.SCENE[plan.scene];
        cam.deviceDeg = deviceDeg();
        boolean dark = look.meanY < 70;
        if (cam.isFront() && dark) { screenFlash(true); ui.postDelayed(() -> cam.shoot(s), 350); ui.postDelayed(() -> screenFlash(false), 2500); }
        else cam.shoot(s);
        marks.blink();
    }

    private void toggleVideo() {
        if (cam.recording) { cam.stopVideo(); return; }
        ProCam.VideoCfg c = new ProCam.VideoCfg();
        String vq = p.sp.getString(K_VQ, "auto");
        ProShot.Caps k = cam.power.caps;
        if (vq.startsWith("4k") && k.v4k30) { c.w = 3840; c.h = 2160; } else { c.w = 1920; c.h = 1080; }
        c.fps = vq.endsWith("60") ? 60 : vq.equals("auto") ? plan.videoFps : 30;
        if (c.fps == 60 && !(c.w == 3840 ? k.v4k60 : k.v1080_60)) c.fps = 30;
        if (c.fps < 30) c.fps = 30; // (24 only when he sets it later)
        c.hdr = p.sp.getBoolean(K_HDR, false) && k.hdrVideo;
        c.hevc = c.hdr || c.w == 3840;
        int micId = p.sp.getInt(K_MIC, 0);
        if (micId != 0) {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) if (d.getId() == micId) c.mic = d;
        }
        cam.deviceDeg = deviceDeg();
        cam.startVideo(c);
    }

    private int deviceDeg() {
        if (flat) return 0;
        int d = Math.round(roll / 90f) * 90;
        return ((d % 360) + 360) % 360;
    }

    private void screenFlash(boolean on) {
        flashScreen.setVisibility(on ? View.VISIBLE : View.GONE);
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = on ? 1f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        getWindow().setAttributes(lp);
    }

    private void openLast() {
        if (lastUri == null) { toast("ఇంకా ఏమీ తీయలేదు"); return; }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(lastUri, lastVideo ? "video/*" : "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (Exception e) { toast("గ్యాలరీ తెరవలేకపోయాను"); }
    }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if ((code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) && e.getRepeatCount() == 0) { press(); return true; }
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) return true;
        return super.onKeyDown(code, e);
    }

    // ================================================================ ❓ ఎందుకు, 📋, ⋯

    private void explain() {
        String w = set.mode == ProShot.MODE_MANUAL ? "మాన్యువల్‌లో మీరు పెట్టినవే: " + set.line() + ". కెమెరా ఇప్పుడు: " + cam.state() + "."
                : plan.why + " (" + cam.state() + ")";
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("❓ ఎందుకు ఇలా పెట్టాను").setMessage(w).setPositiveButton("సరే", null).show();
        say(w, false);
    }

    private void more() {
        List<String> items = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        items.add("📋 ఈ ఫోన్ కెమెరా శక్తి"); acts.add(this::power);
        items.add("💾 ఈ సెట్టింగ్ సేవ్ చేయి"); acts.add(this::saveRecipe);
        items.add("📂 నా సెట్టింగ్స్"); acts.add(this::recipes);
        items.add((set.raw ? "✅" : "⬜") + " RAW (DNG) కూడా" + (cam.power.caps.raw ? "" : " (ఈ ఫోన్ ఇవ్వడం లేదు)")); acts.add(() -> { if (cam.power.caps.raw) { set.raw = !set.raw; cam.reshape(); } });
        items.add((set.grid ? "✅" : "⬜") + " గ్రిడ్ (మూడు భాగాలు)"); acts.add(() -> { set.grid = !set.grid; marks.invalidate(); });
        items.add((set.level ? "✅" : "⬜") + " లెవెల్ గీత"); acts.add(() -> { set.level = !set.level; marks.invalidate(); });
        items.add((set.hist ? "✅" : "⬜") + " 📊 హిస్టోగ్రామ్"); acts.add(() -> { set.hist = !set.hist; refreshRows(); });
        items.add((set.zebra ? "✅" : "⬜") + " 🦓 ఎక్కువ వెలుగు గుర్తులు"); acts.add(() -> { set.zebra = !set.zebra; refreshRows(); });
        items.add((set.quiet ? "✅" : "⬜") + " 🔇 నిశ్శబ్ద మోడ్ (సలహాలు స్క్రీన్ మీద మాత్రమే)"); acts.add(() -> { set.quiet = !set.quiet; coach.quiet = set.quiet; });
        items.add((p.sp.getBoolean(K_SPEAK, true) ? "✅" : "⬜") + " 🗣️ సలహాలు మాటల్లో"); acts.add(() -> p.sp.edit().putBoolean(K_SPEAK, !p.sp.getBoolean(K_SPEAK, true)).apply());
        items.add((p.sp.getBoolean(K_SMILE, false) ? "✅" : "⬜") + " 🙂 నవ్వగానే క్లిక్"); acts.add(() -> p.sp.edit().putBoolean(K_SMILE, !p.sp.getBoolean(K_SMILE, false)).apply());
        items.add((p.sp.getBoolean(K_PALM, false) ? "✅" : "⬜") + " ✋ అరచేయి చూపిస్తే 3 సెకన్ల టైమర్" + (HandCam.hasModel(this) ? "" : " (మోడల్ లేదు)")); acts.add(() -> { boolean on = !p.sp.getBoolean(K_PALM, false) && HandCam.hasModel(this); p.sp.edit().putBoolean(K_PALM, on).apply(); if (!on) closeGesture(); });
        items.add((p.sp.getBoolean(K_WATCH, false) ? "✅" : "⬜") + " ⌚ వాచ్ రిమోట్ (వాచ్‌లో చిన్న ప్రివ్యూ + బటన్)"); acts.add(() -> { boolean on = !p.sp.getBoolean(K_WATCH, false); p.sp.edit().putBoolean(K_WATCH, on).apply(); if (on) watchOpen(); else watchUntil = 0; });
        items.add("🎤 వీడియో మైక్: " + micName()); acts.add(this::pickMic);
        items.add((remote != null ? "✅" : "⬜") + " 📱 వేరే ఫోన్ రిమోట్ (ఒకే Wi-Fi, లైవ్ బొమ్మ + బటన్లు)"); acts.add(this::toggleRemote);
        items.add("📷 ప్రత్యేక షాట్లు: 🌌 లాంగ్ ఎక్స్‌పోజర్ · ⏱️ టైమ్-లాప్స్ · 🎬 రెసిపీ"); acts.add(() -> special.menu(p));
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("⋯ కెమెరా")
                .setItems(items.toArray(new String[0]), (d, i) -> acts.get(i).run()).show();
    }

    private void power() {
        StringBuilder b = new StringBuilder();
        for (String l : cam.power.caps.lines()) b.append(l).append("\n");
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("📋 ఈ ఫోన్ కెమెరా శక్తి").setMessage(b.toString().trim()).setPositiveButton("సరే", null).show();
    }

    private void saveRecipe() {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setHint("ఉదా: సాయంత్రం బైక్");
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("💾 ఈ సెట్టింగ్‌కి పేరు").setView(e)
                .setPositiveButton("సేవ్", (d, w) -> {
                    String name = e.getText().toString().trim();
                    if (name.isEmpty()) return;
                    set.name = name;
                    set.zoom = cam.total();
                    JSONArray a = recipeList();
                    JSONArray out = new JSONArray();
                    out.put(set.toJson());
                    for (int i = 0; i < a.length() && out.length() < 20; i++) if (!name.equals(a.optJSONObject(i).optString("name"))) out.put(a.optJSONObject(i));
                    p.sp.edit().putString(K_RECIPES, out.toString()).apply();
                    toast("💾 \"" + name + "\" సేవ్ అయింది");
                }).setNegativeButton("వద్దు", null).show();
    }

    private JSONArray recipeList() {
        try { return new JSONArray(p.sp.getString(K_RECIPES, "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    private void recipes() {
        JSONArray a = recipeList();
        if (a.length() == 0) { toast("ఇంకా ఏ సెట్టింగ్ సేవ్ చేయలేదు (⋯ → 💾)"); return; }
        String[] names = new String[a.length()];
        for (int i = 0; i < a.length(); i++) { ProShot.Settings s = ProShot.Settings.fromJson(a.optJSONObject(i)); names[i] = "💾 " + s.name + "\n" + s.line(); }
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("📂 నా సెట్టింగ్స్ (నొక్కితే వాడతాను)")
                .setItems(names, (d, i) -> {
                    set = ProShot.Settings.fromJson(a.optJSONObject(i));
                    cam.set = set;
                    coach.quiet = set.quiet;
                    levelChip.setText(ProShot.MODE_NAME[set.mode]);
                    setZoom(set.zoom);
                    cam.reshape();
                    cam.apply();
                    refreshRows();
                    toast("💾 " + set.name);
                }).setNegativeButton("మూసేయి", null).show();
    }

    private String micName() {
        int id = p.sp.getInt(K_MIC, 0);
        if (id == 0) return "ఫోన్ మైక్";
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) if (d.getId() == id) return String.valueOf(d.getProductName());
        return "ఫోన్ మైక్ (ఎంచుకున్నది కనెక్ట్ లేదు)";
    }

    private void pickMic() {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        List<AudioDeviceInfo> ds = new ArrayList<>();
        List<String> names = new ArrayList<>();
        names.add("📱 ఫోన్ మైక్");
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
            int t = d.getType();
            if (t == AudioDeviceInfo.TYPE_BUILTIN_MIC || t == AudioDeviceInfo.TYPE_TELEPHONY) continue;
            ds.add(d);
            names.add((t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ? "🎧 బ్లూటూత్ (నాణ్యత తక్కువ) " : t == AudioDeviceInfo.TYPE_USB_DEVICE || t == AudioDeviceInfo.TYPE_USB_HEADSET ? "🔌 USB " : "🎤 ") + d.getProductName());
        }
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("🎤 వీడియో మైక్")
                .setItems(names.toArray(new String[0]), (d, i) -> p.sp.edit().putInt(K_MIC, i == 0 ? 0 : ds.get(i - 1).getId()).apply()).show();
    }

    // ================================================================ 🌡️ warnings (every 5 s)

    private final Runnable warnTick = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            ui.postDelayed(this, 5000);
            int thermal = 0;
            try { if (Build.VERSION.SDK_INT >= 29) thermal = ((PowerManager) getSystemService(POWER_SERVICE)).getCurrentThermalStatus(); } catch (Exception ignored) {}
            int bat = -1;
            boolean charging = false;
            try { BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE); bat = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY); charging = bm.isCharging(); } catch (Exception ignored) {}
            long free = -1;
            try { free = new StatFs(Environment.getExternalStorageDirectory().getPath()).getAvailableBytes(); } catch (Exception ignored) {}
            long vb = cam.mode() == ProCam.VIDEO ? ProShot.videoBitrate(p.sp.getString(K_VQ, "auto").startsWith("4k") ? 3840 : 1920, 1080, 30, false) : 0;
            String w = ProShot.warning(thermal, bat, charging, free, vb, cam.recording);
            warnView.setText(w == null ? "" : w);
            warnView.setVisibility(w == null ? View.GONE : View.VISIBLE);
            if (thermal >= 4 && cam.recording) cam.stopVideo();
        }
    };

    // ================================================================ sensors: level, shake, pan, still

    @Override public void onSensorChanged(SensorEvent e) {
        if (e.sensor.getType() == Sensor.TYPE_GRAVITY || e.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            float x = e.values[0], y = e.values[1], z = e.values[2];
            float g = (float) Math.sqrt(x * x + y * y + z * z);
            flat = g > 0 && Math.abs(z) / g > 0.85f;
            float r = (float) Math.toDegrees(Math.atan2(-x, y));
            roll = roll * 0.7f + r * 0.3f;
            if (Math.abs(r - roll) > 60) roll = r;
            if (set.level) marks.invalidate();
        } else if (e.sensor.getType() == Sensor.TYPE_GYROSCOPE) {
            float x = e.values[0], y = e.values[1], z = e.values[2];
            float m = (float) Math.toDegrees(Math.sqrt(x * x + y * y + z * z));
            shake = shake * 0.85f + m * 0.15f;
            pan = pan * 0.8f + (float) Math.toDegrees(Math.abs(y)) * 0.2f;
            gyroX = gyroX * 0.8f + (float) Math.toDegrees(x) * 0.2f;
            gyroY = gyroY * 0.8f + (float) Math.toDegrees(y) * 0.2f;
            long now = e.timestamp;
            float dt = lastGyro == 0 ? 0 : (now - lastGyro) / 1e9f;
            lastGyro = now;
            if (m < 1.2f) still += dt; else still = 0;
        }
    }

    @Override public void onAccuracyChanged(Sensor s, int a) {}

    // ================================================================ ✋ palm (MediaPipe's hand signs, only when he turned it on)

    private boolean palmSeen(Bitmap b) {
        try {
            if (gesture == null) {
                com.google.mediapipe.tasks.core.BaseOptions base = com.google.mediapipe.tasks.core.BaseOptions.builder().setModelAssetBuffer(HandCam.readAsset(this, HandCam.MODEL)).build();
                gesture = com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizer.createFromOptions(this,
                        com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizer.GestureRecognizerOptions.builder().setBaseOptions(base)
                                .setRunningMode(com.google.mediapipe.tasks.vision.core.RunningMode.IMAGE).setNumHands(2).build());
            }
            com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizerResult r =
                    ((com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizer) gesture).recognize(new com.google.mediapipe.framework.image.BitmapImageBuilder(b).build());
            for (HandSigns.Hand h : HandCam.read(r)) if ("Open_Palm".equals(h.sure())) return true;
        } catch (Throwable t) { /* no model / no hand: nothing */ }
        return false;
    }

    private void closeGesture() {
        try { if (gesture != null) ((com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizer) gesture).close(); } catch (Throwable ignored) {}
        gesture = null;
    }

    // ================================================================ ⌚ the watch remote

    private void watchOpen() {
        try {
            WatchHub.send(this, Travel.P_OPEN, new JSONObject().put("screen", "cam").put("target", ""));
            watchUntil = System.currentTimeMillis() + 15_000;
        } catch (Exception ignored) {}
    }

    private long lastWatchFrame;

    private void watchFrame() {
        long now = System.currentTimeMillis();
        if (now - lastWatchFrame < 600) return;
        lastWatchFrame = now;
        Bitmap b = grab(180);
        if (b == null) return;
        eye.execute(() -> {
            try {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                b.compress(Bitmap.CompressFormat.JPEG, 55, o);
                b.recycle();
                WatchHub.send(this, "/jarvis/cam", watchMsg(Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP), null));
            } catch (Exception ignored) {}
        });
    }

    private JSONObject watchMsg(String img, String tip) {
        JSONObject o = new JSONObject();
        try {
            if (img != null) o.put("img", img);
            if (tip != null) o.put("tip", tip);
            o.put("rec", cam.recording).put("video", cam.mode() == ProCam.VIDEO).put("count", countdown);
        } catch (Exception ignored) {}
        return o;
    }

    /** The watch's buttons (WatchDo "cam"): hello (its screen is open), shot, timer, rec, bye. */
    static void fromWatch(Context c, String act) {
        ProCameraActivity a = current;
        if (a == null) {
            if ("shot".equals(act) || "hello".equals(act)) open(c, false, false);
            return;
        }
        a.ui.post(() -> {
            switch (act) {
                case "hello": a.watchUntil = System.currentTimeMillis() + 6000; break;
                case "bye": a.watchUntil = 0; break;
                case "shot": if (a.cam.mode() == ProCam.VIDEO) a.toggleVideo(); else a.shootNow(); break;
                case "timer": if (a.cam.mode() == ProCam.PHOTO && a.countdown == 0) a.startCountdown(3); break;
                case "rec": if (a.cam.mode() != ProCam.VIDEO) { a.cam.setMode(ProCam.VIDEO); a.tab(true); a.ui.postDelayed(a::toggleVideo, 900); } else a.toggleVideo(); break;
                default: break;
            }
        });
    }

    // ================================================================ 🎙️ voice ("Jarvis" here: the camera hears him)

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        smart.result(req, res, data);
    }

    /** What the 🪄 smart shooting may do with this screen. */
    private ProSmart.Host host() {
        return new ProSmart.Host() {
            @Override public Activity act() { return ProCameraActivity.this; }
            @Override public ProCam cam() { return cam; }
            @Override public ProShot.Settings set() { return set; }
            @Override public Prefs prefs() { return p; }
            @Override public void shoot() { shootNow(); }
            @Override public void countdown(int secs) { if (countdown == 0) startCountdown(secs); }
            @Override public void say(String text) { ProCameraActivity.this.say(text, false); }
            @Override public void toast(String text) { ProCameraActivity.this.toast(text); }
            @Override public void zoom(float z) { setZoom(z); }
            @Override public void applySet() { cam.set = set; cam.apply(); refreshRows(); }
            @Override public void ext(int e) { pickExt(e); }
            @Override public void video(boolean on) { if (!cam.recording) { cam.setMode(on ? ProCam.VIDEO : ProCam.PHOTO); tab(on); } }
            @Override public float roll() { return flat ? 0 : roll - Math.round(roll / 90f) * 90f; }
            @Override public float shake() { return shake; }
            @Override public float still() { return still; }
            @Override public void redraw() { marks.invalidate(); }
            @Override public Bitmap frame(int w) { return grab(w); }
            @Override public void special() { ProCameraActivity.this.special.menu(p); }
        };
    }

    /** What the 🌌 ⏱️ 🎬 shots may do with this screen (build 8). */
    private ProSpecial.Host specialHost() {
        return new ProSpecial.Host() {
            @Override public Activity act() { return ProCameraActivity.this; }
            @Override public ProCam cam() { return cam; }
            @Override public String aspect() { return set.aspect; }
            @Override public int deviceDeg() { return ProCameraActivity.this.deviceDeg(); }
            @Override public float panRate() { boolean side = deviceDeg() == 90 || deviceDeg() == 270; return Math.abs(side ? gyroX : gyroY); }
            @Override public float tiltRate() { boolean side = deviceDeg() == 90 || deviceDeg() == 270; return Math.abs(side ? gyroY : gyroX); }
            @Override public float shake() { return shake; }
            @Override public void toast(String s) { ProCameraActivity.this.toast(s); }
            @Override public void say(String s) { ProCameraActivity.this.say(s, false); }
            @Override public void beep() { if (beep != null) try { beep.startTone(ToneGenerator.TONE_PROP_BEEP, 120); } catch (Exception ignored) {} }
            @Override public void count(int n) { marks.count = n; marks.invalidate(); }
            @Override public void video(boolean on) { if (!cam.recording) { cam.setMode(on ? ProCam.VIDEO : ProCam.PHOTO); tab(on); } }
            @Override public void record(boolean on) { if (on != cam.recording) toggleVideo(); }
            @Override public boolean recording() { return cam.recording; }
        };
    }

    // ================================================================ 📱 another phone as the remote (build 8, same Wi-Fi)

    private void toggleRemote() {
        if (remote != null) { stopRemote(); toast("📱 రిమోట్ ఆపాను"); return; }
        final LanRemote r = new LanRemote(new LanRemote.Host() {
            @Override public byte[] picture() { return remotePic; }
            @Override public String act(String a) {
                ui.post(() -> {
                    if (!resumed) return;
                    switch (a) {
                        case "shot": press(); break;
                        case "timer": if (cam.mode() == ProCam.PHOTO && countdown == 0 && !special.on()) startCountdown(3); break;
                        case "rec": if (special.on()) break; if (cam.mode() != ProCam.VIDEO) { cam.setMode(ProCam.VIDEO); tab(true); ui.postDelayed(ProCameraActivity.this::toggleVideo, 900); } else toggleVideo(); break;
                        case "zin": setZoom(cam.total() * 1.4f); break;
                        case "zout": setZoom(cam.total() / 1.4f); break;
                        default: break;
                    }
                });
                return a.equals("shot") ? "📸 సరే" : a.equals("timer") ? "⏱️ 3 సెకన్లు" : a.equals("rec") ? (cam.recording ? "⏹️ ఆపుతున్నాను" : "🎬 వీడియో") : "🔍 జూమ్";
            }
        });
        new Thread(() -> {
            String addr = null;
            try { addr = r.start(); } catch (Exception ignored) {}
            final String fa = addr;
            ui.post(() -> {
                if (destroyed || !resumed) { r.stop(); return; }
                if (fa == null) { r.stop(); say("📱 ఫోన్ Wi-Fi లో లేదు: రెండు ఫోన్లు ఒకే Wi-Fi లో (లేదా ఈ ఫోన్ హాట్‌స్పాట్‌లో) ఉండాలి", true); return; }
                remote = r;
                remoteChip.setText("📱 రిమోట్ ఆన్ · అడ్రస్ / ఆపు");
                remoteChip.setVisibility(View.VISIBLE);
                ui.post(remoteTick);
                remoteInfo();
            });
        }, "jarvis-remote-start").start();
    }

    private void stopRemote() {
        LanRemote r = remote;
        remote = null;
        remotePic = null;
        ui.removeCallbacks(remoteTick);
        if (r != null) new Thread(r::stop, "jarvis-remote-stop").start();
        if (remoteChip != null) remoteChip.setVisibility(View.GONE);
    }

    private void remoteInfo() {
        LanRemote r = remote;
        if (r == null) return;
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(18), dp(10), dp(18), dp(4));
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        Bitmap qr = QrPair.bitmap(r.address(), 560);
        if (qr != null) { ImageView iv = new ImageView(this); iv.setImageBitmap(qr); v.addView(iv, new LinearLayout.LayoutParams(dp(220), dp(220))); }
        TextView t = Ui.text(this, "రెండో ఫోన్ / టాబ్లెట్ కెమెరాతో ఈ QR స్కాన్ చేయండి, లేదా దాని బ్రౌజర్‌లో టైప్ చేయండి:\n\n" + r.address()
                + "\n\nరెండూ ఒకే Wi-Fi లో (లేదా ఈ ఫోన్ హాట్‌స్పాట్‌లో) ఉండాలి. అక్కడ లైవ్ బొమ్మ + 📸 ⏱️ 🎬 ➖ ➕ బటన్లు.\n"
                + "🔒 ఈ అడ్రస్‌లోని తాళం (k=…) ఈ స్క్రీన్‌లో మాత్రమే; కెమెరా మూసినా / ఆపినా రిమోట్ ఆగిపోతుంది.", 13.5f, Color.WHITE);
        t.setPadding(0, dp(10), 0, 0);
        t.setTextIsSelectable(true);
        v.addView(t);
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("📱 వేరే ఫోన్ రిమోట్").setView(v)
                .setPositiveButton("సరే", null).setNegativeButton("⏹️ రిమోట్ ఆపు", (d, w) -> { stopRemote(); toast("📱 రిమోట్ ఆపాను"); }).show();
    }

    private final Runnable remoteTick = new Runnable() {
        @Override public void run() {
            if (remote == null || !resumed) return;
            ui.postDelayed(this, 180);
            if (!cam.open() || tex.getWidth() == 0) return;
            Bitmap b = grab(640);
            if (b == null) return;
            remoteEnc.execute(() -> {
                try {
                    java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(40_000);
                    b.compress(Bitmap.CompressFormat.JPEG, 70, o);
                    remotePic = o.toByteArray();
                } catch (Exception ignored) {
                } finally { b.recycle(); }
            });
        }
    };

    private WorkshopVoice.Owner owner() {
        return new WorkshopVoice.Owner() {
            @Override public Activity screen() { return ProCameraActivity.this; }
            @Override public boolean take(String words) { return heard(words); }
            @Override public void line(String text) { if (text != null && !text.isEmpty()) { tipView.setText(text); tipView.setVisibility(View.VISIBLE); ui.removeCallbacks(hideTip); ui.postDelayed(hideTip, 4000); } }
            @Override public void mic(int state) { micBtn.setText(state == WorkshopVoice.LISTENING ? "👂" : "🎙️"); }
            @Override public boolean front() { return resumed && !destroyed; }
            @Override public boolean waitWords(String words) { return false; }
        };
    }

    /** ₹0 camera words: true = done here; false = the brain answers. */
    private boolean heard(String said) {
        String w = said == null ? "" : said.toLowerCase(Locale.ROOT).replaceAll("[.,!?।]", " ").trim();
        if (w.isEmpty()) return true;
        if (smart.heard(w)) return true;
        if (w.contains("ఎందుకు") || w.contains("why")) { explain(); return true; }
        if (has(w, "వీడియో", "video") && has(w, "మొదలు", "స్టార్ట్", "start", "తీయి", "రికార్డ్", "record")) {
            if (cam.mode() != ProCam.VIDEO) { cam.setMode(ProCam.VIDEO); tab(true); ui.postDelayed(this::toggleVideo, 900); } else if (!cam.recording) toggleVideo();
            return true;
        }
        if (cam.recording && has(w, "ఆపు", "stop", "ఆపేయి")) { toggleVideo(); return true; }
        if (has(w, "సెల్ఫీ", "selfie", "ముందు కెమెరా", "front camera")) { if (!cam.isFront()) { cam.switchFacing(); zoomButtons(); } return true; }
        if (has(w, "వెనక కెమెరా", "back camera")) { if (cam.isFront()) { cam.switchFacing(); zoomButtons(); } return true; }
        w = w.replace("వంద", "100").replace("యాభై", "50").replace("ముప్పై", "30").replace("ఇరవై", "20").replace("పదిహేను", "15").replace("పది", "10")
                .replace("ఐదు", "5").replace("మూడు", "3").replace("రెండు", "2").replace("ఒకటి", "1");
        java.util.regex.Matcher z = java.util.regex.Pattern.compile("(\\d+(?:\\.\\d)?)\\s*(?:x|×|ఎక్స్|జూమ్)").matcher(w);
        if (has(w, "జూమ్", "zoom") || z.find()) {
            java.util.regex.Matcher n = java.util.regex.Pattern.compile("(\\d+(?:\\.\\d)?)").matcher(w);
            if (n.find()) { setZoom(Float.parseFloat(n.group(1))); return true; }
        }
        if (has(w, "టైమర్", "timer")) {
            java.util.regex.Matcher n = java.util.regex.Pattern.compile("(\\d+)").matcher(w);
            startCountdown(n.find() ? Math.max(1, Math.min(10, Integer.parseInt(n.group(1)))) : 3);
            return true;
        }
        if (has(w, "నైట్", "night")) { if (cam.power.caps.ext[ProShot.EXT_NIGHT]) pickExt(ProShot.EXT_NIGHT); else toast("Samsung నైట్ ఈ ఫోన్ వేరే యాప్‌లకి ఇవ్వడం లేదు; రాత్రి నేనే 4 ఫోటోలు కలుపుతాను"); return true; }
        if (has(w, "ఫ్లాష్", "flash")) { cam.flashMode = has(w, "ఆఫ్", "off") ? 0 : has(w, "ఆటో", "auto") ? 1 : 2; cam.apply(); return true; }
        boolean shot = has(w, "క్లిక్", "click", "షూట్", "shoot", "take photo", "take a photo")
                || has(w, "ఫోటో", "photo", "పిక్") && has(w, "తీయి", "తీయ్", "తియ్", "తీసుకో", "తీ ", "take")
                || w.equals("ఫోటో") || w.equals("తీయి") || w.equals("photo");
        if (shot) {
            if (cam.mode() != ProCam.PHOTO) { cam.setMode(ProCam.PHOTO); tab(false); ui.postDelayed(this::press, 900); } else press();
            return true;
        }
        return false;
    }

    private static boolean has(String w, String... any) {
        for (String a : any) if (w.contains(a)) return true;
        return false;
    }

    // ================================================================ small things

    private void say(String text, boolean also) {
        toast(text);
        if (!cam.recording && p.sp.getBoolean(K_SPEAK, true)) Announcer.say(this, text);
    }

    private void toast(String s) {
        tipView.setText(s);
        tipView.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideTip);
        ui.postDelayed(hideTip, 3500);
    }

    // ================================================================ the marks over the picture

    /** Grid, level line, face boxes, histogram, zebra, peaking, the coach's arrow, the countdown, the zoom while pinching. */
    private final class Marks extends View {
        final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        volatile ProShot.Look look;
        volatile boolean[] peak;
        int peakW, peakH, arrow, count;
        float audio;
        String camLine, zoomText;
        private float ringX = -1, ringY;
        private long ringAt, blinkAt;

        Marks(Context c) {
            super(c);
            line.setStyle(Paint.Style.STROKE);
            txt.setColor(Color.WHITE);
            txt.setTextAlign(Paint.Align.CENTER);
        }

        void ring(float x, float y) { ringX = x; ringY = y; ringAt = System.currentTimeMillis(); invalidate(); }

        void blink() { blinkAt = System.currentTimeMillis(); invalidate(); }

        @Override protected void onDraw(Canvas c) {
            int W = getWidth(), H = getHeight();
            long now = System.currentTimeMillis();
            if (set.grid) {
                line.setColor(0x55FFFFFF);
                line.setStrokeWidth(dp(1));
                for (int i = 1; i < 3; i++) { c.drawLine(W * i / 3f, 0, W * i / 3f, H, line); c.drawLine(0, H * i / 3f, W, H * i / 3f, line); }
            }
            ProShot.Look k = look;
            if (set.level && !flat) {
                float r = roll - Math.round(roll / 90f) * 90f;
                boolean lvl = Math.abs(r) < 1.0f;
                line.setColor(lvl ? 0xFF6BE3A4 : 0xFFF2B24C);
                line.setStrokeWidth(dp(2));
                c.save();
                c.rotate(-r, W / 2f, H / 2f);
                c.drawLine(W / 2f - dp(70), H / 2f, W / 2f - dp(18), H / 2f, line);
                c.drawLine(W / 2f + dp(18), H / 2f, W / 2f + dp(70), H / 2f, line);
                c.restore();
            }
            if (k != null) {
                line.setStrokeWidth(dp(1.5f));
                for (ProShot.Face f : k.faces) {
                    line.setColor(f.eyes >= 0 && f.eyes < 0.25f ? 0xCCFF6B5E : 0xCC74E4FF);
                    float l = f.l * W, t = f.t * H, r = f.r * W, b = f.b * H, d = Math.min(r - l, b - t) * 0.25f;
                    c.drawLine(l, t, l + d, t, line); c.drawLine(l, t, l, t + d, line);
                    c.drawLine(r, t, r - d, t, line); c.drawLine(r, t, r, t + d, line);
                    c.drawLine(l, b, l + d, b, line); c.drawLine(l, b, l, b - d, line);
                    c.drawLine(r, b, r - d, b, line); c.drawLine(r, b, r, b - d, line);
                }
                if (set.zebra && k.tiny != null) {
                    boolean[] z = ProShot.zebra(k.tiny, 245);
                    fill.setColor(0x88FF3B30);
                    float cw = W / (float) ProShot.Look.LW, ch = H / (float) ProShot.Look.LH;
                    for (int i = 0; i < z.length; i++) if (z[i]) {
                        int x = i % ProShot.Look.LW, y = i / ProShot.Look.LW;
                        if (((x + y) & 1) == 0) c.drawRect(x * cw, y * ch, (x + 1) * cw, (y + 1) * ch, fill);
                    }
                }
                if (set.hist && k.tiny != null) {
                    int[] h = ProShot.histogram(k.tiny);
                    int max = 1;
                    for (int v : h) max = Math.max(max, v);
                    float x0 = dp(12), y0 = H - dp(300), w = dp(128), hh = dp(48);
                    fill.setColor(0x88000000);
                    c.drawRect(x0, y0, x0 + w, y0 + hh, fill);
                    fill.setColor(0xCCFFFFFF);
                    for (int i = 0; i < 64; i++) { float bh = hh * h[i] / max; c.drawRect(x0 + i * w / 64f, y0 + hh - bh, x0 + (i + 1) * w / 64f, y0 + hh, fill); }
                }
            }
            boolean[] pk = peak;
            if (pk != null && peakW > 0 && set.peaking && set.mode == ProShot.MODE_MANUAL) {
                fill.setColor(0xDD22D3EE);
                float cw = W / (float) peakW, ch = H / (float) peakH;
                for (int i = 0; i < pk.length; i++) if (pk[i]) { int x = i % peakW, y = i / peakW; c.drawRect(x * cw, y * ch, x * cw + cw * 0.7f, y * ch + ch * 0.7f, fill); }
            }
            if (arrow != ProShot.ARROW_NONE) drawArrow(c, W, H);
            if (count > 0) {
                txt.setTextSize(dp(120));
                txt.setColor(0xEEFFFFFF);
                c.drawText(String.valueOf(count), W / 2f, H / 2f + dp(40), txt);
            }
            if (zoomText != null) {
                txt.setTextSize(dp(28));
                txt.setColor(Color.WHITE);
                c.drawText(zoomText, W / 2f, H / 2f - dp(120), txt);
            }
            if (ringX >= 0 && now - ringAt < 900) {
                line.setColor(0xFFF2B24C);
                line.setStrokeWidth(dp(2));
                c.drawCircle(ringX, ringY, dp(34) * (1.2f - (now - ringAt) / 900f * 0.3f), line);
                postInvalidateDelayed(40);
            }
            if (now - blinkAt < 140) { fill.setColor(0x99000000); c.drawRect(0, 0, W, H, fill); postInvalidateDelayed(40); }
            if (smart != null) smart.draw(c, W, H);
        }

        private void drawArrow(Canvas c, int W, int H) {
            fill.setColor(0xCCF2B24C);
            float cx = W / 2f, cy = H / 2f, s = dp(34);
            Path p = new Path();
            switch (arrow) {
                case ProShot.ARROW_UP: p.moveTo(cx, cy - 3 * s); p.lineTo(cx - s, cy - 1.6f * s); p.lineTo(cx + s, cy - 1.6f * s); break;
                case ProShot.ARROW_DOWN: p.moveTo(cx, cy + 3 * s); p.lineTo(cx - s, cy + 1.6f * s); p.lineTo(cx + s, cy + 1.6f * s); break;
                case ProShot.ARROW_LEFT: p.moveTo(dp(16), cy); p.lineTo(dp(16) + 1.4f * s, cy - s); p.lineTo(dp(16) + 1.4f * s, cy + s); break;
                case ProShot.ARROW_RIGHT: p.moveTo(W - dp(16), cy); p.lineTo(W - dp(16) - 1.4f * s, cy - s); p.lineTo(W - dp(16) - 1.4f * s, cy + s); break;
                default: { // turn: a curved arrow
                    line.setColor(0xCCF2B24C);
                    line.setStrokeWidth(dp(5));
                    RectF o = new RectF(cx - 2 * s, cy - 2 * s, cx + 2 * s, cy + 2 * s);
                    boolean left = arrow == ProShot.TURN_LEFT;
                    c.drawArc(o, left ? 200 : -20, left ? -60 : 60, false, line);
                    float a = (float) Math.toRadians(left ? 140 : 40);
                    float ex = cx + 2 * s * (float) Math.cos(a), ey = cy - 2 * s * (float) Math.sin(a);
                    p.moveTo(ex, ey - 0.5f * s); p.lineTo(ex + (left ? -0.6f : 0.6f) * s, ey + 0.2f * s); p.lineTo(ex + (left ? 0.5f : -0.5f) * s, ey + 0.4f * s);
                }
            }
            p.close();
            c.drawPath(p, fill);
        }
    }
}
