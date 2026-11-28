package com.anil.jarvis;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 🔄 Phase 3.1 (P4 PC Jarvis): his 🧠 memories, 🎯 missions, 📝 notes and 📔 diary also on the laptop.
 * This PHONE keeps the one true copy. It tells the laptop what changed since the last batch (or everything, when the
 * laptop has nothing or lost a batch); the laptop's own changes come as "edit" requests that this phone does itself.
 * Pure Java (no Android) so it is tested on a desk against the real laptop code. The spec is in jarvis-pc-plan.md
 * ("దశ 3.1"): phone → laptop sync {seq, base, full, put, del, diaryOn, done, fail, off?};
 * laptop → phone sync_req {have}, sync_ack {seq}, edit {edits:[{eid, list, op, id?, text?, date?}]}.
 * Never synced: keys, OTPs, call details, money SMS digits, Amma's talk, other people's places, car cam details, faces.
 */
final class PcSyncCore {
    private PcSyncCore() {}

    static final String[] LISTS = {"mem", "mis", "note", "diary"};
    private static final Pattern ID = Pattern.compile("^[A-Za-z0-9_.:-]{1,48}$");
    private static final Pattern EID = Pattern.compile("^[0-9a-f]{16}$");
    private static final Pattern DATE = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");

    /** Where the lists live, and doing one laptop change (null = done, else the Telugu reason it was not). */
    interface Data {
        List<JSONObject> list(String list);
        boolean diaryOn();
        String apply(String list, String op, String id, String text, String date);
    }

    /** Small saved state (the phone keeps it in private preferences, out of every backup). */
    interface Kv {
        String get(String key, String dflt);
        void put(String key, String value);
    }

    /** One batch ready to send; commit() it only after the relay took it. */
    static final class Batch {
        final String json;
        final int seq;
        final JSONObject maps;
        final boolean diaryOn, off;
        Batch(String json, int seq, JSONObject maps, boolean diaryOn, boolean off) { this.json = json; this.seq = seq; this.maps = maps; this.diaryOn = diaryOn; this.off = off; }
    }

    // ---------------------------------------------------------------- what goes, and how a change is seen

    /** Only these fields ever leave the phone (memories, missions, notes: id / text / time; missions: done; diary: date). */
    static JSONObject ship(String list, JSONObject o) throws JSONException {
        JSONObject s = new JSONObject().put("id", o.optString("id")).put("text", o.optString("text")).put("t", o.optLong("t"));
        if (list.equals("mis")) {
            s.put("done", o.optBoolean("done"));
            if (o.has("doneAt")) s.put("doneAt", o.optLong("doneAt"));
        }
        if (list.equals("diary")) s.put("date", o.optString("date"));
        return s;
    }

