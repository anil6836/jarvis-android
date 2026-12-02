package com.anil.jarvis;

import android.content.Context;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

/**
 * 🎨 Phase 3.3C (P4 PC Jarvis): the laptop's studio AI jobs in this phone's monthly workshop limit (the logic is PcMoneyCore).
 * Read with the laptop's other messages (Laptop.take: when Jarvis opens, the half-hourly check, a 💻 tap); everything read in
 * one look is answered with ONE "money" (the free relay allows 250 messages a day). The laptop sends again until it is
 * answered, and an item read twice is counted once.
 */
final class PcMoney {
    private PcMoney() {}

    private static final List<String> done = new ArrayList<>();
    private static boolean asked;

    static PcMoneyCore.Ledger ledger(Context c) {
        return new PcMoneyCore.Ledger() {
            @Override public String monthOf(long ms) { return PcMoneyCore.month(ms, TimeZone.getDefault()); }
            @Override public void add(double rupees, boolean one) { Workshop.spendLaptop(c, rupees, one); }
        };
    }

    /** One spend from Laptop.take (its answer goes with the others in afterTake). */
    static synchronized void onSpend(Context c, JSONObject m) {
        try {
            asked = true;
            for (String s : PcMoneyCore.apply(PcSync.kv(c), ledger(c), m, System.currentTimeMillis())) if (!done.contains(s)) done.add(s);
        } catch (Exception ignored) {}
    }

    /** After Laptop.take: one answer — this phone's month, its limit, the laptop jobs it counted (if it cannot go now, the laptop asks again). */
    static synchronized void afterTake(Context c) {
        if (!asked) return;
        try {
            byte[] k = Laptop.key(c);
            if (k == null) return;
            Prefs p = new Prefs(c);
            long now = System.currentTimeMillis();
            String msg = PcMoneyCore.message(PcCrypto.newId(), now / 1000, PcMoneyCore.month(now, TimeZone.getDefault()), Workshop.spent(c), p.workshopLimit(),
                    Workshop.laptopSpent(c), now, new ArrayList<>(done), p.workshopModel(), p.studioModel(Workshop.PCB), p.studioModel(Workshop.LAB), p.studioModel(Workshop.GAMES));
            new PcLink(k).send(msg);
        } catch (Exception ignored) {
        } finally {
            asked = false;
            done.clear();
        }
    }
}
