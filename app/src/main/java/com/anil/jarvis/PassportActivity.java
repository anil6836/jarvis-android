package com.anil.jarvis;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 🪪 Passport / visa / form photos and ✍️ signature cleaning (camera + studio build 2, 4 Dec 2026; ₹0, on the phone).
 * Any photo → the face found (a box only, nobody named), the head made upright, cut to the size's rules (head share,
 * eye line), a plain white background (on-phone cut-out), the light evened left-to-right, a checklist (eyes open,
 * looking straight, shadow, sharpness, smile, glasses glare, enough pixels), the exact pixels and a KB limit for
 * online forms, 300+ dpi marked for printing, and 🖨️ a real-size sheet with cut lines. The face itself is NEVER
 * beautified or changed. (In India the Passport Seva Kendra takes the passport photo itself; these are for visas,
 * OCI, passports abroad, forms, exams, ID cards.) Signatures: his own signature on paper → clean ink on white.
 */
public class PassportActivity extends Activity {
    static final String EXTRA_URI = "uri", EXTRA_SIGN = "sign";
    private static final int REQ_PICK = 41;

    static void open(Context c, Uri u, boolean sign) {
        Intent i = new Intent(c, PassportActivity.class).putExtra(EXTRA_SIGN, sign).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (u != null) { i.putExtra(EXTRA_URI, u.toString()); i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        c.startActivity(i);
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private boolean sign, destroyed;
    private Uri uri;

    // passport
    private Bitmap src;
    private StudioFx.Face face;
    private Rect faceBox;
    private StudioRender.Mask mask;
    private StudioFx.Preset preset = StudioFx.PRESETS[0];
    private StudioFx.Preset custom;
    private int kb = -1; // −1 = the size's own limit
    private int bg = Color.WHITE; // 0 = the photo's own background
    private Bitmap out;
    private byte[] outJpg;

    // signature
    private int ink = 0xFF111111;
    private int[] sigWH = {140, 60};
    private int sigKb = 20;

    // screen
    private LinearLayout box, controls;
    private ImageView pic;
    private TextView info, checksView, busyView;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        sign = getIntent().getBooleanExtra(EXTRA_SIGN, false);
        getWindow().setStatusBarColor(Ui.INK);
        build();
        String u = getIntent().getStringExtra(EXTRA_URI);
        if (u != null) { uri = Uri.parse(u); load(); }
        else pick();
    }

    @Override protected void onDestroy() {
        destroyed = true;
        work.shutdownNow();
        super.onDestroy();
    }

    private int dp(float v) { return Ui.dp(this, v); }

    private void build() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.INK);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(12), dp(14), dp(28));
        sv.addView(box);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = Ui.text(this, "‹", 22, Ui.TEXT);
        back.setPadding(dp(4), 0, dp(12), 0);
        back.setOnClickListener(v -> finish());
        top.addView(back);
        top.addView(Ui.text(this, sign ? "✍️ సంతకం క్లీనర్" : "🪪 పాస్‌పోర్ట్ / ఫారమ్ ఫోటో", 18, Ui.TEXT), new LinearLayout.LayoutParams(0, -2, 1));
        TextView pickB = chip("🖼️ వేరే ఫోటో", false, v -> pick());
        top.addView(pickB);
        box.addView(top);
        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        box.addView(controls);
        pic = new ImageView(this);
        pic.setAdjustViewBounds(true);
        pic.setScaleType(ImageView.ScaleType.FIT_CENTER);
        pic.setBackground(Ui.round(this, 0xFF2A3540, 0, 8));
        pic.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-1, dp(300));
        pl.topMargin = dp(10);
        box.addView(pic, pl);
        info = Ui.text(this, "", 13, Ui.GOLD);
        info.setPadding(dp(4), dp(8), dp(4), dp(4));
        box.addView(info);
        checksView = Ui.text(this, "", 14, Ui.TEXT);
        checksView.setPadding(dp(4), dp(4), dp(4), dp(8));
        checksView.setLineSpacing(dp(3), 1f);
        box.addView(checksView);
        LinearLayout acts = new LinearLayout(this);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.addView(acts);
        add(acts, chip("💾 సేవ్", false, v -> save(false)));
        add(acts, chip("📤 పంపు", false, v -> save(true)));
        if (!sign) add(acts, chip("🖨️ ప్రింట్ షీట్", false, v -> print()));
        add(acts, chip("📸 ప్రో కెమెరా", false, v -> ProCameraActivity.open(this, false, false)));
        box.addView(hs);
        TextView n = Ui.text(this, sign
                ? "మీ సొంత సంతకం కోసం మాత్రమే. తెల్ల కాగితంపై నల్ల / నీలం పెన్‌తో చేసిన సంతకం ఫోటో తీసి ఇవ్వండి; కాగితం నీడలు, పసుపు రంగు పోయి తెల్లగా, సిరా ఒకే రంగులో వస్తుంది."
                : "ముఖాన్ని అందంగా మార్చను: కట్, సైజు, తెల్లని నేపథ్యం, వెలుగు సమం మాత్రమే.\n"
                + "మంచి ఫోటోకి: గోడకి కొంచెం దూరంగా, ముఖానికి ఎదురుగా వెలుగు, కెమెరా కళ్ళ ఎత్తులో, నేరుగా చూడండి, నోరు మూసి సహజంగా.\n"
                + "భారతదేశంలో పాస్‌పోర్ట్ ఆఫీసు (PSK) లో వాళ్లే ఫోటో తీస్తారు. ఈ ఫోటోలు వీసా, OCI, విదేశాల్లో పాస్‌పోర్ట్, ఫారమ్‌లు, పరీక్షలు, ID కార్డుల కోసం. రూల్స్ మారొచ్చు: ఫారమ్ చెప్పిన సైజే చివరి మాట.", 12, Ui.MUTED);
        n.setPadding(dp(4), dp(12), dp(4), 0);
        box.addView(n);
        android.widget.FrameLayout fl = new android.widget.FrameLayout(this);
        fl.addView(sv, new android.widget.FrameLayout.LayoutParams(-1, -1));
        busyView = Ui.text(this, "", 15, Color.WHITE);
        busyView.setBackground(Ui.round(this, 0xE6000000, 0x6674E4FF, 14));
        busyView.setPadding(dp(16), dp(10), dp(16), dp(10));
        busyView.setVisibility(View.GONE);
        fl.addView(busyView, new android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(fl);
        controls();
    }

    private TextView chip(String s, boolean on, View.OnClickListener l) {
        TextView t = Ui.text(this, s, 13, on ? 0xFF05202A : Ui.TEXT);
        t.setPadding(dp(11), dp(7), dp(11), dp(7));
        t.setBackground(Ui.round(this, on ? Ui.CYAN : Ui.PANEL2, on ? 0 : Ui.LINE2, 999));
        t.setOnClickListener(l);
        return t;
    }

    private void add(LinearLayout r, View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(6);
        lp.topMargin = dp(6);
        r.addView(v, lp);
    }

    private LinearLayout row() {
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.setHorizontalScrollBarEnabled(false);
        LinearLayout r = new LinearLayout(this);
        h.addView(r);
        controls.addView(h);
        return r;
    }

    private void controls() {
        controls.removeAllViews();
        if (sign) {
            LinearLayout r = row();
            add(r, chip("⚫ నలుపు సిరా", ink == 0xFF111111, v -> { ink = 0xFF111111; controls(); make(); }));
            add(r, chip("🔵 నీలం సిరా", ink == 0xFF0B2A8C, v -> { ink = 0xFF0B2A8C; controls(); make(); }));
            LinearLayout r2 = row();
            int[][] sizes = {{140, 60}, {300, 80}, {350, 100}, {0, 0}};
            String[] names = {"140 × 60 px", "300 × 80 px", "350 × 100 px", "కట్ చేసిన అసలు సైజు"};
            for (int i = 0; i < sizes.length; i++) { final int[] s = sizes[i]; add(r2, chip(names[i], sigWH[0] == s[0] && sigWH[1] == s[1], v -> { sigWH = s; controls(); make(); })); }
            add(r2, chip("📦 " + (sigKb > 0 ? sigKb + " KB లోపు" : "KB హద్దు లేదు"), false, v -> askKb(true)));
            return;
        }
        LinearLayout r = row();
        for (StudioFx.Preset p : StudioFx.PRESETS) add(r, chip(p.name, preset == p, v -> { preset = p; kb = -1; controls(); make(); }));
        add(r, chip("✏️ నా సైజు", custom != null && preset == custom, v -> customSize()));
        LinearLayout r2 = row();
        add(r2, chip("⬜ తెల్లని నేపథ్యం", bg == Color.WHITE, v -> { bg = Color.WHITE; controls(); make(); }));
        add(r2, chip("🟦 లేత నీలం", bg == 0xFFDCEBF7, v -> { bg = 0xFFDCEBF7; controls(); make(); }));
        add(r2, chip("📷 అసలు నేపథ్యం", bg == 0, v -> { bg = 0; controls(); make(); }));
        int lim = kb >= 0 ? kb : preset.kb;
        add(r2, chip("📦 " + (lim > 0 ? lim + " KB లోపు" : "KB హద్దు లేదు"), false, v -> askKb(false)));
        TextView pn = Ui.text(this, preset.note, 12, Ui.MUTED);
        pn.setPadding(dp(4), dp(6), dp(4), 0);
        controls.addView(pn);
    }

    private void askKb(boolean forSign) {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setHint("ఉదా 50 (0 = హద్దు లేదు)");
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("📦 ఫైల్ సైజు హద్దు (KB)").setView(e)
                .setPositiveButton("సరే", (d, w) -> {
                    try {
                        int v = Integer.parseInt(e.getText().toString().trim());
                        if (forSign) sigKb = Math.max(0, v); else kb = Math.max(0, v);
                        controls();
                        make();
                    } catch (Exception ignored) {}
                }).setNegativeButton("వద్దు", null).show();
    }

    private void customSize() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(20), dp(6), dp(20), 0);
        EditText w = num("వెడల్పు మి.మీ (ఉదా 35)"), h = num("ఎత్తు మి.మీ (ఉదా 45)"), px = num("లేదా పిక్సెల్స్: వెడల్పు (ఉదా 200)"), py = num("పిక్సెల్స్: ఎత్తు (ఉదా 230)"), head = num("తల ఎత్తు % (ఉదా 75)");
        for (EditText e : new EditText[]{w, h, px, py, head}) l.addView(e);
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("✏️ ఫారమ్ చెప్పిన సైజు").setView(l)
                .setPositiveButton("సరే", (d, x) -> {
                    double wm = dbl(w, 35), hm = dbl(h, 45);
                    int pw = (int) dbl(px, 0), ph = (int) dbl(py, 0);
                    if (pw <= 0 || ph <= 0) { pw = (int) Math.round(wm / 25.4 * 300); ph = (int) Math.round(hm / 25.4 * 300); }
                    else if (w.getText().length() == 0) { wm = pw / 300.0 * 25.4; hm = ph / 300.0 * 25.4; }
                    double f = Math.max(40, Math.min(90, dbl(head, 75))) / 100.0;
                    custom = new StudioFx.Preset("custom", "✏️ " + Math.round(wm) + "×" + Math.round(hm) + " మి.మీ / " + pw + "×" + ph + " px", wm, hm, pw, ph, f - 0.03, f + 0.03, 0, 0,
                            String.format(Locale.ROOT, "మీ సైజు: %.0f × %.0f మి.మీ, %d × %d px, తల %d%%.", wm, hm, pw, ph, Math.round(f * 100)));
                    preset = custom;
                    controls();
                    make();
                }).setNegativeButton("వద్దు", null).show();
    }

    private EditText num(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        return e;
    }

    private static double dbl(EditText e, double d) { try { return Double.parseDouble(e.getText().toString().trim()); } catch (Exception x) { return d; } }

    private void busy(String s) { busyView.setText(s == null ? "" : s); busyView.setVisibility(s == null ? View.GONE : View.VISIBLE); }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    // ---------------------------------------------------------------- the photo

    private void pick() {
        Intent i = Build.VERSION.SDK_INT >= 33 ? new Intent(MediaStore.ACTION_PICK_IMAGES)
                : new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        try { startActivityForResult(i, REQ_PICK); } catch (Exception e) { toast("ఫోటోలు ఎంచుకునే యాప్ తెరవలేకపోయాను"); }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK) return;
        if (res != RESULT_OK || data == null || data.getData() == null) { if (src == null && uri == null) finish(); return; }
        uri = data.getData();
        load();
    }

    private void load() {
        busy(sign ? "✍️ సంతకం చూస్తున్నాను…" : "🪪 ముఖం వెతుకుతున్నాను…");
        out = null;
        outJpg = null;
        work.execute(() -> {
            try {
                if (!sign && StudioRender.touched(this, uri)) { // (a 😊 touched-up / 🖼️ AI-made studio copy: never a changed face here)
                    ui.post(() -> { busy(null); src = null; face = null; info.setText(""); toast("😊 / 🖼️ మార్చిన ఫోటో");
                        checksView.setText("❌ ఈ ఫోటోకి స్టూడియోలో 😊 టచ్-అప్ చేశారు / 🖼️ AI తో మార్చారు. పాస్‌పోర్ట్ / వీసా / ఫారమ్ ఫోటోకి ముఖం మార్చని అసలు ఫోటోనే వాడాలి: వేరే ఫోటో ఎంచుకోండి."); });
                    return;
                }
                Bitmap s = StudioRender.decode(this, uri, sign ? 4_000_000L : StudioRender.FULL_MAX);
                if (sign) { ui.post(() -> { src = s; busy(null); make(); }); return; }
                Bitmap small = s;
                int big = Math.max(s.getWidth(), s.getHeight());
                if (big > 1600) { float k = 1600f / big; small = Bitmap.createScaledBitmap(s, Math.round(s.getWidth() * k), Math.round(s.getHeight() * k), true); }
                Rect[] fb = new Rect[1];
                StudioFx.Face f = StudioSee.passportFace(small, fb);
                if (f != null && small != s) {
                    double k = s.getWidth() / (double) small.getWidth();
                    f.lx *= k; f.ly *= k; f.rx *= k; f.ry *= k; f.chinY *= k; f.fl *= k; f.ft *= k; f.fr *= k; f.fb *= k;
                    fb[0] = new Rect((int) f.fl, (int) f.ft, (int) f.fr, (int) f.fb);
                }
                if (small != s) small.recycle();
                if (f == null) { ui.post(() -> { busy(null); src = s; pic.setImageBitmap(s); info.setText(""); checksView.setText("❌ ఈ ఫోటోలో ముఖం కనిపించలేదు. ముఖం స్పష్టంగా, నేరుగా ఉన్న ఫోటో ఎంచుకోండి."); }); return; }
                StudioRender.Mask m = null;
                try { m = StudioCut.person(this, s); } catch (Throwable ignored) {}
                if (m != null) {
                    float top = StudioCut.top(m, (float) (f.fl / s.getWidth()), (float) (f.fr / s.getWidth()));
                    if (top >= 0 && top * s.getHeight() < Math.min(f.ly, f.ry) - 4) f.crownY = top * s.getHeight();
                }
                final StudioRender.Mask fm = m;
                ui.post(() -> { busy(null); src = s; face = f; faceBox = fb[0]; mask = fm; make(); });
            } catch (Throwable t) {
                ui.post(() -> { busy(null); toast("ఫోటో తెరవలేకపోయాను"); });
            }
        });
    }

    private void make() {
        if (src == null) return;
        if (sign) { makeSign(); return; }
        if (face == null) return;
        final StudioFx.Preset p = preset;
        final int bgc = bg;
        final int limit = kb >= 0 ? kb : p.kb;
        busy("🪪 తయారు చేస్తున్నాను…");
        work.execute(() -> {
            try {
                int W = src.getWidth(), H = src.getHeight();
                StudioFx.Cut c = StudioFx.passportCut(face, W, H, p);
                Matrix m = new Matrix();
                m.setRotate((float) c.angle, (float) c.cx, (float) c.cy);
                m.postTranslate((float) -c.l, (float) -c.t);
                m.postScale((float) c.scale, (float) c.scale);
                Bitmap o = Bitmap.createBitmap(p.wpx, p.hpx, Bitmap.Config.ARGB_8888);
                Canvas cv = new Canvas(o);
                cv.drawColor(bgc == 0 ? Color.WHITE : bgc);
                cv.drawBitmap(src, m, new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG));
                // the face in the new picture (light, sharpness, glare are measured there)
                RectF fr = new RectF((float) face.fl, (float) face.ft, (float) face.fr, (float) face.fb);
                m.mapRect(fr);
                int w = o.getWidth(), h = o.getHeight();
                int[] px = new int[w * h];
                o.getPixels(px, 0, w, 0, 0, w, h);
                int x0 = Math.max(0, (int) fr.left), x1 = Math.min(w, (int) fr.right), y0 = Math.max(0, (int) (fr.top + fr.height() * 0.2f)), y1 = Math.min(h, (int) (fr.bottom - fr.height() * 0.1f));
                int mid = (x0 + x1) / 2;
                float left = StudioFx.meanLuma(px, w, h, x0, y0, mid, y1), right = StudioFx.meanLuma(px, w, h, mid, y0, x1, y1);
                float[] e1 = {(float) face.lx, (float) face.ly, (float) face.rx, (float) face.ry};
                m.mapPoints(e1);
                float ed = Math.max(4, (float) Math.hypot(e1[2] - e1[0], e1[3] - e1[1])), er = ed * 0.3f;
                float glare = Math.max(StudioFx.glare(px, w, h, (int) (e1[0] - er), (int) (e1[1] - er * 0.7f), (int) (e1[0] + er), (int) (e1[1] + er * 0.7f)),
                        StudioFx.glare(px, w, h, (int) (e1[2] - er), (int) (e1[3] - er * 0.7f), (int) (e1[2] + er), (int) (e1[3] + er * 0.7f)));
                int fw = Math.max(1, x1 - x0), fh = Math.max(1, y1 - y0);
                int[] fp = new int[fw * fh];
                for (int y = 0; y < fh; y++) System.arraycopy(px, (y0 + y) * w + x0, fp, y * fw, fw);
                float sharp = StudioFx.sharpness(fp, fw, fh);
                // even light (left ↔ right only), before the background is put in
                float avg = (left + right) / 2f;
                if (left > 1 && right > 1 && Math.abs(left - right) / Math.max(left, right) > 0.06f) {
                    float gl = (float) Math.sqrt(avg / left), gr = (float) Math.sqrt(avg / right);
                    StudioFx.evenLight(px, w, h, gl, gr);
                    o.setPixels(px, 0, w, 0, 0, w, h);
                }
                boolean white = bgc != 0 && mask != null;
                if (white) {
                    StudioDoc d = new StudioDoc();
                    d.bg = String.format(Locale.ROOT, "color:#%06X", bgc & 0xFFFFFF);
                    Matrix mm = new Matrix(m);
                    StudioRender.background(this, o, d, mask, mm, W, H, null);
                }
                List<StudioFx.Check> checks = StudioFx.passportChecks(face, c, p, left, right, sharp, glare, white && bgc == Color.WHITE);
                if (bgc != 0 && mask == null) checks.add(new StudioFx.Check(-1, "నేపథ్యం మార్చలేకపోయాను (కట్-అవుట్ మోడల్ లేదు / మనిషి దొరకలేదు)"));
                int maxBytes = limit * 1024;
                int q = StudioFx.fitQuality(qq -> StudioRender.jpeg(o, qq).length, maxBytes);
                if (q < 0) { q = 30; checks.add(new StudioFx.Check(-1, limit + " KB లోపు రాలేదు (చిన్న పిక్సెల్స్ సైజు ఎంచుకోండి)")); }
                int dpi = (int) Math.round(p.wpx / (p.wmm / 25.4));
                byte[] jpg = StudioRender.withDpi(StudioRender.jpeg(o, q), dpi);
                final int fq = q;
                ui.post(() -> {
                    busy(null);
                    if (destroyed) return;
                    out = o;
                    outJpg = jpg;
                    pic.setImageBitmap(o);
                    info.setText(String.format(Locale.ROOT, "%d × %d px · %d KB · %d dpi · %.0f × %.0f మి.మీ%s", p.wpx, p.hpx, Math.round(jpg.length / 1024f), dpi, p.wmm, p.hmm, fq < 95 ? " · నాణ్యత " + fq : ""));
                    StringBuilder b = new StringBuilder();
                    for (StudioFx.Check k : checks) b.append(k.line()).append('\n');
                    checksView.setText(b.toString().trim());
                });
            } catch (Throwable t) {
                ui.post(() -> { busy(null); toast("తయారు కాలేదు"); });
            }
        });
    }

    // ---------------------------------------------------------------- ✍️ signature

    private void makeSign() {
        final int ik = ink;
        final int[] wh = sigWH.clone();
        final int limit = sigKb;
        busy("✍️ శుభ్రం చేస్తున్నాను…");
        work.execute(() -> {
            try {
                int w = src.getWidth(), h = src.getHeight();
                int[] px = new int[w * h];
                src.getPixels(px, 0, w, 0, 0, w, h);
                int[] bnd = new int[4];
                int[] clean = StudioFx.signature(px, w, h, ik, bnd);
                Bitmap all = Bitmap.createBitmap(clean, w, h, Bitmap.Config.ARGB_8888);
                Bitmap cut = Bitmap.createBitmap(all, bnd[0], bnd[1], Math.max(1, bnd[2] - bnd[0]), Math.max(1, bnd[3] - bnd[1]));
                Bitmap o;
                if (wh[0] > 0) {
                    o = Bitmap.createBitmap(wh[0], wh[1], Bitmap.Config.ARGB_8888);
                    Canvas c = new Canvas(o);
                    c.drawColor(Color.WHITE);
                    float k = Math.min(wh[0] * 0.94f / cut.getWidth(), wh[1] * 0.9f / cut.getHeight());
                    float cw = cut.getWidth() * k, ch = cut.getHeight() * k;
                    c.drawBitmap(cut, null, new RectF((wh[0] - cw) / 2, (wh[1] - ch) / 2, (wh[0] + cw) / 2, (wh[1] + ch) / 2), new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
                    if (cut != all) cut.recycle();
                } else o = cut;
                if (o != all) all.recycle();
                int q = StudioFx.fitQuality(qq -> StudioRender.jpeg(o, qq).length, limit * 1024);
                final boolean over = q < 0;
                byte[] jpg = StudioRender.jpeg(o, over ? 30 : q);
                ui.post(() -> {
                    busy(null);
                    out = o;
                    outJpg = jpg;
                    pic.setImageBitmap(o);
                    pic.setBackgroundColor(0xFFE8ECEF);
                    info.setText(o.getWidth() + " × " + o.getHeight() + " px · " + Math.round(jpg.length / 1024f) + " KB");
                    checksView.setText(over ? "❌ " + limit + " KB లోపు రాలేదు, చిన్న సైజు ఎంచుకోండి" : "✅ కాగితం తెల్లగా, సిరా ఒకే రంగులో");
                });
            } catch (Throwable t) { ui.post(() -> { busy(null); toast("శుభ్రం చేయలేకపోయాను"); }); }
        });
    }

    // ---------------------------------------------------------------- save / share / print

    private void save(boolean share) {
        if (outJpg == null) { toast("ముందు ఫోటో ఎంచుకోండి"); return; }
        try {
            String name = (sign ? "signature_" : "passport_" + preset.id + "_") + StudioRender.stamp() + ".jpg";
            Uri u = StudioRender.save(this, outJpg, name);
            if (share) StudioRender.share(this, u, "image/jpeg");
            else toast("💾 Pictures/Jarvis/studio లో సేవ్ అయింది (" + Math.round(outJpg.length / 1024f) + " KB)");
        } catch (Exception e) { toast("సేవ్ కాలేదు"); }
    }

    private void print() {
        if (out == null) { toast("ముందు ఫోటో తయారవ్వాలి"); return; }
        StudioPrint.small(this, out, preset.wmm, preset.hmm, String.format(Locale.ROOT, "%.0f×%.0f మి.మీ", preset.wmm, preset.hmm));
    }
}
