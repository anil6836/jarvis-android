package com.anil.jarvis;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;

/**
 * 🪄 ఆటో వీడియో (14 Dec): makes his video in the background (he can lock the phone), with a note showing how far it
 * is and ✋ to stop; when done: ▶️ చూడు, 📤 పంపు (Android's share sheet: he picks where, nothing is sent by itself) and
 * ✏️ ఎడిట్ (the project in the video editor).
 */
public class AutoVideoService extends Service {
    static final String CHANNEL = "jarvis_auto_video";
    static final int NOTE_WORK = 0xA17D, NOTE_DONE = 0xA17E;
    private static final String ACTION_STOP = "com.anil.jarvis.AUTO_VIDEO_STOP";
    static volatile boolean running;
    private static volatile boolean stopNow;
    private long lastNote;
    private String workTitle = "🪄 వీడియో తయారవుతోంది…";

    /** false when one is already being made. */
    static boolean start(Context c, AutoVideo.Opts o) {
        if (running) return false;
        try {
            c.startForegroundService(new Intent(c, AutoVideoService.class).putExtra("opts", o.pack().toString()));
            return true;
        } catch (Exception e) { return false; }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    static void channel(Context c) {
        c.getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL, "Jarvis ఆటో వీడియో", NotificationManager.IMPORTANCE_DEFAULT));
    }

    private Notification.Builder base(String title, String text) {
        channel(this);
        Notification.Builder b = new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_media_play).setContentTitle(title);
        if (text != null) b.setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text));
        return b;
    }

    private Notification working(String text) {
        PendingIntent stopPi = PendingIntent.getService(this, 1, new Intent(this, AutoVideoService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return base(workTitle, text).setOngoing(true).setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null, "✋ ఆపు", stopPi).build()).build();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) { stopNow = true; return START_NOT_STICKY; }
        if (running || intent == null) return START_NOT_STICKY;
        final AutoVideo.Opts o = AutoVideo.Opts.unpack(intent.getStringExtra("opts"));
        workTitle = "handoff".equals(o.mode) ? "📤 మంచి షాట్లు ఎంచుకుంటోంది…" : "kit".equals(o.mode) ? "📦 ఎడిట్ కిట్ తయారవుతోంది…" : "🪄 వీడియో తయారవుతోంది…";
        try {
            Notification n = working("మీ మాటలు చూస్తున్నాను…");
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE_WORK, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(NOTE_WORK, n);
        } catch (Exception e) { stopSelf(); return START_NOT_STICKY; }
        running = true;
        stopNow = false;
        new Thread(() -> {
            PowerManager.WakeLock wl = null;
            NotificationManager nm = getSystemService(NotificationManager.class);
            try {
                wl = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:auto-video");
                wl.acquire(60 * 60_000L);
                MovieMaker.Progress prog = new MovieMaker.Progress() {
                    @Override public void at(String text) {
                        long now = SystemClock.elapsedRealtime();
                        if (now - lastNote < 1500) return;
                        lastNote = now;
                        nm.notify(NOTE_WORK, working(text));
                    }
                    @Override public boolean stop() { return stopNow; }
                };
                AutoVideo.Result r;
                if (!o.project.isEmpty()) { // 📦 the kit of a project from the editor (no picking)
                    r = new AutoVideo.Result();
                    r.proj = AutoVideo.load(this, o.project);
                    if (r.proj == null) throw new IllegalStateException("ప్రాజెక్ట్ దొరకలేదు: ఎడిటర్‌లో ఒకసారి సేవ్ చేసి మళ్ళీ ప్రయత్నించండి.");
                    r.kit = EditKit.make(this, r.proj, prog);
                } else r = AutoVideo.run(this, new Prefs(this), o, prog);
                if ("handoff".equals(o.mode)) handDone(nm, r, o);
                else if (r.kit != null) kitDone(nm, r, o);
                else done(nm, r);
            } catch (InterruptedException e) {
                nm.notify(NOTE_DONE, base("✋ వీడియో ఆపేశాను", "మీరు ఆపారు. మీ ఫోటోలు / వీడియోలు అలాగే ఉన్నాయి.").setAutoCancel(true).build());
            } catch (Throwable e) {
                String why = e instanceof IllegalStateException && e.getMessage() != null ? e.getMessage()
                        : e instanceof OutOfMemoryError ? "ఫోన్ మెమరీ సరిపోలేదు: చిన్న వీడియో (30 సెకన్లు / 1 నిమిషం) అడగండి." : "తయారు కాలేదు: స్క్రీన్‌షాట్ పంపండి.";
                nm.notify(NOTE_DONE, base("🎬 వీడియో కాలేదు", why).setAutoCancel(true).setContentIntent(openEditor(null)).build());
            } finally {
                if (wl != null && wl.isHeld()) try { wl.release(); } catch (Exception ignored) {}
                running = false;
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
            }
        }, "jarvis-auto-video").start();
        return START_NOT_STICKY;
    }

    private void done(NotificationManager nm, AutoVideo.Result r) {
        StringBuilder t = new StringBuilder();
        t.append(MovieSense.clock(MovieSense.totalMs(r.proj, MovieSense.theme(r.proj.theme)))).append(" · Movies/Jarvis");
        if (!r.packed.isEmpty()) t.append("\n📦 ").append(r.packed.size()).append(" ఫోటోలు: ").append(r.packWhere).append(r.pdf != null ? " · 📒 ఆల్బమ్ PDF" : "").append(r.collage != null ? " · 🖼️ కొలాజ్" : "");
        for (int i = 0; i < Math.min(3, r.notes.size()); i++) t.append('\n').append(r.notes.get(i));
        Notification.Builder b = base("🎬 వీడియో రెడీ: " + r.proj.title, t.toString()).setAutoCancel(true);
        if (r.video != null) {
            PendingIntent view = PendingIntent.getActivity(this, 2, new Intent(Intent.ACTION_VIEW).setDataAndType(r.video, "video/mp4")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Intent send = Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, r.video)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "పంపండి").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            PendingIntent share = PendingIntent.getActivity(this, 3, send, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            b.setContentIntent(view)
                    .addAction(new Notification.Action.Builder(null, "▶️ చూడు", view).build())
                    .addAction(new Notification.Action.Builder(null, "📤 పంపు", share).build());
        }
        b.addAction(new Notification.Action.Builder(null, "✏️ ఎడిట్", openEditor(r.proj.id)).build());
        nm.notify(NOTE_DONE, b.build());
    }

    private String editorName(String pkg) {
        if (pkg == null || pkg.isEmpty()) return "ఎడిటర్";
        for (String[] k : OtherEditors.KNOWN) if (k[0].equals(pkg)) return k[1];
        return JarvisAccessibility.label(this, pkg);
    }

    /** 📤 A: the picks are ready; his tap opens the editor with them (and 🤖 C when his switch is on). */
    private void handDone(NotificationManager nm, AutoVideo.Result r, AutoVideo.Opts o) {
        if (r.handUris.isEmpty()) { nm.notify(NOTE_DONE, base("📤 ఇవ్వడానికి ఏమీ దొరకలేదు", "మంచి ఫోటోలు / వీడియోలు దొరకలేదు.").setAutoCancel(true).build()); return; }
        String name = editorName(o.editor);
        StringBuilder t = new StringBuilder();
        t.append(r.handUris.size()).append(" ఫోటోలు / వీడియోలు, తీసిన వరుసలో. నొక్కితే ").append(name).append(" వాటితో తెరుచుకుంటుంది")
                .append(OtherEditors.driveOn(this) ? " (🤖 Jarvis దిగుమతి బటన్లు నొక్కుతుంది)." : ".");
        for (int i = 0; i < Math.min(3, r.notes.size()); i++) t.append('\n').append(r.notes.get(i));
        PendingIntent open = PendingIntent.getActivity(this, 6, HandoffActivity.intent(this, o.editor, r.handUris, r.handMimes), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(NOTE_DONE, base("📤 " + r.proj.title + ": " + name + " కి రెడీ", t.toString()).setAutoCancel(true).setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "📤 " + name + " లో తెరువు", open).build()).build());
    }

    /** 📦 B: the kit is in Download/Jarvis/kit/…; 📤 opens its pieces in an editor; ▶️ the rough video when made. */
    private void kitDone(NotificationManager nm, AutoVideo.Result r, AutoVideo.Opts o) {
        EditKit.Kit k = r.kit;
        StringBuilder t = new StringBuilder();
        t.append(k.where).append(" · ").append(k.pieces.size()).append(" ముక్కలు (01, 02… వరుసగా)");
        if (k.stickers > 0) t.append(" · 🔤 ").append(k.stickers).append(" తెలుగు స్టిక్కర్లు");
        if (k.music) t.append(" · 🎵 పాట");
        if (k.narr) t.append(" · 🎙️ కథనం");
        if (k.subs) t.append(" · 💬 సబ్‌టైటిల్స్");
        t.append(" · 📄 README");
        for (int i = 0; i < Math.min(2, r.notes.size()); i++) t.append('\n').append(r.notes.get(i));
        PendingIntent open = PendingIntent.getActivity(this, 8, HandoffActivity.intent(this, o.editor, k.pieces, k.mimes), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = base("📦 ఎడిట్ కిట్ రెడీ: " + r.proj.title, t.toString()).setAutoCancel(true).setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "📤 " + editorName(o.editor) + " లో తెరువు", open).build());
        if (r.video != null) {
            PendingIntent view = PendingIntent.getActivity(this, 9, new Intent(Intent.ACTION_VIEW).setDataAndType(r.video, "video/mp4")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            b.addAction(new Notification.Action.Builder(null, "▶️ రఫ్ వీడియో", view).build());
        }
        nm.notify(NOTE_DONE, b.build());
    }

    private PendingIntent openEditor(String id) {
        Intent i = new Intent(this, MovieActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MovieActivity.EXTRA_START, id == null ? "auto" : "project:" + id);
        return PendingIntent.getActivity(this, id == null ? 4 : 5, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** The last auto video (for ▶️ on the screen), or null. */
    static Uri lastVideo(Context c) {
        String s = AutoVideo.sp(c).getString("last_video", "");
        return s.isEmpty() ? null : Uri.parse(s);
    }
}
