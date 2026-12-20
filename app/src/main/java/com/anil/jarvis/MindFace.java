package com.anil.jarvis;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.ImageFormat;
import android.graphics.PointF;
import android.graphics.Rect;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.AudioManager;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Size;
import android.view.KeyEvent;
import android.view.Surface;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.face.Face;
import com.google.mlkit.vision.face.FaceContour;
import com.google.mlkit.vision.face.FaceDetection;
import com.google.mlkit.vision.face.FaceDetector;
import com.google.mlkit.vision.face.FaceDetectorOptions;

import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Collections;
import java.util.List;

/**
 * 🧠 S29 / S30 / S32: while Anil uses the phone, about once a minute the front camera looks at his face for two seconds,
 * on the phone only (Google's ML Kit; nothing saved, nothing sent, no AI): eyes heavy or closing, yawns, the phone very
 * close, a dark room late at night. Tired → a soft card (night mode / a 20-minute nap / an eye break, by the hour and his
 * duty); asleep while a video plays (his switch) → the video paused, then the screen locked. Android's green camera dot and
 * this service's notification always show. A camera service may only be started while Jarvis is on screen (Android's
 * rule): Settings / opening Jarvis start it; it pauses itself with the screen off, in calls, or when another app has the camera.
 */
public class MindFace extends Service {
    static volatile boolean running;
    static volatile String status = "";
    private static final int NOTE = 51_990;
    private static final String STOP = "com.anil.jarvis.MIND_FACE_STOP";

    private HandlerThread thread;
    private Handler h;
    private volatile boolean alive, frontFree = true;
    private String frontId;
    private CameraManager.AvailabilityCallback avail;
    private FaceDetector detector;

    // rolling state
    private long lastTipAt, lastNearAt, lastDarkDay, sleepWatchSince;
    private int heavyRun, nearRun, darkRun, closedRun;
    private final java.util.ArrayDeque<Long> closedTimes = new java.util.ArrayDeque<>(), yawnTimes = new java.util.ArrayDeque<>();
    private boolean pausedVideo;

    static boolean wanted(Context c) {
        return Mind.on(c) && (Mind.is(c, "face") || Mind.is(c, "sleepvid") || Mind.is(c, "near"));
    }

    /** Started / stopped to match his switches (call while Jarvis is on screen: Android allows a camera service only then). */
    static void refresh(Context c) {
        if (wanted(c)) {
            if (running) return;
            try { c.startForegroundService(new Intent(c, MindFace.class)); }
            catch (Exception e) { status = "Jarvis తెరిచినప్పుడు మొదలవుతుంది (Android నియమం)"; }
        } else stop(c);
    }

