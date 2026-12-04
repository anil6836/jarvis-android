package com.anil.jarvis;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.WallpaperManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 🎁 ఫోటో అదనపువి (camera + studio build 7, 4 Dec 2026), all on the phone, ₹0:
 * 📦 up to 50 photos at once (✨ fix, size for WhatsApp / forms with a KB limit, no GPS) → Pictures/Jarvis/batch;
 * 🏷️ WhatsApp sticker packs from his photos (cut-out + white outline + his Telugu words; WhatsApp asks him to add);
 * 📒 an album PDF and 📅 a 12-month calendar PDF (A4, ready to print) → Downloads/Jarvis/print;
 * 🖼️ phone wallpaper (home / lock, on his tap) and a round-ready ⌚ watch photo (set from Samsung's own screen).
 * His original photos are never changed.
 */
public class StudioExtrasActivity extends Activity {
    static final String EXTRA_SECTION = "section";
    private static final int REQ_BATCH = 51, REQ_STICK_NEW = 52, REQ_STICK_MORE = 53, REQ_ALBUM = 54, REQ_CAL = 55, REQ_WALL = 56, REQ_WA = 57;

    static void open(Context c, String section) {
        Intent i = new Intent(c, StudioExtrasActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (section != null) i.putExtra(EXTRA_SECTION, section);
        c.startActivity(i);
    }

    private static final String[][] SECTIONS = {{"batch", "📦 ఒకేసారి చాలా"}, {"stickers", "🏷️ స్టిక్కర్లు"}, {"album", "📒 ఆల్బమ్"}, {"calendar", "📅 క్యాలెండర్"}, {"wallpaper", "🖼️ వాల్‌పేపర్"}};

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private LinearLayout box, tabs;
    private TextView busyView;
    private View stopView;
    private LinearLayout busyBox;
    private volatile boolean stop;
    private boolean destroyed;
    private String section = "batch";

    // 📦
    private final List<Uri> batchIn = new ArrayList<>();
    private final ArrayList<Uri> batchOut = new ArrayList<>();
    private boolean batchFix = true;
    private String batchSize = "whatsapp", batchReport = "";
    // 🏷️
    private String editPack;
    private String stickHint = "";
    // 📒 / 📅
    private final List<Uri> albumIn = new ArrayList<>(), calIn = new ArrayList<>();
    private String albumMode = "auto", albumTitle = "మా జ్ఞాపకాలు", calTitle = "";
    private boolean albumDates = true, albumSort = true;
    private int calYear;
    private byte[] lastPdf;
    private Uri lastPdfUri;
    private int lastPages;
    private String lastPdfLine = "", lastPdfFor = "";
    // 🖼️
    private Bitmap wallSrc, wallPrev, wallBlur;
    private String wallFor = "phone", wallMode = "fill";
    private boolean wallDark;
    private float panX, panY;
    private Uri wallSaved;

    private int dp(float v) { return Ui.dp(this, v); }

    // ================================================================ life

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Calendar now = Calendar.getInstance();
        calYear = ExtrasSense.calendarYear(now.get(Calendar.YEAR), now.get(Calendar.MONTH));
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
        top.addView(Ui.text(this, "🎁 ఫోటో అదనపువి", 17, Ui.TEXT), new LinearLayout.LayoutParams(0, -2, 1));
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
        busyBox = new LinearLayout(this);
        busyBox.setOrientation(LinearLayout.VERTICAL);
        busyBox.setGravity(Gravity.CENTER_HORIZONTAL);
        busyBox.setBackground(Ui.round(this, 0xE6000000, 0x6674E4FF, 14));
        busyBox.setPadding(dp(16), dp(10), dp(16), dp(10));
        busyView = Ui.text(this, "", 15, Color.WHITE);
        busyView.setGravity(Gravity.CENTER);
        busyBox.addView(busyView);
        stopView = chip("✋ ఆపు", false, v -> { stop = true; busyView.setText("ఆపుతున్నాను…"); });
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
        sl.topMargin = dp(8);
        busyBox.addView(stopView, sl);
        busyBox.setVisibility(View.GONE);
        root.addView(busyBox, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(root);
        String s = getIntent().getStringExtra(EXTRA_SECTION);
        show(s == null || s.isEmpty() ? "batch" : s);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        String s = i.getStringExtra(EXTRA_SECTION);
        if (s != null && !s.isEmpty()) show(s);
    }

    @Override protected void onDestroy() {
        destroyed = true;
        stop = true;
        work.shutdownNow();
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ================================================================ little helpers

    private void busy(String s, boolean canStop) {
        busyView.setText(s == null ? "" : s);
        stopView.setVisibility(canStop ? View.VISIBLE : View.GONE);
        busyBox.setVisibility(s == null ? View.GONE : View.VISIBLE);
    }

    private void busy(String s) { busy(s, false); }

    private void progress(String s) { ui.post(() -> { if (!destroyed && busyBox.getVisibility() == View.VISIBLE && !stop) busyView.setText(s); }); }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private void message(String s) {
        if (destroyed) return;
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setMessage(s).setPositiveButton("సరే", null).show();
    }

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

    private void ask(String title, String now, java.util.function.Consumer<String> done) {
        EditText e = new EditText(this);
        e.setText(now);
        e.setSelection(e.getText().length());
        e.setTextColor(Ui.TEXT);
        FrameLayout f = new FrameLayout(this);
        f.setPadding(dp(20), dp(8), dp(20), 0);
        f.addView(e);
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle(title).setView(f)
                .setPositiveButton("సరే", (d, w) -> done.accept(e.getText().toString().trim())).setNegativeButton("వద్దు", null).show();
    }

    private void pick(int req, int max) {
        Intent i;
        if (Build.VERSION.SDK_INT >= 33) {
            i = new Intent(MediaStore.ACTION_PICK_IMAGES);
            if (max > 1) i.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, Math.min(max, MediaStore.getPickImagesMaxLimit()));
        } else {
            i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
            if (max > 1) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        }
        try { startActivityForResult(i, req); } catch (Exception e) { toast("ఫోటోలు ఎంచుకునే యాప్ తెరవలేకపోయాను"); }
    }

    /** When the photo was taken ("2026:12:04 10:22:11"), or null. */
    private String taken(Uri u) {
        try (InputStream in = getContentResolver().openInputStream(u)) {
            if (in == null) return null;
            android.media.ExifInterface x = new android.media.ExifInterface(in);
            String s = x.getAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL);
            return s != null ? s : x.getAttribute(android.media.ExifInterface.TAG_DATETIME);
        } catch (Exception e) { return null; }
    }

    private static Bitmap scaled(Bitmap b, int big) {
        int m = Math.max(b.getWidth(), b.getHeight());
        if (m <= big) return b;
        float k = big / (float) m;
        return Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * k)), Math.max(1, Math.round(b.getHeight() * k)), true);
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
            case "stickers": stickers(); break;
            case "album": album(); break;
            case "calendar": calendar(); break;
            case "wallpaper": wallpaper(); break;
            default: batch();
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_WA) { whatsappResult(res, data); return; }
        if (res != RESULT_OK || data == null) return;
        List<Uri> us = new ArrayList<>();
        ClipData cd = data.getClipData();
        if (cd != null) for (int i = 0; i < cd.getItemCount(); i++) us.add(cd.getItemAt(i).getUri());
        else if (data.getData() != null) us.add(data.getData());
        if (us.isEmpty()) return;
        switch (req) {
            case REQ_BATCH:
                batchIn.clear();
                for (Uri u : us) if (batchIn.size() < ExtrasSense.BATCH_MAX) batchIn.add(u);
                batchOut.clear();
                batchReport = us.size() > ExtrasSense.BATCH_MAX ? "(" + ExtrasSense.BATCH_MAX + " వరకే తీసుకున్నాను)" : "";
                show("batch");
                break;
            case REQ_STICK_NEW: newPack(us); break;
            case REQ_STICK_MORE: morePack(us); break;
            case REQ_ALBUM:
                albumIn.clear();
                for (Uri u : us) if (albumIn.size() < ExtrasSense.BATCH_MAX) albumIn.add(u);
                lastPdfFor = "";
                show("album");
                break;
            case REQ_CAL:
                calIn.clear();
                for (Uri u : us) if (calIn.size() < 13) calIn.add(u);
                lastPdfFor = "";
                show("calendar");
                break;
            case REQ_WALL: loadWall(us.get(0)); break;
        }
    }

    // ================================================================ 📦 many photos at once

    private void batch() {
        note("50 వరకు ఫోటోలు ఒకేసారి: ✨ బాగుచేయడం, WhatsApp / ఫారమ్ సైజు, KB హద్దు. కొత్త కాపీలు Pictures/Jarvis/batch లో (లొకేషన్ / GPS లేకుండా). అసలు ఫోటోలు మారవు. ఖర్చు లేదు.");
        LinearLayout r = row();
        add(r, gold(batchIn.isEmpty() ? "🖼️ ఫోటోలు ఎంచుకోండి (50 వరకు)" : "🔄 వేరే ఫోటోలు", v -> pick(REQ_BATCH, ExtrasSense.BATCH_MAX)));
        if (!batchIn.isEmpty()) line("📷 " + batchIn.size() + " ఫోటోలు ఎంచుకున్నారు " + batchReport, Ui.TEXT);
        head("✨ బాగుచేయడం");
        LinearLayout f = row();
        add(f, chip("✨ ఆన్ (వెలుగు, రంగు, గింజలు)", batchFix, v -> { batchFix = true; show("batch"); }));
        add(f, chip("✖️ వద్దు (సైజు మాత్రమే)", !batchFix, v -> { batchFix = false; show("batch"); }));
        note("📄 పత్రం (ID / సర్టిఫికెట్ / బిల్లు) లాగా ఉన్న ఫోటోలకి ✨ చేయను: సైజు మాత్రమే మారుస్తాను.");
        head("📐 సైజు");
        LinearLayout s1 = row(), s2 = row();
        for (int i = 0; i < ExtrasSense.SIZES.length; i++) {
            String[] z = ExtrasSense.SIZES[i];
            add(i < 3 ? s1 : s2, chip(z[1], z[0].equals(batchSize), v -> { batchSize = z[0]; show("batch"); }));
        }
        if (ExtrasSense.kb(batchSize) > 0) note("KB హద్దు దాటకుండా నాణ్యత తగ్గిస్తాను; అయినా రాకపోతే ఫోటో కొంచెం చిన్నది చేస్తాను.");
        if (!batchIn.isEmpty()) add(row(), gold("▶️ మొదలు (" + batchIn.size() + " ఫోటోలు)", v -> runBatch()));
        if (!batchOut.isEmpty()) {
            head("✅ అయింది");
            line(batchReport, Ui.TEXT);
            LinearLayout a = row();
            add(a, chip("📤 అన్నీ పంపు (" + batchOut.size() + ")", false, v -> shareAll()));
        }
    }

    private void runBatch() {
        final List<Uri> in = new ArrayList<>(batchIn);
        final boolean fix = batchFix;
        final String size = batchSize;
        stop = false;
        batchOut.clear();
        busy("📦 0 / " + in.size(), true);
        work.execute(() -> {
            int fixed = 0, docs = 0, failed = 0, over = 0;
            long total = 0;
            String stamp = StudioRender.stamp();
            int L = ExtrasSense.longSide(size), kb = ExtrasSense.kb(size);
            ArrayList<Uri> out = new ArrayList<>();
            for (int i = 0; i < in.size() && !stop; i++) {
                progress("📦 " + (i + 1) + " / " + in.size() + (fix ? "\n✨ బాగుచేస్తున్నాను…" : ""));
                Bitmap b = null;
                try {
                    Uri u = in.get(i);
                    int[] full = StudioRender.size(this, u);
                    int[] t = ExtrasSense.fitLong(full[0], full[1], L);
                    long maxPx = L > 0 && t[0] > 0 ? Math.max(200_000L, (long) (t[0] * (double) t[1] * 1.05)) : StudioRender.FULL_MAX;
                    b = StudioRender.decode(this, u, maxPx);
                    if (L > 0 && Math.max(b.getWidth(), b.getHeight()) > L) {
                        int[] d = ExtrasSense.fitLong(b.getWidth(), b.getHeight(), L);
                        Bitmap n = Bitmap.createScaledBitmap(b, d[0], d[1], true);
                        if (n != b) b.recycle();
                        b = n;
                    }
                    if (!b.isMutable()) { Bitmap m = b.copy(Bitmap.Config.ARGB_8888, true); b.recycle(); b = m; }
                    if (fix) {
                        Bitmap small = scaled(b, 1280);
                        StudioSee.Words w = StudioSee.words(small);
                        String doc = StudioFx.documentReason(w.all, w.lines.size(), w.area);
                        if (doc != null) docs++;
                        else {
                            Bitmap tiny = scaled(small, 640);
                            int[] px = new int[tiny.getWidth() * tiny.getHeight()];
                            tiny.getPixels(px, 0, tiny.getWidth(), 0, 0, tiny.getWidth(), tiny.getHeight());
                            StudioFx.Fix fx = StudioFx.autoFix(px, tiny.getWidth(), tiny.getHeight());
                            if (tiny != small) tiny.recycle();
                            if (!fx.adj.none()) { StudioRender.pixels(b, fx.adj); fixed++; }
                        }
                        if (small != b) small.recycle();
                    }
                    byte[] jpg;
                    if (kb > 0) {
                        int limit = kb * 1024;
                        while (true) {
                            final Bitmap fb = b;
                            int q = StudioFx.fitQuality(qq -> StudioRender.jpeg(fb, qq).length, limit);
                            if (q > 0) { jpg = StudioRender.jpeg(b, q); break; }
                            int[] d = ExtrasSense.smaller(b.getWidth(), b.getHeight(), 400);
                            if (d == null) { jpg = StudioRender.jpeg(b, 30); over++; break; }
                            Bitmap n = Bitmap.createScaledBitmap(b, d[0], d[1], true);
                            if (n != b) b.recycle();
                            b = n;
                        }
                    } else jpg = StudioRender.jpeg(b, L == 0 ? 95 : L >= 1600 ? 88 : 85);
                    out.add(StudioRender.save(this, jpg, ExtrasSense.batchName(stamp, i, in.size()), "Jarvis/batch"));
                    total += jpg.length;
                } catch (Throwable e) {
                    failed++;
                } finally {
                    if (b != null) b.recycle();
                }
            }
            final String rep = "📦 " + out.size() + " ఫోటోలు Pictures/Jarvis/batch లో · మొత్తం " + ExtrasSense.mb(total)
                    + (fix ? "\n✨ " + fixed + " బాగుచేశాను" + (docs > 0 ? " · 📄 " + docs + " పత్రాలకి ✨ చేయలేదు (సైజు మాత్రమే)" : "") : "")
                    + (over > 0 ? "\n⚠️ " + over + " ఫోటోలు చిన్నవి చేసినా " + kb + " KB లోపు రాలేదు" : "")
                    + (failed > 0 ? "\n⚠️ " + failed + " ఫోటోలు తెరవలేకపోయాను" : "")
                    + (stop ? "\n✋ మధ్యలో ఆపారు" : "");
            ui.post(() -> {
                busy(null);
                batchOut.clear();
                batchOut.addAll(out);
                batchReport = rep;
                if (!destroyed) show("batch");
            });
        });
    }

    private void shareAll() {
        if (batchOut.isEmpty()) return;
        Intent s = new Intent(batchOut.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE).setType("image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (batchOut.size() == 1) s.putExtra(Intent.EXTRA_STREAM, batchOut.get(0));
        else s.putParcelableArrayListExtra(Intent.EXTRA_STREAM, batchOut);
        try { startActivity(Intent.createChooser(s, "పంపండి")); } catch (Exception e) { toast("పంపే యాప్ దొరకలేదు"); }
    }

    // ================================================================ 🏷️ WhatsApp stickers

    private void stickers() {
        String wa = Stickers.whatsapp(this);
        note("మీ ఫోటోల నుంచి WhatsApp స్టిక్కర్లు: మనిషిని (లేదా మధ్యలో ఉన్నదాన్ని) ఫోన్‌లోనే కత్తిరించి, తెల్ల అంచు, మీ తెలుగు మాటలు. ఒక ప్యాక్‌లో 3–30. "
                + "Jarvis లోపలే ఉంటాయి; ➕ నొక్కితే WhatsApp తనే అడిగి జోడిస్తుంది. ఖర్చు లేదు.");
        if (wa == null) line("⚠️ ఈ ఫోన్‌లో WhatsApp కనిపించలేదు: స్టిక్కర్లు తయారు చేయొచ్చు, జోడించడానికి WhatsApp కావాలి.", 0xFFF2B24C);
        if (!stickHint.isEmpty()) line(stickHint, Ui.TEXT);
        Stickers.Pack p = editPack == null ? null : Stickers.get(this, editPack);
        if (p == null) { editPack = null; packList(); return; }
        packEditor(p);
    }

    private void packList() {
        List<Stickers.Pack> all = Stickers.packs(this);
        add(row(), gold("🏷️ కొత్త ప్యాక్: ఫోటోలు ఎంచుకోండి (3–30)", v -> {
            if (Stickers.packs(this).size() >= 10) { message("WhatsApp ఒక యాప్ నుంచి 10 ప్యాక్‌ల వరకే తీసుకుంటుంది. ముందు ఒక పాత ప్యాక్ తీసేయండి."); return; }
            pick(REQ_STICK_NEW, ExtrasSense.PACK_MAX);
        }));
        if (all.isEmpty()) { note("ఉదా: మీ నవ్వుతున్న ఫోటోలు 5 ఎంచుకుంటే → 5 స్టిక్కర్లు. ఒక్కోదాని మీద నొక్కి \"సూపర్!\", \"థాంక్స్\" లాంటి మాటలు పెట్టొచ్చు."); return; }
        head("మీ ప్యాక్‌లు");
        for (Stickers.Pack k : all) {
            LinearLayout r = row();
            ImageView iv = new ImageView(this);
            Bitmap t = Stickers.read(this, k.id, "tray.png");
            if (t != null) iv.setImageBitmap(t);
            iv.setBackground(Ui.round(this, Ui.PANEL2, Ui.LINE, 10));
            add(r, iv);
            iv.getLayoutParams().width = dp(44);
            iv.getLayoutParams().height = dp(44);
            TextView n = Ui.text(this, k.name + "\n" + k.list.size() + " స్టిక్కర్లు" + (k.sent ? " · ➕ WhatsApp కి పంపారు" : ""), 13.5f, Ui.TEXT);
            n.setOnClickListener(v -> { editPack = k.id; show("stickers"); });
            add(r, n);
            add(r, chip("✏️ తెరువు", false, v -> { editPack = k.id; show("stickers"); }));
        }
    }

    private void packEditor(Stickers.Pack p) {
        LinearLayout top = row();
        add(top, chip("‹ అన్ని ప్యాక్‌లు", false, v -> { editPack = null; stickHint = ""; show("stickers"); }));
        add(top, chip("✏️ పేరు: " + p.name, false, v -> ask("ప్యాక్ పేరు (WhatsApp లో కనిపిస్తుంది)", p.name, s -> {
            Stickers.Pack q = Stickers.get(this, p.id);
            if (q == null) return;
            q.name = ExtrasSense.packName(s, Stickers.packs(this).size());
            Stickers.put(this, q);
            show("stickers");
        })));
        String prob = ExtrasSense.packProblem(p.list.size());
        head("🏷️ " + p.name + " (" + p.list.size() + ")");
        note("స్టిక్కర్ మీద నొక్కండి: మాటలు, కత్తిరింపు మార్చు, తీసేయి.");
        int side = (getResources().getDisplayMetrics().widthPixels - dp(28 + 24)) / 4;
        GridLayout g = new GridLayout(this);
        g.setColumnCount(4);
        for (int i = 0; i < p.list.size(); i++) {
            final int k = i;
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            Bitmap b = Stickers.read(this, p.id, p.list.get(i).file);
            if (b != null) iv.setImageBitmap(b);
            iv.setBackground(Ui.round(this, 0xFF2A3440, Ui.LINE, 10));
            iv.setPadding(dp(4), dp(4), dp(4), dp(4));
            iv.setOnClickListener(v -> stickerDialog(p.id, k));
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = side;
            lp.height = side;
            lp.setMargins(0, 0, dp(6), dp(6));
            g.addView(iv, lp);
        }
        box.addView(g);
        LinearLayout r = row();
        if (p.list.size() < ExtrasSense.PACK_MAX) add(r, chip("➕ ఇంకా ఫోటోలు", false, v -> pick(REQ_STICK_MORE, ExtrasSense.PACK_MAX - p.list.size())));
        add(r, chip("🗑️ ప్యాక్ తీసేయి", false, v -> new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setMessage("\"" + p.name + "\" ప్యాక్ Jarvis నుంచి తీసేయాలా?\n(WhatsApp లో ఇప్పటికే జోడించి ఉంటే, అక్కడ ఉన్నవి WhatsApp లోనే తీసేయాలి.)")
                .setPositiveButton("తీసేయి", (d, w) -> { Stickers.remove(this, p.id); editPack = null; stickHint = ""; show("stickers"); })
                .setNegativeButton("వద్దు", null).show()));
        if (prob != null) line("⚠️ " + prob, 0xFFF2B24C);
        else add(row(), gold("➕ WhatsApp కి జోడించు", v -> toWhatsapp(p.id)));
        note("WhatsApp తన స్క్రీన్‌లో \"Add\" అడుగుతుంది: మీరు నొక్కితేనే జోడిస్తుంది. మార్పులు చేస్తే మళ్ళీ ➕ నొక్కండి.\n"
                + "వేరేవాళ్ళ ఫోటోలతో స్టిక్కర్లు చేస్తే, ముందు వాళ్ళకి ఇష్టమేనా అడగండి.");
    }

    private void toWhatsapp(String id) {
        Stickers.Pack p = Stickers.get(this, id);
        if (p == null) return;
        if (Stickers.whatsapp(this) == null) { message("ఈ ఫోన్‌లో WhatsApp కనిపించలేదు."); return; }
        String prob = ExtrasSense.packProblem(p.list.size());
        if (prob != null) { message(prob); return; }
        try { Stickers.add(this, p, REQ_WA); } catch (Exception e) { message("WhatsApp స్టిక్కర్ స్క్రీన్ తెరవలేకపోయాను: WhatsApp ని అప్‌డేట్ చేసి మళ్ళీ ప్రయత్నించండి."); }
    }

    private void whatsappResult(int res, Intent data) {
        if (editPack == null) return;
        if (res == RESULT_OK) {
            Stickers.markSent(this, editPack);
            stickHint = "✅ WhatsApp కి జోడించారు: WhatsApp → చాట్ → 😊 → స్టిక్కర్లు లో చూడండి.";
        } else {
            String why = data == null ? null : data.getStringExtra("validation_error");
            stickHint = why != null ? "⚠️ WhatsApp ఒప్పుకోలేదు: " + why + "\n(స్క్రీన్‌షాట్ పంపండి, సరిచేస్తాను)" : "WhatsApp లో జోడించలేదు (మీరు వెనక్కి వచ్చారు / ఇప్పటికే ఉంది).";
        }
        show("stickers");
    }

    private void newPack(List<Uri> us) {
        if (us.size() < ExtrasSense.PACK_MIN) { message("కనీసం " + ExtrasSense.PACK_MIN + " ఫోటోలు ఎంచుకోండి (WhatsApp నియమం)."); return; }
        Stickers.Pack p = new Stickers.Pack();
        p.id = ExtrasSense.packId(System.currentTimeMillis());
        p.name = ExtrasSense.packName("", Stickers.packs(this).size() + 1);
        makeStickers(p, us);
    }

    private void morePack(List<Uri> us) {
        Stickers.Pack p = editPack == null ? null : Stickers.get(this, editPack);
        if (p == null) return;
        makeStickers(p, us);
    }

    /** Each photo → its source copy (≤ 900 px) → cut-out → 512 sticker → WebP; the first one also makes the tray icon. */
    private void makeStickers(Stickers.Pack p, List<Uri> us) {
        stop = false;
        int start = p.list.size();
        int n = Math.min(us.size(), ExtrasSense.PACK_MAX - start);
        busy("🏷️ 0 / " + n, true);
        work.execute(() -> {
            int failed = 0;
            for (int i = 0; i < n && !stop; i++) {
                progress("🏷️ " + (i + 1) + " / " + n + "\n✂️ కత్తిరిస్తున్నాను…");
                Bitmap b = null, st = null;
                try {
                    b = StudioRender.decode(this, us.get(i), 810_000L);
                    int idx = nextIndex(p);
                    File src = Stickers.source(this, p.id, idx);
                    try (FileOutputStream o = new FileOutputStream(src)) { b.compress(Bitmap.CompressFormat.JPEG, 90, o); }
                    StudioRender.Mask m = Stickers.cut(this, b, Stickers.CUT_PERSON);
                    st = Stickers.make(this, b, m, "");
                    Stickers.Sticker s = new Stickers.Sticker();
                    s.file = ExtrasSense.stickerFile(idx);
                    s.cut = m == null ? Stickers.CUT_WHOLE : Stickers.CUT_PERSON;
                    s.emoji = ExtrasSense.emojiFor("");
                    Stickers.write(new File(Stickers.dir(this, p.id), s.file), Stickers.webp(st));
                    if (p.list.isEmpty()) Stickers.write(new File(Stickers.dir(this, p.id), "tray.png"), Stickers.tray(st));
                    p.list.add(s);
                    Stickers.put(this, p);
                } catch (Throwable e) {
                    failed++;
                } finally {
                    if (b != null) b.recycle();
                    if (st != null) st.recycle();
                }
            }
            final int f = failed;
            ui.post(() -> {
                busy(null);
                editPack = p.id;
                stickHint = f > 0 ? "⚠️ " + f + " ఫోటోలు తెరవలేకపోయాను" : "";
                if (!destroyed) show("stickers");
            });
        });
    }

    /** The first free sticker number in this pack (s01 … s99). */
    private static int nextIndex(Stickers.Pack p) {
        for (int i = 0; i < 99; i++) {
            String f = ExtrasSense.stickerFile(i);
            boolean used = false;
            for (Stickers.Sticker s : p.list) if (s.file.equals(f)) { used = true; break; }
            if (!used) return i;
        }
        throw new IllegalStateException("full");
    }

    private void stickerDialog(String id, int k) {
        Stickers.Pack p = Stickers.get(this, id);
        if (p == null || k >= p.list.size()) return;
        Stickers.Sticker s = p.list.get(k);
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(18), dp(10), dp(18), dp(4));
        ImageView iv = new ImageView(this);
        Bitmap b = Stickers.read(this, id, s.file);
        if (b != null) iv.setImageBitmap(b);
        iv.setBackground(Ui.round(this, 0xFF2A3440, 0, 12));
        v.addView(iv, new LinearLayout.LayoutParams(-1, dp(180)));
        AlertDialog[] dlg = new AlertDialog[1];
        v.addView(Ui.text(this, "💬 మాటలు", 14, Ui.GOLD));
        LinearLayout w1 = new LinearLayout(this), w2 = new LinearLayout(this), c1 = new LinearLayout(this);
        for (LinearLayout r : new LinearLayout[]{w1, w2}) { HorizontalScrollView h = new HorizontalScrollView(this); h.addView(r); v.addView(h); r.setPadding(0, dp(3), 0, dp(3)); }
        for (int i = 0; i < ExtrasSense.WORDS.length; i++) {
            String[] w = ExtrasSense.WORDS[i];
            add(i < 7 ? w1 : w2, chip(w[1], w[0].equals(s.words), x -> { if (dlg[0] != null) dlg[0].dismiss(); remake(id, k, w[0], s.cut); }));
        }
        add(w2, chip("✏️ మీ మాటలు", false, x -> { if (dlg[0] != null) dlg[0].dismiss(); ask("స్టిక్కర్ మీద మాటలు (చిన్నగా)", s.words, t -> remake(id, k, t.length() > 24 ? t.substring(0, 24) : t, s.cut)); }));
        v.addView(Ui.text(this, "✂️ కత్తిరింపు", 14, Ui.GOLD));
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.addView(c1);
        v.addView(h);
        String[][] cuts = {{Stickers.CUT_PERSON, "🧍 మనిషి"}, {Stickers.CUT_THING, "🎯 మధ్యలో ఉన్నది"}, {Stickers.CUT_WHOLE, "⬜ మొత్తం ఫోటో"}};
        for (String[] c : cuts) add(c1, chip(c[1], c[0].equals(s.cut), x -> { if (dlg[0] != null) dlg[0].dismiss(); remake(id, k, s.words, c[0]); }));
        dlg[0] = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setView(v).setPositiveButton("సరే", null)
                .setNeutralButton("🗑️ తీసేయి", (d, w) -> {
                    Stickers.Pack q = Stickers.get(this, id);
                    if (q == null || k >= q.list.size()) return;
                    Stickers.Sticker gone = q.list.remove(k);
                    //noinspection ResultOfMethodCallIgnored
                    new File(Stickers.dir(this, id), gone.file).delete();
                    try { //noinspection ResultOfMethodCallIgnored
                        Stickers.source(this, id, Integer.parseInt(gone.file.substring(1, 3)) - 1).delete(); } catch (Exception ignored) {}
                    try {
                        if (k == 0 && !q.list.isEmpty()) {
                            Bitmap first = Stickers.read(this, id, q.list.get(0).file);
                            if (first != null) { Stickers.write(new File(Stickers.dir(this, id), "tray.png"), Stickers.tray(first)); first.recycle(); }
                        }
                    } catch (Exception ignored) {}
                    Stickers.put(this, q);
                    show("stickers");
                }).show();
    }

    /** The sticker made again from its kept source photo with these words / this cut. */
    private void remake(String id, int k, String words, String cut) {
        busy("🏷️ మళ్ళీ తయారు చేస్తున్నాను…");
        work.execute(() -> {
            String err = null;
            try {
                Stickers.Pack p = Stickers.get(this, id);
                if (p == null || k >= p.list.size()) throw new IllegalStateException();
                Stickers.Sticker s = p.list.get(k);
                int idx = Integer.parseInt(s.file.substring(1, 3)) - 1;
                File src = Stickers.source(this, id, idx);
                Bitmap b = BitmapFactory.decodeFile(src.getAbsolutePath());
                if (b == null) throw new IllegalStateException("మూల ఫోటో దొరకలేదు");
                StudioRender.Mask m = Stickers.cut(this, b, cut);
                Bitmap st = Stickers.make(this, b, m, words);
                Stickers.write(new File(Stickers.dir(this, id), s.file), Stickers.webp(st));
                if (k == 0) Stickers.write(new File(Stickers.dir(this, id), "tray.png"), Stickers.tray(st));
                s.words = words;
                s.cut = m == null ? Stickers.CUT_WHOLE : cut;
                s.emoji = ExtrasSense.emojiFor(words);
                Stickers.put(this, p);
                if (!Stickers.CUT_WHOLE.equals(cut) && m == null) err = "అక్కడ కత్తిరించలేకపోయాను: మొత్తం ఫోటోతో చేశాను";
                b.recycle();
                st.recycle();
            } catch (Throwable e) { err = "మళ్ళీ తయారు చేయలేకపోయాను" + (e.getMessage() != null ? ": " + e.getMessage() : ""); }
            final String fe = err;
            ui.post(() -> { busy(null); if (fe != null) toast(fe); if (!destroyed) show("stickers"); });
        });
    }

    // ================================================================ 📒 album PDF

    private static final int DPI = 200;
    private static final double A4W = 210, A4H = 297;

    private void album() {
        note("ఎంచుకున్న ఫోటోలతో ప్రింట్‌కి రెడీ అయిన A4 ఆల్బమ్ PDF: ముఖచిత్రం, పేజీకి 1 / 2 / 4 ఫోటోలు, కింద తేదీ. Downloads/Jarvis/print లో సేవ్. ఖర్చు లేదు.");
        add(row(), gold(albumIn.isEmpty() ? "🖼️ ఫోటోలు ఎంచుకోండి (50 వరకు)" : "🔄 వేరే ఫోటోలు", v -> pick(REQ_ALBUM, ExtrasSense.BATCH_MAX)));
        if (!albumIn.isEmpty()) line("📷 " + albumIn.size() + " ఫోటోలు", Ui.TEXT);
        LinearLayout t = row();
        add(t, chip("✏️ పేరు: " + albumTitle, false, v -> ask("ఆల్బమ్ పేరు (ముఖచిత్రం మీద)", albumTitle, s -> { albumTitle = s.isEmpty() ? "మా జ్ఞాపకాలు" : s; show("album"); })));
        head("📄 పేజీకి ఎన్ని ఫోటోలు");
        LinearLayout m = row();
        String[][] modes = {{"auto", "🔀 ఆటో (ఫోటో బట్టి)"}, {"1", "1"}, {"2", "2"}, {"4", "4"}};
        for (String[] x : modes) add(m, chip(x[1], x[0].equals(albumMode), v -> { albumMode = x[0]; show("album"); }));
        LinearLayout o = row();
        add(o, chip("📅 కింద తేదీ", albumDates, v -> { albumDates = !albumDates; show("album"); }));
        add(o, chip("🕒 తేదీ ప్రకారం వరుస", albumSort, v -> { albumSort = !albumSort; show("album"); }));
        if (albumIn.size() >= 1) add(row(), gold("📒 ఆల్బమ్ PDF తయారు చేయి", v -> makeAlbum()));
        pdfResult("album");
    }

    private void makeAlbum() {
        final List<Uri> in = new ArrayList<>(albumIn);
        final String mode = albumMode, title = albumTitle;
        final boolean dates = albumDates, sort = albumSort;
        stop = false;
        busy("📒 ఫోటోలు చూస్తున్నాను…", true);
        work.execute(() -> {
            String err = null;
            byte[] pdf = null;
            int pages = 0;
            try {
                List<String> taken = new ArrayList<>();
                for (Uri u : in) taken.add(taken(u));
                int[] order = sort ? ExtrasSense.byDate(taken) : identity(in.size());
                List<Uri> us = new ArrayList<>();
                List<String> ds = new ArrayList<>();
                boolean[] wide = new boolean[in.size()];
                for (int i = 0; i < order.length; i++) {
                    us.add(in.get(order[i]));
                    ds.add(taken.get(order[i]));
                    int[] s = StudioRender.size(this, us.get(i));
                    wide[i] = s[0] > s[1];
                }
                List<List<float[]>> layout = ExtrasSense.album(wide, mode);
                int W = JpegPdf.px(A4W, DPI), H = JpegPdf.px(A4H, DPI);
                ByteArrayOutputStream bo = new ByteArrayOutputStream(4 * 1024 * 1024);
                JpegPdf doc = new JpegPdf(bo);
                Bitmap page = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
                Canvas cv = new Canvas(page);
                // cover
                progress("📒 ముఖచిత్రం…");
                cover(cv, W, H, us.get(0), title, ExtrasSense.range(ds));
                doc.page(StudioRender.jpeg(page, 88), W, H, JpegPdf.pt(A4W), JpegPdf.pt(A4H));
                int margin = JpegPdf.px(14, DPI), foot = JpegPdf.px(10, DPI), cap = dates ? JpegPdf.px(7, DPI) : 0;
                RectF area = new RectF(margin, margin, W - margin, H - margin - foot);
                for (int pg = 0; pg < layout.size() && !stop; pg++) {
                    progress("📒 పేజీ " + (pg + 2) + " / " + (layout.size() + 1));
                    cv.drawColor(Color.WHITE);
                    for (float[] slot : layout.get(pg)) {
                        RectF r = new RectF(area.left + slot[0] * area.width(), area.top + slot[1] * area.height(), area.left + slot[2] * area.width(), area.top + slot[3] * area.height());
                        int idx = (int) slot[4];
                        RectF pic = new RectF(r.left, r.top, r.right, r.bottom - cap);
                        Bitmap b = StudioRender.decode(this, us.get(idx), Math.max(400_000L, (long) (pic.width() * pic.height() * 1.2)));
                        RectF fit = fitIn(b.getWidth(), b.getHeight(), pic);
                        Paint sh = new Paint(Paint.ANTI_ALIAS_FLAG);
                        sh.setColor(0x22000000);
                        RectF shadow = new RectF(fit);
                        shadow.offset(10, 10);
                        cv.drawRect(shadow, sh);
                        cv.drawBitmap(b, null, fit, new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
                        b.recycle();
                        String d = ExtrasSense.teluguDate(ds.get(idx));
                        if (dates && !d.isEmpty()) {
                            Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
                            t.setColor(0xFF6B7785);
                            t.setTextSize(JpegPdf.px(3.6, DPI));
                            t.setTextAlign(Paint.Align.CENTER);
                            cv.drawText(d, fit.centerX(), fit.bottom + JpegPdf.px(5.2, DPI), t);
                        }
                    }
                    footer(cv, W, H, String.valueOf(pg + 2));
                    doc.page(StudioRender.jpeg(page, 88), W, H, JpegPdf.pt(A4W), JpegPdf.pt(A4H));
                }
                page.recycle();
                doc.finish();
                pdf = bo.toByteArray();
                pages = doc.pages();
            } catch (Throwable e) { err = e instanceof OutOfMemoryError ? "ఫోన్ మెమరీ సరిపోలేదు: తక్కువ ఫోటోలతో ప్రయత్నించండి" : "ఆల్బమ్ తయారు కాలేదు"; }
            finishPdf(pdf, pages, err, "album", "Jarvis_album_" + StudioRender.stamp() + ".pdf");
        });
    }

    private static int[] identity(int n) { int[] o = new int[n]; for (int i = 0; i < n; i++) o[i] = i; return o; }

    private static RectF fitIn(int w, int h, RectF box) {
        float k = Math.min(box.width() / w, box.height() / h);
        float fw = w * k, fh = h * k;
        return new RectF(box.centerX() - fw / 2, box.centerY() - fh / 2, box.centerX() + fw / 2, box.centerY() + fh / 2);
    }

    /** The album's first page: his title, the dates, the first photo big. */
    private void cover(Canvas cv, int W, int H, Uri first, String title, String range) throws Exception {
        cv.drawColor(0xFFFBF7F0);
        Typeface tf = Stickers.font(this);
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setTypeface(tf);
        t.setColor(0xFF1B2A4A);
        t.setTextAlign(Paint.Align.CENTER);
        float size = JpegPdf.px(16, DPI);
        t.setTextSize(size);
        while (t.measureText(title) > W * 0.86f && size > 40) { size -= 6; t.setTextSize(size); }
        cv.drawText(title, W / 2f, JpegPdf.px(42, DPI), t);
        if (!range.isEmpty()) {
            Paint s = new Paint(Paint.ANTI_ALIAS_FLAG);
            s.setColor(0xFF7A6A55);
            s.setTextSize(JpegPdf.px(6, DPI));
            s.setTextAlign(Paint.Align.CENTER);
            cv.drawText(range, W / 2f, JpegPdf.px(54, DPI), s);
        }
        RectF box = new RectF(JpegPdf.px(22, DPI), JpegPdf.px(66, DPI), W - JpegPdf.px(22, DPI), H - JpegPdf.px(30, DPI));
        Bitmap b = StudioRender.decode(this, first, (long) (box.width() * box.height()));
        RectF fit = fitIn(b.getWidth(), b.getHeight(), box);
        Paint frame = new Paint(Paint.ANTI_ALIAS_FLAG);
        frame.setColor(Color.WHITE);
        RectF fr = new RectF(fit);
        fr.inset(-JpegPdf.px(3, DPI), -JpegPdf.px(3, DPI));
        Paint sh = new Paint(Paint.ANTI_ALIAS_FLAG);
        sh.setColor(0x26000000);
        RectF so = new RectF(fr);
        so.offset(8, 10);
        cv.drawRect(so, sh);
        cv.drawRect(fr, frame);
        cv.drawBitmap(b, null, fit, new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
        b.recycle();
        footer(cv, W, H, "Jarvis 📒");
    }

    private static void footer(Canvas cv, int W, int H, String s) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF9AA3AD);
        p.setTextSize(JpegPdf.px(3.2, DPI));
        p.setTextAlign(Paint.Align.CENTER);
        cv.drawText(s, W / 2f, H - JpegPdf.px(7, DPI), p);
    }

    /** Saves the PDF in Downloads/Jarvis/print and shows 🖨️ / 📤 / 📂. */
    private void finishPdf(byte[] pdf, int pages, String err, String what, String name) {
        Uri u = null;
        String where = "";
        if (err == null && pdf != null && pdf.length > 0) {
            try { Coder.Made m = Coder.save(this, "Jarvis/print", name, "application/pdf", pdf); u = m.uri; where = m.where; }
            catch (Exception e) { err = "PDF సేవ్ కాలేదు"; }
        } else if (err == null) err = "PDF తయారు కాలేదు";
        final String fe = err, fw = where;
        final Uri fu = u;
        final byte[] fp = pdf;
        ui.post(() -> {
            busy(null);
            if (fe != null) { message("⚠️ " + fe); return; }
            lastPdf = fp;
            lastPdfUri = fu;
            lastPages = pages;
            lastPdfFor = what;
            lastPdfLine = "✅ " + pages + " పేజీలు · " + ExtrasSense.mb(fp.length) + " · " + fw + (stop ? "\n✋ మధ్యలో ఆపారు: అప్పటివరకు పేజీలు మాత్రమే" : "");
            if (!destroyed) show(what);
        });
    }

    private void pdfResult(String what) {
        if (!what.equals(lastPdfFor) || lastPdf == null) return;
        head("✅ PDF రెడీ");
        line(lastPdfLine, Ui.TEXT);
        LinearLayout r = row();
        add(r, chip("🖨️ ప్రింట్", false, v -> StudioPrint.print(this, lastPdf, what.equals("album") ? "Jarvis ఆల్బమ్" : "Jarvis క్యాలెండర్", A4W, A4H, lastPages)));
        add(r, chip("📤 పంపు", false, v -> { if (lastPdfUri != null) StudioRender.share(this, lastPdfUri, "application/pdf"); }));
        add(r, chip("📂 తెరువు", false, v -> {
            if (lastPdfUri == null) return;
            try { startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(lastPdfUri, "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); }
            catch (Exception e) { toast("PDF తెరిచే యాప్ లేదు"); }
        }));
        note("షాప్‌లో ప్రింట్: A4, \"Actual size / 100%\". ఇంట్లో ప్రింటర్ ఉంటే 🖨️ నొక్కండి.");
    }

    // ================================================================ 📅 calendar PDF

    private void calendar() {
        Calendar now = Calendar.getInstance();
        int y0 = now.get(Calendar.YEAR);
        note("12 నెలల A4 క్యాలెండర్ PDF: ప్రతి నెలకి మీ ఒక ఫోటో, తెలుగు నెలలు / రోజులు, ఆదివారాలు ఎరుపు. 13 ఫోటోలు ఎంచుకుంటే మొదటిది ముఖచిత్రం. తక్కువ ఎంచుకుంటే మళ్ళీ మళ్ళీ వాడతాను. ఖర్చు లేదు.");
        head("📅 సంవత్సరం");
        LinearLayout y = row();
        for (int yr : new int[]{y0, y0 + 1}) add(y, chip(String.valueOf(yr), yr == calYear, v -> { calYear = yr; lastPdfFor = ""; show("calendar"); }));
        add(row(), gold(calIn.isEmpty() ? "🖼️ ఫోటోలు ఎంచుకోండి (1–13)" : "🔄 వేరే ఫోటోలు", v -> pick(REQ_CAL, 13)));
        if (!calIn.isEmpty()) line("📷 " + calIn.size() + " ఫోటోలు" + (calIn.size() >= 13 ? " (మొదటిది ముఖచిత్రం)" : calIn.size() < 12 ? " (12 నెలలకి మళ్ళీ వాడతాను)" : ""), Ui.TEXT);
        add(row(), chip("✏️ ముఖచిత్రం మాట: " + (calTitle.isEmpty() ? "(లేదు)" : calTitle), false, v -> ask("ముఖచిత్రం మీద మాట (ఉదా: మా కుటుంబం)", calTitle, s -> { calTitle = s; show("calendar"); })));
        if (!calIn.isEmpty()) add(row(), gold("📅 " + calYear + " క్యాలెండర్ PDF తయారు చేయి", v -> makeCalendar()));
        note("పండుగలు / సెలవులు రాయలేదు (తప్పు తేదీలు రాకూడదని). ఆదివారాలు ఎరుపులో.");
        pdfResult("calendar");
    }

    private void makeCalendar() {
        final List<Uri> in = new ArrayList<>(calIn);
        final int year = calYear;
        final String title = calTitle;
        stop = false;
        busy("📅 తయారు చేస్తున్నాను…", true);
        work.execute(() -> {
            String err = null;
            byte[] pdf = null;
            int pages = 0;
            try {
                int[] mp = ExtrasSense.monthPhotos(in.size());
                int W = JpegPdf.px(A4W, DPI), H = JpegPdf.px(A4H, DPI);
                ByteArrayOutputStream bo = new ByteArrayOutputStream(4 * 1024 * 1024);
                JpegPdf doc = new JpegPdf(bo);
                Bitmap page = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
                Canvas cv = new Canvas(page);
                progress("📅 ముఖచిత్రం…");
                calCover(cv, W, H, in.get(mp[0]), year, title);
                doc.page(StudioRender.jpeg(page, 88), W, H, JpegPdf.pt(A4W), JpegPdf.pt(A4H));
                for (int m = 0; m < 12 && !stop; m++) {
                    progress("📅 " + ExtrasSense.MONTHS[m] + " (" + (m + 1) + " / 12)");
                    month(cv, W, H, in.get(mp[m + 1]), year, m);
                    doc.page(StudioRender.jpeg(page, 88), W, H, JpegPdf.pt(A4W), JpegPdf.pt(A4H));
                }
                page.recycle();
                doc.finish();
                pdf = bo.toByteArray();
                pages = doc.pages();
            } catch (Throwable e) { err = e instanceof OutOfMemoryError ? "ఫోన్ మెమరీ సరిపోలేదు" : "క్యాలెండర్ తయారు కాలేదు"; }
            finishPdf(pdf, pages, err, "calendar", "Jarvis_calendar_" + year + "_" + StudioRender.stamp() + ".pdf");
        });
    }

    /** A photo filling a box with round corners (cut to fill). */
    private void photoBox(Canvas cv, Uri u, RectF box, float radius) throws Exception {
        Bitmap b = StudioRender.decode(this, u, (long) (box.width() * box.height() * 1.3));
        Path clip = new Path();
        clip.addRoundRect(box, radius, radius, Path.Direction.CW);
        cv.save();
        cv.clipPath(clip);
        float[] s = ExtrasSense.cover(b.getWidth(), b.getHeight(), Math.round(box.width()), Math.round(box.height()), 0, 0);
        cv.drawBitmap(b, new Rect(Math.round(s[0]), Math.round(s[1]), Math.round(s[2]), Math.round(s[3])), box, new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
        cv.restore();
        b.recycle();
    }

    private void calCover(Canvas cv, int W, int H, Uri u, int year, String title) throws Exception {
        cv.drawColor(Color.WHITE);
        RectF box = new RectF(JpegPdf.px(14, DPI), JpegPdf.px(14, DPI), W - JpegPdf.px(14, DPI), H - JpegPdf.px(84, DPI));
        photoBox(cv, u, box, JpegPdf.px(4, DPI));
        Typeface tf = Stickers.font(this);
        Paint y = new Paint(Paint.ANTI_ALIAS_FLAG);
        y.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        y.setColor(0xFF1B2A4A);
        y.setTextAlign(Paint.Align.CENTER);
        y.setTextSize(JpegPdf.px(30, DPI));
        cv.drawText(String.valueOf(year), W / 2f, H - JpegPdf.px(44, DPI), y);
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setTypeface(tf);
        t.setColor(0xFFB23A48);
        t.setTextAlign(Paint.Align.CENTER);
        String s = title.isEmpty() ? "క్యాలెండర్" : title;
        float size = JpegPdf.px(11, DPI);
        t.setTextSize(size);
        while (t.measureText(s) > W * 0.86f && size > 40) { size -= 6; t.setTextSize(size); }
        cv.drawText(s, W / 2f, H - JpegPdf.px(24, DPI), t);
    }

    private void month(Canvas cv, int W, int H, Uri u, int year, int m) throws Exception {
        cv.drawColor(Color.WHITE);
        int mg = JpegPdf.px(12, DPI);
        RectF photo = new RectF(mg, mg, W - mg, mg + H * 0.5f);
        photoBox(cv, u, photo, JpegPdf.px(4, DPI));
        Typeface tf = Stickers.font(this);
        Paint name = new Paint(Paint.ANTI_ALIAS_FLAG);
        name.setTypeface(tf);
        name.setColor(0xFF1B2A4A);
        name.setTextSize(JpegPdf.px(14, DPI));
        float top = photo.bottom + JpegPdf.px(16, DPI);
        cv.drawText(ExtrasSense.MONTHS[m], mg, top, name);
        Paint yr = new Paint(Paint.ANTI_ALIAS_FLAG);
        yr.setColor(0xFF8A939C);
        yr.setTextSize(JpegPdf.px(9, DPI));
        yr.setTextAlign(Paint.Align.RIGHT);
        yr.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        cv.drawText(String.valueOf(year), W - mg, top, yr);
        int[][] g = ExtrasSense.grid(year, m);
        float gx = mg, gw = W - 2 * mg, cw = gw / 7f;
        float hy = top + JpegPdf.px(12, DPI);
        Paint day = new Paint(Paint.ANTI_ALIAS_FLAG);
        day.setTextAlign(Paint.Align.CENTER);
        day.setTextSize(JpegPdf.px(4.6, DPI));
        day.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        for (int k = 0; k < 7; k++) {
            day.setColor(k == 0 ? 0xFFD32F2F : 0xFF4A5663);
            cv.drawText(ExtrasSense.DAYS[k], gx + cw * k + cw / 2, hy, day);
        }
        Paint rule = new Paint(Paint.ANTI_ALIAS_FLAG);
        rule.setColor(0xFFD5DCE3);
        rule.setStrokeWidth(3);
        float gy = hy + JpegPdf.px(4, DPI);
        cv.drawLine(gx, gy, gx + gw, gy, rule);
        float bottom = H - JpegPdf.px(16, DPI);
        float rh = Math.min(JpegPdf.px(19, DPI), (bottom - gy) / g.length);
        Paint num = new Paint(Paint.ANTI_ALIAS_FLAG);
        num.setTextAlign(Paint.Align.CENTER);
        num.setTextSize(Math.min(JpegPdf.px(8.5, DPI), rh * 0.55f));
        num.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.NORMAL));
        for (int r = 0; r < g.length; r++) {
            float cy = gy + rh * r + rh * 0.62f;
            for (int k = 0; k < 7; k++) {
                if (g[r][k] == 0) continue;
                num.setColor(k == 0 ? 0xFFD32F2F : 0xFF1B2A4A);
                cv.drawText(String.valueOf(g[r][k]), gx + cw * k + cw / 2, cy, num);
            }
            cv.drawLine(gx, gy + rh * (r + 1), gx + gw, gy + rh * (r + 1), rule);
        }
        footer(cv, W, H, "Jarvis 📅 " + year);
    }

    // ================================================================ 🖼️ wallpaper

    private WallView wallView;

    private int[] screen() {
        DisplayMetrics dm = new DisplayMetrics();
        //noinspection deprecation
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        return new int[]{Math.min(dm.widthPixels, dm.heightPixels), Math.max(dm.widthPixels, dm.heightPixels)};
    }

    private int[] target() { return wallFor.equals("watch") ? new int[]{ExtrasSense.WATCH_SIDE, ExtrasSense.WATCH_SIDE} : screen(); }

    private void wallpaper() {
        note("ఏ ఫోటో అయినా ఫోన్ స్క్రీన్‌కి / ⌚ వాచ్‌కి సరిగ్గా సరిపోయేలా. ఫోన్ వాల్‌పేపర్ మీరు నొక్కితేనే మారుతుంది. ఖర్చు లేదు.");
        LinearLayout t = row();
        add(t, chip("📱 ఫోన్", wallFor.equals("phone"), v -> { wallFor = "phone"; panX = panY = 0; show("wallpaper"); }));
        add(t, chip("⌚ వాచ్", wallFor.equals("watch"), v -> { wallFor = "watch"; panX = panY = 0; show("wallpaper"); }));
        add(row(), gold(wallSrc == null ? "🖼️ ఫోటో ఎంచుకోండి" : "🔄 వేరే ఫోటో", v -> pick(REQ_WALL, 1)));
        if (wallSrc == null) return;
        LinearLayout m = row();
        add(m, chip("🖼️ నిండుగా (కత్తిరించి)", wallMode.equals("fill"), v -> { wallMode = "fill"; show("wallpaper"); }));
        add(m, chip("🌫️ మొత్తం ఫోటో (వెనక బ్లర్)", wallMode.equals("fit"), v -> { wallMode = "fit"; show("wallpaper"); }));
        add(m, chip("🌙 కొంచెం ముదురు", wallDark, v -> { wallDark = !wallDark; show("wallpaper"); }));
        if (wallMode.equals("fill")) note("👆 బొమ్మని వేలితో జరిపి కావాల్సిన భాగం మధ్యలోకి తెండి.");
        int[] tg = target();
        int vw = getResources().getDisplayMetrics().widthPixels - dp(28);
        int pw = wallFor.equals("watch") ? Math.min(vw, dp(240)) : Math.min(vw, dp(220));
        int ph = Math.round(pw * tg[1] / (float) tg[0]);
        wallView = new WallView(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(pw, ph);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(8);
        box.addView(wallView, lp);
        if (wallFor.equals("phone")) {
            LinearLayout a = row();
            add(a, gold("🏠 హోమ్ స్క్రీన్", v -> setWall(WallpaperManager.FLAG_SYSTEM)));
            add(a, chip("🔒 లాక్ స్క్రీన్", false, v -> setWall(WallpaperManager.FLAG_LOCK)));
            add(a, chip("🏠🔒 రెండూ", false, v -> setWall(WallpaperManager.FLAG_SYSTEM | WallpaperManager.FLAG_LOCK)));
            File old = new File(getFilesDir(), "wall_before_1.png"), oldLock = new File(getFilesDir(), "wall_before_2.png");
            if (old.isFile() || oldLock.isFile()) add(row(), chip("↺ పాత వాల్‌పేపర్ మళ్ళీ", false, v -> restoreWall()));
            note("సెట్ చేసిన ప్రతిదాని కాపీ Pictures/Jarvis/wallpaper లో ఉంటుంది. పాతదానికి వెళ్ళాలంటే: Samsung సెట్టింగ్స్ → వాల్‌పేపర్, లేదా గ్యాలరీలో పాత ఫోటో.");
        } else {
            add(row(), gold("💾 వాచ్ ఫోటో సేవ్ చేసి ⌚ పెట్టు", v -> watchPhoto()));
            note("Samsung వాచ్ ఫేస్‌ని వేరే యాప్‌లు మార్చనివ్వదు: Jarvis 450×450 ఫోటో తయారు చేసి Pictures/Jarvis/wallpaper లో పెడుతుంది. "
                    + "తర్వాత వచ్చే జాబితాలో Samsung వాల్‌పేపర్ ఎంచుకుని \"Watch face\" నొక్కండి (లేదా గ్యాలరీ → ఆ ఫోటో → ⋮ → వాల్‌పేపర్‌గా సెట్ చేయి → Watch face).");
            if (wallSaved != null) add(row(), chip("⌚ మళ్ళీ \"సెట్ చేయి\" జాబితా", false, v -> attach(wallSaved)));
        }
    }

    private void loadWall(Uri u) {
        busy("🖼️ తెరుస్తున్నాను…");
        work.execute(() -> {
            Bitmap b = null, prev = null, blur = null;
            try {
                b = StudioRender.decode(this, u, 6_000_000L);
                prev = scaled(b, 1280);
                if (prev == b) prev = b.copy(Bitmap.Config.ARGB_8888, false);
                Bitmap small = scaled(b, 96);
                blur = Bitmap.createScaledBitmap(small, Math.max(1, small.getWidth() / 3), Math.max(1, small.getHeight() / 3), true);
                if (small != b) small.recycle();
            } catch (Throwable ignored) {}
            final Bitmap fb = b, fp = prev, fl = blur;
            ui.post(() -> {
                busy(null);
                if (fb == null || fp == null) { toast("ఫోటో తెరవలేకపోయాను"); return; }
                if (wallSrc != null) wallSrc.recycle();
                if (wallPrev != null) wallPrev.recycle();
                if (wallBlur != null) wallBlur.recycle();
                wallSrc = fb;
                wallPrev = fp;
                wallBlur = fl;
                panX = panY = 0;
                wallSaved = null;
                if (!destroyed) show("wallpaper");
            });
        });
    }

    /** The wallpaper drawn at W×H (the preview and the real one use the same drawing). */
    private void drawWall(Canvas cv, int W, int H, Bitmap s) {
        if (s == null) return;
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        cv.drawColor(Color.BLACK);
        if (wallMode.equals("fill")) {
            float[] r = ExtrasSense.cover(s.getWidth(), s.getHeight(), W, H, panX, panY);
            cv.drawBitmap(s, new Rect(Math.round(r[0]), Math.round(r[1]), Math.round(r[2]), Math.round(r[3])), new Rect(0, 0, W, H), p);
        } else {
            if (wallBlur != null) {
                float[] r = ExtrasSense.cover(wallBlur.getWidth(), wallBlur.getHeight(), W, H, 0, 0);
                cv.drawBitmap(wallBlur, new Rect(Math.round(r[0]), Math.round(r[1]), Math.round(r[2]), Math.round(r[3])), new Rect(0, 0, W, H), p);
                cv.drawColor(0x33000000);
            }
            float[] f = ExtrasSense.fit(s.getWidth(), s.getHeight(), W, H);
            cv.drawBitmap(s, null, new RectF(f[0], f[1], f[2], f[3]), p);
        }
        if (wallDark) cv.drawColor(0x40000000);
    }

    private Bitmap renderWall() {
        int[] t = target();
        Bitmap b = Bitmap.createBitmap(t[0], t[1], Bitmap.Config.ARGB_8888);
        drawWall(new Canvas(b), t[0], t[1], wallSrc);
        return b;
    }

    private void setWall(int which) {
        String where = which == WallpaperManager.FLAG_SYSTEM ? "హోమ్ స్క్రీన్" : which == WallpaperManager.FLAG_LOCK ? "లాక్ స్క్రీన్" : "హోమ్ + లాక్ స్క్రీన్";
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("🖼️ " + where + " వాల్‌పేపర్ మార్చనా?")
                .setMessage("ఈ ఫోటో ఫోన్ " + where + " మీద వస్తుంది. దాని కాపీ Pictures/Jarvis/wallpaper లో ఉంటుంది.")
                .setPositiveButton("✅ మార్చు", (d, w) -> {
                    busy("🖼️ పెడుతున్నాను…");
                    work.execute(() -> {
                        String err = null;
                        Bitmap b = null;
                        try {
                            WallpaperManager wm = WallpaperManager.getInstance(this);
                            for (int f : new int[]{WallpaperManager.FLAG_SYSTEM, WallpaperManager.FLAG_LOCK}) if ((which & f) != 0) backup(wm, f);
                            b = renderWall();
                            wm.setBitmap(b, null, true, which);
                            try { StudioRender.save(this, StudioRender.jpeg(b, 94), "wallpaper_" + StudioRender.stamp() + ".jpg", "Jarvis/wallpaper"); } catch (Exception ignored) {}
                        } catch (Throwable e) { err = "వాల్‌పేపర్ పెట్టలేకపోయాను" + (e instanceof SecurityException ? " (అనుమతి లేదు)" : ""); }
                        finally { if (b != null) b.recycle(); }
                        final String fe = err;
                        ui.post(() -> { busy(null); if (fe != null) message("⚠️ " + fe); else { toast("✅ " + where + " మార్చాను"); if (!destroyed) show("wallpaper"); } });
                    });
                }).setNegativeButton("వద్దు", null).show();
    }

    /** The wallpaper there now, kept once (when Android lets Jarvis read it), so ↺ can put it back. */
    private void backup(WallpaperManager wm, int which) {
        File f = new File(getFilesDir(), "wall_before_" + which + ".png");
        if (f.isFile()) return; // (the first one he had before Jarvis changed it)
        try (ParcelFileDescriptor pfd = wm.getWallpaperFile(which)) {
            if (pfd == null) return;
            try (InputStream in = new FileInputStream(pfd.getFileDescriptor()); FileOutputStream o = new FileOutputStream(f)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            }
        } catch (Throwable e) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private void restoreWall() {
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setMessage("Jarvis మార్చక ముందు ఉన్న వాల్‌పేపర్ మళ్ళీ పెట్టనా?")
                .setPositiveButton("↺ పెట్టు", (d, w) -> work.execute(() -> {
                    String err = null;
                    try {
                        WallpaperManager wm = WallpaperManager.getInstance(this);
                        for (int f : new int[]{WallpaperManager.FLAG_SYSTEM, WallpaperManager.FLAG_LOCK}) {
                            File k = new File(getFilesDir(), "wall_before_" + f + ".png");
                            if (!k.isFile()) continue;
                            try (InputStream in = new FileInputStream(k)) { wm.setStream(in, null, true, f); }
                            //noinspection ResultOfMethodCallIgnored
                            k.delete();
                        }
                    } catch (Throwable e) { err = "పాతది పెట్టలేకపోయాను"; }
                    final String fe = err;
                    ui.post(() -> { if (fe != null) message("⚠️ " + fe); else { toast("↺ పాత వాల్‌పేపర్ పెట్టాను"); if (!destroyed) show("wallpaper"); } });
                })).setNegativeButton("వద్దు", null).show();
    }

    private void watchPhoto() {
        busy("⌚ తయారు చేస్తున్నాను…");
        work.execute(() -> {
            Uri u = null;
            Bitmap b = null;
            try {
                b = renderWall();
                u = StudioRender.save(this, StudioRender.jpeg(b, 95), "watch_" + StudioRender.stamp() + ".jpg", "Jarvis/wallpaper");
            } catch (Throwable ignored) {
            } finally { if (b != null) b.recycle(); }
            final Uri fu = u;
            ui.post(() -> {
                busy(null);
                if (fu == null) { message("⚠️ సేవ్ కాలేదు"); return; }
                wallSaved = fu;
                toast("💾 Pictures/Jarvis/wallpaper లో సేవ్ చేశాను");
                attach(fu);
                if (!destroyed) show("wallpaper");
            });
        });
    }

    /** Android's "set as" list for this picture (Samsung's wallpaper screen offers "Watch face" there). */
    private void attach(Uri u) {
        Intent i = new Intent(Intent.ACTION_ATTACH_DATA).setDataAndType(u, "image/jpeg").putExtra("mimeType", "image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(Intent.createChooser(i, "⌚ దీనిగా సెట్ చేయి")); } catch (Exception e) { message("గ్యాలరీ → ఆ ఫోటో → ⋮ → వాల్‌పేపర్‌గా సెట్ చేయి → Watch face."); }
    }

    /** The live preview: the same drawing as the real wallpaper; drag to move (fill), round for the watch. */
    private class WallView extends View {
        private float lx, ly;

        WallView(Context c) { super(c); }

        @Override protected void onDraw(Canvas c) {
            int W = getWidth(), H = getHeight();
            if (W <= 0 || H <= 0) return;
            if (wallFor.equals("watch")) {
                Path p = new Path();
                p.addCircle(W / 2f, H / 2f, Math.min(W, H) / 2f, Path.Direction.CW);
                c.save();
                c.clipPath(p);
                drawWall(c, W, H, wallPrev);
                c.restore();
            } else {
                Path p = new Path();
                p.addRoundRect(new RectF(0, 0, W, H), dp(14), dp(14), Path.Direction.CW);
                c.save();
                c.clipPath(p);
                drawWall(c, W, H, wallPrev);
                c.restore();
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            Bitmap s = wallPrev;
            if (!wallMode.equals("fill") || s == null) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lx = e.getX(); ly = e.getY();
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    int W = getWidth(), H = getHeight();
                    float[] r = ExtrasSense.cover(s.getWidth(), s.getHeight(), W, H, 0, 0);
                    float ex = (s.getWidth() - (r[2] - r[0])) / 2f, ey = (s.getHeight() - (r[3] - r[1])) / 2f;
                    float k = (r[2] - r[0]) / W; // photo pixels per view pixel
                    if (ex > 1) panX = ExtrasSense.clamp(panX - (e.getX() - lx) * k / ex);
                    if (ey > 1) panY = ExtrasSense.clamp(panY - (e.getY() - ly) * k / ey);
                    lx = e.getX(); ly = e.getY();
                    invalidate();
                    return true;
                }
                default:
                    return true;
            }
        }
    }
}
