package com.anil.jarvis;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;

/**
 * Listens for "Hey Jarvis" in the background (openWakeWord, fully on the phone)
 * and opens Jarvis ready to listen when it hears it.
 */
public class WakeService extends Service {
    private static final String ACTION_START = "com.anil.jarvis.WAKE_START";
    private static final String ACTION_PAUSE = "com.anil.jarvis.WAKE_PAUSE";
    private static final String ACTION_RESUME = "com.anil.jarvis.WAKE_RESUME";
    private static final String ACTION_STOP = "com.anil.jarvis.WAKE_STOP";
    /** Look again whether the mic may listen now (counting cooker whistles keeps it on even with the screen off). */
    private static final String ACTION_RECHECK = "com.anil.jarvis.WAKE_RECHECK";
    private static final String EXTRA_PAUSED = "paused";
    private static final String CHANNEL = "jarvis_wake_quiet";
    private static final String OLD_CHANNEL = "jarvis_wake";
    private static final String CHANNEL_ALERT = "jarvis_wake_alert";
    private static final int NOTE_ID = 7;
    private static final int ALERT_ID = 8;

    static volatile boolean running;
    /** Set while the Jarvis camera is open: "Jarvis" makes the camera listen (no panel over it). */
    static volatile Runnable cameraWake;
    /** 🛠️ The workshop in front hears him itself (no panel over it): set while it is in front. */
    static volatile Runnable workshopWake;

    /**
     * Someone else has the mic now: while the camera is open, the camera's own flag decides (it may be waiting for
     * "Jarvis" even if another screen's talk mark is still set); otherwise any Jarvis talk.
     */
    private static boolean micBusy() {
        if (TaskEars.running() || TaskEars.listening()) return true; // 🎙️ Jarvis is working an app and listening to him meanwhile
        if (Tools.taskBusy() && !MainActivity.liveOn) return false; // 🎙️ C: working an app the usual way: "Jarvis" is heard (it listens into the task)
        if (JarvisCamera.open) return JarvisCamera.micInUse;
        return MainActivity.busyTalking() && !MainActivity.homeCallWhileSpeaking(); // (the home tablet: "Jarvis" over his voice)
    }
    /** Progress or problem with the "Jarvis" word detector, shown in settings; null when fine. */
    static volatile String wordStatus;
    private static final String WAKE_HINT = "\"Jarvis\" లేదా \"Hey Jarvis\" అని పిలవండి";
    static volatile String lastError;

