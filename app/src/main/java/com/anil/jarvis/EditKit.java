package com.anil.jarvis;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 📦 ఎడిట్ కిట్ (15 Dec, his "A,B,C కూడా చేయి" — B): a project's pieces in one folder (Download/Jarvis/kit/…) for ANY
 * video editor: each clip cut to its moment (copied as it is, no quality lost), the photos, the 🗺️ / 📊 cards, grids
 * and stop-motion as short videos, the Telugu title / captions as see-through stickers (drawn by the phone, so the
 * letters are always right), his song or Jarvis's own music, the narration, subtitles (.srt) and a Telugu README with
 * the order, seconds and beat times. His originals are never changed.
 */
final class EditKit {
    private EditKit() {}

    static final class Kit {
        String where = "";
        final List<Uri> pieces = new ArrayList<>();
        final List<String> mimes = new ArrayList<>();
        int stickers;
        boolean music, narr, subs;
    }

    static Kit make(Context c, MovieSense.Project pj, MovieMaker.Progress pr) throws Exception {
        if (Build.VERSION.SDK_INT < 29) throw new IllegalStateException("ఎడిట్ కిట్‌కి Android 10 లేదా కొత్తది కావాలి");
        String folder = "Jarvis/kit/" + safe(pj.title) + "_" + StudioRender.stamp();
        Kit k = new Kit();
        k.where = "Download/" + folder;
        MovieSense.Theme th = MovieSense.theme(pj.theme);
        long[] starts = MovieSense.starts(pj, th);
        long total = MovieSense.totalMs(pj, th);
        StringBuilder rd = new StringBuilder();
        rd.append("📦 Jarvis ఎడిట్ కిట్ — ").append(pj.title.isEmpty() ? "వీడియో" : pj.title).append('\n');
        if (!pj.end.isEmpty()) rd.append(pj.end).append('\n');
        rd.append(pj.items.size()).append(" ముక్కలు · Jarvis వీడియోలో మొత్తం సుమారు ").append(MovieSense.clock(total)).append(" · ఆకారం ").append(pj.aspect).append("\n\n");
        rd.append("ఏ ఎడిటర్‌లో అయినా (CapCut, VN, InShot, KineMaster…) 01 నుంచి వరుసగా తెచ్చుకోండి. మీ అసలు ఫోటోలు / వీడియోలు మారలేదు: ఇవి కాపీలు.\n\nవరుస:\n");
        StringBuilder srt = new StringBuilder();
        int srtN = 0;
        MovieMaker.Progress quiet = new MovieMaker.Progress() {
            @Override public void at(String s) {}
            @Override public boolean stop() { return pr.stop(); }
        };
        for (int i = 0; i < pj.items.size(); i++) {
            if (pr.stop()) throw new InterruptedException();
            MovieSense.Item it = pj.items.get(i);
            String nn = String.format(Locale.ROOT, "%02d", i + 1);
            long ms = MovieSense.itemMs(it, th);
            pr.at("📦 కిట్: " + (i + 1) + " / " + pj.items.size());
            String name, mime, line;
            Uri u;
            if (it.kind == MovieSense.CLIP) {
                long outMs = it.ramp.isEmpty() ? it.outMs : (long) it.ramp.get(it.ramp.size() - 1)[1];
                name = nn + "_clip.mp4";
                mime = "video/mp4";
                u = insert(c, folder, name, mime);
                try {
                    try (ParcelFileDescriptor fd = c.getContentResolver().openFileDescriptor(u, "rw")) {
                        if (fd == null) throw new IllegalStateException("ఫైల్ తెరవలేకపోయాను");
                        cut(c, Uri.parse(it.uri), it.inMs * 1000, outMs * 1000, fd.getFileDescriptor());
                    }
                } catch (Exception e) { drop(c, u); throw e; }
                line = " — " + secs(outMs - it.inMs) + " సె (అసలు వీడియోలో " + MovieSense.clock(it.inMs) + "–" + MovieSense.clock(outMs) + ")"
                        + (it.ramp.isEmpty() ? "" : " ⏩ మధ్యలో స్లో మోషన్ బాగుంటుంది") + (it.cine == null ? "" : " 🌀 సినిమాగ్రాఫ్ ఇక్కడ");
                for (String s : it.subs) {
                    String[] f = s.split("\\|", 3);
                    if (f.length < 3) continue;
                    try {
                        long a = starts[i] + Long.parseLong(f[0]), b = starts[i] + Long.parseLong(f[1]);
                        srt.append(++srtN).append('\n').append(srtTime(a)).append(" --> ").append(srtTime(b)).append('\n').append(f[2]).append("\n\n");
                    } catch (Exception ignored) {}
                }
            } else if (it.kind == MovieSense.PHOTO) {
                String m = null;
                try { m = c.getContentResolver().getType(Uri.parse(it.uri)); } catch (Exception ignored) {}
                mime = m == null || !m.startsWith("image/") ? "image/jpeg" : m;
                name = nn + "_photo." + ext(mime);
                u = insert(c, folder, name, mime);
                try (InputStream in = c.getContentResolver().openInputStream(Uri.parse(it.uri)); OutputStream o = c.getContentResolver().openOutputStream(u)) {
                    if (in == null || o == null) throw new IllegalStateException("ఫోటో కాపీ కాలేదు");
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                } catch (Exception e) { drop(c, u); throw e; }
                line = " — " + secs(ms) + " సె";
            } else { // 🗺️ / 📊 cards, 🔲 grids, 📸 stop-motion: a short video made the same way as in Jarvis's video
                String[] kind = {"", "", "map", "numbers", "grid", "stopmotion"};
                String[] what = {"", "", "దారి మ్యాప్", "ప్రయాణం లెక్కలు", "ఒకే తెరపై షాట్లు", "స్టాప్-మోషన్"};
                int kk = Math.max(2, Math.min(5, it.kind));
                MovieSense.Project one = new MovieSense.Project();
                one.theme = pj.theme;
                one.aspect = pj.aspect;
                one.quality = pj.quality;
                one.look = pj.look;
                one.autoLight = pj.autoLight;
                one.privacy = pj.privacy;
                one.items.add(MovieSense.unpack(MovieSense.pack(single(pj, it))).items.get(0));
                File tmp = new File(c.getCacheDir(), "kit_piece.mp4");
                MovieMaker.make(c, one, false, quiet, tmp);
                name = nn + "_" + kind[kk] + ".mp4";
                mime = "video/mp4";
                u = insert(c, folder, name, mime);
                try (InputStream in = new FileInputStream(tmp); OutputStream o = c.getContentResolver().openOutputStream(u)) {
                    if (o == null) throw new IllegalStateException("ఫైల్ సేవ్ కాలేదు");
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                } catch (Exception e) { drop(c, u); throw e; } finally {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                }
                line = " — " + secs(ms) + " సె (" + what[kk] + ")";
            }
            done(c, u);
            k.pieces.add(u);
            k.mimes.add(mime);
            rd.append(name).append(line).append('\n');
            if (!it.caption.trim().isEmpty()) {
                String sn = nn + "_words.png";
                save(c, folder, sn, "image/png", sticker(c, it.caption.trim(), false));
                k.stickers++;
                rd.append("   ✍️ దీని మీద పెట్టే మాటలు: ").append(it.caption.trim()).append(" → ").append(sn).append('\n');
            }
        }
        rd.append('\n');
        if (!pj.title.trim().isEmpty()) { save(c, folder, "title.png", "image/png", sticker(c, pj.title.trim(), true)); k.stickers++; rd.append("🔤 title.png — టైటిల్ (మొదటి 3 సెకన్లు)\n"); }
        if (!pj.end.trim().isEmpty()) { save(c, folder, "end.png", "image/png", sticker(c, pj.end.trim(), false)); k.stickers++; rd.append("🔤 end.png — చివరి మాట\n"); }
        if (k.stickers > 0) rd.append("   (తెలుగు మాటలు గీతలు లేని బొమ్మలు: ఏ యాప్‌లో పెట్టినా అక్షరాలు సరిగ్గా ఉంటాయి. యాప్‌లో \"స్టిక్కర్ / ఓవర్‌లే / ఇమేజ్\" గా పెట్టండి.)\n");
        // 🎵 the music
        if (!pj.music.isEmpty()) {
            String m = null;
            try { m = c.getContentResolver().getType(Uri.parse(pj.music)); } catch (Exception ignored) {}
            String mm = m == null || !m.startsWith("audio/") ? "audio/mpeg" : m;
            String name = "music." + ext(mm);
            Uri u = insert(c, folder, name, mm);
            try (InputStream in = c.getContentResolver().openInputStream(Uri.parse(pj.music)); OutputStream o = c.getContentResolver().openOutputStream(u)) {
                if (in == null || o == null) throw new IllegalStateException("పాట కాపీ కాలేదు");
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                done(c, u);
                k.music = true;
                rd.append("🎵 ").append(name).append(" — మీ పాట").append(pj.musicName.isEmpty() ? "" : " (" + pj.musicName + ")").append('\n');
            } catch (Exception e) { drop(c, u); rd.append("🎵 మీ పాట కాపీ కాలేదు\n"); }
        } else if (!pj.gen.isEmpty()) {
            short[] st = AutoSense.music(pj.gen, total, pj.created);
            save(c, folder, "music.wav", "audio/wav", wav(st, MovieSense.RATE, 2));
            k.music = true;
            rd.append("🎵 music.wav — Jarvis సొంత మ్యూజిక్ (ఫోన్‌లో తయారైంది)\n");
        }
        if (pj.beats.length > 0) {
            rd.append("🥁 పాట బీట్ సమయాలు (సెకన్లు): ");
            for (int i = 0; i < Math.min(48, pj.beats.length); i++) rd.append(i == 0 ? "" : ", ").append(secs(pj.beats[i]));
            rd.append(pj.beats.length > 48 ? " …" : "").append('\n');
        }
        // 🎙️ narration, 💬 subtitles
        if (!pj.narr.isEmpty() && new File(pj.narr).isFile()) {
            byte[] b = java.nio.file.Files.readAllBytes(new File(pj.narr).toPath());
            save(c, folder, "narration.wav", "audio/wav", b);
            k.narr = true;
            rd.append("🎙️ narration.wav — కథనం (వీడియో 0.6 సెకన్ల దగ్గర మొదలు)").append(pj.narrText.isEmpty() ? "" : ": " + pj.narrText).append('\n');
        }
        if (srtN > 0) {
            save(c, folder, "subtitles.srt", "application/x-subrip", srt.toString().getBytes(StandardCharsets.UTF_8));
            k.subs = true;
            rd.append("💬 subtitles.srt — తెలుగు సబ్‌టైటిల్స్ (పై వరుసలో పెడితే సమయాలు సరిపోతాయి)\n");
        }
        save(c, folder, "README.txt", "text/plain", rd.toString().getBytes(StandardCharsets.UTF_8));
        return k;
    }

