package com.anil.jarvis;

import android.graphics.Bitmap;
import android.graphics.PointF;
import android.graphics.Rect;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.face.Face;
import com.google.mlkit.vision.face.FaceContour;
import com.google.mlkit.vision.face.FaceDetection;
import com.google.mlkit.vision.face.FaceDetector;
import com.google.mlkit.vision.face.FaceDetectorOptions;
import com.google.mlkit.vision.face.FaceLandmark;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 👁️ What the studio sees in a photo, on the phone (ML Kit; nothing leaves the phone; camera + studio build 2):
 * faces as boxes only (nobody is named), the face's eyes / chin for passport cutting, and printed words (to find
 * number plates / addresses to hide, and to notice a document that must not be edited). Call from a worker thread.
 */
final class StudioSee {
    private StudioSee() {}

    /** Face boxes (0..1 of the picture). */
    static List<float[]> faces(Bitmap b) {
        List<float[]> out = new ArrayList<>();
        FaceDetector d = FaceDetection.getClient(new FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setMinFaceSize(0.03f)
                .build());
        try {
            List<Face> fs = Tasks.await(d.process(InputImage.fromBitmap(b, 0)), 20, TimeUnit.SECONDS);
            for (Face f : fs) {
                Rect r = f.getBoundingBox();
                float pad = r.width() * 0.12f;
                out.add(new float[]{Math.max(0, (r.left - pad) / b.getWidth()), Math.max(0, (r.top - pad * 1.6f) / b.getHeight()),
                        Math.min(1, (r.right + pad) / b.getWidth()), Math.min(1, (r.bottom + pad) / b.getHeight()), 0});
            }
        } catch (Exception ignored) {
        } finally {
            try { d.close(); } catch (Exception ignored) {}
        }
        return out;
    }

    /** {how many faces, the lowest eyes-open chance (−1 unknown), the biggest smile chance (−1 unknown)}. */
    static float[] eyes(Bitmap b) {
        float[] out = {0, -1, -1};
        FaceDetector d = FaceDetection.getClient(new FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
                .setMinFaceSize(0.08f)
                .build());
        try {
            List<Face> fs = Tasks.await(d.process(InputImage.fromBitmap(b, 0)), 15, TimeUnit.SECONDS);
            out[0] = fs.size();
            for (Face f : fs) {
                Float l = f.getLeftEyeOpenProbability(), r = f.getRightEyeOpenProbability(), s = f.getSmilingProbability();
                if (l != null && r != null) { float e = Math.min(l, r); out[1] = out[1] < 0 ? e : Math.min(out[1], e); }
                if (s != null) out[2] = Math.max(out[2], s);
            }
        } catch (Exception ignored) {
        } finally {
            try { d.close(); } catch (Exception ignored) {}
        }
        return out;
    }

    /** The biggest face with its eyes, chin and how it looks (picture pixels), or null. */
    static StudioFx.Face passportFace(Bitmap b, Rect[] boxOut) {
        FaceDetector d = FaceDetection.getClient(new FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
                .setContourMode(FaceDetectorOptions.CONTOUR_MODE_ALL)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
                .setMinFaceSize(0.1f)
                .build());
        try {
            List<Face> fs = Tasks.await(d.process(InputImage.fromBitmap(b, 0)), 20, TimeUnit.SECONDS);
            Face best = null;
            for (Face f : fs) if (best == null || f.getBoundingBox().width() > best.getBoundingBox().width()) best = f;
            if (best == null) return null;
            Rect r = best.getBoundingBox();
            if (boxOut != null && boxOut.length > 0) boxOut[0] = r;
            StudioFx.Face o = new StudioFx.Face();
            FaceLandmark le = best.getLandmark(FaceLandmark.LEFT_EYE), re = best.getLandmark(FaceLandmark.RIGHT_EYE);
            PointF a, c;
            if (le != null && re != null) { a = le.getPosition(); c = re.getPosition(); }
            else { a = new PointF(r.left + r.width() * 0.32f, r.top + r.height() * 0.4f); c = new PointF(r.left + r.width() * 0.68f, r.top + r.height() * 0.4f); }
            if (a.x > c.x) { PointF t = a; a = c; c = t; }
            o.lx = a.x; o.ly = a.y; o.rx = c.x; o.ry = c.y;
            double chin = r.bottom;
            FaceContour fc = best.getContour(FaceContour.FACE);
            if (fc != null && fc.getPoints() != null) for (PointF p : fc.getPoints()) chin = Math.max(chin, p.y);
            o.chinY = chin;
            o.fl = r.left; o.ft = r.top; o.fr = r.right; o.fb = r.bottom;
            o.yaw = best.getHeadEulerAngleY();
            o.pitch = best.getHeadEulerAngleX();
            o.leftOpen = best.getLeftEyeOpenProbability();
            o.rightOpen = best.getRightEyeOpenProbability();
            o.smile = best.getSmilingProbability();
            return o;
        } catch (Exception e) {
            return null;
        } finally {
            try { d.close(); } catch (Exception ignored) {}
        }
    }

    /** Printed words: {all text, lines with boxes (0..1)}. */
    static final class Words {
        String all = "";
        final List<String> lines = new ArrayList<>();
        final List<float[]> boxes = new ArrayList<>();
        float area;
    }

    static Words words(Bitmap b) {
        Words w = new Words();
        TextRecognizer r = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        try {
            Text t = Tasks.await(r.process(InputImage.fromBitmap(b, 0)), 20, TimeUnit.SECONDS);
            w.all = t.getText() == null ? "" : t.getText();
            double area = 0;
            for (Text.TextBlock bl : t.getTextBlocks()) {
                Rect bb = bl.getBoundingBox();
                if (bb != null) area += bb.width() * (double) bb.height();
                for (Text.Line ln : bl.getLines()) {
                    Rect x = ln.getBoundingBox();
                    if (x == null) continue;
                    w.lines.add(ln.getText());
                    float px = x.height() * 0.25f;
                    w.boxes.add(new float[]{Math.max(0, (x.left - px) / b.getWidth()), Math.max(0, (x.top - px) / b.getHeight()),
                            Math.min(1, (x.right + px) / b.getWidth()), Math.min(1, (x.bottom + px) / b.getHeight()), 0});
                }
            }
            w.area = (float) (area / ((double) b.getWidth() * b.getHeight()));
        } catch (Exception ignored) {
        } finally {
            try { r.close(); } catch (Exception ignored) {}
        }
        return w;
    }
}