    private final Handler main = new Handler(Looper.getMainLooper());
    private WakeEngine engine;
    private boolean engineOn;
    /** The wake word is being listened for right now ("Jarvis, ఉన్నాను" can be heard). */
    static volatile boolean hearing;
    /** For retrying after the engine fails: when it last started, and failures in a row. */
    private long engineStartedAt;
    private int engineErrors;
    /** Keeps the phone's processor awake while listening with the screen off. */
    private PowerManager.WakeLock cpu;
    /** Shake to call Jarvis, face down to silence. */
    private Motion motion;
    private final Runnable fallbackResume = () -> {
        if (!micBusy()) startEngine();
    };
    /**
     * While paused for a talk, look again every minute: if the talk ended without telling the service
     * (no "resume" came), "Jarvis" must not stay deaf.
     */
    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            if (!running || engineOn || !allowedNow()) return;
            if (micBusy()) { main.postDelayed(this, 60_000); return; }
            startEngine();
        }
    };

    // ---------- called by the screens ----------

    static void start(Context c, boolean paused) {
        Intent i = new Intent(c, WakeService.class).setAction(ACTION_START).putExtra(EXTRA_PAUSED, paused);
        try { c.startForegroundService(i); } catch (Exception e) { lastError = e.getMessage(); }
    }

    static void pause(Context c) { send(c, ACTION_PAUSE); }

    /**
     * The home tablet, just before Jarvis listens: the wake-word mic is let go now, on the main thread, and waited for.
     * (Android 8 lets only one mic recording run at a time: Jarvis's ears could not open while it still held it.)
     */
    static void pauseNow() {
        WakeService s = self;
        if (s == null || Looper.myLooper() != Looper.getMainLooper()) return;
        s.main.removeCallbacks(s.fallbackResume);
        s.stopEngine();
        s.main.removeCallbacks(s.watchdog);
        s.main.postDelayed(s.watchdog, 60_000);
    }

    static void resume(Context c) { send(c, ACTION_RESUME); }

    static void recheck(Context c) { send(c, ACTION_RECHECK); }

    static void stop(Context c) {
        if (running) c.stopService(new Intent(c, WakeService.class));
    }

    private static void send(Context c, String action) {
        if (!running) return;
        try { c.startService(new Intent(c, WakeService.class).setAction(action)); } catch (Exception ignored) {}
    }

    // ---------- lifecycle ----------

    @Override public IBinder onBind(Intent intent) { return null; }

    /** Turns the wake-word mic off when the screen goes off (or charging stops), and back on. */
    private final Runnable applyPhoneState = () -> {
        if (!running) return;
        if (allowedNow()) {
            if (!micBusy()) startEngine();
        } else {
            stopEngine();
            sleeping();
        }
    };

    /** While the mic is held on (whistles, a test): look every 30 s, so the mic rests again as soon as the hold ends. */
    private final Runnable holdWatch = new Runnable() {
        @Override public void run() {
            if (!running) return;
            applyPhoneState.run();
            if (Sounds.holdMic(WakeService.this) || HomeVideo.holding(WakeService.this)) main.postDelayed(this, 30_000);
        }
    };

    private final android.content.BroadcastReceiver phoneState = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            applyPhoneState.run();
            String a = i == null ? null : i.getAction();
            if (Intent.ACTION_POWER_CONNECTED.equals(a) || Intent.ACTION_POWER_DISCONNECTED.equals(a)) {
                // the battery status can lag the plug event by a moment: look again shortly
                main.removeCallbacks(applyPhoneState);
                main.postDelayed(applyPhoneState, 3000);
            }
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        android.content.IntentFilter f = new android.content.IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_POWER_CONNECTED);
        f.addAction(Intent.ACTION_POWER_DISCONNECTED);
        registerReceiver(phoneState, f);
        registerReceiver(battery, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        motion = new Motion(this, () -> main.post(this::onShake));
        motion.start();
        self = this;
        Sounds.armNightEdge(this); // the night listening starts at 10 pm and ends at 7 am even with the phone asleep
        main.postDelayed(updatePoll, 60 * 1000L);
    }

    /** While the wake word runs: every 5 minutes, a new Jarvis build? (a notification comes right away) */
    private final Runnable updatePoll = new Runnable() {
        @Override public void run() {
            new Thread(() -> Updater.backgroundCheck(getApplicationContext()), "jarvis-update-poll").start();
            main.postDelayed(this, 5 * 60 * 1000L);
        }
    };

    // ---------- low battery warning ----------

    private int warnedAt = 101;

    private final android.content.BroadcastReceiver battery = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            Charge.onBattery(c, i, isInitialStickyBroadcast()); // "95% ఛార్జ్ అయింది"
            int level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
            int scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
            int plugged = i.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0);
            if (level < 0 || scale <= 0) return;
            int pct = level * 100 / scale;
            if (plugged != 0 || pct > 20) { warnedAt = 101; return; }
            Prefs p = new Prefs(c);
            if (!p.batteryWarn()) return;
            int step = pct <= 5 ? 5 : pct <= 15 ? 15 : 101;
            if (step >= warnedAt || step == 101) return;
            warnedAt = step;
            String say = p.name() + ", బ్యాటరీ " + pct + " శాతం మాత్రమే ఉంది. ఛార్జింగ్ పెట్టండి"
                    + (step == 15 ? ", లేదా పవర్ సేవింగ్ ఆన్ చేయండి." : ".");
            if (!p.night() && !CallControl.busyWithCall()) Announcer.say(c, say);
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL_ALERT, "Jarvis పిలుపు", NotificationManager.IMPORTANCE_HIGH));
            PendingIntent saver = PendingIntent.getActivity(c, 9,
                    new Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE);
            nm.notify(9, new Notification.Builder(c, CHANNEL_ALERT)
                    .setSmallIcon(android.R.drawable.ic_lock_idle_low_battery)
                    .setContentTitle("బ్యాటరీ " + pct + "%")
                    .setContentText("పవర్ సేవింగ్ ఆన్ చేయడానికి నొక్కండి")
                    .setContentIntent(saver)
                    .setAutoCancel(true)
                    .build());
        }
    };

    /** Whether the wake word may listen right now, per the "when to listen" setting. */
    private boolean allowedNow() {
        if (RecorderService.recording) return false; // the mic is recording a sermon / meeting
        if (HomeVideo.holding(this)) return false;   // the home tablet: అమ్మగారు's video call has the mic
        if (CarBox.phoneQuiet(this)) return false;   // his phone in the car with the car's own Jarvis: only the box hears "Jarvis"
        if (Sounds.holdMic(this)) return true;      // counting cooker whistles, learning a sound, the sound test
        if (CarBox.on(this)) return true;           // the car's box: it listens the whole trip (it is on only while the car is)
        String when = new Prefs(this).wakeWhen();
        if ("always".equals(when)) return true;
        if ("charging".equals(when)) return pluggedIn();
        // at night while charging: coughs and snoring for the morning report (Settings can turn it off)
        int h = java.time.LocalTime.now().getHour();
        if ((h >= 22 || h < 7) && Sounds.nightListen(this) && pluggedIn()) return true;
        android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
        return pm == null || pm.isInteractive();
    }

    /** "Plugged in", from the sticky battery broadcast: BatteryManager.isCharging() is still false right when the charger
     *  is connected (and when full), so the mic would stay off. */
    private boolean pluggedIn() {
        try {
            Intent b = registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            return b != null && b.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0;
        } catch (Exception e) {
            android.os.BatteryManager bm = getSystemService(android.os.BatteryManager.class);
            return bm != null && bm.isCharging();
        }
    }

    /** The service now running (for two claps / a whistle calling Jarvis from the sound model's thread). */
    private static volatile WakeService self;

    /** Two claps or a short whistle: the same as hearing "Jarvis". */
    static void soundWake() {
        WakeService s = self;
        if (s != null) s.main.post(s::onWake);
    }

    private void sleeping() {
        String when = new Prefs(this).wakeWhen();
        if (CarBox.phoneQuiet(this)) { goForeground("కారులో కారు Jarvis (box) వింటున్నాడు: ఫోన్ మైక్ ఆఫ్. కారు మోడ్ ఆగాక మళ్లీ వింటాడు"); return; }
        goForeground("charging".equals(when)
                ? "మైక్ ఆఫ్. ఛార్జింగ్ పెట్టినప్పుడు మళ్లీ వింటాడు"
                : "మైక్ ఆఫ్. స్క్రీన్ ఆన్ చేసినప్పుడు మళ్లీ వింటాడు");
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            // Only a pause: the wake word stays switched on and comes back when Jarvis is opened.
            new Prefs(this).setWakePaused(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            lastError = "మైక్ అనుమతి లేదు";
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            goForeground(wordStatus != null ? wordStatus : WAKE_HINT);
        } catch (Exception e) {
            lastError = e.getMessage();
            stopSelf();
            return START_NOT_STICKY;
        }
        running = true;
        if (ACTION_RECHECK.equals(action)) {
            main.removeCallbacks(holdWatch);
            main.post(holdWatch);
        } else if (ACTION_PAUSE.equals(action)) {
            main.removeCallbacks(fallbackResume);
            if (MainActivity.homeCallWhileSpeaking()) return START_STICKY; // (the home tablet speaking: "Jarvis" stays heard)
            stopEngine();
            main.removeCallbacks(watchdog);
            main.postDelayed(watchdog, 60_000);
        } else if (ACTION_RESUME.equals(action)) {
            main.removeCallbacks(fallbackResume);
            main.removeCallbacks(watchdog);
            // A late "resume" (the floating card, a closing panel) while Jarvis is listening to him in another
            // screen would take the mic from that screen: wait for the talk to end (the watchdog looks again).
            if (micBusy()) main.postDelayed(watchdog, 60_000); else startEngine();
        } else {
            boolean paused = intent != null && intent.getBooleanExtra(EXTRA_PAUSED, false);
            if (paused) stopEngine(); else startEngine();
        }
        return START_STICKY; // if Android stops it for memory, it comes back (when Android allows it)
    }

    @Override public void onDestroy() {
        if (self == this) self = null;
        try { unregisterReceiver(phoneState); } catch (Exception ignored) {}
        try { unregisterReceiver(battery); } catch (Exception ignored) {}
        if (motion != null) motion.stop();
        running = false;
        main.removeCallbacksAndMessages(null);
        engineOn = false; hearing = false;
        holdCpu(false);
        if (engine != null) {
            engine.close();
            engine = null;
        }
        super.onDestroy();
    }

    // ---------- engine ----------

    private void startEngine() {
        if (engineOn) return;
        if (!allowedNow()) { sleeping(); return; }
        if (engine == null) {
            Prefs p = new Prefs(this);
            engine = new WakeEngine(this, p.wakeThreshold(), p.jarvisWord(), new WakeEngine.Listener() {
                @Override public void onWake(float score) { main.post(WakeService.this::onWake); }
                @Override public void onStatus(String text) {
                    main.post(() -> {
                        wordStatus = "ready".equals(text) ? null : text;
                        if (running) goForeground(wordStatus != null ? wordStatus : WAKE_HINT);
                    });
                }
                @Override public void onError(String message) {
                    main.post(() -> {
                        lastError = message;
                        boolean wasOn = engineOn;
                        engineOn = false; hearing = false;
                        holdCpu(false); // the listening thread is gone: don't keep the processor awake for nothing
                        if (!running) return;
                        goForeground("వేక్ వర్డ్ ఆగిపోయింది: " + message);
                        if (wasOn) {
                            // try again shortly (the mic may have been busy), backing off if it keeps failing
                            long now = android.os.SystemClock.elapsedRealtime();
                            if (now - engineStartedAt > 60000) engineErrors = 0;
                            long delay = Math.min(60000L, 5000L << Math.min(engineErrors, 4));
                            engineErrors++;
                            main.removeCallbacks(fallbackResume);
                            main.postDelayed(fallbackResume, delay);
                        }
                    });
                }
            });
        }
        engine.start();
        engineOn = true; hearing = true;
        engineStartedAt = android.os.SystemClock.elapsedRealtime();
        holdCpu(true);
        lastError = null;
        goForeground(wordStatus != null ? wordStatus : WAKE_HINT);
    }

    private void stopEngine() {
        if (engine != null) engine.stop();
        engineOn = false; hearing = false;
        holdCpu(false);
    }

    private void holdCpu(boolean on) {
        try {
            if (on) {
                if (cpu == null) {
                    PowerManager pm = getSystemService(PowerManager.class);
                    if (pm == null) return;
                    cpu = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:listen");
                    cpu.setReferenceCounted(false);
                }
                if (!cpu.isHeld()) cpu.acquire();
            } else if (cpu != null && cpu.isHeld()) {
                cpu.release();
            }
        } catch (Exception ignored) {}
    }

    /** Lights up a dark screen when Anil calls "Jarvis" (the panel also asks for this itself). */
    @SuppressWarnings("deprecation")
    private void wakeScreen() {
        try {
            PowerManager pm = getSystemService(PowerManager.class);
            if (pm == null || pm.isInteractive()) return;
            PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                    | PowerManager.ACQUIRE_CAUSES_WAKEUP | PowerManager.ON_AFTER_RELEASE, "jarvis:screen");
            wl.acquire(4000);
        } catch (Exception ignored) {}
    }

    /** Two shakes: open Jarvis just like saying "Jarvis". */
    private void onShake() {
        if (JarvisCamera.open) { Runnable cam = cameraWake; if (cam != null && !JarvisCamera.micInUse) cam.run(); return; } // the camera hears him itself
        Runnable ws0 = workshopWake;
        if (ws0 != null && (WorkshopActivity.front || GameStudioActivity.front || CircuitLabActivity.front || AppStudioActivity.front || LibraryActivity.front)) { if (!WorkshopVoice.micInUse) ws0.run(); return; } // (the workshop / 🎮 game studio / ⚡ circuit lab too)
        if (MainActivity.busyTalking()) return;
        stopEngine();
        wakeScreen();
        Vibrator v = getSystemService(Vibrator.class);
        if (v != null) v.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE));
        openJarvis();
    }

    /** Waiting a moment to see whether he said "Jarvis" to the watch (wrist raised), not to the phone. */
    private boolean waitingWatch;

    private void onWake() {
        if (!engineOn) return;
        // Jarvis's own announcement (a reminder, the car's question…) is sounding and said, or sounded like, "Jarvis": not him
        // calling (unless he chose to stop announcements by calling Jarvis: Settings → "Hey Jarvis" వేక్ వర్డ్)
        // (the car alert's own words in the phone's voice, or Jarvis talking while its question is out: never - they say "Jarvis")
        if (Announcer.phoneAudible() || Announcer.audible() && (CarCare.asking(this) || !new Prefs(this).announceWake())) return;
        if (CrashAlert.active && "fall".equals(CrashAlert.kind)) CrashAlert.ok(this); // "బాగున్నారా?": calling Jarvis means he is fine
        // the car alert asked "మెలకువగా ఉన్నారా?": calling Jarvis is his answer (no panel while he drives)
        if (CarCare.answered(this, "wake")) {
            Vibrator v = getSystemService(Vibrator.class);
            if (v != null) v.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE));
            return;
        }
        // The watch app (phase 2a): when he is talking to the watch, or has just raised his wrist, only the watch answers.
        if (WatchHub.talking() || WatchHub.wokeRecently(3000)) return;
        if (WatchHub.wakeStreaming()) {
            if (waitingWatch) return;
            waitingWatch = true;
            main.postDelayed(() -> {
                waitingWatch = false;
                if (engineOn && !WatchHub.talking() && !WatchHub.wokeRecently(3000)) wakeNow();
            }, 900);
            return;
        }
        wakeNow();
    }

    private void wakeNow() {
        if (!engineOn) return;
        if (CrashAlert.active && "fall".equals(CrashAlert.kind)) CrashAlert.ok(this); // "బాగున్నారా?" at home: calling Jarvis means he is fine
        boolean hush = MainActivity.homeCallWhileSpeaking(); // (the home tablet: called over his voice)
        stopEngine(); // free the microphone for the conversation
        if (hush) MainActivity.homeHush(); // (he stops talking at once, not when the screen comes up)
        wakeScreen();
        Vibrator v = getSystemService(Vibrator.class);
        if (v != null) v.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE));
        if (Tools.taskBusy()) { TaskEars.listenOnce(this, true); return; } // 🎙️ C: Jarvis is working an app: hear him there, no panel over it
        if (JarvisCamera.open) { // the camera is open: it listens to him itself (never a panel over it)
            Runnable cam = cameraWake;
            if (cam != null) cam.run();
            return;
        }
        Runnable ws = workshopWake;
        if (ws != null && (WorkshopActivity.front || GameStudioActivity.front || CircuitLabActivity.front || AppStudioActivity.front || LibraryActivity.front)) { ws.run(); return; } // 🛠️ the workshop / 🎮 game studio / ⚡ circuit lab in front listens itself: no panel over it
        // Look at the screen first (for "what's on my screen?"), then open Jarvis on top.
        final boolean[] opened = {false};
        Runnable open = () -> { if (!opened[0]) { opened[0] = true; openJarvis(); } };
        main.postDelayed(open, 700);
        JarvisAccessibility.capture(() -> main.post(open));
    }

    private void openJarvis() {

        Prefs wp = new Prefs(this);
        // (the home tablet: Jarvis on its big screen answers, never a panel; the car's box: its car screen when it is in
        // front, the small panel over Maps)
        Intent open = wp.compactPanel() && !wp.homeMode() && !(wp.carMode() && MainActivity.visible)
                ? new Intent(this, SheetActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                : new Intent(this, MainActivity.class).putExtra(MainActivity.EXTRA_WAKE, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        boolean opened = false;
        if (Settings.canDrawOverlays(this) || wp.carMode() && MainActivity.visible) { // (the car screen in front: it is Jarvis's own)
            try { startActivity(open); opened = true; } catch (Exception ignored) {}
        }
        if (!opened) {
            // Android blocks opening screens from the background without "display over other apps".
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL_ALERT, "Jarvis పిలుపు", NotificationManager.IMPORTANCE_HIGH));
            PendingIntent pi = PendingIntent.getActivity(this, 2, open,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n = new Notification.Builder(this, CHANNEL_ALERT)
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setContentTitle("చెప్పండి, " + new Prefs(this).name())
                    .setContentText("Jarvis తెరవడానికి నొక్కండి")
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .setTimeoutAfter(20000)
                    .build();
            nm.notify(ALERT_ID, n);
        }
        // If nobody starts a conversation, go back to listening for the wake word.
        main.removeCallbacks(fallbackResume);
        main.postDelayed(fallbackResume, 25000);
    }

    /** startForeground once; after that the notification is only updated (a repeated call can be refused in the background). */
    private boolean foreground;

    private void goForeground(String text) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.deleteNotificationChannel(OLD_CHANNEL);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Jarvis వింటున్నాడు (నిశ్శబ్దం)", NotificationManager.IMPORTANCE_MIN);
        ch.setShowBadge(false);
        ch.setSound(null, null);
        nm.createNotificationChannel(ch);
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, WakeService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Jarvis వింటున్నాడు")
                .setContentText(text)
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder((Icon) null, "ఆపు", stop).build())
                .build();
        if (foreground) {
            nm.notify(NOTE_ID, n);
            return;
        }
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        else startForeground(NOTE_ID, n);
        foreground = true;
    }
}
