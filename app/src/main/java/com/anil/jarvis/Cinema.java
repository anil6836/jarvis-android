package com.anil.jarvis;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 🎬 (Anil, 14 Dec 2026: Way2News read aloud in the middle of a video or a movie was a big nuisance.)
 * <ul>
 * <li>A: while another app plays a video or a song on the phone, Way2News headlines and chat messages are not said. They
 *     are kept, and about a minute after it stops Jarvis asks once: news first ("మీరు వీడియో చూస్తున్నప్పుడు Way2News లో 3
 *     వార్తలు వచ్చాయి. చదవమంటారా?"), then each chat, on the usual card.</li>
 * <li>B: సినిమా మోడ్ (a movie on the TV, where the phone plays nothing): the same for 3 hours, or until he turns it off.</li>
 * <li>D: while keeping, a soft "ting" and a buzz on his watch (its own switch).</li>
 * </ul>
 * Never held: calls, SOS, Amma's and safety alerts (they don't come this way). Driving, the car's box and the home tablet:
 * as before. Every switch off: exactly as before.
 */
final class Cinema {
    private Cinema() {}

    private static final String SP = "jarvis_cinema";
    private static final String CH = "jarvis_cinema";
    private static final String NOTE_TAG = "jarvis_cinema";
    private static final int NOTE_ID = 1;
    /** The small card on his watch (D). */
    private static final int WATCH_ID = 0xC1E4;
    /** After the video / song stops, this long before asking (a short pause is not the end). */
    static final long GRACE_MS = 60_000L;
    /** One ting / watch buzz in this time at most (a burst of messages is one ting). */
    static final long TING_GAP_MS = 60_000L;
    /** సినిమా మోడ్'s usual length, and the most it takes. */
    static final int DEFAULT_MIN = 180, MAX_MIN = 8 * 60;
    /** Headlines kept at most (the oldest go first). */
    static final int MAX_NEWS = 12;

    private static volatile Handler handler;

