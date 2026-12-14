package com.anil.jarvis;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 🎬 Jarvis వీడియో ఎడిటర్ (camera + studio build 9, 4 Dec 2026), on the phone, ₹0 (only the optional 🤖 title idea
 * costs, on his tap, cost first): photos and clips (up to 60) joined with our themes' transitions and slow zoom /
 * slide, Telugu title / captions / end card, the clips' sound and / or his song (lowered under clip sound), trim,
 * fixes (auto light, colour look, ✋ steadying, 📐 level horizon, 🌬️ wind filter, ✂️ shaky parts out), ▶️ a quick
 * preview, 💾 720p / 1080p MP4 to Movies/Jarvis, saved projects, 🗣️ his words, 🎞️ today's shots and a day's
 * highlights picked for him. His originals are never changed.
 */
public class MovieActivity extends Activity {
    static final String EXTRA_START = "start";
    private static final int REQ_NEW = 71, REQ_MORE = 72, REQ_MUSIC = 73, REQ_PERM = 74, REQ_AUTO_SONG = 75, REQ_STYLE = 76, REQ_LOC = 77;

    static void open(Context c, String start) {
        Intent i = new Intent(c, MovieActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (start != null) i.putExtra(EXTRA_START, start);
        c.startActivity(i);
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor(), thumbs = Executors.newSingleThreadExecutor();
    private Prefs p;
    private LinearLayout box, busyBox;
    private TextView busyView, micBtn;
    private View stopView;
    private volatile boolean stop;
    private boolean destroyed, resumed;
    private MovieSense.Project proj;
    private final Map<String, Bitmap> thumbCache = new HashMap<>();
    private Uri lastSaved;
    private String lastLine = "";
    private String pendingStart;
    private int dayBack;
    private WorkshopVoice ear;
    // 🪄 ఆటో వీడియో (14 Dec)
    private boolean inAuto;
    private final AutoVideo.Opts auto = new AutoVideo.Opts();
    private EditText autoBox;

    private int dp(float v) { return Ui.dp(this, v); }

    // ================================================================ life

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        p = new Prefs(this);
        getWindow().setStatusBarColor(Ui.INK);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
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
        back.setOnClickListener(v -> { if (proj != null) { proj = null; home(); } else if (inAuto) home(); else finish(); });
        top.addView(back);
        top.addView(Ui.text(this, "🎬 వీడియో ఎడిటర్", 17, Ui.TEXT), new LinearLayout.LayoutParams(0, -2, 1));
        micBtn = Ui.text(this, "🎙️", 20, Ui.TEXT);
        micBtn.setPadding(dp(12), 0, dp(10), 0);
        micBtn.setOnClickListener(v -> { if (ear != null) ear.tap(); });
        top.addView(micBtn);
        col.addView(top);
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
        ear = new WorkshopVoice(owner(), p);
        start(getIntent());
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); start(i); }

    private void start(Intent i) {
        String s = i.getStringExtra(EXTRA_START);
        i.removeExtra(EXTRA_START);
        if ("auto".equals(s)) autoScreen();
        else if (s != null && s.startsWith("auto:")) { auto.said = s.substring(5); autoScreen(); }
        else if (s != null && s.startsWith("project:")) { MovieSense.Project q = AutoVideo.load(this, s.substring(8)); if (q != null) openProject(q); else home(); }
        else if ("today".equals(s)) todayShots();
        else if ("highlights".equals(s)) highlightsAsk();
        else if ("new".equals(s)) { home(); pick(REQ_NEW, MovieSense.MAX_ITEMS); }
        else if (proj == null) home();
    }

    @Override protected void onResume() { super.onResume(); resumed = true; }

    @Override protected void onPause() { resumed = false; if (ear != null) ear.away(); super.onPause(); }

