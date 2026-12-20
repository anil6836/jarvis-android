package com.anil.jarvis;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.provider.ContactsContract;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 🔕 చదవకూడని వాళ్ళు (Anil, 20 Dec): people, numbers and WhatsApp groups whose messages and / or calls Jarvis never says
 * aloud. Messages from them are left alone (not in 📬 either: his choice); their calls ring with his own ringtone and
 * Jarvis says no name (phone and watch). One exception he chose ("A"): the same muted person calling 3 times within
 * 5 minutes → one line, "… 3 సార్లు కాల్ చేశారు, అర్జెంట్ కావచ్చు", once (then quiet again for 30 minutes).
 * Kept on the phone (in the backup with the other settings).
 */
final class DoNotRead {
    private DoNotRead() {}

    static final String KEY = "dnr_list";
    /** person = a contact / number (direct chats and calls); group = a group chat by its name; chat = a chat by its name, either kind (the 📬 🔕). */
    static final String PERSON = "person", GROUP = "group", CHAT = "chat";
    static final int URGENT_TIMES = 3;
    static final long URGENT_WINDOW_MS = 5 * 60_000L, URGENT_GAP_MS = 30 * 60_000L;

    static final class Entry {
        String name = "", kind = PERSON;
        final List<String> nums = new ArrayList<>();
        boolean msg = true, call = true;
        long at;

        JSONObject json() throws Exception {
            JSONArray n = new JSONArray();
            for (String s : nums) n.put(s);
            return new JSONObject().put("name", name).put("kind", kind).put("nums", n).put("msg", msg).put("call", call).put("at", at);
        }

        static Entry of(JSONObject o) {
            Entry e = new Entry();
            e.name = o.optString("name");
            e.kind = o.optString("kind", PERSON);
            JSONArray n = o.optJSONArray("nums");
            for (int i = 0; n != null && i < n.length(); i++) if (!n.optString(i).isEmpty()) e.nums.add(n.optString(i));
            e.msg = o.optBoolean("msg", true);
            e.call = o.optBoolean("call", true);
            e.at = o.optLong("at");
            return e;
        }

        /** "రవి (…4512) · మెసేజ్‌లు + కాల్స్", "Office 👥 · మెసేజ్‌లు". */
        String line() {
            StringBuilder b = new StringBuilder(name.isEmpty() && !nums.isEmpty() ? "…" + last4(nums.get(0)) : name);
            if (GROUP.equals(kind)) b.append(" 👥");
            else if (!nums.isEmpty() && !name.isEmpty() && !name.replaceAll("[^0-9]", "").endsWith(nums.get(0))) b.append(" (…").append(last4(nums.get(0))).append(")");
            b.append(" · ").append(what());
            return b.toString();
        }

        String what() { return msg && call ? "మెసేజ్‌లు + కాల్స్" : msg ? "మెసేజ్‌లు" : "కాల్స్"; }
    }

    // ---------------------------------------------------------------- pure helpers (desk-tested)

    /** A name as it is compared: lower case, WhatsApp's "~" and emoji / signs dropped, spaces single. */
    static String norm(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replaceAll("^[~\\s]+", "").replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").trim();
    }

    /** The last 10 digits of a phone number ("" when it has fewer than 7 digits: not a number). */
    static String tail(String s) {
        if (s == null) return "";
        String d = s.replaceAll("[^0-9]", "");
        if (d.length() < 7) return "";
        return d.length() > 10 ? d.substring(d.length() - 10) : d;
    }

    static String last4(String s) {
        String d = s == null ? "" : s.replaceAll("[^0-9]", "");
        return d.length() > 4 ? d.substring(d.length() - 4) : d;
    }

    /** Does this entry stand for that chat / caller? group: the chat is a group (null = a call). */
    static boolean matches(Entry e, String nameOrNumber, Boolean group) {
        if (e == null || nameOrNumber == null) return false;
        if (group != null) {
            if (GROUP.equals(e.kind) && !group) return false;
            if (PERSON.equals(e.kind) && group) return false;
        } else if (GROUP.equals(e.kind)) return false; // (calls: people only)
        String t = tail(nameOrNumber);
        if (!t.isEmpty()) for (String n : e.nums) if (n.equals(t)) return true;
        String n = norm(nameOrNumber);
        return !n.isEmpty() && n.equals(norm(e.name));
    }

    /** The rings of a muted caller inside the window, this one included (a second notice of the same ring, within 15 s, is not a new ring). */
    static int countRings(List<Long> rings, long now) {
        rings.removeIf(t -> now - t > URGENT_WINDOW_MS);
        if (!rings.isEmpty() && now - rings.get(rings.size() - 1) < 15_000L) return rings.size();
        rings.add(now);
        return rings.size();
    }

    // ---------------------------------------------------------------- the list

