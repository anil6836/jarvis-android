package com.anil.jarvis;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;

import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * 🎞️ A video's frames one by one (camera + studio build 8: 🏃 hyperlapse, 🎯 follow, 🎬 "ఈ వీడియో లాగా"): the
 * phone's own decoder, each frame handed over as YUV; turned into small grey pictures or upright colour pictures
 * only when asked (most frames are skipped cheaply). Plus the original sound, copied as it is. On the phone only.
 */
final class VideoIn {
    interface Frames {
        /** Frame i at ptsUs; f is valid only during the call. Return false to stop. */
        boolean on(int i, long ptsUs, Frame f) throws Exception;
    }

    interface Stop { boolean stop(); }

    final int w, h, rotation;
    final long durationUs;
    final float fps;
    final boolean hdr;
    final MediaFormat videoFormat, audioFormat;
    private final Context ctx;
    private final Uri uri;
    private final int vTrack, aTrack;

    VideoIn(Context c, Uri u) throws IOException {
        ctx = c;
        uri = u;
        MediaExtractor x = new MediaExtractor();
        try {
            x.setDataSource(c, u, null);
            int vt = -1, at = -1;
            MediaFormat vf = null, af = null;
            for (int i = 0; i < x.getTrackCount(); i++) {
                MediaFormat f = x.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m == null) continue;
                if (vt < 0 && m.startsWith("video/")) { vt = i; vf = f; }
                else if (at < 0 && m.startsWith("audio/")) { at = i; af = f; }
            }
            if (vt < 0) throw new IOException("ఇది వీడియో కాదు");
            vTrack = vt;
            aTrack = at;
            videoFormat = vf;
            audioFormat = af;
            w = vf.getInteger(MediaFormat.KEY_WIDTH);
            h = vf.getInteger(MediaFormat.KEY_HEIGHT);
            durationUs = vf.containsKey(MediaFormat.KEY_DURATION) ? vf.getLong(MediaFormat.KEY_DURATION) : 0;
            float r = 30;
            try { if (vf.containsKey(MediaFormat.KEY_FRAME_RATE)) r = vf.getInteger(MediaFormat.KEY_FRAME_RATE); } catch (Exception e) { try { r = vf.getFloat(MediaFormat.KEY_FRAME_RATE); } catch (Exception ignored) {} }
            fps = r > 1 && r < 241 ? r : 30;
            boolean high = false;
            try {
                if (vf.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) {
                    int t = vf.getInteger(MediaFormat.KEY_COLOR_TRANSFER);
                    high = t == MediaFormat.COLOR_TRANSFER_HLG || t == MediaFormat.COLOR_TRANSFER_ST2084;
                }
            } catch (Exception ignored) {}
            hdr = high;
        } finally {
            x.release();
        }
        int rot = 0;
        MediaMetadataRetriever mr = new MediaMetadataRetriever();
        try {
            mr.setDataSource(c, u);
            String s = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
            if (s != null) rot = Integer.parseInt(s.trim());
        } catch (Exception ignored) {
        } finally {
            try { mr.release(); } catch (Exception ignored) {}
        }
        rotation = ((rot % 360) + 360) % 360;
    }

    /** The upright size (what a player shows). */
    int uprightW() { return rotation == 90 || rotation == 270 ? h : w; }
    int uprightH() { return rotation == 90 || rotation == 270 ? w : h; }

    int frameCount() { return (int) Math.max(1, Math.round(durationUs / 1e6 * fps)); }

    /** Decodes every frame in order. */
    void run(Frames cb, Stop stop) throws Exception {
        MediaExtractor x = new MediaExtractor();
        MediaCodec dec = null;
        try {
            x.setDataSource(ctx, uri, null);
            x.selectTrack(vTrack);
            MediaFormat f = x.getTrackFormat(vTrack);
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            dec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            dec.configure(f, null, null, 0);
            dec.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inDone = false;
            int index = 0;
            Frame frame = new Frame();
            long idleSince = System.currentTimeMillis();
            while (true) {
                if (stop != null && stop.stop()) return;
                if (!inDone) {
                    int ii = dec.dequeueInputBuffer(5_000);
                    if (ii >= 0) {
                        ByteBuffer b = dec.getInputBuffer(ii);
                        int n = b == null ? -1 : x.readSampleData(b, 0);
                        if (n < 0) { dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true; }
                        else { dec.queueInputBuffer(ii, 0, n, x.getSampleTime(), 0); x.advance(); }
                    }
                }
                int oi = dec.dequeueOutputBuffer(info, 5_000);
                if (oi >= 0) {
                    idleSince = System.currentTimeMillis();
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    if (info.size > 0 || !eos) {
                        Image img = null;
                        try { img = dec.getOutputImage(oi); } catch (Exception ignored) {}
                        boolean go = true;
                        if (img != null) {
                            frame.img = img;
                            try { go = cb.on(index, info.presentationTimeUs, frame); } finally { frame.img = null; img.close(); }
                            index++;
                        }
                        dec.releaseOutputBuffer(oi, false);
                        if (!go) return;
                    } else dec.releaseOutputBuffer(oi, false);
                    if (eos) return;
                } else if (System.currentTimeMillis() - idleSince > 10_000) {
                    throw new IOException("decoder stuck");
                }
            }
        } finally {
            if (dec != null) { try { dec.stop(); } catch (Exception ignored) {} try { dec.release(); } catch (Exception ignored) {} }
            x.release();
        }
    }

    /** One decoded frame: small grey or upright colour pictures from it. */
    final class Frame {
        Image img;
        private byte[] yb, ub, vb;

        /** A gw × gh grey picture (not turned: the decoder's own way round). */
        float[] gray(int gw, int gh) {
            Image.Plane p = img.getPlanes()[0];
            Rect cr = img.getCropRect();
            ByteBuffer Y = p.getBuffer();
            int rs = p.getRowStride(), ps = p.getPixelStride();
            int cw = cr.width(), ch = cr.height();
            float[] g = new float[gw * gh];
            for (int gy = 0; gy < gh; gy++) {
                int y0 = cr.top + gy * ch / gh, y1 = cr.top + Math.max(gy * ch / gh + 1, (gy + 1) * ch / gh);
                int sy = Math.max(1, (y1 - y0) / 3);
                for (int gx = 0; gx < gw; gx++) {
                    int x0 = cr.left + gx * cw / gw, x1 = cr.left + Math.max(gx * cw / gw + 1, (gx + 1) * cw / gw);
                    int sx = Math.max(1, (x1 - x0) / 3);
                    int s = 0, n = 0;
                    for (int yy = y0; yy < y1; yy += sy) for (int xx = x0; xx < x1; xx += sx) { s += Y.get(yy * rs + xx * ps) & 255; n++; }
                    g[gy * gw + gx] = n == 0 ? 0 : s / (float) n;
                }
            }
            return g;
        }

        /**
         * The upright picture's part (ul, ut, uw, uh in upright pixels) drawn into out (ow × oh pixels), into the
         * bitmap given (ow × oh, ARGB, mutable).
         */
        void upright(float ul, float ut, float uw, float uh, Bitmap out, int[] px) {
            int ow = out.getWidth(), oh = out.getHeight();
            Image.Plane[] pl = img.getPlanes();
            Rect cr = img.getCropRect();
            yb = copy(pl[0].getBuffer(), yb);
            ub = copy(pl[1].getBuffer(), ub);
            vb = copy(pl[2].getBuffer(), vb);
            int yrs = pl[0].getRowStride(), yps = pl[0].getPixelStride(), crs = pl[1].getRowStride(), cps = pl[1].getPixelStride();
            int W = cr.width(), H = cr.height(), L = cr.left, T = cr.top;
            float sx = uw / ow, sy = uh / oh;
            int ylen = yb.length, clen = Math.min(ub.length, vb.length);
            for (int oy = 0; oy < oh; oy++) {
                float uy = ut + (oy + 0.5f) * sy;
                for (int ox = 0; ox < ow; ox++) {
                    float ux = ul + (ox + 0.5f) * sx;
                    int dx, dy;
                    switch (rotation) {
                        case 90: dx = (int) uy; dy = H - 1 - (int) ux; break;
                        case 180: dx = W - 1 - (int) ux; dy = H - 1 - (int) uy; break;
                        case 270: dx = W - 1 - (int) uy; dy = (int) ux; break;
                        default: dx = (int) ux; dy = (int) uy;
                    }
                    dx = Math.max(0, Math.min(W - 1, dx)) + L;
                    dy = Math.max(0, Math.min(H - 1, dy)) + T;
                    int yi = dy * yrs + dx * yps, ci = (dy >> 1) * crs + (dx >> 1) * cps;
                    int Yv = yi < ylen ? yb[yi] & 255 : 0;
                    int Uv = ci < clen ? ub[ci] & 255 : 128, Vv = ci < clen ? vb[ci] & 255 : 128;
                    px[oy * ow + ox] = ProExtras.video709(Yv, Uv, Vv);
                }
            }
            out.setPixels(px, 0, ow, 0, 0, ow, oh);
        }

        private byte[] copy(ByteBuffer b, byte[] into) {
            ByteBuffer d = b.duplicate();
            d.position(0);
            int n = d.remaining();
            if (into == null || into.length != n) into = new byte[n];
            d.get(into, 0, n);
            return into;
        }
    }

    // ================================================================ the sound, copied as it is

    /** Copies the original sound into out, up to the video time reached (call often; once at the end with Long.MAX_VALUE). */
    final class Sound implements AutoCloseable {
        private final MediaExtractor x = new MediaExtractor();
        private final ByteBuffer buf = ByteBuffer.allocateDirect(1 << 20);
        private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        private final long offsetUs;
        private boolean done;

        Sound(long offsetUs) throws IOException {
            this.offsetUs = offsetUs;
            x.setDataSource(ctx, uri, null);
            if (aTrack >= 0) x.selectTrack(aTrack); else done = true;
        }

        void until(long videoUs, VideoOut out) {
            if (done || !out.ready()) return;
            while (true) {
                long t = x.getSampleTime();
                if (t < 0) { done = true; return; }
                long rel = t - offsetUs;
                if (rel > videoUs) return;
                buf.clear();
                int n = x.readSampleData(buf, 0);
                if (n < 0) { done = true; return; }
                if (rel >= 0) {
                    info.set(0, n, rel, (x.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                    buf.position(0);
                    buf.limit(n);
                    out.audio(buf, info);
                }
                x.advance();
            }
        }

        @Override public void close() { x.release(); }
    }
}
