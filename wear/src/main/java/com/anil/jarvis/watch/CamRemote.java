package com.anil.jarvis.watch;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

/**
 * ⌚ The phone's 📸 pro camera on the wrist (4 Dec 2026, camera build 1): a small live picture of what the phone sees
 * (a few frames a second while this screen is open), the camera's tips while a video records (the phone stays quiet then),
 * and buttons: 📸 shot (or start / stop the video), ⏱️ a 3-second timer, 🎥 video. While open it tells the phone every
 * 2 seconds that it is still watching; closing it stops the pictures.
 */
public class CamRemote extends Activity {
    private static volatile CamRemote shown;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private ImageView img;
    private TextView tip, shot;
    private boolean rec, video;

    /** A message from the phone's camera (a picture, a tip, its state). */
    static void got(JSONObject o) {
        CamRemote a = shown;
        if (a == null) return;
        Bitmap b = null;
        String s = o.optString("img");
        if (!s.isEmpty()) {
            try { byte[] j = android.util.Base64.decode(s, android.util.Base64.DEFAULT); b = BitmapFactory.decodeByteArray(j, 0, j.length); } catch (Exception ignored) {}
        }
        final Bitmap bm = b;
        a.ui.post(() -> {
            if (bm != null) a.img.setImageBitmap(bm);
            a.rec = o.optBoolean("rec");
            a.video = o.optBoolean("video");
            a.look();
            String t = o.optString("tip");
            if (!t.isEmpty()) { a.tip.setText(t); a.tip.setVisibility(android.view.View.VISIBLE); a.ui.removeCallbacks(a.hideTip); a.ui.postDelayed(a.hideTip, 4000); Talk.buzz(a, 30); }
            int n = o.optInt("count");
            if (n > 0) { a.tip.setText(String.valueOf(n)); a.tip.setVisibility(android.view.View.VISIBLE); a.ui.removeCallbacks(a.hideTip); a.ui.postDelayed(a.hideTip, 1100); }
        });
    }

    private final Runnable hideTip = () -> tip.setVisibility(android.view.View.GONE);

    private final Runnable hello = new Runnable() {
        @Override public void run() {
            send("hello");
            ui.postDelayed(this, 2000);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Screens.seen(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        root.addView(img, new FrameLayout.LayoutParams(-1, -1));
        tip = WUi.text(this, "", 13, 0xFFFFFFFF, true);
        tip.setBackground(round(0xAA0C1D29));
        int p = WUi.dp(this, 6);
        tip.setPadding(p * 2, p, p * 2, p);
        tip.setVisibility(android.view.View.GONE);
        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        tl.topMargin = WUi.dp(this, 30);
        tl.leftMargin = tl.rightMargin = WUi.dp(this, 18);
        root.addView(tip, tl);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        TextView timer = button("⏱️", 0x99000000);
        timer.setOnClickListener(v -> { send("timer"); Talk.buzz(this, 20); });
        shot = button("📸", 0xEEFFFFFF);
        shot.setOnClickListener(v -> { send("shot"); Talk.buzz(this, 30); });
        TextView vid = button("🎥", 0x99000000);
        vid.setOnClickListener(v -> { send("rec"); Talk.buzz(this, 20); });
        int s = WUi.dp(this, 44), big = WUi.dp(this, 58), m = WUi.dp(this, 5);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(s, s);
        sl.leftMargin = sl.rightMargin = m;
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(big, big);
        bl.leftMargin = bl.rightMargin = m;
        row.addView(timer, sl);
        row.addView(shot, bl);
        row.addView(vid, sl);
        FrameLayout.LayoutParams rl = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        rl.bottomMargin = WUi.dp(this, 22);
        root.addView(row, rl);
        setContentView(root);
        look();
    }

    private TextView button(String s, int bg) {
        TextView t = WUi.text(this, s, 20, 0xFFFFFFFF, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(round(bg));
        return t;
    }

    private GradientDrawable round(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(WUi.dp(this, 999));
        return g;
    }

    private void look() {
        if (shot == null) return;
        shot.setText(rec ? "⏹" : video ? "⏺" : "📸");
        shot.setBackground(round(rec || video ? 0xEEDC2626 : 0xEEFFFFFF));
    }

    private void send(String act) {
        try { Link.send(this, Link.P_DO, new JSONObject().put("what", "cam").put("act", act)); } catch (Exception ignored) {}
    }

    @Override protected void onResume() {
        super.onResume();
        shown = this;
        ui.post(hello);
    }

    @Override protected void onPause() {
        super.onPause();
        if (shown == this) shown = null;
        ui.removeCallbacks(hello);
        send("bye");
    }
}
