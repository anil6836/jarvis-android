package com.anil.jarvis;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.regex.Pattern;

/**
 * 🗂️ Phase 3.3A (P4 PC Jarvis), the pure half (no Android: tested on a desk against the real laptop code): a ⚡ circuit or a
 * 🔌 PCB made or changed on the laptop, saved on this phone. The laptop sends put {pid, lid, rev, kind, key, base, item,
 * thumb?}; this phone answers put_ok {oks: [{pid, ok, te, key, ver}]} (spec: jarvis-pc-plan.md "దశ 3.3A").
 * 🎨 3.3C (C2 + C3): a 🛠️ 3D model or a 🎮 game made (or changed / repaired) by the laptop's studio AI too, kept as the phone's
 * own workshop / game studio keeps them (a model changed there: its 🎓 show and 🛠️ guide are made again when he asks).
 * Never lost: when this phone's own copy changed after the laptop got it (its version is not "base" and not what this phone
 * itself last wrote for that laptop record), the laptop's version is saved as a NEW copy beside it, never over it.
 * Each laptop record's newest rev is done once (a put read twice is answered again, not done again).
 */
final class PcPutCore {
    private PcPutCore() {}

    private static final Pattern HEX = Pattern.compile("^[0-9a-f]{16}$");
    private static final Pattern DIGITS = Pattern.compile("^[0-9]{1,19}$");
    private static final Pattern PCB_ID = Pattern.compile("^[A-Za-z0-9_-]{1,48}$");
    private static final Pattern LID = Pattern.compile("^[A-Za-z0-9_-]{1,80}$");

    /** Where circuits and PCBs live on the phone. */
    interface Shelf {
        /** The saved file's version (its last-modified time), 0 when there is none. */
        long version(String kind, String key);
        /** What is saved (a circuit entry {at, title, board, …} / a PCB design), or null. */
        JSONObject read(String kind, String key);
        /** Saves it (thumb: a PNG for a circuit's small picture; null = the old picture goes). null = done, else the Telugu reason. */
        String write(String kind, String key, JSONObject entry, byte[] thumb);
        /** (a game saved as a copy) its hero picture beside the copy too. */
        default void copyHero(String fromKey, String toKey) {}
    }

    private static final java.util.List<String> KINDS = java.util.Arrays.asList("lab", "pcb", "3d", "game");
    private static final Pattern PART_ID = Pattern.compile("^[A-Za-z0-9_.:-]{1,48}$");