    /** The item alone (its own copy), for a card / grid / stop-motion piece. */
    private static MovieSense.Project single(MovieSense.Project pj, MovieSense.Item it) {
        MovieSense.Project one = new MovieSense.Project();
        one.items.add(it);
        return one;
    }

    // ---------------------------------------------------------------- files in Download/Jarvis/kit/…

    static Uri insert(Context c, String folder, String name, String mime) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + folder);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri u = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (u == null) throw new IllegalStateException("కిట్ ఫైల్ సేవ్ కాలేదు");
        return u;
    }

    static void done(Context c, Uri u) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.IS_PENDING, 0);
        try { c.getContentResolver().update(u, v, null, null); } catch (Exception ignored) {}
    }

    private static void drop(Context c, Uri u) { try { c.getContentResolver().delete(u, null, null); } catch (Exception ignored) {} }

    static Uri save(Context c, String folder, String name, String mime, byte[] bytes) throws Exception {
        Uri u = insert(c, folder, name, mime);
        ContentResolver cr = c.getContentResolver();
        try (OutputStream o = cr.openOutputStream(u)) {
            if (o == null) throw new IllegalStateException("ఫైల్ సేవ్ కాలేదు");
            o.write(bytes);
        } catch (Exception e) { drop(c, u); throw e; }
        done(c, u);
        return u;
    }

    private static String ext(String mime) {
        switch (mime) {
            case "image/png": return "png";
            case "image/heic": case "image/heif": return "heic";
            case "image/webp": return "webp";
            case "audio/mp4": case "audio/aac": case "audio/x-m4a": case "audio/m4a": return "m4a";
            case "audio/ogg": return "ogg";
            case "audio/wav": case "audio/x-wav": return "wav";
            case "audio/flac": return "flac";
            case "audio/mpeg": return "mp3";
            default: return mime.startsWith("image/") ? "jpg" : mime.startsWith("audio/") ? "mp3" : "bin";
        }
    }

    private static String safe(String s) {
        String x = s == null ? "" : s.replaceAll("[\\\\/:*?\"<>|\\n\\r]+", " ").trim().replace(' ', '_');
        return x.isEmpty() ? "video" : x.length() > 40 ? x.substring(0, 40) : x;
    }

    private static String secs(long ms) { return String.format(Locale.ROOT, "%.1f", ms / 1000.0); }

    static String srtTime(long ms) {
        return String.format(Locale.ROOT, "%02d:%02d:%02d,%03d", ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000);
    }

    // ---------------------------------------------------------------- ✂️ a clip cut without re-making it

    /** [inUs, outUs] of a video copied sample by sample from the key frame at or before inUs (no quality lost, fast). */
    static void cut(Context c, Uri src, long inUs, long outUs, FileDescriptor out) throws Exception {
        MediaExtractor x = new MediaExtractor();
        MediaMuxer m = null;
        boolean started = false;
        try {
            x.setDataSource(c, src, null);
            int n = x.getTrackCount();
            int[] map = new int[n];
            int maxIn = 1 << 20;
            m = new MediaMuxer(out, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int rot = 0;
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try { r.setDataSource(c, src); String s = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION); if (s != null) rot = Integer.parseInt(s.trim()); }
            catch (Exception ignored) {} finally { try { r.release(); } catch (Exception ignored) {} }
            m.setOrientationHint(((rot % 360) + 360) % 360);
            boolean any = false;
            for (int i = 0; i < n; i++) {
                map[i] = -1;
                MediaFormat f = x.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime == null || !(mime.startsWith("video/") || mime.startsWith("audio/"))) continue;
                try { map[i] = m.addTrack(f); } catch (Exception e) { continue; }
                x.selectTrack(i);
                any = true;
                if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) maxIn = Math.max(maxIn, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE));
            }
            if (!any) throw new IllegalStateException("క్లిప్ చదవలేకపోయాను");
            m.start();
            started = true;
            x.seekTo(inUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            ByteBuffer buf = ByteBuffer.allocate(Math.max(maxIn, 4 << 20));
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long base = -1;
            while (true) {
                buf.clear();
                int size = x.readSampleData(buf, 0);
                if (size < 0) break;
                long t = x.getSampleTime();
                int ti = x.getSampleTrackIndex();
                if (t > outUs) break;
                if (base < 0) base = t;
                long pts = t - base;
                if (ti >= 0 && ti < n && map[ti] >= 0 && pts >= 0) {
                    int flags = (x.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                    info.set(0, size, pts, flags);
                    m.writeSampleData(map[ti], buf, info);
                }
                if (!x.advance()) break;
            }
        } finally {
            try { if (m != null) { if (started) m.stop(); m.release(); } } catch (Exception ignored) {}
            x.release();
        }
    }

    // ---------------------------------------------------------------- 🔤 Telugu stickers, 🎵 sound

    /** The words as a see-through PNG: white letters with a dark edge and shadow (readable on any picture). */
    static byte[] sticker(Context c, String text, boolean big) {
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setTypeface(Stickers.font(c));
        fill.setTextSize(big ? 120 : 84);
        fill.setColor(Color.WHITE);
        fill.setShadowLayer(12, 0, 5, 0xAA000000);
        Paint edge = new Paint(fill);
        edge.clearShadowLayer();
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(big ? 10 : 8);
        edge.setColor(0xE6000000);
        List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String w : text.split("\\s+")) {
            String t = cur.length() == 0 ? w : cur + " " + w;
            if (fill.measureText(t) > 1700 && cur.length() > 0) { lines.add(cur.toString()); cur = new StringBuilder(w); }
            else { cur.setLength(0); cur.append(t); }
        }
        if (cur.length() > 0) lines.add(cur.toString());
        float lh = fill.getTextSize() * 1.35f, wMax = 0;
        for (String l : lines) wMax = Math.max(wMax, fill.measureText(l));
        int W = Math.max(64, Math.round(wMax + 80)), H = Math.max(64, Math.round(lines.size() * lh + 70));
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        fill.setTextAlign(Paint.Align.CENTER);
        edge.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = fill.getFontMetrics();
        for (int i = 0; i < lines.size(); i++) {
            float y = 35 + i * lh + (lh - (fm.descent - fm.ascent)) / 2 - fm.ascent;
            cv.drawText(lines.get(i), W / 2f, y, edge);
            cv.drawText(lines.get(i), W / 2f, y, fill);
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, o);
        b.recycle();
        return o.toByteArray();
    }

    /** 16-bit PCM (interleaved) → a WAV file's bytes. */
    static byte[] wav(short[] pcm, int rate, int channels) {
        int dataLen = pcm.length * 2;
        ByteArrayOutputStream o = new ByteArrayOutputStream(44 + dataLen);
        byte[] h = AutoVideo.wavHeader(dataLen, rate);
        if (channels == 2) { // (the header helper is mono: fix channels, byte rate, block align)
            h[22] = 2; h[23] = 0;
            int br = rate * 4;
            h[28] = (byte) br; h[29] = (byte) (br >> 8); h[30] = (byte) (br >> 16); h[31] = (byte) (br >> 24);
            h[32] = 4; h[33] = 0;
        }
        o.write(h, 0, h.length);
        byte[] d = new byte[dataLen];
        for (int i = 0; i < pcm.length; i++) { d[i * 2] = (byte) pcm[i]; d[i * 2 + 1] = (byte) (pcm[i] >> 8); }
        o.write(d, 0, d.length);
        return o.toByteArray();
    }
}
