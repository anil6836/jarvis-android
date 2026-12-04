package com.anil.jarvis;

import android.content.Context;
import android.graphics.Bitmap;

import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.framework.image.ByteBufferExtractor;
import com.google.mediapipe.framework.image.MPImage;
import com.google.mediapipe.tasks.components.containers.NormalizedKeypoint;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenter;
import com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenterResult;
import com.google.mediapipe.tasks.vision.interactivesegmenter.InteractiveSegmenter;

import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.List;

/**
 * ✂️ The studio's cut-out, on the phone (₹0, no internet; camera + studio build 2, 4 Dec 2026): people with
 * MediaPipe's "selfie multiclass" model (hair, face, body, clothes together), anything else by his tap with
 * MediaPipe's "magic touch" model. Both models come inside the app (Apache-2.0, from Google's MediaPipe model page).
 * The edge is then made to follow the photo's own edges (StudioFx.guided). The photo is never kept or sent anywhere.
 */
final class StudioCut {
    private StudioCut() {}

    static final String PERSON = "studio/selfie_multiclass_256x256.tflite";
    static final String THING = "studio/magic_touch.tflite";
    static final int WORK = 768;

    static boolean has(Context c, String asset) {
        try { c.getAssets().open(asset).close(); return true; } catch (Exception e) { return false; }
    }

    /** People in the picture (0..1 each point of b). */
    static StudioRender.Mask person(Context c, Bitmap b) throws Exception {
        if (!has(c, PERSON)) throw new IllegalStateException("కట్-అవుట్ మోడల్ ఈ బిల్డ్‌లో రాలేదు");
        Bitmap s = small(b);
        ImageSegmenter seg = ImageSegmenter.createFromOptions(c, ImageSegmenter.ImageSegmenterOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(HandCam.readAsset(c, PERSON)).build())
                .setRunningMode(RunningMode.IMAGE)
                .setOutputConfidenceMasks(true)
                .setOutputCategoryMask(false)
                .build());
        float[] m;
        int mw, mh;
        try {
            MPImage img = new BitmapImageBuilder(s).build();
            ImageSegmenterResult r = seg.segment(img);
            List<MPImage> masks = r.confidenceMasks().orElse(null);
            if (masks == null || masks.isEmpty()) throw new IllegalStateException("మనిషి కనిపించలేదు");
            MPImage bgMask = masks.get(0); // (category 0 = background; people = everything else)
            mw = bgMask.getWidth();
            mh = bgMask.getHeight();
            m = floats(bgMask);
            for (int i = 0; i < m.length; i++) m[i] = 1f - m[i];
            for (MPImage k : masks) try { k.close(); } catch (Exception ignored) {}
        } finally {
            try { seg.close(); } catch (Exception ignored) {}
        }
        float max = 0;
        for (float v : m) if (v > max) max = v;
        if (max < 0.5f) { if (s != b) s.recycle(); throw new IllegalStateException("ఈ ఫోటోలో మనిషి కనిపించలేదు"); }
        StudioRender.Mask out = refine(s, m, mw, mh);
        if (s != b) s.recycle();
        return out;
    }

    /** The thing he tapped (nx, ny = 0..1 of b). */
    static StudioRender.Mask thing(Context c, Bitmap b, float nx, float ny) throws Exception {
        if (!has(c, THING)) throw new IllegalStateException("వస్తువు కట్-అవుట్ మోడల్ ఈ బిల్డ్‌లో రాలేదు");
        Bitmap s = small(b);
        InteractiveSegmenter seg = InteractiveSegmenter.createFromOptions(c, InteractiveSegmenter.InteractiveSegmenterOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(HandCam.readAsset(c, THING)).build())
                .setOutputConfidenceMasks(true)
                .setOutputCategoryMask(false)
                .build());
        float[] m;
        int mw, mh;
        try {
            MPImage img = new BitmapImageBuilder(s).build();
            ImageSegmenterResult r = seg.segment(img, InteractiveSegmenter.RegionOfInterest.create(NormalizedKeypoint.create(nx, ny)));
            List<MPImage> masks = r.confidenceMasks().orElse(null);
            if (masks == null || masks.isEmpty()) throw new IllegalStateException("అక్కడ వస్తువు దొరకలేదు");
            MPImage fg = masks.get(masks.size() - 1);
            mw = fg.getWidth();
            mh = fg.getHeight();
            m = floats(fg);
            for (MPImage k : masks) try { k.close(); } catch (Exception ignored) {}
        } finally {
            try { seg.close(); } catch (Exception ignored) {}
        }
        // (if the model gave "not the thing" instead, the tapped point says so: turn it round)
        int tx = Math.max(0, Math.min(mw - 1, Math.round(nx * (mw - 1)))), ty = Math.max(0, Math.min(mh - 1, Math.round(ny * (mh - 1))));
        if (m[ty * mw + tx] < 0.5f) for (int i = 0; i < m.length; i++) m[i] = 1f - m[i];
        StudioRender.Mask out = refine(s, m, mw, mh);
        if (s != b) s.recycle();
        return out;
    }

    private static Bitmap small(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight(), big = Math.max(w, h);
        if (big <= WORK) return b;
        float k = WORK / (float) big;
        return Bitmap.createScaledBitmap(b, Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)), true);
    }

    private static float[] floats(MPImage img) {
        FloatBuffer f = ByteBufferExtractor.extract(img).order(ByteOrder.nativeOrder()).asFloatBuffer();
        float[] m = new float[img.getWidth() * img.getHeight()];
        f.get(m, 0, Math.min(m.length, f.remaining()));
        return m;
    }

    /** The model's edge made to follow the photo's own edges. */
    static StudioRender.Mask refine(Bitmap s, float[] m, int mw, int mh) {
        Bitmap g = s.getWidth() == mw && s.getHeight() == mh ? s : Bitmap.createScaledBitmap(s, mw, mh, true);
        int[] px = new int[mw * mh];
        g.getPixels(px, 0, mw, 0, 0, mw, mh);
        if (g != s) g.recycle();
        float[] I = new float[mw * mh];
        for (int i = 0; i < I.length; i++) I[i] = StudioFx.luma(px[i]) / 255f;
        float[] q = StudioFx.guided(I, m, mw, mh, Math.max(2, Math.max(mw, mh) / 160), 1e-3f);
        StudioFx.firm(q, 0.3f);
        return new StudioRender.Mask(q, mw, mh);
    }

    /** The highest row (0..1) where the cut-out is, between x0..x1 (0..1): the top of the head for passport photos. */
    static float top(StudioRender.Mask k, float x0, float x1) {
        int a = Math.max(0, Math.round(x0 * k.w)), b = Math.min(k.w, Math.round(x1 * k.w));
        for (int y = 0; y < k.h; y++) {
            int hits = 0;
            for (int x = a; x < b; x++) if (k.m[y * k.w + x] > 0.5f) hits++;
            if (hits >= Math.max(2, (b - a) / 12)) return y / (float) k.h;
        }
        return -1;
    }
}