    static String hash(String list, JSONObject o) {
        String c = list + "\u0001" + o.optString("id") + "\u0001" + o.optString("text") + "\u0001" + o.optLong("t") + "\u0001"
                + (list.equals("mis") ? o.optBoolean("done") + "\u0001" + o.optLong("doneAt") : "") + "\u0001" + (list.equals("diary") ? o.optString("date") : "");
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(c.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 6; i++) b.append(String.format("%02x", d[i] & 0xff));
            return b.toString();
        } catch (Exception e) {
            return Integer.toHexString(c.hashCode());
        }
    }

    static JSONObject envelope(String kind, String id, long tSec) throws JSONException {
        return new JSONObject().put("v", 1).put("id", id).put("t", tSec).put("k", kind);
    }

    static int seq(Kv kv) {
        try { return Integer.parseInt(kv.get("seq", "0")); } catch (NumberFormatException e) { return 0; }
    }

    /**
     * The next batch: changes since the last batch sent (full = everything). done / fail: the laptop's edits just
     * handled. evenEmpty: send even when nothing changed (an answer to the laptop's question). null = nothing to send.
     */
    static Batch build(Data d, Kv kv, boolean full, List<String> done, JSONArray fail, boolean evenEmpty, String msgId, long tSec) throws JSONException {
        int seq = seq(kv);
        if (seq == 0) full = true;   // the laptop has never had anything from this phone
        JSONObject oldMaps;
        try { oldMaps = new JSONObject(kv.get("maps", "{}")); } catch (JSONException e) { oldMaps = new JSONObject(); full = true; }
        boolean diaryOn = d.diaryOn();
        boolean diaryWas = "1".equals(kv.get("diaryOn", "1"));
        JSONObject put = new JSONObject(), del = new JSONObject(), maps = new JSONObject();
        int changes = diaryOn != diaryWas ? 1 : 0;
        for (String l : LISTS) {
            JSONObject m = new JSONObject(), old = full ? new JSONObject() : oldMaps.optJSONObject(l);
            if (old == null) old = new JSONObject();
            JSONArray p = new JSONArray(), dl = new JSONArray();
            List<JSONObject> items = l.equals("diary") && !diaryOn ? new ArrayList<>() : d.list(l);
            for (JSONObject o : items) {
                String id = o.optString("id");
                if (!ID.matcher(id).matches() || m.has(id)) continue;
                String h = hash(l, o);
                m.put(id, h);
                if (!h.equals(old.optString(id, ""))) { p.put(ship(l, o)); changes++; }
            }
            if (!full) {
                for (Iterator<String> it = old.keys(); it.hasNext(); ) {
                    String id = it.next();
                    if (!m.has(id)) { dl.put(id); changes++; }
                }
            }
            if (p.length() > 0) put.put(l, p);
            if (dl.length() > 0) del.put(l, dl);
            maps.put(l, m);
        }
        boolean news = done != null && !done.isEmpty() || fail != null && fail.length() > 0;
        if (!full && changes == 0 && !news && !evenEmpty) return null;
        JSONObject msg = envelope("sync", msgId, tSec).put("seq", seq + 1).put("base", full ? 0 : seq).put("full", full)
                .put("put", put).put("del", del).put("diaryOn", diaryOn);
        if (done != null && !done.isEmpty()) msg.put("done", new JSONArray(done));
        if (fail != null && fail.length() > 0) msg.put("fail", fail);
        return new Batch(msg.toString(), seq + 1, maps, diaryOn, false);
    }

    /** Sync switched off here: the laptop drops its copy. */
    static Batch off(Kv kv, String msgId, long tSec) throws JSONException {
        int seq = seq(kv) + 1;
        return new Batch(envelope("sync", msgId, tSec).put("seq", seq).put("off", true).toString(), seq, new JSONObject(), false, true);
    }

    /** After the relay took the batch. */
    static void commit(Kv kv, Batch b, long nowMs) {
        kv.put("seq", String.valueOf(b.seq));
        kv.put("maps", b.off ? "{}" : b.maps.toString());
        kv.put("diaryOn", b.diaryOn ? "1" : "0");
        kv.put("sentAt", String.valueOf(nowMs));
    }

    /** The laptop asks: it has batch `have`. When that is not the last one sent here, it gets everything. */
    static boolean wantsFull(Kv kv, int have) {
        int seq = seq(kv);
        return seq == 0 || have != seq;
    }

    /** The laptop took batch `seq`. */
    static boolean onAck(Kv kv, int seq, long nowMs) {
        if (seq <= 0 || seq != seq(kv)) return false;
        kv.put("ack", String.valueOf(seq));
        kv.put("ackAt", String.valueOf(nowMs));
        return true;
    }

    /** Does the laptop's changes once each (by eid). done / fail are filled for the answer batch. */
    static void onEdits(Data d, Kv kv, JSONArray edits, boolean syncOn, List<String> done, JSONArray fail) throws JSONException {
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (String e : kv.get("eids", "").split(",")) if (!e.isEmpty()) seen.add(e);
        for (int i = 0; edits != null && i < edits.length() && i < 20; i++) {
            JSONObject e = edits.optJSONObject(i);
            if (e == null) continue;
            String eid = e.optString("eid"), list = e.optString("list"), op = e.optString("op");
            if (!EID.matcher(eid).matches()) continue;
            if (seen.contains(eid)) { if (!done.contains(eid)) done.add(eid); continue; }   // already done once: just say so again
            String why;
            if (!syncOn) why = "ఫోన్‌లో నోట్స్ sync ఆఫ్";
            else if (!okOp(list, op)) why = "ఆ మార్పు ఫోన్‌కి తెలియదు";
            else if (list.equals("diary") && !d.diaryOn()) why = "ఫోన్‌లో డైరీ sync ఆఫ్";
            else {
                String id = e.optString("id", ""), text = clean(e.optString("text", ""), list.equals("diary") ? 8000 : list.equals("mem") ? 400 : list.equals("mis") ? 300 : 2000);
                String date = e.optString("date", "");
                if (!date.isEmpty() && !DATE.matcher(date).matches()) date = "";
                if (op.equals("add") && text.isEmpty()) why = "ఖాళీ మాట";
                else if (!op.equals("add") && !ID.matcher(id).matches()) why = "అది దొరకలేదు";
                else why = d.apply(list, op, id, text, date);
            }
            seen.add(eid);
            if (why == null) done.add(eid);
            else fail.put(new JSONObject().put("eid", eid).put("why", why));
        }
        while (seen.size() > 300) { Iterator<String> it = seen.iterator(); it.next(); it.remove(); }
        kv.put("eids", String.join(",", seen));
    }

    static boolean okOp(String list, String op) {
        switch (list) {
            case "mis": return op.equals("add") || op.equals("del") || op.equals("done") || op.equals("undone");
            case "mem": case "note": case "diary": return op.equals("add") || op.equals("del");
            default: return false;
        }
    }

    /** No control characters (line breaks stay), trimmed, cut. */
    static String clean(String s, int max) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length() && b.length() < max; i++) {
            char ch = s.charAt(i);
            if (ch == '\n' || ch >= ' ' && ch != 0x7F) b.append(ch);
        }
        return b.toString().trim();
    }

    /** How many of each list the laptop has (by the last batch sent). */
    static int[] counts(Kv kv) {
        int[] n = new int[LISTS.length];
        try {
            JSONObject m = new JSONObject(kv.get("maps", "{}"));
            for (int i = 0; i < LISTS.length; i++) { JSONObject x = m.optJSONObject(LISTS[i]); n[i] = x == null ? 0 : x.length(); }
        } catch (JSONException ignored) {}
        return n;
    }
}
