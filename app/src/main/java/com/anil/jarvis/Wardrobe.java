package com.anil.jarvis;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 👕 నా అల్మారా (camera + studio build 6): his clothes, one photo each, kept only inside Jarvis on the phone
 * (filesDir/wardrobe: items.json + one small picture per item); nothing leaves the phone unless he taps an AI job.
 */
final class Wardrobe {
    private Wardrobe() {}

    static final String K_PALETTE = "dress_palette", K_TONE = "dress_tone", K_CONTRAST = "dress_contrast";

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "wardrobe");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    static File photo(Context c, String id) { return new File(dir(c), id + ".jpg"); }

    static String newId() { return Long.toString(System.currentTimeMillis(), 36) + Integer.toString((int) (Math.random() * 1296), 36); }

    static synchronized List<DressSense.Item> all(Context c) {
        List<DressSense.Item> out = new ArrayList<>();
        File f = new File(dir(c), "items.json");
        if (!f.exists()) return out;
        try {
            JSONArray a = new JSONArray(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null) out.add(fromJson(o));
            }
        } catch (Exception ignored) {}
        return out;
    }

    static synchronized void save(Context c, List<DressSense.Item> items) {
        JSONArray a = new JSONArray();
        for (DressSense.Item it : items) a.put(toJson(it));
        File f = new File(dir(c), "items.json"), tmp = new File(dir(c), "items.json.part");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(a.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { return; }
        //noinspection ResultOfMethodCallIgnored
        tmp.renameTo(f);
    }

    static synchronized void put(Context c, DressSense.Item it) {
        List<DressSense.Item> l = all(c);
        boolean found = false;
        for (int i = 0; i < l.size(); i++) if (l.get(i).id.equals(it.id)) { l.set(i, it); found = true; }
        if (!found) l.add(it);
        save(c, l);
    }

    static synchronized void remove(Context c, String id) {
        List<DressSense.Item> l = all(c);
        for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).id.equals(id)) l.remove(i);
        save(c, l);
        //noinspection ResultOfMethodCallIgnored
        photo(c, id).delete();
    }

    /** "Worn today" for these items (the newest 10 days kept). */
    static synchronized void wear(Context c, long now, String... ids) {
        List<DressSense.Item> l = all(c);
        for (DressSense.Item it : l) for (String id : ids) {
            if (id == null || !it.id.equals(id)) continue;
            int n = Math.min(10, it.worn.length + 1);
            long[] w = new long[n];
            w[0] = now;
            System.arraycopy(it.worn, 0, w, 1, n - 1);
            it.worn = w;
        }
        save(c, l);
    }

    static JSONObject toJson(DressSense.Item it) {
        JSONObject o = new JSONObject();
        try {
            JSONArray w = new JSONArray();
            for (long t : it.worn) w.put(t);
            o.put("id", it.id).put("kind", it.kind).put("colour", it.colour).put("rgb", it.rgb).put("pattern", it.pattern)
                    .put("formal", it.formal).put("wash", it.wash).put("added", it.added).put("note", it.note).put("worn", w);
        } catch (Exception ignored) {}
        return o;
    }

    static DressSense.Item fromJson(JSONObject o) {
        DressSense.Item it = new DressSense.Item();
        it.id = o.optString("id");
        it.kind = o.optString("kind", DressSense.SHIRT);
        it.colour = o.optString("colour", "బూడిద");
        it.rgb = o.optInt("rgb", DressSense.rgbOf(it.colour));
        it.pattern = o.optString("pattern", DressSense.PLAIN);
        it.formal = o.optBoolean("formal", true);
        it.wash = o.optBoolean("wash");
        it.added = o.optLong("added");
        it.note = o.optString("note");
        JSONArray w = o.optJSONArray("worn");
        it.worn = new long[w == null ? 0 : w.length()];
        for (int i = 0; i < it.worn.length; i++) it.worn[i] = w.optLong(i);
        return it;
    }

    static List<String> palette(Prefs p) {
        List<String> l = new ArrayList<>();
        for (String s : p.sp.getString(K_PALETTE, "").split(",")) if (!s.trim().isEmpty()) l.add(s.trim());
        return l.isEmpty() ? null : l;
    }
}
