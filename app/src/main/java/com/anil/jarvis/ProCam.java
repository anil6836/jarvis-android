package com.anil.jarvis;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.graphics.YuvImage;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.DngCreator;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.MeteringRectangle;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.AudioDeviceInfo;
import android.media.ExifInterface;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Range;
import android.util.Rational;
import android.util.Size;
import android.view.Surface;
import android.view.TextureView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 📷 The Jarvis pro camera's engine (build 1, 4 Dec 2026): Camera2 on the back camera Android calls the main one (on
 * Samsung it changes lenses by itself with the zoom) or the front one. Full-size photos (JPEG 95, RAW DNG beside it when
 * the phone allows), 🛟 safety shots (darker / normal / brighter, the best kept), a burst for moving things (the sharpest
 * kept), Samsung's own Night / HDR / Bokeh / Auto / face modes (Camera2 extensions, photos only) and, where the phone
 * does not give those, our own many-frames-into-one (ProMerge). Video with MediaRecorder: 4K / 1080p, 30 / 60, the
 * phone's steadying, 50 Hz anti-flicker, 10-bit HDR when allowed, his chosen mic. Manual ISO / shutter / focus / white
 * balance / EV, or the 🤖 plan (ProShot). Everything is saved in DCIM/Jarvis (Gallery); nothing leaves the phone.
 */
final class ProCam {
    interface Listener {
        /** (main) The camera is showing (or why not). */
        void onOpen(boolean ok, String problem);
        /** (main, ~4 a second) What the camera itself chose: ISO, exposure, focus (diopters), focus locked. */
        void onResult(int iso, long exposureNs, float focusD, boolean focused);
        /** (main) A long job ("🌙 4 ఫోటోలు కలుపుతున్నాను…"); null when done. */
        void onBusy(String text);
        /** (main) A photo / video saved in the Gallery. */
        void onSaved(Uri uri, boolean video, String note, Bitmap thumb);
        /** (main) Recording started / stopped. */
        void onRecording(boolean on);
        /** (main) Something went wrong, in his words. */
        void onProblem(String text);
    }

    static final int PHOTO = 0, VIDEO = 1;
    static final String FOLDER = "Jarvis";

    /** One press of the shutter: what kind of shot. */
    static final class Shot {
        int ext = ProShot.EXT_NONE; // Samsung's mode for this shot
        boolean mergeNight, mergeHdr; // our own many frames into one
        boolean safety;               // 🛟 three exposures, the best kept
        boolean burst;                // three quick shots, the sharpest kept
        boolean raw;                  // RAW (DNG) beside the JPEG
        float digital = 1f;           // 🔍 Jarvis zoom: the middle 1/digital made full size (4 frames added first)
        String note = "";
    }

    /** One video's choices. */
    static final class VideoCfg {
        int w = 1920, h = 1080, fps = 30;
        boolean hdr, hevc;
        AudioDeviceInfo mic;
    }

    private final Context ctx;
    private final Listener listener;
    private final TextureView tex;
    private final CameraManager cm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    final ProCaps power;

    private HandlerThread thread;
    private Handler bg;
    private volatile CameraDevice dev;
    private volatile CameraCaptureSession ses;
    private volatile Object extSes; // CameraExtensionSession (Android 12+)
    private volatile CaptureRequest.Builder req;
    private ImageReader jpeg, raw, yuv;
    private volatile int token;
    private boolean wanted;

    // the open camera
    private String camId;
    private boolean front;
    private CameraCharacteristics ch;
    private int sensorDeg = 90;
    private Rect active;
    Size previewSize = new Size(1440, 1080);
    private Size jpegSize, rawSize, yuvSize;
    private float aeStep = 1f / 3;
    private Range<Integer> evRange = new Range<>(0, 0);
    private int maxAeRegions, maxAfRegions;
    private boolean zoomRatioApi;
    private float zoom = 1f;
    /**
     * 🔍 Jarvis zoom on top of the camera's own (build 2, 4 Dec 2026): past the most the phone gives other apps (10× on
     * his S25 Ultra) up to 100×, the middle of the picture made bigger, like the old Jarvis camera. Photos only (back
     * camera): the screen shows it bigger, a photo takes 4 frames at the camera's top zoom, adds them (less grain),
     * cuts the middle and makes it full size again. Video and RAW stay at the camera's own zoom.
     */
    private volatile float digital = 1f;
    static final float MAX_TOTAL = 100f;

    // what he set / the plan
    volatile ProShot.Settings set = new ProShot.Settings();
    volatile ProShot.Plan plan = new ProShot.Plan();
    /** The face to measure light and focus on (0..1 of the picture shown, upright); null = the whole picture. */
    volatile RectF meter;
    /** Where the visible screen is inside the camera's picture (0..1 each side; the screen cuts the picture's edges). */
    volatile float visX = 1f, visY = 1f;
    volatile int deviceDeg;
    int flashMode; // 0 off, 1 auto, 2 on
    private boolean torch;

    // the camera's own choices
    volatile int lastIso = 100;
    volatile long lastExp = 16_666_667L;
    private long lastTell;

    // the mode
    private int mode = PHOTO;
    private int sesExt = ProShot.EXT_NONE; // the extension the session runs (EXT_NONE = normal)
    private boolean mergeSession;
    /** Samsung's mode he pinned (stays on between shots); EXT_NONE = Jarvis picks per shot. */
    int pinnedExt = ProShot.EXT_NONE;

    // a shot in progress
    private volatile boolean shooting;
    private final List<byte[]> got = new ArrayList<>();
    private Image gotRaw;
    private TotalCaptureResult rawResult;
    private int want;
    private Shot shot;

    /** (build 3) Picks one of a burst (eyes open, then sharp); −1 = keep the sharpest. Runs on the camera's worker. */
    interface Picker { int pick(List<byte[]> jpgs); }
    volatile Picker picker;

    // video
    private MediaRecorder rec;
    private ParcelFileDescriptor recFd;
    private Uri recUri;
    private File recFile;
    volatile boolean recording;
    volatile long recStart;
    private VideoCfg vcfg = new VideoCfg();

    ProCam(Context c, TextureView tex, Listener l) {
        ctx = c;
        this.tex = tex;
        listener = l;
        cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
        power = ProCaps.read(c);
    }

    boolean isFront() { return front; }
    int mode() { return mode; }
    float zoom() { return zoom; }
    /** Jarvis zoom on top (1 = none). */
    float digital() { return digital; }
    /** What he sees: the camera's zoom × Jarvis zoom. */
    float total() { return zoom * digital; }
    /** The most zoom now: 100× for photos on the back camera, else the camera's own. */
    float maxTotal() { return mode == PHOTO && !front ? Math.max(power.caps.zoomMax, MAX_TOTAL) : power.caps.zoomMax; }
    int sensorDeg() { return sensorDeg; }
    boolean open() { return dev != null && (ses != null || extSes != null); }
    int sessionExt() { return sesExt; }
    boolean busy() { return shooting; }

    // ================================================================ open / close

    void start(boolean wantFront, int m) {
        wanted = true;
        front = wantFront && power.frontId != null;
        mode = m;
        if (thread == null) {
            thread = new HandlerThread("jarvis-procam");
            thread.start();
            bg = new Handler(thread.getLooper());
        }
        if (tex.isAvailable()) bg.post(this::openCamera);
    }

    /** The texture became available (the screen calls this). */
    void surfaceReady() { if (wanted && bg != null && dev == null) bg.post(this::openCamera); }

    void stop() {
        wanted = false;
        if (recording) stopVideo();
        if (bg != null) bg.post(this::closeCamera);
    }

    void release() {
        stop();
        final HandlerThread t = thread;
        thread = null;
        if (t != null && bg != null) bg.postDelayed(t::quitSafely, 2500);
        bg = null;
        work.shutdown();
    }

