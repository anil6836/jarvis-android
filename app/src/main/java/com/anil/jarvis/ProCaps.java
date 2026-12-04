package com.anil.jarvis;

import android.content.Context;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraExtensionCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.MediaRecorder;
import android.os.Build;
import android.util.Range;
import android.util.Size;
import android.util.SizeF;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * 📋 What this phone's camera gives other apps (the pro camera's "కెమెరా శక్తి" check): the back camera Android calls
 * the main one (on Samsung a "logical" camera that switches its lenses by zoom), the front one, the lenses, RAW, manual
 * ISO / shutter / focus, white balance steps, Samsung's own photo modes (Camera2 extensions), 4K / 60, 10-bit HDR video,
 * steadying, 50 Hz anti-flicker. The pro camera uses only what this says. Read once per screen (a few ms).
 */
final class ProCaps {
    final ProShot.Caps caps = new ProShot.Caps();
    String backId, frontId;
    final List<String> extraBack = new ArrayList<>();

    private ProCaps() {}

    static ProCaps read(Context c) {
        ProCaps p = new ProCaps();
        CameraManager cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
        if (cm == null) return p;
        try {
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                Integer f = ch.get(CameraCharacteristics.LENS_FACING);
                if (f == null) continue;
                if (f == CameraCharacteristics.LENS_FACING_BACK) { if (p.backId == null) p.backId = id; else p.extraBack.add(id); }
                else if (f == CameraCharacteristics.LENS_FACING_FRONT && p.frontId == null) p.frontId = id;
            }
        } catch (Exception ignored) {}
        p.caps.front = p.frontId != null;
        if (p.backId != null) p.fill(c, cm, p.backId);
        return p;
    }

    /** The back camera's powers into caps. */
    private void fill(Context c, CameraManager cm, String id) {
        ProShot.Caps k = caps;
        try {
            CameraCharacteristics ch = cm.getCameraCharacteristics(id);
            int[] cap = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
            Set<Integer> cs = new java.util.HashSet<>();
            if (cap != null) for (int x : cap) cs.add(x);
            k.raw = cs.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW);
            k.manualSensor = cs.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR);
            Integer lvl = ch.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL);
            k.level = lvl == null ? "" : lvl == CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 ? "LEVEL 3 (అత్యధికం)"
                    : lvl == CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL ? "FULL" : lvl == CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED ? "LIMITED" : "LEGACY";
            Range<Integer> iso = ch.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
            if (iso != null) { k.isoMin = iso.getLower(); k.isoMax = iso.getUpper(); }
            Range<Long> ex = ch.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
            if (ex != null) { k.shutterMin = ex.getLower(); k.shutterMax = Math.min(ex.getUpper(), 4_000_000_000L); }
            int[] awb = ch.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES);
            k.manualWb = contains(awb, CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT) && contains(awb, CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT);
            int[] ois = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION);
            k.ois = contains(ois, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON);
            int[] vs = ch.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES);
            k.videoStab = contains(vs, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON);
            k.previewStab = Build.VERSION.SDK_INT >= 33 && contains(vs, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION);
            Boolean fl = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
            k.flash = fl != null && fl;
            int[] ab = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES);
            k.antiBanding50 = contains(ab, CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_50HZ) || contains(ab, CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO);
            Float mf = ch.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
            k.minFocusM = mf != null && mf > 0 ? 1f / mf : 0;
            StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map != null) {
                Size big = biggest(map.getOutputSizes(ImageFormat.JPEG));
                k.jpegMp = big == null ? 0 : Math.round(big.getWidth() * (long) big.getHeight() / 1e6f);
                k.heic = Build.VERSION.SDK_INT >= 29 && has(map.getOutputFormats(), ImageFormat.HEIC);
                Size[] rec = map.getOutputSizes(MediaRecorder.class);
                boolean has4k = false;
                if (rec != null) for (Size s : rec) if (s.getWidth() == 3840 && s.getHeight() == 2160) has4k = true;
                k.v4k30 = has4k;
                Range<Integer>[] fps = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
                boolean has60 = false;
                if (fps != null) for (Range<Integer> r : fps) if (r.getLower() >= 60 && r.getUpper() >= 60) has60 = true;
                if (has60 && has4k) {
                    long min = map.getOutputMinFrameDuration(MediaRecorder.class, new Size(3840, 2160));
                    k.v4k60 = min > 0 && min <= 16_700_000L;
                }
                if (has60) {
                    long min = map.getOutputMinFrameDuration(MediaRecorder.class, new Size(1920, 1080));
                    k.v1080_60 = min > 0 && min <= 16_700_000L;
                }
            }
            if (Build.VERSION.SDK_INT >= 33) {
                k.hdrVideo = cs.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT);
                try {
                    android.hardware.camera2.params.DynamicRangeProfiles dr = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES);
                    k.hdrVideo = k.hdrVideo && dr != null && dr.getSupportedProfiles().contains(android.hardware.camera2.params.DynamicRangeProfiles.HLG10);
                } catch (Throwable t) { k.hdrVideo = false; }
            }
            if (Build.VERSION.SDK_INT >= 30) {
                Range<Float> zr = ch.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
                if (zr != null) { k.zoomMin = zr.getLower(); k.zoomMax = zr.getUpper(); }
            } else {
                Float m = ch.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
                k.zoomMax = m == null ? 1f : m;
            }
            lenses(cm, ch, id);
            if (Build.VERSION.SDK_INT >= 31) {
                try {
                    CameraExtensionCharacteristics ec = cm.getCameraExtensionCharacteristics(id);
                    for (int e : ec.getSupportedExtensions()) if (e >= 0 && e < k.ext.length) k.ext[e] = true;
                } catch (Throwable ignored) {}
            }
        } catch (Exception ignored) {}
    }

    /** The lenses as zoom steps: the physical lenses' focal lengths when the phone shows them, else common steps in the zoom range. */
    private void lenses(CameraManager cm, CameraCharacteristics ch, String id) {
        ProShot.Caps k = caps;
        float mainEq = equivMm(ch);
        List<Float> eqs = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                for (String pid : ch.getPhysicalCameraIds()) {
                    float e = equivMm(cm.getCameraCharacteristics(pid));
                    if (e > 0) eqs.add(e);
                }
            } catch (Exception ignored) {}
        }
        if (eqs.size() >= 2 && mainEq > 0) {
            // the 1× lens: the one nearest the logical camera's own view
            float one = eqs.get(0);
            for (float e : eqs) if (Math.abs(e - mainEq) < Math.abs(one - mainEq)) one = e;
            java.util.Collections.sort(eqs);
            for (float e : eqs) {
                float r = Math.round(e / one * 10f) / 10f;
                if (r < k.zoomMin - 0.05f || r > k.zoomMax + 0.05f) continue;
                if (!k.lenses.isEmpty() && Math.abs(k.lenses.get(k.lenses.size() - 1)[0] - r) < 0.15f) continue;
                k.lenses.add(new float[]{r, e});
            }
        }
        if (k.lenses.size() < 2) {
            k.lenses.clear();
            for (float r : new float[]{k.zoomMin < 0.95f ? k.zoomMin : -1, 1, 2, 3, 5, 10}) {
                if (r <= 0 || r > k.zoomMax + 0.01f) continue;
                k.lenses.add(new float[]{Math.round(r * 10) / 10f, mainEq > 0 ? mainEq * r : 0});
            }
        }
    }

    /** The lens's view as a 35-mm camera's focal length. */
    static float equivMm(CameraCharacteristics ch) {
        try {
            float[] fl = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
            SizeF ps = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
            if (fl == null || fl.length == 0 || ps == null) return 0;
            double diag = Math.hypot(ps.getWidth(), ps.getHeight());
            return diag <= 0 ? 0 : (float) (fl[0] * 43.27 / diag);
        } catch (Exception e) { return 0; }
    }

    static Size biggest(Size[] s) {
        if (s == null || s.length == 0) return null;
        Size b = s[0];
        for (Size x : s) if ((long) x.getWidth() * x.getHeight() > (long) b.getWidth() * b.getHeight()) b = x;
        return b;
    }

    /** The biggest size with this shape (w:h = aw:ah, long side first), not over maxPixels; else the biggest. */
    static Size biggestOf(Size[] s, int aw, int ah, long maxPixels) {
        if (s == null || s.length == 0) return null;
        Size best = null;
        for (Size x : s) {
            int l = Math.max(x.getWidth(), x.getHeight()), sh = Math.min(x.getWidth(), x.getHeight());
            if (Math.abs(l * ah - sh * aw) > Math.max(aw, ah) * 4) continue;
            if ((long) l * sh > maxPixels) continue;
            if (best == null || (long) l * sh > (long) best.getWidth() * best.getHeight()) best = x;
        }
        if (best != null) return best;
        Size[] copy = Arrays.copyOf(s, s.length);
        Size b = null;
        for (Size x : copy) if ((long) x.getWidth() * x.getHeight() <= maxPixels && (b == null || (long) x.getWidth() * x.getHeight() > (long) b.getWidth() * b.getHeight())) b = x;
        return b != null ? b : biggest(s);
    }

    /** A preview size of this shape near 1920 long (the screen's own sharpness). */
    static Size preview(StreamConfigurationMap map, int aw, int ah) {
        Size[] all = map == null ? null : map.getOutputSizes(SurfaceTexture.class);
        if (all == null || all.length == 0) return new Size(1440, 1080);
        Size best = null;
        for (Size x : all) {
            int l = Math.max(x.getWidth(), x.getHeight()), sh = Math.min(x.getWidth(), x.getHeight());
            if (l > 1920 || Math.abs(l * ah - sh * aw) > Math.max(aw, ah) * 4) continue;
            if (best == null || l > Math.max(best.getWidth(), best.getHeight())) best = x;
        }
        return best != null ? best : all[0];
    }

    private static boolean contains(int[] a, int v) {
        if (a == null) return false;
        for (int x : a) if (x == v) return true;
        return false;
    }

    private static boolean has(int[] a, int v) { return contains(a, v); }
}
