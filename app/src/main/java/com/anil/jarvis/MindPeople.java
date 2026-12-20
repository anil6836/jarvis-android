package com.anil.jarvis;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.provider.CallLog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 🧠 S24: people he talked with often in the last six months but not for 30+ days (from the phone's call log, read only,
 * on the phone). Only names go to a think, never numbers. He calls / messages them himself.
 */
final class MindPeople {
    private MindPeople() {}

    static String line(Context c) {
        if (c.checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) return "";
        long now = System.currentTimeMillis(), from = now - 180L * 86_400_000L;
        Map<String, int[]> count = new HashMap<>();
        Map<String, Long> last = new HashMap<>();
        try (Cursor cur = c.getContentResolver().query(CallLog.Calls.CONTENT_URI, new String[]{CallLog.Calls.CACHED_NAME, CallLog.Calls.DATE, CallLog.Calls.DURATION},
                CallLog.Calls.DATE + ">?", new String[]{String.valueOf(from)}, CallLog.Calls.DATE + " DESC")) {
            int n = 0;
            while (cur != null && cur.moveToNext() && n++ < 3000) {
                String name = cur.getString(0);
                if (name == null || name.trim().isEmpty() || cur.getLong(2) < 20) continue; // (saved names, real talks)
                name = name.trim();
                int[] k = count.get(name);
                if (k == null) count.put(name, new int[]{1}); else k[0]++;
                long t = cur.getLong(1);
                if (!last.containsKey(name) || last.get(name) < t) last.put(name, t);
            }
        } catch (Exception e) {
            return "";
        }
        return pick(count, last, now);
    }

    /** Pure: the often-talked (6+ calls) whose last call was 30+ days ago, most-talked first, up to 3. */
    static String pick(Map<String, int[]> count, Map<String, Long> last, long now) {
        List<String> names = new ArrayList<>();
        for (String n : count.keySet()) if (count.get(n)[0] >= 6 && last.containsKey(n) && now - last.get(n) >= 30L * 86_400_000L) names.add(n);
        names.sort((a, b) -> count.get(b)[0] - count.get(a)[0]);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < Math.min(3, names.size()); i++) {
            String n = names.get(i);
            b.append(b.length() == 0 ? "" : "; ").append(n).append(" (talked often, last call ").append((now - last.get(n)) / 86_400_000L).append(" days ago)");
        }
        return b.toString();
    }
}
