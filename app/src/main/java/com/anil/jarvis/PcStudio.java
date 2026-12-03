package com.anil.jarvis;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;

/**
 * 🗂️ Phase 3.3A (P4 PC Jarvis): circuits and PCBs made or changed on the laptop, saved on this phone (the logic is
 * PcPutCore). 🎨 3.3C: 3D models and games made or changed by the laptop's studio AI too (their small pictures are drawn
 * again when he opens them here). Read with the laptop's other messages (Laptop.take: when Jarvis opens, the half-hourly check, a 💻 tap);
 * everything read in one look is answered with ONE "put_ok" (the free relay allows 250 messages a day). The laptop
 * keeps sending until it gets the answer, and a put read twice is done once.
 */
final class PcStudio {
    private PcStudio() {}

    static PcPutCore.Shelf shelf(Context c) {
        return new PcPutCore.Shelf() {
            File file(String kind, String key) {
                File d = "lab".equals(kind) ? CircuitLab.dir(c) : "3d".equals(kind) ? Workshop.dir(c) : "game".equals(kind) ? GameStudio.dir(c) : Pcbs.dir(c);
                return new File(d, key + ".json");
            }
            @Override public long version(String kind, String key) { File f = file(kind, key); return f.isFile() ? f.lastModified() : 0; }
            @Override public JSONObject read(String kind, String key) { return "pcb".equals(kind) ? Pcbs.load(c, key) : Workshop.read(file(kind, key)); }
            @Override public void copyHero(String fromKey, String toKey) {
                try {
                    File from = GameStudio.hero(c, Long.parseLong(fromKey));
                    if (from.isFile()) java.nio.file.Files.copy(from.toPath(), GameStudio.hero(c, Long.parseLong(toKey)).toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } catch (Exception ignored) {}
            }
            @Override public String write(String kind, String key, JSONObject entry, byte[] thumb) {
                if ("pcb".equals(kind)) return Pcbs.save(c, entry) ? null : "PCB డిజైన్ సరిగ్గా లేదు (ఫోన్ తీసుకోలేదు).";
                if ("3d".equals(kind) || "game".equals(kind)) {   // 🎨 3.3C (its small picture: drawn again when he opens it)
                    boolean model = "3d".equals(kind);
                    if (model) Workshop.save(c, entry); else GameStudio.save(c, entry);
                    if (!file(kind, key).isFile()) return model ? "ఫోన్‌లో సేవ్ కాలేదు (వర్క్‌షాప్ కొత్త 30 బొమ్మలే ఉంచుతుంది)." : "ఫోన్‌లో సేవ్ కాలేదు (కొత్త 40 ఆటలే ఉంటాయి).";
                    //noinspection ResultOfMethodCallIgnored
                    (model ? Workshop.thumb(c, Long.parseLong(key)) : GameStudio.thumb(c, Long.parseLong(key))).delete();
                    return null;
                }
                CircuitLab.save(c, entry);
                if (!file(kind, key).isFile()) return "ఫోన్‌లో సేవ్ కాలేదు.";
                long at = Long.parseLong(key);
                File t = CircuitLab.thumb(c, at);
                if (thumb == null) { //noinspection ResultOfMethodCallIgnored
                    t.delete(); return null; } // (an old picture of an older board: it is drawn again when the lab opens it)
                try (FileOutputStream o = new FileOutputStream(t)) { o.write(thumb); } catch (Exception ignored) {}
                return null;
            }
        };
    }

    private static final JSONArray oks = new JSONArray();

    /** One put from Laptop.take (its answer goes with the others in afterTake). */
    static synchronized void onPut(Context c, JSONObject m) {
        try {
            byte[] thumb = null;
            String t = m.optString("thumb", "");
            if (!t.isEmpty() && t.length() <= 600_000) {
                byte[] b = android.util.Base64.decode(t, android.util.Base64.DEFAULT);
                if (b.length > 8 && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') thumb = b;
            }
            JSONObject a = PcPutCore.apply(shelf(c), PcSync.kv(c), m, thumb, System.currentTimeMillis());
            if (a != null) oks.put(a);
        } catch (Exception ignored) {}
    }

    /** The put_ok message for the answers gathered (pure: the desk test builds the same). */
    static synchronized String message(String id, long tSec) throws org.json.JSONException {
        return new JSONObject(PcLink.message("put_ok", id, tSec)).put("oks", new JSONArray(oks.toString())).toString();
    }

    /** After Laptop.take: one answer for everything the laptop sent (if it cannot go now, the laptop sends again later). */
    static synchronized void afterTake(Context c) {
        if (oks.length() == 0) return;
        try {
            byte[] k = Laptop.key(c);
            if (k != null) new PcLink(k).send(message(PcCrypto.newId(), System.currentTimeMillis() / 1000));
        } catch (Exception ignored) {
        } finally {
            while (oks.length() > 0) oks.remove(0);
        }
    }
}