    @Override protected void onDestroy() {
        destroyed = true;
        stop = true;
        if (ear != null) ear.shutdown();
        work.shutdownNow();
        thumbs.shutdownNow();
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ================================================================ little helpers

    private void busy(String s, boolean canStop) {
        busyView.setText(s == null ? "" : s);
        stopView.setVisibility(canStop ? View.VISIBLE : View.GONE);
        busyBox.setVisibility(s == null ? View.GONE : View.VISIBLE);
    }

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

    private LinearLayout row(LinearLayout into) {
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.setHorizontalScrollBarEnabled(false);
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(4), 0, dp(4));
        h.addView(r);
        into.addView(h, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    private LinearLayout row() { return row(box); }

    private void add(LinearLayout r, View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(6);
        r.addView(v, lp);
    }

    private void note(String s) {
        TextView t = Ui.text(this, s, 12.5f, Ui.MUTED);
        t.setPadding(dp(2), dp(6), dp(2), dp(4));
        box.addView(t);
    }

    private void head(String s) {
        TextView t = Ui.text(this, s, 15, Ui.GOLD);
        t.setPadding(dp(2), dp(14), dp(2), dp(4));
        box.addView(t);
    }

    private TextView line(String s) {
        TextView t = Ui.text(this, s, 13.5f, Ui.TEXT);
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
            i = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                    .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"}).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, max > 1);
        }
        try { startActivityForResult(i, req); } catch (Exception e) { toast("ఫోటోలు ఎంచుకునే యాప్ తెరవలేకపోయాను"); }
    }

    // ================================================================ 📂 projects

    private File dir() {
        File d = new File(getFilesDir(), "movies");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    private void saveProject() {
        if (proj == null) return;
        if (proj.id.isEmpty()) proj.id = "m" + System.currentTimeMillis();
        if (proj.created == 0) proj.created = System.currentTimeMillis();
        File f = new File(dir(), proj.id + ".json"), tmp = new File(dir(), proj.id + ".json.part");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(MovieSense.pack(proj).toString().getBytes(StandardCharsets.UTF_8)); } catch (Exception e) { return; }
        //noinspection ResultOfMethodCallIgnored
        tmp.renameTo(f);
    }

    private List<MovieSense.Project> projects() {
        List<MovieSense.Project> out = new ArrayList<>();
        File[] fs = dir().listFiles((d, n) -> n.endsWith(".json"));
        if (fs == null) return out;
        java.util.Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (File f : fs) {
            try { out.add(MovieSense.unpack(new JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)))); } catch (Exception ignored) {}
        }
        return out;
    }

    private void home() {
        proj = null;
        inAuto = false;
        box.removeAllViews();
        add(row(), gold("🪄 ఒక్క మాటతో ఆటో వీడియో (Jarvis తనే ఎంచుకుని చేస్తుంది)", v -> autoScreen()));
        note("ఫోటోలు + వీడియోలు కలిపి ఒక వీడియో: మెత్తని మార్పులు, ఫోటోల మీద నెమ్మదిగా జూమ్, తెలుగు టైటిల్ / క్యాప్షన్లు, మీ పాట, ట్రిమ్, వీడియో సరిచేయడం. "
                + "అన్నీ ఫోన్‌లోనే, ఖర్చు లేదు. కొత్త వీడియో Movies/Jarvis లో; మీ అసలు ఫోటోలు / వీడియోలు మారవు.");
        add(row(), gold("➕ కొత్త వీడియో: ఫోటోలు / వీడియోలు ఎంచుకోండి (60 వరకు)", v -> pick(REQ_NEW, MovieSense.MAX_ITEMS)));
        LinearLayout r = row();
        add(r, chip("🎞️ ఇవాళ్టి షాట్లు కలుపు (Jarvis కెమెరా)", false, v -> todayShots()));
        add(r, chip("🌟 ఒక రోజు హైలైట్స్", false, v -> highlightsAsk()));
        List<MovieSense.Project> ps = projects();
        if (ps.isEmpty()) return;
        head("📂 సేవ్ చేసిన ప్రాజెక్టులు");
        for (MovieSense.Project q : ps) {
            LinearLayout pr = row();
            String name = q.title.isEmpty() ? "పేరు లేని వీడియో" : q.title;
            TextView t = Ui.text(this, "🎬 " + name + "\n" + q.items.size() + " · " + MovieSense.clock(MovieSense.totalMs(q, MovieSense.theme(q.theme))) + " · "
                    + new java.text.SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH).format(q.created), 13.5f, Ui.TEXT);
            t.setOnClickListener(v -> openProject(q));
            add(pr, t);
            add(pr, chip("✏️ తెరువు", false, v -> openProject(q)));
            add(pr, chip("🗑️", false, v -> new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setMessage("\"" + name + "\" ప్రాజెక్ట్ తీసేయాలా? (చేసిన వీడియోలు, మీ ఫోటోలు అలాగే ఉంటాయి)")
                    .setPositiveButton("తీసేయి", (d, w) -> { //noinspection ResultOfMethodCallIgnored
                        new File(dir(), q.id + ".json").delete(); home(); }).setNegativeButton("వద్దు", null).show()));
        }
    }

    private void openProject(MovieSense.Project q) {
        proj = q;
        lastSaved = null;
        editor();
    }

    // ================================================================ adding photos / clips

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;
        List<Uri> us = new ArrayList<>();
        ClipData cd = data.getClipData();
        if (cd != null) for (int i = 0; i < cd.getItemCount(); i++) us.add(cd.getItemAt(i).getUri());
        else if (data.getData() != null) us.add(data.getData());
        if (us.isEmpty()) return;
        for (Uri u : us) try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
        if (req == REQ_MUSIC) {
            if (proj == null) return;
            proj.music = us.get(0).toString();
            proj.musicName = displayName(us.get(0));
            saveProject();
            editor();
            return;
        }
        if (req == REQ_AUTO_SONG) { auto.music = us.get(0).toString(); auto.musicName = displayName(us.get(0)); redrawAuto(); return; }
        if (req == REQ_STYLE) { auto.styleUri = us.get(0).toString(); redrawAuto(); return; }
        if (req == REQ_NEW) { proj = new MovieSense.Project(); proj.theme = "plain"; }
        if (proj == null) return;
        addItems(us);
    }

    private String displayName(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {}
        return "పాట";
    }

    private void addItems(List<Uri> us) {
        busy("🎬 చూస్తున్నాను…", false);
        final MovieSense.Project target = proj;
        work.execute(() -> {
            int skipped = 0;
            List<MovieSense.Item> made = new ArrayList<>();
            for (Uri u : us) {
                if (target.items.size() + made.size() >= MovieSense.MAX_ITEMS) { skipped++; continue; }
                MovieSense.Item it = item(u);
                if (it == null) skipped++; else made.add(it);
            }
            final int sk = skipped;
            ui.post(() -> {
                busy(null, false);
                if (proj != target) return;
                proj.items.addAll(made);
                if (proj.items.isEmpty()) { proj = null; message("ఈ ఫోటోలు / వీడియోలు తెరవలేకపోయాను"); home(); return; }
                saveProject();
                if (sk > 0) toast(sk + " తెరవలేకపోయాను / 60 దాటాయి");
                editor();
            });
        });
    }

    /** A picked photo or clip with what the editor needs to know (null = unreadable). */
    private MovieSense.Item item(Uri u) {
        String type = null;
        try { type = getContentResolver().getType(u); } catch (Exception ignored) {}
        MovieSense.Item it = new MovieSense.Item();
        it.uri = u.toString();
        try {
            if (type != null && type.startsWith("video/")) {
                MediaMetadataRetriever r = new MediaMetadataRetriever();
                try {
                    r.setDataSource(this, u);
                    long d = Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                    String rw = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH), rh = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT),
                            rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
                    int w = Integer.parseInt(rw), h = Integer.parseInt(rh), ro = rot == null ? 0 : Integer.parseInt(rot);
                    it.wide = (ro % 180 == 0) == (w >= h);
                    it.kind = MovieSense.CLIP;
                    it.durMs = d;
                    it.inMs = 0;
                    it.outMs = Math.min(d, 60_000);
                } finally { try { r.release(); } catch (Exception ignored) {} }
            } else {
                int[] s = StudioRender.size(this, u);
                it.kind = MovieSense.PHOTO;
                it.wide = s[0] >= s[1];
            }
            it.takenAt = taken(u);
            return it;
        } catch (Exception e) { return null; }
    }

    private long taken(Uri u) {
        try (InputStream in = getContentResolver().openInputStream(u)) {
            if (in == null) return 0;
            android.media.ExifInterface x = new android.media.ExifInterface(in);
            int[] d = ExtrasSense.exifDate(x.getAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL));
            if (d == null) return 0;
            Calendar c = Calendar.getInstance();
            c.set(d[0], d[1], d[2], 12, 0, 0);
            return c.getTimeInMillis();
        } catch (Exception e) { return 0; }
    }

    // ================================================================ ✏️ the editor

    private void editor() {
        if (proj == null) { home(); return; }
        box.removeAllViews();
        MovieSense.Theme th = MovieSense.theme(proj.theme);
        LinearLayout t1 = row();
        add(t1, chip("✍️ టైటిల్: " + (proj.title.isEmpty() ? "(లేదు)" : proj.title), false, v -> ask("వీడియో టైటిల్ (మొదట్లో పెద్దగా)", proj.title, s -> { proj.title = s; changed(); })));
        add(t1, chip("🔚 చివర: " + (proj.end.isEmpty() ? "(లేదు)" : proj.end), false, v -> ask("చివర మాట (ఉదా: ధన్యవాదాలు 🙏)", proj.end, s -> { proj.end = s; changed(); })));
        add(t1, chip("🤖 AI టైటిల్ ఐడియా (ఖర్చుతో)", false, v -> aiTitle()));
        head("🎨 థీమ్");
        LinearLayout tr = row();
        for (MovieSense.Theme t : MovieSense.THEMES) add(tr, chip(t.name, t.id.equals(proj.theme), v -> { proj.theme = t.id; changed(); }));
        LinearLayout as = row();
        for (String[] a : MovieSense.ASPECTS) add(as, chip(a[1], a[0].equals(proj.aspect), v -> { proj.aspect = a[0]; changed(); }));
        head("🎞️ ఫోటోలు / క్లిప్‌లు (" + proj.items.size() + ") · ⏱️ " + MovieSense.clock(MovieSense.totalMs(proj, th)));
        note("నొక్కితే: ట్రిమ్, సెకన్లు, క్యాప్షన్, కదలిక, 📐 నేరుగా, ✋ కుదుపు, ముందు / వెనక్కి, 🗑️.");
        int side = (getResources().getDisplayMetrics().widthPixels - dp(28 + 24)) / 4;
        GridLayout g = new GridLayout(this);
        g.setColumnCount(4);
        for (int i = 0; i < proj.items.size(); i++) {
            final int k = i;
            MovieSense.Item it = proj.items.get(i);
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackground(Ui.round(this, Ui.PANEL2, Ui.LINE, 10));
            iv.setClipToOutline(true);
            thumb(it, iv);
            cell.addView(iv, new LinearLayout.LayoutParams(side, side));
            String[] icons = {" 📷 ", " 🎬 ", " 🗺️ ", " 📊 ", " 🔲 ", " 📸 "};
            String lab = (i + 1) + icons[Math.max(0, Math.min(icons.length - 1, it.kind))] + String.format(Locale.ROOT, "%.1f", MovieSense.itemMs(it, th) / 1000f)
                    + (it.caption.isEmpty() ? "" : " ✍️") + (it.steady ? " ✋" : "") + (it.horizon != 0 ? " 📐" : "") + (it.cine != null ? " 🌀" : "") + (it.depth ? " 🎞️" : "")
                    + (it.ramp.isEmpty() ? "" : " ⏩") + (it.subs.isEmpty() ? "" : " 💬");
            cell.addView(Ui.text(this, lab, 11, Ui.TEXT));
            cell.setOnClickListener(v -> itemDialog(k));
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.setMargins(0, 0, dp(6), dp(8));
            g.addView(cell, lp);
        }
        box.addView(g);
        add(row(), chip("➕ ఇంకా ఫోటోలు / వీడియోలు", false, v -> pick(REQ_MORE, MovieSense.MAX_ITEMS - proj.items.size())));
        head("🎵 శబ్దం");
        LinearLayout m1 = row();
        add(m1, chip(proj.music.isEmpty() ? "🎵 పాట / ఆడియో ఎంచుకో" : "🎵 " + proj.musicName, !proj.music.isEmpty(), v -> pickMusic()));
        if (!proj.music.isEmpty()) {
            add(m1, chip("✖️ పాట వద్దు", false, v -> { proj.music = ""; proj.musicName = ""; changed(); }));
            float[] vols = {0.4f, 0.7f, 1f};
            String[] vn = {"🔉 మెల్లగా", "🔊 మధ్యస్థం", "📢 పెద్దగా"};
            for (int i = 0; i < 3; i++) { float vv = vols[i]; add(m1, chip(vn[i], Math.abs(proj.musicVol - vv) < 0.05f, v -> { proj.musicVol = vv; changed(); })); }
        }
        LinearLayout m2 = row();
        add(m2, chip(proj.clipSound ? "🔊 క్లిప్‌ల శబ్దం: ఆన్" : "🔇 క్లిప్‌ల శబ్దం: ఆఫ్", proj.clipSound, v -> { proj.clipSound = !proj.clipSound; changed(); }));
        add(m2, chip("🌬️ గాలి శబ్దం తగ్గించు", proj.wind, v -> { proj.wind = !proj.wind; changed(); }));
        note("పాట మీ ఫోన్‌లో ఉన్నది మాత్రమే (మీరు ఎంచుకున్నది). క్లిప్‌లో మాటలు / శబ్దం ఉన్నప్పుడు పాట తనంతట తానే తగ్గుతుంది.");
        head("💡 రంగు / వెలుగు");
        LinearLayout c1 = row();
        add(c1, chip("💡 వెలుగు ఆటో", proj.autoLight, v -> { proj.autoLight = !proj.autoLight; changed(); }));
        for (int i = 0; i < MovieSense.LOOKS.length; i++) {
            final int k = i;
            add(c1, chip(i == 0 ? "🎨 థీమ్ లుక్" : MovieSense.LOOKS[i], proj.look == i, v -> { proj.look = k; changed(); }));
        }
        autoTools();
        head("💾 తయారు చేయి");
        LinearLayout q = row();
        add(q, chip("1080p", proj.quality >= 1080, v -> { proj.quality = 1080; changed(); }));
        add(q, chip("720p (చిన్న ఫైల్)", proj.quality < 1080, v -> { proj.quality = 720; changed(); }));
        LinearLayout go = row();
        add(go, chip("▶️ ముందుచూపు (చిన్నగా)", false, v -> make(true)));
        add(go, gold("💾 వీడియో సేవ్", v -> make(false)));
        note("🎙️ నొక్కి చెప్పొచ్చు: \"టైటిల్ మా ఇంటి పండుగ\", \"పాట తీసేయి\", \"మూడో క్లిప్ చిన్నది చేయి\", \"రీల్ లాగా\", \"థీమ్ పండుగ\", \"ముందుచూపు\", \"సేవ్\".");
        if (lastSaved != null) {
            head("✅ అయింది");
            line(lastLine);
            LinearLayout r = row();
            add(r, chip("▶️ చూడు", false, v -> {
                try { startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(lastSaved, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); }
                catch (Exception e) { toast("వీడియో చూపే యాప్ లేదు"); }
            }));
            add(r, chip("📤 పంపు", false, v -> StudioRender.share(this, lastSaved, "video/mp4")));
        }
    }

    private void changed() { saveProject(); lastSaved = null; editor(); }

    private void pickMusic() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE);
        try { startActivityForResult(i, REQ_MUSIC); } catch (Exception e) { toast("పాట ఎంచుకునే యాప్ తెరవలేకపోయాను"); }
    }

    private void thumb(MovieSense.Item it, ImageView iv) {
        String key = it.uri + "@" + (it.kind == MovieSense.CLIP ? it.inMs : 0);
        Bitmap c = thumbCache.get(key);
        if (c != null) { iv.setImageBitmap(c); return; }
        thumbs.execute(() -> {
            Bitmap b = null;
            try {
                if (it.kind == MovieSense.CLIP) {
                    MediaMetadataRetriever r = new MediaMetadataRetriever();
                    try {
                        r.setDataSource(this, Uri.parse(it.uri));
                        Bitmap f = r.getFrameAtTime(it.inMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                        if (f != null) { b = Bitmap.createScaledBitmap(f, 200, Math.max(1, 200 * f.getHeight() / Math.max(1, f.getWidth())), true); if (b != f) f.recycle(); }
                    } finally { try { r.release(); } catch (Exception ignored) {} }
                } else if (it.kind == MovieSense.PHOTO) b = StudioRender.decode(this, Uri.parse(it.uri), 60_000L);
                else if (it.kind == MovieSense.STOP && !it.parts.isEmpty()) b = StudioRender.decode(this, Uri.parse(it.parts.get(0)), 60_000L);
                else if (it.kind == MovieSense.GRID && !it.parts.isEmpty()) { String[] tl = MovieSense.tile(it.parts.get(0)); if (tl != null && "0".equals(tl[0])) b = StudioRender.decode(this, Uri.parse(tl[1]), 60_000L); }
            } catch (Throwable ignored) {}
            final Bitmap fb = b;
            ui.post(() -> { if (fb != null && !destroyed) { thumbCache.put(key, fb); iv.setImageBitmap(fb); } });
        });
    }

    // ---- one item

    private void itemDialog(int k) {
        if (proj == null || k >= proj.items.size()) return;
        MovieSense.Item it = proj.items.get(k);
        MovieSense.Theme th = MovieSense.theme(proj.theme);
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(18), dp(10), dp(18), dp(4));
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        thumb(it, iv);
        v.addView(iv, new LinearLayout.LayoutParams(-1, dp(140)));
        AlertDialog[] dlg = new AlertDialog[1];
        Runnable again = () -> { if (dlg[0] != null) dlg[0].dismiss(); changed(); itemDialog(k); };
        LinearLayout r0 = row(v);
        if (k > 0) add(r0, chip("⬅️ ముందుకి", false, x -> { MovieSense.Item a = proj.items.remove(k); proj.items.add(k - 1, a); if (dlg[0] != null) dlg[0].dismiss(); changed(); }));
        if (k < proj.items.size() - 1) add(r0, chip("➡️ వెనక్కి", false, x -> { MovieSense.Item a = proj.items.remove(k); proj.items.add(k + 1, a); if (dlg[0] != null) dlg[0].dismiss(); changed(); }));
        add(r0, chip("✍️ క్యాప్షన్" + (it.caption.isEmpty() ? "" : ": " + it.caption), !it.caption.isEmpty(), x -> ask("ఈ ఫోటో / క్లిప్ మీద మాట (కింద)", it.caption, s -> { it.caption = s; again.run(); })));
        if (it.kind == MovieSense.PHOTO) {
            v.addView(Ui.text(this, "⏱️ ఎన్ని సెకన్లు", 13.5f, Ui.GOLD));
            LinearLayout r1 = row(v);
            add(r1, chip("థీమ్ (" + th.photoSec + ")", it.photoSec <= 0, x -> { it.photoSec = 0; again.run(); }));
            for (float s : new float[]{1.5f, 2, 3, 4, 5, 6}) add(r1, chip(s + " సె", it.photoSec == s, x -> { it.photoSec = s; again.run(); }));
            v.addView(Ui.text(this, "🎥 కదలిక", 13.5f, Ui.GOLD));
            LinearLayout r2 = row(v);
            for (int m = 0; m < MovieSense.MOTIONS.length; m++) { final int mm = m; add(r2, chip(MovieSense.MOTIONS[m], it.motion == m, x -> { it.motion = mm; again.run(); })); }
            v.addView(Ui.text(this, "🎞️ 3D కదలిక (ఫోన్ డెప్త్ మోడల్)", 13.5f, Ui.GOLD));
            LinearLayout r5 = row(v);
            add(r5, chip(it.depth ? "🎞️ 3D: ఆన్" : "🎞️ 3D: ఆఫ్", it.depth, x -> {
                if (!it.depth && !DepthMap.ready(this)) { toast("డెప్త్ మోడల్ ఇంకా లేదు: 🎞️ 3D ఫోటో స్క్రీన్‌లో మీ OK తో డౌన్‌లోడ్ అవుతుంది"); return; }
                it.depth = !it.depth; again.run();
            }));
        } else if (it.kind != MovieSense.CLIP) {
            String[] what = {"", "", "🗺️ దారి మ్యాప్ కార్డ్", "📊 ప్రయాణం లెక్కల కార్డ్", "🔲 ఒకే తెరపై " + it.parts.size() + " షాట్లు", "📸 బర్స్ట్ ఫోటోలు స్టాప్-మోషన్‌గా (" + it.parts.size() + " ఫ్రేములు)"};
            v.addView(Ui.text(this, what[Math.min(what.length - 1, it.kind)], 13.5f, Ui.GOLD));
            if (it.kind != MovieSense.STOP) {
                LinearLayout r1 = row(v);
                add(r1, chip("మామూలు", it.photoSec <= 0, x -> { it.photoSec = 0; again.run(); }));
                for (float s : new float[]{2, 3, 4, 5, 6}) add(r1, chip(s + " సె", it.photoSec == s, x -> { it.photoSec = s; again.run(); }));
            }
        } else {
            v.addView(Ui.text(this, "✂️ ట్రిమ్: " + MovieSense.clock(it.inMs) + " నుంచి " + MovieSense.clock(it.outMs) + " వరకు (మొత్తం " + MovieSense.clock(it.durMs) + ")", 13.5f, Ui.GOLD));
            SeekBar a = new SeekBar(this), b = new SeekBar(this);
            int max = (int) Math.max(1, it.durMs / 100);
            a.setMax(max);
            b.setMax(max);
            a.setProgress((int) (it.inMs / 100));
            b.setProgress((int) (it.outMs / 100));
            TextView tl = Ui.text(this, "", 12.5f, Ui.MUTED);
            Runnable show = () -> tl.setText("మొదలు " + MovieSense.clock(a.getProgress() * 100L) + " · ముగింపు " + MovieSense.clock(b.getProgress() * 100L) + " · " + String.format(Locale.ROOT, "%.1f", (b.getProgress() - a.getProgress()) / 10f) + " సె");
            SeekBar.OnSeekBarChangeListener l = new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar s, int val, boolean user) {
                    if (s == a && a.getProgress() > b.getProgress() - 5) a.setProgress(Math.max(0, b.getProgress() - 5));
                    if (s == b && b.getProgress() < a.getProgress() + 5) b.setProgress(Math.min(max, a.getProgress() + 5));
                    show.run();
                }
                @Override public void onStartTrackingTouch(SeekBar s) {}
                @Override public void onStopTrackingTouch(SeekBar s) { it.inMs = a.getProgress() * 100L; it.outMs = b.getProgress() * 100L; saveProject(); }
            };
            a.setOnSeekBarChangeListener(l);
            b.setOnSeekBarChangeListener(l);
            show.run();
            v.addView(a);
            v.addView(b);
            v.addView(tl);
            LinearLayout r3 = row(v);
            add(r3, chip("✋ కుదుపు తగ్గించు", it.steady, x -> { it.steady = !it.steady; again.run(); }));
            add(r3, chip("✂️ కదిలిపోయిన భాగాలు తీసేయి", false, x -> { if (dlg[0] != null) dlg[0].dismiss(); shakyCut(k); }));
            if (!it.ramp.isEmpty()) add(r3, chip("⏩ స్లో మోషన్ తీసేయి", true, x -> { it.ramp.clear(); again.run(); }));
            if (!it.subs.isEmpty()) add(r3, chip("💬 సబ్‌టైటిల్స్ తీసేయి", true, x -> { it.subs.clear(); again.run(); }));
            v.addView(Ui.text(this, "🌀 సినిమాగ్రాఫ్: బొమ్మ ఆగి, ఒక భాగమే కదులుతుంది (ట్రైపాడ్ / కదలని క్లిప్‌కి బాగుంటుంది)", 13.5f, Ui.GOLD));
            LinearLayout r6 = row(v);
            String[] cn = {"⬆️ పై సగం", "⬇️ కింద సగం", "⏺️ మధ్యలో", "⬅️ ఎడమ సగం", "➡️ కుడి సగం"};
            float[][] cr = {{0, 0, 1, 0.5f}, {0, 0.5f, 1, 1}, {0.22f, 0.22f, 0.78f, 0.78f}, {0, 0, 0.5f, 1}, {0.5f, 0, 1, 1}};
            for (int ci = 0; ci < cn.length; ci++) { final float[] rr = cr[ci]; add(r6, chip(cn[ci], it.cine != null && java.util.Arrays.equals(it.cine, rr), x -> { it.cine = rr.clone(); again.run(); })); }
            if (it.cine != null) add(r6, chip("✖️ వద్దు", false, x -> { it.cine = null; again.run(); }));
        }
        LinearLayout r4 = new LinearLayout(this);
        if (it.kind <= MovieSense.CLIP) {
        v.addView(Ui.text(this, "📐 నేరుగా (హొరైజన్): " + String.format(Locale.ROOT, "%+.1f°", it.horizon), 13.5f, Ui.GOLD));
        r4 = row(v);
        add(r4, chip("↺ 1°", false, x -> { it.horizon = Math.min(12, it.horizon + 1); again.run(); })); // (the picture is turned by −horizon)
        add(r4, chip("↻ 1°", false, x -> { it.horizon = Math.max(-12, it.horizon - 1); again.run(); }));
        add(r4, chip("🤖 ఆటో", false, x -> { if (dlg[0] != null) dlg[0].dismiss(); autoLevel(k); }));
        if (it.horizon != 0) add(r4, chip("0°", false, x -> { it.horizon = 0; again.run(); }));
        }
        dlg[0] = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setView(v).setPositiveButton("సరే", (d, w) -> editor())
                .setNeutralButton("🗑️ తీసేయి", (d, w) -> { proj.items.remove(k); if (proj.items.isEmpty()) { saveProject(); home(); } else changed(); }).show();
    }

    /** 📐 the tilt read from the picture (a clip's middle frame). */
    private void autoLevel(int k) {
        MovieSense.Item it = proj.items.get(k);
        busy("📐 చూస్తున్నాను…", false);
        work.execute(() -> {
            float a = Float.NaN;
            try {
                Bitmap b;
                if (it.kind == MovieSense.CLIP) {
                    MediaMetadataRetriever r = new MediaMetadataRetriever();
                    try { r.setDataSource(this, Uri.parse(it.uri)); b = r.getFrameAtTime((it.inMs + it.outMs) / 2 * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC); }
                    finally { try { r.release(); } catch (Exception ignored) {} }
                } else b = StudioRender.decode(this, Uri.parse(it.uri), 120_000L);
                if (b != null) {
                    int w = 160, h = Math.max(16, Math.round(160f * b.getHeight() / b.getWidth()));
                    Bitmap s = Bitmap.createScaledBitmap(b, w, h, true);
                    int[] px = new int[w * h];
                    s.getPixels(px, 0, w, 0, 0, w, h);
                    float[] g = new float[w * h];
                    for (int i = 0; i < px.length; i++) { int c = px[i]; g[i] = ((c >> 16 & 255) * 77 + (c >> 8 & 255) * 150 + (c & 255) * 29) / 256f; }
                    a = MovieSense.horizon(g, w, h);
                }
            } catch (Throwable ignored) {}
            final float fa = a;
            ui.post(() -> {
                busy(null, false);
                if (Float.isNaN(fa)) { message("📐 ఈ బొమ్మలో స్పష్టమైన అడ్డ గీత (సముద్రం, నేల, గోడ) కనిపించలేదు: ↺ / ↻ తో మీరే సరిచేయండి."); itemDialog(k); return; }
                it.horizon = Math.round(fa * 2) / 2f;
                toast(Math.abs(fa) < 0.5f ? "📐 ఇప్పటికే నేరుగా ఉంది" : String.format(Locale.ROOT, "📐 %.1f° నేరుగా చేస్తాను", fa));
                changed();
                itemDialog(k);
            });
        });
    }

    /** ✂️ the shaky stretches found → the clip split into its good parts (he confirms). */
    private void shakyCut(int k) {
        MovieSense.Item it = proj.items.get(k);
        stop = false;
        busy("✂️ కుదుపు చూస్తున్నాను…", true);
        work.execute(() -> {
            String err = null;
            List<long[]> keep = null;
            try {
                Object[] m = ClipReader.moves(this, Uri.parse(it.uri), it.inMs * 1000, it.outMs * 1000, () -> stop);
                float[] dx = (float[]) m[1], dy = (float[]) m[2];
                float fps = (float) m[5];
                List<long[]> bad = MovieSense.shaky(MovieSense.jitter(dx, dy, Math.max(3, Math.round(fps / 3))), fps, 2.2f, 400);
                keep = MovieSense.keep(it.inMs, it.outMs, bad, 1200);
                if (bad.isEmpty()) err = "✅ ఈ క్లిప్‌లో పెద్ద కుదుపులు కనిపించలేదు.";
            } catch (Throwable e) { err = stop ? "✋ ఆపారు" : "ఈ క్లిప్ చదవలేకపోయాను"; }
            final String fe = err;
            final List<long[]> fk = keep;
            ui.post(() -> {
                busy(null, false);
                if (fe != null) { message(fe); return; }
                if (fk == null || fk.isEmpty()) { message("క్లిప్ మొత్తం కదిలిపోయింది: ఉంచడానికి మంచి భాగం లేదు."); return; }
                StringBuilder b = new StringBuilder("ఈ మంచి భాగాలు ఉంచి, కదిలిపోయినవి తీసేయనా?\n");
                for (long[] x : fk) b.append("\n✅ ").append(MovieSense.clock(x[0])).append(" – ").append(MovieSense.clock(x[1]));
                new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setMessage(b.toString())
                        .setPositiveButton("✂️ అలాగే చేయి", (d, w) -> {
                            int at = proj.items.indexOf(it);
                            if (at < 0) return;
                            proj.items.remove(at);
                            for (int j = 0; j < fk.size(); j++) {
                                MovieSense.Item c = new MovieSense.Item();
                                c.kind = MovieSense.CLIP; c.uri = it.uri; c.durMs = it.durMs; c.inMs = fk.get(j)[0]; c.outMs = fk.get(j)[1];
                                c.caption = j == 0 ? it.caption : ""; c.horizon = it.horizon; c.steady = it.steady; c.takenAt = it.takenAt; c.wide = it.wide;
                                proj.items.add(at + j, c);
                            }
                            changed();
                        }).setNegativeButton("వద్దు", null).show();
            });
        });
    }

    // ================================================================ ▶️ preview / 💾 save

    private void make(boolean preview) {
        if (proj == null || proj.items.isEmpty()) return;
        saveProject();
        stop = false;
        busy(preview ? "▶️ ముందుచూపు తయారు చేస్తున్నాను…" : "🎬 వీడియో తయారు చేస్తున్నాను…", true);
        final MovieSense.Project q = MovieSense.unpack(MovieSense.pack(proj)); // (a copy: he may keep editing)
        work.execute(() -> {
            String err = null;
            MovieMaker.Result r = null;
            try {
                r = MovieMaker.make(this, q, preview, new MovieMaker.Progress() {
                    @Override public void at(String text) { progress(text); }
                    @Override public boolean stop() { return stop; }
                });
            } catch (InterruptedException e) {
                err = "✋ ఆపారు";
            } catch (Throwable e) {
                err = e instanceof IllegalStateException && e.getMessage() != null ? e.getMessage() : e instanceof OutOfMemoryError ? "ఫోన్ మెమరీ సరిపోలేదు: తక్కువ ఫోటోలు / 720p తో ప్రయత్నించండి" : "వీడియో తయారు కాలేదు: స్క్రీన్‌షాట్ పంపండి";
            }
            final String fe = err;
            final MovieMaker.Result fr = r;
            ui.post(() -> {
                busy(null, false);
                if (fe != null) { message(fe); return; }
                if (destroyed) return;
                if (preview) { play(fr.file); return; }
                lastSaved = fr.uri;
                lastLine = "🎬 " + MovieSense.clock(fr.ms) + " · " + fr.w + "×" + fr.h + " · Movies/Jarvis";
                toast("✅ వీడియో సేవ్ అయింది: Movies/Jarvis");
                editor();
            });
        });
    }

    private void play(File f) {
        if (f == null || !f.isFile()) return;
        VideoView vv = new VideoView(this);
        FrameLayout fl = new FrameLayout(this);
        fl.setPadding(dp(8), dp(8), dp(8), dp(8));
        fl.addView(vv, new FrameLayout.LayoutParams(-1, dp(360), Gravity.CENTER));
        vv.setVideoPath(f.getAbsolutePath());
        vv.setOnPreparedListener(mp -> vv.start());
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("▶️ ముందుచూపు (చిన్నగా)").setView(fl)
                .setPositiveButton("✕", (d, w) -> vv.stopPlayback()).setNeutralButton("🔁 మళ్ళీ", null).setOnDismissListener(d -> vv.stopPlayback()).show()
                .getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(x -> { vv.seekTo(0); vv.start(); });
    }

    // ================================================================ 🪄 ఆటో వీడియో (14 Dec): his one sentence → a video made in the background

    private void redrawAuto() {
        if (autoBox != null) auto.said = autoBox.getText().toString();
        if (inAuto) autoScreen();
    }

    private void autoScreen() {
        proj = null;
        inAuto = true;
        box.removeAllViews();
        head("🪄 ఒక్క మాటతో వీడియో");
        note("ఏ రోజు / ఏ ట్రిప్ / ఎవరితో చెప్పండి (లేదా 🎙️ నొక్కి చెప్పండి). Jarvis ఫోటోలు, వీడియోలు తనే ఎంచుకుని (మసకవి, ఒకేలాంటివి, కుదుపులవి వదిలేసి), "
                + "పొడవు వీడియోల్లో మంచి క్షణం తీసి, పాట బీట్ మీద కట్ చేసి, తెలుగు టైటిల్‌తో బ్యాక్‌గ్రౌండ్‌లో చేస్తుంది. అయ్యాక నోటిఫికేషన్: ▶️ చూడు / 📤 పంపు / ✏️ ఎడిట్. "
                + "అన్నీ ఫోన్‌లోనే, ₹0. మీ అసలు ఫోటోలు / వీడియోలు మారవు.");
        autoBox = new EditText(this);
        autoBox.setText(auto.said);
        autoBox.setHint("ఉదా: నిన్నటి శ్రీశైలం ట్రిప్ వీడియో చేయి");
        autoBox.setTextColor(Ui.TEXT);
        autoBox.setHintTextColor(Ui.MUTED);
        autoBox.setBackground(Ui.round(this, Ui.PANEL2, Ui.LINE2, 12));
        autoBox.setPadding(dp(12), dp(10), dp(12), dp(10));
        box.addView(autoBox, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout ex = row();
        for (String e : new String[]{"ఇవాళ్టి వీడియో", "నిన్నటి ట్రిప్ వీడియో", "ఈ నెల రీక్యాప్", "ఇవాళ్టి స్టేటస్ వీడియో", "పోయిన సంవత్సరం రీక్యాప్"})
            add(ex, chip(e, false, v -> { autoBox.setText(e); autoBox.setSelection(e.length()); }));
        List<People.Person> ps = People.all(this);
        if (!ps.isEmpty()) {
            LinearLayout pr = row();
            for (int i = 0; i < Math.min(5, ps.size()); i++) { String n = ps.get(i).name; add(pr, chip("👤 " + n + " వీడియో", false, v -> autoBox.setText(n + " వీడియో"))); }
        }
        head("🎬 స్టైల్ (మన సొంత టెంప్లేట్లు)");
        LinearLayout tr = row();
        add(tr, chip("🤖 Jarvis ఎంచుకుంటుంది", auto.template.isEmpty(), v -> { auto.template = ""; redrawAuto(); }));
        for (AutoSense.Template t : AutoSense.TEMPLATES) add(tr, chip(t.name, t.id.equals(auto.template), v -> { auto.template = t.id; redrawAuto(); }));
        head("⏱️ నిడివి · 📐 ఆకారం");
        LinearLayout lr = row();
        long[] lens = {0, 30_000, 60_000, 180_000};
        String[] ln = {"మాట బట్టి", "📱 స్టేటస్ 30 సె", "1 నిమిషం", "3 నిమిషాలు"};
        for (int i = 0; i < lens.length; i++) { long L = lens[i]; add(lr, chip(ln[i], auto.targetMs == L, v -> { auto.targetMs = L; redrawAuto(); })); }
        LinearLayout sr = row();
        String[] sn = {"మాట బట్టి", "🖥️ 16:9", "📱 రీల్ 9:16 (మనిషి ఫ్రేమ్‌లో)"};
        for (int i = 0; i < 3; i++) { int R = i - 1; add(sr, chip(sn[i], auto.reel == R, v -> { auto.reel = R; redrawAuto(); })); }
        head("🎵 పాట");
        LinearLayout mr = row();
        add(mr, chip(auto.music.isEmpty() ? "🎵 మీ పాట ఎంచుకో (ఫోన్‌లో ఉన్నది)" : "🎵 " + auto.musicName, !auto.music.isEmpty(), v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE);
            try { startActivityForResult(i, REQ_AUTO_SONG); } catch (Exception e) { toast("పాట ఎంచుకునే యాప్ తెరవలేకపోయాను"); }
        }));
        if (!auto.music.isEmpty()) add(mr, chip("✖️ పాట వద్దు", false, v -> { auto.music = ""; auto.musicName = ""; redrawAuto(); }));
        else {
            LinearLayout gr = row();
            add(gr, chip("🎼 Jarvis మ్యూజిక్: స్టైల్ బట్టి", auto.mood.isEmpty(), v -> { auto.mood = ""; redrawAuto(); }));
            for (String[] m : AutoSense.MOODS) add(gr, chip(m[1], m[0].equals(auto.mood), v -> { auto.mood = m[0]; redrawAuto(); }));
            note("పాట ఎంచుకోకపోతే Jarvis ఫోన్‌లోనే సాదా మ్యూజిక్ తయారు చేస్తుంది (మన సొంతది, ₹0).");
        }
        head("➕ ఇంకా");
        LinearLayout o1 = row();
        add(o1, chip("🎙️ Jarvis కథనం" + (auto.narrate ? ": ఆన్" : ""), auto.narrate, v -> { auto.narrate = !auto.narrate; redrawAuto(); }));
        add(o1, chip("🙈 తెలియని ముఖాలు బ్లర్", auto.privacy, v -> { auto.privacy = !auto.privacy; redrawAuto(); }));
        add(o1, chip("📦 పూర్తి ప్యాక్", auto.pack, v -> { auto.pack = !auto.pack; redrawAuto(); }));
        if (auto.narrate) {
            LinearLayout o2 = row();
            add(o2, chip("📱 ఫోన్ గొంతు (₹0)", !auto.narrCloud, v -> { auto.narrCloud = false; redrawAuto(); }));
            add(o2, chip("☁️ మీ Jarvis గొంతు (సుమారు " + PhotoAiJobs.rupees(AutoVideo.narrRupees(p, 300)) + ")", auto.narrCloud, v -> { auto.narrCloud = true; redrawAuto(); }));
        }
        if (auto.pack) note("📦 వీడియో + బెస్ట్ 30 ఫోటోలు ఒకే లుక్‌లో ఎడిట్ (Pictures/Jarvis/pack) + 📒 ఆల్బమ్ PDF + 🖼️ కొలాజ్. అసలు ఫోటోలు మారవు.");
        LinearLayout o3 = row();
        add(o3, chip(auto.styleUri.isEmpty() ? "🎬 ఈ వీడియో స్టైల్‌లో (కట్‌ల వేగం మాత్రమే)" : "🎬 స్టైల్ వీడియో ఎంచుకున్నారు", !auto.styleUri.isEmpty(), v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("video/*").addCategory(Intent.CATEGORY_OPENABLE);
            try { startActivityForResult(i, REQ_STYLE); } catch (Exception e) { toast("వీడియో ఎంచుకునే యాప్ తెరవలేకపోయాను"); }
        }));
        if (!auto.styleUri.isEmpty()) add(o3, chip("✖️ వద్దు", false, v -> { auto.styleUri = ""; redrawAuto(); }));
        if (Build.VERSION.SDK_INT >= 29 && checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) != PackageManager.PERMISSION_GRANTED)
            add(row(), chip("📍 ఫోటోల లొకేషన్ అనుమతి (ఊరి పేరుతో వెతకడానికి)", false, v -> requestPermissions(new String[]{Manifest.permission.ACCESS_MEDIA_LOCATION}, REQ_LOC)));
        LinearLayout go = row();
        add(go, gold(AutoVideoService.running ? "⏳ ఒక వీడియో తయారవుతోంది (నోటిఫికేషన్ చూడండి)" : "🪄 వీడియో చేయి (బ్యాక్‌గ్రౌండ్‌లో)", v -> autoGo()));
        head("📤 వేరే వీడియో ఎడిటర్ యాప్‌లతో");
        LinearLayout ho = row();
        add(ho, chip("📤 A: ఎంచుకుని వేరే ఎడిటర్‌లో తెరువు", false, v -> autoHandoff()));
        add(ho, chip("📦 B: ఎడిట్ కిట్ (ఏ ఎడిటర్‌కైనా)", false, v -> autoKit()));
        add(ho, chip(auto.kitVideo ? "🎞️ కిట్‌తో Jarvis వీడియో కూడా: ఆన్" : "🎞️ కిట్‌తో Jarvis వీడియో: ఆఫ్", auto.kitVideo, v -> { auto.kitVideo = !auto.kitVideo; redrawAuto(); }));
        note("A: పైన మీ మాట బట్టి మంచి ఫోటోలు / వీడియోలు ఎంచుకుని (మసకవి, ఒకేలాంటివి వదిలేసి), మీరు ఎంచుకున్న ఎడిటర్ యాప్‌ని (CapCut, VN, InShot…) వాటితో తెరుస్తుంది. "
                + "B: Download/Jarvis/kit లో ఒక ఫోల్డర్: క్లిప్‌లు మంచి క్షణానికి కట్ చేసి (క్వాలిటీ తగ్గకుండా) 01, 02… వరుసగా, ఫోటోలు, మ్యాప్ / లెక్కల కార్డులు, తెలుగు స్టిక్కర్లు, పాట, README.");
        boolean dr = OtherEditors.driveOn(this);
        add(row(), chip(dr ? "🤖 C: ఆ యాప్‌లో Jarvis దిగుమతి బటన్లు నొక్కడం: ఆన్" : "🤖 C: ఆ యాప్‌లో Jarvis బటన్లు నొక్కడం: ఆఫ్", dr, v -> { OtherEditors.setDrive(this, !dr); redrawAuto(); }));
        note("C ఆన్ చేస్తే: A / B తో ఆ యాప్ తెరిచాక Jarvis \"Next / Import / Add / Done\" లాంటి బటన్లు మాత్రమే (4 వరకు) నొక్కి కొత్త ప్రాజెక్ట్ వరకు తీసుకెళ్తుంది. "
                + "డబ్బు / Pro / లాగిన్ / షేర్ / పోస్ట్ / సేవ్ / ఎగుమతి / డిలీట్ బటన్లు ఎప్పుడూ నొక్కదు. మీరు ఆ యాప్ వదిలితే ఆగిపోతుంది. ఆ యాప్ అప్‌డేట్ అయితే పని చేయకపోవచ్చు.");
        if (dr && !JarvisAccessibility.enabled())
            add(row(), chip("⚙️ Jarvis స్క్రీన్ సర్వీస్ (Accessibility) ఆన్ చేయండి", false, v -> {
                try { startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)); } catch (Exception e) { toast("Settings తెరవలేకపోయాను"); }
            }));
        Uri last = AutoVideoService.lastVideo(this);
        if (last != null) {
            LinearLayout lv = row();
            add(lv, chip("▶️ చివరి ఆటో వీడియో", false, v -> {
                try { startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(last, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); }
                catch (Exception e) { toast("వీడియో దొరకలేదు / చూపే యాప్ లేదు"); }
            }));
            String lp = AutoVideo.sp(this).getString("last_project", "");
            if (!lp.isEmpty()) add(lv, chip("✏️ దాన్ని ఎడిట్ చేయి", false, v -> { MovieSense.Project q = AutoVideo.load(this, lp); if (q != null) { inAuto = false; openProject(q); } else toast("ప్రాజెక్ట్ దొరకలేదు"); }));
        }
        head("🔔 ఒక్కసారి అడగడం");
        boolean ask = AutoAsk.on(this);
        add(row(), chip(ask ? "🔔 ట్రిప్ / పండుగ తర్వాత \"వీడియో చేయాలా?\" అడుగు: ఆన్" : "🔕 ట్రిప్ / పండుగ తర్వాత అడగడం: ఆఫ్", ask, v -> { AutoAsk.set(this, !ask); redrawAuto(); }));
        note("ఆ రోజువే (ట్రిప్ అయ్యాక / పండుగ సాయంత్రం), ఒక్కసారే. పాత జ్ఞాపకాలు ఎప్పుడూ చూపించదు. రాత్రి / కాల్‌లో / విశ్రాంతిలో అడగదు.");
    }

    private void autoGo() {
        if (autoBox != null) auto.said = autoBox.getText().toString().trim();
        if (auto.said.isEmpty()) auto.said = "ఇవాళ్టి వీడియో";
        if (!mediaAllowed()) { askMedia("auto"); return; }
        if (AutoVideoService.start(this, auto)) toast("🪄 బ్యాక్‌గ్రౌండ్‌లో చేస్తున్నాను: ఫోన్ లాక్ చేసినా పర్లేదు. అయ్యాక నోటిఫికేషన్ వస్తుంది.");
        else message("ఇప్పటికే ఒక వీడియో తయారవుతోంది: అది అయ్యాక మళ్ళీ అడగండి.");
        ui.postDelayed(this::redrawAuto, 600);
    }

    /** Work off the main thread, then the editor again (toast: what it says). */
    private void bg(String msg, java.util.function.Supplier<String> job) {
        busy(msg, false);
        work.execute(() -> {
            String said;
            try { said = job.get(); } catch (Throwable e) { said = "⚠️ " + (e instanceof Exception ? PhotoAi.why((Exception) e) : "ఫోన్ మెమరీ సరిపోలేదు"); }
            final String fs = said;
            ui.post(() -> { busy(null, false); if (proj != null) changed(); if (fs != null && !fs.isEmpty()) toast(fs); });
        });
    }

    /** The editor's 🪄 section: templates, the auto touches, cards, narration, ✍️ subtitles, 🤖 director, 🗣️ edits in words. */
    private void autoTools() {
        head("🪄 ఆటో మెరుగులు");
        LinearLayout a1 = row();
        for (AutoSense.Template t : AutoSense.TEMPLATES) add(a1, chip(t.name, t.id.equals(proj.template), v -> bg("🎬 స్టైల్ మారుస్తున్నాను…", () -> { AutoVideo.applyTemplate(this, proj, t); return "🎬 " + t.name; })));
        LinearLayout a2 = row();
        add(a2, chip("🥁 బీట్ మీద కట్‌లు", proj.cuts, v -> {
            if (proj.cuts) { proj.cuts = false; changed(); return; }
            bg("🥁 పాట బీట్ వింటున్నాను…", () -> { List<String> d = AutoVideo.talk(this, proj, java.util.Collections.singletonList(new String[]{"beat", "on"})); return String.join("\n", d); });
        }));
        add(a2, chip("🎨 అన్నీ ఒకే లుక్", proj.match, v -> { proj.match = !proj.match; changed(); }));
        add(a2, chip("🔤 అక్షరాలు బీట్ మీద", proj.kinetic, v -> { proj.kinetic = !proj.kinetic; changed(); }));
        add(a2, chip("🙈 తెలియని ముఖాలు బ్లర్", proj.privacy, v -> { proj.privacy = !proj.privacy; changed(); }));
        if ("9:16".equals(proj.aspect)) add(a2, chip("📱 మనిషిని ఫ్రేమ్‌లో ఉంచు", proj.follow, v -> { proj.follow = !proj.follow; changed(); }));
        add(a2, chip("🎞️ సినిమా పట్టీలు", proj.letterbox, v -> { proj.letterbox = !proj.letterbox; changed(); }));
        if (!proj.trip.isEmpty()) add(a2, chip("🏍️ వేగం డాష్", proj.dash, v -> { proj.dash = !proj.dash; changed(); }));
        if (proj.music.isEmpty()) {
            LinearLayout a3 = row();
            add(a3, chip("🎼 Jarvis మ్యూజిక్ వద్దు", proj.gen.isEmpty(), v -> { proj.gen = ""; changed(); }));
            for (String[] m : AutoSense.MOODS) add(a3, chip(m[1], m[0].equals(proj.gen), v -> { proj.gen = m[0]; if (proj.cuts) proj.beats = new long[0]; changed(); }));
        }
        LinearLayout a4 = row();
        String[][] adds = {{"map", "🗺️ దారి మ్యాప్"}, {"stats", "📊 లెక్కల కార్డ్"}, {"grid", "🔲 3 ఫోటోలు ఒకే తెరపై"}, {"ramp", "⏩ స్లో మోషన్"}, {"depth", "🎞️ 3D ఫోటోలు"}};
        for (String[] a : adds) add(a4, chip(a[1], false, v -> bg("🪄 చేస్తున్నాను…", () -> String.join("\n", AutoVideo.talk(this, proj, java.util.Collections.singletonList(new String[]{a[0], "on"}))))));
        LinearLayout a5 = row();
        add(a5, chip(proj.narr.isEmpty() ? "🎙️ Jarvis కథనం (₹0)" : "🎙️ కథనం ఉంది: మార్చు", !proj.narr.isEmpty(), v -> narrateAsk(AutoVideo.narrationFor(this, proj))));
        add(a5, chip("🤖 AI తో కథనం రాయించు (ఖర్చుతో)", false, v -> aiNarrationAsk()));
        if (!proj.narr.isEmpty()) add(a5, chip("✖️ కథనం తీసేయి", false, v -> { proj.narr = ""; proj.narrText = ""; changed(); }));
        LinearLayout a6 = row();
        add(a6, chip("✍️ తెలుగు సబ్‌టైటిల్స్ (ఖర్చుతో)", false, v -> subtitlesAsk()));
        add(a6, chip("🤖 AI డైరెక్టర్ (ఖర్చుతో)", false, v -> directorAsk()));
        LinearLayout a8 = row();
        add(a8, chip("📤 వేరే ఎడిటర్‌లో తెరువు", false, v -> handoffNow()));
        add(a8, chip("📦 ఎడిట్ కిట్ చేయి", false, v -> kitNow()));
        add(row(), chip("🗣️ మాటలతో ఎడిట్", false, v -> ask("ఏమి మార్చాలి? (ఉదా: మధ్యలో బోర్ కొడుతోంది / పాట మెల్లగా / 30 సెకన్లు చేయి)", "", this::talkEdit)));
        note("🗣️ ఉదా: \"మధ్యలో బోర్ కొడుతోంది\", \"పాట మెల్లగా\", \"స్టేటస్ కి చేయి\", \"స్లో మోషన్ పెట్టు\", \"రంగులు ఒకేలా\". ఫోన్‌కి అర్థం కాకపోతే మీ Jarvis మెదడుని అడుగుతాను (ఖర్చు ముందే చెప్పి).");
    }

    /** 📤 Which editor app (only the ones on his phone). */
    private void pickEditor(java.util.function.Consumer<OtherEditors.Editor> then) {
        List<OtherEditors.Editor> eds = OtherEditors.list(this);
        if (eds.isEmpty()) { message("ఫోన్‌లో వీడియో ఎడిటర్ యాప్ ఏదీ కనిపించలేదు (CapCut, VN, InShot, KineMaster…). Play Store నుంచి మీరే వేసుకోవచ్చు: Jarvis యాప్‌లు వేయదు."); return; }
        String[] names = new String[eds.size()];
        for (int i = 0; i < names.length; i++) names[i] = eds.get(i).label + (eds.get(i).activity.isEmpty() ? " (యాప్ మాత్రమే తెరుస్తుంది)" : "");
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("📤 ఏ ఎడిటర్?").setItems(names, (d, i) -> then.accept(eds.get(i))).show();
    }

    /** 📤 A from the 🪄 screen: Jarvis picks in the background; the note opens the editor. */
    private void autoHandoff() {
        if (autoBox != null) auto.said = autoBox.getText().toString().trim();
        if (auto.said.isEmpty()) auto.said = "ఇవాళ్టి వీడియో";
        if (!mediaAllowed()) { askMedia("auto"); return; }
        pickEditor(e -> {
            AutoVideo.Opts o = AutoVideo.Opts.unpack(auto.pack().toString());
            o.mode = "handoff";
            o.editor = e.pkg;
            if (AutoVideoService.start(this, o)) toast("📤 ఎంచుకుంటున్నాను: అయ్యాక నోటిఫికేషన్ నొక్కితే " + e.label + " తెరుచుకుంటుంది");
            else message("ఇప్పటికే ఒక పని జరుగుతోంది: అది అయ్యాక మళ్ళీ అడగండి.");
        });
    }

    /** 📦 B from the 🪄 screen (with Jarvis's own video too when that chip is on). */
    private void autoKit() {
        if (autoBox != null) auto.said = autoBox.getText().toString().trim();
        if (auto.said.isEmpty()) auto.said = "ఇవాళ్టి వీడియో";
        if (!mediaAllowed()) { askMedia("auto"); return; }
        AutoVideo.Opts o = AutoVideo.Opts.unpack(auto.pack().toString());
        o.mode = "kit";
        if (AutoVideoService.start(this, o)) toast("📦 కిట్ బ్యాక్‌గ్రౌండ్‌లో తయారవుతోంది: అయ్యాక నోటిఫికేషన్ వస్తుంది");
        else message("ఇప్పటికే ఒక పని జరుగుతోంది: అది అయ్యాక మళ్ళీ అడగండి.");
    }

    /** 📤 A from the editor: this project's photos / clips, in order, into the editor he picks (now). */
    private void handoffNow() {
        if (proj == null) return;
        List<Uri> us = new ArrayList<>();
        List<String> ms = new ArrayList<>();
        for (MovieSense.Item it : proj.items) {
            List<String> srcs = new ArrayList<>();
            if (it.kind == MovieSense.PHOTO || it.kind == MovieSense.CLIP) srcs.add(it.uri);
            else if (it.kind == MovieSense.STOP) srcs.addAll(it.parts);
            else if (it.kind == MovieSense.GRID) for (String t : it.parts) { String[] tl = MovieSense.tile(t); if (tl != null) srcs.add(tl[1]); }
            for (String src : srcs) {
                Uri u = Uri.parse(src);
                String m = null;
                try { m = getContentResolver().getType(u); } catch (Exception ignored) {}
                us.add(u);
                ms.add(m != null ? m : it.kind == MovieSense.CLIP ? "video/mp4" : "image/jpeg");
            }
        }
        if (us.isEmpty()) { message("ఇవ్వడానికి ఫోటోలు / వీడియోలు లేవు (కార్డులు మాత్రమే ఉన్నాయి)."); return; }
        pickEditor(e -> toast(OtherEditors.open(this, e, us, ms)));
    }

    /** 📦 B from the editor: this project as a kit, in the background. */
    private void kitNow() {
        if (proj == null) return;
        saveProject();
        AutoVideo.Opts o = new AutoVideo.Opts();
        o.mode = "kit";
        o.project = proj.id;
        if (AutoVideoService.start(this, o)) toast("📦 కిట్ బ్యాక్‌గ్రౌండ్‌లో తయారవుతోంది: అయ్యాక నోటిఫికేషన్ వస్తుంది");
        else message("ఇప్పటికే ఒక పని జరుగుతోంది: అది అయ్యాక మళ్ళీ అడగండి.");
    }

    /** 🗣️ His words → edits (₹0), else his brain (cost first), then "ఇలా మార్చాలా?". */
    private void talkEdit(String said) {
        if (proj == null || said == null || said.trim().isEmpty()) return;
        List<String[]> e = AutoSense.talk(said);
        if (!e.isEmpty()) { bg("🗣️ మారుస్తున్నాను…", () -> String.join("\n", AutoVideo.talk(this, proj, e))); return; }
        String over = Workshop.overLimit(this, p);
        if (over != null) { message(over); return; }
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("🗣️ మీ Jarvis మెదడుని అడగాలా?")
                .setMessage("\"" + said + "\" ఫోన్‌కి అర్థం కాలేదు. మీ మాట మాత్రమే మీ మెదడు (" + p.model() + ") కి వెళ్తుంది; అది ఏమి మార్చాలో చెబుతుంది, మీరు OK అంటేనే మారుస్తాను.\nఖర్చు: సుమారు "
                        + PhotoAiJobs.rupees(AutoVideo.brainRupees(p)) + "\n" + Workshop.spendLine(this, p))
                .setPositiveButton("▶️ అడుగు", (d, w) -> {
                    busy("🤖 ఆలోచిస్తోంది…", false);
                    work.execute(() -> {
                        List<String[]> got = null;
                        String err = null;
                        try { got = AutoVideo.brainEdits(p, said); Workshop.spendStudio(this, AutoVideo.brainRupees(p), true); } catch (Exception x) { err = PhotoAi.why(x); }
                        final List<String[]> fg = got;
                        final String fe = err;
                        ui.post(() -> {
                            busy(null, false);
                            if (fe != null) { message("🤖 జవాబు రాలేదు: " + fe); return; }
                            if (fg == null || fg.isEmpty()) { message("🤖 దీనికి సరిపోయే మార్పు లేదు. ఒక్కొక్కటిగా చెప్పండి (ఉదా: \"పాట మెల్లగా\")."); return; }
                            StringBuilder sb = new StringBuilder();
                            for (String[] x : fg) sb.append("• ").append(AutoVideo.editLabel(x)).append('\n');
                            new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("ఇలా మార్చాలా?").setMessage(sb.toString().trim())
                                    .setPositiveButton("✅ మార్చు", (d2, w2) -> bg("🗣️ మారుస్తున్నాను…", () -> String.join("\n", AutoVideo.talk(this, proj, fg))))
                                    .setNegativeButton("వద్దు", null).show();
                        });
                    });
                }).setNegativeButton("వద్దు", null).show();
    }

    /** 🎙️ The narration's words (he can change them), then the voice: the phone's (₹0) or his voice company's (cost said). */
    private void narrateAsk(String text) {
        if (proj == null) return;
        ask("🎙️ కథనం మాటలు (మార్చుకోవచ్చు)", proj.narrText.isEmpty() ? text : proj.narrText, words -> {
            if (words.isEmpty()) return;
            String[] opts = {"📱 ఫోన్ గొంతు (₹0)", "☁️ మీ Jarvis గొంతు (సుమారు " + PhotoAiJobs.rupees(AutoVideo.narrRupees(p, words.length())) + ")"};
            new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("🎙️ ఏ గొంతు?").setItems(opts, (d, i) -> {
                boolean cloud = i == 1;
                bg("🎙️ కథనం గొంతు తయారు చేస్తున్నాను…", () -> {
                    try {
                        java.io.File f = AutoVideo.voice(this, p, words, cloud, proj.id.isEmpty() ? "m" + System.currentTimeMillis() : proj.id);
                        proj.narr = f.getAbsolutePath();
                        proj.narrText = words;
                        if (cloud) Workshop.spendStudio(this, AutoVideo.narrRupees(p, words.length()), true);
                        return "🎙️ కథనం కలిపాను: ▶️ ముందుచూపులో వినండి";
                    } catch (Exception e) { return "🎙️ గొంతు రాలేదు: " + PhotoAi.why(e); }
                });
            }).show();
        });
    }

    private void aiNarrationAsk() {
        if (proj == null) return;
        String over = Workshop.overLimit(this, p);
        if (over != null) { message(over); return; }
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("🤖 AI తో కథనం?")
                .setMessage("టైటిల్, తేదీలు, క్యాప్షన్లు, ట్రిప్ లెక్కలు మాత్రమే మీ Jarvis మెదడు (" + p.model() + ") కి వెళ్తాయి (ఫోటోలు వెళ్ళవు). అది తెలుగులో కథనం రాస్తుంది; మీరు మార్చుకోవచ్చు.\nఖర్చు: సుమారు "
                        + PhotoAiJobs.rupees(AutoVideo.brainRupees(p)) + "\n" + Workshop.spendLine(this, p))
                .setPositiveButton("▶️ రాయించు", (d, w) -> {
                    busy("🤖 రాస్తోంది…", false);
                    work.execute(() -> {
                        String t = null, err = null;
                        try { t = AutoVideo.aiNarration(this, p, proj); Workshop.spendStudio(this, AutoVideo.brainRupees(p), true); } catch (Exception e) { err = PhotoAi.why(e); }
                        final String ft = t, fe = err;
                        ui.post(() -> { busy(null, false); if (fe != null) message("🤖 జవాబు రాలేదు: " + fe); else { proj.narrText = ""; narrateAsk(ft); } });
                    });
                }).setNegativeButton("వద్దు", null).show();
    }

    /** ✍️ Subtitles from the clips' speech, by his ears company (cost first). */
    private void subtitlesAsk() {
        if (proj == null) return;
        long secs = AutoVideo.speechSecs(proj);
        if (secs <= 0) { message("✍️ మాటలున్న క్లిప్‌లు లేవు (ఫోటోలు / స్లో మోషన్ / సినిమాగ్రాఫ్ క్లిప్‌లకు సబ్‌టైటిల్స్ ఉండవు)."); return; }
        if (!Ears.chosen(p)) { message("✍️ Settings లో \"చెవులు\" (మాటలు రాసే AI) ఎంచుకోండి: అదే ఇక్కడ వాడతాను."); return; }
        String over = Workshop.overLimit(this, p);
        if (over != null) { message(over); return; }
        double est = secs / 60.0 * AutoVideo.earsPerMinute(p);
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("✍️ తెలుగు సబ్‌టైటిల్స్?")
                .setMessage("క్లిప్‌లలో మాటలున్న భాగాలు మాత్రమే (6 సెకన్ల ముక్కలుగా) మీ చెవి AI (" + Ears.mode(p) + ") కి వెళ్తాయి; నిశ్శబ్ద భాగాలు వెళ్ళవు. వచ్చిన మాటలు ఫోనే తెలుగులో వీడియో మీద రాస్తుంది.\n"
                        + "ఖర్చు: సుమారు " + PhotoAiJobs.rupees(est) + " వరకు (" + secs + " సెకన్లు)\n" + Workshop.spendLine(this, p))
                .setPositiveButton("▶️ రాయి", (d, w) -> {
                    stop = false;
                    busy("✍️ మాటలు వింటున్నాను…", true);
                    work.execute(() -> {
                        String said;
                        try {
                            int[] r = AutoVideo.subtitles(this, p, proj, new MovieMaker.Progress() {
                                @Override public void at(String text) { progress(text); }
                                @Override public boolean stop() { return stop; }
                            });
                            said = r[0] == 0 ? "✍️ మాటలు దొరకలేదు (" + r[1] + " సె పంపాను)" : "✍️ " + r[0] + " చోట్ల సబ్‌టైటిల్స్ (" + r[1] + " సె పంపాను)";
                        } catch (InterruptedException e) { said = "✋ ఆపారు"; }
                        catch (Exception e) { said = "✍️ ఆగిపోయింది: " + PhotoAi.why(e); }
                        final String fs = said;
                        ui.post(() -> { busy(null, false); if (proj != null) changed(); toast(fs); });
                    });
                }).setNegativeButton("వద్దు", null).show();
    }

    /** 🤖 The AI director: the shots as one small numbered picture → order, drops, title, captions, mood; applied only on his OK. */
    private void directorAsk() {
        if (proj == null || proj.items.size() < 3) { message("🤖 కనీసం 3 షాట్లు కావాలి."); return; }
        String over = Workshop.overLimit(this, p);
        if (over != null) { message(over); return; }
        double est = PhotoAi.estimate(this, p, "", PhotoAiJobs.job("score"), 0, 0, 1);
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("🤖 AI డైరెక్టర్?")
                .setMessage("మొదటి " + Math.min(24, proj.items.size()) + " షాట్లు చిన్నగా, ఒకే బొమ్మగా (నంబర్లతో) మీ Jarvis మెదడు (" + p.model() + ") కి వెళ్తాయి. అది కథ వరుస, తీసేయాల్సినవి, టైటిల్, క్యాప్షన్లు, మ్యూజిక్ మూడ్ చెబుతుంది; "
                        + "మీరు OK అంటేనే మారుస్తాను. ఎవరినీ గుర్తించమని అడగను.\nఖర్చు: సుమారు " + PhotoAiJobs.rupees(est) + "\n" + Workshop.spendLine(this, p))
                .setPositiveButton("▶️ అడుగు", (d, w) -> {
                    busy("🤖 డైరెక్టర్ చూస్తున్నాడు…", false);
                    work.execute(() -> {
                        AutoVideo.Direction dr = null;
                        String err = null;
                        try { dr = AutoVideo.director(this, p, proj); Workshop.spendStudio(this, Math.max(0, est), true); } catch (Exception e) { err = PhotoAi.why(e); }
                        final AutoVideo.Direction fd = dr;
                        final String fe = err;
                        ui.post(() -> {
                            busy(null, false);
                            if (fe != null) { message("🤖 జవాబు రాలేదు: " + fe); return; }
                            if (proj == null) return;
                            String what = AutoVideo.describe(fd, proj);
                            if (what.isEmpty()) { message("🤖 మార్చాల్సింది ఏమీ లేదంది."); return; }
                            new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("🤖 ఇలా మార్చాలా?").setMessage(what)
                                    .setPositiveButton("✅ మార్చు", (d2, w2) -> { AutoVideo.apply(proj, fd); changed(); toast("🤖 మార్చాను"); })
                                    .setNegativeButton("వద్దు", null).show();
                        });
                    });
                }).setNegativeButton("వద్దు", null).show();
    }

    // ================================================================ 🎞️ today's shots / 🌟 a day's highlights

    private boolean mediaAllowed() {
        if (Build.VERSION.SDK_INT >= 33) return checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED;
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void askMedia(String then) {
        pendingStart = then;
        requestPermissions(Build.VERSION.SDK_INT >= 33 ? new String[]{Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO}
                : new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_PERM);
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ_LOC) { redrawAuto(); return; }
        if (req != REQ_PERM) return;
        String then = pendingStart;
        pendingStart = null;
        if (!mediaAllowed()) { message("గ్యాలరీ అనుమతి లేకుండా రోజు ఫోటోలు వెతకలేను: ➕ కొత్త వీడియో తో మీరే ఎంచుకోవచ్చు."); return; }
        if ("today".equals(then)) todayShots(); else if ("day".equals(then)) highlights(dayBack); else if ("auto".equals(then)) autoGo();
    }

    private static long dayStart(int back) {
        Calendar c = Calendar.getInstance();
        c.add(Calendar.DAY_OF_YEAR, -back);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** Today's videos from the Jarvis cameras (DCIM/Jarvis), in the order taken: one project. */
    private void todayShots() {
        busy("🎞️ ఇవాళ్టి వీడియోలు వెతుకుతున్నాను…", false);
        work.execute(() -> {
            List<Uri> us = new ArrayList<>();
            long from = dayStart(0) / 1000;
            try (Cursor c = getContentResolver().query(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL),
                    new String[]{MediaStore.MediaColumns._ID}, MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ? AND " + MediaStore.MediaColumns.DATE_ADDED + " >= ?",
                    new String[]{"DCIM/Jarvis%", String.valueOf(from)}, MediaStore.MediaColumns.DATE_ADDED + " ASC")) {
                if (c != null) while (c.moveToNext() && us.size() < MovieSense.MAX_ITEMS)
                    us.add(ContentUris.withAppendedId(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), c.getLong(0)));
            } catch (Exception ignored) {}
            ui.post(() -> {
                busy(null, false);
                if (us.isEmpty()) {
                    if (!mediaAllowed()) { askMedia("today"); return; }
                    message("ఇవాళ Jarvis కెమెరాతో తీసిన వీడియోలు లేవు (DCIM/Jarvis). ➕ కొత్త వీడియో తో మీరే ఎంచుకోవచ్చు.");
                    return;
                }
                proj = new MovieSense.Project();
                proj.theme = "travel";
                proj.title = "ఇవాళ్టి షాట్లు";
                addItems(us);
            });
        });
    }

    private void highlightsAsk() {
        String[] days = {"ఇవాళ", "నిన్న", "మొన్న"};
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("🌟 ఏ రోజు హైలైట్స్?")
                .setItems(days, (d, i) -> { dayBack = i; if (!mediaAllowed()) askMedia("day"); else highlights(i); }).show();
    }

    /** A day's photos and videos: the best photos (sharp, light, eyes open, smiles — nobody named) and clips, not two of the same moment. */
    private void highlights(int back) {
        stop = false;
        busy("🌟 ఆ రోజు ఫోటోలు చూస్తున్నాను…", true);
        work.execute(() -> {
            long from = dayStart(back), to = from + 24 * 3600_000L;
            List<Uri> us = new ArrayList<>();
            List<MovieSense.Cand> cands = new ArrayList<>();
            List<Boolean> isClip = new ArrayList<>();
            List<Long> durs = new ArrayList<>();
            String sel = MediaStore.MediaColumns.DATE_TAKEN + " >= ? AND " + MediaStore.MediaColumns.DATE_TAKEN + " < ? AND " + MediaStore.MediaColumns.RELATIVE_PATH + " NOT LIKE ?";
            String[] args = {String.valueOf(from), String.valueOf(to), "%Screenshots%"};
            for (int pass = 0; pass < 2; pass++) {
                boolean clip = pass == 1;
                Uri base = clip ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL);
                String[] cols = clip ? new String[]{MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.DURATION}
                        : new String[]{MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_TAKEN};
                try (Cursor c = getContentResolver().query(base, cols, sel, args, MediaStore.MediaColumns.DATE_TAKEN + " ASC")) {
                    if (c != null) while (c.moveToNext() && us.size() < 160) {
                        us.add(ContentUris.withAppendedId(base, c.getLong(0)));
                        isClip.add(clip);
                        durs.add(clip ? c.getLong(2) : 0L);
                        cands.add(new MovieSense.Cand(us.size() - 1, clip, c.getLong(1), 0));
                    }
                } catch (Exception ignored) {}
            }
            // scores: photos by sharpness / light / eyes / smiles; clips a steady middle score (+ a little for length)
            for (int i = 0; i < us.size() && !stop; i++) {
                MovieSense.Cand c0 = cands.get(i);
                int score;
                if (c0.clip) score = 62 + (int) Math.min(10, durs.get(i) / 3000);
                else {
                    try {
                        Bitmap b = StudioRender.decode(this, us.get(i), 160_000L);
                        int w = b.getWidth(), h = b.getHeight();
                        int[] px = new int[w * h];
                        b.getPixels(px, 0, w, 0, 0, w, h);
                        ShotSense.Shot s = ShotSense.shot(px, w, h, c0.at);
                        float[] e = StudioSee.eyes(b);
                        s.faces = Math.round(e[0]);
                        s.eyes = e[1];
                        s.smile = e[2];
                        ShotSense.score(s);
                        score = s.score;
                        b.recycle();
                    } catch (Throwable t) { score = -1; }
                }
                cands.set(i, new MovieSense.Cand(i, c0.clip, c0.at, score));
                if (i % 5 == 0) progress("🌟 చూస్తున్నాను " + (i + 1) + " / " + us.size());
            }
            List<MovieSense.Cand> good = new ArrayList<>();
            for (MovieSense.Cand c : cands) if (c.score >= 0) good.add(c);
            List<Integer> pickI = MovieSense.highlights(good, 15, 6, 20_000);
            final List<Uri> chosen = new ArrayList<>();
            final List<Long> chosenDur = new ArrayList<>();
            for (int i : pickI) { chosen.add(us.get(i)); chosenDur.add(isClip.get(i) ? durs.get(i) : -1L); }
            final boolean stopped = stop;
            ui.post(() -> {
                busy(null, false);
                if (stopped) return;
                if (chosen.isEmpty()) { message("ఆ రోజు ఫోటోలు / వీడియోలు దొరకలేదు."); return; }
                Calendar c = Calendar.getInstance();
                c.setTimeInMillis(from);
                proj = new MovieSense.Project();
                proj.theme = "memories";
                proj.title = c.get(Calendar.DAY_OF_MONTH) + " " + ExtrasSense.MONTHS[c.get(Calendar.MONTH)] + " హైలైట్స్";
                addHighlightItems(chosen, chosenDur);
            });
        });
    }

    /** Highlights: photos as they are; clips cut to 4 s around their middle. */
    private void addHighlightItems(List<Uri> us, List<Long> durs) {
        busy("🎬 చూస్తున్నాను…", false);
        final MovieSense.Project target = proj;
        work.execute(() -> {
            List<MovieSense.Item> made = new ArrayList<>();
            for (int i = 0; i < us.size(); i++) {
                MovieSense.Item it = item(us.get(i));
                if (it == null) continue;
                if (it.kind == MovieSense.CLIP && it.durMs > 5000) { it.inMs = Math.max(0, it.durMs / 2 - 2000); it.outMs = Math.min(it.durMs, it.inMs + 4000); }
                made.add(it);
            }
            ui.post(() -> {
                busy(null, false);
                if (proj != target) return;
                proj.items.addAll(made);
                if (proj.items.isEmpty()) { proj = null; message("తెరవలేకపోయాను"); home(); return; }
                saveProject();
                toast("🌟 " + made.size() + " బెస్ట్ ఎంచుకున్నాను: మార్చుకుని 💾 సేవ్ చేయండి");
                editor();
            });
        });
    }

    // ================================================================ 🤖 a title idea (his brain; cost first)

    private void aiTitle() {
        if (proj == null) return;
        String over = Workshop.overLimit(this, p);
        if (over != null) { message(over); return; }
        double est = PhotoAi.estimate(this, p, "", PhotoAiJobs.job("score"), 0, 0, 1);
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("🤖 AI టైటిల్ ఐడియాలు?")
                .setMessage("మొదటి 4 ఫోటోలు (చిన్నగా, ఒకే బొమ్మగా) మీ Jarvis మెదడు (" + p.model() + ") కి వెళ్తాయి; 5 తెలుగు టైటిల్స్ చెబుతుంది.\nఖర్చు: సుమారు "
                        + PhotoAiJobs.rupees(est) + "\n" + Workshop.spendLine(this, p) + "\n\nఎవరినీ గుర్తించమని అడగను; Jarvis ఎక్కడా దాచదు.")
                .setPositiveButton("▶️ అడుగు", (d, w) -> {
                    busy("🤖 ఆలోచిస్తోంది…", false);
                    final List<MovieSense.Item> items = new ArrayList<>(proj.items);
                    work.execute(() -> {
                        String said = null, err = null;
                        try {
                            Bitmap col = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888);
                            Canvas cv = new Canvas(col);
                            cv.drawColor(Color.BLACK);
                            int n = 0;
                            for (MovieSense.Item it : items) {
                                if (n >= 4) break;
                                if (it.kind > MovieSense.CLIP) continue; // (🗺️ / 📊 cards, grids, stop-motion: not for the title idea)
                                Bitmap b = null;
                                if (it.kind == MovieSense.PHOTO) b = StudioRender.decode(this, Uri.parse(it.uri), 120_000L);
                                else {
                                    MediaMetadataRetriever r = new MediaMetadataRetriever();
                                    try { r.setDataSource(this, Uri.parse(it.uri)); b = r.getFrameAtTime(it.inMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC); }
                                    finally { try { r.release(); } catch (Exception ignored) {} }
                                }
                                if (b == null) continue;
                                float[] s = MovieSense.kenBurns(MovieSense.M_NONE, 0, b.getWidth(), b.getHeight(), 320, 320);
                                cv.drawBitmap(b, new android.graphics.Rect(Math.round(s[0]), Math.round(s[1]), Math.round(s[2]), Math.round(s[3])),
                                        new android.graphics.Rect((n % 2) * 320, (n / 2) * 320, (n % 2) * 320 + 320, (n / 2) * 320 + 320), null);
                                b.recycle();
                                n++;
                            }
                            said = PhotoAi.look(p, "These are a few pictures from one video he is making (a family event / trip / day). Suggest 5 short, warm Telugu titles "
                                    + "for the video (2 to 5 words each, Telugu script). Do not name or identify anyone, no song lyrics, no brand names. One title per line, nothing else.", col);
                            Workshop.spendStudio(this, Math.max(0, est), true);
                        } catch (Exception e) { err = PhotoAi.why(e); }
                        final String fs = said, fe = err;
                        ui.post(() -> {
                            busy(null, false);
                            if (fe != null) { message("🤖 జవాబు రాలేదు: " + fe); return; }
                            List<String> ts = new ArrayList<>();
                            for (String l : fs.split("\n")) { String x = l.replaceFirst("^[\\s\\d.)•*-]+", "").replace("\"", "").trim(); if (!x.isEmpty() && x.length() <= 60) ts.add(x); }
                            if (ts.isEmpty()) { message(fs); return; }
                            new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("🤖 ఏ టైటిల్?")
                                    .setItems(ts.toArray(new String[0]), (d2, i) -> { if (proj != null) { proj.title = ts.get(i); changed(); } }).setNegativeButton("వద్దు", null).show();
                        });
                    });
                }).setNegativeButton("వద్దు", null).show();
    }

    // ================================================================ 🗣️ his words (₹0; anything else goes to the brain)

    private WorkshopVoice.Owner owner() {
        return new WorkshopVoice.Owner() {
            @Override public Activity screen() { return MovieActivity.this; }
            @Override public boolean take(String words) { return heard(words); }
            @Override public void line(String text) { if (text != null && !text.isEmpty()) ui.post(() -> toast(text)); }
            @Override public void mic(int state) { micBtn.setText(state == WorkshopVoice.LISTENING ? "👂" : "🎙️"); }
            @Override public boolean front() { return resumed && !destroyed; }
            @Override public boolean waitWords(String words) { return false; }
        };
    }

    private boolean heard(String said) {
        if (proj == null) {
            if (!inAuto) return false;
            ui.post(() -> { if (autoBox != null) { autoBox.setText(said); autoBox.setSelection(autoBox.getText().length()); } });
            return true;
        }
        MovieSense.Cmd c = MovieSense.command(said, proj.items.size());
        if (c != null) { ui.post(() -> apply(c)); return true; }
        if (!AutoSense.talk(said).isEmpty()) { ui.post(() -> talkEdit(said)); return true; }
        return false;
    }

    private void apply(MovieSense.Cmd c) {
        if (proj == null) return;
        MovieSense.Theme th = MovieSense.theme(proj.theme);
        switch (c.what) {
            case "title": proj.title = c.text; changed(); toast("✍️ టైటిల్: " + c.text); break;
            case "ask_title": ask("వీడియో టైటిల్", proj.title, s -> { proj.title = s; changed(); }); break;
            case "end": proj.end = c.text; changed(); break;
            case "music_off": proj.music = ""; proj.musicName = ""; changed(); toast("🎵 పాట తీసేశాను"); break;
            case "music_pick": pickMusic(); break;
            case "wind_on": proj.wind = true; changed(); toast("🌬️ గాలి శబ్దం తగ్గిస్తాను"); break;
            case "clip_sound_off": proj.clipSound = false; changed(); break;
            case "clip_sound_on": proj.clipSound = true; changed(); break;
            case "remove": if (c.index >= 0 && c.index < proj.items.size()) { proj.items.remove(c.index); if (proj.items.isEmpty()) { saveProject(); home(); } else changed(); toast("🗑️ " + (c.index + 1) + " తీసేశాను"); } break;
            case "shorter": case "longer": {
                if (c.index < 0 || c.index >= proj.items.size()) break;
                MovieSense.Item it = proj.items.get(c.index);
                boolean less = c.what.equals("shorter");
                if (it.kind == MovieSense.PHOTO) { float s = it.photoSec > 0 ? it.photoSec : th.photoSec; it.photoSec = Math.max(1, Math.min(8, s + (less ? -1 : 1))); }
                else { long len = it.outMs - it.inMs; long nl = Math.max(1000, Math.min(it.durMs - it.inMs, len + (less ? -Math.max(1000, len / 4) : Math.max(1000, len / 4)))); it.outMs = it.inMs + nl; }
                changed();
                toast((c.index + 1) + (less ? " చిన్నది చేశాను" : " పెద్దది చేశాను"));
                break;
            }
            case "slower": case "faster": {
                for (MovieSense.Item it : proj.items) if (it.kind == MovieSense.PHOTO) { float s = it.photoSec > 0 ? it.photoSec : th.photoSec; it.photoSec = Math.max(1, Math.min(8, s + (c.what.equals("slower") ? 1 : -0.5f))); }
                changed();
                break;
            }
            case "theme": proj.theme = c.text; changed(); break;
            case "q_1080": proj.quality = 1080; changed(); break;
            case "q_720": proj.quality = 720; changed(); break;
            case "preview": make(true); break;
            case "save": make(false); break;
            default:
                if (c.what.startsWith("aspect_")) { proj.aspect = c.what.substring(7); changed(); }
        }
    }
}
