package com.anil.jarvis;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * 🗂️ Phase 3.2 (P4 PC Jarvis), the pure half (no Android: tested on a desk against the real laptop code): one thing he made in a phone studio — 🛠️ a 3D model, 🎮 a game, ⚡ a circuit, 🔌 a PCB — sent to
 * the paired laptop, which opens it big in the same studio page (its viewer window has no network; jarvis-pc studio.js /
 * studioview.js). Only on his tap (💻 in the studio shelf), locked like every laptop message; the relay keeps a big one as a
 * file for 3 hours. Only what the page needs goes: the parts' code / the board / the design, the name, the small picture (and
 * a game's own hero picture). Never his keys, photos, voice, money or anything else. The spec is in jarvis-pc-plan.md
 * ("దశ 3.2"): phone → laptop show {sid, kind, key, at, ver, item, thumb?}; laptop → phone shown {sid, ok, te, code?}.
 * (ver, 3.3A: the phone file's last-modified time; the laptop sends it back as "base" with its changes.)
 */
final class PcShowCore {
    private PcShowCore() {}

    static final String[] KINDS = {"3d", "game", "lab", "pcb"};
    /** The relay takes up to 15 MB; the lock and base64 add about a third. */
    static final int MAX_CHARS = 9 * 1024 * 1024;

    static final class TooBig extends Exception {}

    /** A part's short name from its status line (the phone's own Workshop.partLabel), or null to send none. */
    interface Labels { String of(String status, String id); }

    static boolean known(String kind) {
        for (String k : KINDS) if (k.equals(kind)) return true;
        return false;
    }

    private static JSONArray parts(JSONArray ps, Labels labels) throws JSONException {
        JSONArray out = new JSONArray();
        for (int i = 0; ps != null && i < ps.length(); i++) {
            JSONObject p = ps.optJSONObject(i);
            if (p == null || p.optString("id").isEmpty()) continue;
            String status = p.optString("status", p.optString("id"));
            JSONObject o = new JSONObject().put("id", p.optString("id")).put("status", status).put("code", p.optString("code"));
            if (labels != null) o.put("label", labels.of(status, p.optString("id")));
            out.put(o);
        }
        return out;
    }

    /** The item for one kind, from what the phone saved: only the fields the laptop's page uses. Pure (desk-tested). */
    static JSONObject item(String kind, JSONObject saved, String heroB64, Labels labels) throws JSONException {
        JSONObject it = new JSONObject().put("title", saved.optString(kind.equals("pcb") ? "name" : "title"));
        switch (kind) {
            case "3d":
                it.put("what", saved.optString("what")).put("model", saved.optString("model")).put("cost", saved.optDouble("cost", 0))
                        .put("parts", parts(saved.optJSONArray("parts"), labels));
                it.put("gone", saved.optJSONArray("gone") == null ? new JSONArray() : saved.optJSONArray("gone"));
                it.put("paints", saved.optJSONArray("paints") == null ? new JSONArray() : saved.optJSONArray("paints"));
                break;
            case "game":
                it.put("how", saved.optString("how")).put("screen", "landscape".equals(saved.optString("screen")) ? "landscape" : "portrait")
                        .put("best", saved.optInt("best", 0)).put("hero", saved.optString("hero", "")).put("cost", saved.optDouble("cost", 0))
                        .put("parts", parts(saved.optJSONArray("parts"), null));
                if (heroB64 != null && !heroB64.isEmpty()) it.put("heroPng", heroB64);
                break;
            case "lab":
                it.put("board", saved.optJSONObject("board")).put("cost", saved.optBoolean("ai") ? saved.optDouble("cost", 0) : 0);
                break;
            case "pcb":
                it.put("design", saved);
                break;
            default:
                throw new JSONException("kind");
        }
        return it;
    }

    /** The whole "show" message (locked by PcLink.send). Pure. */
    static String message(String kind, String key, JSONObject saved, String thumbB64, String heroB64, Labels labels, String sid, String msgId, long tSec, long ver)
            throws JSONException, TooBig {
        JSONObject m = new JSONObject().put("v", 1).put("id", msgId).put("t", tSec).put("k", "show")
                .put("sid", sid).put("kind", kind).put("key", key).put("at", saved.optLong("at", 0)).put("ver", ver).put("item", item(kind, saved, heroB64, labels));
        if (thumbB64 != null && !thumbB64.isEmpty() && thumbB64.length() <= 600_000) m.put("thumb", thumbB64);
        String s = m.toString();
        if (s.length() > MAX_CHARS) {
            m.remove("thumb");   // (the picture first)
            s = m.toString();
            if (s.length() > MAX_CHARS) throw new TooBig();
        }
        return s;
    }

}
