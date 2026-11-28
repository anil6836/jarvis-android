package com.anil.jarvis;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;

/**
 * 🗂️ Phase 3.2 (P4 PC Jarvis): one thing he made in a phone studio — 🛠️ a 3D model, 🎮 a game, ⚡ a circuit, 🔌 a PCB — sent to
 * the paired laptop, which opens it big in the same studio page (its viewer window has no network; jarvis-pc studio.js /
 * studioview.js). Only on his tap (💻 in the studio shelf), locked like every laptop message; the relay keeps a big one as a
 * file for 3 hours. Only what the page needs goes: the parts' code / the board / the design, the name, the small picture (and
 * a game's own hero picture). Never his keys, photos, voice, money or anything else. The spec is in jarvis-pc-plan.md
 * ("దశ 3.2"): phone → laptop show {sid, kind, key, at, item, thumb?}; laptop → phone shown {sid, ok, te, code?}.
 * This half reads the saved files and sends; the message itself is built by PcShowCore.
 */
final class PcShow {
    private PcShow() {}

    static boolean known(String kind) { return PcShowCore.known(kind); }

    // ---------------------------------------------------------------- on the phone

    private static String b64(File f, int max) {
        try {
            if (f == null || !f.isFile() || f.length() > max) return null;
            return android.util.Base64.encodeToString(java.nio.file.Files.readAllBytes(f.toPath()), android.util.Base64.NO_WRAP);
        } catch (Exception e) { return null; }
    }

    private static JSONObject readJson(File f) {
        try {
            if (!f.isFile() || f.length() > 12L * 1024 * 1024) return null;
            return new JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (Exception e) { return null; }
    }

    /** His 💻 tap (background thread): reads the saved thing, sends it, waits for the laptop's answer. */
    static Laptop.Result send(Context c, String kind, String key) {
        if (!Laptop.paired(c)) return new Laptop.Result(false, Laptop.NO_KEY);
        if (!known(kind)) return new Laptop.Result(false, "ఇది ల్యాప్‌టాప్‌లో ఇంకా తెరుచుకోదు.");
        JSONObject saved = null;
        String thumb = null, hero = null;
        long ver = 0;   // (3.3A: which version of the phone's file the laptop got)
        try {
            if (kind.equals("pcb")) { saved = Pcbs.load(c, key); ver = new File(Pcbs.dir(c), key + ".json").lastModified(); }
            else {
                long at = Long.parseLong(key);
                File dir = kind.equals("3d") ? Workshop.dir(c) : kind.equals("game") ? GameStudio.dir(c) : CircuitLab.dir(c);
                saved = readJson(new File(dir, at + ".json"));
                ver = new File(dir, at + ".json").lastModified();
                thumb = b64(kind.equals("3d") ? Workshop.thumb(c, at) : kind.equals("game") ? GameStudio.thumb(c, at) : CircuitLab.thumb(c, at), 400_000);
                if (kind.equals("game")) hero = GameStudio.heroB64(c, at);
            }
        } catch (Exception ignored) {}
        if (saved == null) return new Laptop.Result(false, "ఇది ఫోన్‌లో దొరకలేదు (తీసేశారేమో).");
        String sid = PcCrypto.newId();
        String json;
        try {
            json = PcShowCore.message(kind, key, saved, thumb, hero, kind.equals("3d") ? Workshop::partLabel : null, sid, PcCrypto.newId(), System.currentTimeMillis() / 1000, ver);
        } catch (PcShowCore.TooBig e) {
            return new Laptop.Result(false, "ఇది చాలా పెద్దది: ల్యాప్‌టాప్‌కి పంపలేను (9 MB దాటింది).");
        } catch (JSONException e) {
            return new Laptop.Result(false, "ఇది పంపేలా లేదు (ఫైల్ పాడైందేమో).");
        }
        return Laptop.show(c, json, sid);
    }
}