    static void stop(Context c) { try { c.stopService(new Intent(c, MindFace.class)); } catch (Exception ignored) {} }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && STOP.equals(i.getAction())) {
            Mind.set(this, "face", false);
            Mind.set(this, "sleepvid", false);
            Mind.set(this, "near", false);
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("jarvis_mind_face", "Jarvis ముఖం చూసి అలసట", NotificationManager.IMPORTANCE_MIN));
            PendingIntent stop = PendingIntent.getService(this, 51_991, new Intent(this, MindFace.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
            Notification n = new Notification.Builder(this, "jarvis_mind_face").setSmallIcon(android.R.drawable.ic_menu_view)
                    .setContentTitle("😴 Jarvis మీ అలసట గమనిస్తోంది")
                    .setContentText("ఫోన్ వాడేటప్పుడు నిమిషానికి ఒకసారి, ఫోన్‌లోనే · ఏదీ సేవ్ చేయదు, పంపదు")
                    .addAction(new Notification.Action.Builder(null, "⏹ ఆపు", stop).build()).setOngoing(true).build();
            if (android.os.Build.VERSION.SDK_INT >= 30) startForeground(NOTE, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA);
            else startForeground(NOTE, n);
        } catch (Exception e) {
            status = "Jarvis తెరిచినప్పుడు మొదలవుతుంది (Android నియమం)";
            stopSelf();
            return START_NOT_STICKY;
        }
        if (alive) return START_NOT_STICKY;
        alive = true;
        running = true;
        status = "😴 గమనిస్తోంది";
        thread = new HandlerThread("jarvis-mind-face");
        thread.start();
        h = new Handler(thread.getLooper());
        try {
            detector = FaceDetection.getClient(new FaceDetectorOptions.Builder()
                    .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                    .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
                    .setContourMode(FaceDetectorOptions.CONTOUR_MODE_ALL)
                    .setMinFaceSize(0.2f).build());
        } catch (Throwable t) {
            status = "ముఖాలు చూసే Google మోడల్ పనిచేయడం లేదు";
            stopSelf();
            return START_NOT_STICKY;
        }
        CameraManager cm = getSystemService(CameraManager.class);
        try {
            for (String cid : cm.getCameraIdList()) {
                Integer f = cm.getCameraCharacteristics(cid).get(CameraCharacteristics.LENS_FACING);
                if (f != null && f == CameraCharacteristics.LENS_FACING_FRONT) { frontId = cid; break; }
            }
            avail = new CameraManager.AvailabilityCallback() {
                @Override public void onCameraAvailable(String cid) { if (cid.equals(frontId)) frontFree = true; }
                @Override public void onCameraUnavailable(String cid) { if (cid.equals(frontId) && !looking) frontFree = false; }
            };
            cm.registerAvailabilityCallback(avail, h);
        } catch (Exception ignored) {}
        h.postDelayed(this::loop, 20_000);
        return START_NOT_STICKY;
    }

    private volatile boolean looking;

    private void loop() {
        if (!alive) return;
        long next = 60_000;
        try {
            if (!wanted(this)) { stopSelf(); return; }
            boolean faceToday = Mind.is(this, "face") && !MindStore.today().equals(new Prefs(this).sp.getString("mind_face_off_day", ""));
            if (!faceToday && !Mind.is(this, "sleepvid") && !Mind.is(this, "near")) { status = "⏸ ఇవాళ వద్దన్నారు"; }
            else if (readyToLook()) {
                look();
                next = sleepWatchSince > 0 ? 20_000 : 60_000;
            }
        } catch (Throwable ignored) {}
        if (alive) h.postDelayed(this::loop, next);
    }

    private boolean readyToLook() {
        android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (pm == null || !pm.isInteractive() || (km != null && km.isKeyguardLocked())) { status = "⏸ స్క్రీన్ ఆఫ్ / లాక్"; return false; }
        if (frontId == null || !frontFree) { status = "⏸ కెమెరా వేరే యాప్ దగ్గర ఉంది"; return false; }
        if (CallControl.busyWithCall() || CarBox.on(this) || CarEyes.running) { status = "⏸ కాల్ / కారు"; return false; }
        if (Mind.saving(this)) { status = "⏸ బ్యాటరీ తక్కువ"; return false; }
        return true;
    }

    // ---------------------------------------------------------------- one look: ~2 s of the front camera

    private CameraDevice cam;
    private CameraCaptureSession session;
    private ImageReader reader;
    private int frames, closedFrames, faceFrames, heavyFrames;
    private float maxMouth, maxWidth;
    private long lumaSum;
    private int lumaN;
    private boolean busy;

    private void look() throws Exception {
        CameraManager cm = getSystemService(CameraManager.class);
        CameraCharacteristics ch = cm.getCameraCharacteristics(frontId);
        StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        if (map == null) return;
        Size size = pick(map.getOutputSizes(ImageFormat.YUV_420_888));
        Integer so = ch.get(CameraCharacteristics.SENSOR_ORIENTATION);
        final int rot = ((so == null ? 270 : so) + displayDeg()) % 360;
        frames = closedFrames = faceFrames = heavyFrames = 0;
        maxMouth = maxWidth = 0;
        lumaSum = 0;
        lumaN = 0;
        looking = true;
        reader = ImageReader.newInstance(size.getWidth(), size.getHeight(), ImageFormat.YUV_420_888, 2);
        reader.setOnImageAvailableListener(r -> onImage(r, rot), h);
        cm.openCamera(frontId, new CameraDevice.StateCallback() {
            @Override public void onOpened(CameraDevice c) {
                cam = c;
                try {
                    final CaptureRequest.Builder rb = c.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                    rb.addTarget(reader.getSurface());
                    c.createCaptureSession(Collections.singletonList(reader.getSurface()), new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession s) {
                            session = s;
                            try { s.setRepeatingRequest(rb.build(), null, h); } catch (Exception e) { close(); }
                        }
                        @Override public void onConfigureFailed(CameraCaptureSession s) { close(); }
                    }, h);
                } catch (Exception e) { close(); }
            }
            @Override public void onDisconnected(CameraDevice c) { c.close(); cam = null; close(); }
            @Override public void onError(CameraDevice c, int e) { c.close(); cam = null; close(); }
        }, h);
        h.postDelayed(this::finishLook, 2600);
    }

    private long lastFrameAt;

    private void onImage(ImageReader r, int rot) {
        Image img;
        try { img = r.acquireLatestImage(); } catch (Exception e) { return; }
        if (img == null) return;
        long now = SystemClock.elapsedRealtime();
        if (busy || frames >= 6 || now - lastFrameAt < 300 || detector == null) { img.close(); return; }
        lastFrameAt = now;
        busy = true;
        frames++;
        try { lumaSum += luma(img); lumaN++; } catch (Exception ignored) {}
        final int fw = rot % 180 == 0 ? img.getWidth() : img.getHeight();
        InputImage in;
        try { in = InputImage.fromMediaImage(img, rot); } catch (Exception e) { img.close(); busy = false; return; }
        final Image keep = img;
        detector.process(in).addOnSuccessListener(faces -> {
            keep.close();
            try { onFaces(faces, fw); } catch (Throwable ignored) {}
            busy = false;
        }).addOnFailureListener(e -> { keep.close(); busy = false; });
    }

    private void onFaces(List<Face> faces, int frameW) {
        Face best = null;
        float area = 0;
        for (Face f : faces) { Rect b = f.getBoundingBox(); float a = (float) b.width() * b.height(); if (a > area) { area = a; best = f; } }
        if (best == null) return;
        faceFrames++;
        Rect b = best.getBoundingBox();
        maxWidth = Math.max(maxWidth, b.width() / (float) Math.max(1, frameW));
        Float l = best.getLeftEyeOpenProbability(), r = best.getRightEyeOpenProbability();
        if (l != null && r != null) {
            float e = (l + r) / 2f;
            if (e < 0.3f) closedFrames++;
            else if (e < 0.6f) heavyFrames++;
        }
        float m = mouthOpen(best.getContour(FaceContour.UPPER_LIP_BOTTOM), best.getContour(FaceContour.LOWER_LIP_TOP), b.height());
        maxMouth = Math.max(maxMouth, m);
    }

    /** The gap between the lips, as a share of the face's height (a yawn ≈ 0.12+). */
    static float mouthOpen(FaceContour up, FaceContour low, int faceH) {
        if (up == null || low == null || faceH <= 0) return 0;
        List<PointF> a = up.getPoints(), b = low.getPoints();
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return 0;
        float ya = 0, yb = 0;
        for (PointF p : a) ya += p.y;
        for (PointF p : b) yb += p.y;
        return Math.max(0, (yb / b.size() - ya / a.size()) / faceH);
    }

    private void finishLook() {
        close();
        looking = false;
        if (faceFrames == 0) { status = "🙂 ముఖం కనబడలేదు"; closedRun = 0; return; }
        long now = System.currentTimeMillis();
        boolean closed = closedFrames * 2 >= faceFrames, heavy = !closed && (heavyFrames + closedFrames) * 2 >= faceFrames, yawn = maxMouth >= 0.12f;
        status = (closed ? "😑 కళ్ళు మూసుకున్నాయి" : heavy ? "😪 కళ్ళు బరువుగా" : "👁️ బాగానే ఉన్నారు") + (yawn ? " · ఆవలింత" : "");
        trim(closedTimes, now, 10 * 60_000L);
        trim(yawnTimes, now, 15 * 60_000L);
        if (closed) closedTimes.add(now);
        if (yawn) yawnTimes.add(now);
        heavyRun = heavy || closed ? heavyRun + 1 : 0;
        // S30: asleep while a video plays
        if (Mind.is(this, "sleepvid")) {
            AudioManager am = getSystemService(AudioManager.class);
            boolean playing = am != null && am.isMusicActive();
            if (closed && playing) {
                if (sleepWatchSince == 0) sleepWatchSince = now;
                closedRun++;
                if (!pausedVideo && now - sleepWatchSince >= 100_000L && closedRun >= 4) {
                    pausedVideo = true;
                    try {
                        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE));
                        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE));
                    } catch (Exception ignored) {}
                    local("💤 మీరు నిద్రపోయినట్టున్నారు: వీడియో ఆపాను. ఇంకా కళ్ళు మూసే ఉంటే స్క్రీన్ ఆఫ్ చేస్తాను.", "వీడియో నడుస్తుండగా 2 నిమిషాలు కళ్ళు మూసుకుని ఉన్నారు", "none", "normal");
                }
            } else if (pausedVideo && closed) {
                JarvisAccessibility.lockScreen();
                pausedVideo = false;
                sleepWatchSince = 0;
                closedRun = 0;
            } else if (!closed) { sleepWatchSince = 0; closedRun = 0; pausedVideo = false; }
        }
        boolean faceOn = Mind.is(this, "face") && !MindStore.today().equals(new Prefs(this).sp.getString("mind_face_off_day", ""));
        // S29: tired
        if (faceOn && now - lastTipAt > 40 * 60_000L && (closedTimes.size() >= 2 || yawnTimes.size() >= 2 || heavyRun >= 3)) {
            lastTipAt = now;
            heavyRun = 0;
            closedTimes.clear();
            yawnTimes.clear();
            String key = "mind_face_tired_" + MindStore.today();
            Prefs p = new Prefs(this);
            p.sp.edit().putInt(key, p.sp.getInt(key, 0) + 1).apply();
            String[] t = tiredText(this, LocalTime.now().getHour());
            local(t[0], t[1], t[2], "important");
        }
        // S32: too close / a dark room late
        if (Mind.is(this, "near")) {
            nearRun = maxWidth >= 0.62f ? nearRun + 1 : 0;
            if (nearRun >= 3 && now - lastNearAt > 2 * 3_600_000L) {
                lastNearAt = now;
                nearRun = 0;
                local("ఫోన్ కళ్ళకి చాలా దగ్గరగా ఉంది. కొంచెం దూరంగా (ఒక అడుగు) పట్టుకోండి, కళ్ళకి మంచిది.", "కొన్ని నిమిషాలుగా ఫోన్ ముఖానికి చాలా దగ్గరగా ఉంది", "none", "normal");
            }
            int hr = LocalTime.now().getHour();
            long avg = lumaN == 0 ? 255 : lumaSum / lumaN;
            darkRun = avg < 35 && (hr >= 22 || hr < 5) ? darkRun + 1 : 0;
            long day = LocalDate.now().toEpochDay();
            if (darkRun >= 2 && lastDarkDay != day) {
                lastDarkDay = day;
                darkRun = 0;
                local("చీకట్లో ఫోన్ చూస్తున్నారు. లైట్ వేసుకోండి, లేదా ఇక పడుకుంటే మంచిది.", "రాత్రి ఆలస్యం, గది చాలా చీకటిగా ఉంది", "night_mode", "normal");
            }
        }
    }

    /** {say, why, action} for a tired look, by the hour and his duty. Pure apart from the roster. */
    static String[] tiredText(Context c, int hour) {
        boolean dutyTomorrow = false, dutyToday = false;
        try {
            Duty.Roster r = Duty.load(c);
            if (Duty.ready(r)) { dutyTomorrow = r.isOn(Duty.ME, LocalDate.now().plusDays(1)); dutyToday = r.isOn(Duty.ME, LocalDate.now()); }
        } catch (Throwable ignored) {}
        return tiredText(hour, dutyToday, dutyTomorrow);
    }

    static String[] tiredText(int hour, boolean dutyToday, boolean dutyTomorrow) {
        if (hour >= 21 || hour < 4)
            return new String[]{dutyTomorrow ? "కళ్ళు బరువెక్కుతున్నాయి. రేపు డ్యూటీ ఉంది, ఇప్పుడు పడుకుంటే బాగా నిద్ర వస్తుంది. నైట్ మోడ్ పెట్టనా?"
                    : "కళ్ళు బరువెక్కుతున్నాయి. ఇక పడుకుంటే బాగుంటుంది. నైట్ మోడ్ పెట్టనా?",
                    "రాత్రి ఆలస్యం, ముందు కెమెరాలో ఆవలింతలు / కళ్ళు మూసుకోవడం కనిపించాయి", "night_mode"};
        if (hour >= 12 && hour < 17 && !dutyToday)
            return new String[]{"కొంచెం అలసటగా కనిపిస్తున్నారు. 20 నిమిషాలు కునుకు తీస్తారా? అలారం పెడతాను.",
                    "మధ్యాహ్నం, ముందు కెమెరాలో అలసట కనిపించింది", "nap20"};
        return new String[]{"కళ్ళు అలసిపోయినట్టున్నాయి. 20 సెకన్లు దూరంగా చూసి, కాసేపు ఫోన్ పక్కన పెట్టండి.",
                "ముందు కెమెరాలో కళ్ళు బరువుగా కనిపించాయి", "faceoff"};
    }

    private void local(String say, String why, String act, String level) {
        try {
            JSONObject t = new JSONObject().put("say", say).put("why", why).put("kind", "tip").put("level", level)
                    .put("private", true).put("topic", "tired eyes").put("action", act).put("slot", "face");
            if (MindStore.tipsToday(this) < Mind.maxDay(this) + 3) MindSpeak.give(this, t);
        } catch (Exception ignored) {}
    }

    private static void trim(java.util.ArrayDeque<Long> q, long now, long keep) { while (!q.isEmpty() && now - q.peekFirst() > keep) q.pollFirst(); }

    private void close() {
        try { if (session != null) session.close(); } catch (Exception ignored) {}
        try { if (cam != null) cam.close(); } catch (Exception ignored) {}
        try { if (reader != null) reader.close(); } catch (Exception ignored) {}
        session = null;
        cam = null;
        reader = null;
    }

    private static long luma(Image img) {
        Image.Plane yp = img.getPlanes()[0];
        ByteBuffer yb = yp.getBuffer();
        int row = yp.getRowStride(), pix = yp.getPixelStride(), W = img.getWidth(), H = img.getHeight();
        long s = 0;
        int n = 0;
        for (int y = 0; y < H; y += H / 12 + 1) for (int x = 0; x < W; x += W / 12 + 1) { s += yb.get(y * row + x * pix) & 0xFF; n++; }
        return n == 0 ? 255 : s / n;
    }

    private int displayDeg() {
        try {
            android.hardware.display.DisplayManager dm = getSystemService(android.hardware.display.DisplayManager.class);
            switch (dm.getDisplay(android.view.Display.DEFAULT_DISPLAY).getRotation()) {
                case Surface.ROTATION_90: return 90;
                case Surface.ROTATION_180: return 180;
                case Surface.ROTATION_270: return 270;
                default: return 0;
            }
        } catch (Exception e) {
            return 0;
        }
    }

    private static Size pick(Size[] sizes) {
        Size best = null;
        if (sizes == null) return new Size(640, 480);
        for (Size z : sizes) {
            int w = Math.max(z.getWidth(), z.getHeight()), hh = Math.min(z.getWidth(), z.getHeight());
            if (w == 640 && hh == 480) return z;
            if (w < 480 || w > 1280) continue;
            if (best == null || w * hh < best.getWidth() * best.getHeight()) best = z;
        }
        return best != null ? best : sizes[0];
    }

    @Override public void onDestroy() {
        alive = false;
        running = false;
        status = "";
        try { close(); } catch (Exception ignored) {}
        try { if (avail != null) getSystemService(CameraManager.class).unregisterAvailabilityCallback(avail); } catch (Exception ignored) {}
        try { if (detector != null) detector.close(); } catch (Exception ignored) {}
        if (thread != null) thread.quitSafely();
        super.onDestroy();
    }
}
