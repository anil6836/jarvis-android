package com.anil.jarvis;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 🏆 This shoot's best photos (camera + studio build 3, ₹0, on the phone): the pro camera's newest photos (one shoot =
 * no gap over 2 hours), each scored (sharp, light, eyes open, smile), photos of the same moment grouped, the best of
 * each marked ⭐. One tap → ✏️ studio or the Gallery; ⭐ ones together → 🧩 collage or 📤 share (his tap). Nothing is
 * deleted here.
 */
public class BestShotsActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private LinearLayout box;
    private TextView head;
    private boolean destroyed;

    private int dp(float v) { return Ui.dp(this, v); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Ui.INK);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.INK);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(12), dp(14), dp(24));
        sv.addView(box);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = Ui.text(this, "‹", 22, Ui.TEXT);
        back.setPadding(dp(4), 0, dp(12), 0);
        back.setOnClickListener(v -> finish());
        top.addView(back);
        top.addView(Ui.text(this, "🏆 ఈ షూట్‌లో బెస్ట్ ఫోటోలు", 18, Ui.TEXT));
        box.addView(top);
        head = Ui.text(this, "ఫోటోలు చూస్తున్నాను…", 13, Ui.MUTED);
        head.setPadding(dp(4), dp(8), dp(4), dp(8));
        box.addView(head);
        setContentView(sv);
        load();
    }

    @Override protected void onDestroy() { destroyed = true; work.shutdownNow(); super.onDestroy(); }

    private static final class Item { Uri u; long t; Bitmap thumb; ShotSense.Shot s; }

    private void load() {
        work.execute(() -> {
            List<Item> items = new ArrayList<>();
            try {
                JSONArray a = new JSONArray(new Prefs(this).sp.getString(ProSmart.K_SHOTS, "[]"));
                long prev = -1;
                for (int i = 0; i < a.length() && items.size() < 60; i++) {
                    JSONObject o = a.getJSONObject(i);
                    long t = o.optLong("t");
                    if (prev > 0 && prev - t > 2 * 3600_000L) break; // (an older shoot)
                    prev = t;
                    Item it = new Item();
                    it.u = Uri.parse(o.optString("u"));
                    it.t = t;
                    items.add(it);
                }
            } catch (Exception ignored) {}
            int done = 0;
            List<Item> ok = new ArrayList<>();
            for (Item it : items) {
                try {
                    Bitmap b = StudioRender.decode(this, it.u, 160_000L);
                    int w = b.getWidth(), h = b.getHeight();
                    int[] px = new int[w * h];
                    b.getPixels(px, 0, w, 0, 0, w, h);
                    it.s = ShotSense.shot(px, w, h, it.t);
                    float[] e = StudioSee.eyes(b);
                    it.s.faces = Math.round(e[0]);
                    it.s.eyes = e[1];
                    it.s.smile = e[2];
                    ShotSense.score(it.s);
                    it.thumb = b;
                    ok.add(it);
                } catch (Throwable ignored) {} // (deleted / moved photos are skipped)
                final int n = ++done;
                ui.post(() -> head.setText("ఫోటోలు చూస్తున్నాను… " + n + " / " + items.size()));
            }
            java.util.Collections.reverse(ok); // (oldest first for grouping)
            List<ShotSense.Shot> shots = new ArrayList<>();
            for (Item it : ok) shots.add(it.s);
            List<List<Integer>> groups = ShotSense.groups(shots);
            ui.post(() -> { if (!destroyed) show(ok, groups); });
        });
    }

    private void show(List<Item> items, List<List<Integer>> groups) {
        if (items.isEmpty()) { head.setText("ఇంకా ఈ షూట్‌లో ఫోటోలు లేవు. 📸 ప్రో కెమెరాతో తీశాక ఇక్కడ చూడండి."); return; }
        List<Item> best = new ArrayList<>();
        for (List<Integer> g : groups) {
            int bi = g.get(0);
            for (int i : g) if (items.get(i).s.score > items.get(bi).s.score) bi = i;
            best.add(items.get(bi));
        }
        best.sort((x, y) -> y.s.score - x.s.score);
        head.setText(items.size() + " ఫోటోలు, " + groups.size() + " క్షణాలు. ఒక్కో క్షణంలో ⭐ బెస్ట్ (షార్ప్‌నెస్, వెలుగు, కళ్ళు తెరిచి, నవ్వు చూసి). ఫోటో నొక్కితే ✏️ / 👁️.");
        TextView t = Ui.text(this, "⭐ బెస్ట్ ఫోటోలు", 15, Ui.GOLD);
        t.setPadding(dp(4), dp(6), 0, dp(4));
        box.addView(t);
        box.addView(strip(best.subList(0, Math.min(12, best.size())), best));
        LinearLayout acts = new LinearLayout(this);
        TextView col = chip("🧩 బెస్ట్‌లతో కొలాజ్"), share = chip("📤 బెస్ట్‌లు పంపు");
        col.setOnClickListener(v -> collage(best));
        share.setOnClickListener(v -> share(best));
        acts.addView(col);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
        sl.leftMargin = dp(8);
        acts.addView(share, sl);
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-2, -2);
        al.topMargin = dp(6);
        box.addView(acts, al);
        TextView g = Ui.text(this, "క్షణాలు (ఒకేలా ఉన్నవి కలిపి)", 15, Ui.GOLD);
        g.setPadding(dp(4), dp(16), 0, dp(4));
        box.addView(g);
        SimpleDateFormat f = new SimpleDateFormat("h:mm:ss a", Locale.ENGLISH);
        for (List<Integer> gr : groups) {
            List<Item> its = new ArrayList<>();
            for (int i : gr) its.add(items.get(i));
            TextView when = Ui.text(this, f.format(new Date(its.get(0).t)) + " · " + its.size() + " ఫోటో" + (its.size() > 1 ? "లు" : ""), 12, Ui.MUTED);
            when.setPadding(dp(4), dp(8), 0, dp(2));
            box.addView(when);
            box.addView(strip(its, best));
        }
    }

    private HorizontalScrollView strip(List<Item> its, List<Item> best) {
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.setHorizontalScrollBarEnabled(false);
        LinearLayout r = new LinearLayout(this);
        h.addView(r);
        for (Item it : its) {
            FrameLayout f = new FrameLayout(this);
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(it.thumb);
            boolean star = best.contains(it);
            iv.setBackground(Ui.round(this, Ui.PANEL, star ? Ui.GOLD : 0, 10));
            iv.setPadding(dp(3), dp(3), dp(3), dp(3));
            iv.setClipToOutline(true);
            f.addView(iv, new FrameLayout.LayoutParams(dp(104), dp(132)));
            TextView sc = Ui.text(this, (star ? "⭐ " : "") + it.s.score + (it.s.faces > 0 && it.s.eyes >= 0 && it.s.eyes < 0.3f ? " 😑" : ""), 12, Color.WHITE);
            sc.setBackground(Ui.round(this, 0xAA000000, 0, 8));
            sc.setPadding(dp(6), dp(1), dp(6), dp(1));
            FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
            sl.leftMargin = sl.bottomMargin = dp(6);
            f.addView(sc, sl);
            f.setOnClickListener(v -> open(it));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(8);
            r.addView(f, lp);
        }
        return h;
    }

    private TextView chip(String s) {
        TextView t = Ui.text(this, s, 13, Ui.TEXT);
        t.setPadding(dp(12), dp(7), dp(12), dp(7));
        t.setBackground(Ui.round(this, Ui.PANEL2, Ui.LINE2, 999));
        return t;
    }

    private void open(Item it) {
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setItems(new String[]{"✏️ స్టూడియోలో ఎడిట్", "👁️ గ్యాలరీలో చూడు"}, (d, i) -> {
                    if (i == 0) StudioActivity.open(this, it.u, null);
                    else try { startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(it.u, "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); } catch (Exception ignored) {}
                }).show();
    }

    private ArrayList<Uri> uris(List<Item> its, int max) {
        ArrayList<Uri> us = new ArrayList<>();
        for (Item it : its) { if (us.size() >= max) break; us.add(it.u); }
        return us;
    }

    private void collage(List<Item> best) {
        if (best.size() < 2) { new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setMessage("కొలాజ్‌కి కనీసం 2 క్షణాలు కావాలి").setPositiveButton("సరే", null).show(); return; }
        startActivity(new Intent(this, StudioActivity.class).setAction(Intent.ACTION_SEND_MULTIPLE).setType("image/*")
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris(best, 9)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    }

    private void share(List<Item> best) {
        Intent s = new Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/jpeg").putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris(best, 20))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(s, "పంపండి"));
    }
}
