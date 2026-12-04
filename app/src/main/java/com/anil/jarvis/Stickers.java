package com.anil.jarvis;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 🏷️ WhatsApp sticker packs from his own photos (camera + studio build 7): the person (or the thing in the middle) cut
 * out on the phone, a white outline, his Telugu words drawn by the phone, 512 × 512 WebP under 100 KB, a 96 × 96 tray
 * icon. Kept only inside Jarvis (filesDir/stickers/&lt;pack&gt;/), handed to WhatsApp through StickerProvider when he
 * taps ➕ (WhatsApp asks him to confirm). Nothing is sent anywhere by itself.
 */
final class Stickers {
    private Stickers() {}

    static final String AUTHORITY = "com.anil.jarvis.stickers";
    static final String CUT_PERSON = "person", CUT_THING = "thing", CUT_WHOLE = "whole";

    static final class Sticker {
        String file = "", words = "", emoji = "🙂", cut = CUT_PERSON;
    }

    static final class Pack {
        String id = "", name = "";
        int version = 1;
        boolean sent; // (he tapped ➕ WhatsApp at least once)
        final List<Sticker> list = new ArrayList<>();
    }

    static File root(Context c) {
        File d = new File(c.getFilesDir(), "stickers");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    static File dir(Context c, String id) {
        if (!ExtrasSense.validId(id)) throw new IllegalArgumentException("bad pack");
        File d = new File(root(c), id);
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    /** The source photo kept for re-making a sticker (≤ 900 px, inside Jarvis only). */
    static File source(Context c, String id, int i) { return new File(dir(c, id), "src" + (i + 1) + ".jpg"); }

    // ================================================================ packs.json

    static synchronized List<Pack> packs(Context c) {
        List<Pack> out = new ArrayList<>();
        File f = new File(root(c), "packs.json");
        if (!f.exists()) return out;
        try {
            JSONArray a = new JSONArray(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null || !ExtrasSense.validId(o.optString("id"))) continue;
                Pack p = new Pack();
                p.id = o.optString("id");
                p.name = o.optString("name");
                p.version = o.optInt("version", 1);
                p.sent = o.optBoolean("sent");
                JSONArray l = o.optJSONArray("stickers");
                if (l != null) for (int k = 0; k < l.length(); k++) {
                    JSONObject s = l.optJSONObject(k);
                    if (s == null) continue;
                    Sticker st = new Sticker();
                    st.file = s.optString("file");
                    st.words = s.optString("words");
                    st.emoji = s.optString("emoji", "🙂");
                    st.cut = s.optString("cut", CUT_PERSON);
                    if (ExtrasSense.safeFile(st.file)) p.list.add(st);
                }
                out.add(p);
            }
        } catch (Exception ignored) {}
        return out;
    }

    static synchronized void save(Context c, List<Pack> packs) {
        JSONArray a = new JSONArray();
        try {
            for (Pack p : packs) {
                JSONArray l = new JSONArray();
                for (Sticker s : p.list) l.put(new JSONObject().put("file", s.file).put("words", s.words).put("emoji", s.emoji).put("cut", s.cut));
                a.put(new JSONObject().put("id", p.id).put("name", p.name).put("version", p.version).put("sent", p.sent).put("stickers", l));
            }
        } catch (Exception ignored) {}
        File f = new File(root(c), "packs.json"), tmp = new File(root(c), "packs.json.part");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(a.toString().getBytes(StandardCharsets.UTF_8)); } catch (Exception e) { return; }
        //noinspection ResultOfMethodCallIgnored
        tmp.renameTo(f);
    }

    static synchronized Pack get(Context c, String id) {
        for (Pack p : packs(c)) if (p.id.equals(id)) return p;
        return null;
    }

    /** Saves (adds or replaces) the pack; its version goes up so WhatsApp reads the new pictures. */
    static synchronized void put(Context c, Pack p) {
        List<Pack> l = packs(c);
        boolean found = false;
        for (int i = 0; i < l.size(); i++) if (l.get(i).id.equals(p.id)) { p.version = l.get(i).version + 1; l.set(i, p); found = true; }
        if (!found) l.add(p);
        save(c, l);
    }

    /** He tapped ➕ WhatsApp (the version stays: nothing in the pictures changed). */
    static synchronized void markSent(Context c, String id) {
        List<Pack> l = packs(c);
        for (Pack p : l) if (p.id.equals(id)) p.sent = true;
        save(c, l);
    }