    /** A model's / game's parts as the phone keeps them: [{id, status, code}], or null when they are not right. */
    static JSONArray parts(JSONObject item, int max) throws JSONException {
        JSONArray in = item.optJSONArray("parts");
        if (in == null || in.length() == 0 || in.length() > max) return null;
        JSONArray out = new JSONArray();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < in.length(); i++) {
            JSONObject p = in.optJSONObject(i);
            String id = p == null ? "" : p.optString("id");
            Object code = p == null ? null : p.opt("code");
            if (!PART_ID.matcher(id).matches() || !(code instanceof String) || !seen.add(id) || ((String) code).length() > 200_000) return null;
            out.put(new JSONObject().put("id", id).put("status", Workshop0.cap(p.optString("status", id), 120)).put("code", code));
        }
        return out;
    }

    /** The entries of a list whose "id" is one of these parts (his 🎨 colours, the pieces he took off). */
    private static JSONArray keepFor(JSONArray list, java.util.Set<String> ids, int max) {
        JSONArray out = new JSONArray();
        for (int i = 0; list != null && i < list.length() && out.length() < max; i++) {
            JSONObject x = list.optJSONObject(i);
            if (x != null && ids.contains(x.optString("id"))) out.put(x);
        }
        return out;
    }

    static JSONObject answer(String pid, boolean ok, String te, String key, long ver) throws JSONException {
        JSONObject a = new JSONObject().put("pid", pid).put("ok", ok).put("te", te);
        if (key != null) a.put("key", key).put("ver", ver);
        return a;
    }

    /** One put from the laptop → its answer. kv keeps "puts": {lid: {rev, key, ver}} (newest 200). */
    static JSONObject apply(Shelf s, PcSyncCore.Kv kv, JSONObject m, byte[] thumb, long nowMs) throws JSONException {
        String pid = m.optString("pid"), kind = m.optString("kind"), lid = m.optString("lid"), key = m.optString("key");
        int rev = m.optInt("rev", 0);
        long base = m.optLong("base", 0);
        JSONObject item = m.optJSONObject("item");
        if (!HEX.matcher(pid).matches()) return null;   // (not ours: no answer)
        if (!KINDS.contains(kind) || !LID.matcher(lid).matches() || item == null)
            return answer(pid, false, "ఫోన్‌కి ఇది అర్థం కాలేదు (పాత ఫోన్ యాప్?).", null, 0);
        JSONObject done;
        try { done = new JSONObject(kv.get("puts", "{}")); } catch (JSONException e) { done = new JSONObject(); }
        JSONObject mine = done.optJSONObject(lid);
        if (mine != null && mine.optInt("rev", -1) >= rev && s.version(kind, mine.optString("key")) != 0)   // (read twice: say it again)
            return answer(pid, true, "📱 ఇది ఇప్పటికే ఫోన్‌లో సేవ్ అయింది.", mine.optString("key"), mine.optLong("ver"));

        String title = Workshop0.cap(item.optString("title", "").replaceAll("\\p{Cntrl}", " ").trim(), 60);
        boolean lab = "lab".equals(kind), pcb = "pcb".equals(kind), made = !lab && !pcb;   // (made: a 🛠️ model / 🎮 game, filed by its time like a circuit)
        if (pcb ? !PCB_ID.matcher(key).matches() : !DIGITS.matcher(key).matches()) return answer(pid, false, "ఫోన్‌కి ఇది అర్థం కాలేదు.", null, 0);
        JSONObject board = lab ? item.optJSONObject("board") : null, design = pcb ? item.optJSONObject("design") : null;
        JSONArray parts = made ? parts(item, "game".equals(kind) ? 120 : 400) : null;
        if (lab && board == null) return answer(pid, false, "సర్క్యూట్ బోర్డ్ లేదు.", null, 0);
        if (pcb && design == null) return answer(pid, false, "PCB డిజైన్ లేదు.", null, 0);
        if (made && parts == null) return answer(pid, false, "3d".equals(kind) ? "3D బొమ్మ భాగాలు సరిగ్గా లేవు." : "ఆట భాగాలు సరిగ్గా లేవు.", null, 0);

        long have = s.version(kind, key);
        boolean wroteItMyself = mine != null && key.equals(mine.optString("key")) && mine.optLong("ver") == have;
        boolean copy = have != 0 && have != base && !wroteItMyself;
        String finalKey = key;
        if (copy) {   // (his phone copy changed meanwhile: the laptop's goes beside it, as its own)
            if (!pcb) {
                long at = nowMs;
                while (s.version(kind, String.valueOf(at)) != 0) at++;
                finalKey = String.valueOf(at);
            } else {
                String k = key + "_pc" + Long.toString(nowMs, 36);
                finalKey = k.length() > 48 ? k.substring(0, 48) : k;
            }
            title = Workshop0.cap((title.isEmpty() ? (lab ? "సర్క్యూట్" : pcb ? "PCB బోర్డ్" : "3d".equals(kind) ? "3D బొమ్మ" : "ఆట") : title) + " (ల్యాప్‌టాప్)", 60);
        }

        JSONObject entry;
        if (lab) {
            JSONObject old = copy ? null : s.read(kind, finalKey);
            entry = old != null ? old : new JSONObject().put("ai", false);
            entry.put("at", Long.parseLong(finalKey)).put("title", title.isEmpty() ? "నా సర్క్యూట్" : title).put("board", board).put("from", "laptop");
            entry.remove("auto");
        } else if (pcb) {
            entry = design;
            entry.put("id", finalKey).put("name", title.isEmpty() ? design.optString("name", "నా బోర్డ్") : title).put("at", nowMs);
        } else {
            JSONObject old = copy ? null : s.read(kind, finalKey);
            entry = made(kind, old, item, parts, Long.parseLong(finalKey), title);
            if (copy && "game".equals(kind) && !entry.optString("hero").isEmpty()) s.copyHero(key, finalKey);
        }
        String why = s.write(kind, finalKey, entry, lab ? thumb : null);
        if (why != null) return answer(pid, false, why, null, 0);
        long ver = s.version(kind, finalKey);
        mine = new JSONObject().put("rev", rev).put("key", finalKey).put("ver", ver);
        done.put(lid, mine);
        while (done.length() > 200) { Iterator<String> it = done.keys(); if (it.hasNext()) done.remove(it.next()); else break; }
        kv.put("puts", done.toString());
        String name = (lab ? "⚡ " : pcb ? "🔌 " : "3d".equals(kind) ? "🛠️ " : "🎮 ") + (pcb ? entry.optString("name") : entry.optString("title"));
        return answer(pid, true, copy ? "📱 ఫోన్‌లోది ఈలోపు మారింది, అందుకే వేరే కాపీగా సేవ్ చేశాను: " + name : "📱 ఫోన్‌లో సేవ్ అయింది: " + name, finalKey, ver);
    }

    /**
     * 🎨 A model / game from the laptop in the phone's own saved shape (WorkshopActivity.Shown / GameStudioActivity.Game json):
     * over the phone's copy (old) its other fields stay — a model's "changes" goes up so its 🎓 show / 🛠️ guide are made new,
     * a game keeps its best score, plays and hero picture.
     */
    static JSONObject made(String kind, JSONObject old, JSONObject item, JSONArray parts, long at, String title) throws JSONException {
        JSONObject e = old != null ? old : new JSONObject();
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (int i = 0; i < parts.length(); i++) ids.add(parts.getJSONObject(i).optString("id"));
        double cost = Math.max(0, item.optDouble("cost", 0));
        e.put("at", at).put("title", title.isEmpty() ? ("3d".equals(kind) ? "3D బొమ్మ" : "ఆట") : title).put("what", Workshop0.cap(item.optString("what"), 600))
                .put("model", Workshop0.cap(item.optString("model"), 80)).put("say", Workshop0.cap(item.optString("say"), 240)).put("parts", parts)
                .put("cost", Double.isNaN(cost) ? 0 : cost).put("estimated", item.optBoolean("estimated")).put("repairs", Math.max(0, item.optInt("repairs", 0)))
                .put("seconds", item.optLong("seconds", -1)).put("from", "laptop");
        if ("3d".equals(kind)) {
            e.put("changes", old != null ? old.optInt("changes", 0) + 1 : Math.max(0, item.optInt("changes", 0)))
                    .put("gone", keepFor(item.optJSONArray("gone"), ids, 200)).put("paints", keepFor(item.optJSONArray("paints"), ids, 300));
            if (old == null) e.put("first_part_seconds", -1).put("tour", "").put("tour_at", -1).put("guide", "").put("guide_at", -1).put("showpiece", JSONObject.NULL);
        } else {
            String broken = item.optString("broken_id", "");
            if (!ids.contains(broken)) broken = "";
            e.put("how", Workshop0.cap(item.optString("how"), 160)).put("screen", "landscape".equals(item.optString("screen")) ? "landscape" : "portrait")
                    .put("best", Math.max(old != null ? old.optInt("best", 0) : 0, Math.max(0, item.optInt("best", 0))))
                    .put("plays", old != null ? old.optInt("plays", 0) : 0)
                    .put("hero", old != null ? old.optString("hero", "") : Workshop0.cap(item.optString("hero", ""), 40))
                    .put("broken_id", broken).put("broken_msg", broken.isEmpty() ? "" : Workshop0.cap(item.optString("broken_msg", ""), 400));
        }
        return e;
    }

    /** (a tiny piece of Workshop.cap without Android, for the desk) */
    static final class Workshop0 {
        static String cap(String s, int n) { return s == null ? "" : s.length() > n ? s.substring(0, n) : s; }
    }
}
