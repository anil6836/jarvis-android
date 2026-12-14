package com.anil.jarvis;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 🪄 ఆటో వీడియో → 📤 other video editor apps (15 Dec, his "A,B,C కూడా చేయి"):
 * A. Jarvis's picks (or the project's shots) opened in the editor app he names, by Android's own share (only apps on his
 *    phone that take videos; the list comes from the phone itself).
 * C. His switch (default off): after A, in that app, Jarvis taps only "Next / Import / Add / Done"-like buttons to reach
 *    a new project with the clips — never pay / Pro / sign-in / share / post / delete / export buttons; stops after a few
 *    taps, when he leaves the app, or when nothing fits. Other apps' files are never opened; nothing is taken apart.
 * (B, the 📦 edit kit, is EditKit.)
 */
final class OtherEditors {
    private OtherEditors() {}

    /** Editors we know by name (package, name, the Telugu / English words he may say). Any other app that takes videos and looks like an editor also shows. */
    static final String[][] KNOWN = {
            {"com.lemon.lvoverseas", "CapCut", "capcut|cap cut|క్యాప్‌కట్|క్యాప్ కట్|కాప్ కట్|క్యాప్కట్"},
            {"com.frontrow.vlog", "VN", "vn|v n|వీఎన్|వి ఎన్|వీ ఎన్"},
            {"com.camerasideas.instashot", "InShot", "inshot|in shot|ఇన్‌షాట్|ఇన్ షాట్|ఇన్షాట్"},
            {"com.nexstreaming.app.kinemasterfree", "KineMaster", "kinemaster|kine master|కైన్‌మాస్టర్|కైన్ మాస్టర్|కైన్మాస్టర్"},
            {"com.camerasideas.trimmer", "YouCut", "youcut|you cut|యూకట్|యూ కట్"},
            {"com.cyberlink.powerdirector.DRA140225_01", "PowerDirector", "powerdirector|power director|పవర్ డైరెక్టర్"},
            {"com.wondershare.filmorago", "Filmora", "filmora|ఫిల్మోరా"},
            {"com.google.android.apps.photos", "Google Photos", "google photos|గూగుల్ ఫోటోస్|గూగుల్ ఫోటోలు"},
    };

    static final class Editor {
        String pkg, label, activity = "";   // activity: the share target ("" = it can only be opened)
        boolean known;
    }

    private static boolean looksLikeEditor(String label) {
        String l = label.toLowerCase(Locale.ROOT);
        return l.matches(".*(edit|cut|video maker|movie|film|studio|reel|director|ఎడిట్).*");
    }

