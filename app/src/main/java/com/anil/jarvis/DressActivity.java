package com.anil.jarvis;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.location.Location;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 👔 Jarvis డ్రెస్ సలహా (camera + studio build 6, 4 Dec 2026): 👕 his wardrobe (one photo each; colour and pattern read
 * on the phone), 📅 "ఈ రోజు ఏం వేసుకోవాలి?" (occasion + weather, no repeats this week, 🧺 waiting to be washed), 🤝 which
 * shirt with which pant (✅ / ⚠️ reasons) and the shoes / belt / watch, 🛒 what to buy next (advice only; Jarvis never
 * buys or pays), 🎨 colours that suit him (from a selfie, on the phone) — all ₹0 — and, only on his tap with the cost
 * shown first: 🪞 a mark for his mirror selfie (his brain), 🧍 try-on with his own photo and ✂️ hair / beard looks (the
 * picture AI he picks). His clothes photos stay inside Jarvis on the phone.
 */
public class DressActivity extends Activity {
    static final String EXTRA_SECTION = "section";
    private static final int REQ_ADD_PICK = 41, REQ_ADD_CAM = 42, REQ_ME_PICK = 43, REQ_ME_CAM = 44, REQ_CAM_PERM = 45;

    static void open(Context c, String section) {
        Intent i = new Intent(c, DressActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (section != null) i.putExtra(EXTRA_SECTION, section);
        c.startActivity(i);
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private Prefs p;
    private LinearLayout box, tabs;
    private TextView busyView;
    private boolean destroyed;

    private String section = "wardrobe", occasion = "casual", meFor = "", hairOpt = "short", pairId = "";
    private DressSense.Weather weather;
    private boolean weatherAsked;
    private Bitmap me;
    private final Set<String> tryIds = new LinkedHashSet<>();
    private String lastAnswer = "";
    private int camReq;
    private boolean camFront;

    private static final String[][] SECTIONS = {{"wardrobe", "👕 నా అల్మారా"}, {"today", "📅 ఈ రోజు"}, {"pairs", "🤝 జతలు"}, {"mirror", "🪞 అద్దం సెల్ఫీ"},
            {"tryon", "🧍 వేసుకుని చూడు"}, {"colours", "🎨 నప్పే రంగులు"}, {"hair", "✂️ హెయిర్ / గడ్డం"}, {"buy", "🛒 ఏం కొనాలి"}};

    private int dp(float v) { return Ui.dp(this, v); }

    // ================================================================ life

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        p = new Prefs(this);
        getWindow().setStatusBarColor(Ui.INK);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.INK);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(6), dp(8), dp(6), dp(6));
        top.setBackgroundColor(Ui.DEEP);
        TextView back = Ui.text(this, "‹", 22, Ui.TEXT);
        back.setPadding(dp(10), 0, dp(12), 0);
        back.setOnClickListener(v -> finish());
        top.addView(back);
        top.addView(Ui.text(this, "👔 డ్రెస్ సలహా", 17, Ui.TEXT), new LinearLayout.LayoutParams(0, -2, 1));
        col.addView(top);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setBackgroundColor(Ui.DEEP);
        tabs = new LinearLayout(this);
        tabs.setPadding(dp(6), dp(2), dp(6), dp(8));
        hs.addView(tabs);
        col.addView(hs);
        ScrollView sv = new ScrollView(this);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(10), dp(14), dp(28));
        sv.addView(box);
        col.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        busyView = Ui.text(this, "", 15, Color.WHITE);
        busyView.setBackground(Ui.round(this, 0xE6000000, 0x6674E4FF, 14));
        busyView.setPadding(dp(16), dp(10), dp(16), dp(10));
        busyView.setVisibility(View.GONE);
        root.addView(busyView, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(root);
        String s = getIntent().getStringExtra(EXTRA_SECTION);
        show(s == null || s.isEmpty() ? "wardrobe" : s);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        String s = i.getStringExtra(EXTRA_SECTION);
        if (s != null && !s.isEmpty()) show(s);
    }

    @Override protected void onDestroy() { destroyed = true; work.shutdownNow(); ui.removeCallbacksAndMessages(null); super.onDestroy(); }

    // ================================================================ little helpers

    private void busy(String s) { busyView.setText(s == null ? "" : s); busyView.setVisibility(s == null ? View.GONE : View.VISIBLE); }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private TextView chip(String s, boolean on, View.OnClickListener l) {
        TextView t = Ui.text(this, s, 13, on ? 0xFF05202A : Ui.TEXT);
        t.setPadding(dp(11), dp(6), dp(11), dp(6));
        t.setBackground(Ui.round(this, on ? Ui.CYAN : Ui.PANEL2, on ? 0 : Ui.LINE2, 999));
        t.setOnClickListener(l);
        return t;
    }

    private TextView gold(String s, View.OnClickListener l) {
        TextView t = chip(s, false, l);
        t.setTextSize(15);
        t.setBackground(Ui.round(this, Ui.GOLD, 0, 999));
        t.setTextColor(Ui.GOLD_INK);
        return t;
    }

    private LinearLayout row() {
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.setHorizontalScrollBarEnabled(false);
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(4), 0, dp(4));
        h.addView(r);
        box.addView(h, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    private void add(LinearLayout r, View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(6);
        r.addView(v, lp);
    }

    private TextView note(String s) {
        TextView t = Ui.text(this, s, 12.5f, Ui.MUTED);
        t.setPadding(dp(2), dp(6), dp(2), dp(4));
        box.addView(t);
        return t;
    }

    private TextView head(String s) {
        TextView t = Ui.text(this, s, 15, Ui.GOLD);
        t.setPadding(dp(2), dp(14), dp(2), dp(4));
        box.addView(t);
        return t;
    }

    private TextView line(String s, int colour) {
        TextView t = Ui.text(this, s, 13.5f, colour);
        t.setPadding(dp(2), dp(2), dp(2), dp(2));
        box.addView(t);
        return t;
    }

    private Bitmap thumb(DressSense.Item it, int px) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            String f = Wardrobe.photo(this, it.id).getAbsolutePath();
            BitmapFactory.decodeFile(f, o);
            int s = 1;
            while (Math.max(o.outWidth, o.outHeight) / (s * 2) >= px) s *= 2;
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = s;
            return BitmapFactory.decodeFile(f, d);
        } catch (Exception e) { return null; }
    }

    /** A clothes tile: its picture, its colour as a dot, its name. */
    private View tile(DressSense.Item it, int side, boolean on, View.OnClickListener l) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap b = thumb(it, side);
        if (b != null) iv.setImageBitmap(b);
        iv.setBackground(Ui.round(this, it.rgb, on ? Ui.CYAN : Ui.LINE, 12));
        iv.setPadding(dp(on ? 3 : 1), dp(on ? 3 : 1), dp(on ? 3 : 1), dp(on ? 3 : 1));
        iv.setClipToOutline(true);
        t.addView(iv, new LinearLayout.LayoutParams(side, side));
        TextView n = Ui.text(this, (it.wash ? "🧺 " : "") + it.colour + (DressSense.PLAIN.equals(it.pattern) ? "" : " · " + DressSense.patternName(it.pattern)), 11, on ? Ui.CYAN : Ui.TEXT);
        n.setGravity(Gravity.CENTER);
        n.setMaxWidth(side);
        t.addView(n);
        t.setOnClickListener(l);
        return t;
    }

    // ================================================================ sections

    private void show(String s) {
        section = s;
        tabs.removeAllViews();
        for (String[] x : SECTIONS) {
            TextView c = chip(x[1], x[0].equals(section), v -> show(x[0]));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(6);
            tabs.addView(c, lp);
        }
        box.removeAllViews();
        switch (section) {
            case "today": today(); break;
            case "pairs": pairs(); break;
            case "mirror": mirror(); break;
            case "tryon": tryOn(); break;
            case "colours": colours(); break;
            case "hair": hair(); break;
            case "buy": buy(); break;
            default: wardrobe();
        }
    }

    // ---- 👕 wardrobe

    private void wardrobe() {
        LinearLayout r = row();
        add(r, gold("📷 కొత్త బట్ట ఫోటో తీయి", v -> camera(REQ_ADD_CAM, false)));
        add(r, chip("🖼️ గ్యాలరీ నుంచి", false, v -> pick(REQ_ADD_PICK)));
        note("బట్టను మంచం / నేల మీద పరిచి, పై నుంచి, మంచి వెలుతురులో ఒక్కటే ఉండేలా తీయండి. రంగు, డిజైన్ ఫోన్‌లోనే చూస్తాను (₹0); తప్పుంటే బట్ట మీద నొక్కి మార్చండి. "
                + "ఫోటోలు Jarvis లోపలే ఉంటాయి, ఎక్కడికీ వెళ్ళవు.");
        List<DressSense.Item> all = Wardrobe.all(this);
        if (all.isEmpty()) { line("ఇంకా అల్మారాలో ఏమీ లేవు. ముందు 3–4 చొక్కాలు, 2–3 ప్యాంట్లు, షూస్ పెట్టండి.", Ui.TEXT); return; }
        int side = (getResources().getDisplayMetrics().widthPixels - dp(28 + 24)) / 3;
        for (String[] k : DressSense.KINDS) {
            List<DressSense.Item> l = new ArrayList<>();
            for (DressSense.Item it : all) if (it.kind.equals(k[0])) l.add(it);
            if (l.isEmpty()) continue;
            head(k[1] + " (" + l.size() + ")");
            android.widget.GridLayout g = new android.widget.GridLayout(this);
            g.setColumnCount(3);
            for (DressSense.Item it : l) {
                android.widget.GridLayout.LayoutParams lp = new android.widget.GridLayout.LayoutParams();
                lp.setMargins(0, 0, dp(8), dp(8));
                g.addView(tile(it, side, false, v -> itemDialog(it, false)), lp);
            }
            box.addView(g);
        }
    }

    private void addPhoto(Uri u, boolean cam) {
        String[] names = new String[DressSense.KINDS.length];
        for (int i = 0; i < names.length; i++) names[i] = DressSense.KINDS[i][1];
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("ఇది ఏమిటి?")
                .setItems(names, (d, i) -> analyse(u, DressSense.KINDS[i][0], cam))
                .setNegativeButton("వద్దు", (d, i) -> { if (cam) //noinspection ResultOfMethodCallIgnored
                    PhotoProvider.file(this).delete(); }).show();
    }

    /** The photo → cut out on the phone → its main colour and pattern → a small picture kept inside Jarvis. */
    private void analyse(Uri u, String kind, boolean cam) {
        busy("👕 రంగు, డిజైన్ చూస్తున్నాను…");
        work.execute(() -> {
            try {
                Bitmap b = StudioRender.decode(this, u, 1_200_000L);
                if (cam) //noinspection ResultOfMethodCallIgnored
                    PhotoProvider.file(this).delete(); // (only the small picture below is kept, inside Jarvis)
                StudioRender.Mask m = null;
                try { m = StudioCut.thing(this, b, 0.5f, 0.5f); } catch (Throwable ignored) {}
                int aw, ah;
                float[] keep;
                if (m != null && cover(m.m) > 0.05f && cover(m.m) < 0.95f) { aw = m.w; ah = m.h; keep = m.m; }
                else { float k = Math.min(1f, 256f / Math.max(b.getWidth(), b.getHeight())); aw = Math.max(8, Math.round(b.getWidth() * k)); ah = Math.max(8, Math.round(b.getHeight() * k)); keep = null; }
                Bitmap s = Bitmap.createScaledBitmap(b, aw, ah, true);
                int[] px = new int[aw * ah];
                s.getPixels(px, 0, aw, 0, 0, aw, ah);
                if (s != b) s.recycle();
                if (keep == null) keep = centreKeep(px, aw, ah);
                int dom = DressSense.dominant(px, keep);
                String pattern = DressSense.pattern(px, keep, aw, ah);
                DressSense.Item it = new DressSense.Item(Wardrobe.newId(), kind, DressSense.name(dom), pattern,
                        !(DressSense.TSHIRT.equals(kind) || DressSense.JEANS.equals(kind)));
                it.rgb = dom;
                it.added = System.currentTimeMillis();
                if (DressSense.WATCH.equals(kind)) it.note = it.colour.contains("బూడిద") ? "metal" : "leather";
                saveThumb(b, keep, aw, ah, it.id);
                b.recycle();
                ui.post(() -> { busy(null); if (!destroyed) itemDialog(it, true); });
            } catch (Throwable t) { ui.post(() -> { busy(null); toast("ఫోటో తెరవలేకపోయాను"); }); }
        });
    }

    private static float cover(float[] m) {
        int n = 0;
        for (float v : m) if (v > 0.5f) n++;
        return n / (float) Math.max(1, m.length);
    }

    /** No cut-out: the middle of the photo, without what looks like the background at its edges. */
    private static float[] centreKeep(int[] px, int w, int h) {
        long r = 0, g = 0, b = 0;
        int n = 0;
        for (int x = 0; x < w; x++) for (int y : new int[]{0, h - 1}) { int c = px[y * w + x]; r += (c >> 16) & 255; g += (c >> 8) & 255; b += c & 255; n++; }
        for (int y = 0; y < h; y++) for (int x : new int[]{0, w - 1}) { int c = px[y * w + x]; r += (c >> 16) & 255; g += (c >> 8) & 255; b += c & 255; n++; }
        double[] edge = DressSense.lab(0xFF000000 | (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n));
        float[] k = new float[w * h];
        for (int y = (int) (h * 0.2); y < h * 0.8; y++) for (int x = (int) (w * 0.2); x < w * 0.8; x++)
            k[y * w + x] = DressSense.dist(DressSense.lab(px[y * w + x]), edge) > 14 ? 1 : 0;
        if (cover(k) < 0.03f) for (int y = (int) (h * 0.3); y < h * 0.7; y++) for (int x = (int) (w * 0.3); x < w * 0.7; x++) k[y * w + x] = 1;
        return k;
    }

    /** The item cut out on white (or the middle), at most 480 px, kept in Jarvis's own files. */
    private void saveThumb(Bitmap b, float[] keep, int aw, int ah, String id) throws Exception {
        int x0 = aw, y0 = ah, x1 = -1, y1 = -1;
        for (int y = 0; y < ah; y++) for (int x = 0; x < aw; x++) if (keep[y * aw + x] > 0.5f) { x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y); }
        if (x1 < 0) { x0 = 0; y0 = 0; x1 = aw - 1; y1 = ah - 1; }
        float sx = b.getWidth() / (float) aw, sy = b.getHeight() / (float) ah;
        Rect src = new Rect((int) (x0 * sx), (int) (y0 * sy), Math.min(b.getWidth(), (int) ((x1 + 1) * sx)), Math.min(b.getHeight(), (int) ((y1 + 1) * sy)));
        float k = Math.min(1f, 480f / Math.max(src.width(), src.height()));
        int tw = Math.max(8, Math.round(src.width() * k)), th = Math.max(8, Math.round(src.height() * k));
        Bitmap t = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(t);
        c.drawColor(Color.WHITE);
        c.drawBitmap(b, src, new Rect(0, 0, tw, th), new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
        // (outside the cut-out: white)
        int[] px = new int[tw * th];
        t.getPixels(px, 0, tw, 0, 0, tw, th);
        for (int y = 0; y < th; y++) for (int x = 0; x < tw; x++) {
            int mx = Math.min(aw - 1, x0 + (int) (x / (float) tw * (x1 - x0 + 1))), my = Math.min(ah - 1, y0 + (int) (y / (float) th * (y1 - y0 + 1)));
            float a = keep[my * aw + mx];
            if (a < 0.5f) px[y * tw + x] = StudioAi.mix(px[y * tw + x], Color.WHITE, 1 - a * 2);
        }
        t.setPixels(px, 0, tw, 0, 0, tw, th);
        try (FileOutputStream o = new FileOutputStream(Wardrobe.photo(this, id))) { t.compress(Bitmap.CompressFormat.JPEG, 88, o); }
        t.recycle();
    }

    /** One item: what Jarvis saw, and what he can change / do with it. New = after the photo (💾 to keep). */
    private void itemDialog(DressSense.Item it, boolean isNew) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(18), dp(10), dp(18), dp(4));
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Bitmap b = thumb(it, 480);
        if (b != null) iv.setImageBitmap(b);
        v.addView(iv, new LinearLayout.LayoutParams(-1, dp(170)));
        TextView info = Ui.text(this, DressSense.kindName(it.kind) + "\n🎨 రంగు: " + it.colour + " · 🧩 " + DressSense.patternName(it.pattern)
                + " · " + (it.formal ? "👔 ఫార్మల్" : "🙂 క్యాజువల్") + (DressSense.WATCH.equals(it.kind) ? " · ⌚ " + watchKind(it.note) : "")
                + (it.wash ? "\n🧺 ఉతకాలి (సలహాల్లో రాదు)" : "") + (it.lastWorn() > 0 ? "\nచివరిసారి వేసుకుంది: " + days(it.lastWorn()) : ""), 14, Ui.TEXT);
        info.setPadding(0, dp(8), 0, dp(6));
        v.addView(info);
        AlertDialog[] dlg = new AlertDialog[1];
        LinearLayout r1 = new LinearLayout(this), r2 = new LinearLayout(this), r3 = new LinearLayout(this);
        for (LinearLayout r : new LinearLayout[]{r1, r2, r3}) { HorizontalScrollView h = new HorizontalScrollView(this); h.addView(r); v.addView(h); r.setPadding(0, dp(3), 0, dp(3)); }
        Runnable again = () -> { if (dlg[0] != null) dlg[0].dismiss(); if (!isNew) Wardrobe.put(this, it); itemDialog(it, isNew); if (!isNew) show(section); };
        add(r1, chip("🎨 రంగు మార్చు", false, x -> {
            String[] names = new String[DressSense.COLOURS.length];
            for (int i = 0; i < names.length; i++) names[i] = (String) DressSense.COLOURS[i][0];
            new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("రంగు").setItems(names, (d, i) -> { it.colour = names[i]; it.rgb = DressSense.rgbOf(names[i]); again.run(); }).show();
        }));
        add(r1, chip("🧩 డిజైన్ మార్చు", false, x -> {
            String[] names = new String[DressSense.PATTERNS.length];
            for (int i = 0; i < names.length; i++) names[i] = DressSense.PATTERNS[i][1];
            new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("డిజైన్").setItems(names, (d, i) -> { it.pattern = DressSense.PATTERNS[i][0]; again.run(); }).show();
        }));
        add(r1, chip(it.formal ? "👔 ఫార్మల్ → క్యాజువల్" : "🙂 క్యాజువల్ → ఫార్మల్", false, x -> { it.formal = !it.formal; again.run(); }));
        if (DressSense.WATCH.equals(it.kind)) add(r1, chip("⌚ " + watchKind(it.note) + " మార్చు", false, x -> {
            String[] ks = {"leather", "metal", "smart"};
            new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setItems(new String[]{"🟫 లెదర్ పట్టీ", "⚙️ మెటల్", "⌚ స్మార్ట్ వాచ్"}, (d, i) -> { it.note = ks[i]; again.run(); }).show();
        }));
        if (!isNew) {
            add(r2, chip(it.wash ? "🧺 ఉతికాను (మళ్ళీ సలహాల్లో)" : "🧺 ఉతకాలి", it.wash, x -> { it.wash = !it.wash; again.run(); }));
            add(r2, chip("✅ ఇవాళ వేసుకున్నా", false, x -> { Wardrobe.wear(this, System.currentTimeMillis(), it.id); if (dlg[0] != null) dlg[0].dismiss(); toast("✅ గుర్తుపెట్టుకున్నా: ఈ వారం మళ్ళీ చెప్పను"); show(section); }));
            if (DressSense.top(it.kind) || DressSense.bottom(it.kind)) add(r3, chip("🤝 దీనికి జతలు", false, x -> { if (dlg[0] != null) dlg[0].dismiss(); pairId = it.id; show("pairs"); }));
            add(r3, chip("🗑️ తీసేయి", false, x -> new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setMessage("అల్మారా నుంచి తీసేయాలా? (దీని ఫోటో కూడా పోతుంది)")
                    .setPositiveButton("తీసేయి", (d, i) -> { Wardrobe.remove(this, it.id); if (dlg[0] != null) dlg[0].dismiss(); show(section); }).setNegativeButton("వద్దు", null).show()));
        }
        AlertDialog.Builder bd = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setView(v);
        if (isNew) bd.setPositiveButton("💾 అల్మారాలో పెట్టు", (d, w) -> { Wardrobe.put(this, it); toast("👕 " + it.label() + " అల్మారాలో పెట్టాను"); show("wardrobe"); })
                .setNegativeButton("వద్దు", (d, w) -> { //noinspection ResultOfMethodCallIgnored
                    Wardrobe.photo(this, it.id).delete(); });
        else bd.setPositiveButton("సరే", null);
        if (isNew) bd.setOnCancelListener(d -> { //noinspection ResultOfMethodCallIgnored
            Wardrobe.photo(this, it.id).delete(); });
        dlg[0] = bd.show();
    }

    private static String watchKind(String note) { return "metal".equals(note) ? "మెటల్" : "smart".equals(note) ? "స్మార్ట్" : "లెదర్"; }

    private static String days(long t) {
        long d = (System.currentTimeMillis() - t) / DressSense.DAY;
        return d <= 0 ? "ఇవాళ" : d == 1 ? "నిన్న" : d + " రోజుల క్రితం";
    }

    // ---- 📅 today

    private void today() {
        LinearLayout r = row();
        for (String[] o : DressSense.OCCASIONS) add(r, chip(o[1], o[0].equals(occasion), v -> { occasion = o[0]; show("today"); }));
        if (weather == null && !weatherAsked) fetchWeather();
        note(weather == null ? (weatherAsked ? "🌦️ వాతావరణం రాలేదు (నెట్ / లొకేషన్): అది లేకుండా చెబుతున్నాను." : "🌦️ వాతావరణం చూస్తున్నాను…")
                : "🌦️ ఈరోజు గరిష్ఠం " + (Double.isNaN(weather.maxC) ? "?" : Math.round(weather.maxC) + "°") + " · వాన అవకాశం " + (weather.rain < 0 ? "?" : weather.rain + "%"));
        List<DressSense.Item> all = Wardrobe.all(this);
        List<DressSense.Outfit> os = DressSense.today(all, occasion, weather, System.currentTimeMillis(), Wardrobe.palette(p), 3);
        if (os.isEmpty()) {
            int tops = 0, bottoms = 0;
            for (DressSense.Item it : all) { if (DressSense.top(it.kind) && !it.wash) tops++; if (DressSense.bottom(it.kind) && !it.wash) bottoms++; }
            line(tops == 0 || bottoms == 0 ? "ముందు 👕 నా అల్మారా లో చొక్కాలు, ప్యాంట్లు పెట్టండి." : "ఈ వారం అన్ని చొక్కాలూ వేసుకున్నారు / 🧺 ఉతకాల్సినవి ఉన్నాయి. ఉతికినవి 🧺 తీసేయండి.", Ui.TEXT);
            return;
        }
        int side = dp(70);
        for (int i = 0; i < os.size(); i++) {
            DressSense.Outfit o = os.get(i);
            String mark = o.score >= 75 ? "✅" : o.score >= 55 ? "👍" : "⚠️";
            head((i + 1) + ". " + o.top.label() + " + " + o.bottom.label() + "  " + mark);
            LinearLayout pics = row();
            for (DressSense.Item it : new DressSense.Item[]{o.top, o.bottom, o.shoe, o.belt, o.watch}) if (it != null) add(pics, tile(it, side, false, v -> itemDialog(it, false)));
            StringBuilder extra = new StringBuilder();
            if (o.shoe != null) extra.append("👞 ").append(o.shoe.label());
            if (o.belt != null) extra.append(extra.length() > 0 ? " · " : "").append("🪢 ").append(o.belt.label());
            if (o.watch != null) extra.append(extra.length() > 0 ? " · " : "").append("⌚ ").append(watchKind(o.watch.note)).append(" వాచ్");
            if (extra.length() > 0) line(extra.toString(), Ui.TEXT);
            for (String s : new LinkedHashSet<>(o.ok).stream().limit(4).toArray(String[]::new)) line("✅ " + s, 0xFF6BE3A4);
            for (String s : new LinkedHashSet<>(o.warn).stream().limit(3).toArray(String[]::new)) line("⚠️ " + s, 0xFFF2B24C);
            LinearLayout acts = row();
            add(acts, chip("✅ ఇదే వేసుకుంటా", false, v -> {
                Wardrobe.wear(this, System.currentTimeMillis(), o.top.id, o.bottom.id, o.shoe == null ? null : o.shoe.id, o.belt == null ? null : o.belt.id, o.watch == null ? null : o.watch.id);
                toast("✅ బాగుంటారు! ఈ వారం ఈ చొక్కా మళ్ళీ చెప్పను.");
                show("today");
            }));
            add(acts, chip("🧍 వేసుకుని చూడు (AI)", false, v -> { tryIds.clear(); tryIds.add(o.top.id); tryIds.add(o.bottom.id); show("tryon"); }));
        }
        note("సలహాలు రంగుల నియమాలతో ఫోన్‌లోనే (₹0). ఈ వారం వేసుకున్న చొక్కాలు, 🧺 ఉతకాల్సినవి చెప్పను.");
    }

    private void fetchWeather() {
        weatherAsked = true;
        work.execute(() -> {
            DressSense.Weather w = null;
            try {
                Location l = Tools.lastLocation(this);
                if (l != null) {
                    JSONObject o = Http.get(String.format(Locale.ENGLISH, "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f&daily=temperature_2m_max,precipitation_probability_max&forecast_days=1&timezone=auto",
                            l.getLatitude(), l.getLongitude()));
                    JSONObject d = o.optJSONObject("daily");
                    JSONArray t = d == null ? null : d.optJSONArray("temperature_2m_max"), pr = d == null ? null : d.optJSONArray("precipitation_probability_max");
                    w = new DressSense.Weather();
                    if (t != null && t.length() > 0) w.maxC = t.optDouble(0, Double.NaN);
                    if (pr != null && pr.length() > 0) w.rain = pr.optInt(0, -1);
                }
            } catch (Exception ignored) {}
            final DressSense.Weather fw = w;
            ui.post(() -> { weather = fw; if (!destroyed && section.equals("today")) show("today"); });
        });
    }

    // ---- 🤝 pairs

    private void pairs() {
        List<DressSense.Item> all = Wardrobe.all(this);
        note("ఒక చొక్కా / ప్యాంటు నొక్కండి: దానికి ఏవి బాగుంటాయో, ఎందుకో చెబుతాను (₹0).");
        LinearLayout r = row();
        int side = dp(70);
        for (DressSense.Item it : all) if (DressSense.top(it.kind) || DressSense.bottom(it.kind)) add(r, tile(it, side, it.id.equals(pairId), v -> { pairId = it.id; show("pairs"); }));
        DressSense.Item sel = null;
        for (DressSense.Item it : all) if (it.id.equals(pairId)) sel = it;
        if (sel == null) { if (r.getChildCount() == 0) line("ముందు 👕 నా అల్మారా లో బట్టలు పెట్టండి.", Ui.TEXT); return; }
        head("🤝 " + sel.label() + " కి:");
        List<Object[]> m = DressSense.matches(sel, all, Wardrobe.palette(p));
        if (m.isEmpty()) { line(DressSense.top(sel.kind) ? "అల్మారాలో ప్యాంట్లు లేవు." : "అల్మారాలో చొక్కాలు లేవు.", Ui.TEXT); return; }
        for (Object[] x : m) {
            DressSense.Item o = (DressSense.Item) x[0];
            DressSense.Verdict v = (DressSense.Verdict) x[1];
            LinearLayout one = row();
            add(one, tile(o, dp(56), false, vv -> itemDialog(o, false)));
            StringBuilder b = new StringBuilder(v.mark() + " " + o.label() + " (" + v.score + ")");
            for (String s : v.ok) b.append("\n✅ ").append(s);
            for (String s : v.warn) b.append("\n⚠️ ").append(s);
            TextView t = Ui.text(this, b.toString(), 13, Ui.TEXT);
            t.setMaxWidth(getResources().getDisplayMetrics().widthPixels - dp(110));
            add(one, t);
        }
    }

    // ---- 🪞 mirror selfie (his brain; cost first)

    private void mirror() {
        note("వేసుకున్న బట్టలతో అద్దంలో సెల్ఫీ (కాళ్ళ వరకు కనిపిస్తే ఇంకా బాగు). మీ Jarvis మెదడు (" + p.model() + ") 10 కి మార్కు, ఎందుకు, ఒక్క మార్పు చెబుతుంది. "
                + "బట్టల గురించే మాట్లాడుతుంది, మీ శరీరం / ముఖం గురించి కాదు.");
        LinearLayout r = row();
        add(r, gold("📷 అద్దం సెల్ఫీ తీయి", v -> { meFor = "mirror"; camera(REQ_ME_CAM, false); }));
        add(r, chip("🖼️ గ్యాలరీ నుంచి", false, v -> { meFor = "mirror"; pick(REQ_ME_PICK); }));
        if (!lastAnswer.isEmpty() && "mirror".equals(meFor)) { head("🪞 చివరి జవాబు"); line(lastAnswer, Ui.TEXT); }
    }

    private void askMirror() {
        if (me == null) return;
        String over = Workshop.overLimit(this, p);
        if (over != null) { message(over); return; }
        double est = PhotoAi.estimate(this, p, "", PhotoAiJobs.job("score"), 0, 0, 1);
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("🪞 మార్కు అడగనా?")
                .setMessage("మీ Jarvis మెదడు (" + p.model() + ") ఈ సెల్ఫీ చూసి చెబుతుంది.\nఖర్చు: సుమారు " + PhotoAiJobs.rupees(est) + "\n" + Workshop.spendLine(this, p)
                        + "\n\nఈ ఒక్క ఫోటో మీ మెదడు AI కి మాత్రమే వెళ్తుంది; Jarvis ఎక్కడా దాచదు.")
                .setPositiveButton("▶️ అడుగు", (d, w) -> {
                    final Bitmap pic = me;
                    busy("🪞 చూస్తోంది…");
                    work.execute(() -> {
                        try {
                            String said = PhotoAi.look(p, DressSense.mirrorPrompt(), pic);
                            Workshop.spendStudio(this, Math.max(0, est), true);
                            ui.post(() -> { busy(null); lastAnswer = said; if (!destroyed) { message(said); show("mirror"); } });
                        } catch (Exception e) { ui.post(() -> { busy(null); message("🪞 జవాబు రాలేదు: " + PhotoAi.why(e)); }); }
                    });
                }).setNegativeButton("వద్దు", null).show();
    }

    private void message(String s) {
        if (destroyed) return;
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setMessage(s).setPositiveButton("సరే", null).show();
    }

    // ---- 🧍 try-on / ✂️ hair (picture AI; his pick, cost first)

    private void tryOn() {
        PhotoAiJobs.Job j = PhotoAiJobs.job("tryon");
        note(j.help + " మీ ఫోటో మాత్రమే వాడండి (వేరేవాళ్ళది కాదు).");
        mePicker("tryon");
        head("2. బట్టలు (1–3)");
        LinearLayout r = row();
        int side = dp(66);
        for (DressSense.Item it : Wardrobe.all(this)) if (DressSense.top(it.kind) || DressSense.bottom(it.kind))
            add(r, tile(it, side, tryIds.contains(it.id), v -> { if (!tryIds.remove(it.id) && tryIds.size() < 3) tryIds.add(it.id); show("tryon"); }));
        if (r.getChildCount() == 0) line("ముందు 👕 నా అల్మారా లో బట్టలు పెట్టండి.", Ui.TEXT);
        aiBox(j, "", Math.max(1, tryIds.size()) + 1);
        note("AI \"ఇలా ఉంటుంది\" అని చూపించే బొమ్మ మాత్రమే: బట్ట ఆకారం / రంగు కొంచెం తేడాగా గీయొచ్చు. సేవ్ చేస్తే AI బొమ్మగా గుర్తు పెడతాను (🪪 పాస్‌పోర్ట్‌కి వాడను).");
    }

    private void hair() {
        PhotoAiJobs.Job j = PhotoAiJobs.job("hair");
        note(j.help);
        mePicker("hair");
        head("2. ఏ లుక్?");
        LinearLayout r = row();
        for (String[] h : DressSense.HAIR) add(r, chip(h[1], h[0].equals(hairOpt), v -> { hairOpt = h[0]; show("hair"); }));
        aiBox(j, hairOpt, 1);
        note("ముఖం, రంగు, వయసు మార్చవద్దని AI కి చెబుతాను; అయినా కొంచెం తేడా రావొచ్చు. సెలూన్‌లో చూపించడానికి బాగుంటుంది.");
    }

    private void mePicker(String forWhat) {
        head("1. మీ ఫోటో");
        LinearLayout r = row();
        if (me != null && meFor.equals(forWhat)) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(me);
            iv.setBackground(Ui.round(this, Ui.PANEL, Ui.CYAN, 12));
            iv.setClipToOutline(true);
            add(r, iv);
            iv.getLayoutParams().width = dp(70);
            iv.getLayoutParams().height = dp(90);
        }
        add(r, chip("📷 ఫోటో తీయి", me == null, v -> { meFor = forWhat; camera(REQ_ME_CAM, forWhat.equals("hair")); }));
        add(r, chip("🖼️ గ్యాలరీ", false, v -> { meFor = forWhat; pick(REQ_ME_PICK); }));
    }

    /** The job's AI box (🔁 his pick) and the ▶️ with its cost. */
    private void aiBox(PhotoAiJobs.Job j, String option, int images) {
        String id = PhotoAi.chosen(p, j);
        head("3. AI");
        LinearLayout r = row();
        add(r, chip(id.isEmpty() ? "🤖 AI ఎంచుకోండి (🔁 జాబితా)" : "🤖 " + PhotoAi.label(id) + "  🔁", id.isEmpty(), v -> pickAi(j, images)));
        if (PhotoAi.fromWorkshop(p, j)) note("(పెట్టె ఖాళీ: 🛠️ వర్క్‌షాప్ \"స్టూడియో ఫోటో AI\" వాడతాను)");
        double est = id.isEmpty() ? -1 : PhotoAi.estimate(this, p, id, j, 1024, 1536, images);
        LinearLayout g = row();
        add(g, gold("▶️ AI తో చూపించు · " + (id.isEmpty() ? "ముందు AI ఎంచుకోండి" : est < 0 ? "ధర తెలియదు" : "సుమారు " + PhotoAiJobs.rupees(est)), v -> runAi(j, id, option)));
        note("ఖర్చు మీరు నొక్కితేనే (వర్క్‌షాప్ నెల హద్దులో 📸). " + Workshop.spendLine(this, p));
    }

    private void pickAi(PhotoAiJobs.Job j, int images) {
        busy("🔁 AI ల జాబితా తెస్తున్నాను…");
        new Thread(() -> {
            StringBuilder probs = new StringBuilder();
            List<PhotoAi.Choice> cs = PhotoAi.choices(this, p, j, 1024, 1536, images, probs);
            ui.post(() -> {
                busy(null);
                if (destroyed) return;
                if (cs.isEmpty()) { message("🤖 ఈ పనికి AI దొరకలేదు.\n" + probs.toString().trim() + "\n\n⚙️ లో OpenAI / Gemini" + (j.kind == PhotoAiJobs.EDIT ? " / Venice / fal.ai" : "") + " key పెట్టండి (మీరే టైప్ చేయాలి)."); return; }
                String[] items = new String[cs.size()];
                for (int i = 0; i < items.length; i++) items[i] = cs.get(i).label;
                new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle(j.name + ": AI ఎంచుకోండి (చౌకది పైన)")
                        .setItems(items, (d, i) -> { p.sp.edit().putString(PhotoAi.K_JOB + j.id, cs.get(i).id).apply(); show(section); })
                        .setNegativeButton("వద్దు", null).show();
            });
        }, "jarvis-dress-ai-list").start();
    }

    private void runAi(PhotoAiJobs.Job j, String id, String option) {
        if (me == null || !meFor.equals(j.id)) { toast("ముందు మీ ఫోటో తీయండి / ఎంచుకోండి"); return; }
        if (id.isEmpty()) { pickAi(j, 2); return; }
        List<DressSense.Item> garments = new ArrayList<>();
        if (j.kind == PhotoAiJobs.MULTI) {
            for (DressSense.Item it : Wardrobe.all(this)) if (tryIds.contains(it.id)) garments.add(it);
            if (garments.isEmpty()) { toast("వేసుకుని చూడాల్సిన బట్టలు (1–3) ఎంచుకోండి"); return; }
        }
        String over = Workshop.overLimit(this, p);
        if (over != null) { message(over); return; }
        double est = PhotoAi.estimate(this, p, id, j, 1024, 1536, 1 + garments.size());
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("🖼️ AI తో చూపించనా?")
                .setMessage(j.name + "\nAI: " + PhotoAi.label(id) + "\nఖర్చు: " + (est < 0 ? "ధర తెలియదు" : "సుమారు " + PhotoAiJobs.rupees(est)) + "\n" + Workshop.spendLine(this, p)
                        + "\n\nమీ ఫోటో" + (garments.isEmpty() ? "" : ", బట్టల ఫోటోలు") + " " + PhotoAiJobs.companyName(PhotoAiJobs.company(id)) + " కి మాత్రమే వెళ్తాయి; Jarvis ఎక్కడా దాచదు.")
                .setPositiveButton("▶️ చేయి", (d, w) -> {
                    final Bitmap mine = me;
                    final String co = PhotoAiJobs.company(id), m = PhotoAiJobs.model(id);
                    busy("🖼️ " + PhotoAiJobs.companyName(co) + " తో చేస్తున్నాను…\n(30–90 సెకన్లు)");
                    work.execute(() -> {
                        Bitmap in = null;
                        List<Bitmap> more = new ArrayList<>();
                        try {
                            int[] f = PhotoAiJobs.fit(mine.getWidth(), mine.getHeight(), PhotoAiJobs.maxPixels(co, m, j), PhotoAiJobs.maxSide(co, m));
                            in = Bitmap.createScaledBitmap(mine, f[0], f[1], true);
                            for (DressSense.Item it : garments) { Bitmap b = thumb(it, 480); if (b != null) more.add(b); }
                            PhotoAi.Out o = PhotoAi.run(this, p, id, j, in, null, null, more, j.kind == PhotoAiJobs.MULTI ? String.valueOf(more.size()) : option, "");
                            Workshop.spendStudio(this, Math.max(0, o.rupees), true);
                            ui.post(() -> { busy(null); if (!destroyed) result(o, id, j); });
                        } catch (Throwable t) {
                            String why = t instanceof Exception ? PhotoAi.why((Exception) t) : "ఫోన్ మెమరీ సరిపోలేదు";
                            ui.post(() -> { busy(null); message("🖼️ AI పని కాలేదు\n" + PhotoAi.label(id) + "\n" + why + "\n\n(వేరే AI ని నేనే వాడను: మీరు ఎంచుకున్నదే.)"); });
                        } finally {
                            if (in != null && in != mine) in.recycle();
                            for (Bitmap b : more) b.recycle();
                        }
                    });
                }).setNegativeButton("వద్దు", null).show();
    }

    /** The AI's picture: look, 💾 keep (a marked copy in Pictures/Jarvis/studio), 📤 share. */
    private void result(PhotoAi.Out o, String id, PhotoAiJobs.Job j) {
        BitmapFactory.Options op = new BitmapFactory.Options();
        op.inSampleSize = 1;
        Bitmap b = BitmapFactory.decodeByteArray(o.bytes, 0, o.bytes.length, op);
        if (b == null) { message("AI ఇచ్చిన బొమ్మ తెరవలేకపోయాను."); return; }
        ImageView iv = new ImageView(this);
        iv.setAdjustViewBounds(true);
        iv.setImageBitmap(b);
        iv.setPadding(dp(10), dp(10), dp(10), dp(4));
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle(j.name + " · " + PhotoAi.label(id) + " · " + PhotoAiJobs.rupees(o.rupees))
                .setView(iv)
                .setPositiveButton("💾 సేవ్", (d, w) -> keep(o, j, false))
                .setNeutralButton("📤 పంపు", (d, w) -> keep(o, j, true))
                .setNegativeButton("✕ వద్దు", null).show();
    }

    private void keep(PhotoAi.Out o, PhotoAiJobs.Job j, boolean share) {
        work.execute(() -> {
            try {
                boolean jpg = o.bytes.length > 3 && (o.bytes[0] & 255) == 0xFF && (o.bytes[1] & 255) == 0xD8;
                byte[] out = o.bytes;
                if (!jpg) { Bitmap b = BitmapFactory.decodeByteArray(o.bytes, 0, o.bytes.length); out = StudioRender.jpeg(b, 95); b.recycle(); }
                out = StudioRender.mark(out, PhotoAi.AI_MARK);
                Uri u = StudioRender.save(this, out, "dress_" + j.id + "_" + StudioRender.stamp() + ".jpg");
                ui.post(() -> { toast("💾 Pictures/Jarvis/studio లో (AI బొమ్మగా గుర్తుతో)"); if (share) StudioRender.share(this, u, "image/jpeg"); });
            } catch (Exception e) { ui.post(() -> toast("సేవ్ కాలేదు")); }
        });
    }

    // ---- 🎨 colours that suit him (₹0, on the phone)

    private void colours() {
        note("వెలుతురులో (కిటికీ దగ్గర), ఫిల్టర్ / బ్యూటీ మోడ్ లేకుండా ముఖం ముందు నుంచి ఒక సెల్ఫీ. మీ ముఖం టోన్, ముఖం–జుట్టు మధ్య తేడా చూసి ఏ రంగులు బాగా నప్పుతాయో ఫోన్‌లోనే చెబుతాను (₹0). "
                + "ఫోటో ఎక్కడా దాచను; ఫలితం మాత్రమే గుర్తుంటుంది.");
        LinearLayout r = row();
        add(r, gold("📷 సెల్ఫీ తీయి", v -> { meFor = "colours"; camera(REQ_ME_CAM, true); }));
        add(r, chip("🖼️ గ్యాలరీ", false, v -> { meFor = "colours"; pick(REQ_ME_PICK); }));
        List<String> best = Wardrobe.palette(p);
        if (best == null) return;
        head("🎨 మీకు బాగా నప్పే రంగులు");
        LinearLayout sw = row();
        for (String c : best) {
            TextView t = Ui.text(this, c, 12.5f, DressSense.lightness(DressSense.rgbOf(c)) > 60 ? 0xFF111111 : Color.WHITE);
            t.setPadding(dp(12), dp(8), dp(12), dp(8));
            t.setBackground(Ui.round(this, DressSense.rgbOf(c), Ui.LINE2, 10));
            add(sw, t);
        }
        String tone = p.sp.getString(Wardrobe.K_TONE, "neutral"), contrast = p.sp.getString(Wardrobe.K_CONTRAST, "medium");
        line("ముఖం అండర్‌టోన్: " + DressSense.toneName(tone) + " · ముఖం–జుట్టు తేడా: " + DressSense.contrastName(contrast), Ui.TEXT);
        line("🤝 " + DressSense.contrastAdvice(contrast), Ui.TEXT);
        List<String> less = DressSense.less(tone);
        if (!less.isEmpty()) line("🙂 " + String.join(", ", less) + " రంగులు కొంచెం తక్కువ నప్పుతాయి (వేసుకోవచ్చు, ముఖం దగ్గర కాకుండా ప్యాంటు / షూస్‌లో).", Ui.MUTED);
        note("📅 ఈ రోజు, 🤝 జతల్లో ఈ రంగుల చొక్కాలకి కొంచెం ముందు చోటు ఇస్తాను. వెలుతురు బట్టి కొంచెం మారొచ్చు: ఇది సలహా మాత్రమే.");
        add(row(), chip("↺ మర్చిపో", false, v -> { p.sp.edit().remove(Wardrobe.K_PALETTE).remove(Wardrobe.K_TONE).remove(Wardrobe.K_CONTRAST).apply(); show("colours"); }));
    }

    /** The face found on the phone; the cheeks' colour and the hair's above the face → the palette (kept: only the result). */
    private void doColours() {
        final Bitmap pic = me;
        if (pic == null) return;
        busy("🎨 చూస్తున్నాను…");
        work.execute(() -> {
            String err = null;
            DressSense.Palette pal = null;
            try {
                StudioFx.Face f = StudioSee.passportFace(pic, new Rect[1]);
                if (f == null) err = "ముఖం కనిపించలేదు: ముందు నుంచి, వెలుతురులో మళ్ళీ తీయండి.";
                else {
                    double ed = Math.max(8, Math.hypot(f.rx - f.lx, f.ry - f.ly));
                    int s1 = mean(pic, f.lx, f.ly + ed * 0.55, ed * 0.18), s2 = mean(pic, f.rx, f.ry + ed * 0.55, ed * 0.18);
                    int skin = StudioAi.mix(s1, s2, 0.5f);
                    double fw = f.fr - f.fl, fh = f.fb - f.ft;
                    int hair = f.ft - fh * 0.06 > 4 ? mean(pic, (f.fl + f.fr) / 2, f.ft - fh * 0.04, fw * 0.12) : mean(pic, (f.fl + f.fr) / 2, f.ft + fh * 0.02, fw * 0.1);
                    pal = DressSense.palette(skin, hair);
                }
            } catch (Throwable t) { err = "చూడలేకపోయాను"; }
            final String fe = err;
            final DressSense.Palette fp = pal;
            ui.post(() -> {
                busy(null);
                if (fe != null) { message("🎨 " + fe); return; }
                p.sp.edit().putString(Wardrobe.K_PALETTE, String.join(",", fp.best)).putString(Wardrobe.K_TONE, fp.tone).putString(Wardrobe.K_CONTRAST, fp.contrast).apply();
                me = null; // (the selfie itself is not kept)
                show("colours");
            });
        });
    }

    private static int mean(Bitmap b, double cx, double cy, double r) {
        int x0 = (int) Math.max(0, cx - r), x1 = (int) Math.min(b.getWidth() - 1, cx + r), y0 = (int) Math.max(0, cy - r), y1 = (int) Math.min(b.getHeight() - 1, cy + r);
        long sr = 0, sg = 0, sb = 0, n = 0;
        for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) { int c = b.getPixel(x, y); sr += (c >> 16) & 255; sg += (c >> 8) & 255; sb += c & 255; n++; }
        if (n == 0) return 0xFF808080;
        return 0xFF000000 | (int) (sr / n) << 16 | (int) (sg / n) << 8 | (int) (sb / n);
    }

    // ---- 🛒 what to buy next

    private void buy() {
        List<DressSense.Item> all = Wardrobe.all(this);
        List<String[]> l = DressSense.buyNext(all);
        note("మీ అల్మారా చూసి, ఏది ఒక్కటి కొంటే ఉన్నవాటితో ఎక్కువ మంచి జతలు అవుతాయో (₹0). సలహా మాత్రమే: Jarvis ఏదీ కొనదు, చెల్లించదు.");
        if (l.isEmpty()) { line("ఇప్పుడు ఉన్నవాటితోనే మంచి జతలు ఉన్నాయి 👍", Ui.TEXT); return; }
        for (int i = 0; i < l.size(); i++) {
            head((i + 1) + ". " + l.get(i)[0]);
            line("✅ " + l.get(i)[1], 0xFF6BE3A4);
        }
        if (all.isEmpty()) note("(అల్మారా ఖాళీ: అందరికీ నప్పే ప్రాథమికాలు చెప్పాను. బట్టలు పెడితే మీకే సరిపోయేలా చెబుతాను.)");
    }

    // ================================================================ photos in

    private void pick(int req) {
        Intent i = Build.VERSION.SDK_INT >= 33 ? new Intent(MediaStore.ACTION_PICK_IMAGES)
                : new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        try { startActivityForResult(i, req); } catch (Exception e) { toast("ఫోటోలు ఎంచుకునే యాప్ తెరవలేకపోయాను"); }
    }

    private void camera(int req, boolean front) {
        camReq = req;
        camFront = front;
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, REQ_CAM_PERM);
            return;
        }
        try {
            //noinspection ResultOfMethodCallIgnored
            PhotoProvider.file(this).delete();
            Uri out = PhotoProvider.uri();
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, out)
                    .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.setClipData(android.content.ClipData.newRawUri("photo", out));
            if (front) {
                i.putExtra("android.intent.extras.CAMERA_FACING", 1);
                i.putExtra("android.intent.extras.LENS_FACING_FRONT", 1);
                i.putExtra("android.intent.extra.USE_FRONT_CAMERA", true);
            }
            startActivityForResult(i, req);
        } catch (Exception e) { toast("కెమెరా తెరవలేకపోయాను: 🖼️ గ్యాలరీ నుంచి ఎంచుకోండి"); }
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req != REQ_CAM_PERM) return;
        if (res.length > 0 && res[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) camera(camReq, camFront);
        else toast("📷 కెమెరా అనుమతి లేకుండా ఫోటో తీయలేను: 🖼️ గ్యాలరీ నుంచి ఎంచుకోవచ్చు.");
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        boolean cam = req == REQ_ADD_CAM || req == REQ_ME_CAM;
        if (res != RESULT_OK) { if (cam) //noinspection ResultOfMethodCallIgnored
            PhotoProvider.file(this).delete(); return; }
        Uri u = cam ? PhotoProvider.uri() : data == null ? null : data.getData();
        if (u == null) return;
        if (req == REQ_ADD_PICK || req == REQ_ADD_CAM) { addPhoto(u, cam); return; }
        busy("📷 ఫోటో తెరుస్తున్నాను…");
        work.execute(() -> {
            Bitmap b = null;
            try { b = StudioRender.decode(this, u, 2_000_000L); } catch (Exception ignored) {}
            if (cam) //noinspection ResultOfMethodCallIgnored
                PhotoProvider.file(this).delete(); // (his photo is not kept here)
            final Bitmap fb = b;
            ui.post(() -> {
                busy(null);
                if (destroyed) return;
                if (fb == null) { toast("ఫోటో తెరవలేకపోయాను"); return; }
                me = fb;
                switch (meFor) {
                    case "mirror": askMirror(); break;
                    case "colours": doColours(); break;
                    default: show(section);
                }
            });
        });
    }
}
