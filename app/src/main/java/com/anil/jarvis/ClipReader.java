package com.anil.jarvis;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;

import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * 🎞️ One clip read forward for the video editor (camera + studio build 9): asked for "the picture at source time t",
 * it decodes up to t (frames in between are skipped without turning them into pictures) and gives the upright part
 * that fills the video (with ✋ steadying offsets when he chose them). Two can be open during a cross-fade.
 */
final class ClipReader implements AutoCloseable {
    final VideoIn info;
    private final MediaExtractor x = new MediaExtractor();
    private final MediaCodec dec;
    private final MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
    private final VideoIn.Frame frame;
    private final Bitmap out;
    private final int[] px;
    private final int ow, oh;
    private final long frameUs;
    private boolean inDone, outDone, have;
    private long curPts = Long.MIN_VALUE;
    /** (steadying) per frame: pts → crop offsets in upright pixels. */
    long[] stPts;
    float[] stX, stY;
    /** (📱 reel follow, 14 Dec) per frame: pts → where the person is across (0..1); the crop keeps them in. */
    long[] fwPts;
    float[] fwX;

    ClipReader(Context c, Uri u, long startUs, int ow, int oh) throws IOException {
        info = new VideoIn(c, u);
        if (info.hdr) throw new IOException("hdr");
        this.ow = ow;
        this.oh = oh;
        frameUs = (long) (1_000_000 / Math.max(1f, info.fps));
        x.setDataSource(c, u, null);
        int t = -1;
        for (int i = 0; i < x.getTrackCount(); i++) {
            String m = x.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (m != null && m.startsWith("video/")) { t = i; break; }
        }
        if (t < 0) throw new IOException("no video");
        x.selectTrack(t);
        MediaFormat f = x.getTrackFormat(t);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
        dec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        dec.configure(f, null, null, 0);
        dec.start();
        if (startUs > 0) x.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        frame = info.new Frame();
        out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888);
        px = new int[ow * oh];
    }

    /** The picture at source time srcUs (the last one when the clip ended); the same bitmap is reused. */
    Bitmap at(long srcUs) throws IOException {
        if (have && (curPts >= srcUs - frameUs / 2 || outDone)) return out;
        long idle = System.currentTimeMillis();
        while (!outDone) {
            if (!inDone) {
                int ii = dec.dequeueInputBuffer(2_000);
                if (ii >= 0) {
                    ByteBuffer b = dec.getInputBuffer(ii);
                    int n = b == null ? -1 : x.readSampleData(b, 0);
                    if (n < 0) { dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true; }
                    else { dec.queueInputBuffer(ii, 0, n, x.getSampleTime(), 0); x.advance(); }
                }
            }
            int oi = dec.dequeueOutputBuffer(bi, 5_000);
            if (oi >= 0) {
                idle = System.currentTimeMillis();
                boolean eos = (bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                long pts = bi.presentationTimeUs;
                boolean show = bi.size > 0 && pts >= srcUs - frameUs / 2;
                if (show || (eos && !have)) {
                    Image img = null;
                    try { img = dec.getOutputImage(oi); } catch (Exception ignored) {}
                    if (img != null) {
                        try { draw(img, pts); } finally { img.close(); }
                        have = true;
                        curPts = pts;
                    }
                }
                dec.releaseOutputBuffer(oi, false);
                if (eos) outDone = true;
                if (show && have) return out;
            } else if (System.currentTimeMillis() - idle > 8000) {
                throw new IOException("decoder stuck");
            }
        }
        if (!have) throw new IOException("no frames");
        return out;
    }

    /** The upright frame cut to the video's shape (cover), moved by the steadying offset when there is one. */
    private void draw(Image img, long pts) {
        int W = info.uprightW(), H = info.uprightH();
        double k = Math.max(ow / (double) W, oh / (double) H);
        float margin = stPts != null ? 0.9f : 1f; // (steadying needs room to move)
        float cw = (float) (ow / k * margin), ch = (float) (oh / k * margin);
        float l = (W - cw) / 2, t = (H - ch) / 2;
        if (fwPts != null && fwPts.length > 0) {
            int lo = 0, hi = fwPts.length - 1;
            while (lo < hi) { int m = (lo + hi) >>> 1; if (fwPts[m] < pts) lo = m + 1; else hi = m; }
            l = Math.max(0, Math.min(W - cw, fwX[lo] * W - cw / 2));
        } else if (stPts != null) {
            int i = nearest(pts);
            l = Math.max(0, Math.min(W - cw, l + stX[i]));
            t = Math.max(0, Math.min(H - ch, t + stY[i]));
        }
        frame.img = img;
        try { frame.upright(l, t, cw, ch, out, px); } finally { frame.img = null; }
    }

    private int nearest(long pts) {
        int lo = 0, hi = stPts.length - 1;
        while (lo < hi) { int m = (lo + hi) >>> 1; if (stPts[m] < pts) lo = m + 1; else hi = m; }
        if (lo > 0 && Math.abs(stPts[lo - 1] - pts) < Math.abs(stPts[lo] - pts)) lo--;
        return lo;
    }

    @Override public void close() {
        try { dec.stop(); } catch (Exception ignored) {}
        try { dec.release(); } catch (Exception ignored) {}
        x.release();
        out.recycle();
    }

    // ================================================================ ✋ steadying / ✂️ shaky parts: the clip's small moves

    /** Per frame of [inUs, outUs]: {pts…}, {dx…}, {dy…} (upright small pixels, 128 wide) and the small width. */
    static Object[] moves(Context c, Uri u, long inUs, long outUs, VideoIn.Stop stop) throws Exception {
        VideoIn v = new VideoIn(c, u);
        if (v.hdr) throw new IOException("hdr");
        final int gw = v.w >= v.h ? 128 : 72, gh = v.w >= v.h ? 72 : 128;
        final java.util.ArrayList<long[]> pts = new java.util.ArrayList<>();
        final java.util.ArrayList<float[]> mv = new java.util.ArrayList<>();
        final float[][] prev = {null};
        v.run((i, t, f) -> {
            if (t < inUs) return true;
            if (outUs > 0 && t > outUs) return false;
            float[] g = f.gray(gw, gh);
            float[] d = new float[]{0, 0};
            if (prev[0] != null) { float[] s = ProExtras.shift(prev[0], g, gw, gh, 6); d = ProExtras.upright(s[0], s[1], v.rotation); }
            prev[0] = g;
            pts.add(new long[]{t});
            mv.add(d);
            return true;
        }, stop);
        int n = pts.size();
        long[] p = new long[n];
        float[] dx = new float[n], dy = new float[n];
        for (int i = 0; i < n; i++) { p[i] = pts.get(i)[0]; dx[i] = mv.get(i)[0]; dy[i] = mv.get(i)[1]; }
        int smallW = v.rotation % 180 == 0 ? gw : gh;
        return new Object[]{p, dx, dy, smallW, v.uprightW(), v.fps};
    }

    /** 📱 Keeps the person (cx 0..1 across, per pts) inside the cut of a reel; replaces steadying. */
    void follow(long[] pts, float[] cx) {
        if (pts == null || cx == null || pts.length == 0 || pts.length != cx.length) return;
        fwPts = pts;
        fwX = cx;
    }

    /** Turns moves() into this reader's steadying offsets (upright pixels). */
    void steady(Object[] m) {
        long[] p = (long[]) m[0];
        float[] dx = (float[]) m[1], dy = (float[]) m[2];
        int smallW = (int) m[3], W = (int) m[4];
        if (p.length < 3) return;
        float k = W / (float) smallW;
        float[] px = ProExtras.cumulative(dx), py = ProExtras.cumulative(dy);
        float[] ox = ProExtras.offsets(px, ProExtras.smooth(px, 12), 0.05f * smallW), oy = ProExtras.offsets(py, ProExtras.smooth(py, 12), 0.05f * smallW);
        stPts = p;
        stX = new float[p.length];
        stY = new float[p.length];
        for (int i = 0; i < p.length; i++) { stX[i] = ox[i] * k; stY[i] = oy[i] * k; }
    }
}