    /** The video editors on his phone: those that take shared videos first, then known ones that can only be opened. */
    static List<Editor> list(Context c) {
        List<Editor> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        PackageManager pm = c.getPackageManager();
        try {
            for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_SEND_MULTIPLE).setType("video/*"), 0)) {
                String pkg = r.activityInfo.packageName;
                if (pkg.equals(c.getPackageName()) || seen.contains(pkg)) continue;
                String label = String.valueOf(r.loadLabel(pm));
                String appLabel = JarvisAccessibility.label(c, pkg);
                boolean known = known(pkg) != null;
                if (!known && !looksLikeEditor(appLabel) && !looksLikeEditor(label)) continue;
                Editor e = new Editor();
                e.pkg = pkg;
                e.label = known ? known(pkg)[1] : appLabel;
                e.activity = r.activityInfo.name;
                e.known = known;
                out.add(e);
                seen.add(pkg);
            }
        } catch (Exception ignored) {}
        for (String[] k : KNOWN) {
            if (seen.contains(k[0])) continue;
            if (pm.getLaunchIntentForPackage(k[0]) == null) continue;
            Editor e = new Editor();
            e.pkg = k[0];
            e.label = k[1];
            e.known = true;
            out.add(e);
            seen.add(k[0]);
        }
        return out;
    }

    private static String[] known(String pkg) {
        for (String[] k : KNOWN) if (k[0].equals(pkg)) return k;
        return null;
    }

    /** The editor he named in his words (installed), or null. */
    static Editor find(Context c, String said) {
        if (said == null) return null;
        String s = " " + said.toLowerCase(Locale.ROOT) + " ";
        List<Editor> all = list(c);
        for (Editor e : all) {
            String[] k = known(e.pkg);
            if (k != null) for (String w : k[2].split("\\|")) if (contains(s, w)) return e;
            if (e.label.length() >= 2 && contains(s, e.label.toLowerCase(Locale.ROOT))) return e;
        }
        return null;
    }

    /** Was a known editor named (even one not on the phone)? Its name, else null. */
    static String named(String said) {
        if (said == null) return null;
        String s = " " + said.toLowerCase(Locale.ROOT) + " ";
        for (String[] k : KNOWN) for (String w : k[2].split("\\|")) if (contains(s, w)) return k[1];
        return null;
    }

    private static boolean contains(String s, String w) {
        if (w.matches("[a-z ]+")) return s.matches("(?s).*[^a-z]" + java.util.regex.Pattern.quote(w) + "[^a-z].*");
        return s.contains(w);
    }

    /** His words without the app's name and "లో తెరువు / కి ఇవ్వు" (so the rest is only the days / place / person). */
    static String strip(String said) {
        String s = " " + (said == null ? "" : said) + " ";
        for (String[] k : KNOWN) for (String w : k[2].split("\\|")) s = s.replaceAll("(?i)(?<![A-Za-z])" + java.util.regex.Pattern.quote(w) + "(?![A-Za-z])\\s*(యాప్\\s*)?(లో|కి|కు|లోకి)?", " ");
        s = s.replaceAll("(తెరువు|ఓపెన్ చేయి|ఓపెన్|ఇవ్వు|పంపు|పెట్టు|ఎడిటర్|ఎడిట్ చేయడానికి)", " ");
        return s.replaceAll("\\s+", " ").trim();
    }

    /** The share intent that opens e with these files, in this order. */
    static Intent intent(Editor e, List<Uri> uris, List<String> mimes) {
        boolean anyV = false, anyI = false;
        for (String m : mimes) { if (m.startsWith("video")) anyV = true; else anyI = true; }
        String type = anyV && anyI ? "*/*" : anyV ? "video/*" : "image/*";
        Intent i = new Intent(uris.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE).setType(type);
        if (uris.size() == 1) i.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        else i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, new ArrayList<>(uris));
        ClipData cd = ClipData.newRawUri("", uris.get(0));
        for (int k = 1; k < uris.size(); k++) cd.addItem(new ClipData.Item(uris.get(k)));
        i.setClipData(cd);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setClassName(e.pkg, e.activity);
        return i;
    }

    /** A: opens e (from a screen of Jarvis's) with the files; then C when his switch is on. Returns an honest line. */
    static String open(Activity a, Editor e, List<Uri> uris, List<String> mimes) {
        if (uris.isEmpty()) return "ఇవ్వడానికి ఫోటోలు / వీడియోలు లేవు";
        if (uris.size() > 50) { uris = new ArrayList<>(uris.subList(0, 50)); mimes = new ArrayList<>(mimes.subList(0, 50)); }
        try {
            if (e.activity.isEmpty()) {
                Intent l = a.getPackageManager().getLaunchIntentForPackage(e.pkg);
                if (l == null) return e.label + " ఫోన్‌లో లేదు";
                a.startActivity(l);
                return "📂 " + e.label + " షేర్ ద్వారా ఫైళ్లు తీసుకోదు: యాప్ తెరిచాను. ఫైళ్లు ఆ యాప్‌లో మీరే ఎంచుకోండి.";
            }
            a.startActivity(intent(e, uris, mimes));
        } catch (Exception x) { return e.label + " తెరవలేకపోయాను: " + x.getClass().getSimpleName(); }
        if (driveOn(a)) {
            if (!JarvisAccessibility.enabled()) return "📤 " + e.label + " లో " + uris.size() + " తెరిచాను. 🤖 Jarvis నొక్కడానికి స్క్రీన్ సర్వీస్ (Accessibility) ఆఫ్‌లో ఉంది.";
            drive(a.getApplicationContext(), e.pkg, e.label);
        }
        return "📤 " + e.label + " లో " + uris.size() + " ఫోటోలు / వీడియోలు తెరిచాను.";
    }

    // ================================================================ C: Jarvis taps the import buttons (his switch)

    static boolean driveOn(Context c) { return AutoVideo.sp(c).getBoolean("drive_other", false); }

    static void setDrive(Context c, boolean on) { AutoVideo.sp(c).edit().putBoolean("drive_other", on).apply(); }

    /** The only buttons C may tap (exact short labels). */
    static final String[] WANT = {"next", "import", "add", "add to project", "done", "start editing", "edit", "use", "తర్వాత", "తదుపరి", "ముందుకు", "దిగుమతి",
            "జోడించు", "చేర్చు", "పూర్తయింది", "పూర్తి", "ఎడిట్"};

    /** Never a button with any of these words (on it or inside it). */
    static final String[] NEVER = {"pay", "buy", "purchase", "price", "subscribe", "subscription", "pro", "premium", "upgrade", "vip", "unlock", "trial", "ad", "ads",
            "reward", "watch", "share", "post", "publish", "upload", "export", "save", "delete", "remove", "discard", "clear", "sign", "login", "log in", "register",
            "account", "google", "facebook", "password", "otp", "rate", "review", "invite", "contact", "call", "follow", "permission", "allow", "settings", "report",
            "template", "₹", "$", "చెల్లించు", "కొను", "సబ్‌స్క్రైబ్", "ప్రో", "ప్రీమియం", "షేర్", "పోస్ట్", "అప్‌లోడ్", "ఎగుమతి", "సేవ్", "తొలగించు", "డిలీట్",
            "లాగిన్", "సైన్", "పాస్‌వర్డ్", "ప్రకటన", "అనుమతి"};

    private static volatile boolean driving;

    /** Watches pkg for up to 40 s and taps at most 4 allowed buttons, one at a time; stops when he leaves the app. */
    static void drive(Context app, String pkg, String label) {
        if (driving) return;
        driving = true;
        Handler main = new Handler(Looper.getMainLooper());
        main.post(() -> Toast.makeText(app, "🤖 Jarvis " + label + " లో దిగుమతి బటన్లు నొక్కుతోంది (ఆపాలంటే వెనక్కి నొక్కండి)", Toast.LENGTH_LONG).show());
        new Thread(() -> {
            int taps = 0;
            boolean seen = false;
            long start = SystemClock.uptimeMillis(), lastTap = 0, awaySince = 0;
            StringBuilder did = new StringBuilder();
            try {
                while (SystemClock.uptimeMillis() - start < 40_000 && taps < 4) {
                    SystemClock.sleep(1200);
                    if (!JarvisAccessibility.enabled()) break;
                    long now = SystemClock.uptimeMillis();
                    if (!pkg.equals(JarvisAccessibility.currentPackage())) {
                        if (seen) { if (awaySince == 0) awaySince = now; else if (now - awaySince > 3000) break; }
                        continue;
                    }
                    awaySince = 0;
                    seen = true;
                    String t = JarvisAccessibility.tapStep(pkg, WANT, NEVER);
                    if (t == null) break;
                    if (!t.isEmpty()) { taps++; lastTap = now; did.append(did.length() == 0 ? "" : " → ").append(t); SystemClock.sleep(1500); }
                    else if (taps > 0 && now - lastTap > 6000) break;
                    else if (taps == 0 && now - start > 20_000) break;
                }
            } finally {
                driving = false;
                final String msg = taps > 0 ? "🤖 నొక్కాను: " + did + ". ఇక్కడ నుంచి మీరే ఎడిట్ చేయండి." : "🤖 నొక్కాల్సిన బటన్ కనిపించలేదు: ఇక్కడ నుంచి మీరే కొనసాగించండి.";
                main.post(() -> Toast.makeText(app, msg, Toast.LENGTH_LONG).show());
            }
        }, "jarvis-drive-editor").start();
    }
}
