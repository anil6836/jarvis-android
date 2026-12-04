package com.anil.jarvis;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * 🔊 Sound for the video editor (camera + studio build 9): a clip's / a song's sound decoded on the phone into
 * plain samples (44.1 kHz stereo after MovieSense.toStereo44), and the finished mix made into AAC for the MP4.
 */
final class AudioPcm {
    private AudioPcm() {}

    /** The sound of u from startUs to endUs (endUs ≤ 0 = to the end) as 44.1 kHz stereo shorts; null when it has none. */
    static short[] decode(Context c, Uri u, long startUs, long endUs, VideoIn.Stop stop) throws IOException {
        MediaExtractor x = new MediaExtractor();
        MediaCodec dec = null;
        try {
            x.setDataSource(c, u, null);
            int t = -1;
            MediaFormat f = null;
            for (int i = 0; i < x.getTrackCount(); i++) {
                MediaFormat ff = x.getTrackFormat(i);
                String m = ff.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) { t = i; f = ff; break; }
            }
            if (t < 0) return null;
            x.selectTrack(t);
            if (startUs > 0) x.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            dec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            dec.configure(f, null, null, 0);
            dec.start();
            int rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE), ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            ShortList out = new ShortList();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inDone = false;
            long idle = System.currentTimeMillis();
            while (true) {
                if (stop != null && stop.stop()) return null;
                if (!inDone) {
                    int ii = dec.dequeueInputBuffer(5_000);
                    if (ii >= 0) {
                        ByteBuffer b = dec.getInputBuffer(ii);
                        int n = b == null ? -1 : x.readSampleData(b, 0);
                        long st = x.getSampleTime();
                        if (n < 0 || (endUs > 0 && st > endUs + 200_000)) { dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true; }
                        else { dec.queueInputBuffer(ii, 0, n, st, 0); x.advance(); }
                    }
                }
                int oi = dec.dequeueOutputBuffer(info, 5_000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = dec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    continue;
                }
                if (oi >= 0) {
                    idle = System.currentTimeMillis();
                    ByteBuffer b = dec.getOutputBuffer(oi);
                    long pts = info.presentationTimeUs;
                    if (b != null && info.size > 0) {
                        b.position(info.offset);
                        b.limit(info.offset + info.size);
                        ShortBuffer sb = b.order(ByteOrder.nativeOrder()).asShortBuffer();
                        int n = sb.remaining();
                        int frames = n / Math.max(1, ch);
                        long frameUs = 1_000_000L / Math.max(1, rate);
                        // keep only the samples inside [startUs, endUs]
                        int from = 0, to = frames;
                        if (pts < startUs) from = (int) Math.min(frames, (startUs - pts) / frameUs);
                        if (endUs > 0 && pts + (long) frames * frameUs > endUs) to = (int) Math.max(0, Math.min(frames, (endUs - pts) / frameUs));
                        if (to > from) {
                            short[] tmp = new short[n];
                            sb.get(tmp);
                            out.add(tmp, from * ch, (to - from) * ch);
                        }
                    }
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    dec.releaseOutputBuffer(oi, false);
                    if (eos || (endUs > 0 && pts > endUs)) break;
                } else if (System.currentTimeMillis() - idle > 8000) break;
            }
            short[] raw = out.toArray();
            if (raw.length == 0) return null;
            return MovieSense.toStereo44(raw, rate, ch);
        } finally {
            if (dec != null) { try { dec.stop(); } catch (Exception ignored) {} try { dec.release(); } catch (Exception ignored) {} }
            x.release();
        }
    }

    /** The mix as AAC (128 kbps): the samples ready to write beside the video, and their format. */
    static final class Aac {
        MediaFormat format;
        final List<byte[]> data = new ArrayList<>();
        final List<Long> times = new ArrayList<>();
        final List<Integer> flags = new ArrayList<>();
        int next;

        /** Writes the samples up to the video time reached. */
        void until(long videoUs, VideoOut out) {
            if (!out.ready()) return;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (next < data.size() && times.get(next) <= videoUs) {
                byte[] d = data.get(next);
                ByteBuffer b = ByteBuffer.wrap(d);
                info.set(0, d.length, times.get(next), flags.get(next));
                out.audio(b, info);
                next++;
            }
        }
    }

    static Aac encode(short[] stereo, VideoIn.Stop stop) throws IOException {
        MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, MovieSense.RATE, 2);
        f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        f.setInteger(MediaFormat.KEY_BIT_RATE, 128_000);
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
        MediaCodec enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        Aac out = new Aac();
        try {
            enc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            enc.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int pos = 0; // (shorts)
            boolean inDone = false;
            long idle = System.currentTimeMillis();
            while (true) {
                if (stop != null && stop.stop()) throw new IOException("stopped");
                if (!inDone) {
                    int ii = enc.dequeueInputBuffer(5_000);
                    if (ii >= 0) {
                        ByteBuffer b = enc.getInputBuffer(ii);
                        if (b == null) continue;
                        b.clear();
                        int room = b.remaining() / 2 / 2 * 2; // (whole stereo frames)
                        int n = Math.min(room, stereo.length - pos);
                        long pts = (long) (pos / 2) * 1_000_000L / MovieSense.RATE;
                        if (n <= 0) { enc.queueInputBuffer(ii, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true; }
                        else {
                            b.order(ByteOrder.nativeOrder()).asShortBuffer().put(stereo, pos, n);
                            enc.queueInputBuffer(ii, 0, n * 2, pts, 0);
                            pos += n;
                        }
                    }
                }
                int oi = enc.dequeueOutputBuffer(info, 5_000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { out.format = enc.getOutputFormat(); continue; }
                if (oi >= 0) {
                    idle = System.currentTimeMillis();
                    ByteBuffer b = enc.getOutputBuffer(oi);
                    boolean config = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                    if (!config && b != null && info.size > 0) {
                        byte[] d = new byte[info.size];
                        b.position(info.offset);
                        b.get(d);
                        out.data.add(d);
                        out.times.add(info.presentationTimeUs);
                        out.flags.add(info.flags & ~MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    }
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    enc.releaseOutputBuffer(oi, false);
                    if (eos) break;
                } else if (System.currentTimeMillis() - idle > 8000) break;
            }
        } finally {
            try { enc.stop(); } catch (Exception ignored) {}
            enc.release();
        }
        if (out.format == null || out.data.isEmpty()) return null;
        return out;
    }

    /** A growing short array. */
    static final class ShortList {
        private short[] a = new short[1 << 16];
        private int n;

        void add(short[] src, int from, int len) {
            if (n + len > a.length) a = java.util.Arrays.copyOf(a, Math.max(a.length * 2, n + len));
            System.arraycopy(src, from, a, n, len);
            n += len;
        }

        short[] toArray() { return java.util.Arrays.copyOf(a, n); }
    }
}
