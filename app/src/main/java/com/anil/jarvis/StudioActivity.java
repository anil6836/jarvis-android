package com.anil.jarvis;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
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

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 📸 Jarvis ఫోటో స్టూడియో (camera + studio build 2, 4 Dec 2026; ₹0, all on the phone, no AI): opens from 📂, the
 * Gallery's share (one photo → edit, many → collage), the 📸 pro camera's last photo. Tools: ✨ one touch,
 * ✂️ cut / turn / straighten / sizes, 🎚️ light-colour sliders (+ a little blur fix, grain cleaning), 🎨 our looks
 * (+ "నా లుక్", ⭐ favourites, strength), 🔤 Telugu words, 😀 stickers, 🖼️ frames, 🎉 greeting cards, 🧍 new
 * background (on-phone cut-out), 🙈 privacy (faces he taps, number plates, addresses, or drawn by finger), ↔️ before /
 * after, 🖨️ real-size print, 🪪 passport photos (its own screen), 🧩 collage. Every step ↶ / ↷; 🗣️ every tool by
 * voice. The original is never changed: 💾 makes a new photo in Pictures/Jarvis/studio, with no place (GPS) in it.
 * IDs / certificates / bills are not edited (only cut / turned / hidden).
 * Build 4 (📱 on-phone AI, ₹0, nothing leaves the phone): 🌫️ portrait blur after the shot, 🧽 erase small things by
 * finger, 🩹 spots / scratches, 🔍 the save made bigger (up to 2×), 🧠 advice when a photo opens (one-tap fixes),
 * 😊 a light, natural touch-up (never for 🪪 passport photos: such copies are refused there), 🎞️ 3D photo.
 * Build 5 (🖼️ picture AI, paid, his tap): repair, blur fix, 4×, colour, change by words, big erase, sky, light, edges,
 * styles, product photo, poster background, group best moment, 👁️ a mark — the AI / model per job is his pick (cost
 * first; voice waits 3 s with ✋ వద్దు), ⚖️ two AIs side by side, the result kept as a new copy (marked: never for 🪪).
 */
public class StudioActivity extends Activity implements StudioView.Listener {
    static final String EXTRA_URI = "uri", EXTRA_TOOL = "tool";
    private static final int REQ_PICK = 31, REQ_MANY = 32, REQ_BG = 33, REQ_PERM = 34, REQ_GROUP = 35;
    private static final String K_FAVS = "studio_favs", K_MINE = "studio_mylooks", K_ADVICE = "studio_advice";