    static synchronized List<Entry> all(Context c) {
        migrate(c);
        List<Entry> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(new Prefs(c).sp.getString(KEY, "[]"));
            for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null) out.add(Entry.of(o)); }
        } catch (Exception ignored) {}
        return out;
    }

    private static void save(Context c, List<Entry> l) {
        try {
            JSONArray a = new JSONArray();
            for (Entry e : l) a.put(e.json());
            new Prefs(c).sp.edit().putString(KEY, a.toString()).apply();
        } catch (Exception ignored) {}
    }

    /** The old 📬 🔕 chats (LaterMessages "quiet") join this list once, as chats whose messages are not read. */
    private static void migrate(Context c) {
        Prefs p = new Prefs(c);
        if (p.sp.getBoolean("dnr_migrated", false)) return;
        try {
            JSONArray a = new JSONArray(p.sp.getString(KEY, "[]"));
            for (String name : LaterMessages.quietFroms(c)) {
                Entry e = new Entry();
                e.name = name;
                e.kind = CHAT;
                e.call = false;
                e.at = System.currentTimeMillis();
                a.put(e.json());
            }
            p.sp.edit().putString(KEY, a.toString()).putBoolean("dnr_migrated", true).apply();
            LaterMessages.clearQuiet(c);
        } catch (Exception ignored) {}
    }

    /** A chat's messages are not read (title = the chat's name or number as the app shows it). */
    static boolean messages(Context c, String title, boolean group) {
        for (Entry e : all(c)) if (e.msg && matches(e, title, group)) return true;
        return false;
    }

    /** A line inside a group from a muted person ("Ravi: …" → Ravi). */
    static boolean sender(Context c, String name) {
        for (Entry e : all(c)) if (e.msg && !GROUP.equals(e.kind) && matches(e, name, false)) return true;
        return false;
    }

    /** A caller whose name Jarvis does not say (who: the saved / shown name, number: when known). */
    static boolean calls(Context c, String who, String number) {
        for (Entry e : all(c)) if (e.call && (matches(e, who, null) || matches(e, number, null))) return true;
        return false;
    }

    /** Adds (or widens) an entry; returns it. */
    static synchronized Entry add(Context c, String name, List<String> numbers, String kind, boolean msg, boolean call) {
        List<Entry> l = all(c);
        List<String> tails = new ArrayList<>();
        if (numbers != null) for (String n : numbers) { String t = tail(n); if (!t.isEmpty() && !tails.contains(t)) tails.add(t); }
        Entry hit = null;
        for (Entry e : l) {
            if (!e.kind.equals(kind)) continue;
            boolean same = !norm(name).isEmpty() && norm(name).equals(norm(e.name));
            for (String t : tails) if (e.nums.contains(t)) same = true;
            if (same) { hit = e; break; }
        }
        if (hit == null) {
            hit = new Entry();
            hit.kind = kind;
            hit.msg = msg;
            hit.call = call;
            l.add(hit);
        } else {
            hit.msg |= msg;
            hit.call |= call;
        }
        if (hit.name.isEmpty() && name != null) hit.name = name.trim();
        for (String t : tails) if (!hit.nums.contains(t)) hit.nums.add(t);
        hit.at = System.currentTimeMillis();
        save(c, l);
        return hit;
    }

    /** Removes what matches (a name or a number, any kind); the removed lines. */
    static synchronized List<String> remove(Context c, String nameOrNumber) {
        List<Entry> l = all(c), keep = new ArrayList<>();
        List<String> gone = new ArrayList<>();
        String n = norm(nameOrNumber), t = tail(nameOrNumber);
        for (Entry e : l) {
            boolean hit = !n.isEmpty() && n.equals(norm(e.name));
            if (!t.isEmpty() && e.nums.contains(t)) hit = true;
            if (hit) gone.add(e.line()); else keep.add(e);
        }
        if (!gone.isEmpty()) save(c, keep);
        return gone;
    }

    static synchronized void removeAt(Context c, int i) {
        List<Entry> l = all(c);
        if (i >= 0 && i < l.size()) { l.remove(i); save(c, l); }
    }

    static List<String> lines(Context c) {
        List<String> out = new ArrayList<>();
        for (Entry e : all(c)) out.add(e.line());
        return out;
    }

    // ---------------------------------------------------------------- contacts (a name → its numbers)

    /** Saved contacts whose name holds q: {name, number}, the exact name first, one row per number (up to 12). */
    static List<String[]> contacts(Context c, String q) {
        List<String[]> out = new ArrayList<>();
        if (q == null || q.trim().isEmpty() || c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return out;
        Map<String, String[]> seen = new LinkedHashMap<>();
        try (Cursor cur = c.getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER},
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?", new String[]{"%" + q.trim() + "%"},
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")) {
            while (cur != null && cur.moveToNext() && seen.size() < 12) {
                String name = cur.getString(0), num = cur.getString(1), t = tail(num);
                if (t.isEmpty() || seen.containsKey(t)) continue;
                seen.put(t, new String[]{name == null ? num : name.trim(), num});
            }
        } catch (Exception ignored) {}
        List<String[]> exact = new ArrayList<>();
        for (String[] r : seen.values()) (norm(r[0]).equals(norm(q)) ? exact : out).add(r);
        exact.addAll(out);
        return exact;
    }

    // ---------------------------------------------------------------- ⚠️ the same muted caller again and again

    private static final Map<String, List<Long>> rings = new HashMap<>();
    private static final Map<String, Long> urgentSaid = new HashMap<>();

    static String ringKey(String who, String number) {
        String t = tail(number);
        return t.isEmpty() ? norm(who) : t;
    }

    /** This ring counted: true when it is the 3rd within 5 minutes and the urgent line was not said in the last 30 minutes. */
    static synchronized boolean urgent(String key, long now) {
        if (key == null || key.isEmpty()) return false;
        List<Long> r = rings.get(key);
        if (r == null) { r = new ArrayList<>(); rings.put(key, r); }
        if (rings.size() > 50) rings.keySet().retainAll(java.util.Collections.singleton(key));
        int n = countRings(r, now);
        if (n < URGENT_TIMES) return false;
        Long said = urgentSaid.get(key);
        if (said != null && now - said < URGENT_GAP_MS) return false;
        urgentSaid.put(key, now);
        return true;
    }
}