    void switchFacing() {
        if (power.frontId == null || recording || shooting) return;
        front = !front;
        zoom = 1f;
        digital = 1f;
        if (bg != null) bg.post(() -> { closeCamera(); openCamera(); });
    }

    void setMode(int m) {
        if (m == mode || recording || shooting) return;
        mode = m;
        if (m == VIDEO) digital = 1f; // (video stays at the camera's own zoom)
        if (bg != null) bg.post(() -> { if (dev != null) configure(m == PHOTO ? pinnedExt : ProShot.EXT_NONE, false); });
    }

    @SuppressLint("MissingPermission")
    private void openCamera() {
        if (!wanted || dev != null) return;
        if (ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) { tellOpen(false, "కెమెరా అనుమతి లేదు"); return; }
        camId = front ? power.frontId : power.backId;
        if (camId == null) { tellOpen(false, "ఈ ఫోన్‌లో కెమెరా దొరకలేదు"); return; }
        final int my = ++token;
        try {
            ch = cm.getCameraCharacteristics(camId);
            Integer so = ch.get(CameraCharacteristics.SENSOR_ORIENTATION);
            sensorDeg = so == null ? 90 : so;
            active = ch.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
            Rational st = ch.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP);
            aeStep = st == null ? 1f / 3 : st.floatValue();
            Range<Integer> er = ch.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
            evRange = er == null ? new Range<>(0, 0) : er;
            Integer ar = ch.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE), fr = ch.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF);
            maxAeRegions = ar == null ? 0 : ar;
            maxAfRegions = fr == null ? 0 : fr;
            zoomRatioApi = Build.VERSION.SDK_INT >= 30 && ch.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) != null;
            sizes();
            cm.openCamera(camId, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice d) {
                    if (!wanted || my != token) { d.close(); return; }
                    dev = d;
                    configure(mode == PHOTO ? pinnedExt : ProShot.EXT_NONE, false);
                }
                @Override public void onDisconnected(CameraDevice d) {
                    d.close();
                    if (dev == d) { dev = null; ses = null; extSes = null; }
                    if (my == token) tellOpen(false, "కెమెరా ఆగిపోయింది (వేరే యాప్ తీసుకుంది)");
                }
                @Override public void onError(CameraDevice d, int e) {
                    d.close();
                    if (dev == d) { dev = null; ses = null; extSes = null; }
                    if (my == token) tellOpen(false, e == ERROR_CAMERA_IN_USE || e == ERROR_MAX_CAMERAS_IN_USE ? "కెమెరా వేరే యాప్ వాడుతోంది" : "కెమెరా తెరవలేకపోయాను");
                }
            }, bg);
        } catch (Exception e) {
            tellOpen(false, "కెమెరా తెరవలేకపోయాను");
        }
    }

    private void closeCamera() {
        token++;
        closeSession();
        CameraDevice d = dev;
        dev = null;
        try { if (d != null) d.close(); } catch (Exception ignored) {}
        closeReaders();
    }

    private void closeSession() {
        CameraCaptureSession s = ses;
        Object e = extSes;
        ses = null;
        extSes = null;
        req = null;
        try { if (s != null) s.close(); } catch (Exception ignored) {}
        if (e != null && Build.VERSION.SDK_INT >= 31) {
            try { ((android.hardware.camera2.CameraExtensionSession) e).close(); } catch (Exception ignored) {}
        }
    }

    private void closeReaders() {
        for (ImageReader r : new ImageReader[]{jpeg, raw, yuv, stream}) try { if (r != null) r.close(); } catch (Exception ignored) {}
        jpeg = raw = yuv = stream = null;
    }

    /** The picture's shape from his setting. */
    private int[] aspect() {
        String a = set.aspect;
        return "16:9".equals(a) ? new int[]{16, 9} : "1:1".equals(a) ? new int[]{4, 3} : new int[]{4, 3}; // (1:1 is cut from 4:3 when saved)
    }

    private void sizes() {
        StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        int[] a = aspect();
        previewSize = ProCaps.preview(map, a[0], a[1]);
        jpegSize = map == null ? new Size(4000, 3000) : ProCaps.biggestOf(map.getOutputSizes(ImageFormat.JPEG), a[0], a[1], 13_000_000L);
        rawSize = map == null ? null : ProCaps.biggest(map.getOutputSizes(ImageFormat.RAW_SENSOR));
        yuvSize = map == null ? null : ProCaps.biggestOf(map.getOutputSizes(ImageFormat.YUV_420_888), a[0], a[1], 13_000_000L);
    }

    /** His aspect changed: new sizes, a new session. */
    void reshape() {
        if (bg == null) return;
        bg.post(() -> { if (dev == null || recording || shooting) return; sizes(); configure(sesExt, mergeSession); });
    }

    // ================================================================ sessions

    /**
     * (bg) A session: ext ≥ 0 = Samsung's mode (preview + still), merge = preview + full-size frames for our own merge,
     * else the normal one (photo: preview + JPEG (+ RAW); video: preview, + the recorder while recording).
     */
    private void configure(int ext, boolean merge) {
        final CameraDevice d = dev;
        if (d == null) return;
        closeSession();
        closeReaders();
        sesExt = ProShot.EXT_NONE;
        mergeSession = false;
        final int my = token;
        SurfaceTexture st = tex.getSurfaceTexture();
        if (st == null) return;
        st.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
        Surface pv = new Surface(st);
        try {
            if (mode == PHOTO && ext >= 0 && Build.VERSION.SDK_INT >= 31 && power.caps.ext[ext] && !front) { extSession(d, pv, ext, my); return; }
            List<Surface> outs = new ArrayList<>();
            outs.add(pv);
            if (mode == PHOTO && sink != null && streamSize != null) { // 🌌 ⏱️ (build 8): frames beside the preview, no stills
                stream = ImageReader.newInstance(streamSize.getWidth(), streamSize.getHeight(), ImageFormat.YUV_420_888, 4);
                stream.setOnImageAvailableListener(this::onStream, bg);
                outs.add(stream.getSurface());
            } else if (mode == PHOTO && merge && yuvSize != null) {
                yuv = ImageReader.newInstance(yuvSize.getWidth(), yuvSize.getHeight(), ImageFormat.YUV_420_888, 5);
                yuv.setOnImageAvailableListener(this::onYuv, bg);
                outs.add(yuv.getSurface());
                mergeSession = true;
            } else if (mode == PHOTO) {
                jpeg = ImageReader.newInstance(jpegSize.getWidth(), jpegSize.getHeight(), ImageFormat.JPEG, 4);
                jpeg.setOnImageAvailableListener(this::onJpeg, bg);
                outs.add(jpeg.getSurface());
                if (set.raw && power.caps.raw && rawSize != null && !front) {
                    raw = ImageReader.newInstance(rawSize.getWidth(), rawSize.getHeight(), ImageFormat.RAW_SENSOR, 2);
                    raw.setOnImageAvailableListener(this::onRaw, bg);
                    outs.add(raw.getSurface());
                }
            } else if (rec != null) {
                outs.add(rec.getSurface());
            }
            req = d.createCaptureRequest(mode == VIDEO && rec != null ? CameraDevice.TEMPLATE_RECORD : CameraDevice.TEMPLATE_PREVIEW);
            req.addTarget(pv);
            if (mode == VIDEO && rec != null) req.addTarget(rec.getSurface());
            if (stream != null) req.addTarget(stream.getSurface());
            controls(req, false);
            CameraCaptureSession.StateCallback cb = new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession s) {
                    if (dev != d || my != token || !wanted) { s.close(); return; }
                    ses = s;
                    repeat();
                    tellOpen(true, null);
                    if (afterConfig != null) { Runnable r = afterConfig; afterConfig = null; r.run(); }
                }
                @Override public void onConfigureFailed(CameraCaptureSession s) {
                    if (mode == PHOTO && raw != null) { // (RAW beside JPEG is too much for this camera: without RAW)
                        set.raw = false;
                        bg.post(() -> configure(ProShot.EXT_NONE, false));
                        tellProblem("RAW తో కెమెరా మొదలవలేదు, RAW లేకుండా తీస్తున్నాను");
                        return;
                    }
                    tellOpen(false, "కెమెరా మొదలవలేదు");
                }
            };
            if (Build.VERSION.SDK_INT >= 33 && mode == VIDEO && rec != null && vcfg.hdr && power.caps.hdrVideo) {
                List<OutputConfiguration> oc = new ArrayList<>();
                for (Surface s : outs) {
                    OutputConfiguration o = new OutputConfiguration(s);
                    o.setDynamicRangeProfile(android.hardware.camera2.params.DynamicRangeProfiles.HLG10);
                    oc.add(o);
                }
                d.createCaptureSession(new SessionConfiguration(SessionConfiguration.SESSION_REGULAR, oc, command -> bg.post(command), cb));
            } else {
                //noinspection deprecation
                d.createCaptureSession(outs, cb, bg);
            }
        } catch (Exception e) {
            tellOpen(false, "కెమెరా మొదలవలేదు");
            if (shooting) { pendingShot = null; afterConfig = null; done(); }
        }
    }

    @SuppressLint("NewApi")
    private void extSession(CameraDevice d, Surface pv, int ext, int my) throws Exception {
        android.hardware.camera2.CameraExtensionCharacteristics ec = cm.getCameraExtensionCharacteristics(camId);
        List<Size> js = ec.getExtensionSupportedSizes(ext, ImageFormat.JPEG);
        Size[] arr = js.toArray(new Size[0]);
        int[] a = aspect();
        Size js0 = ProCaps.biggestOf(arr, a[0], a[1], 13_000_000L);
        if (js0 == null) throw new IllegalStateException("no size");
        jpeg = ImageReader.newInstance(js0.getWidth(), js0.getHeight(), ImageFormat.JPEG, 2);
        jpeg.setOnImageAvailableListener(this::onJpeg, bg);
        List<OutputConfiguration> outs = new ArrayList<>();
        outs.add(new OutputConfiguration(pv));
        outs.add(new OutputConfiguration(jpeg.getSurface()));
        req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
        req.addTarget(pv);
        if (zoomRatioApi && Build.VERSION.SDK_INT >= 33) {
            try { if (ec.getAvailableCaptureRequestKeys(ext).contains(CaptureRequest.CONTROL_ZOOM_RATIO)) req.set(CaptureRequest.CONTROL_ZOOM_RATIO, Math.max(1f, zoom)); } catch (Exception ignored) {}
        }
        final int e0 = ext;
        android.hardware.camera2.params.ExtensionSessionConfiguration cfg = new android.hardware.camera2.params.ExtensionSessionConfiguration(ext, outs, command -> bg.post(command),
                new android.hardware.camera2.CameraExtensionSession.StateCallback() {
                    @Override public void onConfigured(android.hardware.camera2.CameraExtensionSession s) {
                        if (dev != d || my != token || !wanted) { try { s.close(); } catch (Exception ignored) {} return; }
                        extSes = s;
                        sesExt = e0;
                        try { s.setRepeatingRequest(req.build(), command -> bg.post(command), new android.hardware.camera2.CameraExtensionSession.ExtensionCaptureCallback() {}); } catch (Exception ignored) {}
                        tellOpen(true, null);
                        if (pendingShot != null) { Runnable r = pendingShot; pendingShot = null; bg.postDelayed(r, 450); }
                    }
                    @Override public void onConfigureFailed(android.hardware.camera2.CameraExtensionSession s) {
                        tellProblem("Samsung " + ProShot.EXT_NAME[e0] + " మోడ్ మొదలవలేదు, మామూలుగా తీస్తున్నాను");
                        if (pinnedExt == e0) pinnedExt = ProShot.EXT_NONE;
                        if (pendingShot != null) { // (the shot waiting for it is taken the normal way)
                            pendingShot = null;
                            final Shot s0 = shot;
                            if (s0 != null) { s0.ext = ProShot.EXT_NONE; afterConfig = () -> bg.postDelayed(() -> normalCapture(s0), 250); }
                        }
                        bg.post(() -> configure(ProShot.EXT_NONE, false));
                    }
                });
        d.createExtensionSession(cfg);
    }

    /** What runs once the next normal session is ready (a shot or the recording waiting for it). */
    private Runnable pendingShot, afterConfig;

    private void repeat() {
        try {
            if (ses != null && req != null) ses.setRepeatingRequest(req.build(), preview, bg);
        } catch (Exception ignored) {}
    }

    private final CameraCaptureSession.CaptureCallback preview = new CameraCaptureSession.CaptureCallback() {
        @Override public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest r, TotalCaptureResult res) {
            Integer iso = res.get(CaptureResult.SENSOR_SENSITIVITY);
            Long ex = res.get(CaptureResult.SENSOR_EXPOSURE_TIME);
            Float fd = res.get(CaptureResult.LENS_FOCUS_DISTANCE);
            Integer af = res.get(CaptureResult.CONTROL_AF_STATE);
            if (iso != null && set.iso <= 0 && set.shutterNs <= 0) lastIso = iso;
            if (ex != null && set.iso <= 0 && set.shutterNs <= 0) lastExp = ex;
            long now = System.currentTimeMillis();
            if (now - lastTell < 250) return;
            lastTell = now;
            final int i = iso == null ? 0 : iso;
            final long e = ex == null ? 0 : ex;
            final float f = fd == null ? -1 : fd;
            final boolean locked = af != null && (af == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED || af == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED);
            main.post(() -> listener.onResult(i, e, f, locked));
        }
    };

    /** (bg) His settings / the plan into a request. */
    private void controls(CaptureRequest.Builder b, boolean still) {
        ProShot.Settings s = set;
        ProShot.Plan p = plan;
        b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO);
        b.set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, power.caps.antiBanding50 ? CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_50HZ : CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO);
        applyZoom(b);
        boolean manualExp = power.caps.manualSensor && (s.iso > 0 || s.shutterNs > 0);
        if (manualExp) {
            long exp = s.shutterNs;
            int iso = s.iso;
            double product = (double) Math.max(1, lastIso) * Math.max(1, lastExp); // (one of the two set: the other keeps the light the camera chose)
            if (exp <= 0) exp = (long) (product / Math.max(1, iso));
            if (iso <= 0) iso = (int) Math.round(product / Math.max(1, exp));
            iso = Math.max(power.caps.isoMin, Math.min(Math.max(power.caps.isoMin, power.caps.isoMax), iso));
            exp = Math.max(power.caps.shutterMin, Math.min(Math.max(power.caps.shutterMin, power.caps.shutterMax), exp));
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF);
            b.set(CaptureRequest.SENSOR_SENSITIVITY, iso);
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp);
            b.set(CaptureRequest.SENSOR_FRAME_DURATION, Math.max(exp, mode == VIDEO ? 1_000_000_000L / Math.max(24, vcfg.fps) : 33_333_333L));
        } else {
            b.set(CaptureRequest.CONTROL_AE_MODE, flashMode == 1 && !front ? CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH
                    : flashMode == 2 && !front ? CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH : CameraMetadata.CONTROL_AE_MODE_ON);
            float ev = s.mode == ProShot.MODE_MANUAL ? s.ev : s.ev + p.ev;
            int steps = Math.round(ev / Math.max(0.01f, aeStep));
            b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, Math.max(evRange.getLower(), Math.min(evRange.getUpper(), steps)));
            Range<Integer> fps = fpsFor(s.mode != ProShot.MODE_MANUAL && p.fast);
            if (fps != null) b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps);
        }
        if (s.focusD >= 0 && power.caps.manualSensor) {
            b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF);
            b.set(CaptureRequest.LENS_FOCUS_DISTANCE, s.focusD);
        } else {
            b.set(CaptureRequest.CONTROL_AF_MODE, mode == VIDEO ? CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO : CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
        }
        int awb = s.kelvin > 0 ? ProShot.awbFor(s.kelvin) : (s.mode != ProShot.MODE_MANUAL && p.keepWarm ? ProShot.AWB_DAYLIGHT : ProShot.AWB_AUTO);
        b.set(CaptureRequest.CONTROL_AWB_MODE, awb);
        RectF m = meter;
        if (m != null && (s.mode != ProShot.MODE_MANUAL || s.focusD < 0)) {
            MeteringRectangle[] r = {new MeteringRectangle(toSensor(m), MeteringRectangle.METERING_WEIGHT_MAX - 1)};
            if (maxAeRegions > 0 && !manualExp) b.set(CaptureRequest.CONTROL_AE_REGIONS, r);
            if (maxAfRegions > 0 && s.focusD < 0) b.set(CaptureRequest.CONTROL_AF_REGIONS, r);
        } else {
            b.set(CaptureRequest.CONTROL_AE_REGIONS, null);
            b.set(CaptureRequest.CONTROL_AF_REGIONS, null);
        }
        if (power.caps.ois) b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON);
        if (mode == VIDEO && power.caps.videoStab) b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON);
        b.set(CaptureRequest.FLASH_MODE, torch && !still ? CameraMetadata.FLASH_MODE_TORCH : CameraMetadata.FLASH_MODE_OFF);
        if (!manualExp) b.set(CaptureRequest.CONTROL_AE_LOCK, aeLocked); // (🌌 build 8: the light held while frames are added)
        if (still) {
            b.set(CaptureRequest.JPEG_QUALITY, (byte) 95);
            b.set(CaptureRequest.JPEG_ORIENTATION, jpegDeg());
            b.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY);
            b.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_HIGH_QUALITY);
        }
    }

    /** Video: its fps; photo + moving things: the highest steady range (short exposures). */
    private Range<Integer> fpsFor(boolean fast) {
        Range<Integer>[] all = ch == null ? null : ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        if (all == null) return null;
        Range<Integer> best = null;
        if (mode == VIDEO) {
            for (Range<Integer> r : all) if (r.getLower() == vcfg.fps && r.getUpper() == vcfg.fps) best = r;
            if (best == null) for (Range<Integer> r : all) if (r.getUpper() == vcfg.fps && (best == null || r.getLower() > best.getLower())) best = r;
            return best;
        }
        if (!fast) return null;
        for (Range<Integer> r : all) if (r.getLower() >= 30 && r.getUpper() <= 60 && (best == null || r.getLower() > best.getLower())) best = r;
        return best;
    }

    /** The picture shown (0..1, upright, the visible screen) → the sensor's own area. */
    private Rect toSensor(RectF u) {
        Rect a = active == null ? new Rect(0, 0, 4000, 3000) : active;
        // the screen shows the middle part of the picture: the screen's 0..1 → the whole picture's
        float l = 0.5f + (u.left - 0.5f) * visX, r = 0.5f + (u.right - 0.5f) * visX;
        float t = 0.5f + (u.top - 0.5f) * visY, b = 0.5f + (u.bottom - 0.5f) * visY;
        float[] pts = {l, t, r, b};
        Matrix m = new Matrix();
        // upright picture → sensor: turn back by the sensor's own turn (front: also mirrored)
        m.postTranslate(-0.5f, -0.5f);
        if (front) m.postScale(-1, 1);
        m.postRotate(-sensorDeg);
        m.postTranslate(0.5f, 0.5f);
        m.mapPoints(pts);
        float x0 = Math.max(0, Math.min(pts[0], pts[2])), x1 = Math.min(1, Math.max(pts[0], pts[2]));
        float y0 = Math.max(0, Math.min(pts[1], pts[3])), y1 = Math.min(1, Math.max(pts[1], pts[3]));
        int L = a.left + Math.round(x0 * a.width()), T = a.top + Math.round(y0 * a.height());
        int R = Math.max(L + 8, a.left + Math.round(x1 * a.width())), B = Math.max(T + 8, a.top + Math.round(y1 * a.height()));
        return new Rect(L, T, Math.min(a.right, R), Math.min(a.bottom, B));
    }

    private int jpegDeg() { return (sensorDeg + (front ? -deviceDeg : deviceDeg) + 360) % 360; }

    // ================================================================ changes from the screen

    /** His settings or the plan changed: the preview follows. */
    void apply() {
        if (bg == null) return;
        bg.post(() -> {
            if (req == null) return;
            if (extSes != null) return; // (Samsung's modes keep their own controls)
            controls(req, false);
            repeat();
        });
    }

    /** The zoom he wants (what he sees): the camera's own first, then 🔍 Jarvis zoom on top (photos, back camera). */
    void setZoom(float z) {
        float t = Math.max(power.caps.zoomMin, Math.min(maxTotal(), z));
        zoom = Math.max(power.caps.zoomMin, Math.min(power.caps.zoomMax, t));
        digital = t > zoom * 1.005f ? t / zoom : 1f;
        apply();
    }

    private void applyZoom(CaptureRequest.Builder b) {
        if (zoomRatioApi && Build.VERSION.SDK_INT >= 30) b.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom);
        else if (active != null && zoom > 1f) {
            int w = Math.round(active.width() / zoom), h = Math.round(active.height() / zoom);
            int x = active.left + (active.width() - w) / 2, y = active.top + (active.height() - h) / 2;
            b.set(CaptureRequest.SCALER_CROP_REGION, new Rect(x, y, x + w, y + h));
        }
    }

    void setTorch(boolean on) { torch = on; apply(); }

    /** Tap: focus and measure there for a while, then back to following. */
    void tapFocus(RectF at) {
        meter = at;
        if (bg == null) return;
        bg.post(() -> {
            try {
                if (req == null || ses == null || set.focusD >= 0) return;
                controls(req, false);
                req.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_AUTO);
                req.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START);
                ses.capture(req.build(), null, bg);
                req.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE);
                repeat();
            } catch (Exception ignored) {}
        });
    }

    /** Samsung's mode pinned (stays) or none. */
    void pinExt(int ext) {
        pinnedExt = ext;
        if (bg != null) bg.post(() -> { if (dev != null && mode == PHOTO && !shooting) configure(ext, false); });
    }

    // ================================================================ photos

    void shoot(Shot s) {
        if (bg == null || shooting || sink != null) return;
        shooting = true;
        shot = s;
        bg.postDelayed(() -> { // (a shot that never came back must not lock the shutter)
            if (shooting && shot == s) { tellProblem("ఫోటో రాలేదు, మళ్ళీ నొక్కండి"); pendingShot = null; afterConfig = null; got.clear(); done(); backToNormal(); }
        }, 20_000);
        bg.post(() -> {
            try {
                if (dev == null) { done(); return; }
                if (s.ext >= 0 && sesExt != s.ext) { // switch to Samsung's mode for this shot, then take it
                    pendingShot = () -> extCapture(s);
                    configure(s.ext, false);
                    busy("📸 Samsung " + ProShot.EXT_NAME[s.ext] + "…");
                    return;
                }
                if (s.ext >= 0) { extCapture(s); return; }
                if ((s.mergeNight || s.mergeHdr || s.digital > 1.01f) && yuvSize != null) {
                    afterConfig = () -> bg.postDelayed(() -> mergeCapture(s), 350);
                    configure(ProShot.EXT_NONE, true);
                    busy(s.mergeHdr ? "🌅 3 ఫోటోలు తీస్తున్నాను, కదలకండి…" : s.mergeNight ? "🌙 4 ఫోటోలు తీస్తున్నాను, కదలకండి…"
                            : "🔍 " + ProShot.trimZoom(zoom * s.digital) + "×: 4 ఫోటోలు తీస్తున్నాను, కదలకండి…");
                    return;
                }
                if (sesExt >= 0 || mergeSession) { // (a normal shot while another session runs: back to normal first)
                    afterConfig = () -> bg.postDelayed(() -> normalCapture(s), 250);
                    configure(ProShot.EXT_NONE, false);
                    return;
                }
                normalCapture(s);
            } catch (Exception e) {
                tellProblem("ఫోటో తీయలేకపోయాను");
                done();
            }
        });
    }

    /** (bg) One, three (🛟 / burst) normal JPEG shots (+ RAW for a single one). */
    private void normalCapture(Shot s) {
        try {
            if (ses == null || jpeg == null) { done(); return; }
            got.clear();
            gotRaw = null;
            rawResult = null;
            List<CaptureRequest> list = new ArrayList<>();
            int n = s.safety || s.burst ? 3 : 1;
            boolean withRaw = n == 1 && raw != null && s.raw;
            for (int i = 0; i < n; i++) {
                CaptureRequest.Builder b = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                b.addTarget(jpeg.getSurface());
                if (withRaw) b.addTarget(raw.getSurface());
                controls(b, true);
                if (s.safety) bracket(b, i - 1);
                list.add(b.build());
            }
            want = n;
            ses.captureBurst(list, new CameraCaptureSession.CaptureCallback() {
                @Override public void onCaptureCompleted(CameraCaptureSession cs, CaptureRequest r, TotalCaptureResult res) {
                    if (withRaw) { rawResult = res; maybeRaw(); }
                }
                @Override public void onCaptureFailed(CameraCaptureSession cs, CaptureRequest r, android.hardware.camera2.CaptureFailure f) {
                    tellProblem("ఫోటో తీయడం తప్పింది");
                    want--;
                    if (got.size() >= want) finishJpegs();
                }
            }, bg);
        } catch (Exception e) {
            tellProblem("ఫోటో తీయలేకపోయాను");
            done();
        }
    }

    /** 🛟 one step darker / as is / brighter (auto: EV; manual: half / double the exposure). */
    private void bracket(CaptureRequest.Builder b, int k) {
        if (k == 0) return;
        Integer ae = b.get(CaptureRequest.CONTROL_AE_MODE);
        if (ae != null && ae == CameraMetadata.CONTROL_AE_MODE_OFF) {
            Long e = b.get(CaptureRequest.SENSOR_EXPOSURE_TIME);
            if (e != null) b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, Math.max(power.caps.shutterMin, Math.min(power.caps.shutterMax, k < 0 ? e / 2 : e * 2)));
            return;
        }
        Integer c = b.get(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION);
        int steps = Math.round(1f / Math.max(0.01f, aeStep));
        int v = (c == null ? 0 : c) + k * steps;
        b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, Math.max(evRange.getLower(), Math.min(evRange.getUpper(), v)));
    }

    private void onJpeg(ImageReader r) {
        Image img;
        try { img = r.acquireNextImage(); } catch (Exception e) { return; }
        if (img == null) return;
        try {
            ByteBuffer b = img.getPlanes()[0].getBuffer();
            byte[] bytes = new byte[b.remaining()];
            b.get(bytes);
            if (shooting) got.add(bytes);
        } finally { img.close(); }
        if (!shooting) return;
        if (sesExt >= 0) { finishExt(); return; }
        if (got.size() >= want) finishJpegs();
    }

    private void onRaw(ImageReader r) {
        Image img;
        try { img = r.acquireNextImage(); } catch (Exception e) { return; }
        if (img == null) return;
        if (gotRaw != null) gotRaw.close();
        gotRaw = img;
        maybeRaw();
    }

    /** RAW: the picture and its capture result both here → a DNG beside the JPEG. */
    private void maybeRaw() {
        if (gotRaw == null || rawResult == null) return;
        final Image img = gotRaw;
        final TotalCaptureResult res = rawResult;
        gotRaw = null;
        rawResult = null;
        try {
            DngCreator dc = new DngCreator(ch, res);
            dc.setOrientation(exifFor(jpegDeg()));
            String name = stamp() + "_RAW.dng";
            Uri u = newItem(ctx, name, "image/x-adobe-dng", false);
            if (u != null) {
                try (OutputStream out = ctx.getContentResolver().openOutputStream(u)) { dc.writeImage(out, img); }
                finish(ctx, u);
            } else {
                File f = legacyFile(name);
                try (OutputStream out = new FileOutputStream(f)) { dc.writeImage(out, img); }
                scan(f);
            }
            dc.close();
        } catch (Exception e) {
            tellProblem("RAW ఫైల్ సేవ్ కాలేదు");
        } finally { img.close(); }
    }

    /** (bg) The normal shots are all here: the best one (🛟 light / burst sharpness) saved. */
    private void finishJpegs() {
        final List<byte[]> all = new ArrayList<>(got);
        got.clear();
        final Shot s = shot;
        work.execute(() -> {
            try {
                if (all.isEmpty()) { done(); return; }
                int pick = 0;
                String note = s == null ? "" : s.note;
                if (all.size() > 1) {
                    int n = all.size();
                    float[] my = new float[n], hi = new float[n], lo = new float[n], sh = new float[n];
                    for (int i = 0; i < n; i++) {
                        ProShot.Look k = lookOf(all.get(i));
                        my[i] = k.meanY; hi[i] = k.hi; lo[i] = k.lo; sh[i] = k.sharp;
                    }
                    if (s != null && s.safety) { pick = ProShot.bestLit(my, hi, lo); note = (note.isEmpty() ? "" : note + " · ") + "🛟 3 లో బెస్ట్ వెలుగు ఉంచాను"; }
                    else {
                        pick = ProShot.sharpest(sh);
                        int byEyes = -1;
                        Picker pk = picker;
                        if (pk != null) try { byEyes = pk.pick(all); } catch (Throwable ignored) {}
                        if (byEyes >= 0 && byEyes < n) pick = byEyes;
                        note = (note.isEmpty() ? "" : note + " · ") + (byEyes >= 0 ? "📸 3 లో కళ్ళు తెరిచి, షార్ప్‌గా ఉన్నది ఉంచాను" : "📸 3 లో బాగా షార్ప్‌గా ఉన్నది ఉంచాను");
                    }
                }
                byte[] out = all.get(pick);
                if (s != null && s.digital > 1.01f) { // (no frames for adding: the one photo's middle made bigger)
                    out = zoomJpeg(out, s.digital);
                    note = (note.isEmpty() ? "" : note + " · ") + "🔍 Jarvis జూమ్ " + ProShot.trimZoom(zoom * s.digital) + "×";
                }
                if ("1:1".equals(set.aspect)) out = square(out);
                save(out, note, -1);
            } catch (Throwable t) {
                tellProblem("ఫోటో సేవ్ కాలేదు");
            }
            done();
        });
    }

    /** (bg) Samsung's mode: the still capture. */
    @SuppressLint("NewApi")
    private void extCapture(Shot s) {
        try {
            Object e = extSes;
            if (e == null || jpeg == null || Build.VERSION.SDK_INT < 31) { done(); return; }
            got.clear();
            want = 1;
            CaptureRequest.Builder b = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            b.addTarget(jpeg.getSurface());
            b.set(CaptureRequest.JPEG_ORIENTATION, jpegDeg());
            b.set(CaptureRequest.JPEG_QUALITY, (byte) 95);
            busy("📸 Samsung " + ProShot.EXT_NAME[Math.max(0, sesExt)] + " ఫోటో తయారవుతోంది…");
            ((android.hardware.camera2.CameraExtensionSession) e).capture(b.build(), command -> bg.post(command),
                    new android.hardware.camera2.CameraExtensionSession.ExtensionCaptureCallback() {
                        @Override public void onCaptureFailed(android.hardware.camera2.CameraExtensionSession session, CaptureRequest request) {
                            tellProblem("Samsung మోడ్ ఫోటో తప్పింది");
                            backToNormal();
                            done();
                        }
                    });
        } catch (Exception ex) {
            tellProblem("Samsung మోడ్ ఫోటో తీయలేకపోయాను");
            backToNormal();
            done();
        }
    }

    private void finishExt() {
        final byte[] b = got.isEmpty() ? null : got.get(0);
        got.clear();
        final int ext = sesExt;
        final Shot s = shot;
        backToNormal();
        work.execute(() -> {
            try {
                if (b != null) {
                    byte[] out = "1:1".equals(set.aspect) ? square(b) : b;
                    save(out, ((s == null || s.note.isEmpty()) ? "" : s.note + " · ") + "Samsung " + ProShot.EXT_NAME[Math.max(0, ext)], jpegDeg());
                }
            } catch (Throwable t) { tellProblem("ఫోటో సేవ్ కాలేదు"); }
            done();
        });
    }

    /** After a one-shot Samsung mode: the normal session again (unless he pinned that mode). */
    private void backToNormal() {
        if (bg == null) return;
        if (pinnedExt >= 0 && pinnedExt == sesExt) return;
        bg.post(() -> { if (dev != null) configure(pinnedExt, false); });
    }

    /** (bg) Our own merge: 4 same frames (night) or darker / normal / brighter (HDR). */
    private void mergeCapture(Shot s) {
        try {
            if (ses == null || yuv == null) { done(); return; }
            synchronized (gotFrames) { gotFrames.clear(); }
            int n = s.mergeHdr ? 3 : 4;
            List<CaptureRequest> list = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                CaptureRequest.Builder b = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                b.addTarget(yuv.getSurface());
                controls(b, true);
                if (s.mergeHdr) { bracket(b, i - 1); bracket(b, i - 1); } // (two steps each way)
                list.add(b.build());
            }
            want = n;
            ses.captureBurst(list, null, bg);
            final Shot mine = s;
            bg.postDelayed(() -> {
                boolean short_;
                synchronized (gotFrames) { short_ = shooting && shot == mine && gotFrames.size() < want; if (short_) gotFrames.clear(); }
                if (short_) { tellProblem("ఫోటోలు పూర్తిగా రాలేదు"); backToNormal(); done(); }
            }, 8000);
        } catch (Exception e) {
            tellProblem("ఫోటోలు తీయలేకపోయాను");
            backToNormal();
            done();
        }
    }

    private void onYuv(ImageReader r) {
        Image img;
        try { img = r.acquireNextImage(); } catch (Exception e) { return; }
        if (img == null) return;
        if (!shooting || shot == null) { img.close(); return; }
        final int w = img.getWidth(), h = img.getHeight();
        final byte[] nv = nv21(img);
        img.close();
        final List<byte[]> frames;
        synchronized (gotFrames) {
            gotFrames.add(nv);
            if (gotFrames.size() < want) return;
            frames = new ArrayList<>(gotFrames);
            gotFrames.clear();
        }
        final Shot s = shot;
        final int deg = jpegDeg();
        backToNormal();
        final boolean jz = s.digital > 1.01f;
        final String jzText = "🔍 Jarvis జూమ్ " + ProShot.trimZoom(zoom * s.digital) + "×";
        busy(s.mergeHdr ? "🌅 3 ఫోటోలు కలుపుతున్నాను…" : jz && !s.mergeNight ? "🔍 4 ఫోటోలు కలిపి పెద్దది చేస్తున్నాను…" : "🌙 4 ఫోటోలు కలుపుతున్నాను…");
        work.execute(() -> {
            try {
                int[][] sh = new int[frames.size()][];
                sh[0] = new int[]{0, 0};
                for (int i = 1; i < frames.size(); i++) sh[i] = ProMerge.shift(frames.get(0), frames.get(i), w, h);
                byte[] out = s.mergeHdr ? ProMerge.fuse(frames, w, h, sh) : ProMerge.average(frames, w, h, sh, 28);
                frames.clear();
                byte[] jpg;
                if (jz) jpg = zoomNv21(out, w, h, s.digital);
                else {
                    ByteArrayOutputStream bo = new ByteArrayOutputStream(w * h / 3);
                    new YuvImage(out, ImageFormat.NV21, w, h, null).compressToJpeg(new Rect(0, 0, w, h), 95, bo);
                    jpg = bo.toByteArray();
                }
                if ("1:1".equals(set.aspect)) jpg = square(jpg);
                String what = s.mergeHdr ? "🌅 మా HDR (3 ఫోటోలు కలిపి)" : s.mergeNight ? "🌙 మా నైట్ (4 ఫోటోలు కలిపి)" : "";
                if (jz) what = (what.isEmpty() ? "" : what + " · ") + jzText + (s.mergeNight ? "" : " (4 ఫోటోలు కలిపి)");
                save(jpg, (s.note.isEmpty() ? "" : s.note + " · ") + what, deg);
            } catch (Throwable t) {
                tellProblem("ఫోటోలు కలపలేకపోయాను");
            }
            done();
        });
    }

    private final List<byte[]> gotFrames = new ArrayList<>();

    // ================================================================ 🌌 ⏱️ (build 8) a steady stream of frames beside the preview

    /** Gets the camera's frames (NV21) while on. want() false = skip this one (still busy). Called on the camera's thread. */
    interface FrameSink {
        boolean want(long tsNs);
        void frame(byte[] nv21, int w, int h, long tsNs);
    }

    private volatile FrameSink sink;
    private Size streamSize;
    private ImageReader stream;
    /** The light held (AE lock) while frames are added. */
    volatile boolean aeLocked;

    boolean streaming() { return sink != null; }

    /** Frames of at most maxPx pixels (shape aw:ah) beside the preview, photo mode only, until stopFrames(). */
    void frames(long maxPx, int aw, int ah, FrameSink s) {
        if (bg == null) return;
        bg.post(() -> {
            if (dev == null || recording || shooting || mode != PHOTO || ch == null) { main.post(() -> listener.onProblem("కెమెరా సిద్ధంగా లేదు, ఒక క్షణం ఆగి మళ్ళీ")); return; }
            StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size z = map == null ? null : ProCaps.biggestOf(map.getOutputSizes(ImageFormat.YUV_420_888), aw, ah, maxPx);
            if (z == null) { main.post(() -> listener.onProblem("ఈ కెమెరా ఫ్రేమ్‌లు ఇవ్వడం లేదు")); return; }
            streamSize = z;
            sink = s;
            configure(ProShot.EXT_NONE, false);
        });
    }

    /** Back to the normal camera (the light free again). */
    void stopFrames() {
        if (bg == null) return;
        bg.post(() -> {
            boolean was = sink != null;
            sink = null;
            aeLocked = false;
            if (was && dev != null && !recording) configure(mode == PHOTO ? pinnedExt : ProShot.EXT_NONE, false);
        });
    }

    /** Holds (or frees) the light the camera chose. */
    void aeLock(boolean on) { aeLocked = on; apply(); }

    private void onStream(ImageReader r) {
        Image img;
        try { img = r.acquireLatestImage(); } catch (Exception e) { return; }
        if (img == null) return;
        try {
            FrameSink s = sink;
            long ts = img.getTimestamp();
            if (s != null && s.want(ts)) {
                int w = img.getWidth() & ~1, h = img.getHeight() & ~1;
                byte[] nv = nv21(img);
                s.frame(nv, w, h, ts);
            }
        } catch (Throwable ignored) {
        } finally {
            img.close();
        }
    }

    /** The turn a photo / video made now needs (how he holds the phone). */
    int turnDeg() { return jpegDeg(); }

    /** A picture made from frames (NV21) saved like a photo (DCIM/Jarvis, its turn, 1:1 cut when he chose it). */
    void saveFrame(byte[] nv, int w, int h, String note, int deg) {
        work.execute(() -> {
            try {
                ByteArrayOutputStream bo = new ByteArrayOutputStream(w * h / 3);
                new YuvImage(nv, ImageFormat.NV21, w, h, null).compressToJpeg(new Rect(0, 0, w, h), 95, bo);
                byte[] jpg = bo.toByteArray();
                if ("1:1".equals(set.aspect)) jpg = square(jpg);
                save(jpg, note, deg);
            } catch (Throwable t) {
                tellProblem("ఫోటో సేవ్ కాలేదు");
            }
        });
    }

    /** (build 8) A video made outside the recorder (time-lapse) shown like one of ours. */
    void tellSaved(Uri u, String note, Bitmap th) { main.post(() -> listener.onSaved(u, true, note, th)); }

    /** A YUV picture as NV21 bytes (brightness, then V/U pairs). */
    static byte[] nv21(Image img) {
        int w = img.getWidth(), h = img.getHeight();
        byte[] out = new byte[w * h * 3 / 2];
        Image.Plane[] p = img.getPlanes();
        ByteBuffer Y = p[0].getBuffer();
        int yRow = p[0].getRowStride(), yPix = p[0].getPixelStride();
        for (int row = 0; row < h; row++) {
            int base = row * yRow;
            if (yPix == 1 && base + w <= Y.limit()) { Y.position(base); Y.get(out, row * w, w); }
            else for (int c = 0; c < w; c++) out[row * w + c] = Y.get(base + c * yPix);
        }
        ByteBuffer U = p[1].getBuffer(), V = p[2].getBuffer();
        int uvRow = p[1].getRowStride(), uvPix = p[1].getPixelStride();
        int o = w * h;
        for (int row = 0; row < h / 2; row++) for (int c = 0; c < w / 2; c++) {
            int i = row * uvRow + c * uvPix;
            out[o++] = V.get(i);
            out[o++] = U.get(i);
        }
        return out;
    }

    private void done() {
        shooting = false;
        shot = null;
        busy(null);
    }

    /** A small look at a saved JPEG (light and sharpness), to pick the best. */
    private static ProShot.Look lookOf(byte[] jpg) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = 16;
        Bitmap b = BitmapFactory.decodeByteArray(jpg, 0, jpg.length, o);
        if (b == null) return new ProShot.Look();
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        b.recycle();
        return ProShot.read(px, w, h, null);
    }

    /** 🔍 Jarvis zoom: the middle 1/k of an NV21 picture (after adding frames), made full size again. */
    static byte[] zoomNv21(byte[] nv, int w, int h, float k) {
        int cw = Math.max(16, Math.round(w / k)) & ~1, chh = Math.max(16, Math.round(h / k)) & ~1;
        int x = ((w - cw) / 2) & ~1, y = ((h - chh) / 2) & ~1;
        ByteArrayOutputStream bo = new ByteArrayOutputStream(cw * chh);
        new YuvImage(nv, ImageFormat.NV21, w, h, null).compressToJpeg(new Rect(x, y, x + cw, y + chh), 98, bo);
        byte[] j = bo.toByteArray();
        Bitmap b = BitmapFactory.decodeByteArray(j, 0, j.length);
        return b == null ? j : bigger(b, w, h);
    }

    /** 🔍 Jarvis zoom of one JPEG: its middle 1/k made full size again (its own turn kept). */
    @SuppressWarnings("deprecation")
    private byte[] zoomJpeg(byte[] jpg, float k) {
        try {
            android.graphics.BitmapRegionDecoder d = android.graphics.BitmapRegionDecoder.newInstance(jpg, 0, jpg.length, false);
            int w = d.getWidth(), h = d.getHeight();
            int cw = Math.max(16, Math.round(w / k)), chh = Math.max(16, Math.round(h / k));
            int x = (w - cw) / 2, y = (h - chh) / 2;
            Bitmap b = d.decodeRegion(new Rect(x, y, x + cw, y + chh), null);
            d.recycle();
            if (b == null) return jpg;
            byte[] out = bigger(b, w, h);
            int ori = exifOrientation(jpg);
            return ori > 1 ? withOrientation(out, ori) : out;
        } catch (Throwable t) { return jpg; }
    }

    /** Smoothly bigger (doubling steps, then the last one), as JPEG 95. */
    private static byte[] bigger(Bitmap b, int W, int H) {
        while (b.getWidth() * 2 < W) {
            Bitmap n = Bitmap.createScaledBitmap(b, b.getWidth() * 2, b.getHeight() * 2, true);
            if (n != b) b.recycle();
            b = n;
        }
        Bitmap n = Bitmap.createScaledBitmap(b, W, H, true);
        if (n != b) b.recycle();
        ByteArrayOutputStream bo = new ByteArrayOutputStream(W * H / 4);
        n.compress(Bitmap.CompressFormat.JPEG, 95, bo);
        n.recycle();
        return bo.toByteArray();
    }

    /** 1:1: the middle square of the photo (its own turn kept). */
    private byte[] square(byte[] jpg) {
        try {
            Bitmap b = BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
            if (b == null) return jpg;
            int s = Math.min(b.getWidth(), b.getHeight());
            Bitmap c = Bitmap.createBitmap(b, (b.getWidth() - s) / 2, (b.getHeight() - s) / 2, s, s);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            c.compress(Bitmap.CompressFormat.JPEG, 95, bo);
            int ori = exifOrientation(jpg);
            if (c != b) c.recycle();
            b.recycle();
            byte[] out = bo.toByteArray();
            return ori > 1 ? withOrientation(out, ori) : out;
        } catch (Throwable t) { return jpg; }
    }

    // ================================================================ saving

    /** (worker) A JPEG into DCIM/Jarvis; turnDeg ≥ 0 = write that turn into it (Samsung's modes / our merge). */
    private void save(byte[] jpg, String note, int turnDeg) throws Exception {
        if (turnDeg > 0 && exifOrientation(jpg) <= 1) jpg = withOrientation(jpg, exifFor(turnDeg));
        String name = stamp() + ".jpg";
        Uri u = newItem(ctx, name, "image/jpeg", false);
        if (u != null) {
            try (OutputStream out = ctx.getContentResolver().openOutputStream(u)) { out.write(jpg); }
            finish(ctx, u);
        } else {
            File f = legacyFile(name);
            try (OutputStream out = new FileOutputStream(f)) { out.write(jpg); }
            scan(f);
            u = Uri.fromFile(f);
        }
        final Uri uri = u;
        final Bitmap th = thumb(jpg);
        final String n = note;
        main.post(() -> listener.onSaved(uri, false, n, th));
    }

    static Bitmap thumb(byte[] jpg) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 16;
            Bitmap b = BitmapFactory.decodeByteArray(jpg, 0, jpg.length, o);
            if (b == null) return null;
            int deg = degFromExif(exifOrientation(jpg));
            if (deg == 0) return b;
            Matrix m = new Matrix();
            m.postRotate(deg);
            Bitmap r = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
            if (r != b) b.recycle();
            return r;
        } catch (Throwable t) { return null; }
    }

    static int exifFor(int deg) {
        switch ((deg % 360 + 360) % 360) {
            case 90: return ExifInterface.ORIENTATION_ROTATE_90;
            case 180: return ExifInterface.ORIENTATION_ROTATE_180;
            case 270: return ExifInterface.ORIENTATION_ROTATE_270;
            default: return ExifInterface.ORIENTATION_NORMAL;
        }
    }

    static int degFromExif(int o) {
        return o == ExifInterface.ORIENTATION_ROTATE_90 ? 90 : o == ExifInterface.ORIENTATION_ROTATE_180 ? 180 : o == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
    }

    static int exifOrientation(byte[] jpg) {
        try { return new ExifInterface(new java.io.ByteArrayInputStream(jpg)).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1); }
        catch (Throwable t) { return 1; }
    }

    /** The JPEG with this EXIF turn written in (through a cache file: ExifInterface writes files). */
    private byte[] withOrientation(byte[] jpg, int ori) {
        File f = new File(ctx.getCacheDir(), "procam-" + System.nanoTime() + ".jpg");
        try {
            try (FileOutputStream o = new FileOutputStream(f)) { o.write(jpg); }
            ExifInterface ex = new ExifInterface(f.getAbsolutePath());
            ex.setAttribute(ExifInterface.TAG_ORIENTATION, String.valueOf(ori));
            ex.saveAttributes();
            byte[] out = new byte[(int) f.length()];
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) { int off = 0, n; while (off < out.length && (n = in.read(out, off, out.length - off)) > 0) off += n; }
            return out;
        } catch (Throwable t) {
            return jpg;
        } finally { //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    static String stamp() { return "JARVIS_" + new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(new Date()); }

    /** A new Gallery item in DCIM/Jarvis (Android 10+: pending until finished); null on Android 8 / 9. */
    static Uri newItem(Context c, String name, String mime, boolean video) {
        if (Build.VERSION.SDK_INT < 29) return null;
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DCIM + "/" + FOLDER);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        ContentResolver cr = c.getContentResolver();
        return cr.insert(video ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
    }

    static void finish(Context c, Uri u) {
        if (Build.VERSION.SDK_INT < 29 || u == null) return;
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.IS_PENDING, 0);
        try { c.getContentResolver().update(u, v, null, null); } catch (Exception ignored) {}
    }

    @SuppressWarnings("deprecation")
    private static File legacyFile(String name) {
        File d = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), FOLDER);
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return new File(d, name);
    }

    private void scan(File f) {
        try { android.media.MediaScannerConnection.scanFile(ctx, new String[]{f.getAbsolutePath()}, null, null); } catch (Exception ignored) {}
    }

    // ================================================================ video

    /** Start recording (orientation hint = how he holds the phone now). */
    void startVideo(VideoCfg c) {
        if (bg == null || recording || mode != VIDEO) return;
        vcfg = c;
        bg.post(() -> {
            try {
                if (dev == null) return;
                prepareRecorder(c);
                afterConfig = () -> {
                    try {
                        rec.start();
                        recording = true;
                        recStart = System.currentTimeMillis();
                        main.post(() -> listener.onRecording(true));
                    } catch (Exception e) {
                        tellProblem("వీడియో మొదలవలేదు");
                        dropRecorder(true);
                        bg.post(() -> configure(ProShot.EXT_NONE, false));
                    }
                };
                configure(ProShot.EXT_NONE, false);
            } catch (Exception e) {
                tellProblem("వీడియో మొదలవలేదు (" + e.getClass().getSimpleName() + ")");
                dropRecorder(true);
            }
        });
    }

    @SuppressWarnings("deprecation")
    private void prepareRecorder(VideoCfg c) throws Exception {
        MediaRecorder r = Build.VERSION.SDK_INT >= 31 ? new MediaRecorder(ctx) : new MediaRecorder();
        boolean audio = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        if (audio) r.setAudioSource(MediaRecorder.AudioSource.CAMCORDER);
        r.setVideoSource(MediaRecorder.VideoSource.SURFACE);
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        String name = stamp() + ".mp4";
        recUri = newItem(ctx, name, "video/mp4", true);
        if (recUri != null) {
            recFd = ctx.getContentResolver().openFileDescriptor(recUri, "w");
            r.setOutputFile(recFd.getFileDescriptor());
        } else {
            recFile = legacyFile(name);
            r.setOutputFile(recFile.getAbsolutePath());
        }
        boolean hevc = c.hevc || c.hdr;
        r.setVideoEncodingBitRate((int) Math.min(Integer.MAX_VALUE, ProShot.videoBitrate(c.w, c.h, c.fps, hevc)));
        r.setVideoFrameRate(c.fps);
        r.setVideoSize(c.w, c.h);
        r.setVideoEncoder(hevc ? MediaRecorder.VideoEncoder.HEVC : MediaRecorder.VideoEncoder.H264);
        if (c.hdr && Build.VERSION.SDK_INT >= 26) {
            try { r.setVideoEncodingProfileLevel(android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10, android.media.MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel51); } catch (Exception ignored) {}
        }
        if (audio) {
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            r.setAudioEncodingBitRate(192_000);
            r.setAudioSamplingRate(48_000);
            r.setAudioChannels(2);
            if (c.mic != null && Build.VERSION.SDK_INT >= 28) r.setPreferredDevice(c.mic);
        }
        r.setOrientationHint(jpegDeg());
        r.prepare();
        rec = r;
    }

    /** Sound level 0..1 while recording. */
    float audioLevel() {
        MediaRecorder r = rec;
        if (r == null || !recording) return 0;
        try { return Math.min(1f, r.getMaxAmplitude() / 32767f); } catch (Exception e) { return 0; }
    }

    void stopVideo() {
        if (bg == null) return;
        bg.post(() -> {
            if (!recording) return;
            recording = false;
            boolean ok = true;
            try { rec.stop(); } catch (Exception e) { ok = false; } // (too short to keep)
            final Uri u = recUri;
            final File f = recFile;
            dropRecorder(!ok);
            main.post(() -> listener.onRecording(false));
            if (ok) {
                if (u != null) finish(ctx, u); else if (f != null) scan(f);
                final Uri shown = u != null ? u : f == null ? null : Uri.fromFile(f);
                final Bitmap th = videoThumb(shown);
                main.post(() -> listener.onSaved(shown, true, "", th));
            } else tellProblem("వీడియో చాలా చిన్నది, సేవ్ కాలేదు");
            configure(ProShot.EXT_NONE, false);
        });
    }

    private Bitmap videoThumb(Uri u) {
        if (u == null) return null;
        try {
            android.media.MediaMetadataRetriever m = new android.media.MediaMetadataRetriever();
            m.setDataSource(ctx, u);
            Bitmap b = m.getFrameAtTime(0);
            m.release();
            return b == null ? null : Bitmap.createScaledBitmap(b, Math.max(1, b.getWidth() / 8), Math.max(1, b.getHeight() / 8), true);
        } catch (Throwable t) { return null; }
    }

    private void dropRecorder(boolean deleteFile) {
        try { if (rec != null) rec.reset(); } catch (Exception ignored) {}
        try { if (rec != null) rec.release(); } catch (Exception ignored) {}
        rec = null;
        try { if (recFd != null) recFd.close(); } catch (Exception ignored) {}
        recFd = null;
        if (deleteFile) {
            try { if (recUri != null) ctx.getContentResolver().delete(recUri, null, null); } catch (Exception ignored) {}
            if (recFile != null) //noinspection ResultOfMethodCallIgnored
                recFile.delete();
        }
        recUri = null;
        recFile = null;
    }

    // ================================================================ telling the screen

    private void tellOpen(boolean ok, String problem) { main.post(() -> listener.onOpen(ok, problem)); }

    private void tellProblem(String s) { main.post(() -> listener.onProblem(s)); }

    private void busy(String s) { main.post(() -> listener.onBusy(s)); }

    /** For "ఎందుకు?": what is on now, in words. */
    String state() {
        List<String> l = new ArrayList<>();
        l.add(front ? "ముందు కెమెరా" : "వెనక కెమెరా " + ProShot.trimZoom(zoom * digital) + "×" + (digital > 1.01f ? " (🔍 Jarvis జూమ్)" : ""));
        if (sesExt >= 0) l.add("Samsung " + ProShot.EXT_NAME[sesExt]);
        l.add("ISO " + lastIso + ", " + ProShot.shutterText(lastExp));
        return ProShot.join(l, " · ");
    }

    static List<String> lensSteps(ProShot.Caps c) {
        List<String> l = new ArrayList<>();
        for (float[] x : c.lenses) l.add(ProShot.trimZoom(x[0]));
        if (l.isEmpty()) l.add("1");
        return l;
    }

}