    /** Open the studio (u = a photo to edit, or null for its home); tool = "passport" / "print" / "collage" / "card" / "sign" / … */
    static void open(Context c, Uri u, String tool) {
        Intent i = new Intent(c, StudioActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (u != null) { i.putExtra(EXTRA_URI, u.toString()); i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        if (tool != null) i.putExtra(EXTRA_TOOL, tool);
        c.startActivity(i);
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private Prefs p;

    // the photo being edited
    private Uri uri;
    private Bitmap src, base;
    private StudioDoc doc = new StudioDoc(), committed = new StudioDoc();
    private final ArrayDeque<StudioDoc> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private final Map<String, StudioRender.Mask> masks = new HashMap<>();
    private Bitmap bgPhoto;
    private Uri bgPhotoUri;
    private String docLock;
    private String tool = "";
    private String pendingTool;
    private int hideStyle = StudioFx.BLUR;
    private final List<float[]> found = new ArrayList<>();
    private Uri savedUri;
    private boolean dirty;
    private int renderToken;
    private Bitmap[] lookThumbs;

    // 📱 build 4
    private volatile Map<String, StudioRender.Patch> patchCache = new HashMap<>();
    private StudioRender.Depth depth;
    private List<StudioRender.Skin> faces;
    private boolean facesBusy, healBusy;
    private List<StudioAi.Advice> advice;
    private StudioFx.Fix adviceFix;
    private int brushSize = 1;
    private String pointFor = "bg";
    private int[] origSize = {0, 0};

    // 🖼️ build 5: picture AI
    private String aiJob = "repair", aiOption = "", aiWords = "";
    private final List<float[]> aiStrokes = new ArrayList<>(); // {r (share of the shown width), x0, y0, x1, y1…}
    private final List<Uri> aiGroup = new ArrayList<>();
    private AiOut aiA, aiB;
    private Bitmap aiBefore;
    private Runnable paidGo;

    private static final class AiOut {
        byte[] bytes;
        Bitmap shown;
        String id;
        double rupees;
    }

    // collage
    private final List<Uri> collageUris = new ArrayList<>();
    private final List<Bitmap> collageBits = new ArrayList<>();
    private String collageLayout = "4", collageShape = "1:1";
    private float collageGap = 0.015f, collageRound = 0f;
    private int collageBg = Color.WHITE;
    private boolean collage;

    // screen
    private FrameLayout root;
    private LinearLayout homeBox, editBox, panel, tabs;
    private ScrollView homeScroll;
    private HorizontalScrollView tabScroll;
    private StudioView view;
    private TextView title, lineView, busyView, lockView, micBtn, undoBtn, redoBtn;
    private View saveBtn, shareBtn;

    // voice
    private WorkshopVoice ear;
    private boolean resumed, destroyed;
    private final Runnable wakeR = () -> { if (ear != null && resumed && !destroyed) ear.wake(); };

    // ================================================================ life

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        p = new Prefs(this);
        getWindow().setStatusBarColor(Ui.INK);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        build();
        ear = new WorkshopVoice(owner(), p);
        handle(getIntent());
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        if (dirty && uri != null) { ask("ఇప్పటి మార్పులు సేవ్ చేయాలా?", "💾 సేవ్", () -> save(false, () -> handle(i)), "వద్దు", () -> handle(i)); return; }
        handle(i);
    }

    private void handle(Intent i) {
        if (i == null) return;
        String act = i.getAction();
        if (Intent.ACTION_SEND.equals(act)) {
            Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) { openPhoto(u, null); return; }
        }
        if (Intent.ACTION_SEND_MULTIPLE.equals(act)) {
            ArrayList<Uri> us = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (us != null && us.size() >= 2) { startCollage(us); return; }
            if (us != null && us.size() == 1) { openPhoto(us.get(0), null); return; }
        }
        String t = i.getStringExtra(EXTRA_TOOL);
        String u = i.getStringExtra(EXTRA_URI);
        i.removeExtra(EXTRA_TOOL);
        if ("passport".equals(t) || "sign".equals(t)) { PassportActivity.open(this, u == null ? null : Uri.parse(u), "sign".equals(t)); if (uri == null) showHome(); return; }
        if ("collage".equals(t)) { showHome(); pickMany(); return; }
        if (u != null) { openPhoto(Uri.parse(u), t); return; }
        if (t != null && !t.isEmpty()) { pendingTool = t; showHome(); pick(); return; }
        if (uri == null && !collage) showHome();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        WakeService.workshopWake = wakeR;
        JarvisAccessibility.bubbleAside(true);
    }

    @Override protected void onPause() {
        super.onPause();
        resumed = false;
        if (WakeService.workshopWake == wakeR) WakeService.workshopWake = null;
        JarvisAccessibility.bubbleAside(false);
        if (ear != null) ear.away();
    }

    @Override protected void onDestroy() {
        destroyed = true;
        if (ear != null) ear.shutdown();
        work.shutdownNow();
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (tool.equals("point")) { tool(pointFor.equals("portrait") ? "portrait" : "bg"); return; }
        if (tool.equals("ai")) { if (aiA != null) aiDiscard(); else tool("fix"); return; }
        if (tool.equals("crop") || tool.equals("hide") || tool.equals("compare") || tool.equals("erase") || tool.equals("spot")) { tool("fix"); return; }
        if (collage) { collage = false; showHome(); return; }
        if (uri != null) {
            if (dirty) { ask("మార్పులు సేవ్ చేయలేదు. సేవ్ చేయాలా?", "💾 సేవ్", () -> save(false, this::closePhoto), "వద్దు", this::closePhoto); return; }
            closePhoto();
            return;
        }
        super.onBackPressed();
    }

    private void closePhoto() { uri = null; dirty = false; showHome(); }

    // ================================================================ the screen

    private int dp(float v) { return Ui.dp(this, v); }

    private void build() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Ui.INK);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(6), dp(8), dp(6), dp(6));
        top.setBackgroundColor(Ui.DEEP);
        top.addView(icon("‹", v -> onBackPressed()));
        title = Ui.text(this, "📸 ఫోటో స్టూడియో", 17, Ui.TEXT);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        undoBtn = icon("↶", v -> undo());
        redoBtn = icon("↷", v -> redo());
        top.addView(undoBtn);
        top.addView(redoBtn);
        micBtn = icon("🎙️", v -> { if (ear != null) ear.tap(); });
        top.addView(micBtn);
        saveBtn = icon("💾", v -> save(false, null));
        shareBtn = icon("📤", v -> save(true, null));
        top.addView(saveBtn);
        top.addView(shareBtn);
        col.addView(top, new LinearLayout.LayoutParams(-1, -2));

        lockView = Ui.text(this, "", 13, Color.WHITE);
        lockView.setBackgroundColor(0xCCB45309);
        lockView.setPadding(dp(12), dp(6), dp(12), dp(6));
        lockView.setVisibility(View.GONE);
        col.addView(lockView, new LinearLayout.LayoutParams(-1, -2));

        // home
        homeScroll = new ScrollView(this);
        homeBox = new LinearLayout(this);
        homeBox.setOrientation(LinearLayout.VERTICAL);
        homeBox.setPadding(dp(14), dp(10), dp(14), dp(24));
        homeScroll.addView(homeBox);
        col.addView(homeScroll, new LinearLayout.LayoutParams(-1, 0, 1));

        // editor
        editBox = new LinearLayout(this);
        editBox.setOrientation(LinearLayout.VERTICAL);
        view = new StudioView(this, this);
        editBox.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
        lineView = Ui.text(this, "", 12.5f, Ui.MUTED);
        lineView.setPadding(dp(12), dp(4), dp(12), dp(2));
        lineView.setMaxLines(3);
        editBox.addView(lineView, new LinearLayout.LayoutParams(-1, -2));
        ScrollView ps = new ScrollView(this);
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(8), dp(2), dp(8), dp(4));
        ps.addView(panel);
        editBox.addView(ps, new LinearLayout.LayoutParams(-1, dp(176)));
        tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.setBackgroundColor(Ui.DEEP);
        tabs = new LinearLayout(this);
        tabs.setPadding(dp(6), dp(6), dp(6), dp(10));
        tabScroll.addView(tabs);
        editBox.addView(tabScroll, new LinearLayout.LayoutParams(-1, -2));
        col.addView(editBox, new LinearLayout.LayoutParams(-1, 0, 1));

        busyView = Ui.text(this, "", 15, Color.WHITE);
        busyView.setBackground(Ui.round(this, 0xE6000000, 0x6674E4FF, 14));
        busyView.setPadding(dp(16), dp(10), dp(16), dp(10));
        busyView.setVisibility(View.GONE);
        root.addView(busyView, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(root);
    }

    private TextView icon(String s, View.OnClickListener l) {
        TextView t = Ui.text(this, s, 19, Ui.TEXT);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(9), dp(4), dp(9), dp(4));
        t.setMinWidth(dp(40));
        t.setOnClickListener(l);
        return t;
    }

    private TextView chip(String s, boolean on, View.OnClickListener l) {
        TextView t = Ui.text(this, s, 13, on ? 0xFF05202A : Ui.TEXT);
        t.setPadding(dp(11), dp(6), dp(11), dp(6));
        t.setBackground(Ui.round(this, on ? Ui.CYAN : Ui.PANEL2, on ? 0 : Ui.LINE2, 999));
        t.setOnClickListener(l);
        return t;
    }

    private LinearLayout row(LinearLayout parent) {
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.setHorizontalScrollBarEnabled(false);
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(3), 0, dp(3));
        h.addView(r);
        parent.addView(h, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    private void add(LinearLayout r, View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(6);
        r.addView(v, lp);
    }

    private TextView note(LinearLayout parent, String s) {
        TextView t = Ui.text(this, s, 12, Ui.MUTED);
        t.setPadding(dp(4), dp(4), dp(4), dp(2));
        parent.addView(t);
        return t;
    }

    private interface Slide { void set(int v, boolean done); }

    private void slider(LinearLayout parent, String name, int min, int max, int at, Slide s) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = Ui.text(this, name + "  " + at, 12.5f, Ui.TEXT);
        r.addView(t, new LinearLayout.LayoutParams(dp(128), -2));
        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(at - min);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) { if (!user) return; t.setText(name + "  " + (v + min)); s.set(v + min, false); }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) { s.set(b.getProgress() + min, true); }
        });
        r.addView(sb, new LinearLayout.LayoutParams(0, -2, 1));
        parent.addView(r, new LinearLayout.LayoutParams(-1, -2));
    }

    private void busy(String s) {
        busyView.setText(s == null ? "" : s);
        busyView.setVisibility(s == null ? View.GONE : View.VISIBLE);
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private void line(String s) { lineView.setText(s == null ? "" : s); }

    private void ask(String q, String yes, Runnable y, String no, Runnable n) {
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setMessage(q)
                .setPositiveButton(yes, (d, w) -> { if (y != null) y.run(); })
                .setNegativeButton(no, (d, w) -> { if (n != null) n.run(); })
                .setNeutralButton("ఉండు", null).show();
    }

    // ================================================================ home

    private void showHome() {
        collage = false;
        homeScroll.setVisibility(View.VISIBLE);
        editBox.setVisibility(View.GONE);
        lockView.setVisibility(View.GONE);
        title.setText("📸 ఫోటో స్టూడియో");
        for (View v : new View[]{undoBtn, redoBtn, saveBtn, shareBtn}) v.setVisibility(View.GONE);
        homeBox.removeAllViews();
        big("🖼️ గ్యాలరీ నుంచి ఫోటో ఎంచుకోండి", "ఎడిట్, కట్, వెలుగు, అక్షరాలు, కార్డులు, నేపథ్యం, దాచడం…", v -> pick());
        big("📸 ప్రో కెమెరాతో తీయండి", "తీసిన తర్వాత కింద ఫోటో మీద నొక్కి పట్టుకుంటే ఇక్కడికే వస్తుంది", v -> ProCameraActivity.open(this, false, false));
        TextView h = Ui.text(this, "పనులు", 14, Ui.GOLD);
        h.setPadding(dp(4), dp(14), 0, dp(6));
        homeBox.addView(h);
        GridLayout g = new GridLayout(this);
        g.setColumnCount(2);
        String[][] tiles = {{"🪪", "పాస్‌పోర్ట్ / ఫారమ్ ఫోటో", "passport"}, {"🖨️", "ప్రింట్ (అసలు సైజు)", "print"}, {"🧩", "కొలాజ్ (2–9 ఫోటోలు)", "collage"},
                {"🎉", "శుభాకాంక్షల కార్డు", "card"}, {"🧍", "నేపథ్యం మార్చు", "bg"}, {"🙈", "ముఖం / నంబర్ దాచు", "hide"}, {"✍️", "సంతకం క్లీనర్", "sign"}, {"🎨", "లుక్స్ (రంగుల శైలి)", "looks"},
                {"🌫️", "పోర్ట్రెయిట్ బ్లర్", "portrait"}, {"🧽", "చిన్న వస్తువు చెరుపు", "erase"}, {"🩹", "మచ్చలు / గీతలు", "spot"}, {"🔍", "2× పెద్దది", "big"},
                {"🖼️", "AI పనులు (పాత ఫోటో, రంగులు…)", "ai"}, {"👨‍👩‍👦", "గుంపు ఫోటో: అందరూ బాగున్నది", "ai_group"},
                {"📦", "50 ఫోటోలు ఒకేసారి (సైజు, KB)", "x_batch"}, {"🏷️", "WhatsApp స్టిక్కర్లు", "x_stickers"}, {"📒", "ఆల్బమ్ PDF", "x_album"},
                {"📅", "క్యాలెండర్ PDF", "x_calendar"}, {"🖼️", "వాల్‌పేపర్ (ఫోన్ / ⌚ వాచ్)", "x_wallpaper"}};
        int W = (getResources().getDisplayMetrics().widthPixels - dp(28 + 12)) / 2;
        for (String[] t : tiles) {
            LinearLayout tile = new LinearLayout(this);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setPadding(dp(12), dp(12), dp(12), dp(12));
            tile.setBackground(Ui.round(this, Ui.PANEL, Ui.LINE, 16));
            tile.addView(Ui.text(this, t[0], 24, Ui.TEXT));
            tile.addView(Ui.text(this, t[1], 13.5f, Ui.TEXT));
            tile.setOnClickListener(v -> homeTool(t[2]));
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = W;
            lp.setMargins(0, 0, dp(10), dp(10));
            g.addView(tile, lp);
        }
        homeBox.addView(g);
        recent();
        TextView n = Ui.text(this, "🔒 అసలు ఫోటో ఎప్పుడూ మారదు: మార్చినది కొత్త కాపీగా Pictures/Jarvis/studio లో వస్తుంది (లొకేషన్ / GPS లేకుండా). అంతా ఫోన్‌లోనే, ఖర్చు లేదు (📱 ఫోన్ AI కూడా).\n"
                + "🗣️ \"వెలుగు పెంచు\", \"నలుపు తెలుపు\", \"ముఖాలు దాచు\", \"పాస్‌పోర్ట్ ఫోటో\", \"సేవ్\" అని చెప్పొచ్చు.\n"
                + "📄 ఆధార్ / సర్టిఫికెట్ / బిల్లు లాంటి పత్రాలు ఇక్కడ మార్చను (కట్, తిప్పడం, దాచడం మాత్రమే).", 12, Ui.MUTED);
        n.setPadding(dp(4), dp(14), dp(4), 0);
        homeBox.addView(n);
    }

    private void big(String t, String sub, View.OnClickListener l) {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(dp(16), dp(14), dp(16), dp(14));
        b.setBackground(Ui.round(this, Ui.PANEL2, Ui.CYAN_DIM, 16));
        b.addView(Ui.text(this, t, 16, Ui.TEXT));
        b.addView(Ui.text(this, sub, 12.5f, Ui.MUTED));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        homeBox.addView(b, lp);
    }

    private void homeTool(String t) {
        if (t.startsWith("x_")) { StudioExtrasActivity.open(this, t.substring(2)); return; } // 🎁 build 7
        switch (t) {
            case "passport": PassportActivity.open(this, null, false); break;
            case "sign": PassportActivity.open(this, null, true); break;
            case "collage": pickMany(); break;
            case "ai_group": aiJob = "group"; pendingTool = "ai"; pick(); break;
            default: pendingTool = t; pick();
        }
    }

    /** The newest Jarvis photos (pro camera / studio), when photo reading is allowed. */
    private void recent() {
        String perm = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_IMAGES : Manifest.permission.READ_EXTERNAL_STORAGE;
        TextView h = Ui.text(this, "ఇటీవలి Jarvis ఫోటోలు", 14, Ui.GOLD);
        h.setPadding(dp(4), dp(8), 0, dp(6));
        homeBox.addView(h);
        if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            TextView b = chip("📂 Jarvis ఫోటోలు ఇక్కడ చూపించు (అనుమతి అడుగుతుంది)", false, v -> requestPermissions(new String[]{perm}, REQ_PERM));
            homeBox.addView(b);
            return;
        }
        GridLayout g = new GridLayout(this);
        g.setColumnCount(3);
        homeBox.addView(g);
        final int side = (getResources().getDisplayMetrics().widthPixels - dp(28 + 18)) / 3;
        work.execute(() -> {
            List<Uri> us = new ArrayList<>();
            String sel = MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ? OR " + MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?";
            try (Cursor c = getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, new String[]{MediaStore.MediaColumns._ID},
                    Build.VERSION.SDK_INT >= 29 ? sel : null, Build.VERSION.SDK_INT >= 29 ? new String[]{"DCIM/Jarvis%", "Pictures/Jarvis%"} : null,
                    MediaStore.MediaColumns.DATE_ADDED + " DESC")) {
                while (c != null && c.moveToNext() && us.size() < 12)
                    us.add(android.content.ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)));
            } catch (Exception ignored) {}
            List<Bitmap> th = new ArrayList<>();
            for (Uri u : us) {
                Bitmap b = null;
                try { b = Build.VERSION.SDK_INT >= 29 ? getContentResolver().loadThumbnail(u, new android.util.Size(side, side), null) : null; } catch (Exception ignored) {}
                th.add(b);
            }
            ui.post(() -> {
                if (destroyed) return;
                if (us.isEmpty()) { g.addView(Ui.text(this, "ఇంకా లేవు", 12.5f, Ui.MUTED)); return; }
                for (int i = 0; i < us.size(); i++) {
                    ImageView iv = new ImageView(this);
                    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    if (th.get(i) != null) iv.setImageBitmap(th.get(i));
                    iv.setBackground(Ui.round(this, Ui.PANEL, 0, 10));
                    iv.setClipToOutline(true);
                    final Uri u = us.get(i);
                    iv.setOnClickListener(v -> openPhoto(u, pendingTool));
                    GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
                    lp.width = side;
                    lp.height = side;
                    lp.setMargins(0, 0, dp(6), dp(6));
                    g.addView(iv, lp);
                }
            });
        });
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ_PERM && uri == null && !collage) showHome();
    }

    // ================================================================ picking photos

    private void pick() { pick(REQ_PICK, false); }

    private void pickMany() { pick(REQ_MANY, true); }

    private void pick(int req, boolean many) {
        Intent i;
        if (Build.VERSION.SDK_INT >= 33) {
            i = new Intent(MediaStore.ACTION_PICK_IMAGES);
            if (many) i.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, Math.min(9, MediaStore.getPickImagesMaxLimit()));
        } else {
            i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
            if (many) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        }
        try { startActivityForResult(i, req); } catch (Exception e) { toast("ఫోటోలు ఎంచుకునే యాప్ తెరవలేకపోయాను"); }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) { if (req == REQ_PICK) pendingTool = null; return; }
        List<Uri> us = new ArrayList<>();
        ClipData cd = data.getClipData();
        if (cd != null) for (int i = 0; i < cd.getItemCount(); i++) us.add(cd.getItemAt(i).getUri());
        else if (data.getData() != null) us.add(data.getData());
        if (us.isEmpty()) return;
        if (req == REQ_PICK) {
            String t = pendingTool;
            pendingTool = null;
            if ("print".equals(t)) { openPhoto(us.get(0), "print"); return; }
            openPhoto(us.get(0), t);
        } else if (req == REQ_GROUP) {
            aiGroup.clear();
            for (Uri x : us) if (aiGroup.size() < 5) aiGroup.add(x);
            panel();
            line("👨‍👩‍👦 " + aiGroup.size() + " ఫోటోలు" + (aiGroup.size() < 2 ? ": కనీసం 2 కావాలి" : ""));
        } else if (req == REQ_MANY) {
            if (us.size() == 1) { openPhoto(us.get(0), null); return; }
            startCollage(us);
        } else if (req == REQ_BG) {
            bgPhotoUri = us.get(0);
            busy("🖼️ నేపథ్య ఫోటో తెరుస్తున్నాను…");
            work.execute(() -> {
                Bitmap b = null;
                try { b = StudioRender.decode(this, bgPhotoUri, 2_400_000L); } catch (Exception ignored) {}
                final Bitmap fb = b;
                ui.post(() -> {
                    busy(null);
                    if (fb == null) { toast("ఆ ఫోటో తెరవలేకపోయాను"); return; }
                    bgPhoto = fb;
                    doc.bg = "photo";
                    doc.portrait = 0;
                    doc.bgPhoto = bgPhotoUri.toString();
                    commit();
                    refresh();
                    panel();
                });
            });
        }
    }

    // ================================================================ one photo

    private void openPhoto(Uri u, String thenTool) {
        busy("📸 ఫోటో తెరుస్తున్నాను…");
        work.execute(() -> {
            Bitmap b;
            try { b = StudioRender.decode(this, u, (long) StudioRender.PREVIEW * StudioRender.PREVIEW * 3 / 4); }
            catch (Exception e) { ui.post(() -> { busy(null); toast("ఈ ఫోటో తెరవలేకపోయాను"); }); return; }
            final Bitmap fb = b;
            final int[] os = StudioRender.size(this, u);
            ui.post(() -> {
                busy(null);
                if (destroyed) return;
                collage = false;
                uri = u;
                src = fb;
                doc = new StudioDoc();
                committed = doc.copy();
                undo.clear();
                redo.clear();
                masks.clear();
                bgPhoto = null;
                found.clear();
                docLock = null;
                savedUri = null;
                dirty = false;
                lookThumbs = null;
                patchCache = new HashMap<>();
                depth = null;
                faces = null;
                facesBusy = false;
                healBusy = false;
                advice = null;
                adviceFix = null;
                pointFor = "bg";
                origSize = os;
                aiA = aiB = null;
                aiBefore = null;
                aiStrokes.clear();
                if (!"group".equals(aiJob)) aiGroup.clear();
                showEditor();
                String t = thenTool == null || thenTool.isEmpty() ? "fix" : thenTool;
                if (t.equals("print")) { tool("fix"); print(); }
                else if (t.equals("passport")) { tool("fix"); PassportActivity.open(this, uri, false); }
                else tool(t);
                refresh();
                checkDocument();
                advise(true);
            });
        });
    }

    /** IDs / certificates / bills: only cut, turn and hide (nothing else is changed in them). */
    private void checkDocument() {
        final Bitmap s = src;
        final Uri my = uri;
        work.execute(() -> {
            Bitmap small = scaled(s, 1280);
            StudioSee.Words w = StudioSee.words(small);
            if (small != s) small.recycle();
            String why = StudioFx.documentReason(w.all, w.lines.size(), w.area);
            ui.post(() -> {
                if (my != uri || why == null) return;
                docLock = why;
                lockView.setText("📄 ఇది పత్రం (ID / సర్టిఫికెట్ / బిల్లు) లాగా ఉంది (" + why + "). ఇందులో మార్పులు చేయను: కట్ / తిప్పు, 🙈 దాచడం, ప్రింట్ మాత్రమే.");
                lockView.setVisibility(View.VISIBLE);
                if (!allowed(tool)) tool("crop");
                tabs();
            });
        });
    }

    private boolean allowed(String t) {
        if (t == null) return docLock == null;
        if (docLock == null) return true;
        return t.equals("crop") || t.equals("hide") || t.equals("print") || t.equals("compare");
    }

    private static Bitmap scaled(Bitmap b, int big) {
        int m = Math.max(b.getWidth(), b.getHeight());
        if (m <= big) return b;
        float k = big / (float) m;
        return Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * k)), Math.max(1, Math.round(b.getHeight() * k)), true);
    }

    private void showEditor() {
        homeScroll.setVisibility(View.GONE);
        editBox.setVisibility(View.VISIBLE);
        lockView.setVisibility(docLock == null ? View.GONE : View.VISIBLE);
        title.setText(collage ? "🧩 కొలాజ్" : "📸 స్టూడియో");
        for (View v : new View[]{undoBtn, redoBtn, saveBtn, shareBtn}) v.setVisibility(View.VISIBLE);
        undoBtn.setVisibility(collage ? View.GONE : View.VISIBLE);
        redoBtn.setVisibility(collage ? View.GONE : View.VISIBLE);
        tabs();
    }

    private static final String[][] TOOLS = {{"fix", "✨ సరిచేయి"}, {"crop", "✂️ కట్ & తిప్పు"}, {"adjust", "🎚️ వెలుగు-రంగు"}, {"looks", "🎨 లుక్స్"},
            {"ai", "🖼️ AI పనులు"}, {"portrait", "🌫️ పోర్ట్రెయిట్"}, {"erase", "🧽 చెరుపు"}, {"spot", "🩹 మచ్చలు"}, {"touch", "😊 టచ్-అప్"}, {"big", "🔍 2× పెద్దది"},
            {"text", "🔤 అక్షరాలు"}, {"sticker", "😀 స్టిక్కర్లు"}, {"frame", "🖼️ ఫ్రేమ్"}, {"card", "🎉 కార్డు"}, {"bg", "🧍 నేపథ్యం"},
            {"hide", "🙈 దాచు"}, {"compare", "↔️ పోల్చు"}, {"photo3d", "🎞️ 3D ఫోటో"}, {"print", "🖨️ ప్రింట్"}, {"passport", "🪪 పాస్‌పోర్ట్"}};

    private void tabs() {
        tabs.removeAllViews();
        if (collage) return;
        for (String[] t : TOOLS) {
            boolean ok = allowed(t[0]);
            TextView c = chip(t[1], t[0].equals(tool), v -> {
                if (!allowed(t[0])) { toast("📄 పత్రంలో ఇది చేయను"); return; }
                if (t[0].equals("print")) { print(); return; }
                if (t[0].equals("passport")) { PassportActivity.open(this, uri, false); return; }
                if (t[0].equals("photo3d")) { photo3d(); return; }
                tool(t[0]);
            });
            if (!ok) c.setAlpha(0.35f);
            add(tabs, c);
        }
    }

    private void tool(String t) {
        if (!allowed(t)) t = "crop";
        String was = tool;
        tool = t == null ? "fix" : t;
        view.hint("");
        switch (tool) {
            case "crop": view.mode(StudioView.CROP); break;
            case "hide": view.mode(StudioView.HIDE); break;
            case "compare": view.mode(StudioView.COMPARE); makeBefore(); break;
            case "point": view.mode(StudioView.POINT); view.hint(pointFor.equals("portrait") ? "👆 షార్ప్‌గా ఉండాల్సిన వస్తువు మీద నొక్కండి" : "👆 కట్ చేయాల్సిన వస్తువు మీద నొక్కండి"); break;
            case "erase": case "spot":
                view.mode(StudioView.PAINT);
                view.brush(brushPx());
                view.hint(tool.equals("spot") ? "🩹 మచ్చ మీద నొక్కండి / గీత మీద గీయండి" : "🧽 తీసేయాల్సినదాని మీద రంగు వేయండి");
                break;
            case "ai": aiMode(); break;
            default: view.mode(StudioView.EDIT);
        }
        if (!tool.equals("ai")) view.labels("ముందు", "తర్వాత");
        if (tool.equals("touch") && faces == null) findSkin();
        if (!tool.equals("text") && !tool.equals("sticker")) view.select(-1);
        if (tool.equals("looks") && !was.equals("looks")) lookThumbs = null; // (small pictures of the edit as it is now)
        tabs();
        panel();
        boolean framesChange = onPhoto(was) || onPhoto(tool);
        if (framesChange) refresh();
        else if (tool.equals("hide")) showBoxes();
    }

    /** Tools that work on the photo itself (no frame / card on the screen). */
    private static boolean onPhoto(String t) { return t.equals("crop") || t.equals("hide") || t.equals("point") || t.equals("erase") || t.equals("spot") || t.equals("ai"); }

    // ================================================================ undo / redo / changes

    /** One finished step: the previous state goes on ↶. */
    private void commit() {
        undo.push(committed);
        while (undo.size() > 40) undo.removeLast();
        committed = doc.copy();
        redo.clear();
        dirty = true;
        savedUri = null;
    }

    private void undo() {
        if (undo.isEmpty()) { toast("ఇంకా వెనక్కి ఏమీ లేదు"); return; }
        redo.push(doc.copy());
        doc = undo.pop();
        committed = doc.copy();
        dirty = true;
        afterJump();
    }

    private void redo() {
        if (redo.isEmpty()) return;
        undo.push(doc.copy());
        doc = redo.pop();
        committed = doc.copy();
        dirty = true;
        afterJump();
    }

    private void afterJump() {
        view.select(-1);
        if (doc.bg.equals("photo") && bgPhoto == null && !doc.bgPhoto.isEmpty()) doc.bg = "";
        refresh();
        panel();
    }

    // ================================================================ showing the edit

    private void refresh() {
        ui.removeCallbacks(doRender);
        ui.postDelayed(doRender, 45);
    }

    /** What the screen shows for the tool (cutting: the whole frame; hiding: no frame / card). */
    private StudioDoc forView() {
        StudioDoc d = doc.copy();
        d.layers.clear();
        if (tool.equals("crop")) { d.crop = new double[]{0, 0, 1, 1}; d.hides.clear(); d.frame = ""; d.card = ""; }
        if (tool.equals("hide") || tool.equals("point") || tool.equals("erase") || tool.equals("spot") || tool.equals("ai")) { d.frame = ""; d.card = ""; } // (taps / boxes / strokes / the AI: the photo itself)
        return d;
    }

    private final Runnable doRender = () -> {
        if (src == null || collage) return;
        final StudioDoc d = forView();
        final int my = ++renderToken;
        final Bitmap s = src;
        final String key = maskKey(d);
        final StudioRender.Mask mk = key == null ? null : masks.get(key);
        final Bitmap bgp = bgPhoto;
        if (key != null && mk == null) { makeMask(d.cut, d.tapX, d.tapY, this::refresh); return; }
        final StudioRender.Aids aids = new StudioRender.Aids(mk, bgp);
        aids.depth = depth;
        aids.faces = faces;
        final Map<String, StudioRender.Patch> cache = patchCache;
        work.execute(() -> {
            Bitmap b;
            try {
                if (!d.heals.isEmpty()) aids.patches = cachedPatches(s, d.heals, cache);
                b = StudioRender.render(this, s, d, aids, false, false);
            } catch (Throwable t) {
                ui.post(() -> { if (healBusy) { healBusy = false; busy(null); } line("చూపించలేకపోయాను: " + t.getClass().getSimpleName()); });
                return;
            }
            final Bitmap fb = b;
            ui.post(() -> {
                if (healBusy && my == renderToken) {
                    healBusy = false;
                    busy(null);
                    line(tool.equals("spot") ? "🩹 సరిచేశాను. నచ్చకపోతే ↶" : "🧽 చెరిపాను. నచ్చకపోతే ↶ (పెద్దవి బిల్డ్ 5 AI తో బాగుంటాయి)");
                }
                if (my != renderToken || destroyed) { fb.recycle(); return; }
                Bitmap old = base;
                base = fb;
                if (tool.equals("ai") && aiA != null) { if (old != null && old != fb) old.recycle(); return; } // (the AI's answer stays on the screen)
                view.show(fb, tool.equals("crop") || tool.equals("ai") ? null : doc.layers);
                if (tool.equals("crop")) view.crop(doc.crop, aspectFor(doc.size, fb));
                if (tool.equals("hide")) showBoxes();
                if (old != null && old != fb) old.recycle();
            });
        });
    };

    /** The healed pieces for the screen picture, each made once (worker thread). */
    private static List<StudioRender.Patch> cachedPatches(Bitmap s, List<StudioDoc.Heal> heals, Map<String, StudioRender.Patch> cache) {
        List<StudioRender.Patch> out = new ArrayList<>();
        StringBuilder key = new StringBuilder();
        for (int i = 0; i < heals.size(); i++) {
            key.append(heals.get(i).key()).append('|');
            String k = key.toString();
            StudioRender.Patch p;
            synchronized (cache) {
                if (cache.containsKey(k)) p = cache.get(k);
                else { p = StudioRender.heal(s, out, heals.get(i), 640, 1000L + i * 7919L); cache.put(k, p); }
            }
            if (p != null) out.add(p);
        }
        return out;
    }

    private String maskKey(StudioDoc d) {
        if (d.cut.isEmpty() || (d.bg.isEmpty() && d.portrait <= 0.5f)) return null;
        return d.cut.equals("thing") ? String.format(Locale.ROOT, "thing@%.3f,%.3f", d.tapX, d.tapY) : "person";
    }

    /** The cut box's shape for a size (w / h in the shown frame's pixels), 0 = free. */
    private double aspectFor(int size, Bitmap frame) {
        if (size <= 0 || size >= StudioFx.SIZES.length) return 0;
        double w = Double.parseDouble(StudioFx.SIZES[size][1]), h = Double.parseDouble(StudioFx.SIZES[size][2]);
        if (w < 0) { int[] t = StudioFx.turned(src.getWidth(), src.getHeight(), doc.rot90); return t[0] / (double) t[1]; }
        return h <= 0 ? 0 : w / h;
    }

    private void makeBefore() {
        if (src == null) return;
        final StudioDoc d = new StudioDoc();
        d.rot90 = doc.rot90; d.flip = doc.flip; d.deg = doc.deg; d.crop = doc.crop.clone();
        final Bitmap s = src;
        work.execute(() -> {
            Bitmap b = StudioRender.render(this, s, d, null, null, false);
            Bitmap fr = !doc.card.isEmpty() ? StudioRender.card(b, doc.card, false) : StudioRender.frame(b, doc.frame);
            if (fr != b) b.recycle();
            ui.post(() -> { if (!destroyed) view.before(fr); });
        });
    }

    // ================================================================ the tool panels

    private void panel() {
        panel.removeAllViews();
        if (collage) { collagePanel(); return; }
        if (src == null) return;
        switch (tool) {
            case "crop": cropPanel(); break;
            case "adjust": adjustPanel(); break;
            case "looks": looksPanel(); break;
            case "text": textPanel(); break;
            case "sticker": stickerPanel(); break;
            case "frame": framePanel(); break;
            case "card": cardPanel(); break;
            case "bg": bgPanel(); break;
            case "ai": aiPanel(); break;
            case "portrait": portraitPanel(); break;
            case "erase": healPanel(false); break;
            case "spot": healPanel(true); break;
            case "touch": touchPanel(); break;
            case "big": bigPanel(); break;
            case "point": note(panel, "👆 ఫోటోలో " + (pointFor.equals("portrait") ? "షార్ప్‌గా ఉండాల్సిన" : "కట్ చేయాల్సిన") + " వస్తువు మీద ఒకసారి నొక్కండి. (మనుషులకి 🧍 బటన్ బాగా పనిచేస్తుంది)"); add(row(panel), chip("✕ వద్దు", false, v -> tool(pointFor.equals("portrait") ? "portrait" : "bg"))); break;
            case "hide": hidePanel(); break;
            case "compare": comparePanel(); break;
            default: fixPanel();
        }
    }

    // ---- ✨ one touch

    private void fixPanel() {
        if (advice != null && !advice.isEmpty() && docLock == null) {
            StringBuilder b = new StringBuilder("🧠 ");
            for (int i = 0; i < advice.size(); i++) b.append(i == 0 ? "" : " · ").append(advice.get(i).text);
            TextView t = note(panel, b.toString());
            t.setTextColor(Ui.GOLD);
            LinearLayout ar = row(panel);
            TextView all = chip("✅ అన్నీ సరిచేయి", false, v -> applyAdvice(null));
            all.setBackground(Ui.round(this, Ui.GOLD, 0, 999));
            all.setTextColor(Ui.GOLD_INK);
            add(ar, all);
            for (StudioAi.Advice a : advice) add(ar, chip(fixName(a.id), false, v -> applyAdvice(a.id)));
            add(ar, chip("✕", false, v -> { advice = null; panel(); }));
        }
        LinearLayout r = row(panel);
        TextView go = chip("✨ ఒక్క టచ్ సరిచేయి", false, v -> oneTouch());
        go.setTextSize(15);
        go.setBackground(Ui.round(this, Ui.GOLD, 0, 999));
        go.setTextColor(Ui.GOLD_INK);
        add(r, go);
        add(r, chip("📐 ఆటో నిటారు", false, v -> autoLevel()));
        LinearLayout r2 = row(panel);
        add(r2, chip("🌙 రాత్రి ఫోటో", doc.adj.night, v -> { doc.adj.night = !doc.adj.night; commit(); refresh(); panel(); }));
        add(r2, chip("🔍 బ్లర్ కొంచెం సరిచేయి", doc.adj.sharp >= 55, v -> { doc.adj.sharp = doc.adj.sharp >= 55 ? 0 : 60; commit(); refresh(); panel(); }));
        add(r2, chip("🌫️ గింజలు తగ్గించు", doc.adj.noise >= 40, v -> { doc.adj.noise = doc.adj.noise >= 40 ? 0 : 50; commit(); refresh(); panel(); }));
        add(r2, chip("↺ సరిచేసినవి తీసేయి", false, v -> { int look = doc.adj.look; float amt = doc.adj.lookAmt; doc.adj = new StudioFx.Adj(); doc.adj.look = look; doc.adj.lookAmt = amt; commit(); refresh(); panel(); line(""); }));
        note(panel, "✨ ఫోటోనే చూసి వెలుగు, కాంట్రాస్ట్, రంగు, గింజలు, పదును సెట్ చేస్తాను. నచ్చకపోతే ↶ లేదా 🎚️ లో మార్చుకోండి. (బాగా పాడైన / చాలా మసక ఫోటోలు AI తో బిల్డ్ 5 లో)");
        boolean on = p.sp.getBoolean(K_ADVICE, true);
        LinearLayout r3 = row(panel);
        add(r3, chip(on ? "🧠 తెరవగానే సలహా: ఆన్" : "🧠 తెరవగానే సలహా: ఆఫ్", on, v -> { p.sp.edit().putBoolean(K_ADVICE, !on).apply(); panel(); }));
        if (advice == null || advice.isEmpty()) add(r3, chip("🧠 ఇప్పుడు సలహా చెప్పు", false, v -> advise(false)));
    }

    private void oneTouch() {
        if (src == null) return;
        final StudioDoc d = doc.copy();
        d.adj = new StudioFx.Adj();
        d.layers.clear();
        d.frame = "";
        d.card = "";
        final Bitmap s = src;
        busy("✨ చూస్తున్నాను…");
        work.execute(() -> {
            Bitmap b = StudioRender.render(this, scaled(s, 500), d, null, null, false);
            int[] px = new int[b.getWidth() * b.getHeight()];
            b.getPixels(px, 0, b.getWidth(), 0, 0, b.getWidth(), b.getHeight());
            StudioFx.Fix f = StudioFx.autoFix(px, b.getWidth(), b.getHeight());
            b.recycle();
            ui.post(() -> {
                busy(null);
                int look = doc.adj.look;
                float amt = doc.adj.lookAmt;
                float[] taste = ShotSense.unpack(p.sp.getString(ProSmart.K_TASTE, ""));
                doc.adj = ShotSense.withTaste(f.adj, taste);
                doc.adj.look = look;
                doc.adj.lookAmt = amt;
                commit();
                refresh();
                panel();
                line("✨ " + String.join(" ✓  ", f.did) + " ✓" + (taste != null && taste.length >= 6 && taste[5] >= 3 ? "  🧠 మీ అలవాటు కలిపాను" : ""));
            });
        });
    }

    private void autoLevel() {
        final Bitmap s = scaled(src, 640);
        final int rot = doc.rot90;
        final boolean flip = doc.flip;
        busy("📐 గీతలు చూస్తున్నాను…");
        work.execute(() -> {
            double[] g = StudioFx.geometry(s.getWidth(), s.getHeight(), rot, flip, 0, null);
            Bitmap t = Bitmap.createBitmap((int) g[6], (int) g[7], Bitmap.Config.ARGB_8888);
            new android.graphics.Canvas(t).drawBitmap(s, StudioRender.matrix(g), new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
            int[] px = new int[t.getWidth() * t.getHeight()];
            t.getPixels(px, 0, t.getWidth(), 0, 0, t.getWidth(), t.getHeight());
            for (int i = 0; i < px.length; i++) px[i] = StudioFx.luma(px[i]);
            double deg = StudioFx.autoLevel(px, t.getWidth(), t.getHeight());
            t.recycle();
            ui.post(() -> {
                busy(null);
                if (deg == 0) { toast("📐 ఫోటో ఇప్పటికే నిటారుగా ఉంది (లేదా స్పష్టమైన గీతలు లేవు)"); return; }
                doc.deg = deg;
                commit();
                refresh();
                panel();
                line(String.format(Locale.ROOT, "📐 %.1f° నిటారు చేశాను", Math.abs(deg)));
            });
        });
    }

    // ---- ✂️ cut / turn

    private void cropPanel() {
        LinearLayout r = row(panel);
        for (int i = 0; i < StudioFx.SIZES.length; i++) {
            final int k = i;
            add(r, chip(StudioFx.SIZES[i][0], doc.size == i, v -> setSize(k)));
        }
        add(r, chip("✏️ నా సైజు", false, v -> customSize()));
        LinearLayout r2 = row(panel);
        add(r2, chip("⟳ 90°", false, v -> { doc.rot90 = (doc.rot90 + 90) % 360; fitCropToSize(); commit(); refresh(); }));
        add(r2, chip("⇋ అద్దం", doc.flip, v -> { doc.flip = !doc.flip; commit(); refresh(); panel(); }));
        add(r2, chip("📐 ఆటో నిటారు", false, v -> autoLevel()));
        add(r2, chip("↺ అసలు", false, v -> { doc.rot90 = 0; doc.flip = false; doc.deg = 0; doc.crop = new double[]{0, 0, 1, 1}; doc.size = 0; commit(); refresh(); panel(); }));
        add(r2, chip("✓ సరే", false, v -> tool("fix")));
        slider(panel, "📐 వంపు", -150, 150, (int) Math.round(doc.deg * 10), (v, done) -> { doc.deg = v / 10.0; if (done) commit(); refresh(); });
        note(panel, "మూలలు / అంచులు లాగండి, మధ్యలో పట్టుకుని జరపండి. వంపు స్లైడర్ = 0.1° చొప్పున (−15° … 15°).");
    }

    private void setSize(int k) {
        doc.size = k;
        fitCropToSize();
        commit();
        refresh();
        panel();
    }

    private void fitCropToSize() {
        if (doc.size <= 0) return;
        int[] t = StudioFx.turned(src.getWidth(), src.getHeight(), doc.rot90);
        double w = Double.parseDouble(StudioFx.SIZES[doc.size][1]), h = Double.parseDouble(StudioFx.SIZES[doc.size][2]);
        doc.crop = w < 0 ? new double[]{0, 0, 1, 1} : StudioFx.aspectCrop(t[0], t[1], w, h);
    }

    private void customSize() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        EditText w = new EditText(this), h = new EditText(this);
        w.setHint("వెడల్పు (ఉదా 3)");
        h.setHint("ఎత్తు (ఉదా 4)");
        w.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        h.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        box.addView(w, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(h, new LinearLayout.LayoutParams(0, -2, 1));
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("✏️ నా సైజు (ఆకారం: వెడల్పు × ఎత్తు)").setView(box)
                .setPositiveButton("సరే", (d, x) -> {
                    try {
                        double a = Double.parseDouble(w.getText().toString()), b = Double.parseDouble(h.getText().toString());
                        if (a <= 0 || b <= 0) return;
                        int[] t = StudioFx.turned(src.getWidth(), src.getHeight(), doc.rot90);
                        doc.size = 0;
                        doc.crop = StudioFx.aspectCrop(t[0], t[1], a, b);
                        commit();
                        refresh();
                        view.crop(doc.crop, a / b * 1.0);
                    } catch (Exception ignored) {}
                }).setNegativeButton("వద్దు", null).show();
    }

    @Override public void cropMoved(double[] crop, boolean done) {
        doc.crop = StudioFx.keepIn(crop, 0.05);
        if (done) commit();
    }

    // ---- 🎚️ light and colour

    private void adjustPanel() {
        StudioFx.Adj a = doc.adj;
        slider(panel, "☀️ వెలుగు", -100, 100, Math.round(a.light), (v, done) -> { doc.adj.light = v; if (done) commit(); refresh(); });
        slider(panel, "◐ కాంట్రాస్ట్", -100, 100, Math.round(a.contrast), (v, done) -> { doc.adj.contrast = v; if (done) commit(); refresh(); });
        slider(panel, "🌗 నీడలు", -100, 100, Math.round(a.shadows), (v, done) -> { doc.adj.shadows = v; if (done) commit(); refresh(); });
        slider(panel, "💡 మెరుపులు", -100, 100, Math.round(a.highlights), (v, done) -> { doc.adj.highlights = v; if (done) commit(); refresh(); });
        slider(panel, "🎨 రంగు", -100, 100, Math.round(a.color), (v, done) -> { doc.adj.color = v; if (done) commit(); refresh(); });
        slider(panel, "🔥 వెచ్చదనం", -100, 100, Math.round(a.warmth), (v, done) -> { doc.adj.warmth = v; if (done) commit(); refresh(); });
        slider(panel, "🔍 పదును", 0, 100, Math.round(a.sharp), (v, done) -> { doc.adj.sharp = v; if (done) commit(); refresh(); });
        slider(panel, "🌫️ గింజలు తగ్గింపు", 0, 100, Math.round(a.noise), (v, done) -> { doc.adj.noise = v; if (done) commit(); refresh(); });
    }

    // ---- 🎨 looks

    private void looksPanel() {
        List<Integer> favs = favs();
        LinearLayout r = row(panel);
        List<Integer> order = new ArrayList<>(favs);
        for (int i = 0; i < StudioFx.LOOKS.length; i++) if (!order.contains(i)) order.add(i);
        for (int i : order) {
            LinearLayout c = new LinearLayout(this);
            c.setOrientation(LinearLayout.VERTICAL);
            c.setGravity(Gravity.CENTER_HORIZONTAL);
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            if (lookThumbs != null && i < lookThumbs.length && lookThumbs[i] != null) iv.setImageBitmap(lookThumbs[i]);
            iv.setBackground(Ui.round(this, Ui.PANEL, doc.adj.look == i ? Ui.CYAN : 0, 10));
            iv.setPadding(dp(2), dp(2), dp(2), dp(2));
            iv.setClipToOutline(true);
            c.addView(iv, new LinearLayout.LayoutParams(dp(64), dp(64)));
            TextView t = Ui.text(this, (favs.contains(i) ? "⭐ " : "") + StudioFx.LOOKS[i].name, 11, doc.adj.look == i ? Ui.CYAN : Ui.TEXT);
            t.setMaxWidth(dp(80));
            t.setGravity(Gravity.CENTER);
            c.addView(t);
            final int k = i;
            c.setOnClickListener(v -> { doc.adj.look = k; if (doc.adj.lookAmt <= 0.01f) doc.adj.lookAmt = 1f; commit(); refresh(); panel(); });
            c.setOnLongClickListener(v -> { toggleFav(k); return true; });
            add(r, c);
        }
        if (lookThumbs == null) makeLookThumbs();
        slider(panel, "బలం %", 0, 100, Math.round(doc.adj.lookAmt * 100), (v, done) -> { doc.adj.lookAmt = v / 100f; if (done) commit(); refresh(); });
        LinearLayout r2 = row(panel);
        add(r2, chip(favs.contains(doc.adj.look) ? "⭐ ఇష్టాల నుంచి తీసేయి" : "⭐ ఇష్టాల్లో పెట్టు", false, v -> toggleFav(doc.adj.look)));
        add(r2, chip("💾 ఇప్పటి సెట్టింగ్ \"నా లుక్\"గా", false, v -> saveMine()));
        JSONArray mine = mine();
        for (int i = 0; i < mine.length(); i++) {
            JSONObject o = mine.optJSONObject(i);
            if (o == null) continue;
            add(r2, chip("👤 " + o.optString("name"), false, v -> {
                StudioDoc d = StudioDoc.fromJson(adjOnly(o.optJSONObject("adj")));
                doc.adj = d.adj;
                commit();
                refresh();
                panel();
            }));
        }
        note(panel, "లుక్ మీద నొక్కి పట్టుకుంటే ⭐ ఇష్టాల్లో (ముందు కనిపిస్తుంది). \"నా లుక్\" = మీ స్లైడర్లు + లుక్ ఒకేసారి, ఎప్పుడైనా ఒక్క టచ్‌లో.");
    }

    private void makeLookThumbs() {
        final StudioDoc d = forView();
        d.adj.look = 0;
        d.adj.lookAmt = 1;
        d.frame = "";
        d.card = "";
        final Bitmap s = scaled(src, 220);
        work.execute(() -> {
            Bitmap b = StudioRender.render(this, s, d, null, null, false);
            Bitmap[] out = new Bitmap[StudioFx.LOOKS.length];
            int w = b.getWidth(), h = b.getHeight();
            for (int i = 0; i < out.length; i++) {
                int[] px = new int[w * h];
                b.getPixels(px, 0, w, 0, 0, w, h);
                StudioFx.Adj a = new StudioFx.Adj();
                a.look = i;
                StudioFx.tone(px, w, h, a);
                out[i] = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
            }
            b.recycle();
            ui.post(() -> { if (destroyed) return; lookThumbs = out; if (tool.equals("looks")) panel(); });
        });
    }

    private List<Integer> favs() {
        List<Integer> l = new ArrayList<>();
        for (String s : p.sp.getString(K_FAVS, "").split(",")) try { if (!s.isEmpty()) l.add(Integer.parseInt(s)); } catch (Exception ignored) {}
        return l;
    }

    private void toggleFav(int k) {
        List<Integer> l = favs();
        if (l.contains(k)) l.remove(Integer.valueOf(k)); else l.add(0, k);
        StringBuilder b = new StringBuilder();
        for (int i : l) { if (b.length() > 0) b.append(','); b.append(i); }
        p.sp.edit().putString(K_FAVS, b.toString()).apply();
        toast(l.contains(k) ? "⭐ " + StudioFx.LOOKS[k].name + " ఇష్టాల్లో" : "ఇష్టాల నుంచి తీసేశాను");
        panel();
    }

    private static JSONObject adjOnly(JSONObject a) {
        JSONObject o = new JSONObject();
        try { o.put("adj", a); } catch (Exception ignored) {}
        return o;
    }

    private JSONArray mine() { try { return new JSONArray(p.sp.getString(K_MINE, "[]")); } catch (Exception e) { return new JSONArray(); } }

    private void saveMine() {
        EditText e = new EditText(this);
        e.setHint("ఉదా: నా బైక్ ఫోటోలు");
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("💾 \"నా లుక్\" పేరు").setView(e)
                .setPositiveButton("సేవ్", (d, w) -> {
                    String n = e.getText().toString().trim();
                    if (n.isEmpty()) return;
                    JSONArray a = mine(), out = new JSONArray();
                    try {
                        out.put(new JSONObject().put("name", n).put("adj", doc.toJson().optJSONObject("adj")));
                        for (int i = 0; i < a.length() && out.length() < 20; i++) if (!n.equals(a.optJSONObject(i).optString("name"))) out.put(a.optJSONObject(i));
                    } catch (Exception ignored) {}
                    p.sp.edit().putString(K_MINE, out.toString()).apply();
                    toast("💾 \"" + n + "\" సేవ్ అయింది");
                    panel();
                }).setNegativeButton("వద్దు", null).show();
    }

    // ---- 🔤 words / 😀 stickers

    private StudioDoc.Layer sel() {
        int i = view.selected();
        return i >= 0 && i < doc.layers.size() ? doc.layers.get(i) : null;
    }

    private void textPanel() {
        LinearLayout r = row(panel);
        add(r, chip("➕ అక్షరాలు రాయండి", false, v -> editText(null)));
        StudioDoc.Layer s = sel();
        if (s == null || !s.kind.equals("text")) {
            note(panel, "రాసిన అక్షరాలు లాగి జరపండి, రెండు వేళ్లతో పెద్దది / తిప్పండి, నొక్కితే మార్చొచ్చు. తెలుగు ఫోన్‌ తానే గీస్తుంది.");
            return;
        }
        add(r, chip("✏️ మార్చు", false, v -> editText(s)));
        add(r, chip("🗑️ తీసేయి", false, v -> { doc.layers.remove(s); view.select(-1); commit(); view.show(base, doc.layers); panel(); }));
        add(r, chip("అంచు", s.outline, v -> { s.outline = !s.outline; commit(); view.invalidate(); panel(); }));
        add(r, chip("నీడ", s.shadow, v -> { s.shadow = !s.shadow; commit(); view.invalidate(); panel(); }));
        add(r, chip("పెట్టె", s.box, v -> { s.box = !s.box; commit(); view.invalidate(); panel(); }));
        LinearLayout f = row(panel);
        List<String> fonts = StudioRender.Fonts.names(this);
        for (int i = 0; i < fonts.size(); i++) { final int k = i; add(f, chip(fonts.get(i), s.font == i, v -> { s.font = k; commit(); view.invalidate(); panel(); })); }
        colours(s, false);
        colours(s, true);
        slider(panel, "సైజు", 2, 40, Math.round(s.size * 200), (v, done) -> { s.size = v / 200f; if (done) commit(); view.invalidate(); });
    }

    private void colours(StudioDoc.Layer s, boolean edge) {
        LinearLayout r = row(panel);
        add(r, Ui.text(this, edge ? "అంచు రంగు" : "రంగు", 12, Ui.MUTED));
        for (int c : StudioRender.TEXT_COLOURS) {
            View d = new View(this);
            boolean on = (edge ? s.edge : s.color) == c;
            d.setBackground(Ui.round(this, c, on ? Ui.CYAN : 0x55FFFFFF, 999));
            d.setOnClickListener(v -> { if (edge) s.edge = c; else s.color = c; commit(); view.invalidate(); panel(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(on ? 30 : 26), dp(on ? 30 : 26));
            lp.rightMargin = dp(8);
            r.addView(d, lp);
        }
    }

    private void editText(StudioDoc.Layer s) {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        e.setMinLines(2);
        e.setHint("ఉదా: పుట్టినరోజు శుభాకాంక్షలు");
        if (s != null) e.setText(s.text);
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle(s == null ? "🔤 ఏమి రాయాలి?" : "✏️ మార్చండి").setView(e)
                .setPositiveButton("సరే", (d, w) -> {
                    String t = e.getText().toString().trim();
                    if (t.isEmpty()) return;
                    addText(s, t);
                }).setNegativeButton("వద్దు", null).show();
    }

    private void addText(StudioDoc.Layer s, String t) {
        if (s != null) s.text = t;
        else {
            StudioDoc.Layer l = new StudioDoc.Layer();
            l.text = t;
            l.font = 1;
            l.y = doc.layers.isEmpty() ? 0.82f : 0.5f;
            doc.layers.add(l);
            view.select(doc.layers.size() - 1);
        }
        commit();
        view.show(base, doc.layers);
        if (!tool.equals("text")) tool("text"); else panel();
    }

    private void stickerPanel() {
        LinearLayout r = row(panel);
        for (String e : StudioRender.STICKERS) {
            TextView t = Ui.text(this, e, 24, Color.WHITE);
            t.setPadding(dp(6), dp(2), dp(6), dp(2));
            t.setOnClickListener(v -> addLayer("emoji", e, ""));
            r.addView(t);
        }
        LinearLayout r2 = row(panel);
        for (String[] s : StudioRender.SHAPES) add(r2, chip(s[1], false, v -> addLayer("shape", "", s[0])));
        StudioDoc.Layer s = sel();
        if (s != null && !s.kind.equals("text")) {
            LinearLayout r3 = row(panel);
            add(r3, chip("🗑️ తీసేయి", false, v -> { doc.layers.remove(s); view.select(-1); commit(); view.show(base, doc.layers); panel(); }));
            add(r3, chip("నీడ", s.shadow, v -> { s.shadow = !s.shadow; commit(); view.invalidate(); panel(); }));
            if (s.kind.equals("shape")) { add(r3, chip("అంచు", s.outline, v -> { s.outline = !s.outline; commit(); view.invalidate(); panel(); })); colours(s, false); }
            slider(panel, "సైజు", 2, 60, Math.round(s.size * 200), (v, done) -> { s.size = v / 200f; if (done) commit(); view.invalidate(); });
        } else note(panel, "స్టిక్కర్ నొక్కితే మధ్యలో వస్తుంది: లాగండి, రెండు వేళ్లతో పెద్దది / తిప్పండి.");
    }

    private void addLayer(String kind, String text, String shape) {
        StudioDoc.Layer l = new StudioDoc.Layer();
        l.kind = kind;
        l.text = text;
        l.shape = shape;
        l.y = 0.5f;
        l.size = kind.equals("emoji") ? 0.09f : 0.1f;
        l.color = kind.equals("shape") ? 0xFFFF6B8B : 0xFFFFFFFF;
        l.edge = 0xFFFFFFFF;
        l.outline = kind.equals("shape");
        doc.layers.add(l);
        view.select(doc.layers.size() - 1);
        commit();
        view.show(base, doc.layers);
        panel();
    }

    @Override public void layerMoved(int index, boolean done) { if (done) { commit(); } }

    @Override public void layerTapped(int index) {
        if (index < 0) { view.select(-1); if (tool.equals("text") || tool.equals("sticker")) panel(); return; }
        StudioDoc.Layer l = doc.layers.get(index);
        if (l.kind.equals("text")) {
            if (tool.equals("text") && view.selected() == index) editText(l);
            else { view.select(index); tool("text"); }
        } else { view.select(index); if (!tool.equals("sticker")) tool("sticker"); else panel(); }
    }

    // ---- 🖼️ frames, 🎉 cards

    private void framePanel() {
        LinearLayout r = row(panel);
        for (String[] f : StudioRender.FRAMES) add(r, chip(f[1], doc.frame.equals(f[0]) && doc.card.isEmpty(), v -> { doc.frame = f[0]; removeCard(); commit(); refresh(); panel(); }));
        note(panel, "ఫ్రేమ్ ఫోటో చుట్టూ వస్తుంది. 🎉 కార్డు ఎంచుకుంటే ఫ్రేమ్ తీసేస్తాను.");
    }

    private void cardPanel() {
        LinearLayout r = row(panel);
        for (String[] c : StudioRender.CARDS) add(r, chip(c[1], doc.card.equals(c[0]), v -> setCard(c[0])));
        if (!doc.card.isEmpty()) add(r, chip("✕ కార్డు తీసేయి", false, v -> { removeCard(); commit(); refresh(); panel(); }));
        note(panel, "కార్డు మా సొంత డిజైన్. అక్షరాలు నొక్కి మార్చండి (పేరు, తేదీ…), లాగి జరపండి. 🔤 తో ఇంకా రాయొచ్చు.");
    }

    private void setCard(String id) {
        removeCard();
        doc.card = id;
        doc.frame = "";
        doc.layers.addAll(StudioRender.cardLayers(id));
        commit();
        view.select(-1);
        refresh();
        panel();
    }

    private void removeCard() {
        doc.card = "";
        for (int i = doc.layers.size() - 1; i >= 0; i--) if (doc.layers.get(i).fromCard) doc.layers.remove(i);
    }

    // ---- 🧍 background

    private void bgPanel() {
        boolean cut = !doc.cut.isEmpty() && maskKey(withBg()) != null && masks.containsKey(maskKey(withBg()));
        LinearLayout r = row(panel);
        add(r, chip("🧍 మనిషిని కట్ చేయి", doc.cut.equals("person"), v -> startCut("person", -1, -1)));
        add(r, chip("👆 వస్తువును కట్ చేయి", doc.cut.equals("thing"), v -> { pointFor = "bg"; tool("point"); }));
        if (!doc.bg.isEmpty()) add(r, chip("↺ అసలు నేపథ్యం", false, v -> { doc.bg = ""; commit(); refresh(); panel(); }));
        if (!cut) {
            note(panel, "ముందు ఎవరిని / దేన్ని ఉంచాలో ఎంచుకోండి. ఫోన్‌లోనే కట్ చేస్తుంది (₹0, నెట్ వద్దు). జుట్టు అంచుల దగ్గర కొంచెం తేడా రావొచ్చు.");
            return;
        }
        LinearLayout c = row(panel);
        for (Object[] k : StudioRender.COLOURS) {
            String id = String.format(Locale.ROOT, "color:#%06X", ((Integer) k[1]) & 0xFFFFFF);
            boolean on = doc.bg.equalsIgnoreCase(id) || (doc.bg.equals("white") && ((Integer) k[1]) == 0xFFFFFFFF);
            add(c, chip((String) k[0], on, v -> setBg(id)));
        }
        LinearLayout a = row(panel);
        add(a, chip("🌫️ వెనకాల బ్లర్", doc.bg.equals("blur"), v -> setBg("blur")));
        add(a, chip("🖼️ నా ఫోటో", doc.bg.equals("photo"), v -> pick(REQ_BG, false)));
        for (String[] k : StudioRender.ARTS) add(a, chip("✨ " + k[1], doc.bg.equals("art:" + k[0]), v -> setBg("art:" + k[0])));
        if (doc.bg.equals("blur")) note(panel, "🌫️ మెల్లగా, కావలసినంత మసక కావాలంటే 🌫️ పోర్ట్రెయిట్ టూల్ వాడండి.");
    }

    /** A new background (the portrait blur goes: one or the other). */
    private void setBg(String id) { doc.bg = id; doc.portrait = 0; commit(); refresh(); panel(); }

    private StudioDoc withBg() { StudioDoc d = doc.copy(); if (d.bg.isEmpty()) d.bg = "white"; return d; }

    /** Cut-out on the phone, then white behind until he picks. */
    private void startCut(String kind, float x, float y) {
        doc.cut = kind;
        doc.tapX = x;
        doc.tapY = y;
        makeMask(kind, x, y, () -> {
            if (doc.bg.isEmpty()) doc.bg = "white";
            doc.portrait = 0;
            commit();
            if (!tool.equals("bg")) tool("bg");
            refresh();
            panel();
        });
    }

    private void makeMask(String kind, float x, float y, Runnable then) {
        if (src == null) return;
        final String key = kind.equals("thing") ? String.format(Locale.ROOT, "thing@%.3f,%.3f", x, y) : "person";
        if (masks.containsKey(key)) { then.run(); return; }
        final Bitmap s = src;
        busy(kind.equals("thing") ? "✂️ వస్తువును కట్ చేస్తున్నాను…" : "✂️ మనిషిని కట్ చేస్తున్నాను…");
        work.execute(() -> {
            StudioRender.Mask m = null;
            String err = null;
            try { m = kind.equals("thing") ? StudioCut.thing(this, s, x, y) : StudioCut.person(this, s); }
            catch (Throwable t) { err = t.getMessage() == null ? "కట్ చేయలేకపోయాను" : t.getMessage(); }
            final StudioRender.Mask fm = m;
            final String fe = err;
            ui.post(() -> {
                busy(null);
                if (fm == null) { toast("✂️ " + fe); doc.cut = ""; doc.portrait = 0; if (doc.bg.isEmpty()) panel(); else { doc.bg = ""; refresh(); panel(); } return; }
                masks.put(key, fm);
                then.run();
            });
        });
    }

    @Override public void pointTapped(float x, float y) {
        if (!tool.equals("point")) return;
        // (the shown picture is after cutting / turning: back to the original's 0..1)
        double[] g = StudioFx.geometry(src.getWidth(), src.getHeight(), doc.rot90, doc.flip, doc.deg, doc.crop);
        double[] s = StudioFx.map(StudioFx.invert(g), x * g[6], y * g[7]);
        float sx = (float) Math.max(0, Math.min(1, s[0] / src.getWidth())), sy = (float) Math.max(0, Math.min(1, s[1] / src.getHeight()));
        if (pointFor.equals("portrait")) { tool("portrait"); startPortrait("thing", sx, sy); return; }
        tool("bg");
        startCut("thing", sx, sy);
    }

    // ---- 🙈 privacy

    private void hidePanel() {
        LinearLayout r = row(panel);
        add(r, chip("🙂 ముఖాలు వెతుకు", false, v -> find("faces")));
        add(r, chip("🚗 నంబర్ ప్లేట్లు", false, v -> find("plates")));
        add(r, chip("🏠 చిరునామాలు", false, v -> find("address")));
        if (!found.isEmpty()) add(r, chip("✅ దొరికినవన్నీ దాచు", false, v -> hideAllFound()));
        LinearLayout r2 = row(panel);
        for (int i = 0; i < 3; i++) { final int k = i; add(r2, chip(StudioFx.HIDE_NAME[i], hideStyle == k, v -> { hideStyle = k; panel(); })); }
        if (!doc.hides.isEmpty()) add(r2, chip("↺ అన్నీ చూపించు", false, v -> { doc.hides.clear(); commit(); refresh(); panel(); }));
        add(r2, chip("✓ సరే", false, v -> tool("fix")));
        note(panel, "పసుపు గీత పెట్టెలు దొరికినవి: నొక్కితే దాస్తాను (🙈), మళ్ళీ నొక్కితే చూపిస్తాను. వేలితో లాగి ఏ చోటైనా దాచొచ్చు. ఎవరి ముఖమో చెప్పను.");
    }

    /** The boxes on the screen: what is hidden (green) and what was found (yellow), 0..1 of the shown picture. */
    private void showBoxes() {
        if (src == null) return;
        List<float[]> all = new ArrayList<>();
        double[] g = StudioFx.geometry(src.getWidth(), src.getHeight(), doc.rot90, doc.flip, doc.deg, doc.crop);
        for (StudioDoc.Hide h : doc.hides) all.add(toShown(g, h));
        for (float[] f : found) if (!coveredBy(f, all)) all.add(f);
        view.boxes(all);
    }

    private float[] toShown(double[] g, StudioDoc.Hide h) {
        int W = src.getWidth(), H = src.getHeight();
        double[][] pts = {StudioFx.map(g, h.l * W, h.t * H), StudioFx.map(g, h.r * W, h.t * H), StudioFx.map(g, h.l * W, h.b * H), StudioFx.map(g, h.r * W, h.b * H)};
        double l = 1e9, t = 1e9, r = -1e9, b = -1e9;
        for (double[] p : pts) { l = Math.min(l, p[0]); r = Math.max(r, p[0]); t = Math.min(t, p[1]); b = Math.max(b, p[1]); }
        return new float[]{(float) (l / g[6]), (float) (t / g[7]), (float) (r / g[6]), (float) (b / g[7]), 1};
    }

    private StudioDoc.Hide fromShown(float[] box, String why) {
        double[] g = StudioFx.geometry(src.getWidth(), src.getHeight(), doc.rot90, doc.flip, doc.deg, doc.crop);
        double[] inv = StudioFx.invert(g);
        double l = 1e9, t = 1e9, r = -1e9, b = -1e9;
        for (double[] c : new double[][]{{box[0], box[1]}, {box[2], box[1]}, {box[0], box[3]}, {box[2], box[3]}}) {
            double[] s = StudioFx.map(inv, c[0] * g[6], c[1] * g[7]);
            l = Math.min(l, s[0]); r = Math.max(r, s[0]); t = Math.min(t, s[1]); b = Math.max(b, s[1]);
        }
        StudioDoc.Hide h = new StudioDoc.Hide();
        h.l = Math.max(0, l / src.getWidth()); h.r = Math.min(1, r / src.getWidth());
        h.t = Math.max(0, t / src.getHeight()); h.b = Math.min(1, b / src.getHeight());
        h.style = hideStyle;
        h.why = why;
        return h;
    }

    private static boolean coveredBy(float[] f, List<float[]> l) {
        for (float[] k : l) if (k[4] > 0.5f && Math.abs(k[0] - f[0]) < 0.02f && Math.abs(k[1] - f[1]) < 0.02f && Math.abs(k[2] - f[2]) < 0.02f && Math.abs(k[3] - f[3]) < 0.02f) return true;
        return false;
    }

    private void find(String what) {
        final Bitmap b = base;
        if (b == null) return;
        final Bitmap copy = b.copy(Bitmap.Config.ARGB_8888, false);
        busy(what.equals("faces") ? "🙂 ముఖాలు వెతుకుతున్నాను…" : "🔎 అక్షరాలు చదువుతున్నాను…");
        work.execute(() -> {
            List<float[]> got = new ArrayList<>();
            if (what.equals("faces")) got.addAll(StudioSee.faces(copy));
            else {
                StudioSee.Words w = StudioSee.words(copy);
                for (int i = 0; i < w.lines.size(); i++) {
                    String s = w.lines.get(i);
                    if (what.equals("plates") ? StudioFx.isPlate(s) : StudioFx.isAddress(s)) got.add(w.boxes.get(i));
                }
            }
            copy.recycle();
            ui.post(() -> {
                busy(null);
                found.clear();
                found.addAll(got);
                showBoxes();
                panel();
                String n = what.equals("faces") ? "ముఖాలు" : what.equals("plates") ? "నంబర్ ప్లేట్లు" : "చిరునామాలు";
                line(got.isEmpty() ? n + " దొరకలేదు. వేలితో లాగి దాచొచ్చు." : got.size() + " " + n + " దొరికాయి: పసుపు పెట్టెలు నొక్కితే దాస్తాను.");
            });
        });
    }

    private void hideAllFound() {
        for (float[] f : found) doc.hides.add(fromShown(f, "found"));
        found.clear();
        commit();
        refresh();
        panel();
    }

    @Override public void boxTapped(int index, float[] box) {
        if (index < 0) { doc.hides.add(fromShown(box, "finger")); commit(); refresh(); return; }
        int hidden = doc.hides.size();
        if (index < hidden) { doc.hides.remove(index); commit(); refresh(); return; }
        doc.hides.add(fromShown(box, "found"));
        found.remove(box);
        for (int i = found.size() - 1; i >= 0; i--) if (found.get(i)[0] == box[0] && found.get(i)[1] == box[1]) found.remove(i);
        commit();
        refresh();
    }

    // ---- ↔️ before / after

    private void comparePanel() {
        LinearLayout r = row(panel);
        add(r, chip("💾 ముందు-తర్వాత ఫోటోగా సేవ్", false, v -> saveBeforeAfter()));
        add(r, chip("✓ సరే", false, v -> tool("fix")));
        note(panel, "తెల్ల గీతను లాగి చూడండి: ఎడమ = అసలు, కుడి = మార్చినది.");
    }

    private void saveBeforeAfter() {
        final StudioDoc after = doc.copy(), before = new StudioDoc();
        before.rot90 = doc.rot90; before.flip = doc.flip; before.deg = doc.deg; before.crop = doc.crop.clone();
        final Uri u = uri;
        final StudioRender.Aids aids = aidsNow(after);
        aids.bgPhoto = bgPhoto;
        busy("💾 ముందు-తర్వాత తయారు చేస్తున్నాను…");
        work.execute(() -> {
            try {
                Bitmap s = StudioRender.decode(this, u, 4_000_000L);
                Bitmap b1 = StudioRender.render(this, s, before, null, null, false);
                aids.patches = after.heals.isEmpty() ? null : StudioRender.patches(s, after.heals, 900);
                Bitmap b2 = StudioRender.render(this, s, after, aids, false, false);
                s.recycle();
                freePatches(aids);
                Bitmap ba = StudioRender.beforeAfter(b1, b2);
                b1.recycle();
                b2.recycle();
                byte[] jpg = StudioRender.jpeg(ba, 92);
                if (touchedEdit(after)) jpg = StudioRender.mark(jpg, StudioRender.TOUCH_MARK);
                Uri out = StudioRender.save(this, jpg, "studio_before_after_" + StudioRender.stamp() + ".jpg");
                ba.recycle();
                ui.post(() -> { busy(null); toast("💾 ముందు-తర్వాత ఫోటో Pictures/Jarvis/studio లో"); offerShare(out); });
            } catch (Throwable t) { ui.post(() -> { busy(null); toast("సేవ్ కాలేదు"); }); }
        });
    }

    // ================================================================ 📱 build 4: on-phone AI (₹0, nothing leaves the phone)

    /** The aids known on the screen side (the cut-out, the depth, the faces); healed pieces are made for each size. */
    private StudioRender.Aids aidsNow(StudioDoc d) {
        String k = maskKey(d);
        StudioRender.Aids a = new StudioRender.Aids(k == null ? null : masks.get(k), null);
        a.depth = depth;
        a.faces = faces;
        return a;
    }

    private static void freePatches(StudioRender.Aids a) {
        if (a.patches == null) return;
        for (StudioRender.Patch p : a.patches) if (p != null) p.bmp.recycle();
        a.patches = null;
    }

    /** A copy with 😊 touch-up (marked inside, so 🪪 passport photos refuse it). */
    private boolean touchedEdit(StudioDoc d) { List<StudioRender.Skin> f = faces; return d.touch > 0.5f && f != null && !f.isEmpty(); }

    // ---- 🧠 advice when a photo opens

    private void advise(boolean auto) {
        if (src == null || (auto && !p.sp.getBoolean(K_ADVICE, true))) return;
        final Bitmap s = src;
        final Uri my = uri;
        final int[] orig = origSize;
        if (!auto) busy("🧠 ఫోటో చూస్తున్నాను…");
        work.execute(() -> {
            Bitmap sm = scaled(s, 500);
            int w = sm.getWidth(), h = sm.getHeight();
            int[] px = new int[w * h];
            sm.getPixels(px, 0, w, 0, 0, w, h);
            if (sm != s) sm.recycle();
            StudioFx.Fix f = StudioFx.autoFix(px, w, h);
            Bitmap lv = scaled(s, 640);
            int lw = lv.getWidth(), lh = lv.getHeight();
            int[] g = new int[lw * lh];
            lv.getPixels(g, 0, lw, 0, 0, lw, lh);
            if (lv != s) lv.recycle();
            for (int i = 0; i < g.length; i++) g[i] = StudioFx.luma(g[i]);
            double deg = StudioFx.autoLevel(g, lw, lh);
            List<StudioAi.Advice> ad = StudioAi.advice(f, deg, orig[0], orig[1]);
            ui.post(() -> {
                if (!auto) busy(null);
                if (my != uri || destroyed) return;
                if (docLock != null) { if (!auto) toast("📄 పత్రంలో మార్పులు చేయను"); return; }
                advice = ad;
                adviceFix = f;
                if (ad.isEmpty()) line("🧠 ఫోటో బాగుంది ✓ (వెలుగు, నిటారు, పదును అన్నీ సరిగ్గా ఉన్నాయి)");
                else {
                    StringBuilder b = new StringBuilder("🧠 ");
                    for (int i = 0; i < ad.size(); i++) b.append(i == 0 ? "" : " · ").append(ad.get(i).text);
                    line(b + ". కింద ✅ నొక్కితే సరిచేస్తాను.");
                }
                if (tool.equals("fix")) panel();
            });
        });
    }

    private static String fixName(String id) {
        switch (id) {
            case "dark": return "☀️ వెలుగు పెంచు";
            case "bright": return "🌤️ వెలుగు తగ్గించు";
            case "tilt": return "📐 నిటారు";
            case "flat": return "◐ కాంట్రాస్ట్";
            case "noise": return "🌫️ గింజలు తగ్గించు";
            case "soft": return "🔍 పదును";
            case "cast": return "🎨 రంగు సరిచేయి";
            case "small": return "🔍 2× పెద్దది";
            default: return id;
        }
    }

    /** One advice (or all, only = null) done in one tap; ↶ takes it back. */
    private void applyAdvice(String only) {
        if (advice == null || adviceFix == null) return;
        StudioFx.Adj a = adviceFix.adj;
        boolean level = false;
        List<String> did = new ArrayList<>();
        List<StudioAi.Advice> left = new ArrayList<>();
        for (StudioAi.Advice x : advice) {
            if (only != null && !only.equals(x.id)) { left.add(x); continue; }
            switch (x.id) {
                case "dark": case "bright": doc.adj.light = a.light; doc.adj.shadows = a.shadows; doc.adj.highlights = a.highlights; if (a.night) doc.adj.night = true; break;
                case "flat": doc.adj.contrast = Math.max(doc.adj.contrast, a.contrast); break;
                case "noise": doc.adj.noise = Math.max(doc.adj.noise, a.noise); break;
                case "soft": doc.adj.sharp = Math.max(doc.adj.sharp, Math.max(35, a.sharp)); break;
                case "cast": doc.adj.warmth = a.warmth; break;
                case "tilt": level = true; break;
                case "small": doc.up2 = true; break;
            }
            did.add(fixName(x.id));
        }
        advice = left;
        boolean other = !(did.size() == 1 && level);
        if (other) { commit(); refresh(); }
        panel();
        line("🧠 " + String.join(" ✓  ", did) + " ✓" + (doc.up2 && (only == null || only.equals("small")) ? "  (🔍 పెద్దది సేవ్ చేసినప్పుడు)" : "") + ". నచ్చకపోతే ↶");
        if (level) autoLevel();
    }

    // ---- 🌫️ portrait blur after the shot

    private void portraitPanel() {
        LinearLayout r = row(panel);
        boolean on = doc.portrait > 0.5f;
        add(r, chip("🧍 మనిషి షార్ప్‌గా", on && doc.cut.equals("person"), v -> startPortrait("person", -1, -1)));
        add(r, chip("👆 వస్తువు షార్ప్‌గా", on && doc.cut.equals("thing"), v -> { pointFor = "portrait"; tool("point"); }));
        if (on) add(r, chip("↺ బ్లర్ తీసేయి", false, v -> { doc.portrait = 0; commit(); refresh(); panel(); }));
        if (!on) {
            note(panel, "ఎవరు / ఏది షార్ప్‌గా ఉండాలో ఎంచుకోండి: మిగతాది మెల్లగా మసకబారుతుంది, ఖరీదైన కెమెరా లాగా (ఫోన్‌లోనే, ₹0). జుట్టు అంచుల దగ్గర కొంచెం తేడా రావొచ్చు.");
            return;
        }
        slider(panel, "🌫️ బ్లర్ ఎంత", 5, 100, Math.round(doc.portrait), (v, done) -> { doc.portrait = v; if (done) commit(); refresh(); });
        LinearLayout r2 = row(panel);
        add(r2, chip(doc.pDepth ? "📏 దూరాన్ని బట్టి: ఆన్" : "📏 దూరాన్ని బట్టి మసక", doc.pDepth, v -> toggleDepth()));
        note(panel, doc.pDepth ? "📏 ఫోన్‌లోని లోతు మోడల్: దగ్గరవి తక్కువ, దూరంవి ఎక్కువ మసక."
                : "📏 ఆన్ చేస్తే దూరంగా ఉన్నవి ఎక్కువ మసకబారుతాయి (ఫోన్‌లోని లోతు మోడల్, ఒక్కసారి " + DepthMap.sizeMb() + " MB).");
    }

    /** Who stays sharp (cut out on the phone), then the blur (the new background goes: one or the other). */
    private void startPortrait(String kind, float x, float y) {
        doc.cut = kind;
        doc.tapX = x;
        doc.tapY = y;
        makeMask(kind, x, y, () -> {
            doc.bg = "";
            if (doc.portrait <= 0.5f) doc.portrait = 60;
            commit();
            if (!tool.equals("portrait")) tool("portrait");
            refresh();
            panel();
        });
    }

    private void toggleDepth() {
        if (doc.pDepth) { doc.pDepth = false; commit(); refresh(); panel(); return; }
        Runnable on = () -> { doc.pDepth = true; commit(); refresh(); panel(); };
        if (depth != null) { on.run(); return; }
        if (DepthMap.ready(this)) { makeDepth(on); return; }
        ask("📏 దీనికి ఫోన్‌లోనే పనిచేసే లోతు మోడల్ ఒక్కసారి కావాలి (" + DepthMap.sizeMb() + " MB, Wi-Fi మంచిది). తర్వాత ఎప్పుడూ నెట్ లేకుండా, ₹0. ఫోటో ఎక్కడికీ వెళ్ళదు. తెచ్చుకోనా?",
                "తెచ్చుకో", () -> makeDepth(on), "వద్దు", null);
    }

    private void makeDepth(Runnable then) {
        if (src == null) return;
        final Bitmap s = src;
        final Uri my = uri;
        busy("📏 లోతు చూస్తున్నాను…");
        work.execute(() -> {
            StudioRender.Depth dd = null;
            try {
                DepthMap.ensure(this, t -> ui.post(() -> busy(t)));
                try (DepthMap dm = new DepthMap(this)) {
                    dd = new StudioRender.Depth(Parallax.smooth(dm.runFull(s), dm.width(), dm.height(), 1), dm.width(), dm.height());
                }
            } catch (Throwable ignored) {}
            final StudioRender.Depth fd = dd;
            ui.post(() -> {
                busy(null);
                if (my != uri || destroyed) return;
                if (fd == null) { toast("📏 లోతు మోడల్ రాలేదు / పనిచేయలేదు. నెట్ చూసి మళ్ళీ ప్రయత్నించండి."); return; }
                depth = fd;
                then.run();
            });
        });
    }

    // ---- 🧽 erase / 🩹 spots

    private float brushPx() {
        float[] sizes = tool.equals("spot") ? new float[]{5, 9, 15} : new float[]{9, 18, 32};
        return dp(sizes[Math.max(0, Math.min(2, brushSize))]);
    }

    private void healPanel(boolean spot) {
        String kind = spot ? "spot" : "erase";
        LinearLayout r = row(panel);
        String[] names = {"చిన్న", "మధ్య", "పెద్ద"};
        for (int i = 0; i < 3; i++) { final int k = i; add(r, chip("🖌️ " + names[i], brushSize == k, v -> { brushSize = k; view.brush(brushPx()); panel(); })); }
        int n = 0;
        for (StudioDoc.Heal h : doc.heals) if (h.kind.equals(kind)) n++;
        LinearLayout r2 = row(panel);
        if (n > 0) add(r2, chip("↶ చివరిది తీసేయి", false, v -> removeHeals(kind, false)));
        if (n > 0) add(r2, chip("↺ అన్నీ తీసేయి (" + n + ")", false, v -> removeHeals(kind, true)));
        add(r2, chip("✓ సరే", false, v -> tool("fix")));
        note(panel, spot ? "🩹 మచ్చ / దుమ్ము మీద ఒకసారి నొక్కండి; గీత అయితే దాని మీద వేలితో గీయండి. రెండు వేళ్ళతో పెద్దగా (జూమ్) చేసి చూడొచ్చు. చుట్టూ ఉన్న చర్మం / రంగుతో నింపుతాను."
                : "🧽 తీసేయాల్సిన చిన్న వస్తువు మీద వేలితో రంగు వేయండి (ఎరుపు). వదలగానే చుట్టూ ఉన్నదానితో నింపుతాను. రెండు వేళ్ళతో జూమ్. పెద్దవి (కరెంట్ వైర్లు, నడిచే మనుషులు) బిల్డ్ 5 AI తో బాగుంటాయి.");
    }

    private void removeHeals(String kind, boolean all) {
        for (int i = doc.heals.size() - 1; i >= 0; i--) {
            if (!doc.heals.get(i).kind.equals(kind)) continue;
            doc.heals.remove(i);
            if (!all) break;
        }
        commit();
        refresh();
        panel();
    }

    @Override public void strokeDone(float[] pts, float rN) {
        if (tool.equals("ai") && pts.length >= 2) { // 🖼️ the AI eraser's red strokes stay until it runs
            float[] m = new float[pts.length + 1];
            m[0] = rN;
            System.arraycopy(pts, 0, m, 1, pts.length);
            aiStrokes.add(m);
            view.marks(aiStrokes);
            panel();
            return;
        }
        if (src == null || !(tool.equals("erase") || tool.equals("spot")) || pts.length < 2) return;
        int W = src.getWidth(), H = src.getHeight();
        double[] g = StudioFx.geometry(W, H, doc.rot90, doc.flip, doc.deg, doc.crop);
        double[] inv = StudioFx.invert(g);
        StudioDoc.Heal h = new StudioDoc.Heal();
        h.kind = tool;
        h.pts = new float[pts.length];
        for (int i = 0; i + 1 < pts.length; i += 2) {
            double[] q = StudioFx.map(inv, pts[i] * g[6], pts[i + 1] * g[7]);
            h.pts[i] = (float) Math.max(0, Math.min(1, q[0] / W));
            h.pts[i + 1] = (float) Math.max(0, Math.min(1, q[1] / H));
        }
        double scale = Math.sqrt(Math.abs(g[0] * g[4] - g[1] * g[3])); // (shown pixels per original pixel)
        h.r = (float) (rN * g[6] / Math.max(1e-6, scale) / Math.max(W, H));
        doc.heals.add(h);
        commit();
        healBusy = true;
        busy(tool.equals("spot") ? "🩹 సరిచేస్తున్నాను…" : "🧽 చుట్టూ ఉన్నదానితో నింపుతున్నాను…");
        refresh();
        panel();
    }

    // ---- 😊 a light, natural touch-up

    private void findSkin() {
        if (src == null || facesBusy) return;
        facesBusy = true;
        final Bitmap s = src;
        final Uri my = uri;
        work.execute(() -> {
            Bitmap sm = scaled(s, 1600);
            List<StudioRender.Skin> fs = StudioSee.skin(sm);
            if (sm != s) sm.recycle();
            ui.post(() -> {
                if (my != uri || destroyed) return;
                facesBusy = false;
                faces = fs;
                if (tool.equals("touch")) panel();
                if (doc.touch > 0.5f) refresh();
            });
        });
    }

    private void touchPanel() {
        if (faces == null) { note(panel, "😊 ముఖాలు చూస్తున్నాను…"); findSkin(); return; }
        if (faces.isEmpty()) { note(panel, "😊 ఈ ఫోటోలో ముఖం కనిపించలేదు (చాలా చిన్నగా / పక్కకి ఉన్నా రాదు)."); return; }
        slider(panel, "😊 టచ్-అప్", 0, 100, Math.round(doc.touch), (v, done) -> { doc.touch = v; if (done) commit(); refresh(); });
        LinearLayout r = row(panel);
        add(r, chip("🙂 కొంచెం", Math.round(doc.touch) == 30, v -> { doc.touch = 30; commit(); refresh(); panel(); }));
        add(r, chip("😊 మధ్యస్థం", Math.round(doc.touch) == 55, v -> { doc.touch = 55; commit(); refresh(); panel(); }));
        add(r, chip("↺ వద్దు", doc.touch <= 0.5f, v -> { doc.touch = 0; commit(); refresh(); panel(); }));
        note(panel, faces.size() + (faces.size() == 1 ? " ముఖం" : " ముఖాలు") + ": చర్మం కొంచెం మెత్తగా, కొంచెం వెలుగు మాత్రమే. ముఖం ఆకారం, కళ్ళు, రంగు మారవు; ఎవరి ముఖమో చెప్పను. "
                + "ఈ కాపీలను 🪪 పాస్‌పోర్ట్ ఫోటోకి వాడను (అక్కడ అసలు ఫోటోనే).");
    }

    // ---- 🔍 the save made bigger

    private void bigPanel() {
        int ow0 = origSize[0], oh0 = origSize[1];
        if (ow0 <= 0 || oh0 <= 0) { ow0 = src.getWidth(); oh0 = src.getHeight(); }
        double k = Math.min(1, Math.sqrt(StudioRender.FULL_MAX / ((double) ow0 * oh0)));
        int fw = (int) Math.round(ow0 * k), fh = (int) Math.round(oh0 * k);
        double[] g = StudioFx.geometry(fw, fh, doc.rot90, doc.flip, doc.deg, doc.crop);
        int ow = (int) g[6], oh = (int) g[7];
        double f = StudioAi.upFactor(ow, oh, StudioRender.UP_MAX);
        if (f <= 1) {
            note(panel, "🔍 ఈ ఫోటో ఇప్పటికే పెద్దది (" + ow + " × " + oh + "): ఇంకా పెంచితే మెరుగవదు.");
            if (doc.up2) add(row(panel), chip("↺ పెద్దది వద్దు", false, v -> { doc.up2 = false; commit(); panel(); }));
            return;
        }
        int nw = (int) Math.round(ow * f), nh = (int) Math.round(oh * f);
        LinearLayout r = row(panel);
        add(r, chip(doc.up2 ? "🔍 సేవ్‌లో పెద్దది: ఆన్" : "🔍 సేవ్‌లో పెద్దది చేయి", doc.up2, v -> { doc.up2 = !doc.up2; commit(); panel(); }));
        note(panel, String.format(Locale.ROOT, "ఇప్పుడు %d × %d → 💾 సేవ్‌లో %d × %d (%.1f×). ", ow, oh, nw, nh, f)
                + "ఫోన్‌లోనే మెల్లగా పెంచి కొంచెం పదును పెడుతుంది: ప్రింట్ / పెద్ద స్క్రీన్‌కి బాగుంటుంది. అసలు ఫోటోలో లేని వివరాలు రావు; బాగా స్పష్టమైన 4× బిల్డ్ 5 AI లో.");
    }

    // ---- 🎞️ the edit as a 3D photo

    private void photo3d() {
        if (src == null) return;
        final StudioDoc d = doc.copy();
        final Bitmap s = src;
        final StudioRender.Aids aids = aidsNow(d);
        aids.bgPhoto = bgPhoto;
        final Map<String, StudioRender.Patch> cache = patchCache;
        busy("🎞️ 3D కోసం తయారు చేస్తున్నాను…");
        work.execute(() -> {
            try {
                if (!d.heals.isEmpty()) aids.patches = cachedPatches(s, d.heals, cache);
                Bitmap b = StudioRender.render(this, s, d, aids, false, false);
                File f = new File(getCacheDir(), "studio3d_" + System.currentTimeMillis() + ".jpg");
                try (FileOutputStream o = new FileOutputStream(f)) { b.compress(Bitmap.CompressFormat.JPEG, 92, o); }
                b.recycle();
                ui.post(() -> { busy(null); if (!destroyed) Photo3DActivity.openPhoto(this, f); });
            } catch (Throwable t) { ui.post(() -> { busy(null); toast("🎞️ 3D ఫోటో తయారు కాలేదు"); }); }
        });
    }


    // ================================================================ 🖼️ build 5: picture AI (paid, his tap, his AI)

    private void aiMode() {
        PhotoAiJobs.Job j = PhotoAiJobs.job(aiJob);
        if (aiA != null) { showAiResult(); return; }
        view.labels("ముందు", "తర్వాత");
        if (j != null && j.kind == PhotoAiJobs.MASK) {
            view.mode(StudioView.PAINT);
            view.brush(dp(new float[]{9, 18, 32}[Math.max(0, Math.min(2, brushSize))]));
            view.marks(aiStrokes);
            view.hint("🧽 తీసేయాల్సినవాటి మీద ఎరుపు రంగు వేయండి");
        } else view.mode(StudioView.EDIT);
    }

    private void showAiResult() {
        if (aiA == null) return;
        if (aiB != null) {
            view.mode(StudioView.COMPARE);
            view.labels("A", "B");
            view.before(aiA.shown);
            view.show(aiB.shown, null);
            return;
        }
        boolean same = aiBefore != null && Math.abs(aiBefore.getWidth() / (float) aiBefore.getHeight() - aiA.shown.getWidth() / (float) aiA.shown.getHeight()) < 0.03f;
        if (same) {
            view.mode(StudioView.COMPARE);
            view.labels("ముందు", "AI తర్వాత");
            view.before(aiBefore);
        } else view.mode(StudioView.EDIT);
        view.show(aiA.shown, null);
    }

    /** The picture's size for this job on this AI (the edit as it is, fitted to what that AI takes; ↔️ with its new edges). */
    private int[] aiSize(PhotoAiJobs.Job j, String id) {
        int ow0 = origSize[0], oh0 = origSize[1];
        if (ow0 <= 0 || oh0 <= 0) { ow0 = src.getWidth(); oh0 = src.getHeight(); }
        double k = Math.min(1, Math.sqrt(StudioRender.FULL_MAX / ((double) ow0 * oh0)));
        double[] g = StudioFx.geometry((int) Math.round(ow0 * k), (int) Math.round(oh0 * k), doc.rot90, doc.flip, doc.deg, doc.crop);
        String co = PhotoAiJobs.company(id), m = PhotoAiJobs.model(id);
        int[] f = j.kind == PhotoAiJobs.SEE ? PhotoAiJobs.fit((int) g[6], (int) g[7], 1_700_000L, 1280)
                : PhotoAiJobs.fit((int) g[6], (int) g[7], PhotoAiJobs.maxPixels(co, m, j), PhotoAiJobs.maxSide(co, m));
        if (j.kind == PhotoAiJobs.PAD) { int[] pd = PhotoAiJobs.padding(f[0], f[1], aiOption); return new int[]{pd[0], pd[1]}; }
        return f;
    }

    private double aiEstimate(PhotoAiJobs.Job j, String id) {
        if (j.kind != PhotoAiJobs.SEE && id.isEmpty()) return -1;
        int[] sz = aiSize(j, id);
        return PhotoAi.estimate(this, p, id, j, sz[0], sz[1], j.kind == PhotoAiJobs.MULTI ? Math.max(2, aiGroup.size()) : 1);
    }

    private void aiPanel() {
        if (aiA != null) { aiResultPanel(); return; }
        PhotoAiJobs.Job j = PhotoAiJobs.job(aiJob);
        if (j == null) { aiJob = "repair"; j = PhotoAiJobs.job(aiJob); }
        LinearLayout r = row(panel);
        for (PhotoAiJobs.Job k : PhotoAiJobs.JOBS)
            add(r, chip(k.name, k.id.equals(aiJob), v -> { aiJob = k.id; aiOption = k.options == null ? "" : k.options[0][0]; aiStrokes.clear(); view.marks(aiStrokes); tool("ai"); }));
        note(panel, j.help);
        final PhotoAiJobs.Job jj = j;
        String id = j.kind == PhotoAiJobs.SEE ? "" : PhotoAi.chosen(p, j);
        if (j.kind == PhotoAiJobs.SEE) note(panel, "👁️ మీ Jarvis మెదడు (" + p.model() + ") చూసి తెలుగులో చెబుతుంది.");
        else {
            LinearLayout mr = row(panel);
            add(mr, chip(id.isEmpty() ? "🤖 AI ఎంచుకోండి (🔁 జాబితా)" : "🤖 " + PhotoAi.label(id) + "  🔁", id.isEmpty(), v -> pickAi(jj, false)));
            if (!p.sp.getString(PhotoAi.K_JOB + j.id, "").isEmpty()) add(mr, chip("↺ ఖాళీ చేయి", false, v -> { p.sp.edit().remove(PhotoAi.K_JOB + jj.id).apply(); panel(); }));
            if (PhotoAi.fromWorkshop(p, j)) note(panel, "(ఈ పని పెట్టె ఖాళీ: 🛠️ వర్క్‌షాప్ \"స్టూడియో ఫోటో AI\" (" + PhotoAiJobs.model(id) + ") వాడతాను. వేరేది కావాలంటే 🤖 నొక్కండి.)");
        }
        if (j.options != null) {
            LinearLayout or = row(panel);
            for (String[] o : j.options) add(or, chip(o[1], o[0].equals(aiOption), v -> { aiOption = o[0]; panel(); }));
            if (j.id.equals("style")) {
                for (String[] sv : PhotoAiJobs.unpack(p.sp.getString(PhotoAi.K_SAVED + "style", "")))
                    add(or, chip("👤 " + sv[0], sv[1].equals(aiOption), v -> { aiOption = sv[1]; panel(); }));
                add(or, chip("💾 నా శైలి దాచు", false, v -> saveWords("style")));
            }
        }
        if (j.words) {
            LinearLayout wr = row(panel);
            add(wr, chip(aiWords.isEmpty() ? (j.id.equals("words") ? "✏️ ఏం మార్చాలో రాయండి" : "✏️ రంగు సూచనలు (కావాలంటే)") : "✏️ " + aiWords, aiWords.isEmpty() && j.id.equals("words"), v -> askWords(jj)));
            if (!aiWords.isEmpty()) {
                add(wr, chip("✕", false, v -> { aiWords = ""; panel(); }));
                add(wr, chip("💾 దాచు", false, v -> saveWords(jj.id)));
            }
            for (String[] sv : PhotoAiJobs.unpack(p.sp.getString(PhotoAi.K_SAVED + j.id, "")))
                add(wr, chip("👤 " + sv[0], sv[1].equals(aiWords), v -> { aiWords = sv[1]; panel(); }));
        }
        if (j.kind == PhotoAiJobs.MASK) {
            LinearLayout br = row(panel);
            String[] names = {"చిన్న", "మధ్య", "పెద్ద"};
            for (int i = 0; i < 3; i++) { final int k = i; add(br, chip("🖌️ " + names[i], brushSize == k, v -> { brushSize = k; aiMode(); panel(); })); }
            if (!aiStrokes.isEmpty()) {
                add(br, chip("↶ చివరిది", false, v -> { aiStrokes.remove(aiStrokes.size() - 1); view.marks(aiStrokes); panel(); }));
                add(br, chip("↺ రంగు తీసేయి (" + aiStrokes.size() + ")", false, v -> { aiStrokes.clear(); view.marks(aiStrokes); panel(); }));
            }
        }
        if (j.kind == PhotoAiJobs.MULTI) {
            LinearLayout gr = row(panel);
            add(gr, chip("📷 ఫోటోలు ఎంచుకో (2–5, ఒకే నిమిషం)", aiGroup.size() < 2, v -> pick(REQ_GROUP, true)));
            note(panel, aiGroup.isEmpty() ? "మొదటి ఫోటో ఆధారంగా చేస్తుంది. ఫోటోలు 3 నిమిషాల్లోపు తీసినవే (ఫోటోలోని సమయం చూస్తాను)." : aiGroup.size() + " ఫోటోలు ఎంచుకున్నారు.");
        }
        double est = aiEstimate(j, id);
        LinearLayout gor = row(panel);
        TextView go = chip("▶️ AI తో చేయి · " + (est < 0 ? (id.isEmpty() && j.kind != PhotoAiJobs.SEE ? "ముందు AI ఎంచుకోండి" : "ధర తెలియదు") : "సుమారు " + PhotoAiJobs.rupees(est)), false, v -> aiStart(null, false, false));
        go.setTextSize(15);
        go.setBackground(Ui.round(this, Ui.GOLD, 0, 999));
        go.setTextColor(Ui.GOLD_INK);
        add(gor, go);
        note(panel, "అక్షరాలు / ఫ్రేమ్ / కార్డు AI కి పంపను (తర్వాత మళ్ళీ వేయొచ్చు). ఈ ఒక్క ఫోటో మీరు ఎంచుకున్న AI కంపెనీకి మాత్రమే వెళ్తుంది; Jarvis ఎక్కడా దాచదు. "
                + "ఖర్చు మీరు నొక్కితేనే. " + Workshop.spendLine(this, p));
    }

    private void aiResultPanel() {
        LinearLayout r = row(panel);
        if (aiB == null) {
            TextView keep = chip("✅ ఉంచు (కొత్త కాపీ)", false, v -> aiKeep(aiA));
            keep.setBackground(Ui.round(this, Ui.GOLD, 0, 999));
            keep.setTextColor(Ui.GOLD_INK);
            add(r, keep);
            add(r, chip("⚖️ ఇంకో AI తో పోల్చు", false, v -> pickAi(PhotoAiJobs.job(aiJob), true)));
            add(r, chip("🔁 మళ్ళీ", false, v -> aiStart(aiA.id, false, false)));
            add(r, chip("✕ వద్దు", false, v -> aiDiscard()));
            note(panel, "🖼️ " + PhotoAi.label(aiA.id) + " · ఖర్చు " + (aiA.rupees < 0 ? "తెలియదు" : "సుమారు " + PhotoAiJobs.rupees(aiA.rupees))
                    + ". తెల్ల గీత లాగి ముందు / తర్వాత చూడండి. ముఖాలు మారితే ✕ లేదా ⚖️ తో వేరే AI. అసలు ఫోటో అలాగే ఉంది.");
        } else {
            add(r, chip("⬅️ A ఉంచు", false, v -> aiKeep(aiA)));
            add(r, chip("➡️ B ఉంచు", false, v -> aiKeep(aiB)));
            add(r, chip("✕ రెండూ వద్దు", false, v -> aiDiscard()));
            note(panel, "A = " + PhotoAi.label(aiA.id) + " (" + PhotoAiJobs.rupees(aiA.rupees) + ")\nB = " + PhotoAi.label(aiB.id) + " (" + PhotoAiJobs.rupees(aiB.rupees) + ")\nతెల్ల గీత లాగి పోల్చండి.");
        }
    }

    /** 🔁 The models of every company he has a key for that can do this job (his pick; second = ⚖️ just this once). */
    private void pickAi(PhotoAiJobs.Job j, boolean second) {
        if (j == null || j.kind == PhotoAiJobs.SEE || src == null) return;
        final int[] sz = aiSize(j, "");
        final int images = j.kind == PhotoAiJobs.MULTI ? Math.max(2, aiGroup.size()) : 1;
        busy("🔁 AI ల జాబితా తెస్తున్నాను…");
        new Thread(() -> {
            StringBuilder probs = new StringBuilder();
            List<PhotoAi.Choice> cs = PhotoAi.choices(this, p, j, sz[0], sz[1], images, probs);
            ui.post(() -> {
                busy(null);
                if (destroyed) return;
                if (cs.isEmpty()) {
                    new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("🤖 ఈ పనికి AI దొరకలేదు")
                            .setMessage((probs.length() > 0 ? probs.toString().trim() + "\n\n" : "")
                                    + "⚙️ → 📸 ఫోటో స్టూడియో AI / Jarvis మెదడు లో OpenAI, Gemini, Venice, fal.ai లేదా Stability key ఒకటి పెట్టండి (మీరే టైప్ చేయాలి).")
                            .setPositiveButton("సరే", null).show();
                    return;
                }
                if (probs.length() > 0) toast(probs.toString().trim());
                String[] items = new String[cs.size()];
                for (int i = 0; i < items.length; i++) items[i] = cs.get(i).label;
                new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                        .setTitle(second ? "⚖️ పోల్చడానికి రెండో AI (చౌకది పైన)" : j.name + ": AI ఎంచుకోండి (చౌకది పైన)")
                        .setItems(items, (d, i) -> {
                            if (second) aiStart(cs.get(i).id, true, false);
                            else { p.sp.edit().putString(PhotoAi.K_JOB + j.id, cs.get(i).id).apply(); panel(); }
                        }).setNegativeButton("వద్దు", null).show();
            });
        }, "jarvis-photo-ai-list").start();
    }

    private void askWords(PhotoAiJobs.Job j) {
        EditText e = new EditText(this);
        e.setText(aiWords);
        e.setHint(j.id.equals("color") ? "ఉదా: చొక్కా నీలం, చీర ఎరుపు" : "ఉదా: వెనకాల గోడ తెల్లగా చేయి");
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle(j.id.equals("color") ? "🎨 రంగు సూచనలు" : "🪄 ఏం మార్చాలి?").setView(e)
                .setPositiveButton("సరే", (d, w) -> {
                    String t = e.getText().toString().trim();
                    String why = PhotoAiJobs.refused(t);
                    if (why != null) { refuse(why); return; }
                    aiWords = t;
                    panel();
                }).setNegativeButton("వద్దు", null).show();
    }

    private void refuse(String why) {
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("🙏 ఇది చేయను").setMessage(why).setPositiveButton("సరే", null).show();
    }

    /** 💾 His wording kept under a name (🪄 words / 🎨 colour notes / 🎭 his own style). */
    private void saveWords(String jobId) {
        String words = jobId.equals("style") ? "" : aiWords;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(4), dp(16), 0);
        EditText name = new EditText(this);
        name.setHint("పేరు (ఉదా: నా బ్లూ లుక్)");
        box.addView(name);
        EditText w = new EditText(this);
        w.setHint("శైలి మాటలు (ఉదా: పాత తెలుగు సినిమా పోస్టర్ రంగులు)");
        if (jobId.equals("style")) box.addView(w);
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("💾 మాటలు దాచు").setView(box)
                .setPositiveButton("దాచు", (d, x) -> {
                    String n = name.getText().toString().trim(), t = jobId.equals("style") ? w.getText().toString().trim() : words;
                    if (n.isEmpty() || t.isEmpty()) { toast("పేరు, మాటలు రెండూ కావాలి"); return; }
                    String why = PhotoAiJobs.refused(t);
                    if (why != null) { refuse(why); return; }
                    p.sp.edit().putString(PhotoAi.K_SAVED + jobId, PhotoAiJobs.pack(PhotoAiJobs.savedAdd(PhotoAiJobs.unpack(p.sp.getString(PhotoAi.K_SAVED + jobId, "")), n, t))).apply();
                    if (jobId.equals("style")) aiOption = t;
                    panel();
                }).setNegativeButton("వద్దు", null).show();
    }

    /** Cost first, his tap (voice: a 3-second wait with ✋ వద్దు instead of the question). */
    private void aiStart(String idOverride, boolean second, boolean byVoice) {
        if (src == null || uri == null) return;
        if (docLock != null) { toast("📄 పత్రంలో AI మార్పులు చేయను"); return; }
        PhotoAiJobs.Job j = PhotoAiJobs.job(aiJob);
        if (j == null) return;
        String id = j.kind == PhotoAiJobs.SEE ? "" : idOverride != null ? idOverride : PhotoAi.chosen(p, j);
        if (j.kind != PhotoAiJobs.SEE && id.isEmpty()) { toast("ముందు ఈ పనికి 🤖 AI ఎంచుకోండి"); pickAi(j, false); return; }
        if (j.id.equals("words") && aiWords.trim().isEmpty()) { askWords(j); return; }
        String why = j.words ? PhotoAiJobs.refused(aiWords) : null;
        if (why != null) { refuse(why); return; }
        if (j.kind == PhotoAiJobs.MASK && aiStrokes.isEmpty()) { toast("ముందు తీసేయాల్సినవాటి మీద వేలితో ఎరుపు రంగు వేయండి"); return; }
        if (j.kind == PhotoAiJobs.MULTI && aiGroup.size() < 2) { toast("ఒకే నిమిషంలో తీసిన 2–5 ఫోటోలు ఎంచుకోండి"); pick(REQ_GROUP, true); return; }
        String over = Workshop.overLimit(this, p);
        if (over != null) { new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setMessage(over).setPositiveButton("సరే", null).show(); return; }
        double est = aiEstimate(j, id);
        String who = j.kind == PhotoAiJobs.SEE ? "మీ Jarvis మెదడు (" + p.model() + ")" : PhotoAi.label(id);
        String cost = est < 0 ? "ధర తెలియదు (ఆ కంపెనీ ఖాతాలో చూడండి)" : "సుమారు " + PhotoAiJobs.rupees(est);
        if (byVoice) { paidWait(j.name + " · " + who + " · " + cost, () -> aiRun(j, id, second)); return; }
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("🖼️ AI తో చేయనా?")
                .setMessage(j.name + (second ? " (⚖️ పోల్చడానికి)" : "") + "\nAI: " + who + "\nఖర్చు: " + cost + "\n" + Workshop.spendLine(this, p)
                        + "\n\nఈ ఒక్క ఫోటో " + (j.kind == PhotoAiJobs.SEE ? "మీ మెదడు AI" : PhotoAiJobs.companyName(PhotoAiJobs.company(id))) + " కి మాత్రమే వెళ్తుంది; Jarvis ఎక్కడా దాచదు.")
                .setPositiveButton("▶️ చేయి", (d, w) -> aiRun(j, id, second)).setNegativeButton("వద్దు", null).show();
    }

    private void paidWait(String what, Runnable go) {
        paidGo = go;
        busy("🗣️ " + what + "\n3 సెకన్లలో మొదలుపెడతాను · వద్దంటే \"వద్దు\" అనండి / ఇక్కడ నొక్కండి ✋");
        busyView.setOnClickListener(v -> cancelPaid());
        if (ear != null) ear.listenShort(3);
        ui.removeCallbacks(paidRun);
        ui.postDelayed(paidRun, 3300);
    }

    private final Runnable paidRun = () -> {
        Runnable g = paidGo;
        paidGo = null;
        busyView.setOnClickListener(null);
        busy(null);
        if (g != null && !destroyed) g.run();
    };

    private void cancelPaid() {
        if (paidGo == null) return;
        paidGo = null;
        ui.removeCallbacks(paidRun);
        busyView.setOnClickListener(null);
        busy(null);
        line("✋ ఆపాను. ఖర్చు లేదు.");
    }

    /** The job on the worker: the edit as it is (no words / frames / cards), at the AI's size → the AI → shown beside the photo. */
    private void aiRun(PhotoAiJobs.Job j, String id, boolean second) {
        if (src == null || uri == null) return;
        final StudioDoc d = doc.copy();
        d.layers.clear(); d.frame = ""; d.card = ""; d.up2 = false;
        final Uri u = uri;
        final StudioRender.Aids aids = aidsNow(d);
        aids.bgPhoto = bgPhoto;
        final List<float[]> strokes = new ArrayList<>(aiStrokes);
        final List<Uri> group = new ArrayList<>(aiGroup);
        final String option = aiOption, words = aiWords;
        final String co = PhotoAiJobs.company(id), m = PhotoAiJobs.model(id);
        busy(j.kind == PhotoAiJobs.SEE ? "👁️ మీ మెదడు ఫోటో చూస్తోంది…" : "🖼️ " + PhotoAiJobs.companyName(co) + " తో చేస్తున్నాను…\n(30–90 సెకన్లు పట్టొచ్చు)");
        work.execute(() -> {
            Bitmap in = null, area = null;
            List<Bitmap> more = new ArrayList<>();
            try {
                long maxPx = j.kind == PhotoAiJobs.SEE ? 1_700_000L : PhotoAiJobs.maxPixels(co, m, j);
                int maxSide = j.kind == PhotoAiJobs.SEE ? 1280 : PhotoAiJobs.maxSide(co, m);
                Bitmap s;
                if (j.kind == PhotoAiJobs.MULTI) {
                    long[] times = new long[group.size()];
                    for (int i = 0; i < times.length; i++) times[i] = takenAt(group.get(i));
                    if (!PhotoAiJobs.sameMoment(times)) throw new PhotoAi.Problem("ఈ ఫోటోలు ఒకే నిమిషంలో (3 నిమిషాల్లోపు) తీసినవి కావు / సమయం తెలియలేదు: ఈ పని చేయను (వేరే క్షణాల మనుషుల్ని కలపను).");
                    s = StudioRender.decode(this, group.get(0), maxPx);
                } else {
                    s = StudioRender.decode(this, u, Math.min(StudioRender.FULL_MAX, Math.max(maxPx * 2, 2_000_000L)));
                    if (!d.heals.isEmpty()) aids.patches = StudioRender.patches(s, d.heals, 900);
                    Bitmap r = StudioRender.render(this, s, d, aids, false, true);
                    freePatches(aids);
                    s = r;
                }
                int[] f = PhotoAiJobs.fit(s.getWidth(), s.getHeight(), maxPx, maxSide);
                in = f[0] == s.getWidth() && f[1] == s.getHeight() ? s : Bitmap.createScaledBitmap(s, f[0], f[1], true);
                if (in != s) s.recycle();
                if (j.kind == PhotoAiJobs.SEE) {
                    String said = PhotoAi.see(p, j.id, in);
                    double rs = PhotoAi.estimate(this, p, "", j, 0, 0, 1);
                    Workshop.spendStudio(this, Math.max(0, rs), true);
                    ui.post(() -> { busy(null); if (!destroyed) seeDialog(j.name, said); });
                    return;
                }
                if (j.kind == PhotoAiJobs.MASK) area = strokeArea(strokes, in.getWidth(), in.getHeight());
                int[] pad = j.kind == PhotoAiJobs.PAD ? PhotoAiJobs.padding(in.getWidth(), in.getHeight(), option) : null;
                if (j.kind == PhotoAiJobs.MULTI) for (int i = 1; i < group.size(); i++) {
                    Bitmap b = StudioRender.decode(this, group.get(i), maxPx);
                    int[] g = PhotoAiJobs.fit(b.getWidth(), b.getHeight(), maxPx, maxSide);
                    Bitmap bb = g[0] == b.getWidth() && g[1] == b.getHeight() ? b : Bitmap.createScaledBitmap(b, g[0], g[1], true);
                    if (bb != b) b.recycle();
                    more.add(bb);
                }
                PhotoAi.Out o = PhotoAi.run(this, p, id, j, in, area, pad, more, option, words);
                Workshop.spendStudio(this, Math.max(0, o.rupees), true);
                AiOut a = new AiOut();
                a.bytes = o.bytes;
                a.shown = decodeShown(o.bytes, 2_500_000L);
                a.id = id;
                a.rupees = o.rupees;
                if (a.shown == null) throw new PhotoAi.Problem("AI ఇచ్చిన బొమ్మ తెరవలేకపోయాను.");
                final Bitmap before = j.kind == PhotoAiJobs.PAD ? null : in.copy(Bitmap.Config.ARGB_8888, false);
                ui.post(() -> {
                    busy(null);
                    if (destroyed || u != uri) return;
                    if (second && aiA != null) aiB = a;
                    else { aiA = a; aiB = null; aiBefore = before; aiStrokes.clear(); }
                    tool("ai");
                    line("🖼️ " + PhotoAi.label(id) + " · ఖర్చు " + (a.rupees < 0 ? "తెలియదు" : "సుమారు " + PhotoAiJobs.rupees(a.rupees)));
                });
            } catch (Throwable t) {
                final String why = t instanceof Exception ? PhotoAi.why((Exception) t) : "ఫోటో చాలా పెద్దది / ఫోన్ మెమరీ సరిపోలేదు";
                ui.post(() -> {
                    busy(null);
                    if (destroyed) return;
                    new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("🖼️ AI పని కాలేదు")
                            .setMessage((j.kind == PhotoAiJobs.SEE ? "మీ Jarvis మెదడు" : PhotoAi.label(id)) + "\n" + why + "\n\n(వేరే AI ని నేనే వాడను: మీరు ఎంచుకున్నదే.)")
                            .setPositiveButton("సరే", null).show();
                });
            } finally {
                if (in != null) in.recycle();
                if (area != null) area.recycle();
                for (Bitmap b : more) b.recycle();
            }
        });
    }

    /** When a photo was taken (its EXIF time), 0 when not known. */
    private long takenAt(Uri u) {
        try (java.io.InputStream in = getContentResolver().openInputStream(u)) {
            if (in == null) return 0;
            android.media.ExifInterface e = new android.media.ExifInterface(in);
            String t = e.getAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL);
            if (t == null) t = e.getAttribute(android.media.ExifInterface.TAG_DATETIME);
            if (t == null) return 0;
            java.util.Date d = new java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.ROOT).parse(t);
            return d == null ? 0 : d.getTime();
        } catch (Exception e) { return 0; }
    }

    /** The red strokes as an edit area (alpha) at w × h. */
    private static Bitmap strokeArea(List<float[]> strokes, int w, int h) {
        Bitmap a = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8);
        android.graphics.Canvas c = new android.graphics.Canvas(a);
        android.graphics.Paint pt = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        pt.setColor(Color.BLACK);
        pt.setStyle(android.graphics.Paint.Style.STROKE);
        pt.setStrokeCap(android.graphics.Paint.Cap.ROUND);
        pt.setStrokeJoin(android.graphics.Paint.Join.ROUND);
        for (float[] m : strokes) {
            if (m.length < 3) continue;
            float r = Math.max(1.5f, m[0] * w * 1.15f); // (a little wider than painted: edges of the thing go too)
            if (m.length < 5) { android.graphics.Paint dot = new android.graphics.Paint(pt); dot.setStyle(android.graphics.Paint.Style.FILL); c.drawCircle(m[1] * w, m[2] * h, r, dot); continue; }
            pt.setStrokeWidth(2 * r);
            android.graphics.Path path = new android.graphics.Path();
            for (int i = 1; i + 1 < m.length; i += 2) { if (i == 1) path.moveTo(m[i] * w, m[i + 1] * h); else path.lineTo(m[i] * w, m[i + 1] * h); }
            c.drawPath(path, pt);
        }
        return a;
    }

    private static Bitmap decodeShown(byte[] b, long maxPixels) {
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeByteArray(b, 0, b.length, o);
        if (o.outWidth <= 0) return null;
        int sm = 1;
        while ((long) (o.outWidth / sm) * (o.outHeight / sm) > maxPixels) sm *= 2;
        android.graphics.BitmapFactory.Options d = new android.graphics.BitmapFactory.Options();
        d.inSampleSize = sm;
        return android.graphics.BitmapFactory.decodeByteArray(b, 0, b.length, d);
    }

    private void seeDialog(String title, String said) {
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle(title).setMessage(said)
                .setPositiveButton("సరే", null).show();
    }

    /** ✅ The AI's picture as a NEW copy (Pictures/Jarvis/studio, marked as AI-made); then open it to keep editing? */
    private void aiKeep(AiOut a) {
        if (a == null) return;
        busy("💾 AI ఫోటో సేవ్ చేస్తున్నాను…");
        final String job = aiJob;
        work.execute(() -> {
            try {
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeByteArray(a.bytes, 0, a.bytes.length, o);
                boolean jpg = a.bytes.length > 3 && (a.bytes[0] & 255) == 0xFF && (a.bytes[1] & 255) == 0xD8;
                byte[] out;
                if (jpg && (long) o.outWidth * o.outHeight <= 16_800_000L) out = a.bytes;
                else {
                    Bitmap b = decodeShown(a.bytes, 16_800_000L);
                    if (b == null) throw new IllegalStateException();
                    out = StudioRender.jpeg(b, 95);
                    b.recycle();
                }
                out = StudioRender.mark(out, PhotoAi.AI_MARK);
                Uri saved = StudioRender.save(this, out, "ai_" + job + "_" + StudioRender.stamp() + ".jpg");
                ui.post(() -> {
                    busy(null);
                    aiDiscard();
                    new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                            .setMessage("💾 AI ఫోటో కొత్త కాపీగా Pictures/Jarvis/studio లో సేవ్ అయింది (అసలు ఫోటో అలాగే ఉంది).")
                            .setPositiveButton("✏️ దాన్ని ఎడిట్‌కి తెరువు", (d, w) -> {
                                if (dirty) ask("ఇప్పటి ఎడిట్ (అక్షరాలు / ఫ్రేమ్ ఉంటే) కూడా సేవ్ చేయాలా?", "💾 సేవ్", () -> save(false, () -> openPhoto(saved, "fix")), "వద్దు", () -> openPhoto(saved, "fix"));
                                else openPhoto(saved, "fix");
                            })
                            .setNeutralButton("📤 పంపు", (d, w) -> StudioRender.share(this, saved, "image/jpeg"))
                            .setNegativeButton("ఇక్కడే ఉండు", null).show();
                });
            } catch (Throwable t) { ui.post(() -> { busy(null); toast("సేవ్ కాలేదు"); }); }
        });
    }

    private void aiDiscard() {
        Bitmap[] old = {aiA == null ? null : aiA.shown, aiB == null ? null : aiB.shown, aiBefore};
        aiA = aiB = null;
        aiBefore = null;
        view.before(null);
        tool("ai");
        refresh();
        ui.postDelayed(() -> { for (Bitmap b : old) if (b != null && !b.isRecycled()) b.recycle(); }, 600);
    }

    // ================================================================ the view tells

    // (layerMoved / layerTapped / cropMoved / boxTapped / pointTapped above)

    // ================================================================ saving, sharing, printing

    /** The full-size edit as a new photo (then share when asked; then 'then'). */
    private void save(boolean thenShare, Runnable then) {
        if (collage) { saveCollage(thenShare); return; }
        if (uri == null || src == null) return;
        if (!dirty && savedUri != null) { if (thenShare) StudioRender.share(this, savedUri, "image/jpeg"); if (then != null) then.run(); return; }
        if (!doc.changed() && !thenShare) { toast("ఇంకా ఏమీ మార్చలేదు"); if (then != null) then.run(); return; }
        if (!doc.changed()) { StudioRender.share(this, uri, "image/*"); if (then != null) then.run(); return; }
        final StudioDoc d = doc.copy();
        final Uri u = uri;
        final StudioRender.Aids aids = aidsNow(d);
        final Uri bgu = bgPhotoUri;
        busy("💾 పూర్తి సైజులో సేవ్ చేస్తున్నాను…");
        work.execute(() -> {
            try {
                Bitmap full = StudioRender.decode(this, u, StudioRender.FULL_MAX);
                int fw = full.getWidth(), fh = full.getHeight();
                Bitmap bgp = d.bg.equals("photo") && bgu != null ? StudioRender.decode(this, bgu, 6_000_000L) : null;
                aids.bgPhoto = bgp;
                if (!d.heals.isEmpty()) { ui.post(() -> busy("🧽 పూర్తి సైజులో సరిచేస్తున్నాను…")); aids.patches = StudioRender.patches(full, d.heals, 900); }
                if (d.up2) ui.post(() -> busy("🔍 పెద్దది చేసి సేవ్ చేస్తున్నాను…"));
                Bitmap out = StudioRender.render(this, full, d, aids, true, true);
                if (bgp != null) bgp.recycle();
                freePatches(aids);
                byte[] jpg = StudioRender.jpeg(out, 95);
                if (touchedEdit(d)) jpg = StudioRender.mark(jpg, StudioRender.TOUCH_MARK);
                int ow = out.getWidth(), oh = out.getHeight();
                out.recycle();
                Uri saved = StudioRender.save(this, jpg, "studio_" + StudioRender.stamp() + ".jpg");
                int[] orig = StudioRender.size(this, u);
                if (!d.adj.none() && docLock == null) // 🧠 his habit, learnt on the phone (build 3)
                    p.sp.edit().putString(ProSmart.K_TASTE, ShotSense.pack(ShotSense.learn(ShotSense.unpack(p.sp.getString(ProSmart.K_TASTE, "")), d.adj))).apply();
                ui.post(() -> {
                    busy(null);
                    savedUri = saved;
                    dirty = false;
                    String big = (long) orig[0] * orig[1] > StudioRender.FULL_MAX * 1.05 ? " (అసలు " + mp(orig[0], orig[1]) + " ఫోటో " + mp(fw, fh) + " లో తెరిచి సేవ్ చేశాను)" : "";
                    line("💾 కొత్త ఫోటో: Pictures/Jarvis/studio · " + ow + " × " + oh + big + ". అసలు ఫోటో అలాగే ఉంది.");
                    if (thenShare) StudioRender.share(this, saved, "image/jpeg");
                    else toast("💾 సేవ్ అయింది (Pictures/Jarvis/studio)");
                    if (then != null) then.run();
                });
            } catch (Throwable t) {
                ui.post(() -> { busy(null); toast(t instanceof OutOfMemoryError ? "ఫోటో చాలా పెద్దది, సేవ్ కాలేదు" : "సేవ్ కాలేదు"); });
            }
        });
    }

    private static String mp(int w, int h) { return Math.round(w * (double) h / 1e6) + " MP"; }

    private void offerShare(Uri u) {
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setMessage("ఎవరికైనా పంపాలా?")
                .setPositiveButton("📤 పంపు", (d, w) -> StudioRender.share(this, u, "image/jpeg")).setNegativeButton("వద్దు", null).show();
    }

    private void print() {
        if (uri == null) return;
        final StudioDoc d = doc.copy();
        final Uri u = uri;
        final StudioRender.Aids aids = aidsNow(d);
        aids.bgPhoto = bgPhoto;
        busy("🖨️ ప్రింట్‌కి తయారు చేస్తున్నాను…");
        work.execute(() -> {
            try {
                Bitmap full = StudioRender.decode(this, u, 9_000_000L);
                if (!d.heals.isEmpty()) aids.patches = StudioRender.patches(full, d.heals, 900);
                Bitmap out = StudioRender.render(this, full, d, aids, true, true);
                freePatches(aids);
                ui.post(() -> { busy(null); StudioPrint.photo(this, out); });
            } catch (Throwable t) { ui.post(() -> { busy(null); toast("ప్రింట్‌కి తయారు కాలేదు"); }); }
        });
    }

    // ================================================================ 🧩 collage

    private void startCollage(List<Uri> us) {
        collage = true;
        uri = null;
        collageUris.clear();
        collageUris.addAll(us.subList(0, Math.min(9, us.size())));
        collageLayout = StudioFx.collageFor(collageUris.size());
        for (Bitmap b : collageBits) if (b != null) b.recycle();
        collageBits.clear();
        dirty = true;
        savedUri = null;
        showEditor();
        view.mode(StudioView.EDIT);
        view.show(null, null);
        busy("🧩 ఫోటోలు తెరుస్తున్నాను…");
        work.execute(() -> {
            List<Bitmap> bs = new ArrayList<>();
            for (Uri u : collageUris) { try { bs.add(StudioRender.decode(this, u, 900_000L)); } catch (Exception e) { bs.add(null); } }
            ui.post(() -> { busy(null); collageBits.addAll(bs); collageDraw(); panel(); });
        });
        panel();
    }

    private int[] collageSize(int big) {
        switch (collageShape) {
            case "4:5": return new int[]{big * 4 / 5, big};
            case "9:16": return new int[]{big * 9 / 16, big};
            case "16:9": return new int[]{big, big * 9 / 16};
            default: return new int[]{big, big};
        }
    }

    private void collageDraw() {
        if (collageBits.isEmpty()) return;
        final int[] sz = collageSize(1200);
        final List<Bitmap> bs = new ArrayList<>(collageBits);
        final String lay = collageLayout;
        final float gap = collageGap, rr = collageRound;
        final int bg = collageBg;
        final int my = ++renderToken;
        work.execute(() -> {
            Bitmap b = StudioRender.collage(bs, lay, sz[0], sz[1], gap, rr, bg, null);
            ui.post(() -> {
                if (my != renderToken || destroyed) { b.recycle(); return; }
                Bitmap old = base;
                base = b;
                view.show(b, null);
                if (old != null && old != b) old.recycle();
            });
        });
    }

    private void collagePanel() {
        LinearLayout r = row(panel);
        int n = collageUris.size();
        for (int i = 0; i < StudioFx.COLLAGE_IDS.length; i++) {
            String id = StudioFx.COLLAGE_IDS[i];
            int cells = StudioFx.collage(id).length;
            if (cells < Math.min(n, 2) || cells > Math.max(n, 2) + 1 && cells != StudioFx.collage(StudioFx.collageFor(n)).length) continue;
            add(r, chip(StudioFx.COLLAGE_NAMES[i], collageLayout.equals(id), v -> { collageLayout = id; collageDraw(); panel(); }));
        }
        LinearLayout r2 = row(panel);
        for (String s : new String[]{"1:1", "4:5", "9:16", "16:9"}) add(r2, chip(s, collageShape.equals(s), v -> { collageShape = s; collageDraw(); panel(); }));
        add(r2, chip("🔀 క్రమం మార్చు", false, v -> { if (collageBits.size() > 1) { collageBits.add(collageBits.remove(0)); collageUris.add(collageUris.remove(0)); collageDraw(); } }));
        LinearLayout r3 = row(panel);
        for (Object[] k : StudioRender.COLOURS) { int c = (Integer) k[1]; add(r3, chip((String) k[0], collageBg == c, v -> { collageBg = c; collageDraw(); panel(); })); }
        slider(panel, "మధ్య ఖాళీ", 0, 60, Math.round(collageGap * 1000), (v, done) -> { collageGap = v / 1000f; if (done) collageDraw(); });
        slider(panel, "గుండ్రని మూలలు", 0, 30, Math.round(collageRound * 100), (v, done) -> { collageRound = v / 100f; if (done) collageDraw(); });
        note(panel, n + " ఫోటోలు. 💾 తర్వాత \"✏️ ఎడిట్\" తో అక్షరాలు, ఫ్రేమ్, కార్డు కూడా వేయొచ్చు.");
    }

    private void saveCollage(boolean thenShare) {
        if (collageUris.isEmpty()) return;
        final List<Uri> us = new ArrayList<>(collageUris);
        final int[] sz = collageSize(2160);
        final String lay = collageLayout;
        final float gap = collageGap, rr = collageRound;
        final int bg = collageBg;
        busy("💾 కొలాజ్ సేవ్ చేస్తున్నాను…");
        work.execute(() -> {
            try {
                List<Bitmap> bs = new ArrayList<>();
                long each = Math.max(1_000_000L, 9_000_000L / us.size());
                for (Uri u : us) { try { bs.add(StudioRender.decode(this, u, each)); } catch (Exception e) { bs.add(null); } }
                Bitmap out = StudioRender.collage(bs, lay, sz[0], sz[1], gap, rr, bg, null);
                for (Bitmap b : bs) if (b != null) b.recycle();
                Uri saved = StudioRender.save(this, StudioRender.jpeg(out, 93), "collage_" + StudioRender.stamp() + ".jpg");
                out.recycle();
                ui.post(() -> {
                    busy(null);
                    savedUri = saved;
                    dirty = false;
                    if (thenShare) { StudioRender.share(this, saved, "image/jpeg"); return; }
                    new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setMessage("💾 కొలాజ్ Pictures/Jarvis/studio లో సేవ్ అయింది.")
                            .setPositiveButton("✏️ ఎడిట్ (అక్షరాలు / ఫ్రేమ్)", (d, w) -> openPhoto(saved, "text"))
                            .setNeutralButton("📤 పంపు", (d, w) -> StudioRender.share(this, saved, "image/jpeg"))
                            .setNegativeButton("సరే", null).show();
                });
            } catch (Throwable t) { ui.post(() -> { busy(null); toast("కొలాజ్ సేవ్ కాలేదు"); }); }
        });
    }

    // ================================================================ 🗣️ voice (₹0 studio words; anything else goes to Jarvis's brain)

    private WorkshopVoice.Owner owner() {
        return new WorkshopVoice.Owner() {
            @Override public Activity screen() { return StudioActivity.this; }
            @Override public boolean take(String words) { return heard(words); }
            @Override public void line(String text) { if (text != null && !text.isEmpty()) StudioActivity.this.line(text); }
            @Override public void mic(int state) { micBtn.setText(state == WorkshopVoice.LISTENING ? "👂" : "🎙️"); }
            @Override public boolean front() { return resumed && !destroyed; }
            @Override public boolean waitWords(String words) {
                if (paidGo == null || words == null) return false;
                String w = words.toLowerCase(Locale.ROOT);
                if (w.contains("వద్దు") || w.contains("ఆపు") || w.contains("ఆగు") || w.contains("stop") || w.contains("cancel") || w.equals("no")) { cancelPaid(); return true; }
                return false;
            }
        };
    }

    private boolean heard(String said) {
        String[] ai = PhotoAiJobs.voice(said); // 🖼️ (build 5) picture-AI jobs first ("పాత ఫోటో బాగుచేయి" is not the sepia look)
        if (ai != null && !collage) {
            aiJob = ai[0];
            PhotoAiJobs.Job aj = PhotoAiJobs.job(aiJob);
            aiOption = aj.options == null ? "" : aj.options[0][0];
            if (!ai[1].isEmpty()) aiWords = ai[1];
            if (uri == null) { pendingTool = "ai"; pick(); return true; }
            tool("ai");
            if (aj.kind == PhotoAiJobs.MASK) { line("🧽 తీసేయాల్సినవాటి మీద వేలితో ఎరుపు రంగు వేసి ▶️ నొక్కండి"); return true; }
            if (aj.kind == PhotoAiJobs.MULTI) { line("👨‍👩‍👦 ముందు ఒకే నిమిషంలో తీసిన 2–5 ఫోటోలు ఎంచుకోండి"); return true; }
            if (aj.words && aiWords.trim().isEmpty() && aj.id.equals("words")) { line("🪄 ఏం మార్చాలో చెప్పండి / రాయండి"); return true; }
            aiStart(null, false, true);
            return true;
        }
        String[] c = StudioFx.command(said);
        if (c == null) return false;
        String k = c[0], v = c[1];
        if (uri == null && !collage) {
            switch (k) {
                case "passport": PassportActivity.open(this, null, false); return true;
                case "collage": pickMany(); return true;
                case "print": case "card": case "frame": case "bg": case "look": case "portrait": case "erase": case "spot": case "touch": case "big":
                    pendingTool = k.equals("look") ? "looks" : k; pick(); return true;
                default: toast("ముందు ఫోటో ఎంచుకోండి"); pick(); return true;
            }
        }
        if (collage) { if (k.equals("save")) save(false, null); else if (k.equals("share")) save(true, null); else return false; return true; }
        if (docLock != null && !k.equals("save") && !k.equals("share") && !k.equals("undo") && !k.equals("redo") && !k.startsWith("hide") && !k.equals("rotate")
                && !k.equals("straight") && !k.equals("crop") && !k.equals("size") && !k.equals("print") && !k.equals("compare")) { toast("📄 పత్రంలో ఇది చేయను"); return true; }
        switch (k) {
            case "undo": undo(); break;
            case "redo": redo(); break;
            case "save": save(false, null); break;
            case "share": save(true, null); break;
            case "compare": tool("compare"); break;
            case "print": print(); break;
            case "passport": PassportActivity.open(this, uri, false); break;
            case "collage": pickMany(); break;
            case "card": tool("card"); break;
            case "frame": tool("frame"); break;
            case "crop": tool("crop"); break;
            case "hide_faces": tool("hide"); find("faces"); break;
            case "hide_plates": tool("hide"); find("plates"); break;
            case "hide_address": tool("hide"); find("address"); break;
            case "bg":
                if (v.isEmpty()) { tool("bg"); break; }
                final String want = v.equals("white") ? "white" : "blur";
                doc.cut = "person";
                makeMask("person", -1, -1, () -> { doc.bg = want; doc.portrait = 0; commit(); tool("bg"); refresh(); panel(); });
                break;
            case "look": doc.adj.look = Integer.parseInt(v); doc.adj.lookAmt = 1; commit(); tool("looks"); refresh(); break;
            case "fix": oneTouch(); break;
            case "portrait": tool("portrait"); if (doc.portrait <= 0.5f) startPortrait("person", -1, -1); break;
            case "erase": tool("erase"); break;
            case "spot": tool("spot"); break;
            case "touch": tool("touch"); if (doc.touch <= 0.5f) { doc.touch = 40; commit(); refresh(); panel(); } break;
            case "big": tool("big"); if (!doc.up2) { doc.up2 = true; commit(); panel(); } break;
            case "photo3d": photo3d(); break;
            case "advice": tool("fix"); advise(false); break;
            case "straight": autoLevel(); break;
            case "rotate": doc.rot90 = (doc.rot90 + 90) % 360; fitCropToSize(); commit(); refresh(); break;
            case "flip": doc.flip = !doc.flip; commit(); refresh(); break;
            case "size": tool("crop"); setSize(Integer.parseInt(v)); break;
            case "text": addText(null, v); break;
            default: {
                float d = v.equals("-") ? -15 : 15;
                StudioFx.Adj a = doc.adj;
                switch (k) {
                    case "light": a.light = clamp(a.light + d); break;
                    case "contrast": a.contrast = clamp(a.contrast + d); break;
                    case "warmth": a.warmth = clamp(a.warmth + d); break;
                    case "color": a.color = clamp(a.color + d); break;
                    case "sharp": a.sharp = Math.max(0, Math.min(100, a.sharp + 20)); break;
                    case "noise": a.noise = Math.max(0, Math.min(100, a.noise + 20)); break;
                    default: return false;
                }
                commit();
                refresh();
                if (tool.equals("adjust")) panel();
            }
        }
        return true;
    }

    private static float clamp(float v) { return Math.max(-100, Math.min(100, v)); }

    // (layout helper for the grid tiles)
    @SuppressWarnings("unused")
    private static ViewGroup.LayoutParams wrap() { return new ViewGroup.LayoutParams(-2, -2); }
}
