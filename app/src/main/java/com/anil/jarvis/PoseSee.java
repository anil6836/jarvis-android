package com.anil.jarvis;

import android.content.Context;
import android.graphics.Bitmap;

import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker;
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult;

import java.util.ArrayList;
import java.util.List;

/**
 * 🧍 Bodies in a picture, on the phone (camera + studio build 3): MediaPipe's pose landmarker "lite" (Apache-2.0,
 * inside the app) → our 13 body points per person (ShotSense.Body), up to 4 people, biggest first. Used for the
 * pose tips, the feet-cut tip, director mode and "ఈ ఫోటో లాగా తీయి". Nobody is identified; nothing is kept.
 * One instance per screen; call from one worker thread; close() when done.
 */
final class PoseSee implements AutoCloseable {
    static final String MODEL = "studio/pose_landmarker_lite.task";

    private final PoseLandmarker pl;

    static boolean available(Context c) { return StudioCut.has(c, MODEL); }

    PoseSee(Context c) throws Exception {
        pl = PoseLandmarker.createFromOptions(c, PoseLandmarker.PoseLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(HandCam.readAsset(c, MODEL)).build())
                .setRunningMode(RunningMode.IMAGE)
                .setNumPoses(4)
                .setMinPoseDetectionConfidence(0.5f)
                .setMinPosePresenceConfidence(0.5f)
                .build());
    }

    /** The bodies in b (biggest first; empty when none). */
    List<ShotSense.Body> bodies(Bitmap b) {
        List<ShotSense.Body> out = new ArrayList<>();
        PoseLandmarkerResult r = pl.detect(new BitmapImageBuilder(b).build());
        if (r == null) return out;
        for (List<NormalizedLandmark> lm : r.landmarks()) {
            if (lm.size() < 33) continue;
            ShotSense.Body body = new ShotSense.Body();
            for (int i = 0; i < 13; i++) {
                NormalizedLandmark p = lm.get(ShotSense.MP[i]);
                body.x[i] = p.x();
                body.y[i] = p.y();
                float vis = p.visibility().orElse(1f);
                boolean inside = p.x() >= -0.02f && p.x() <= 1.02f && p.y() >= -0.02f && p.y() <= 1.02f;
                body.v[i] = inside ? vis : Math.min(vis, 0.2f);
            }
            out.add(body);
        }
        out.sort((a, c) -> Float.compare(size(c), size(a)));
        return out;
    }

    private static float size(ShotSense.Body b) {
        return Math.abs((b.y[ShotSense.LH] + b.y[ShotSense.RH]) / 2 - b.y[ShotSense.NOSE]) + Math.abs(b.x[ShotSense.LS] - b.x[ShotSense.RS]);
    }

    @Override public void close() { try { pl.close(); } catch (Exception ignored) {} }
}