    static synchronized void remove(Context c, String id) {
        List<Pack> l = packs(c);
        for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).id.equals(id)) l.remove(i);
        save(c, l);
        File d = new File(root(c), id);
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) //noinspection ResultOfMethodCallIgnored
            f.delete();
        //noinspection ResultOfMethodCallIgnored
        d.delete();
    }

    // ================================================================ making one sticker

    /** The cut-out for this photo: person → thing in the middle → none (the whole photo). */
    static StudioRender.Mask cut(Context c, Bitmap photo, String how) {
        if (CUT_WHOLE.equals(how)) return null;
        if (CUT_PERSON.equals(how)) {
            try { StudioRender.Mask m = StudioCut.person(c, photo); if (cover(m) > 0.02f) return m; } catch (Throwable ignored) {}
        }
        try { StudioRender.Mask m = StudioCut.thing(c, photo, 0.5f, 0.5f); float k = cover(m); if (k > 0.02f && k < 0.97f) return m; } catch (Throwable ignored) {}
        return null;
    }

    static float cover(StudioRender.Mask m) {
        if (m == null) return 0;
        int n = 0;
        for (float v : m.m) if (v > 0.5f) n++;
        return n / (float) Math.max(1, m.m.length);
    }

    /** A 512 × 512 sticker: the cut-out (or the whole photo with round corners), a white outline, his words at the bottom. */
    static Bitmap make(Context c, Bitmap photo, StudioRender.Mask m, String words) {
        int S = ExtrasSense.STICKER_SIDE;
        boolean hasWords = words != null && !words.trim().isEmpty();
        float[] box = ExtrasSense.stickerBox(hasWords);
        Bitmap thing; // the cut-out on transparent, cropped to what is kept
        if (m != null) {
            int mw = m.w, mh = m.h;
            int x0 = mw, y0 = mh, x1 = -1, y1 = -1;
            for (int y = 0; y < mh; y++) for (int x = 0; x < mw; x++) if (m.m[y * mw + x] > 0.5f) { x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y); }
            if (x1 < 0) { m = null; thing = null; }
            else {
                float sx = photo.getWidth() / (float) mw, sy = photo.getHeight() / (float) mh;
                int L = Math.max(0, (int) (x0 * sx)), T = Math.max(0, (int) (y0 * sy)), R = Math.min(photo.getWidth(), (int) Math.ceil((x1 + 1) * sx)), B = Math.min(photo.getHeight(), (int) Math.ceil((y1 + 1) * sy));
                int tw = Math.max(1, R - L), th = Math.max(1, B - T);
                thing = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888);
                int[] px = new int[tw * th];
                photo.getPixels(px, 0, tw, L, T, tw, th);
                for (int y = 0; y < th; y++) for (int x = 0; x < tw; x++) {
                    float fx = (L + x + 0.5f) / sx - 0.5f, fy = (T + y + 0.5f) / sy - 0.5f;
                    float a = sample(m.m, mw, mh, fx, fy);
                    int al = Math.max(0, Math.min(255, Math.round((a - 0.25f) / 0.5f * 255)));
                    px[y * tw + x] = (al << 24) | (px[y * tw + x] & 0xFFFFFF);
                }
                thing.setPixels(px, 0, tw, 0, 0, tw, th);
            }
        } else thing = null;
        Bitmap out = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint pf = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        float bw = box[2] - box[0], bh = box[3] - box[1];
        if (thing != null) {
            float k = Math.min(bw / thing.getWidth(), bh / thing.getHeight());
            float w = thing.getWidth() * k, h = thing.getHeight() * k;
            RectF dst = new RectF(box[0] + (bw - w) / 2, box[3] - h, box[0] + (bw + w) / 2, box[3]);
            if (!hasWords) dst.offset(0, -(bh - h) / 2);
            // white outline: the shape in white, drawn round it 24 ways (8 px)
            Paint white = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
            white.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
            for (float r : new float[]{4f, 8f}) for (int a = 0; a < 24; a++) {
                double t = a * Math.PI * 2 / 24;
                RectF o = new RectF(dst);
                o.offset((float) (r * Math.cos(t)), (float) (r * Math.sin(t)));
                cv.drawBitmap(thing, null, o, white);
            }
            cv.drawBitmap(thing, null, dst, pf);
            thing.recycle();
        } else {
            // the whole photo: a square from the middle, round corners, white border
            int side = Math.min(photo.getWidth(), photo.getHeight());
            android.graphics.Rect src = new android.graphics.Rect((photo.getWidth() - side) / 2, (photo.getHeight() - side) / 2, (photo.getWidth() + side) / 2, (photo.getHeight() + side) / 2);
            float sideOut = Math.min(bw, bh);
            RectF dst = new RectF(box[0] + (bw - sideOut) / 2, box[1] + (bh - sideOut) / 2, box[0] + (bw + sideOut) / 2, box[1] + (bh + sideOut) / 2);
            Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            bg.setColor(Color.WHITE);
            RectF border = new RectF(dst);
            border.inset(-8, -8);
            cv.drawRoundRect(border, 44, 44, bg);
            android.graphics.Path clip = new android.graphics.Path();
            clip.addRoundRect(dst, 38, 38, android.graphics.Path.Direction.CW);
            cv.save();
            cv.clipPath(clip);
            cv.drawBitmap(photo, src, dst, pf);
            cv.restore();
        }
        if (hasWords) drawWords(c, cv, words.trim(), S);
        return out;
    }

    private static float sample(float[] m, int w, int h, float x, float y) {
        x = Math.max(0, Math.min(w - 1, x));
        y = Math.max(0, Math.min(h - 1, y));
        int x0 = (int) x, y0 = (int) y, x1 = Math.min(w - 1, x0 + 1), y1 = Math.min(h - 1, y0 + 1);
        float fx = x - x0, fy = y - y0;
        float a = m[y0 * w + x0] * (1 - fx) + m[y0 * w + x1] * fx, b = m[y1 * w + x0] * (1 - fx) + m[y1 * w + x1] * fx;
        return a * (1 - fy) + b * fy;
    }

    /** His words at the bottom: bold Telugu, white with a dark outline (drawn by the phone). */
    static void drawWords(Context c, Canvas cv, String words, int S) {
        Typeface tf = font(c);
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (Paint p : new Paint[]{fill, edge}) { p.setTypeface(tf); p.setTextAlign(Paint.Align.CENTER); }
        float size = 76;
        fill.setTextSize(size);
        while (fill.measureText(words) > S - 40 && size > 30) { size -= 4; fill.setTextSize(size); }
        edge.setTextSize(size);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(Math.max(8, size / 6.5f));
        edge.setStrokeJoin(Paint.Join.ROUND);
        edge.setColor(0xFF1B1B1B);
        fill.setColor(Color.WHITE);
        Paint.FontMetrics fm = fill.getFontMetrics();
        float y = S - 26 - fm.descent;
        cv.drawText(words, S / 2f, y, edge);
        cv.drawText(words, S / 2f, y, fill);
    }

    /** A bold Telugu display face from the studio's fonts (Ramabhadra), else the phone's bold. */
    static Typeface font(Context c) {
        try {
            List<String> names = StudioRender.Fonts.names(c);
            int i = names.indexOf("రామభద్ర");
            if (i > 1) return StudioRender.Fonts.get(c, i);
        } catch (Throwable ignored) {}
        return Typeface.DEFAULT_BOLD;
    }

    /** WebP under WhatsApp's 100 KB (quality steps down until it fits). */
    @SuppressWarnings("deprecation")
    static byte[] webp(Bitmap b) {
        Bitmap.CompressFormat f = Build.VERSION.SDK_INT >= 30 ? Bitmap.CompressFormat.WEBP_LOSSY : Bitmap.CompressFormat.WEBP;
        byte[] last = null;
        for (int q = 90; q >= 20; q -= 10) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream(64 * 1024);
            b.compress(f, q, bo);
            last = bo.toByteArray();
            if (last.length <= ExtrasSense.STICKER_MAX_BYTES - 1024) return last;
        }
        return last;
    }

    /** The 96 × 96 tray icon (PNG under 50 KB) from the first sticker. */
    static byte[] tray(Bitmap first) {
        Bitmap t = Bitmap.createScaledBitmap(first, ExtrasSense.TRAY_SIDE, ExtrasSense.TRAY_SIDE, true);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        t.compress(Bitmap.CompressFormat.PNG, 100, bo);
        if (t != first) t.recycle();
        return bo.toByteArray();
    }

    static void write(File f, byte[] b) throws Exception {
        File tmp = new File(f.getPath() + ".part");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(b); }
        if (!tmp.renameTo(f)) throw new IllegalStateException("save");
    }

    static Bitmap read(Context c, String id, String file) {
        try { return BitmapFactory.decodeFile(new File(dir(c, id), file).getAbsolutePath()); } catch (Exception e) { return null; }
    }

    // ================================================================ WhatsApp

    static String whatsapp(Context c) {
        for (String pkg : new String[]{"com.whatsapp", "com.whatsapp.w4b"}) {
            try { c.getPackageManager().getPackageInfo(pkg, 0); return pkg; } catch (Exception ignored) {}
        }
        return null;
    }

    /** WhatsApp's own screen that asks him to add this pack (it checks the pack, then he taps Add). */
    static void add(Activity a, Pack p, int req) {
        Intent i = new Intent("com.whatsapp.intent.action.ENABLE_STICKER_PACK");
        i.putExtra("sticker_pack_id", p.id);
        i.putExtra("sticker_pack_authority", AUTHORITY);
        i.putExtra("sticker_pack_name", p.name);
        String pkg = whatsapp(a);
        if (pkg != null) i.setPackage(pkg);
        a.startActivityForResult(i, req);
    }

    /** Is this pack already in WhatsApp? (WhatsApp's own check; null = unknown.) */
    static Boolean inWhatsapp(Context c, String id) {
        for (String auth : new String[]{"com.whatsapp.provider.sticker_whitelist_check", "com.whatsapp.w4b.provider.sticker_whitelist_check"}) {
            Uri u = new Uri.Builder().scheme("content").authority(auth).appendPath("is_whitelisted")
                    .appendQueryParameter("authority", AUTHORITY).appendQueryParameter("identifier", id).build();
            try (Cursor cur = c.getContentResolver().query(u, null, null, null, null)) {
                if (cur != null && cur.moveToFirst()) {
                    int k = cur.getColumnIndex("result");
                    if (k >= 0 && cur.getInt(k) == 1) return true;
                    if (k >= 0) return false;
                }
            } catch (Exception ignored) {}
        }
        return null;
    }
}
