package com.anil.jarvis;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Build;
import android.view.Surface;

import java.io.FileDescriptor;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;

/**
 * 🎞️ Pictures → an MP4 (camera + studio build 8: ⏱️ time-lapse, 🏃 hyperlapse, 🎯 follow): the phone's own H.264
 * encoder fed by drawing each picture on its input surface, the times set by us (a time-lapse frame every 1/30 s
 * however far apart they were taken), optionally the original sound copied in beside it. Everything on the phone.
 */
final class VideoOut {
    private final MediaCodec enc;
    private final MediaMuxer mux;
    private final Surface in;
    private final int w, h;
    private final MediaFormat audioFormat;
    private final Thread drainer;
    private final ArrayDeque<Long> times = new ArrayDeque<>();
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private int videoTrack = -1, audioTrack = -1;
    private volatile boolean started, ended;
    private volatile long lastVideoUs = -1;
    private volatile Throwable failed;
    private int posted;

    /** w, h even; deg = the turn players apply (0 when the pictures are already upright); audio = a track to copy in (or null). */
    VideoOut(FileDescriptor fd, int w, int h, int fps, int deg, MediaFormat audio) throws IOException {
        this.w = w & ~1;
        this.h = h & ~1;
        audioFormat = audio;
        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, this.w, this.h);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, Math.max(2_000_000, (int) Math.min(40_000_000L, (long) this.w * this.h * 8L)));
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        if (Build.VERSION.SDK_INT >= 29) f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0); // (frames come out in order: our times stay right)
        enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        enc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        in = enc.createInputSurface();
        enc.start();
        mux = new MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        if (deg != 0) mux.setOrientationHint(deg);
        drainer = new Thread(this::drain, "jarvis-videoout");
        drainer.start();
    }

    int width() { return w; }
    int height() { return h; }
    int frames() { return posted; }

    /** One picture shown at ptsUs (from the video's start). Blocks while the encoder is full. */
    void frame(Bitmap b, long ptsUs) throws Exception {
        if (failed != null) throw new IOException("encoder", failed);
        synchronized (times) { times.addLast(ptsUs); }
        Canvas c = Build.VERSION.SDK_INT >= 23 ? in.lockHardwareCanvas() : in.lockCanvas(null);
        try {
            c.drawBitmap(b, null, new Rect(0, 0, w, h), paint);
        } finally {
            in.unlockCanvasAndPost(c);
        }
        posted++;
    }

    /** Can sound be written now (the file has started)? */
    boolean ready() { return started; }

    /** The newest video time written (µs), −1 before the first. */
    long videoUs() { return lastVideoUs; }

    /** One piece of the original sound (copied as it is). */
    void audio(ByteBuffer buf, MediaCodec.BufferInfo info) {
        if (!started || audioTrack < 0) return;
        synchronized (mux) { mux.writeSampleData(audioTrack, buf, info); }
    }

    /** No more pictures: the file is finished. */
    void finish() throws Exception {
        try { enc.signalEndOfInputStream(); } catch (Exception ignored) {}
        drainer.join(15_000);
        ended = true;
        try { enc.stop(); } catch (Exception ignored) {}
        enc.release();
        in.release();
        if (started) { synchronized (mux) { mux.stop(); } }
        mux.release();
        if (failed != null) throw new IOException("encoder", failed);
        if (!started) throw new IOException("no frames");
    }

    /** Gives up (the file is left incomplete; the caller deletes it). */
    void abandon() {
        ended = true;
        try { enc.signalEndOfInputStream(); } catch (Exception ignored) {}
        try { drainer.join(3000); } catch (Exception ignored) {}
        try { enc.stop(); } catch (Exception ignored) {}
        try { enc.release(); } catch (Exception ignored) {}
        try { in.release(); } catch (Exception ignored) {}
        try { if (started) mux.stop(); } catch (Exception ignored) {}
        try { mux.release(); } catch (Exception ignored) {}
    }

    private void drain() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        try {
            while (!ended) {
                int i = enc.dequeueOutputBuffer(info, 10_000);
                if (i == MediaCodec.INFO_TRY_AGAIN_LATER) continue;
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    synchronized (mux) {
                        videoTrack = mux.addTrack(enc.getOutputFormat());
                        if (audioFormat != null) { try { audioTrack = mux.addTrack(audioFormat); } catch (Exception e) { audioTrack = -1; } }
                        mux.start();
                        started = true;
                    }
                    continue;
                }
                if (i < 0) continue;
                ByteBuffer buf = enc.getOutputBuffer(i);
                boolean config = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                if (!config && info.size > 0 && started && buf != null) {
                    Long t;
                    synchronized (times) { t = times.pollFirst(); }
                    long pts = t == null ? Math.max(0, lastVideoUs + 33_333) : Math.max(t, lastVideoUs + 1);
                    info.presentationTimeUs = pts;
                    buf.position(info.offset);
                    buf.limit(info.offset + info.size);
                    synchronized (mux) { mux.writeSampleData(videoTrack, buf, info); }
                    lastVideoUs = pts;
                }
                boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                enc.releaseOutputBuffer(i, false);
                if (eos) break;
            }
        } catch (Throwable t) {
            if (!ended) failed = t;
        }
    }
}