    private static Handler main() {
        Handler h = handler;
        if (h == null) handler = h = new Handler(Looper.getMainLooper());
        return h;
    }
    private static volatile Context app;
    private static volatile long lastPlaying, lastTing, releaseUntil;
    /** What was playing last: "song" (a music app) or "video" (anything else). */
    private static volatile String lastKind = "video";
    private static volatile boolean watchCard;

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences(SP, Context.MODE_PRIVATE); }

    // ---------------------------------------------------------------- the switches (Settings → కాల్స్)

    /** A: news and messages kept while a video / song plays (on unless he turns it off). */
    static boolean videoSwitch(Context c) { return sp(c).getBoolean("video_quiet", true); }

    static void setVideoSwitch(Context c, boolean on) {
        sp(c).edit().putBoolean("video_quiet", on).apply();
        if (!on) NotifyListener.kick(); // (anything kept: asked now)
    }

    /** D: the soft ting + the watch buzz while keeping. */
    static boolean tingSwitch(Context c) { return sp(c).getBoolean("ting", true); }

    static void setTingSwitch(Context c, boolean on) { sp(c).edit().putBoolean("ting", on).apply(); }

    /** 🎵 While a song plays (a music app): "pause" = the song stops a moment, Jarvis says it, the song goes on (his first
     *  choice, 14 Dec); "duck" = the song softer while Jarvis says it (as before); "keep" = kept like a video, asked after. */
    static final String SONG_PAUSE = "pause", SONG_DUCK = "duck", SONG_KEEP = "keep";

    static String songMode(Context c) {
        String m = sp(c).getString("song_mode", SONG_PAUSE);
        return SONG_DUCK.equals(m) || SONG_KEEP.equals(m) ? m : SONG_PAUSE;
    }

    static void setSongMode(Context c, String mode) {
        sp(c).edit().putString("song_mode", mode).apply();
        NotifyListener.kick(); // (songs no longer kept: what waits is asked now)
    }

    // ---------------------------------------------------------------- B: సినిమా మోడ్

    static long until(Context c) { return sp(c).getLong("until", 0); }

    /** సినిమా మోడ్ is on now (when its time ran out while nothing looked, it is cleared here). */
    static boolean on(Context c) {
        long u = until(c);
        if (u <= 0) return false;
        if (System.currentTimeMillis() < u) return true;
        sp(c).edit().remove("until").apply();
        return false;
    }

    /** On for this many minutes (0: 3 hours); returns the end as a Telugu clock ("రాత్రి 11:40"). */
    static String start(Context c, int minutes) {
        if (minutes <= 0) minutes = DEFAULT_MIN;
        minutes = Math.min(minutes, MAX_MIN);
        long u = System.currentTimeMillis() + minutes * 60_000L;
        sp(c).edit().putLong("until", u).apply();
        arm(c);
        note(c);
        return clock(u);
    }

    /** Off: whatever was kept is asked now (or after the video, if one still plays). */
    static void stop(Context c) {
        sp(c).edit().remove("until").apply();
        main().removeCallbacks(ender);
        note(c);
        NotifyListener.kick();
    }

    /** Its end, set again (after a restart too). */
    static void arm(Context c) {
        app = c.getApplicationContext();
        main().removeCallbacks(ender);
        long u = until(c);
        if (u > 0) main().postDelayed(ender, Math.max(1000L, u - System.currentTimeMillis() + 500L));
    }

    private static final Runnable ender = () -> {
        Context c = app;
        if (c == null) return;
        if (on(c)) { arm(c); return; }
        note(c);
        NotifyListener.kick();
    };

    /** "11:40 PM" → "రాత్రి 11:40". */
    static String clock(long at) {
        String en = new java.text.SimpleDateFormat("h:mm a", Locale.ENGLISH).format(new java.util.Date(at));
        String te = HomeCare.teClock(en);
        return te.isEmpty() ? en : te;
    }

    // ---------------------------------------------------------------- A: is a video / song playing?

    /** Music apps: "పాట వింటున్నప్పుడు" instead of "వీడియో చూస్తున్నప్పుడు". */
    private static final String[] MUSIC_APPS = {"com.spotify.music", "com.jio.media.jiobeats", "com.gaana", "com.bsbportal.music",
            "com.google.android.apps.youtube.music", "com.maxmpz.audioplayer", "com.amazon.mp3", "com.apple.android.music",
            "com.sec.android.app.music", "com.miui.player", "in.mohalla.sharechat.music", "com.shazam.android", "com.soundcloud.android"};

    static boolean musicApp(String pkg) {
        if (pkg == null) return false;
        for (String m : MUSIC_APPS) if (pkg.startsWith(m)) return true;
        String p = pkg.toLowerCase(Locale.ROOT); // (radio apps like the Telugu radios he listens to, other music / podcast players)
        return p.contains("radio") || p.contains("music") || p.contains("podcast") || p.contains("audioplayer") || p.endsWith(".fm") || p.contains(".fm.");
    }

    /** Jarvis's own sounds (radio, prayer, songs on the tablet, a book read aloud, a WhatsApp voice note): never "a video". */
    private static boolean ownSound() {
        return SoundService.radioOn || SoundService.prayerOn || HomeSongs.playing() || WaMedia.busy()
                || ReaderService.reading != null && !ReaderService.reading.isEmpty() && !ReaderService.paused;
    }

    /** Another app plays a video or a song right now. */
    static boolean playingNow(Context c) {
        // 1. a song / video session of another app (YouTube, Hotstar, Netflix, MX Player, Spotify…): needs notification access
        try {
            if (NotifyListener.enabled(c)) {
                MediaSessionManager msm = c.getSystemService(MediaSessionManager.class);
                List<MediaController> list = msm == null ? null : msm.getActiveSessions(new ComponentName(c, NotifyListener.class));
                if (list != null) {
                    for (MediaController mc : list) {
                        if (c.getPackageName().equals(mc.getPackageName())) continue;
                        if (Music.playing(mc)) { lastKind = musicApp(mc.getPackageName()) ? "song" : "video"; return true; }
                    }
                }
            }
        } catch (Exception ignored) {}
        // 2. apps without a session (reels, some players): media sound sounding right now, unless it is Jarvis's own
        //    (its voice, a card talking, its radio / songs / reader): only then is "music active" another app's
        if (ownSound() || Announcer.audible() || TopCard.busy() || MainActivity.busyTalking()) return false;
        try {
            AudioManager am = c.getSystemService(AudioManager.class);
            if (am != null && am.isMusicActive()) { lastKind = "video"; return true; }
        } catch (Exception ignored) {}
        return false;
    }

    /** True in the grace minute after the video / song was last seen playing. */
    static boolean inGrace(long now, long lastPlayingAt) { return lastPlayingAt > 0 && now - lastPlayingAt < GRACE_MS; }

    /**
     * News and chat messages are to be kept now (not said): సినిమా మోడ్, or a video / song playing (and the minute after it).
     * Never on the home tablet, while driving or in the car's box; not while he asked to hear the kept ones now.
     */
    static boolean quiet(Context c) {
        Prefs p = new Prefs(c);
        if (p.homeMode() || p.driving() || CarBox.on(c)) return false;
        long now = System.currentTimeMillis();
        if (releasing(c, now)) return false;
        if (on(c)) return true;
        if (!videoSwitch(c)) return false;
        if (playingNow(c)) {
            if (keepFor(lastKind, songMode(c))) { lastPlaying = now; return true; }
            lastPlaying = 0; // 🎵 a song, and he chose to hear it now (the song paused or softer): no grace minute
            return false;
        }
        return inGrace(now, lastPlaying);
    }

    /** Kept for this kind of sound: a video always; a song only when he chose "keep". */
    static boolean keepFor(String kind, String songMode) { return !"song".equals(kind) || SONG_KEEP.equals(songMode); }

    // ---------------------------------------------------------------- 🎵 "pause": the song stops a moment while Jarvis talks

    /** A music app's song is playing now (not a video, not Jarvis's own sound). */
    static boolean songNow(Context c) {
        try {
            if (!NotifyListener.enabled(c)) return false;
            MediaSessionManager msm = c.getSystemService(MediaSessionManager.class);
            List<MediaController> list = msm == null ? null : msm.getActiveSessions(new ComponentName(c, NotifyListener.class));
            if (list == null) return false;
            for (MediaController mc : list) {
                if (c.getPackageName().equals(mc.getPackageName())) continue;
                if (Music.playing(mc) && musicApp(mc.getPackageName())) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    private static android.media.AudioFocusRequest pauseReq;
    private static long pauseAt, talkDoneAt;

    /**
     * Before Jarvis says a headline or a message: with "pause" chosen and a song playing, the song stops (Android's
     * "transient" audio focus: music apps pause and play on by themselves when Jarvis lets go). Safe from any thread.
     */
    static void beforeTalk(Context c) {
        if (!SONG_PAUSE.equals(songMode(c)) || !songNow(c)) return;
        app = c.getApplicationContext();
        final Context a = app;
        main().post(() -> {
            try {
                if (pauseReq == null) {
                    AudioManager am = a.getSystemService(AudioManager.class);
                    android.media.AudioFocusRequest r = new android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                            .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                            .setOnAudioFocusChangeListener(change -> {}, main()).build();
                    if (am == null || am.requestAudioFocus(r) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return;
                    pauseReq = r;
                }
                pauseAt = System.currentTimeMillis();
                talkDoneAt = 0;
                main().removeCallbacks(songBack);
                main().postDelayed(songBack, 4000); // (the card comes up 2.5 s after: it is busy by then)
            } catch (Exception e) {
                pauseReq = null;
            }
        });
    }

    /** The song goes on once Jarvis has been quiet for a moment (or after 5 minutes at most, if a "done" got lost). */
    private static final Runnable songBack = () -> {
        long now = System.currentTimeMillis();
        boolean talking = Announcer.speaking() || TopCard.busy() || MainActivity.busyTalking();
        if (talking && now - pauseAt < 5 * 60_000L) { talkDoneAt = 0; main().postDelayed(Cinema.songBack(), 1000); return; }
        if (!talking && talkDoneAt == 0 && now - pauseAt < 5 * 60_000L) { talkDoneAt = now; main().postDelayed(Cinema.songBack(), 1500); return; }
        letSongGo();
    };

    private static Runnable songBack() { return songBack; }

    private static void letSongGo() {
        main().removeCallbacks(songBack);
        android.media.AudioFocusRequest r = pauseReq;
        pauseReq = null;
        Context a = app;
        if (r == null || a == null) return;
        try { AudioManager am = a.getSystemService(AudioManager.class); if (am != null) am.abandonAudioFocusRequest(r); } catch (Exception ignored) {}
    }

    /** "మీరు వీడియో చూస్తున్నప్పుడు" / "మీరు పాట వింటున్నప్పుడు" / "సినిమా మోడ్‌లో ఉన్నప్పుడు". */
    static String why(Context c) {
        if (on(c)) return "సినిమా మోడ్‌లో ఉన్నప్పుడు";
        return "song".equals(lastKind) ? "మీరు పాట వింటున్నప్పుడు" : "మీరు వీడియో చూస్తున్నప్పుడు";
    }

    // ---------------------------------------------------------------- "🔊 ఇప్పుడే చెప్పు"

    /** He wants the kept ones now, video or not (for up to 10 minutes, until all are asked). */
    static void sayNow(Context c) {
        releaseUntil = System.currentTimeMillis() + 10 * 60_000L;
        NotifyListener.kick();
    }

    private static boolean releasing(Context c, long now) {
        if (releaseUntil == 0) return false;
        if (now > releaseUntil || newsCount(c) == 0 && NotifyListener.keptWaiting() == 0) { releaseUntil = 0; return false; }
        return true;
    }

    // ---------------------------------------------------------------- the kept headlines (kept across a restart)

    private static JSONArray news(Context c) {
        try { return new JSONArray(sp(c).getString("news", "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    static int newsCount(Context c) { return news(c).length(); }

    /** A Way2News headline kept instead of said. */
    static void keepNews(Context c, String pkg, String text) {
        synchronized (Cinema.class) {
            JSONArray a = news(c);
            try { a.put(new JSONObject().put("t", text).put("p", pkg == null ? "" : pkg).put("w", why(c)).put("at", System.currentTimeMillis())); } catch (Exception ignored) {}
            JSONArray out = new JSONArray();
            for (int i = Math.max(0, a.length() - MAX_NEWS); i < a.length(); i++) out.put(a.opt(i));
            sp(c).edit().putString("news", out.toString()).apply();
        }
        kept(c);
    }

    /** The kept headlines (oldest first), now taken out: {text, pkg, why, at}. */
    static List<String[]> takeNews(Context c) {
        List<String[]> out = new ArrayList<>();
        synchronized (Cinema.class) {
            JSONArray a = news(c);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null || o.optString("t").isEmpty()) continue;
                out.add(new String[]{o.optString("t"), o.optString("p"), o.optString("w"), String.valueOf(o.optLong("at"))});
            }
            sp(c).edit().remove("news").apply();
        }
        note(c);
        return out;
    }

    /** Night mode came on: news is never read at night (as before), so the kept ones go. */
    static void dropNews(Context c) {
        sp(c).edit().remove("news").apply();
        note(c);
    }

    /** Something new was kept (a headline, or a chat's messages): the note's count, and D. */
    static void kept(Context c) {
        note(c);
        ting(c);
    }

    /** {say, ask, the brain's note} for the kept headlines. */
    static String[] newsWords(String name, String why, List<String> heads) {
        int n = heads.size();
        String say = name + ", " + why + " Way2News లో " + (n == 1 ? "ఒక వార్త వచ్చింది." : n + " వార్తలు వచ్చాయి.");
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < n; i++) {
            String t = heads.get(i);
            if (t.length() > 300) t = t.substring(0, 300) + "…";
            all.append(i + 1).append(") ").append(t).append(i < n - 1 ? " | " : "");
        }
        String context = " [" + n + " Way2News headline" + (n == 1 ? "" : "s") + " kept (not read aloud) while he watched a video / had cinema mode on. In order: "
                + all + ". Read " + (n == 1 ? "it" : "ALL of them in order, briefly,") + " ONLY if he says yes (అవును/చదువు); if he says no, just say సరే.]";
        return new String[]{say, "చదవమంటారా?", context};
    }

    // ---------------------------------------------------------------- the note in the shade, D's ting and watch buzz

    /** "📰 3 వార్తలు · 💬 2 మెసేజ్‌లు" ("" when nothing). */
    static String keptLine(int news, int msgs) {
        List<String> parts = new ArrayList<>();
        if (news > 0) parts.add("📰 " + news + (news == 1 ? " వార్త" : " వార్తలు"));
        if (msgs > 0) parts.add("💬 " + msgs + (msgs == 1 ? " మెసేజ్" : " మెసేజ్‌లు"));
        return String.join(" · ", parts);
    }

    /** The shade note's {title, text}: సినిమా మోడ్ on, or what was kept while a video played; null: no note. */
    static String[] noteText(boolean cinema, String untilClock, String why, int news, int msgs) {
        String kept = keptLine(news, msgs);
        if (cinema) {
            return new String[]{"🎬 సినిమా మోడ్ ఆన్ · " + untilClock + " వరకు",
                    kept.isEmpty() ? "వార్తలు, మెసేజ్‌లు చదవను: దాచి, అయ్యాక అడుగుతాను. కాల్స్, SOS మామూలుగానే."
                            : "దాచినవి: " + kept + ". అయ్యాక \"చదవమంటారా?\" అని అడుగుతాను."};
        }
        if (kept.isEmpty()) return null;
        String doing = why.contains("పాట") ? "మీరు పాట వింటున్నారు" : "మీరు వీడియో చూస్తున్నారు";
        return new String[]{"🎬 దాచాను: " + kept, doing + ". అయ్యాక \"చదవమంటారా?\" అని అడుగుతాను."};
    }

    /** The note in the shade (no sound, no pop-up), updated; gone when nothing is kept and సినిమా మోడ్ is off. */
    static void note(Context c) {
        try {
            int news = newsCount(c), msgs = NotifyListener.heldCount();
            boolean cinema = on(c);
            String[] t = noteText(cinema, cinema ? clock(until(c)) : "", why(c), news, msgs);
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            if (t == null) {
                if (nm != null) nm.cancel(NOTE_TAG, NOTE_ID);
                if (watchCard) { watchCard = false; WatchAlerts.directGone(c, WATCH_ID); }
                return;
            }
            if (nm == null) return;
            NotificationChannel ch = new NotificationChannel(CH, "🎬 వీడియో / సినిమా సమయంలో దాచినవి", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
            Notification.Builder b = new Notification.Builder(c, CH)
                    .setSmallIcon(android.R.drawable.ic_lock_silent_mode)
                    .setContentTitle(t[0])
                    .setContentText(t[1])
                    .setStyle(new Notification.BigTextStyle().bigText(t[1]))
                    .setOnlyAlertOnce(true)
                    .setShowWhen(false)
                    .setOngoing(cinema)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setPublicVersion(new Notification.Builder(c, CH).setSmallIcon(android.R.drawable.ic_lock_silent_mode)
                            .setContentTitle(cinema ? "🎬 సినిమా మోడ్ ఆన్" : "🎬 Jarvis").build())
                    .setLocalOnly(true); // (the watch gets its own small card, D)
            if (news + msgs > 0) b.addAction(new Notification.Action.Builder(null, "🔊 ఇప్పుడే చెప్పు", intent(c, CardShade.OP_KEPT_NOW)).build());
            if (cinema) b.addAction(new Notification.Action.Builder(null, "⏹ సినిమా మోడ్ ఆఫ్", intent(c, CardShade.OP_CINEMA_OFF)).build());
            nm.notify(NOTE_TAG, NOTE_ID, b.build());
        } catch (Exception ignored) {}
    }

    private static PendingIntent intent(Context c, String op) {
        Intent i = new Intent(c, CardShade.class).setAction(CardShade.ACTION).putExtra("op", op)
                .setData(android.net.Uri.parse("jarvis-cinema://" + op));
        return PendingIntent.getBroadcast(c, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** From the note's buttons (main thread). */
    static void action(Context c, String op) {
        if (CardShade.OP_CINEMA_OFF.equals(op)) stop(c);
        else if (CardShade.OP_KEPT_NOW.equals(op)) sayNow(c);
    }

    /** D: a soft ting in the video's own sound (in the earphones if he wears them) and a buzz with a small card on his watch. */
    static void ting(Context c) {
        if (!tingSwitch(c)) return;
        long now = System.currentTimeMillis();
        if (now - lastTing < TING_GAP_MS) return;
        lastTing = now;
        new Thread(() -> {
            ToneGenerator g = null;
            try {
                g = new ToneGenerator(AudioManager.STREAM_MUSIC, 30);
                g.startTone(ToneGenerator.TONE_PROP_BEEP, 120);
                Thread.sleep(400);
            } catch (Exception ignored) {
            } finally {
                if (g != null) try { g.release(); } catch (Exception ignored) {}
            }
        }, "jarvis-cinema-ting").start();
        try {
            if (WatchHub.known(c)) {
                String line = keptLine(newsCount(c), NotifyListener.heldCount());
                WatchAlerts.direct(c, WATCH_ID, "info", "🎬 Jarvis దాచింది", (line.isEmpty() ? "కొత్తది వచ్చింది" : line) + " · అయ్యాక అడుగుతాను", null);
                watchCard = true;
            }
        } catch (Exception ignored) {}
    }
}
