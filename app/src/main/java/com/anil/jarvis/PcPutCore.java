package com.anil.jarvis;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.regex.Pattern;

/**
 * 🗂️ Phase 3.3A (P4 PC Jarvis), the pure half (no Android: tested on a desk against the real laptop code): a ⚡ circuit or a
 * 🔌 PCB made or changed on the laptop, saved on this phone. The laptop sends put {pid, lid, rev, kind, key, base, item,
 * thumb?}; this phone answers put_ok {oks: [{pid, ok, te, key, ver}]} (spec: jarvis-pc-plan.md "దశ 3.3A").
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
        if (!("lab".equals(kind) || "pcb".equals(kind)) || !LID.matcher(lid).matches() || item == null)
            return answer(pid, false, "ఫోన్‌కి ఇది అర్థం కాలేదు (పాత ఫోన్ యాప్?).", null, 0);
        JSONObject done;
        try { done = new JSONObject(kv.get("puts", "{}")); } catch (JSONException e) { done = new JSONObject(); }
        JSONObject mine = done.optJSONObject(lid);
        if (mine != null && mine.optInt("rev", -1) >= rev && s.version(kind, mine.optString("key")) != 0)   // (read twice: say it again)
            return answer(pid, true, "📱 ఇది ఇప్పటికే ఫోన్‌లో సేవ్ అయింది.", mine.optString("key"), mine.optLong("ver"));

        String title = Workshop0.cap(item.optString("title", "").replaceAll("\\p{Cntrl}", " ").trim(), 60);
        boolean lab = "lab".equals(kind);
        if (lab ? !DIGITS.matcher(key).matches() : !PCB_ID.matcher(key).matches()) return answer(pid, false, "ఫోన్‌కి ఇది అర్థం కాలేదు.", null, 0);
        JSONObject board = lab ? item.optJSONObject("board") : null, design = lab ? null : item.optJSONObject("design");
        if (lab && board == null) return answer(pid, false, "సర్క్యూట్ బోర్డ్ లేదు.", null, 0);
        if (!lab && design == null) return answer(pid, false, "PCB డిజైన్ లేదు.", null, 0);

        long have = s.version(kind, key);
        boolean wroteItMyself = mine != null && key.equals(mine.optString("key")) && mine.optLong("ver") == have;
        boolean copy = have != 0 && have != base && !wroteItMyself;
        String finalKey = key;
        if (copy) {   // (his phone copy changed meanwhile: the laptop's goes beside it, as its own)
            if (lab) {
                long at = nowMs;
                while (s.version(kind, String.valueOf(at)) != 0) at++;
                finalKey = String.valueOf(at);
            } else {
                String k = key + "_pc" + Long.toString(nowMs, 36);
                finalKey = k.length() > 48 ? k.substring(0, 48) : k;
            }
            title = Workshop0.cap((title.isEmpty() ? (lab ? "సర్క్యూట్" : "PCB బోర్డ్") : title) + " (ల్యాప్‌టాప్)", 60);
        }

        JSONObject entry;
        if (lab) {
            JSONObject old = copy ? null : s.read(kind, finalKey);
            entry = old != null ? old : new JSONObject().put("ai", false);
            entry.put("at", Long.parseLong(finalKey)).put("title", title.isEmpty() ? "నా సర్క్యూట్" : title).put("board", board).put("from", "laptop");
            entry.remove("auto");
        } else {
            entry = design;
            entry.put("id", finalKey).put("name", title.isEmpty() ? design.optString("name", "నా బోర్డ్") : title).put("at", nowMs);
        }
        String why = s.write(kind, finalKey, entry, lab ? thumb : null);
        if (why != null) return answer(pid, false, why, null, 0);
        long ver = s.version(kind, finalKey);
        mine = new JSONObject().put("rev", rev).put("key", finalKey).put("ver", ver);
        done.put(lid, mine);
        while (done.length() > 200) { Iterator<String> it = done.keys(); if (it.hasNext()) done.remove(it.next()); else break; }
        kv.put("puts", done.toString());
        String name = (lab ? "⚡ " : "🔌 ") + (lab ? entry.optString("title") : entry.optString("name"));
        return answer(pid, true, copy ? "📱 ఫోన్‌లోది ఈలోపు మారింది, అందుకే వేరే కాపీగా సేవ్ చేశాను: " + name : "📱 ఫోన్‌లో సేవ్ అయింది: " + name, finalKey, ver);
    }

    /** (a tiny piece of Workshop.cap without Android, for the desk) */
    static final class Workshop0 {
        static String cap(String s, int n) { return s == null ? "" : s.length() > n ? s.substring(0, n) : s; }
    }
}
