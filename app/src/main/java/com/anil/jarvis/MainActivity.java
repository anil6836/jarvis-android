package com.anil.jarvis;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.ExifInterface;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.speech.SpeechRecognizer;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.UnknownHostException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class MainActivity extends Activity implements Tools.Host, VoiceIO.Listener, Store.Listener, LiveSession.Listener, LiveScreen.Actions {
    /** The theme this screen was built with (a change in Settings rebuilds it). */
    private int builtTheme;
    static final String EXTRA_WAKE = "wake";
    /** The car's box just started (BOOT): the car screen greets the new trip. */
    static final String EXTRA_CAR_BOOT = "car_boot";
    static final String EXTRA_BRIEF = "brief";
    /** Opened from a notification with a question to ask Jarvis right away. */
    static final String EXTRA_ASK = "jarvis_ask";
    /** From the car box's Home button (CarHomeActivity): the car screen, nothing else. */
    static final String EXTRA_CAR_HOME = "jarvis_car_home";
    /** 🚗 The home tablet's Settings → "కారు స్క్రీన్ తెరువు": the car screen over her home screen (his look at a new build first). */
    static final String EXTRA_TAB_CAR = "jarvis_tab_car";
    /** The tablet's car screen goes back to her home screen by itself after this long untouched (Anil: 30 minutes). */
    static final long TAB_CAR_IDLE_MS = 30 * 60_000L;
    /** From the features screen: what to show as his message for EXTRA_ASK, a request to finish typing, an action. */
    static final String EXTRA_LABEL = "jarvis_label", EXTRA_FILL = "jarvis_fill", EXTRA_DO = "jarvis_do";
    /** Open the document scanner (from the scan_document tool, possibly started from the Hey Jarvis panel). */
    static final String EXTRA_SCAN = "jarvis_scan";
    /** True while the Jarvis screen is in front (then a fresh screenshot would only show Jarvis). */
    static volatile boolean visible;
    private static final String BRIEF_PROMPT = "నాకు ఇప్పటి బ్రీఫింగ్ ఇవ్వు: సమయానికి తగ్గ పలకరింపు, ఈరోజు తేదీ, నా లొకేషన్‌లో వాతావరణం (get_weather వాడు), ఈరోజు క్యాలెండర్, రిమైండర్లు, నా యాక్టివ్ మిషన్లలో ముఖ్యమైనవి, బ్యాటరీ తక్కువగా ఉంటే అది కూడా. 6 వాక్యాలు మించకుండా.";
    private static final int REQ_CAMERA_PERM = 24, REQ_PHOTO_CAM = 25, REQ_FACE_CAM = 26;
    private CameraPanel camera;
    private FrameLayout cameraBox;
    private LinearLayout reminderList;
    private TextView reminderLabel;
    /** True from the moment Anil starts talking until Jarvis has finished answering. Set it with talking(). */
    static volatile boolean inConversation;
    private static volatile long talkingSince;
    /** A Live (real-time) talk is running on the main screen (it goes on while the screen is minimised). */
    static volatile boolean liveOn;

    static void talking(boolean on) {
        if (on) Rest.awake();
        if (on && !inConversation) talkingSince = System.currentTimeMillis();
        inConversation = on;
    }

    /**
     * True while Anil and Jarvis are really talking: then the wake word, message read-outs and Jarvis's own
     * remarks wait. A flag left on by a talk that ended without saying so would keep them silent for good,
     * so after 3 minutes with no Jarvis screen, panel or Live open it is let go.
     */
    /**
     * The home tablet while Jarvis is only speaking (not listening, no call): "Jarvis" is listened for over his voice, so
     * అమ్మగారు can stop him and ask something else (Anil, 24 Oct) — not while his words have his own name in them.
     */
    static boolean homeCallWhileSpeaking() {
        MainActivity a = homeNow;
        return a != null && a.home != null && !a.isFinishing() && a.voice.speaking && !a.voice.listening && a.live == null
                && !a.voice.saysJarvis() && !HomeVideo.holding(a);
    }

    /** "Jarvis" was heard over his voice on the home tablet: he stops at once (main thread); the wake then asks "చెప్పండి". */
    static void homeHush() {
        MainActivity a = homeNow;
        if (a == null || a.home == null || a.isFinishing() || !a.voice.speaking) return;
        if (HomeBible.reading) HomeBible.stop(); // (stops where it is: "బైబిల్ చదువు" goes on from there)
        a.homeAskListen = false;
        a.lastWasVoice = false;
        a.voice.stopSpeaking();
    }

    static boolean busyTalking() {
        if (JarvisCamera.open) return true; // the camera is open: no panel or remark over it (its mic: WakeService.micBusy)
        if (SheetActivity.talkingNow()) return true; // the panel is talking, even if another screen cleared the flag
        if (TopCard.talkingNow()) return true; // a message card is talking with him (however long)
        if (WatchHub.talking()) return true; // he is talking with Jarvis on the watch
        if (!inConversation) return false;
        if (visible || liveOn || SheetActivity.open) return true;
        if (System.currentTimeMillis() - talkingSince < 3 * 60_000L) return true;
        talking(false);
        return false;
    }

    private static final int REQ_CAMERA = 11, REQ_GALLERY = 12, REQ_FILE = 13, REQ_PERMS = 21, REQ_MIC = 22, REQ_LIVE = 23;

    private Prefs prefs;
    private Store store;
    private Tools tools;
    private Brain brain;
    private VoiceIO voice;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private HoloOrb orb;               // the hologram core in the header (same states as OrbView)
    private FaceView face;             // Jarvis's face on the home screen (Settings → Jarvis ముఖం)
    private HomeScreen home;           // the home Jarvis's screen (a tablet at home), over the chat; null on the phone
    private CarScreen car;             // 🚗 the car Jarvis's screen (the car's Android box), over the chat; null elsewhere
    /** 🚗 The home tablet showing the car screen over her home screen (tabCar): the root both sit in, the small bar on top. */
    private FrameLayout homeRoot;
    private boolean tabCar;
    private long tabCarTouched;
    /** He left the tablet's car screen by his own tap (its ⚙️, an app from its ▦): it waits for him; anything else closes it. */
    private boolean tabCarOwnTrip;
    /** Only the tablet's own ⚙️ button opens it (its PIN in front): set there just before, honoured once within 10 s. */
    static volatile long tabCarAllowedAt;
    private LinearLayout tabBar;
    private TextView tabLabel, tabDriveKey, tabCloseKey;
    private FrameLayout faceBox;
    private TextView faceNote;         // 👁 while the front camera is watching
    private FaceSight sight;           // the front camera (only while the face is on the screen)
    private BodyView phoneBody;        // the new Jarvis in the face's place (Settings → Jarvis ముఖం → స్టైల్)
    private boolean sightPaused;       // it stopped by itself (no one for 10 minutes): waits for a tap or the next visit
    private boolean keyboardUp;
    private int tab;                   // the tab on the screen
    private FrameLayout stageView;     // the chat panels (keep at least ~190dp for them)
    private int faceRoom = -1;         // the face's height that leaves the chat its room (px); 0 = no room, -1 = not measured yet
    private boolean askingFace;        // the one-time camera question is on the screen
    private String feelingNext;        // the feeling for the next thing Jarvis says (his greeting)
    private static final java.util.Set<String> sightErrorsShown = new java.util.HashSet<>();
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener faceKeys =
            (sp, key) -> { if (key != null && key.startsWith("face_")) main.post(this::updateFace); };
    /** Added to a question that carries his front-camera picture. */
    private static final String SEE_ME = "\n\n(Attached: a live front-camera picture of whoever is talking to you right now, usually Anil. It is how you see him: "
            + "use it only when it matters (how he looks or feels, something he shows you, or when he asks about it); do not describe it otherwise.)";
    private TextView greeting;
    private HudDashboard hudDash;      // status tiles under the header (chat tab only)
    /** Jarvis's screen in front now (the charging card goes on it), else null. */
    static MainActivity front;
    /** The phone's new main-screen look (null = the old screen, exactly as before). */
    private LookScreen lookUi;
    private String builtLook = MainLook.OLD;
    private TextView status, clock, dateView, setupCard, undoBar;
    private LinearLayout chatList, missionList, doneList, memoryList;
    private TextView missionEmpty, memoryEmpty, doneLabel, missionCount, memoryCount;
    private ScrollView chatScroll;
    private final View[] panels = new View[3];
    private final TextView[] tabLabels = new TextView[3];
    private final View[] tabLines = new View[3];
    private LinearLayout dock, attachRow;
    private ImageView attachThumb;
    private EditText input;
    private FrameLayout actionBtn;
    private TextView updateBanner;                                  // "new version" note (never downloads by itself)
    private final Karaoke karaoke = new Karaoke();                 // highlights the word being spoken
    private final List<TextView> jarvisBodies = new ArrayList<>();   // Jarvis's reply bubbles, oldest first
    private FrameLayout pauseBtn;   // ⏸/▶ while Jarvis is speaking (like Google Assistant)
    private IconView pauseIcon;
    private IconView actionIcon;

    private String pendingPhoto;       // base64 JPEG (or "pdf:..." for a PDF) waiting to be sent
    /** Sent by itself as soon as the photo is attached (the 🧾 bill chip). */
    private String autoPrompt;
    private static final String BILL_PROMPT = "ఈ ఫోటో ఒక బిల్లు / రసీదు. కట్టిన మొత్తం (Grand Total, GST తో), షాప్ పేరు, బిల్లు తేదీ చదివి, "
            + "కేటగిరీ ఎంచుకుని add_expense తో నా ఖర్చుల్లో ఒక్కసారి చేర్చు. మొత్తం స్పష్టంగా కనిపించకపోతే చేర్చకుండా నన్ను అడుగు. చేర్చాక ఏం చేర్చావో ఒక వాక్యంలో చెప్పు.";
    private static final String EXPIRY_PROMPT = "ఈ ఫోటో ఒక డాక్యుమెంట్ (ఇన్సూరెన్స్ / డ్రైవింగ్ లైసెన్స్ / PUC / RC / పాలసీ / వారంటీ లాంటిది). "
            + "అది ఏ డాక్యుమెంట్, దాని గడువు తేదీ (valid till / expiry / valid upto) చదివి expiry add తో చేర్చు: what = తెలుగులో చిన్న పేరు (ఉదా: 'బైక్ ఇన్సూరెన్స్'), date = YYYY-MM-DD. "
            + "పాలసీ / లైసెన్స్ / ఆధార్ నంబర్లు ఏవీ సేవ్ చేయకు, చెప్పకు. తేదీ స్పష్టంగా కనిపించకపోతే చేర్చకుండా నన్ను అడుగు. చేర్చాక ఒక వాక్యంలో చెప్పు.";
    private static final String WARRANTY_PROMPT = "ఈ ఫోటో ఒక వస్తువు కొన్న బిల్లు (TV, ఫ్రిజ్, ఫోన్, మిక్సీ లాంటిది). వస్తువు పేరు (బ్రాండ్, మోడల్), షాప్, కొన్న తేదీ, మొత్తం, "
            + "వారంటీ ఎన్ని నెలలు (బిల్లు మీద ఉంటే) చదివి expiry add_warranty తో చేర్చు: what = తెలుగులో చిన్న పేరు (ఉదా: 'Samsung TV'), bought = YYYY-MM-DD, months. "
            + "వారంటీ కాలం బిల్లు మీద లేకపోతే చేర్చకుండా నన్ను అడుగు. సీరియల్ / IMEI నంబర్లు సేవ్ చేయకు. చేర్చాక ఒక వాక్యంలో చెప్పు, ఖర్చుల్లో కూడా చేర్చాలా అని అడుగు.";
    /** 👤 B: the gallery photo picked to introduce someone by face (matched on the phone, never sent). */
    private static final String MEET_PROMPT = "👤 meet from photo";
    private String meetName = "";
    private boolean meetOwner;

    /** 👤 B (Tools meet from_photo): the gallery opens; the picked photo's face is learned under this name. Main thread. */
    void meetFromPhoto(String name, boolean owner) {
        meetName = name;
        meetOwner = owner;
        autoPrompt = MEET_PROMPT;
        autoLabel = null;
        autoAt = System.currentTimeMillis();
        openGallery();
    }

    private static final String HOMEWORK_PROMPT = "ఈ ఫోటోలో పిల్లల హోంవర్క్ / ప్రశ్న ఉంది. జవాబు మాత్రమే చెప్పకు: పిల్లలకి అర్థమయ్యేలా సరళమైన తెలుగులో "
            + "ఒక్కొక్క స్టెప్ నేర్పించు (లెక్క అయితే ప్రతి స్టెప్ ఎందుకో చెప్పు; ఇంగ్లీష్ / సైన్స్ అయితే అర్థం, ఉదాహరణ). చివర్లో ఇలాంటిదే ఒక చిన్న ప్రాక్టీస్ ప్రశ్న ఇవ్వు, జవాబు వాళ్లనే చెప్పమను.";
    private static final String PLANT_PROMPT = "ఈ ఫోటోలో ఒక మొక్క / పంట / ఆకు ఉంది. ఏ మొక్కో, ఏ తెగులు / పురుగు / పోషక లోపం కావచ్చో చెప్పు (ఖచ్చితంగా తెలియకపోతే అలాగే చెప్పు). "
            + "ముందు సహజ పద్ధతులు (వేప నూనె, కుళ్లిన ఆకులు తీసేయడం, నీళ్లు, ఎండ), తర్వాత అవసరమైతే మందు పేరు, లేబుల్ మీద మోతాదు ప్రకారం, గ్లోవ్స్ / మాస్క్ జాగ్రత్తలతో. "
            + "పొలం అయితే దగ్గర్లోని రైతు వేదిక / వ్యవసాయ అధికారిని (AEO) సంప్రదించమని చెప్పు. చిన్నగా, తెలుగులో.";
    private static final String CARD_PROMPT = "ఈ ఫోటో ఒక విజిటింగ్ కార్డ్. పేరు, ఫోన్ నంబర్(లు), ఈమెయిల్, కంపెనీ, హోదా, అడ్రస్ చదివి చిన్నగా చెప్పు, "
            + "తర్వాత save_contact తో కాంటాక్ట్స్ యాప్‌లో సేవ్ ఫారం తెరువు (నేను చూసి సేవ్ నొక్కుతాను). ఏదైనా స్పష్టంగా లేకపోతే ఆ వివరం వదిలేయి.";
    /** A medical test report (photo or PDF) explained simply. */
    private static final String REPORT_PROMPT = "ఇది నా మెడికల్ టెస్ట్ రిపోర్ట్ (బ్లడ్, షుగర్, థైరాయిడ్, లివర్, కిడ్నీ, కొలెస్ట్రాల్ లాంటిది). సరళమైన తెలుగులో చెప్పు: "
            + "ముందు రిపోర్ట్‌లో ఇచ్చిన నార్మల్ రేంజ్ కంటే ఎక్కువ / తక్కువ ఉన్నవి, తర్వాత మిగతావి నార్మల్ అని ఒక్క మాటలో. ప్రతి టెస్ట్‌కి: పేరు తెలుగులో (అది దేని గురించి), "
            + "విలువ, నార్మల్ / ఎక్కువ / తక్కువ; రిపోర్ట్‌లో రేంజ్ లేకపోతే సాధారణ రేంజ్ అని చెప్పి వాడు. తేడా ఉన్నవాటికి అర్థం ఒక్క వాక్యంలో, భయపెట్టకుండా. "
            + "చివర్లో డాక్టర్‌ని అడగాల్సిన 2-3 ప్రశ్నలు. మందుల పేర్లు, మోతాదులు చెప్పకు; ఖచ్చితమైన నిర్ధారణ డాక్టర్‌దే అని ఒక్క మాట. "
            + "రిపోర్ట్ 3 రోజుల లోపలిదై షుగర్ లేదా BP విలువ ఉంటే 'ఇది మీ రిపోర్టేనా? మీ రీడింగ్స్‌లో రాసుకోనా?' అని అడిగి, అవును అంటేనే health_log add తో రాసుకో. పేరు, వయసు, ఫోన్, ID / సాంపిల్ నంబర్లు చదవకు, ఎక్కడా రాయకు. "
            + "చదవలేని భాగం ఉంటే అలాగే చెప్పు, ఊహించకు.";
    /** The label shown for an automatic photo / file request (null = the bill's). */
    private String autoLabel;
    /** When the chip was tapped: its request only goes with a photo / file picked within a few minutes. */
    private long autoAt;

    /** The chip's request, or null when there is none or it is old (abandoned somewhere: a denied camera, a file too big). */
    private String takeAuto() {
        String p = autoPrompt;
        autoPrompt = null;
        if (p != null && System.currentTimeMillis() - autoAt > 5 * 60_000L) { autoLabel = null; return null; }
        return p;
    }
    private Bitmap pendingThumb;
    private String pendingFileText;    // a text file's contents waiting to be sent
    private String pendingFileName;    // name of the attached file (PDF or text), or null
    private TextView attachText;
    private boolean busy;
    private boolean paused;
    private boolean lastWasVoice;
    /** This listen is the optional one after an answer: silence there just ends the talk. */
    private boolean followListen;
    private volatile int generation;   // increases with every request, so a stopped answer is ignored (and its tools stop)
    /** The AI request of the question now on its way: ⏹ / a new question / closing cuts it at once (Http.Cancel). */
    private volatile Http.Cancel inflight;

    private void cutInflight() {
        Http.Cancel k = inflight;
        inflight = null;
        if (k != null) k.cancel();
        Filler.stop(); // (a "ఒక్క క్షణం" for the dropped answer stops too)
    }

    /** ⚡ E: the answer's words, waiting for its voice to start (shown then, or after 2.5 s at most); null: none. */
    private String heldReply;
    private final Runnable showHeld = this::showHeldReply;

    private void showHeldReply() {
        main.removeCallbacks(showHeld);
        String r = heldReply;
        if (r == null) return;
        heldReply = null;
        removeThinking();
        addMessage("assistant", r, System.currentTimeMillis(), null);
    }
    private Runnable pendingUndo;
    private LiveTalk live;             // an open real-time voice conversation (Gemini Live or OpenAI Live), or null
    private TextView liveBubble;       // Jarvis's reply while it is still being spoken
    private LiveScreen liveScreen;     // the full-screen Live view (hologram core, mute, end)
    private IconView micIcon;          // the mic inside the message box: speak instead of typing

    // ================================================================ lifecycle

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.loadTheme(this); // the chosen colours, before anything is built
        builtTheme = Ui.themeVersion;
        setVolumeControlStream(AudioManager.STREAM_MUSIC); // volume keys = songs; while Jarvis speaks, its voice (onSpeakStart)
        prefs = new Prefs(this);
        store = Store.get(this);
        store.listener = this;
        tools = new Tools(this, store, prefs);
        brain = new Brain(prefs, store, tools);
        voice = new VoiceIO(this, prefs, this);
        View ui = buildUi();
        if (prefs.homeMode()) { // the home Jarvis: its big screen over the chat (the chat stays under it, one tap away)
            FrameLayout f = new FrameLayout(this);
            f.addView(ui, new FrameLayout.LayoutParams(-1, -1));
            home = new HomeScreen(this, prefs, homeHost);
            f.addView(home, new FrameLayout.LayoutParams(-1, -1));
            homeRoot = f; // (🚗 the tablet's car screen, when he opens it, goes over her home screen here)
            CarBox.tab = false; // (a fresh screen: her home screen first, the car screen only when he opens it)
            CarBox.tabDrive = false;
            tabCarGiveBack(); // (her Jarvis's clothes / skin and the sound, if a tablet car screen was cut off)
            setContentView(f);
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            homeNow = this;
            // shown over the lock screen (a lock with no PIN), so a woken screen comes straight to Jarvis
            if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true);
            else getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
            HomeCare.start(this); // అమ్మగారు's day: meals, tablets, water, checks, the home link
        } else if (prefs.carMode()) { // 🚗 the car's box: its car screen over the chat (the chat stays under it)
            FrameLayout f = new FrameLayout(this);
            f.addView(ui, new FrameLayout.LayoutParams(-1, -1));
            car = new CarScreen(this, prefs, carHost);
            f.addView(car, new FrameLayout.LayoutParams(-1, -1));
            setContentView(f);
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true);
            else getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); // (the car's display: Jarvis's screen stays while the car is on)
            main.postDelayed(this::carGreet, 2500); // C10: "శుభ ప్రయాణం" once per trip
        } else {
            setContentView(ui);
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
        getSharedPreferences("jarvis", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(faceKeys);
        getWindow().setStatusBarColor(lookUi != null ? lookUi.barTop() : Ui.BG_TOP);
        getWindow().setNavigationBarColor(lookUi != null ? lookUi.barBottom() : Ui.BG_BOTTOM);
        renderChat();
        onStoreChanged();
        tick();
        handleIntent(getIntent());
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        if (sight != null && sight.isOn()) { sight.stopAndWait(700); updateFace(); } // the front camera's picture turned with the phone
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override protected void onResume() {
        super.onResume();
        try { MindFace.refresh(this); } catch (Throwable ignored) {} // 🧠 S29: a camera service may start only while Jarvis is on screen
        TopCard.stepAsideExceptCall(); // a message card talking at the top stops: this screen talks now (a ringing call's card stays)
        Ui.loadTheme(this);
        if (builtTheme != Ui.themeVersion) { recreate(); return; } // the theme changed while this screen was open
        if (prefs.homeMode() != (home != null)) { recreate(); return; } // the home Jarvis was switched on / off in settings
        if (prefs.carMode() != (car != null && !tabCar)) { recreate(); return; } // the car Jarvis was switched on / off in settings (🚗 the tablet's car screen is not that)
        if (!LookScreen.current(this, prefs).equals(builtLook)) { recreate(); return; } // 🎨 he chose another main-screen look
        if (lookUi != null && lookUi.compact != FaceSight.faceOn(this)) { recreate(); return; } // (the face on / off: the stage's size)
        if (tabCar) { // (back from its own ⚙️ / an app he opened from it: he is still looking; long away: her screen)
            if (tabCarOwnTrip) tabCarTouched = android.os.SystemClock.uptimeMillis();
            tabCarOwnTrip = false;
            if (android.os.SystemClock.uptimeMillis() - tabCarTouched > TAB_CAR_IDLE_MS) closeTabCar();
        }
        if (car != null) car.themeChanged(); // (the theme, his colour, the dance choice, Jarvis's look: from Settings)
        if (car == null && CarApps.homeOn(this)) CarApps.setHome(this, false); // (car mode off: the box's own Home again; the phone never has it)
        try { PcSync.opened(this); } catch (Exception ignored) {} // 🔄 3.1: the laptop's note changes + our news (paired only; at most every 2 min)
        paused = false;
        visible = true;
        front = this;
        if (home != null || car != null) fullScreen();
        main.removeCallbacks(cancelIfAway);
        store.listener = this;
        refreshBrainPill(); // (🔓 a Venice key saved / emptied in Settings: the switch comes / goes)
        // Opening Jarvis switches the wake word back on after "ఆపు" in the notification.
        if (prefs.wakePaused()) prefs.setWakePaused(false);
        Reminders.scheduleBriefing(this);
        Proactive.schedule(this);
        Faith.schedule(this); // the morning verse / church reminder
        SoundService.restoreAfterPrayer(this);
        JarvisWidget.refresh(this);
        orb.invalidate();
        updateSetup();
        if (live == null && !busy && !voice.listening && !voice.speaking) setIdle();
        if (live == null && !busy) renderChat();
        syncWakeService();
        if (hudDash != null) hudDash.start();
        if (lookUi != null) lookUi.start();
        if (home != null && !tabCar) home.start(); // (🚗 the tablet's car screen over it: her screen rests until he leaves)
        if (car != null) car.start();
        if (home != null) HomeVideo.screenBack(this); // (back from her video call: the mic and the voice are Jarvis's again)
        UpdateJob.schedule(this); // "new version" notification when a build is out
        BackupJob.schedule(this); // the daily Drive backup (once he has set it up)
        String restored = Backup.takeRestoreNote(this); // just restarted after bringing a backup back
        if (restored != null) new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("♻️ బ్యాకప్").setMessage(restored)
                .setPositiveButton("సెట్టింగ్స్ తెరువు", (d, w) -> startActivity(new Intent(this, SettingsActivity.class)))
                .setNegativeButton("సరే", null).show();
        cancelOldBackupJob();
        NotifyListener.ensureBound(this); // Android has notification access for Jarvis but stopped sending messages: reconnect
        if (FindPhone.running() && FindPhone.age() > 10000) FindPhone.stop(this); // found it (not the ring he just asked for)
        MedicalId.update(this);
        Life.endNightIfMorning(this);     // a night mode left on from last night
        new Thread(() -> Updater.cleanup(getApplicationContext()), "jarvis-cleanup").start();
        showUpdateBanner();
        Updater.lookSoon(this, this::showUpdateBanner);
        sightPaused = false;
        updateFace();
    }

    /** "New version" note at the top of the chat; tapping it opens the update in Settings. */
    /** The charger went in / out: the statuses now (the 🔋 liquid), not at the next half minute. */
    void chargeChanged() { if (hudDash != null) hudDash.refreshNow(); }

    private void showUpdateBanner() {
        if (updateBanner == null || isFinishing()) return;
        boolean show = Updater.newAvailable(this);
        updateBanner.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) updateBanner.setText("⬆  Jarvis కొత్త వెర్షన్ 1.0." + Updater.knownLatest(this) + " వచ్చింది. అప్డేట్ చేయడానికి నొక్కండి");
    }

    @Override protected void onPause() {
        super.onPause();
        if (hudDash != null) hudDash.stop();
        if (lookUi != null) lookUi.stop();
        if (home != null) home.stop();
        if (car != null) car.stop();
        paused = true;
        visible = false;
        if (front == this) front = null;
        if (sight != null) sight.stop(); // the front camera only watches while Jarvis is on the screen
        if (camera != null && camera.isOpen()) {
            camera.close();
            cameraBox.setVisibility(View.GONE);
        }
        // Not at once: shown over the lock screen, Android pauses Jarvis for a moment while the screen lights up,
        // and that must not cut the mic. Still away a moment later: stop listening.
        main.removeCallbacks(cancelIfAway);
        main.postDelayed(cancelIfAway, 900);
    }

    private final Runnable cancelIfAway = () -> {
        if (paused && voice.listening) {
            voice.cancelListening();
            finishTurn();
        }
    };

    @Override protected void onStop() {
        super.onStop();
        if (tabCar) { // 🚗 the tablet's car screen went out of sight
            if (android.os.SystemClock.uptimeMillis() - tabCarTouched < 5000) tabCarOwnTrip = true; // (his tap just now opened something: it waits)
            else closeTabCar(); // (a call, her screens, the screen off: her home screen when the tablet comes back)
        }
        if (home != null || car != null) return; // (the home / car Jarvis stays shown over the lock screen)
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(false);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
    }

    @Override protected void onDestroy() {
        if (front == this) front = null;
        main.removeCallbacks(brainTick);
        if (lookUi != null) lookUi.destroy();
        if (homeNow == this) homeNow = null;
        if (car != null) car.destroy(); // (🗺️ the car map's workers end with this screen)
        if (tabCar) { // (🚗 the tablet: no made-up speed left behind; her Jarvis's look and the sound as they were)
            CarBox.tab = false; CarBox.tabDrive = false; CarScreen.tabFault = null;
            main.removeCallbacks(tabCarIdle); main.removeCallbacks(tabBarFold);
            tabCarGiveBack();
        }
        if (home != null && home.gamesPanel() != null) home.gamesPanel().close(false); // (its far-game polling and timers end with this screen)
        Radio.dismissPicker();
        generation++; cutInflight(); // late replies (onReply) are dropped and the Brain stops running tools
        if (store.listener == this) store.listener = null;
        if (live != null) live.stop("destroy");
        liveOn = false;
        if (camera != null) camera.close();
        if (sight != null) sight.stop();
        FaceSight.wake = null;
        getSharedPreferences("jarvis", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(faceKeys);
        voice.shutdown();
        worker.shutdownNow();
        main.removeCallbacksAndMessages(null);
        if (!SheetActivity.open) { // the panel may be talking and listening right now: its talk, its mic
            talking(false);
            if (prefs.wakeReady()) WakeService.resume(this); // it was paused while Anil and Jarvis talked
        }
        super.onDestroy();
    }

    private void handleIntent(Intent i) {
        if (i == null) return;
        if (i.getBooleanExtra(EXTRA_CAR_HOME, false) || Intent.ACTION_MAIN.equals(i.getAction()) && i.hasCategory(Intent.CATEGORY_HOME)) { // 🏠 the box's Home button
            i.removeExtra(EXTRA_CAR_HOME);
            if (car != null) { car.closeSheet(); showCar(); }
            return;
        }
        if (i.getBooleanExtra(EXTRA_TAB_CAR, false)) { // 🚗 the home tablet: he opened the car screen from ⚙️
            i.removeExtra(EXTRA_TAB_CAR);
            long at = tabCarAllowedAt;
            tabCarAllowedAt = 0;
            if (at > 0 && android.os.SystemClock.uptimeMillis() - at < 10_000) openTabCar(); // (only its PIN-guarded button; never a restore or another app)
            return;
        }
        // Opened from the launcher or by "Hey Google, open Jarvis": start listening right away.
        boolean launcher = Intent.ACTION_MAIN.equals(i.getAction()) && i.hasCategory(Intent.CATEGORY_LAUNCHER);
        if (launcher && !i.getBooleanExtra("jarvis_handled", false)) {
            i.putExtra("jarvis_handled", true);
            if (prefs.listenOnOpen() && prefs.hasBrain()
                    && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                talking(true);
                main.postDelayed(this::startConversation, 450);
            }
            return;
        }
        if (i.getBooleanExtra(EXTRA_CAR_BOOT, false)) { // the car's box started with the car: the new trip's greeting
            i.removeExtra(EXTRA_CAR_BOOT);
            if (car != null) { showCar(); main.postDelayed(this::carGreet, 2500); }
            return;
        }
        String installRepo = i.getStringExtra(AppMaker.EXTRA_INSTALL);
        if (installRepo != null) { // tapped "<app> యాప్ సిద్ధం"
            i.removeExtra(AppMaker.EXTRA_INSTALL);
            main.postDelayed(() -> AppMaker.install(this, installRepo), 400);
            return;
        }
        if (i.getBooleanExtra(EXTRA_SCAN, false)) {
            i.removeExtra(EXTRA_SCAN);
            main.postDelayed(() -> Scanner.start(this), 400);
            return;
        }
        String fillNow = i.getStringExtra(EXTRA_FILL);
        if (fillNow != null) {
            i.removeExtra(EXTRA_FILL);
            main.postDelayed(() -> prefill(fillNow), 350);
            return;
        }
        String doNow = i.getStringExtra(EXTRA_DO);
        if (doNow != null) {
            i.removeExtra(EXTRA_DO);
            main.postDelayed(() -> doAction(doNow), 350);
            return;
        }
        String askNow = i.getStringExtra(EXTRA_ASK);
        if (askNow != null) {
            String label = i.getStringExtra(EXTRA_LABEL);
            i.removeExtra(EXTRA_ASK);
            i.removeExtra(EXTRA_LABEL);
            main.postDelayed(() -> askFromOutside(askNow, label), 500);
            return;
        }
        if (i.getBooleanExtra(EXTRA_BRIEF, false)) {
            i.removeExtra(EXTRA_BRIEF);
            main.postDelayed(() -> send(BRIEF_PROMPT, "శుభోదయం బ్రీఫింగ్", false), 500);
            return;
        }
        boolean wake = i.getBooleanExtra(EXTRA_WAKE, false);
        boolean assist = Intent.ACTION_ASSIST.equals(i.getAction()) || Intent.ACTION_VOICE_COMMAND.equals(i.getAction());
        if (!wake && !assist) return;
        i.removeExtra(EXTRA_WAKE);
        if (assist) i.setAction(Intent.ACTION_MAIN); // handle a long-press only once
        // The car's "మెలకువగా ఉన్నారా?" is on: one press of the steering voice button is his answer (half asleep he needn't
        // speak; Anil, 24 Oct). Jarvis says "సరే" and whatever was on the car screen (Maps) comes back; no listening.
        final boolean away = !visible; // (onNewIntent comes before onResume: still the screen he had)
        if (car != null && CarCare.asking(this) && CarCare.answered(this, "tap")) {
            if (away) main.postDelayed(() -> { if (!isFinishing()) moveTaskToBack(true); }, 400);
            return;
        }
        if (wake || assist) {
            if (Build.VERSION.SDK_INT >= 27) {
                setShowWhenLocked(true);
                setTurnScreenOn(true);
            } else {
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
            }
        }
        if (tabCar && wake && !HomeCare.ownerVoice(this)) closeTabCar(); // (🚗 not his own voice: her home screen and her way, at once)
        if (car != null && (wake || assist)) { car.closeSheet(); showCar(); } // (the car: its screen, then the usual "Jarvis" talk)
        if (tabCar && (wake || assist)) { talking(true); beep(); main.postDelayed(this::startListening, 300); return; } // (🚗 his voice on the tablet's car screen)
        if (home != null && wake) { // the home tablet: "చెప్పండి అమ్మగారు?" and then he listens (his wish)
            HomeCare.life(this);
            homeHush(); // (she called "Jarvis" over his voice: he stops and listens)
            homeSpeak("చెప్పండి " + (HomeCare.ownerVoice(this) ? "Anil" : HomeCare.who(this)) + "?", "listening", true, 0);
            return;
        }
        talking(true);
        beep();
        main.postDelayed(this::startConversation, 300);
    }

    private void syncWakeService() {
        boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        // (the mic also stays for counting cooker whistles, and on the phone at home keeping guard: its house sounds)
        if ((prefs.wakeReady() || Sounds.holdMic(this)) && mic)
            WakeService.start(this, inConversation || (home != null && (voice.listening || voice.speaking))); // (home tablet: not mid-talk)
        else WakeService.stop(this);
    }

    static String[] corePermissions() {
        List<String> p = new ArrayList<>();
        p.add(Manifest.permission.RECORD_AUDIO);
        p.add(Manifest.permission.CALL_PHONE);
        p.add(Manifest.permission.SEND_SMS);
        p.add(Manifest.permission.READ_CONTACTS);
        p.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        p.add(Manifest.permission.READ_CALENDAR);
        p.add(Manifest.permission.WRITE_CALENDAR);
        p.add(Manifest.permission.CAMERA);
        p.add(Manifest.permission.ANSWER_PHONE_CALLS);
        p.add(Manifest.permission.ACCESS_FINE_LOCATION);
        p.add(Manifest.permission.READ_CALL_LOG);
        if (Build.VERSION.SDK_INT >= 29) p.add(Manifest.permission.ACTIVITY_RECOGNITION); // (Android 8 / 9 count steps without asking)
        p.add(Manifest.permission.READ_SMS);
        if (Build.VERSION.SDK_INT < 29) { // Android 8 / 9: files Jarvis makes go in Downloads (one "Storage" question)
            p.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            p.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.READ_MEDIA_VIDEO);
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.READ_MEDIA_AUDIO); // songs saved on the phone
        if (Build.VERSION.SDK_INT >= 31) p.add(Manifest.permission.BLUETOOTH_CONNECT);
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS);
        return p.toArray(new String[0]);
    }

    /** Core permissions still missing. */
    private List<String> missingPermissionList() {
        // Android 14 "Select photos and videos" grants only READ_MEDIA_VISUAL_USER_SELECTED: that is his
        // choice, so photos/videos count as answered (asking again would never make the card go away).
        boolean partialMedia = Build.VERSION.SDK_INT >= 34
                && checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED;
        List<String> out = new ArrayList<>();
        for (String p : corePermissions()) {
            if (checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) continue;
            if (partialMedia && (Manifest.permission.READ_MEDIA_VIDEO.equals(p) || Manifest.permission.READ_MEDIA_IMAGES.equals(p))) continue;
            out.add(p);
        }
        return out;
    }

    private boolean missingPermissions() {
        return !missingPermissionList().isEmpty();
    }

    /** Permissions Android no longer shows a dialog for ("Don't allow" twice / "don't ask again"). */
    private java.util.Set<String> blockedPermissions() {
        try {
            return new java.util.HashSet<>(getPreferences(MODE_PRIVATE).getStringSet("perm_blocked", new java.util.HashSet<>()));
        } catch (Exception e) {
            return new java.util.HashSet<>();
        }
    }

    /** The setup card: ask for what can still be asked; if Android won't ask any more, open Jarvis's app settings. */
    private void askCorePermissions() {
        java.util.Set<String> blocked = blockedPermissions();
        List<String> ask = new ArrayList<>();
        for (String p : missingPermissionList()) {
            if (!blocked.contains(p) || shouldShowRequestPermissionRationale(p)) ask.add(p);
        }
        if (!ask.isEmpty()) {
            requestPermissions(ask.toArray(new String[0]), REQ_PERMS);
            return;
        }
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)));
            Toast.makeText(this, "అనుమతులు (Permissions) తెరిచి Allow ఇవ్వండి", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Settings → Apps → Jarvis → Permissions లో Allow ఇవ్వండి", Toast.LENGTH_LONG).show();
        }
    }

    /** Remembers which permissions were refused without a dialog being possible any more. */
    private void notePermissionResults(String[] perms, int[] results) {
        java.util.Set<String> blocked = blockedPermissions();
        boolean changed = false;
        for (int i = 0; i < perms.length && i < results.length; i++) {
            boolean nowBlocked = results[i] != PackageManager.PERMISSION_GRANTED && !shouldShowRequestPermissionRationale(perms[i]);
            changed |= nowBlocked ? blocked.add(perms[i]) : blocked.remove(perms[i]);
        }
        if (changed) {
            try { getPreferences(MODE_PRIVATE).edit().putStringSet("perm_blocked", blocked).apply(); } catch (Exception ignored) {}
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (perms != null && results != null) notePermissionResults(perms, results);
        updateSetup();
        if (code == REQ_CAMERA_PERM && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) toggleCamera();
        if (code == REQ_PHOTO_CAM && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamera();
        if (code == REQ_FACE_CAM) updateFace();
        if (code == REQ_LIVE) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startLive();
            else Toast.makeText(this, "మాట్లాడాలంటే మైక్ అనుమతి కావాలి", Toast.LENGTH_LONG).show();
        }
        if (code == REQ_MIC) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startListening();
            else Toast.makeText(this, "మాట్లాడాలంటే మైక్ అనుమతి కావాలి", Toast.LENGTH_LONG).show();
        }
        syncWakeService();
    }

    // ================================================================ UI

    private int dp(float v) { return Ui.dp(this, v); }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), 0, dp(16), 0);

        // ---- header: the hologram core, a greeting, what Jarvis is doing, settings
        LinearLayout hud = new LinearLayout(this);
        hud.setGravity(Gravity.CENTER_VERTICAL);
        hud.setPadding(0, dp(10), 0, dp(10));
        orb = new HoloOrb(this, 70);
        orb.setContentDescription("Jarvis");
        orb.setOnClickListener(v -> {
            if (live != null) liveScreen.show();
            else if (busy || voice.speaking || voice.listening) onActionPressed();
            else startConversation(); // like "Hey Jarvis": Live when it is switched on, else listen
        });
        hud.addView(orb, new LinearLayout.LayoutParams(dp(78), dp(78)));

        LinearLayout ident = new LinearLayout(this);
        ident.setOrientation(LinearLayout.VERTICAL);
        ident.setPadding(dp(10), 0, dp(8), 0);
        TextView brand = Ui.mono(this, "JARVIS", 12.5f, Ui.C_CYAN);
        brand.setLetterSpacing(0.42f);
        Ui.gradientText(brand, Ui.C_CYAN, Ui.C_VIOLET);
        ident.addView(brand);
        greeting = Ui.text(this, "", 21, 0xFFFFFFFF);
        greeting.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        greeting.setSingleLine(true);
        greeting.setEllipsize(TextUtils.TruncateAt.END);
        ident.addView(greeting);
        status = Ui.text(this, "", 13.5f, Ui.MUTED);
        status.setSingleLine(true);
        status.setEllipsize(TextUtils.TruncateAt.END);
        ident.addView(status);
        hud.addView(ident, new LinearLayout.LayoutParams(0, -2, 1));
        clock = Ui.text(this, "", 12, Ui.MUTED);    // (time and date live in the status tiles now)
        dateView = Ui.text(this, "", 12, Ui.MUTED);

        IconView camIcon = new IconView(this, IconView.CAMERA, 0xFFFFFFFF); // the Jarvis camera: show it anything and ask
        camIcon.setContentDescription("Jarvis కెమెరా");
        camIcon.setBackground(Ui.glass(this, 22));
        camIcon.setOnClickListener(v -> JarvisCamera.open(this, null, null));
        LinearLayout.LayoutParams camLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        camLp.rightMargin = dp(8);
        hud.addView(camIcon, camLp);

        IconView all = new IconView(this, IconView.GRID, 0xFFFFFFFF);
        all.setContentDescription("అన్ని ఫీచర్లు");
        all.setBackground(Ui.glass(this, 22));
        all.setOnClickListener(v -> startActivity(new Intent(this, FeaturesActivity.class)));
        LinearLayout.LayoutParams allLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        allLp.rightMargin = dp(8);
        hud.addView(all, allLp);

        IconView gear = new IconView(this, IconView.GEAR, 0xFFFFFFFF);
        gear.setContentDescription("సెట్టింగ్స్");
        gear.setBackground(Ui.glass(this, 22));
        gear.setOnClickListener(v -> {
            if (prefs.homeMode() && !TabletLock.has(this)) { // (the home tablet without a PIN: a long press, never a stray tap)
                android.widget.Toast.makeText(this, "⚙️ సెట్టింగ్స్ కోసం నొక్కి పట్టుకోండి", android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            startActivity(new Intent(this, SettingsActivity.class)); // (with a PIN: Settings asks for it)
        });
        gear.setOnLongClickListener(v -> { startActivity(new Intent(this, SettingsActivity.class)); return true; });
        hud.addView(gear, new LinearLayout.LayoutParams(dp(44), dp(44)));
        root.addView(hud);

        // ---- tabs: a glass pill; the chosen one glows blue-violet
        LinearLayout tabs = new LinearLayout(this);
        tabs.setBackground(Ui.glass(this, 24));
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        String[] names = {"💬 సంభాషణ", "🎯 మిషన్లు", "🧠 జ్ఞాపకాలు"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout tab = new LinearLayout(this);
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(0, dp(8), 0, dp(8));
            tabLabels[i] = Ui.text(this, names[i], 14.5f, Ui.MUTED);
            tabLabels[i].setSingleLine(true);
            tab.addView(tabLabels[i]);
            if (i > 0) {
                TextView count = Ui.text(this, "0", 11.5f, 0xFFFFFFFF);
                count.setBackground(Ui.round(this, Ui.alpha(i == 1 ? Ui.C_PINK : Ui.C_AMBER, 0xD0), 0, 9));
                count.setPadding(dp(6), 0, dp(6), dp(1));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
                clp.leftMargin = dp(5);
                tab.addView(count, clp);
                if (i == 1) missionCount = count; else memoryCount = count;
            }
            tabLines[i] = tab;
            tab.setOnClickListener(v -> showTab(idx));
            tabs.addView(tab, new LinearLayout.LayoutParams(0, -2, 1));
        }
        root.addView(tabs);

        // ---- HUD dashboard: time, battery, network, weather, next reminder, wake word (collapsible)
        hudDash = new HudDashboard(this, prefs);
        LinearLayout.LayoutParams hdlp = new LinearLayout.LayoutParams(-1, -2);
        hdlp.topMargin = dp(10);
        root.addView(hudDash, hdlp);

        // ---- Jarvis's face: talks, feels, looks at him (Settings → Jarvis ముఖం). Chat tab only; hidden while typing.
        face = new FaceView(this);
        face.setContentDescription("Jarvis ముఖం");
        face.setStyle(FaceSight.holo(this));
        faceBox = new FrameLayout(this);
        faceBox.addView(face, new FrameLayout.LayoutParams(-1, -1));
        phoneBody = new BodyView(this); // the new Jarvis (look C), when chosen as the face
        phoneBody.rig.setLook(prefs.bodyLook());
        phoneBody.rig.setSkin(prefs.bodySkin());
        phoneBody.setVisibility(View.GONE);
        phoneBody.setClickable(false);
        faceBox.addView(phoneBody, new FrameLayout.LayoutParams(-1, -1));
        faceNote = Ui.mono(this, "", 12, Ui.CYAN);
        faceNote.setPadding(dp(8), dp(4), dp(8), dp(4));
        faceBox.addView(faceNote, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
        faceBox.setOnClickListener(v -> {
            if (sightPaused && FaceSight.camOn(this)) { sightPaused = false; updateFace(); return; } // asleep after no one came by: look again
            orb.performClick();
        });
        faceBox.setOnLongClickListener(v -> { startActivity(new Intent(this, SettingsActivity.class)); return true; });
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-1, dp(FaceSight.big(this) ? 230 : 160));
        flp.topMargin = dp(6);
        root.addView(faceBox, flp);
        sight = new FaceSight(this, sightListener);
        final View rootView = root;
        root.getViewTreeObserver().addOnGlobalLayoutListener(() -> { // the keyboard takes the face's room; the chat keeps its room
            boolean up = rootView.getRootView().getHeight() - rootView.getHeight() > dp(220);
            if (up != keyboardUp) { keyboardUp = up; if (lookUi != null) lookUi.keyboard(up); main.post(this::updateFace); return; }
            int room = faceRoom();
            if (room >= 0 && Math.abs(room - faceRoom) > dp(2)) { faceRoom = room; main.post(this::updateFace); }
        });
        FaceSight.wake = () -> main.post(() -> { sightPaused = false; updateFace(); });

        // ---- live camera (hidden until the "Live కెమెరా" button is tapped)
        camera = new CameraPanel(this);
        cameraBox = new FrameLayout(this);
        cameraBox.setBackground(Ui.round(this, 0xFF000000, Ui.CYAN_DIM, 12));
        cameraBox.setPadding(dp(2), dp(2), dp(2), dp(2));
        cameraBox.addView(camera.view, new FrameLayout.LayoutParams(-1, -1));
        TextView camLabel = Ui.mono(this, "● LIVE", 12, Ui.RED);
        camLabel.setPadding(dp(10), dp(6), dp(10), dp(6));
        cameraBox.addView(camLabel, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
        TextView camClose = Ui.text(this, "✕", 18, Ui.TEXT);
        camClose.setPadding(dp(12), dp(4), dp(12), dp(4));
        camClose.setOnClickListener(v -> toggleCamera());
        cameraBox.addView(camClose, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
        cameraBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams cblp = new LinearLayout.LayoutParams(-1, dp(240));
        cblp.topMargin = dp(8);
        root.addView(cameraBox, cblp);

        // ---- panels
        FrameLayout stage = new FrameLayout(this);
        stageView = stage;
        chatScroll = new ScrollView(this);
        LinearLayout chatBox = new LinearLayout(this);
        chatBox.setOrientation(LinearLayout.VERTICAL);
        chatBox.setPadding(0, dp(14), 0, dp(14));
        setupCard = Ui.text(this, "", 15, Ui.TEXT);
        setupCard.setBackground(Ui.round(this, 0x14FF6B5E, 0x73FF6B5E, 12));
        setupCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.bottomMargin = dp(14);
        chatBox.addView(setupCard, slp);
        updateBanner = Ui.text(this, "", 15, Ui.CYAN);
        updateBanner.setBackground(Ui.round(this, 0x1448D1FF, 0x7348D1FF, 12));
        updateBanner.setPadding(dp(14), dp(12), dp(14), dp(12));
        updateBanner.setVisibility(View.GONE);
        updateBanner.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class).putExtra(SettingsActivity.EXTRA_UPDATE_NOW, true)));
        LinearLayout.LayoutParams blp2 = new LinearLayout.LayoutParams(-1, -2);
        blp2.bottomMargin = dp(14);
        chatBox.addView(updateBanner, blp2);
        chatList = new LinearLayout(this);
        chatList.setOrientation(LinearLayout.VERTICAL);
        chatBox.addView(chatList);
        chatScroll.addView(chatBox);
        panels[0] = chatScroll;
        stage.addView(chatScroll);

        panels[1] = buildListPanel(true);
        stage.addView(panels[1]);
        panels[2] = buildListPanel(false);
        stage.addView(panels[2]);

        undoBar = Ui.text(this, "", 15, Ui.TEXT);
        undoBar.setBackground(Ui.round(this, Ui.PANEL2, Ui.CYAN_DIM, 12));
        undoBar.setPadding(dp(14), dp(10), dp(14), dp(10));
        undoBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams ulp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        ulp.bottomMargin = dp(12);
        stage.addView(undoBar, ulp);
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));

        // ---- dock
        dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.VERTICAL);
        dock.setPadding(0, dp(2), 0, dp(12));

        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(this);
        chips.setPadding(0, dp(8), 0, dp(10));
        // colourful quick actions; the last few start a request for him to finish typing
        addAction(chips, "📷", "Jarvis కెమెరా", () -> JarvisCamera.open(this, null, null));
        addAction(chips, "🗺️", "Jarvis Maps", () -> JarvisMaps.open(this, ""));
        addAction(chips, "📂", "అన్ని ఫీచర్లు", () -> startActivity(new Intent(this, FeaturesActivity.class)));
        addChip(chips, "🌅", "శుభోదయం బ్రీఫింగ్", BRIEF_PROMPT);
        addChip(chips, "📰", "వార్తలు", "ఈరోజు ముఖ్యమైన 3 వార్తలు చెప్పు: ఒకటి భారతదేశం, ఒకటి తెలంగాణ లేదా ఆంధ్రప్రదేశ్, ఒకటి టెక్నాలజీ. ఇంటర్నెట్‌లో వెతికి, చిన్నగా చెప్పు.");
        addChip(chips, "📍", "లోకల్ వార్తలు", "నా ప్రాంతాల తాజా వార్తలు తెలుగులో చదివి వినిపించు (local_news).");
        addChip(chips, "⛅", "వాతావరణం", "ఇప్పుడు ఇక్కడ వాతావరణం ఎలా ఉంది? రేపు వర్షం పడే అవకాశం ఉందా?");
        addChip(chips, "📷", "ఫోటో స్కాన్", null);
        addAction(chips, "📄", "Scan → PDF", () -> Scanner.start(this));
        addAction(chips, "🧾", "బిల్లు → ఖర్చు", this::billPhoto);
        addAction(chips, "🗓️", "డ్యూటీ", () -> startActivity(new Intent(this, DutyActivity.class)));
        addAction(chips, "🎥", "Live కెమెరా", this::toggleCamera);
        addChip(chips, "📱", "స్క్రీన్ చూడు", "నా స్క్రీన్‌లో ఏముందో చూసి చెప్పు (look_at_screen వాడు).");
        addChip(chips, "💬", "మెసేజ్‌లు", "నాకు వచ్చిన కొత్త మెసేజ్‌లు చదివి చెప్పు (read_notifications వాడు).");
        addChip(chips, "⏰", "రిమైండర్లు", "నా రాబోయే రిమైండర్లు, ఈరోజు క్యాలెండర్ చెప్పు.");
        addAction(chips, "🗣️", "English practice", this::startEnglishPractice);
        addAction(chips, "🌐", "వెబ్‌సైట్", () -> prefill("ఒక వెబ్‌సైట్ తయారు చెయ్: "));
        addAction(chips, "📲", "యాప్", () -> prefill("ఒక Android యాప్ తయారు చెయ్: "));
        addAction(chips, "🐍", "Python", () -> prefill("Python తో లెక్కించు: "));
        addAction(chips, "💻", "కోడ్", () -> prefill("కోడ్ రాయి: "));
        addChip(chips, "🎯", "మిషన్ స్టేటస్", "నా మిషన్ల స్టేటస్ చెప్పు. ఎన్ని పెండింగ్‌లో ఉన్నాయి, ముందు ఏది చేయాలో ఒక్కటి సూచించు.");
        addChip(chips, "🧘", "ఫోకస్ మోడ్", "నేను ఇప్పుడు 25 నిమిషాలు ఫోకస్ చేయాలి. నా మిషన్ల నుంచి ఒకటి ఎంచుకుని మూడు చిన్న స్టెప్స్ చెప్పు, తర్వాత 25 నిమిషాల టైమర్ పెట్టు.");
        addChip(chips, "🦾", "సూట్ అప్", "Jarvis, సూట్ అప్! ఈరోజుని ఎదుర్కోవడానికి నన్ను సిద్ధం చేయి.");
        addChip(chips, "😄", "ఒక జోక్", "ఒక చిన్న తెలుగు జోక్ చెప్పు.");
        chipScroll.addView(chips);
        dock.addView(chipScroll);

        attachRow = new LinearLayout(this);
        attachRow.setGravity(Gravity.CENTER_VERTICAL);
        attachRow.setPadding(0, 0, 0, dp(8));
        attachThumb = new ImageView(this);
        attachThumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        attachRow.addView(attachThumb, new LinearLayout.LayoutParams(dp(46), dp(46)));
        attachText = Ui.text(this, "  ఫోటో జత చేశారు", 14, Ui.MUTED);
        attachText.setSingleLine(true);
        attachText.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        attachRow.addView(attachText, new LinearLayout.LayoutParams(0, -2, 1));
        TextView attachRemove = Ui.text(this, "తీసేయి", 14, Ui.RED);
        attachRemove.setPadding(dp(10), dp(8), dp(4), dp(8));
        attachRemove.setOnClickListener(v -> clearAttachment());
        attachRow.addView(attachRemove);
        attachRow.setVisibility(View.GONE);
        dock.addView(attachRow);

        // 🔓 the brain switch (Anil, 28 Nov 2026: "వాయిస్ తో పాటు on off button"): only with a Venice key, phone only
        brainPill = new LinearLayout(this);
        brainPill.setGravity(Gravity.CENTER_VERTICAL);
        brainPill.setPadding(0, 0, 0, dp(8));
        LinearLayout seg = new LinearLayout(this);
        seg.setBackground(Ui.round(this, 0x1AFFFFFF, 0x33FFFFFF, 999));
        seg.setPadding(dp(3), dp(3), dp(3), dp(3));
        brainNormal = brainSegment(seg, "🧠 మామూలు");
        brainNormal.setContentDescription("సాధారణ మెదడుకి మారు");
        brainNormal.setOnClickListener(v -> tapBrain(false));
        brainFree = brainSegment(seg, "🔓 స్వేచ్ఛ");
        brainFree.setContentDescription("స్వేచ్ఛ మెదడుకి మారు");
        brainFree.setOnClickListener(v -> tapBrain(true));
        brainPill.addView(seg, new LinearLayout.LayoutParams(-2, -2));
        brainNote = Ui.text(this, "", 12.5f, Ui.FAINT);
        brainNote.setSingleLine(true);
        brainNote.setEllipsize(TextUtils.TruncateAt.END);
        brainNote.setPadding(dp(10), 0, dp(4), 0);
        brainPill.addView(brainNote, new LinearLayout.LayoutParams(0, -2, 1));
        brainPill.setVisibility(View.GONE);
        dock.addView(brainPill);

        // like ChatGPT: [+] message [mic] [blue Live button], all in one rounded box
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Ui.round(this, 0x1AFFFFFF, 0x33FFFFFF, 28));
        row.setPadding(dp(4), dp(4), dp(5), dp(4));
        IconView plus = new IconView(this, IconView.PLUS, Ui.TEXT);
        plus.setContentDescription("ఫోటో జత చేయి");
        plus.setOnClickListener(v -> pickPhoto());
        row.addView(plus, new LinearLayout.LayoutParams(dp(44), dp(44)));

        input = new EditText(this);
        input.setHint("Jarvis ని అడగండి");
        input.setTextColor(Ui.TEXT);
        input.setHintTextColor(Ui.FAINT);
        input.setTextSize(16.5f);
        input.setMaxLines(5);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setBackground(null);
        input.setPadding(dp(4), dp(10), dp(4), dp(10));
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { if (!voice.listening) refreshAction(); }
        });
        row.addView(input, new LinearLayout.LayoutParams(0, -2, 1));

        micIcon = new IconView(this, IconView.MIC, Ui.TEXT);
        micIcon.setContentDescription("మాట్లాడి అడగండి");
        micIcon.setOnClickListener(v -> onMicPressed());
        row.addView(micIcon, new LinearLayout.LayoutParams(dp(44), dp(44)));

        pauseBtn = new FrameLayout(this);
        pauseBtn.setBackground(Ui.round(this, Ui.PANEL, Ui.CYAN2, 22));
        pauseIcon = new IconView(this, IconView.PAUSE, Ui.CYAN);
        pauseBtn.addView(pauseIcon, new FrameLayout.LayoutParams(-1, -1));
        pauseBtn.setOnClickListener(v -> togglePause());
        pauseBtn.setContentDescription("ఆపు / కొనసాగించు");
        pauseBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(44), dp(44));
        plp.rightMargin = dp(4);
        row.addView(pauseBtn, plp);

        actionBtn = new FrameLayout(this);
        actionBtn.setBackground(actionBg(LiveScreen.blue()));
        actionIcon = new IconView(this, IconView.WAVE, 0xFFFFFFFF);
        actionBtn.addView(actionIcon, new FrameLayout.LayoutParams(-1, -1));
        actionBtn.setOnClickListener(v -> onActionPressed());
        actionBtn.setContentDescription("Live సంభాషణ");
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(46), dp(46));
        alp.leftMargin = dp(2);
        row.addView(actionBtn, alp);
        dock.addView(row);
        root.addView(dock);

        showTab(0);
        // the full-screen Live view sits on top, hidden until Live starts
        FrameLayout top = new FrameLayout(this);
        top.setBackground(new Ui.Aurora());
        top.addView(root, new FrameLayout.LayoutParams(-1, -1));
        builtLook = LookScreen.current(this, prefs);
        if (!MainLook.OLD.equals(builtLook)) { // 🎨 a new look (phone only): the same parts arranged again over its background
            LookScreen.Parts lp = new LookScreen.Parts();
            lp.root = root; lp.hud = hud; lp.ident = ident; lp.tabs = tabs; lp.dock = dock; lp.chips = chips;
            lp.brand = brand; lp.greeting = greeting; lp.status = status; lp.orb = orb; lp.dash = hudDash;
            lp.faceBox = faceBox; lp.cameraBox = cameraBox; lp.stage = stage; lp.top = top;
            lp.icons = new View[]{camIcon, all, gear};
            lookUi = new LookScreen(this, builtLook, lp, this::askFromOutside, false);
            lookUi.showTab(tab);
        }
        liveScreen = new LiveScreen(this, this);
        liveScreen.setVisibility(View.GONE);
        top.addView(liveScreen, new FrameLayout.LayoutParams(-1, -1));
        if (lookUi != null) liveScreen.coverChanged = () -> { if (lookUi != null) lookUi.covered(liveScreen.showing()); };
        if (!HudBoot.shown) { // "JARVIS ఆన్‌లైన్" once when the app starts
            HudBoot.shown = true;
            top.addView(new HudBoot(this), new FrameLayout.LayoutParams(-1, -1));
        }
        return top;
    }

    private View buildListPanel(boolean missions) {
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(14), 0, dp(60));

        LinearLayout add = new LinearLayout(this);
        EditText field = new EditText(this);
        field.setHint(missions ? "కొత్త మిషన్ రాయండి" : "Jarvis గుర్తుంచుకోవాల్సిన విషయం");
        field.setTextColor(Ui.TEXT);
        field.setHintTextColor(Ui.FAINT);
        field.setTextSize(16);
        field.setSingleLine(true);
        field.setBackground(Ui.round(this, Ui.DEEP, Ui.LINE2, 12));
        field.setPadding(dp(12), dp(10), dp(12), dp(10));
        add.addView(field, new LinearLayout.LayoutParams(0, -2, 1));
        Button go = new Button(this);
        go.setText(missions ? "జోడించు" : "సేవ్");
        go.setTextColor(Ui.CYAN);
        go.setAllCaps(false);
        go.setBackground(Ui.round(this, Ui.PANEL, Ui.CYAN_DIM, 12));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-2, dp(48));
        glp.leftMargin = dp(8);
        add.addView(go, glp);
        go.setOnClickListener(v -> {
            String t = field.getText().toString();
            JSONObject o = missions ? store.addMission(t) : store.addMemory(t);
            if (o != null) field.setText("");
        });
        box.addView(add);

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(10), 0, 0);
        box.addView(list);
        TextView empty = Ui.text(this, missions
                ? "ఇంకా మిషన్లు లేవు. పైన రాయండి, లేదా Jarvis కి చెప్పండి: “రేపు ఉదయం బ్యాంక్ పని ఉంది, మిషన్‌గా పెట్టు”."
                : "ఇంకా ఏమీ గుర్తుంచుకోలేదు. Jarvis కి చెప్పండి: “గుర్తుంచుకో: నాకు ఫిల్టర్ కాఫీ అంటే ఇష్టం”. ప్రతి సమాధానంలో ఇవన్నీ గుర్తుంటాయి.",
                15, Ui.MUTED);
        empty.setPadding(dp(2), dp(8), dp(2), 0);
        box.addView(empty);

        if (missions) {
            missionList = list;
            missionEmpty = empty;
            doneLabel = Ui.mono(this, "పూర్తయినవి", 12, Ui.FAINT);
            doneLabel.setPadding(dp(2), dp(22), 0, dp(4));
            box.addView(doneLabel);
            doneList = new LinearLayout(this);
            doneList.setOrientation(LinearLayout.VERTICAL);
            box.addView(doneList);
            reminderLabel = Ui.mono(this, "రాబోయే రిమైండర్లు", 12, Ui.FAINT);
            reminderLabel.setPadding(dp(2), dp(22), 0, dp(4));
            box.addView(reminderLabel);
            reminderList = new LinearLayout(this);
            reminderList.setOrientation(LinearLayout.VERTICAL);
            box.addView(reminderList);
        } else {
            memoryList = list;
            memoryEmpty = empty;
        }
        scroll.addView(box);
        return scroll;
    }

    /** The blue Live / send button: a blue-violet gradient; stop and listen keep their plain colours. */
    private Drawable actionBg(int bg) {
        if (bg != LiveScreen.blue()) return Ui.round(this, bg, 0, 23);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{Ui.C_BLUE, Ui.C_VIOLET});
        g.setShape(GradientDrawable.OVAL);
        return g;
    }

    /** Read when used, so they follow the theme. */
    private static int[][] chipColors() { return new int[][]{
            {Ui.C_CYAN, Ui.C_BLUE}, {Ui.C_VIOLET, Ui.C_PINK}, {Ui.C_AMBER, Ui.C_ORANGE}, {Ui.C_GREEN, Ui.C_TEAL},
            {Ui.C_BLUE, Ui.C_VIOLET}, {Ui.C_PINK, Ui.C_ORANGE}, {Ui.C_TEAL, Ui.C_CYAN}, {Ui.C_ORANGE, Ui.C_PINK}}; }
    private int chipIndex;

    /** A colourful quick-action pill: emoji, words, its own soft gradient. */
    private TextView chip(LinearLayout chips, String emoji, String label) {
        int[][] colors = chipColors();
        int[] c = colors[chipIndex++ % colors.length];
        TextView chip = Ui.text(this, emoji + "  " + label, 14, 0xFFFFFFFF);
        chip.setSingleLine(true);
        GradientDrawable g = Ui.grad(this, new int[]{Ui.alpha(c[0], 0x55), Ui.alpha(c[1], 0x33)}, 999, null);
        g.setStroke(dp(1), Ui.alpha(c[0], 0x99));
        chip.setBackground(g);
        chip.setPadding(dp(13), dp(8), dp(14), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(8);
        chips.addView(chip, lp);
        return chip;
    }

    private void addAction(LinearLayout chips, String emoji, String label, Runnable action) {
        chip(chips, emoji, label).setOnClickListener(v -> action.run());
    }

    // ================================================================ 🔓 the brain switch over the message box

    private LinearLayout brainPill;   // 🧠 మామూలు | 🔓 స్వేచ్ఛ (only with a Venice key, phone only)
    private TextView brainNormal, brainFree, brainNote;
    private boolean brainSwitching;   // (the free side asks Venice once before it turns on)
    private final Runnable brainTick = this::refreshBrainPill; // (back to the normal brain by itself after 30 min: the switch shows it)

    private TextView brainSegment(LinearLayout seg, String label) {
        TextView t = Ui.text(this, label, 13.5f, Ui.MUTED);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(14), dp(6), dp(14), dp(6));
        seg.addView(t, new LinearLayout.LayoutParams(-2, -2));
        return t;
    }

    /** The switch shows the brain the next answer comes from (hidden without a Venice key, and on the tablet / car box). */
    private void refreshBrainPill() {
        if (brainPill == null) return;
        main.removeCallbacks(brainTick);
        boolean show = Workshop.here(this) && !FreeBrain.key(this).isEmpty();
        brainPill.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;
        boolean freeOn = FreeBrain.on(this);
        brainNormal.setBackground(freeOn ? null : Ui.grad(this, new int[]{Ui.alpha(Ui.C_BLUE, 0xCC), Ui.alpha(Ui.C_CYAN, 0x99)}, 999, null));
        brainNormal.setTextColor(freeOn ? Ui.MUTED : 0xFFFFFFFF);
        brainFree.setBackground(freeOn ? Ui.grad(this, new int[]{Ui.alpha(Ui.C_PINK, 0xCC), 0xAA8B5CF6 /* (a fixed violet: the theme's second colour can be gold) */}, 999, null) : null);
        brainFree.setTextColor(freeOn ? 0xFFFFFFFF : Ui.MUTED);
        if (brainSwitching) brainNote.setText("Venice చూస్తోంది…");
        else if (freeOn) brainNote.setText(FreeBrain.model(this));
        else brainNote.setText("");
        if (freeOn) main.postDelayed(brainTick, FreeBrain.leftMs(this) + 1000);
    }

    /** A tap on the switch: the same switch as saying it (the same checks, the same lines), its line in the chat, not said aloud. */
    private void tapBrain(boolean toFree) {
        if (brainSwitching) return;
        if (toFree == FreeBrain.on(this)) return; // (already there)
        if (busy) {
            Toast.makeText(this, "Jarvis ఇంకా జవాబిస్తున్నాడు. అయ్యాక మళ్లీ నొక్కండి.", Toast.LENGTH_SHORT).show();
            return;
        }
        brainSwitching = true;
        refreshBrainPill();
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            String said;
            try {
                said = FreeBrain.command(app, toFree ? FreeWords.TO_FREE : FreeWords.TO_NORMAL);
            } catch (Exception e) {
                said = "మెదడు మారలేదు (" + e.getClass().getSimpleName() + "). మళ్ళీ నొక్కండి.";
            }
            final String brainLine = said;
            main.post(() -> {
                brainSwitching = false;
                if (isFinishing() || isDestroyed()) return;
                store.addChat("assistant", brainLine, false);
                addMessage("assistant", brainLine, System.currentTimeMillis(), null);
                refreshBrainPill();
            });
        }, "brain-switch").start();
    }

    /** A question from outside (a notification, the features screen): into Live when it is running, else a normal turn. */
    private void askFromOutside(String prompt, String label) {
        if (busy) {
            Toast.makeText(this, "Jarvis ఇంకా జవాబిస్తున్నాడు. అయ్యాక మళ్లీ నొక్కండి.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (live != null && live.isOpen()) {
            String shown = label != null ? label : prompt;
            store.addChat("user", shown, false);
            addMessage("user", shown, System.currentTimeMillis(), null);
            live.sendText(prompt);
            return;
        }
        send(prompt, label, false);
    }

    /** An action picked in the features screen. */
    private void doAction(String code) {
        switch (code) {
            case "scan": Scanner.start(this); break;
            case "cases": CaseActivity.open(this, null); break;
            case "map_board": MapActivity.open(this); break;
            case "tutorial": TourActivity.open(this, null); break;
            case "bill": billPhoto(); break;
            case "expiry_doc": photoFor("📄 డాక్యుమెంట్ ఫోటో → గడువు", EXPIRY_PROMPT); break;
            case "warranty_bill": photoFor("🧾 బిల్ ఫోటో → వారంటీ", WARRANTY_PROMPT); break;
            case "card": photoFor("🪪 విజిటింగ్ కార్డ్ ఫోటో", CARD_PROMPT); break;
            case "homework": photoFor("📚 హోంవర్క్ ఫోటో", HOMEWORK_PROMPT); break;
            case "plant": photoFor("🌿 మొక్క / పంట ఫోటో", PLANT_PROMPT); break;
            case "report": photoFor("🧪 మెడికల్ రిపోర్ట్ (ఫోటో / PDF)", REPORT_PROMPT); break;
            case "live": startLiveFromButton(); break;
            case "english": startEnglishPractice(); break;
            case "camera": toggleCamera(); break;
            case "jarvis_camera": JarvisCamera.open(this, null, null); break;
            case "pro_camera": ProCameraActivity.open(this, false, false); break; // 📸 (4 Dec, camera build 1)
            case "photo_studio": StudioActivity.open(this, null, null); break; // 🖼️ (4 Dec, camera + studio build 2)
            case "dress_advisor": DressActivity.open(this, null); break; // 👔 (4 Dec, camera + studio build 6)
            case "photo_extras": StudioExtrasActivity.open(this, null); break; // 🎁 (4 Dec, camera + studio build 7)
            case "video_tools": ProVideoActivity.open(this, null); break; // 🎞️ (4 Dec, camera + studio build 8)
            case "video_editor": MovieActivity.open(this, null); break; // 🎬 (4 Dec, camera + studio build 9)
            case "auto_video": MovieActivity.open(this, "auto"); break; // 🪄 (14 Dec)
            case "passport_photo": PassportActivity.open(this, null, false); break; // 🪪
            case "jarvis_maps": JarvisMaps.open(this, ""); break;
            case "obd": startActivity(new Intent(this, ObdActivity.class)); break;
            case "photo": pickPhoto(); break;
            case "file": openFiles(); break;
            case "brief": if (!busy) send(BRIEF_PROMPT, "🌅 శుభోదయం బ్రీఫింగ్", false); break;
            case "missions": showTab(1); break;
            case "studio_shelf": StudioShelfActivity.open(this); break; // 🗂️ (28 Nov, I)
            case "memories": showTab(2); break;
            default: break;
        }
    }

    /** Starts a request in the message box for him to finish ("ఒక వెబ్‌సైట్ తయారు చెయ్: …"). */
    private void prefill(String start) {
        if (live != null) { liveScreen.show(); return; }
        input.setText(start);
        input.setSelection(input.getText().length());
        input.requestFocus();
        try {
            android.view.inputmethod.InputMethodManager imm = getSystemService(android.view.inputmethod.InputMethodManager.class);
            if (imm != null) imm.showSoftInput(input, 0);
        } catch (Exception ignored) {}
    }

    private void addChip(LinearLayout chips, String emoji, String label, String prompt) {
        TextView chip = chip(chips, emoji, label);
        chip.setOnClickListener(v -> {
            if (busy) return;
            if (prompt != null && live != null && live.isOpen()) {
                store.addChat("user", label, false);
                addMessage("user", label, System.currentTimeMillis(), null);
                live.sendText(prompt);
                return;
            }
            if (prompt == null) pickPhoto();
            else send(prompt, label, false);
        });
    }

    private void showTab(int idx) {
        for (int i = 0; i < 3; i++) {
            panels[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            tabLabels[i].setTextColor(i == idx ? 0xFFFFFFFF : Ui.MUTED);
            tabLines[i].setBackground(i == idx ? Ui.grad(this, new int[]{Ui.C_BLUE, Ui.C_VIOLET}, 20, null) : null);
        }
        dock.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        if (hudDash != null) hudDash.setVisibility(idx == 0 && lookUi == null ? View.VISIBLE : View.GONE); // (a new look: its own cards)
        if (lookUi != null) lookUi.showTab(idx);
        tab = idx;
        updateFace();
        if (idx == 0) scrollToEnd();
    }

    private void tick() {
        Date now = new Date();
        clock.setText(new SimpleDateFormat("HH:mm", Locale.ENGLISH).format(now));
        if (greeting != null) greeting.setText(shortGreeting() + ", " + prefs.name());
        dateView.setText(new SimpleDateFormat("EEEE, d MMM", new Locale("te", "IN")).format(now));
        main.postDelayed(this::tick, 15000);
    }

    private String shortGreeting() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (h >= 4 && h < 12) return "శుభోదయం";
        if (h >= 12 && h < 17) return "శుభ మధ్యాహ్నం";
        if (h >= 17 && h < 21) return "శుభ సాయంత్రం";
        return "శుభ రాత్రి";
    }

    private String greetingWord() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (h >= 4 && h < 12) return "శుభోదయం";
        if (h >= 12 && h < 17) return "శుభ మధ్యాహ్నం";
        if (h >= 17 && h < 21) return "శుభ సాయంత్రం";
        return "ఇంత రాత్రి వేళ కూడా పనిలోనే ఉన్నారా";
    }

    private void updateSetup() {
        if (!prefs.hasBrain()) {
            setupCard.setText("Jarvis మెదడుకి API key కావాలి. ఇక్కడ నొక్కి సెట్టింగ్స్‌లో మీ OpenAI (లేదా Anthropic) key పెట్టండి.");
            setupCard.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
            setupCard.setVisibility(View.VISIBLE);
        } else if (missingPermissions()) {
            setupCard.setText("కాల్స్, SMS, కాంటాక్ట్స్, మైక్, లొకేషన్ వాడాలంటే అనుమతులు కావాలి. ఇక్కడ నొక్కి Allow ఇవ్వండి.");
            setupCard.setOnClickListener(v -> askCorePermissions());
            setupCard.setVisibility(View.VISIBLE);
        } else if (voice != null && voice.ttsChecked && !voice.teluguVoice && prefs.voiceReplies()) {
            setupCard.setText("ఈ ఫోన్‌లో తెలుగు వాయిస్ ఇన్‌స్టాల్ అవ్వలేదు, అందుకే Jarvis తెలుగు సరిగ్గా పలకలేడు. ఇక్కడ నొక్కి Google Text-to-speech లో తెలుగు వాయిస్ డౌన్‌లోడ్ చేయండి.");
            setupCard.setOnClickListener(v -> {
                try {
                    startActivity(new Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA));
                } catch (Exception e) {
                    try { startActivity(new Intent("com.android.settings.TTS_SETTINGS")); } catch (Exception ignored) {}
                }
            });
            setupCard.setVisibility(View.VISIBLE);
        } else {
            setupCard.setVisibility(View.GONE);
        }
    }

    @Override public void onVoiceReady() { updateSetup(); }

    /** He talked over Jarvis: speech already stopped, listen to him now. */
    @Override public void onBargeIn() {
        syncPause();
        // (⚡ B: talking over an answer still being written: held and listened to, as over any answer)
        if ((busy && !voice.speakingEarly()) || live != null || isFinishing()) { voice.stopSpeaking(); finishTurn(); return; }
        if (paused) { voice.resume(); return; } // screen not in front: don't start listening, just carry on
        main.postDelayed(this::startListening, 100);
    }

    // ================================================================ chat rendering

    private String hhmm(long t) { return new SimpleDateFormat("HH:mm", Locale.ENGLISH).format(new Date(t)); }

    /** 🔓 The free brain's model for the next Jarvis bubble (the receipt of who really answered); null: the normal brain. */
    private String badgeNext;

    private TextView addMessage(String role, String text, long t, Bitmap photo) {
        boolean user = "user".equals(role);
        String badge = user || badgeNext == null ? "" : " · 🔓 " + badgeNext;
        if (!user) badgeNext = null;
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(user ? Gravity.END : Gravity.START);

        LinearLayout meta = new LinearLayout(this);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        TextView who = Ui.mono(this, (user ? prefs.name().toUpperCase(Locale.ROOT) : "JARVIS") + " · " + hhmm(t) + badge, 11, user ? Ui.C_AMBER : Ui.C_CYAN);
        meta.addView(who);
        wrap.addView(meta);

        if (photo != null) {
            ImageView img = new ImageView(this);
            img.setImageBitmap(photo);
            img.setAdjustViewBounds(true);
            img.setMaxWidth(dp(180));
            img.setMaxHeight(dp(180));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-2, -2);
            plp.topMargin = dp(4);
            wrap.addView(img, plp);
        }

        TextView body = Ui.text(this, text, 16.5f, Ui.TEXT);
        body.setLineSpacing(0, 1.25f);
        body.setTextIsSelectable(true);
        body.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.8f));
        if (user) { // blue-violet bubble, like a sent message
            body.setTextColor(0xFFFFFFFF);
            body.setBackground(Ui.corners(this, Ui.grad(this, new int[]{Ui.C_BLUE, Ui.C_VIOLET}, 0, GradientDrawable.Orientation.TL_BR), 20, 20, 6, 20));
            body.setPadding(dp(14), dp(9), dp(14), dp(10));
        } else {    // frosted glass
            body.setBackground(Ui.corners(this, Ui.round(this, 0x16FFFFFF, 0x26FFFFFF, 0), 6, 20, 20, 20));
            body.setPadding(dp(14), dp(10), dp(14), dp(11));
            jarvisBodies.add(body);
            IconView replay = new IconView(this, IconView.SPEAKER, Ui.C_CYAN);
            replay.setContentDescription("మళ్లీ వినిపించు");
            replay.setOnClickListener(v -> {
                lastWasVoice = false;
                voice.speak(body.getText().toString(), prefs.speechRate());
            });
            meta.addView(replay, new LinearLayout.LayoutParams(dp(28), dp(24)));
        }
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
        blp.topMargin = dp(4);
        wrap.addView(body, blp);

        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-1, -2);
        wlp.bottomMargin = dp(16);
        chatList.addView(wrap, wlp);
        scrollToEnd();
        return body;
    }

    private void renderChat() {
        heldReply = null; // (⚡ E: the store already has the held answer: drawn below, not again later)
        main.removeCallbacks(showHeld);
        karaoke.clear();
        chatList.removeAllViews();
        jarvisBodies.clear();
        List<JSONObject> turns = store.chat();
        for (JSONObject o : turns) {
            String c = o.optString("content");
            if (c.trim().isEmpty() && !o.optBoolean("photo")) continue; // e.g. a live turn that could not be transcribed
            if (o.optBoolean("photo")) c = "📷 " + c;
            addMessage(o.optString("role"), c, o.optLong("t", System.currentTimeMillis()), null);
        }
        String n = prefs.name();
        String hello;
        if (!turns.isEmpty()) {
            hello = greetingWord() + ", " + n + ". మళ్లీ కలవడం సంతోషం.";
        } else {
            hello = greetingWord() + ", " + n + ". అన్ని వ్యవస్థలు ఆన్‌లైన్‌లో ఉన్నాయి. కింద మైక్ నొక్కి మాట్లాడండి"
                    + (prefs.wakeReady() ? ", లేదా ఎప్పుడైనా \"Hey Jarvis\" అని పిలవండి." : ".");
        }
        addMessage("assistant", hello, System.currentTimeMillis(), null);
    }

    private void scrollToEnd() {
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    // ================================================================ missions & memories

    @Override public void onStoreChanged() {
        List<JSONObject> ms = store.missions();
        missionList.removeAllViews();
        doneList.removeAllViews();
        int active = 0, done = 0;
        for (JSONObject m : ms) {
            if (!m.optBoolean("done")) { missionList.addView(itemRow(m, true)); active++; }
        }
        for (int i = ms.size() - 1; i >= 0 && done < 30; i--) {
            if (ms.get(i).optBoolean("done")) { doneList.addView(itemRow(ms.get(i), true)); done++; }
        }
        missionEmpty.setVisibility(active == 0 ? View.VISIBLE : View.GONE);
        doneLabel.setVisibility(done == 0 ? View.GONE : View.VISIBLE);
        missionCount.setText(String.valueOf(active));

        List<JSONObject> mem = store.memories();
        memoryList.removeAllViews();
        for (int i = mem.size() - 1; i >= 0; i--) memoryList.addView(itemRow(mem.get(i), false));
        memoryEmpty.setVisibility(mem.isEmpty() ? View.VISIBLE : View.GONE);
        memoryCount.setText(String.valueOf(mem.size()));

        reminderList.removeAllViews();
        List<JSONObject> rs = store.reminders();
        rs.sort((x, y) -> Long.compare(x.optLong("at"), y.optLong("at")));
        long now = System.currentTimeMillis();
        for (JSONObject r : rs) {
            if (r.optBoolean("done") || r.optLong("at") < now) continue;
            reminderList.addView(reminderRow(r));
        }
        reminderLabel.setVisibility(reminderList.getChildCount() == 0 ? View.GONE : View.VISIBLE);
    }

    private View reminderRow(JSONObject r) {
        String id = r.optString("id");
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(Ui.text(this, "⏰ " + r.optString("text"), 16, Ui.TEXT));
        TextView w = Ui.mono(this, new SimpleDateFormat("EEE d MMM · HH:mm", Locale.ENGLISH).format(new Date(r.optLong("at"))), 11.5f, Ui.GOLD);
        w.setLetterSpacing(0.04f);
        col.addView(w);
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        IconView del = new IconView(this, IconView.TRASH, Ui.FAINT);
        del.setContentDescription("రిమైండర్ తీసేయి");
        del.setOnClickListener(v -> {
            Reminders.cancel(this, id);
            JSONObject gone = store.removeReminder(id);
            if (gone != null) showUndo("రిమైండర్ తీసేశాను", () -> {
                store.addReminder(gone.optString("text"), gone.optLong("at"));
                for (JSONObject x : store.reminders()) if (x.optLong("at") == gone.optLong("at") && !x.optBoolean("done")) Reminders.schedule(this, x);
            });
        });
        row.addView(del, new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(row);
        View line = new View(this);
        line.setBackgroundColor(Ui.LINE);
        wrap.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
        return wrap;
    }

    private void toggleCamera() {
        if (camera.isOpen()) {
            camera.close();
            cameraBox.setVisibility(View.GONE);
            updateFace();
            return;
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA_PERM);
            return;
        }
        showTab(0);
        cameraBox.setVisibility(View.VISIBLE);
        if (sight != null) sight.stopAndWait(700); // many phones cannot run the front and back cameras together
        updateFace();
        camera.open();
        Toast.makeText(this, "Live కెమెరా ఆన్. ఏం కనిపిస్తోందో Jarvis ని అడగండి.", Toast.LENGTH_SHORT).show();
    }

    private View itemRow(JSONObject item, boolean mission) {
        boolean done = item.optBoolean("done");
        String id = item.optString("id");
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));

        if (mission) {
            IconView check = new IconView(this, IconView.CHECK, done ? Ui.INK : 0x00000000);
            check.setBackground(Ui.round(this, done ? Ui.CYAN2 : 0, Ui.CYAN_DIM, 7));
            check.setContentDescription(done ? "మళ్లీ యాక్టివ్ చేయి" : "పూర్తయింది");
            check.setOnClickListener(v -> store.setMissionDone(id, !done));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(26), dp(26));
            clp.rightMargin = dp(12);
            row.addView(check, clp);
        }
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = Ui.text(this, item.optString("text"), 16, done ? Ui.FAINT : Ui.TEXT);
        if (done) t.setPaintFlags(t.getPaintFlags() | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
        col.addView(t);
        long when = item.optLong(done ? "doneAt" : "t", item.optLong("t"));
        TextView w = Ui.mono(this, new SimpleDateFormat("d MMM · HH:mm", Locale.ENGLISH).format(new Date(when)), 11.5f, Ui.FAINT);
        w.setLetterSpacing(0.04f);
        col.addView(w);
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1));

        IconView del = new IconView(this, IconView.TRASH, Ui.FAINT);
        del.setContentDescription("తీసేయి");
        del.setOnClickListener(v -> {
            JSONObject gone = mission ? store.removeMission(id) : store.removeMemory(id);
            if (gone != null) showUndo(mission ? "మిషన్ తీసేశాను" : "జ్ఞాపకం తీసేశాను",
                    () -> { if (mission) store.restoreMission(gone); else store.restoreMemory(gone); });
        });
        row.addView(del, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(row);
        View line = new View(this);
        line.setBackgroundColor(Ui.LINE);
        wrap.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
        return wrap;
    }

    private void showUndo(String text, Runnable undo) {
        if (pendingUndo != null) main.removeCallbacks(pendingUndo);
        undoBar.setText(text + "   ·   తిరిగి తీసుకురా");
        undoBar.setVisibility(View.VISIBLE);
        undoBar.setOnClickListener(v -> { undo.run(); undoBar.setVisibility(View.GONE); });
        pendingUndo = () -> undoBar.setVisibility(View.GONE);
        main.postDelayed(pendingUndo, 6000);
    }

    // ================================================================ talking

    private void refreshAction() {
        int icon;
        int bg = LiveScreen.blue();
        int fg = 0xFFFFFFFF;
        String desc;
        boolean typed = input.getText().toString().trim().length() > 0 || pendingPhoto != null || pendingFileText != null;
        if (live != null) { icon = IconView.WAVE; desc = "Live తెర చూపించు"; }
        else if (busy || voice.speaking) { icon = IconView.STOP; bg = Ui.RED; fg = 0xFF2A0703; desc = "ఆపు"; }
        else if (voice.listening) { icon = IconView.STOP; bg = Ui.GOLD; fg = Ui.GOLD_INK; desc = "వినడం ఆపు"; }
        else if (typed) { icon = IconView.SEND; desc = "పంపు"; }
        else { icon = IconView.WAVE; desc = "Live సంభాషణ"; }
        actionIcon.setIcon(icon);
        actionIcon.setColor(fg);
        actionBtn.setBackground(actionBg(bg));
        actionBtn.setContentDescription(desc);
        if (micIcon != null) {
            micIcon.setVisibility(live != null ? View.GONE : View.VISIBLE);
            micIcon.setColor(voice.listening ? Ui.GOLD : Ui.TEXT);
        }
        syncPause();
    }

    /** ⏸ shows only while Jarvis is speaking; ▶ while paused. */
    private void syncPause() {
        if (pauseBtn == null) return;
        boolean show = live == null && voice != null && voice.speaking; // ⏸/▶ for every answer
        pauseBtn.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) pauseIcon.setIcon(voice.isPaused() ? IconView.PLAY : IconView.PAUSE);
        if (!show) karaoke.clear();
    }

    @Override public void onWord(String spoken, int start, int end) {
        if (face != null) face.word(spoken, start, end);
        if (home != null) home.word(spoken, start, end);
        if (car != null && spoken != null && start >= 0 && end <= spoken.length() && start < end) car.word(spoken.substring(start, end)); // (the car's Jarvis moves his lips)
        if (showingChat()) karaoke.word(spoken, start, end, jarvisBodies, chatScroll);
    }

    private boolean showingChat() { return chatScroll != null && chatScroll.getVisibility() == View.VISIBLE; }

    private void togglePause() {
        if (voice == null || !voice.speaking) { syncPause(); return; }
        if (voice.isPaused()) {
            voice.resume();
            afterPaused(VoiceIO.RESUMED);
        } else {
            voice.pause();
            afterPaused(VoiceIO.HELD);
        }
    }

    /** The screen after a pause / carry-on (by button or by voice). */
    private void afterPaused(int r) {
        input.setHint("Jarvis ని అడగండి");
        if (r == VoiceIO.HELD) {
            setOrb(OrbView.IDLE);
            status.setText("ఆపాను. \"Jarvis, కొనసాగించు\" అనండి లేదా ▶ నొక్కండి");
            // let "Jarvis" be heard again while paused, so he can say "కొనసాగించు" later
            talking(false);
            if (prefs.wakeReady()) WakeService.resume(this);
            screenMaySleepSoon();
        } else if (r == VoiceIO.RESUMED) {
            setOrb(OrbView.SPEAKING);
            status.setText("మాట్లాడుతున్నాను…");
            talking(true);
            WakeService.pause(this);
            keepScreenOn();
        } else if (r == VoiceIO.STOPPED) {
            if (home != null) HomeBible.stop(); // ("చాలు" while a Bible part was paused: the reading ends here too)
            if (busy) { generation++; cutInflight(); busy = false; removeThinking(); } // (⚡ B: "చాలు" while it was still being written)
            finishTurn();
        }
        refreshAction();
    }

    private void onActionPressed() {
        if (home != null && HomeBible.reading && voice.speaking) HomeBible.stop(); // (a tap on him while reading: stops there)
        if (live != null) { // Live is running (screen minimised): back to the Live screen
            liveScreen.show();
            return;
        }
        if (busy) {
            generation++; cutInflight(); // ignore the answer that is still on its way
            busy = false;
            removeThinking();
            if (voice.speaking) voice.stopSpeaking(); // (⚡ B: its first sentence, already being said, stops too)
            finishTurn();
            return;
        }
        if (voice.speaking) {
            voice.stopSpeaking();
            finishTurn();
            return;
        }
        if (voice.listening) {
            voice.stopListening();
            return;
        }
        String text = input.getText().toString().trim();
        if (!text.isEmpty() || pendingPhoto != null || pendingFileText != null) {
            input.setText("");
            send(text, null, false);
        } else {
            startLiveFromButton();
        }
    }

    /** The mic in the message box: speak instead of typing (the classic listen-then-answer). */
    private void onMicPressed() {
        if (live != null) { liveScreen.show(); return; }
        if (busy || voice.speaking) { onActionPressed(); return; } // first press stops the answer
        if (voice.listening) { voice.stopListening(); return; }
        startListening();
    }

    /** Spoken-English practice: a Live session with the friendly coach. */
    private void startEnglishPractice() {
        if (live != null) { liveScreen.show(); return; }
        if (!prefs.liveKeyReady()) {
            Toast.makeText(this, "English practice (" + LiveTalk.label(prefs) + ") కి " + (prefs.liveGemini() ? "Gemini" : "OpenAI") + " key కావాలి (సెట్టింగ్స్ → Jarvis మెదడు)", Toast.LENGTH_LONG).show();
            return;
        }
        if (!Net.online(this)) { Toast.makeText(this, "ఇంటర్నెట్ లేదు", Toast.LENGTH_LONG).show(); return; }
        startLive(Brain.tutorInstructions(prefs.name(), null));
    }

    /** The blue button: Live conversation, whether or not Live is set as the default for "Hey Jarvis". */
    private void startLiveFromButton() {
        if (!prefs.liveKeyReady()) {
            Toast.makeText(this, LiveTalk.label(prefs) + " కి " + (prefs.liveGemini() ? "Gemini" : "OpenAI") + " key కావాలి (సెట్టింగ్స్ → Jarvis మెదడు)", Toast.LENGTH_LONG).show();
            return;
        }
        if (!Net.online(this)) {
            Toast.makeText(this, "ఇంటర్నెట్ లేదు. నెట్ ఆన్ చేసి మళ్లీ నొక్కండి.", Toast.LENGTH_LONG).show();
            return;
        }
        startLive();
    }

    // ---- the Live screen's buttons

    @Override public void onLiveEnd() {
        if (live != null) live.stop("user"); else liveScreen.hide();
    }

    @Override public void onLiveMute(boolean muted) {
        if (live != null) live.setMuted(muted);
        status.setText(muted ? "మైక్ ఆఫ్" : "మాట్లాడండి…");
    }

    @Override public void onLiveInterrupt() { if (live != null) live.interrupt(); } // he tapped Jarvis while it talks

    @Override public void onLiveMinimize() {
        liveScreen.hide();
        refreshAction();
    }

    /** The GitHub backup was taken out of Jarvis: if its daily job was switched on in an older version, stop it. */
    private void cancelOldBackupJob() {
        try {
            android.app.job.JobScheduler js = getSystemService(android.app.job.JobScheduler.class);
            if (js != null && js.getPendingJob(7401) != null) js.cancel(7401);
        } catch (Exception ignored) {}
    }

    @Override public void onBackPressed() {
        if (liveScreen != null && liveScreen.showing()) { onLiveEnd(); return; } // like ChatGPT: back ends the voice chat
        if (tabCar && car != null) { // 🚗 the tablet's car screen: the chat → the car screen; a page / sheet closes; then her home screen
            if (car.getVisibility() != View.VISIBLE) { showCar(); return; }
            if (car.backClose()) return;
            closeTabCar();
            return;
        }
        if (home != null && home.getVisibility() != View.VISIBLE) { showHome(); return; } // the home Jarvis: back to its screen
        if (home != null) return; // (the home Jarvis's screen stays: it is the tablet's home)
        if (car != null && car.getVisibility() != View.VISIBLE) { showCar(); return; } // the car: back to its screen
        if (car != null) { car.closeSheet(); return; } // (the car screen stays: it is the box's home)
        super.onBackPressed();
    }

    /** The home tablet: the whole screen is Jarvis's (no status bar, no buttons bar; a swipe from the edge shows them for a moment). */
    @SuppressWarnings("deprecation")
    private void fullScreen() {
        try {
            boolean on = home != null && home.getVisibility() == View.VISIBLE || car != null && car.getVisibility() == View.VISIBLE; // (the chat with its keyboard: the usual bars)
            getWindow().getDecorView().setSystemUiVisibility(!on ? 0 : View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        } catch (Exception ignored) {}
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && (home != null || car != null)) fullScreen(); // (back to full screen after a dialog / the keyboard / a swipe)
    }

    // ---- the home Jarvis (a tablet at home): its screen over the chat
    private final HomeScreen.Host homeHost = new HomeScreen.Host() {
        @Override public void talk() { if (orb != null) orb.performClick(); }
        @Override public void openChat() {
            home.setVisibility(View.GONE);
            fullScreen(); // (the chat: the bars come back, the keyboard works as usual)
            main.removeCallbacks(backHome);
            main.postDelayed(backHome, 3 * 60_000L); // back to the big screen when the chat is left alone
        }
        @Override public void openSettings() { startActivity(new Intent(MainActivity.this, SettingsActivity.class)); }
        @Override public void care(String what) { homeButton(what); }
        @Override public void speak(String text) { homeSpeak(text, "happy", false, 0); }
        @Override public void ask(String text) { homeSpeak(text, "caring", true, 0); }
    };

    // ---- 🚗 the car Jarvis (the car's Android box): its screen over the chat
    private final CarScreen.Host carHost = new CarScreen.Host() {
        @Override public void talk() {
            if (live != null) { onLiveEnd(); return; } // (a Live talk: 🎤 again ends it)
            if (busy || voice.speaking || voice.listening) { onActionPressed(); return; } // (Jarvis talking / listening: stops, like the orb)
            if (tabCar) { startListening(); return; } // (🚗 the tablet: the classic listen, so her care words still reach HomeCare)
            startConversation();
        }
        @Override public void ask(String text) { carSpeak(text, true); }
        @Override public void speak(String text) { carSpeak(text, false); }
        @Override public boolean request(String prompt, String label) {
            if (busy || voice.speaking || voice.listening) { Toast.makeText(MainActivity.this, "Jarvis మాట్లాడుతున్నాడు: అయ్యాక మళ్లీ నొక్కండి", Toast.LENGTH_SHORT).show(); return false; }
            showCar();
            if (live != null && live.isOpen()) { askFromOutside(prompt, label); return true; }
            send(prompt, label, true); // (as if said: the answer is spoken, and a game's question is listened for)
            return true;
        }
        @Override public void openSettings() { startActivity(new Intent(MainActivity.this, SettingsActivity.class)); }
        @Override public void openSettingsAt(String action) {
            Intent i = new Intent(MainActivity.this, SettingsActivity.class).putExtra(SettingsActivity.EXTRA_SECTION, "కారు Jarvis");
            if ("car_top".equals(action) || "car3d".equals(action) || "film_pack".equals(action)) i.putExtra(SettingsActivity.EXTRA_ACTION, action);
            startActivity(i);
        }
        @Override public void openChat() {
            car.setVisibility(View.GONE);
            if (tabBar != null) tabBar.setVisibility(View.GONE); // (🚗 the tablet's bar belongs to the car screen)
            fullScreen();
            main.removeCallbacks(backCar);
            main.postDelayed(backCar, 2 * 60_000L); // back to the car screen when the chat is left alone
        }
    };

    private final Runnable backCar = new Runnable() {
        @Override public void run() {
            if (car == null) return;
            if (keyboardUp) { main.postDelayed(this, 60_000L); return; } // (he is typing: a minute more)
            showCar();
        }
    };

    private void showCar() {
        if (car == null) return;
        main.removeCallbacks(backCar);
        try {
            android.view.inputmethod.InputMethodManager imm = getSystemService(android.view.inputmethod.InputMethodManager.class);
            if (imm != null && input != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        } catch (Exception ignored) {}
        car.setVisibility(View.VISIBLE);
        if (tabBar != null) { tabBar.setVisibility(View.VISIBLE); tabBar.bringToFront(); }
        fullScreen();
    }

    // ---- 🚗 the home tablet's car screen (Anil, 31 Oct): every car build is looked at here first, the car gets it after.
    // The same CarScreen as the box, over her home screen; her home Jarvis keeps its day (her care brings her screen back
    // at once); the box and the phone are not touched, and the box's own updates never wait for this.

    /** Opens the car screen over her home screen (from the tablet's ⚙️). */
    private void openTabCar() {
        if (home == null || homeRoot == null || isFinishing()) return;
        main.removeCallbacks(backHome);
        if (!tabCar) {
            tabCar = true;
            tabCarOwnTrip = false;
            CarBox.tabDrive = false;
            CarBox.tab = true;
            tabCarKeep(); // (her Jarvis's clothes / skin and the sound: kept, given back when he leaves)
            CarScreen.tabFault = t -> main.post(() -> tabCarFault(t));
            try {
                if (home.gamesPanel() != null) home.gamesPanel().close(false); // (a game left open on her screen ends: its timers too)
                home.stop();
                car = new CarScreen(this, prefs, carHost);
                homeRoot.addView(car, new FrameLayout.LayoutParams(-1, -1));
                tabBar = tabCarBar();
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
                lp.topMargin = Ui.dp(this, 4);
                homeRoot.addView(tabBar, lp);
                if (visible) car.start(); // (not shown yet: onResume starts it)
            } catch (Throwable t) { tabCarFault(t); return; } // (the car screen could not be made here: her screen, untouched)
        }
        home.setVisibility(View.GONE);
        showCar();
        keepScreenOn();
        tabCarTouched = android.os.SystemClock.uptimeMillis();
        main.removeCallbacks(tabCarIdle);
        main.postDelayed(tabCarIdle, 60_000L);
        tabBarOpen();
    }

    /** Back to her home screen: the car screen and its made-up speed go, her screen and its light come back. */
    private void closeTabCar() {
        if (!tabCar) return;
        tabCar = false;
        tabCarOwnTrip = false;
        main.removeCallbacks(tabCarIdle);
        main.removeCallbacks(tabBarFold);
        main.removeCallbacks(backCar);
        CarBox.tabDrive = false;
        CarBox.tab = false;
        CarScreen.tabFault = null;
        if (car != null) {
            try { car.destroy(); } catch (Throwable ignored) {} // (whatever it was doing: her screen comes back regardless)
            if (homeRoot != null) homeRoot.removeView(car);
            car = null;
        }
        tabCarGiveBack();
        if (tabBar != null) {
            if (homeRoot != null) homeRoot.removeView(tabBar);
            tabBar = null;
            tabLabel = tabDriveKey = tabCloseKey = null;
        }
        try { // (the car screen's night light: the screen's own light until her screen sets hers)
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
            getWindow().setAttributes(lp);
        } catch (Exception ignored) {}
        if (home != null) {
            home.relight();
            home.setVisibility(View.VISIBLE);
            if (visible) home.start(); // (away now: onResume starts it)
        }
        main.post(letScreenSleep);
        fullScreen();
    }

    /** A fault in the car screen on her tablet: her screen back at once; the fault's words in the toast (and kept as tab_car_fault) for him to send. */
    private void tabCarFault(Throwable t) {
        String w = t == null ? "?" : t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage());
        prefs.sp.edit().putString("tab_car_fault", w.length() > 300 ? w.substring(0, 300) : w).apply();
        closeTabCar();
        if (!tabCar && car == null && home != null) home.setVisibility(View.VISIBLE);
        Toast.makeText(this, "🚗 టాబ్లెట్ కారు స్క్రీన్‌లో లోపం వచ్చింది: ఇంటి స్క్రీన్‌కి వచ్చాను. (" + w + ")", Toast.LENGTH_LONG).show();
    }

    /** Kept when he opens the tablet's car screen: her Jarvis's clothes and skin (the car's 🎛️ shares them) and the sound. */
    private void tabCarKeep() {
        android.content.SharedPreferences sp = prefs.sp;
        if (sp.contains("tab_keep_on")) return; // (already kept: a second open keeps the first, hers)
        android.content.SharedPreferences.Editor e = sp.edit().putBoolean("tab_keep_on", true)
                .putString("tab_keep_look", sp.getString("body_look", "(none)"))
                .putString("tab_keep_skin", sp.getString("body_skin", "(none)"));
        try {
            AudioManager am = getSystemService(AudioManager.class);
            if (am != null) e.putInt("tab_keep_vol", am.getStreamVolume(AudioManager.STREAM_MUSIC));
        } catch (Exception ignored) {}
        e.apply();
    }

    /** Given back when he leaves (or the next time her screen starts, if the tablet car was cut off). */
    private void tabCarGiveBack() {
        android.content.SharedPreferences sp = prefs.sp;
        if (!sp.getBoolean("tab_keep_on", false)) return;
        android.content.SharedPreferences.Editor e = sp.edit();
        for (String[] k : new String[][]{{"tab_keep_look", "body_look"}, {"tab_keep_skin", "body_skin"}}) {
            String v = sp.getString(k[0], "(none)");
            if ("(none)".equals(v)) e.remove(k[1]); else e.putString(k[1], v);
        }
        int vol = sp.getInt("tab_keep_vol", -1);
        if (vol >= 0) try {
            AudioManager am = getSystemService(AudioManager.class);
            if (am != null && am.getStreamVolume(AudioManager.STREAM_MUSIC) != vol) am.setStreamVolume(AudioManager.STREAM_MUSIC, vol, 0);
        } catch (Exception ignored) {}
        e.remove("tab_keep_on").remove("tab_keep_look").remove("tab_keep_skin").remove("tab_keep_vol").apply();
    }

    /** Untouched for 30 minutes (and no talk going on): back to her home screen by itself. */
    private final Runnable tabCarIdle = new Runnable() {
        @Override public void run() {
            if (!tabCar) return;
            boolean talk = busy || live != null || voice.speaking || voice.listening;
            if (!talk && android.os.SystemClock.uptimeMillis() - tabCarTouched > TAB_CAR_IDLE_MS) { closeTabCar(); return; }
            main.postDelayed(this, 60_000L);
        }
    };

    @Override public void onUserInteraction() {
        super.onUserInteraction();
        if (!tabCar) return;
        tabCarTouched = android.os.SystemClock.uptimeMillis();
        if (HomeAlarm.ringing()) { HomeAlarm.stop(); showHome(); } // (her alarm: a touch anywhere stops it, as on her screen)
    }

    /** The small bar on top of the tablet's car screen: 🚗 · ▶️ drive / 🅿️ stop · ✕ her home screen. Folds to 🚗 after a few seconds. */
    private LinearLayout tabCarBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xD90B1220);
        bg.setCornerRadius(Ui.dp(this, 22));
        bg.setStroke(Ui.dp(this, 1), 0x6682D4FF);
        bar.setBackground(bg);
        bar.setPadding(Ui.dp(this, 4), Ui.dp(this, 2), Ui.dp(this, 4), Ui.dp(this, 2));
        bar.setElevation(Ui.dp(this, 12));
        tabLabel = tabKey("🚗 టాబ్లెట్ కారు");
        tabLabel.setOnClickListener(v -> tabBarOpen());
        tabDriveKey = tabKey("");
        tabDriveKey.setOnClickListener(v -> {
            boolean on = !CarBox.tabDrive;
            CarBox.tabDriveAt = System.currentTimeMillis();
            CarBox.tabDrive = on;
            Toast.makeText(this, on ? "▶️ కారు నడుస్తున్నట్టు (టాబ్లెట్‌లో చూపడానికి మాత్రమే)" : "🅿️ కారు ఆగినట్టు", Toast.LENGTH_SHORT).show();
            tabBarOpen();
        });
        tabCloseKey = tabKey("✕ ఇంటి స్క్రీన్");
        tabCloseKey.setOnClickListener(v -> closeTabCar());
        bar.addView(tabLabel);
        bar.addView(tabDriveKey);
        bar.addView(tabCloseKey);
        return bar;
    }

    private TextView tabKey(String text) {
        TextView t = Ui.text(this, text, 14, 0xFFE8F1FF);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(Ui.dp(this, 40));
        t.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        t.setSingleLine(true);
        return t;
    }

    /** The bar opened out (its words), folding again after 8 s. */
    private void tabBarOpen() {
        if (tabBar == null || tabLabel == null) return;
        tabLabel.setText("🚗 టాబ్లెట్ కారు");
        tabDriveKey.setText(CarBox.tabDrive ? "🅿️ ఆపు" : "▶️ నడుస్తున్నట్టు");
        tabDriveKey.setVisibility(View.VISIBLE);
        tabCloseKey.setVisibility(View.VISIBLE);
        tabBar.setAlpha(1f);
        main.removeCallbacks(tabBarFold);
        main.postDelayed(tabBarFold, 8000);
    }

    /** Folded: only 🚗 (▶️ beside it while it "drives"), faint, so the car screen under it shows. */
    private final Runnable tabBarFold = () -> {
        if (tabBar == null || tabLabel == null) return;
        tabLabel.setText(CarBox.tabDrive ? "🚗 ▶️" : "🚗");
        tabDriveKey.setVisibility(View.GONE);
        tabCloseKey.setVisibility(View.GONE);
        tabBar.setAlpha(0.7f);
    };

    /** The car: Jarvis says this on the car screen (and with listen, waits for his answer). A talk going on: said by the background voice after it. */
    private void carSpeak(String text, boolean listen) { carSpeak(text, listen, 0); }

    private void carSpeak(String text, boolean listen, int tries) {
        if (isFinishing() || car == null || text == null || text.trim().isEmpty()) return;
        if (busy || live != null || voice.speaking || voice.listening) {
            // a button's result: said in turn when the talk ends (never over his voice or Jarvis's; given up after 2 minutes)
            if (!listen && tries < 80) main.postDelayed(() -> carSpeak(text, false, tries + 1), 1500);
            else if (listen) Toast.makeText(this, "Jarvis మాట్లాడుతున్నాడు: అయ్యాక మళ్లీ నొక్కండి", Toast.LENGTH_SHORT).show();
            return;
        }
        showCar();
        long now = System.currentTimeMillis();
        store.addChat("assistant", text, false);
        addMessage("assistant", text, now, null);
        car.say(text);
        lastWasVoice = listen;
        homeAskListen = listen; // (onSpeakDone listens again after a question)
        keepScreenOn();
        talking(true);
        WakeService.pause(this);
        voice.speak(text, prefs.speechRate());
        setOrb(OrbView.SPEAKING);
        refreshAction();
    }

    /** C10: the trip's first word, once (the box came up with the car). */
    private void carGreet() {
        if (car == null || isFinishing()) return;
        String g = CarBox.startTrip(this); // (the sleep alert's car mode and the GPS start here too)
        if (g == null) return;
        car.welcome(); // 🚗 the cards come in, Jarvis waves (his switch)
        car.say(g);
        Announcer.say(this, g); // (the background voice: the road's own words, such as rain ahead, come after it in turn)
    }

    // ---- the games on the home screen (GamePanel): Jarvis plays and talks like a person
    private final GamePanel.Outer gamesOuter = new GamePanel.Outer() {
        @Override public void gameSay(String text, String feeling) { MainActivity.this.gameSay(text, feeling); }
        @Override public void talkGame(String id) { MainActivity.this.talkGame(id); }
        @Override public void gamesClosed() {}
        @Override public BodyRig rig() { return home.body.rig; }
        @Override public void help() { homeButton("help"); }
    };

    /** A talking game (no board): memory, Bible quiz, riddle, words — played in the talk as before. */
    private void talkGame(String id) {
        String words = "memory".equals(id) ? "జ్ఞాపక" : "quiz".equals(id) ? "క్విజ్" : "riddle".equals(id) ? "పొడుపు" : "పదాల ఆట";
        homeReply(Games.emoji(id) + " " + Games.name(id), HomeGames.start(this, words));
    }

    /** The game's newest line waiting while something else is said / heard (older ones are dropped). */
    private String[] gameLine;
    private long gameLineAt;

    /** A game says it: now, or right after what is being said (only the newest line waits). */
    private void gameSay(String text, String feeling) {
        if (home == null || isFinishing() || text == null) return;
        if (busy || live != null || voice.speaking || voice.listening || !homeQueue.isEmpty()) {
            gameLine = new String[]{text, feeling};
            gameLineAt = System.currentTimeMillis();
            return;
        }
        gameLine = null;
        home.setFeeling(feeling);
        feelingNext = feeling;
        home.say(text);
        lastWasVoice = false;
        homeAskListen = false;
        if (!prefs.voiceReplies()) return;
        keepScreenOn();
        talking(true); // (the "Jarvis" word waits while he talks)
        WakeService.pause(this);
        voice.speak(text, prefs.speechRate());
        setOrb(OrbView.SPEAKING);
        refreshAction();
    }

    private void gameDrain() {
        String[] g = gameLine;
        if (g == null || home == null) return;
        if (System.currentTimeMillis() - gameLineAt > 25_000L) { gameLine = null; return; } // (too late to say now)
        if (busy || live != null || voice.speaking || voice.listening || !homeQueue.isEmpty()) return; // (said after that)
        gameSay(g[0], g[1]);
    }

    /** HomeCare: her words while the games are open, or words asking for a game. "" = the games took them (and talk
     *  by themselves); null = not for the games. Main thread. */
    static String homeGameHeard(String t) {
        MainActivity a = homeNow;
        if (a == null || a.home == null || a.isFinishing() || t == null) return null;
        if (a.tabCar) return null; // (🚗 he is on the tablet's car screen: his words are the car's — its own 🎲 games)
        GamePanel p = a.home.gamesPanel();
        String id = Games.named(t);
        if (a.home.gamesOpen() && p != null) {
            if (p.heard(t)) return "";
            Game g = p.game();
            // (a game's name in her words while she plays, "పులి మేక ఆట…": not a new game over the one she is playing)
            if (g != null && !g.done && id != null && !Games.talking(id)) return null;
        }
        boolean play = Games.playWords(t);
        if (id != null && play && !Games.talking(id)) {
            Game probe = t.contains("అబ్బాయితో") ? Games.make(a, id) : null;
            if (probe != null && probe.farOk() && GameLink.ready(a)) { // (not the pairs: its cards are this tablet's photos)
                a.home.openGames(a.gamesOuter, null, true);
                GamePanel q = a.home.gamesPanel();
                if (q != null) q.start(id, new String[]{"her", "son"}, 0);
                if (q != null) q.say("సరే, అబ్బాయికి చెప్పాను " + HomeCare.who(a) + "! ఆయన వచ్చేలోపు మీరు మొదలుపెట్టండి.", "excited", null);
                return "";
            }
            a.home.openGames(a.gamesOuter, id, false);
            return "";
        }
        if (id == null && HomeGames.asks(t)) { a.home.openGames(a.gamesOuter, null, false); return ""; }
        return null;
    }

    /** HomeLink: Anil asks from his phone to play (the invite): she is asked, on the screen too. */
    static void homeGameInvite(org.json.JSONObject j) {
        MainActivity a = homeNow;
        if (a == null || a.home == null || a.isFinishing()) return;
        a.main.post(() -> {
            if (a.home == null) return;
            a.home.openGames(a.gamesOuter, null, true);
            GamePanel p = a.home.gamesPanel();
            if (p != null) p.invited(j);
            String id = j.optString("g");
            HomeCare.ask(a, HomeCare.who(a) + ", అబ్బాయి మీతో " + Games.name(id) + " ఆడాలనుకుంటున్నాడు! ఆడదామా?", "gameinvite", "excited");
        });
    }

    /** Her yes / no to Anil's invite (by voice). */
    static String homeGameInviteAnswer(boolean yes) {
        MainActivity a = homeNow;
        if (a == null || a.home == null) return null;
        GamePanel p = a.home.gamesPanel();
        return p != null && p.inviteAnswer(yes) ? "" : null;
    }

    private final Runnable backHome = () -> {
        if (home == null || home.getVisibility() == View.VISIBLE) return;
        if (busy || voice.listening || voice.speaking || keyboardUp) { main.postDelayed(this.backHome, 60_000L); return; }
        showHome();
    };

    // ---- అమ్మగారు's care (HomeCare) speaking on the home screen
    private static volatile MainActivity homeNow; // the home Jarvis's screen while it exists
    private boolean homeAskListen;

    /** HomeCare: say it on the home screen and (listen) wait for her answer. False: no home screen now (said another way). */
    static boolean homeAsk(String text, String feeling, boolean listen) {
        MainActivity a = homeNow;
        if (a == null || a.home == null || a.isFinishing()) return false;
        a.main.post(() -> a.homeSpeak(text, feeling, listen, 0));
        return true;
    }

    /** What HomeCare wants said while a talk is going on: said, in turn, as soon as it ends. */
    private final java.util.ArrayDeque<Object[]> homeQueue = new java.util.ArrayDeque<>();

    private void homeSpeak(String text, String feeling, boolean listen, int tries) {
        if (isFinishing() || home == null) { Announcer.sayDirect(this, text); return; }
        // a talk is going on: right after it; her 📹 call with her son: after the call (nothing is said over a call)
        if (busy || live != null || voice.speaking || voice.listening || HomeVideo.holding(this)) {
            final Object[] item = {text, feeling, listen};
            homeQueue.add(item);
            homeWait(item, 0); // (never lost, never said over another voice)
            return;
        }
        if (listen) HomeCare.saying(text);
        showHome();
        wakeScreen(); // (a dark screen after the night, or one that slept: she sees him and the buttons)
        long now = System.currentTimeMillis();
        store.addChat("assistant", text, false);
        addMessage("assistant", text, now, null);
        home.setFeeling(feeling);
        feelingNext = feeling; // (the face HomeCare chose stays when the voice starts)
        home.say(text);
        lastWasVoice = listen;
        homeAskListen = listen;
        keepScreenOn();
        talking(true); // the "Jarvis" word and the sound watch wait while he talks (not woken by his own voice)
        WakeService.pause(this);
        voice.speak(text, prefs.speechRate());
        setOrb(OrbView.SPEAKING);
        refreshAction();
    }

    // ---- 🌙 good night, 📹 video call, 📄 a paper read out (Anil, 24 Oct)
    /** HomeNight: "AC ఆన్ చేయమంటారా?" over the screen with big ✓ / ✕ (any thread). */
    static void homeNightAsk(String q) {
        MainActivity a = homeNow;
        if (a == null || a.home == null || a.isFinishing()) return;
        a.main.post(() -> { if (a.home != null && !a.isFinishing()) { a.showHome(); a.home.askNight(q); } });
    }

    /** Her ✓ / ✕ answered the spoken question: no listening for it any more (main thread). */
    static void homeAnswered() {
        MainActivity a = homeNow;
        if (a == null || a.home == null || a.isFinishing()) return;
        a.homeAskListen = false;
        a.lastWasVoice = false;
        if (a.voice.listening) a.voice.cancelListening();
    }

    /** The question was answered (by voice) or timed out: it leaves the screen (any thread). */
    static void homeNightAskGone() {
        MainActivity a = homeNow;
        if (a == null || a.home == null) return;
        a.main.post(() -> { if (a.home != null) a.home.hideAsk(); });
    }

    /** The good-night scene ran: Jarvis lies down, the bedtime screen until the morning (any thread). */
    static void homeGoodNight() {
        MainActivity a = homeNow;
        if (a == null || a.home == null) return;
        a.main.post(() -> { if (a.home != null && !a.isFinishing()) a.home.goodNight(); });
    }

    /** "అబ్బాయికి వీడియో కాల్" (her button / words / the AI): asked once, on the screen too. The question, or null (no screen). */
    static String homeVideoAsk() {
        MainActivity a = homeNow;
        if (a == null || a.home == null || a.isFinishing()) return null;
        String q = HomeCare.who(a) + ", అబ్బాయికి వీడియో కాల్ చేయనా?";
        HomeCare.setPending("video");
        a.main.post(() -> { if (a.home != null && !a.isFinishing()) { a.showHome(); a.home.askVideo(q); } });
        return q;
    }

    /**
     * Her answer (voice or the screen's ✓ / ✕; main thread). Yes: WhatsApp opens (Jarvis lets go of the mic first, and
     * shows the line without saying it: "" back); when it could not start, the line to say. No: a short line.
     */
    static String homeVideoAnswer(boolean yes) {
        MainActivity a = homeNow;
        if (a == null || a.home == null || a.isFinishing()) return null;
        if ("video".equals(HomeCare.pending())) HomeCare.clearPending();
        a.home.hideAsk();
        if (!yes) return "సరే " + HomeCare.who(a) + ".";
        a.homeAskListen = false; // (no listening after the question: the mic is WhatsApp's now)
        a.lastWasVoice = false;
        a.voice.stopSpeaking();
        if (a.voice.listening) a.voice.cancelListening();
        String line = HomeVideo.call(a);
        if (HomeVideo.holding(a)) { a.home.say(line); return ""; } // (the call is starting: no voice over it)
        return line;
    }

    /** "ఈ కాగితం చదివి చెప్పు" / 📄: the camera screen opens (any thread). What Jarvis says, or null (no screen). */
    static String homeReadOpen() {
        MainActivity a = homeNow;
        if (a == null || a.home == null || a.isFinishing()) return null;
        a.main.post(() -> {
            if (a.isFinishing()) return;
            try { a.startActivity(new Intent(a, HomeReadActivity.class)); } catch (Exception ignored) {}
        });
        return "సరే " + HomeCare.who(a) + ", కెమెరా తెరుస్తున్నాను. కాగితాన్ని పసుపు గీతల మధ్యలో పట్టుకుని \"చదువు\" బటన్ నొక్కండి.";
    }

    /** HomeReadActivity: what the paper says, read out on Jarvis's screen (main thread). */
    static void homeRead(android.content.Context c, String said) {
        MainActivity a = homeNow;
        if (said == null || said.trim().isEmpty()) return;
        if (a == null || a.home == null || a.isFinishing()) { Announcer.sayDirect(c, said); return; }
        a.homeSpeak(said.trim(), "calm", false, 0);
    }

    /** HomeVideo: the call is over: the wake word listens again and what waited is said (any thread). */
    static void homeAfterCall() {
        MainActivity a = homeNow;
        if (a == null || a.home == null) return;
        a.main.postDelayed(() -> {
            if (a.isFinishing() || a.home == null) return;
            if (a.prefs.wakeReady()) WakeService.resume(a);
            a.home.active();
            a.homeDrain();
        }, 1500);
    }

    /** HomeCare: light the home screen (the morning after the night). */
    static void homeWake() {
        MainActivity a = homeNow;
        if (a == null || a.home == null || a.isFinishing()) return;
        a.main.post(() -> {
            if (a.tabCar) a.showHome(); // (🚗 her alarm / her morning: her screen over the car screen, and its touch-to-stop)
            a.wakeScreen();
        });
    }

    /** Turns a sleeping screen on for a little while (then the day's keep-on, or the usual sleep at night). */
    private void wakeScreen() {
        try {
            android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
            if (pm == null || pm.isInteractive()) return;
            @SuppressWarnings("deprecation")
            android.os.PowerManager.WakeLock wl = pm.newWakeLock(android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                    | android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP | android.os.PowerManager.ON_AFTER_RELEASE, "jarvis:home");
            wl.acquire(15_000L);
        } catch (Exception ignored) {}
    }

    /** A waiting home message, checked every minute: said in turn once nothing is going on (in case no talk-end drained
     *  it); after 15 minutes, plainly by the phone voice, but still never over Jarvis's own voice or a Live talk. */
    private void homeWait(Object[] item, int minutes) {
        main.postDelayed(() -> {
            if (!homeQueue.contains(item)) return;
            boolean call = HomeVideo.holding(this);
            if (home != null && !isFinishing() && !(busy || live != null || voice.speaking || voice.listening || call)) { homeDrain(); return; }
            if (minutes >= 15 && !voice.speaking && live == null && !call) {
                if (homeQueue.remove(item)) Announcer.sayDirect(this, (String) item[0]);
                return;
            }
            homeWait(item, minutes + 1);
        }, 60_000L);
    }

    /** The next waiting home message, when nothing else is going on. */
    private void homeDrain() {
        if (home == null || homeQueue.isEmpty() || isFinishing() || busy || live != null || voice.speaking || voice.listening
                || HomeVideo.holding(this)) return;
        Object[] q = homeQueue.poll();
        homeSpeak((String) q[0], (String) q[1], (Boolean) q[2], 0);
    }

    /** The TV comes back a little after the talk (the hall: "tv back" link). */
    private final Runnable tvBackLater = () -> HomeCare.tvBack(this);

    /** HomeCare answered her words itself (offline too). */
    private void homeReply(String heard, String reply) {
        if (tabCar) showHome(); // (🚗 her words answered by her care — a help call too: her screen at once)
        long now = System.currentTimeMillis();
        store.addChat("user", heard, false);
        addMessage("user", heard, now, null);
        store.addChat("assistant", reply, false);
        addMessage("assistant", reply, now, null);
        String f = Emotion.forText(reply);
        if (face != null) face.setFeeling(f);
        home.setFeeling(f);
        home.say(reply);
        if (prefs.voiceReplies()) {
            // a question back ("…అబ్బాయికి చెప్పమంటారా?"): her answer is listened for, as after HomeCare's own questions
            lastWasVoice = homeAskListen = reply != null && reply.trim().endsWith("?");
            talking(true); // (a big button: "…\"Jarvis, ఆపు\" అనండి" must not wake Jarvis by his own voice)
            WakeService.pause(this);
            voice.speak(reply, prefs.speechRate());
            setOrb(OrbView.SPEAKING);
            refreshAction();
        } else finishTurn();
    }

    /** The big buttons for అమ్మగారు on the home screen. */
    private void homeButton(String what) {
        HomeCare.life(this);
        switch (what) {
            case "tablet": homeReply("💊 వేసుకున్నాను", HomeCare.tabletTaken(this)); break;
            case "ate": homeReply("🍽️ తిన్నాను", HomeCare.ateNow(this)); break;
            case "songs": homeReply("🎵 పాటలు", HomeCare.songs(this)); break;
            case "son": startActivity(new Intent(this, HomeTalkActivity.class)); break;
            case "help":
                if (HomeAlarm.ringing()) { HomeAlarm.stop(); homeReply("🆘", "సరే, అలారం ఆపాను."); break; }
                homeReply("🆘 సహాయం", HomeCare.heard(this, "సహాయం కావాలి"));
                break;
            case "read": // 📖: the Bible read aloud, from where she stopped
                new Thread(() -> HomeCare.sayReading(this, HomeBible.start(this, null)), "home-bible").start();
                break;
            case "game": home.openGames(gamesOuter, null, false); break; // (the games: the list, Jarvis asks which one)
            case "shop": home.showShop(); break; // (🛒 the list, big)
            case "readpaper": homeReadOpen(); break; // (📄 the camera opens: she shows the paper and presses 📸)
            case "video": { String q = homeVideoAsk(); if (q != null) homeReply("📹 వీడియో కాల్", q); break; } // (asked once: ✓ / voice)
            case "night": homeReply("🌙 పడుకుంటాను", HomeNight.start(this)); break; // (the good-night scene; the AC is asked first)
            case "bible":
                new Thread(() -> {
                    String v = HomeCare.verse(this, true);
                    main.post(() -> homeSpeak(v != null ? v : HomeCare.who(this) + ", ఇప్పుడు బైబిల్ తెరవలేకపోయాను (నెట్ లేదు).", "calm", v != null, 0));
                }, "home-verse").start();
                break;
            default: break;
        }
    }

    private void showHome() {
        if (home == null) return;
        if (tabCar) closeTabCar(); // (🚗 her care, her call, her game: her screen comes back over the car screen at once)
        main.removeCallbacks(backHome);
        try {
            android.view.inputmethod.InputMethodManager imm = getSystemService(android.view.inputmethod.InputMethodManager.class);
            if (imm != null && input != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        } catch (Exception ignored) {}
        home.setVisibility(View.VISIBLE);
        fullScreen();
    }

    /** Live real-time talk when it is switched on, otherwise the classic listen-then-answer. */
    private void startConversation() {
        if (voice.isPaused()) { startListening(); return; } // "Jarvis" while paused: hear "కొనసాగించు" or a new question
        if (prefs.liveReady() && Net.online(this)) startLive(); else startListening();
    }

    // ================================================================ live (real-time) conversation

    private void startLive() { startLive(null); }

    private void startLive(String instructions) {
        ScreenReader.pauseIfReading(this);
        if (live != null || busy) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_LIVE);
            return;
        }
        voice.stopSpeaking();
        if (voice.listening) voice.cancelListening();
        talking(true);
        WakeService.pause(this);
        keepScreenOn();
        showTab(0);
        input.setHint("Live నడుస్తోంది · నీలం బటన్ = Live తెర");
        Tools.takeInterpreter(); // a stale request from an earlier turn must not start later
        live = LiveTalk.create(this, prefs, tools, brain, this);
        liveOn = true;
        // full screen, unless the live camera is open (then the chat and the camera stay in view)
        liveScreen.open(cameraBox.getVisibility() != View.VISIBLE);
        try {
            android.view.inputmethod.InputMethodManager imm = getSystemService(android.view.inputmethod.InputMethodManager.class);
            if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        } catch (Exception ignored) {}
        live.start(instructions != null ? instructions : brain.liveInstructions(store.chat()));
        setVolumeControlStream(live.volumeStream()); // volume keys = Jarvis's live voice (the AI assistant volume)
        refreshAction();
    }

    @Override public void onLiveState(int orbState, String text) {
        setOrb(orbState);
        if (car != null && text != null && orbState == OrbView.LISTENING) car.partial("");
        status.setText(text);
        liveScreen.state(orbState, text);
    }

    @Override public void onLiveUser(String text) {
        liveScreen.caption(text, false);
        // LiveSession has already saved it to the Store (before any tool of that turn ran).
        TextView t = addMessage("user", text, System.currentTimeMillis(), null);
        if (liveBubble != null) {
            // Keep the order right: Anil's words above the reply that is already streaming.
            View userWrap = (View) t.getParent();
            View replyWrap = (View) liveBubble.getParent();
            chatList.removeView(userWrap);
            chatList.addView(userWrap, chatList.indexOfChild(replyWrap));
        }
    }

    @Override public void onLiveUserPartial(String text) { liveScreen.caption(text, false); } // his words as he says them

    @Override public void onLiveJarvisPartial(String text) {
        liveScreen.caption(text, true);
        if (liveBubble == null) liveBubble = addMessage("assistant", text, System.currentTimeMillis(), null);
        else {
            liveBubble.setText(text);
            scrollToEnd();
        }
    }

    @Override public void onLiveJarvis(String text) {
        liveScreen.caption(text, true);
        if (home != null) home.say(text);
        if (car != null) car.say(text);
        if (liveBubble != null) liveBubble.setText(text);
        else addMessage("assistant", text, System.currentTimeMillis(), null);
        liveBubble = null;
        store.addChat("assistant", text, false);
    }

    @Override public void onLiveLevel(float level) {
        orb.setLevel(level);
        if (lookUi != null) lookUi.level(level);
        if (face != null) face.setMic(level);
        if (home != null) home.setMic(level);
        if (car != null) car.setMic(level);
        liveScreen.orb.setMic(level);
    }

    @Override public void onLiveVoiceLevel(float level) {
        liveScreen.orb.setVoice(level);
        if (lookUi != null) lookUi.level(level);
        if (face != null) face.setVoice(level);
        if (home != null) home.setVoice(level);
        if (car != null) car.setVoice(level);
    }

    @Override public void onLiveError(String message) {
        String said = describeLive(message);
        TextView t = addMessage("assistant", said, System.currentTimeMillis(), null);
        t.setTextColor(Ui.RED);
        liveScreen.error(said);
    }

    @Override public void onLiveEnded(LiveTalk session, String reason) {
        if (session != live) return; // an older session ended; the current one is still running
        live = null;
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        liveOn = false;
        liveScreen.hide();
        liveBubble = null;
        String lang = session.interpreterLang();
        if (lang != null && !isFinishing() && !isDestroyed()) {
            // The interpreter tool ran in live mode: continue as the live two-way interpreter.
            startLive(Brain.interpreterInstructions(prefs.name(), lang));
            if (live != null) return;
        }
        if ("switched".equals(reason) && !isFinishing() && !isDestroyed()) {
            // he switched how Jarvis listens by voice: carry on the new way (the other Live, or listen-then-answer)
            if (prefs.liveReady() && Net.online(this)) { startLive(); if (live != null) return; }
            else { main.postDelayed(this::startListening, 300); return; }
        }
        finishTurn();
        if ("idle".equals(reason)) status.setText("నిశ్శబ్దంగా ఉంది, Live సంభాషణ ఆపేశాను");
    }

    private String describeLive(String m) {
        if (String.valueOf(m).startsWith("Gemini Live")) return m; // already said in Telugu, with Gemini's own words
        String low = String.valueOf(m).toLowerCase(Locale.ROOT);
        String te;
        if (low.contains("401") || low.contains("api key") || low.contains("api_key"))
            te = "OpenAI key పనిచేయడం లేదు. సెట్టింగ్స్‌లో OpenAI key చెక్ చేయండి.";
        else if (low.contains("quota") || low.contains("billing") || low.contains("insufficient") || low.contains("credit"))
            te = "OpenAI అకౌంట్‌లో బ్యాలెన్స్ అయిపోయింది. క్రెడిట్ జోడించండి.";
        else if (low.contains("model") || low.contains("403") || low.contains("404"))
            te = "Live మోడల్ \"" + prefs.realtimeModel() + "\" పనిచేయలేదు. సెట్టింగ్స్‌లో మోడల్ మార్చండి లేదా Live ఆఫ్ చేయండి.";
        else if (low.contains("unable to resolve host") || low.contains("failed to connect") || low.contains("timeout"))
            te = "ఇంటర్నెట్ కనెక్షన్ సమస్య. నెట్ చెక్ చేసి మళ్లీ ప్రయత్నించండి.";
        else if (low.contains("మైక్") || low.contains("mic"))
            te = "మైక్ తెరవలేకపోయాను. వేరే యాప్ మైక్ వాడుతుంటే మూసేసి మళ్లీ ప్రయత్నించండి.";
        else te = "Live సంభాషణలో సమస్య వచ్చింది.";
        return te + "\n(" + (m.length() > 180 ? m.substring(0, 180) : m) + ")";
    }

    private void startListening() {
        followListen = false;
        if (busy && !(voice.isPaused() && voice.speakingEarly())) return; // (⚡ B: he talked over an answer still being written: heard)
        ScreenReader.pauseIfReading(this); // the mic must not hear the page being read
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        if (!voice.canListen()) {
            Toast.makeText(this, "ఈ ఫోన్‌లో Google వాయిస్ టైపింగ్ లేదు. Google యాప్ ఇన్‌స్టాల్/అప్‌డేట్ చేయండి.", Toast.LENGTH_LONG).show();
            finishTurn();
            return;
        }
        talking(true);
        WakeService.pause(this);
        if (home != null) WakeService.pauseNow(); // (the home tablet: its mic is free before Jarvis's ears open)
        keepScreenOn();
        showTab(0);
        voice.listen(prefs.listenLang());
        setOrb(OrbView.LISTENING);
        status.setText("వింటున్నాను…");
        input.setHint("వింటున్నాను…");
        refreshAction();
    }

    @Override public void onListening() {
        status.setText("వింటున్నాను… మాట్లాడండి");
        syncPause();
    }

    @Override public void onUnderstanding() { status.setText("అర్థం చేసుకుంటున్నాను…"); }

    @Override public void onPartial(String text) {
        if (car != null) car.partial(text);
        input.setText(text);
        input.setSelection(input.getText().length());
    }

    @Override public void onHeard(String text) {
        input.setHint("Jarvis ని అడగండి");
        input.setText("");
        if (voice.isPaused()) { // "ఆపు" / "కొనసాగించు" / "చాలు", or a new question
            int r = voice.pausedHeard(text);
            if (r != VoiceIO.NEW) { afterPaused(r); return; }
            if (busy) { generation++; cutInflight(); busy = false; removeThinking(); } // ⚡ B: a new question over one still being written
        }
        if (text == null || text.trim().isEmpty()) { finishTurn(); return; }
        if (homeHeard(text)) return;
        send(text.trim(), null, true);
    }

    /** The home tablet: అమ్మగారు's answers and words of care first (they work without internet). False: for the AI. */
    private boolean homeHeard(String text) {
        if (home == null || text == null || text.trim().isEmpty()) return false;
        HomeCare.talked(this);
        String r = HomeCare.heard(this, text.trim());
        if (r == null) return false;
        if (r.isEmpty()) { if (!voice.speaking) finishTurn(); return true; } // (the games took her words and talk themselves)
        homeReply(text.trim(), r);
        return true;
    }

    @Override public void onListenFailed(int error) {
        input.setHint("Jarvis ని అడగండి");
        String partial = input.getText().toString().trim();
        if (voice.isPaused()) { // nothing (clear) heard while paused: carry on, or stay paused if he paused it
            input.setText("");
            int r = voice.pausedHeard(partial);
            if (r != VoiceIO.NEW) { afterPaused(r); return; }
            if (busy) { generation++; cutInflight(); busy = false; removeThinking(); } // ⚡ B: a new question over one still being written
            if (homeHeard(partial)) return;
            send(partial, null, true);
            return;
        }
        if ((error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) && !partial.isEmpty()) {
            input.setText("");
            if (homeHeard(partial)) return; // (her words heard only in part: an emergency / an answer still counts)
            send(partial, null, true);
            return;
        }
        input.setText("");
        boolean nothing = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT;
        if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        else if (!nothing) Toast.makeText(this, VoiceIO.failText(error), error == 12 || error == 13 ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
        if (home == null) Sfx.micOff(this, prefs); // he hears that the mic closed (the home tablet: no extra tone, its screen shows it)
        boolean followed = followListen;
        finishTurn();
        if (!(nothing && followed)) status.setText((nothing ? "ఏమీ వినిపించలేదు" : "మైక్ ఆగిపోయింది") + ". మళ్లీ మైక్ నొక్కండి లేదా \"Jarvis\" అనండి");
    }

    /** The panel started listening over this screen: this listen stopped quietly (the panel's talk goes on). */
    @Override public void onMicTaken() {
        input.setHint("Jarvis ని అడగండి");
        input.setText("");
        if (voice.isPaused()) refreshAction(); else finishTurn();
    }

    @Override public void onLevel(float level) {
        orb.setLevel(level);
        if (lookUi != null) lookUi.level(level);
        if (face != null) face.setMic(level);
        if (home != null) home.setMic(level);
        if (car != null) car.setMic(level);
    }

    @Override public void onSpeakStart() {
        showHeldReply(); // ⚡ E: the words with the voice
        if (live == null) setVolumeControlStream(voice.volumeStream()); // volume keys = Jarvis's voice (the AI assistant volume)
        keepScreenOn();
        if (face != null) face.setFeeling(feelingNext != null ? feelingNext : voice.feeling());
        if (home != null) home.setFeeling(feelingNext != null ? feelingNext : voice.feeling());
        feelingNext = null;
        if (home != null && homeCallWhileSpeaking()) WakeService.resume(this); // (the tablet: "Jarvis" heard over his voice)
        setOrb(OrbView.SPEAKING);
        status.setText("మాట్లాడుతున్నాను…");
        refreshAction();
    }

    @Override public void onSpeakDone() {
        showHeldReply(); // (the voice failed before it started: the words come now)
        if (live == null) setVolumeControlStream(AudioManager.STREAM_MUSIC); // (Jarvis is quiet: the keys are for songs again)
        if (liveAfterSpeak) { // he switched to Live by voice: the talk goes on live
            liveAfterSpeak = false;
            if (prefs.liveReady() && Net.online(this) && live == null && !busy) { startLive(); return; }
            if (!Net.online(this)) status.setText("ఇంటర్నెట్ లేదు: నెట్ వచ్చాక 'Jarvis' అంటే Live మొదలవుతుంది");
        }
        String lang = Tools.takeInterpreter();
        if (lang != null && live == null && !busy) { startLive(Brain.interpreterInstructions(prefs.name(), lang)); return; }
        boolean asked = Tools.awaitingAnswer() || homeAskListen; // read every time: the "which one?" flag is used up here
        homeAskListen = false;
        // the home tablet: listening again after an answer only when the answer asked her something (each listen is the
        // tablet's beeps: Anil, 24 Oct); she calls "Jarvis" for anything new
        boolean follow = prefs.followUp() && (home == null || lastReplyAsks);
        lastReplyAsks = false;
        if (home != null && !asked) { // the home tablet: a waiting message first, then the Bible goes on
            if (!homeQueue.isEmpty()) { finishTurn(); return; }
            if (gameLine != null) { finishTurn(); return; } // (the game's newest line: finishTurn says it)
            if (HomeBible.reading) { finishTurn(); HomeBible.next(this); return; }
        }
        ScreenReader page = ScreenReader.get(this);
        if (lastWasVoice && (follow || asked) && !paused && !busy && !(page.active() && !page.paused())) { // not while a page is read aloud (a paused one waits)
            lastWasVoice = false;
            main.postDelayed(() -> { startListening(); followListen = !asked; }, 250);
        } else {
            finishTurn();
        }
    }

    /** Switched to Live by voice: Live starts when the confirmation has been said. */
    private boolean liveAfterSpeak;

    /** The answer being said asks something back (the home tablet listens again only then). */
    private boolean lastReplyAsks;

    /** The answer's last words are a question ("…ఇంకేమైనా కావాలా?"). Pure. */
    static boolean asksBack(String reply) {
        if (reply == null) return false;
        String t = reply.replaceAll("[\\s\\p{So}\\p{Sk}\\u200d\\ufe0f)\"'”’]+$", "");
        return t.endsWith("?") || t.endsWith("？");
    }

    /** He asked by voice (or typed) to change how Jarvis listens / talks. */
    private void switchVoice(String said, String mode, boolean byVoice) {
        JSONObject r = VoiceSwitch.apply(prefs, mode);
        boolean ok = r.optBoolean("ok");
        String say = r.optString("say");
        long now = System.currentTimeMillis();
        showTab(0);
        store.addChat("user", said, false);
        addMessage("user", said, now, null);
        store.addChat("assistant", say, false);
        TextView t = addMessage("assistant", say, now, null);
        if (!ok) t.setTextColor(Ui.RED);
        liveAfterSpeak = ok && byVoice && prefs.liveReady();
        lastWasVoice = byVoice && !liveAfterSpeak;
        if (prefs.voiceReplies()) {
            talking(true);
            voice.speak(say, prefs.speechRate());
        } else if (liveAfterSpeak && Net.online(this)) {
            liveAfterSpeak = false;
            startLive();
        } else {
            liveAfterSpeak = false;
            finishTurn();
        }
    }

    /** A thing Jarvis did here at once (no AI): his words, the answer said. */
    private void localSay(String said, String say) {
        long now = System.currentTimeMillis();
        showTab(0);
        store.addChat("user", said, false);
        addMessage("user", said, now, null);
        store.addChat("assistant", say, false);
        addMessage("assistant", say, now, null);
        lastWasVoice = false; // (done: no listening after it)
        if (prefs.voiceReplies()) {
            talking(true);
            voice.speak(say, prefs.speechRate());
        } else {
            finishTurn();
        }
    }

    @Override public void onMultiWindowModeChanged(boolean inMultiWindow, android.content.res.Configuration c) {
        super.onMultiWindowModeChanged(inMultiWindow, c);
        if (car != null) car.windowChanged(inMultiWindow); // (G2: the box's split screen began / ended)
    }

    private TextView thinkingView;
    private View thinkingWrap;

    private void removeThinking() {
        if (thinkingWrap != null) chatList.removeView(thinkingWrap);
        thinkingWrap = null;
        thinkingView = null;
    }

    private void send(String prompt, String label, boolean byVoice) {
        if (busy) return;
        if (label == null && pendingPhoto == null && pendingFileText == null) { // "Google వాయిస్‌కి మారు", "Live పెట్టు": done here, at once
            String mode = VoiceSwitch.match(prompt);
            if (mode != null) {
                if (home != null && !HomeCare.ownerVoice(this)) { // the home tablet: Jarvis's settings are Anil's
                    homeReply(prompt, "ఈ మార్పు అబ్బాయి గొంతుతో గానీ, అబ్బాయి ఫోన్ నుంచి గానీ మాత్రమే చేయగలను.");
                    return;
                }
                switchVoice(prompt, mode, byVoice);
                return;
            }
            String sv = SettingsActivity.viewWords(prompt); // 🗂️ "పాత సెట్టింగ్స్ పెట్టు" / "కొత్త సెట్టింగ్స్ పెట్టు": at once
            if (sv != null && (home == null || HomeCare.ownerVoice(this))) {
                localSay(prompt, SettingsActivity.setView(this, sv));
                try { startActivity(new Intent(this, SettingsActivity.class)); } catch (Exception ignored) {}
                return;
            }
            if (home == null && car == null && MainLook.lookWords(prompt)) { // 🎨 "లుక్ మార్చు": the look page (the phone only)
                localSay(prompt, MainLook.lookReply(prefs.name()));
                try { LookChooserActivity.open(this); } catch (Exception ignored) {}
                return;
            }
            String g = car == null ? null : CarLayout.mapWords(prompt); // 🗺️ the box: "Google Maps పెట్టు" / "నీ మ్యాప్ పెట్టు" — the car's map, at once
            if (g != null) { localSay(prompt, car.mapMode(g)); return; }
            String[] lw = car == null ? null : CarDeck.lightWords(prompt); // 🎚️ 💡 "ఈక్వలైజర్ ఆపు", "బీట్ లైట్లు పెట్టు": at once, any time
            if (lw != null) { localSay(prompt, car.lightsSaid(lw)); return; }
            String[] cw = car == null ? null : CarWords.parse(prompt); // ⑪ "ఉచిత మ్యాప్ పెట్టు", "జీప్ పెట్టు", "నిశ్శబ్దంగా ఉండు", "మ్యాప్ పెద్దది చేయి": at once, any time
            String cr = cw == null ? null : car.wordsSaid(cw);
            if (cr != null) { localSay(prompt, cr); return; } // (null: not for this screen now: to Jarvis as before)
        }
        if (home != null && !tabCar && prompt != null && !prompt.trim().isEmpty()) { // the home tablet: the day's AI limit (his key pays; 🚗 his car-screen talk is not her day's)
            if (HomeCare.overLimit(this)) { homeReply(prompt, HomeCare.limitText(this)); return; }
            HomeCare.countAi(this);
        }
        String shown = label != null ? label : prompt;
        String photoNow = pendingPhoto;
        // With the live camera open, every question carries the current camera picture.
        if (photoNow == null && camera != null && camera.isOpen()) photoNow = CameraPanel.latestFrame;
        boolean seeMe = false; // Jarvis sees him through the front camera while they talk (Settings → Jarvis ముఖం)
        if (photoNow == null && pendingFileText == null && shown != null && !shown.isEmpty() && sight != null && sight.isOn() && FaceSight.seeMe(this)) {
            String me = FaceSight.picture();
            if (me != null) { photoNow = me; seeMe = true; }
        }
        final String photo = photoNow;
        final Bitmap thumb = pendingThumb;
        final String fileText = pendingFileText, fileName = pendingFileName;
        if ((shown == null || shown.isEmpty()) && photo == null && fileText == null) return;
        if (shown == null || shown.isEmpty()) shown = fileName != null ? "ఈ ఫైల్‌లో ఏముందో చిన్నగా చెప్పు." : "ఈ ఫోటోలో ఏముందో చెప్పు.";
        String q = prompt == null || prompt.isEmpty() ? shown : prompt;
        if (fileText != null) q = q + "\n\n--- ఫైల్: " + fileName + " ---\n" + fileText; // a text file goes in as text
        final String askPlain = q;
        if (seeMe) q = q + SEE_ME;
        final String ask = q;
        if (fileName != null) shown = "📎 " + fileName + "\n" + shown;

        if (!prefs.hasBrain()) {
            addMessage("assistant", "క్షమించండి " + prefs.name() + ", నా మెదడుకి ఇంకా API key లేదు. సెట్టింగ్స్‌లో పెట్టండి.", System.currentTimeMillis(), null);
            updateSetup();
            finishTurn();
            return;
        }
        clearAttachment();
        showTab(0);
        showHeldReply(); // (the last answer's words, if still waiting for its voice, come first)
        List<JSONObject> history = store.chat();
        store.addChat("user", shown, photo != null && !Brain.isPdf(photo) && !seeMe);
        addMessage("user", seeMe ? shown + "  👁" : shown, System.currentTimeMillis(), thumb);
        thinkingView = addMessage("assistant", "ఆలోచిస్తున్నాను…", System.currentTimeMillis(), null);
        thinkingView.setTextColor(Ui.MUTED);
        thinkingWrap = (View) thinkingView.getParent();

        lastWasVoice = byVoice;
        busy = true;
        talking(true);
        WakeService.pause(this);
        keepScreenOn();
        setOrb(OrbView.THINKING);
        status.setText("ఆలోచిస్తున్నాను…");
        refreshAction();

        cutInflight(); // (a new question over one still on its way: that request is cut)
        final int gen = ++generation;
        final Http.Cancel cut = new Http.Cancel();
        inflight = cut;
        if (prefs.voiceReplies()) {
            NaturalVoice.warm(this, prefs); // ⚡ G: the voice's line opens while the brain thinks
            if (byVoice) Filler.prepare(this, prefs); // ⚡ F: "ఒక్క క్షణం" made once, ready for a phone job
        }
        final boolean[] fillerSaid = {false};
        final String[] early = {null}; // ⚡ B: the first sentence spoken while the brain still wrote the rest
        Brain.Status progress = new Brain.Status() {
            @Override public void update(String s) {
                main.post(() -> {
                    if (gen != generation) return;
                    status.setText(s);
                    if (thinkingView != null && early[0] == null) thinkingView.setText(s);
                });
            }
            // ⚡ B: the answer's first sentence is spoken at once; its rest follows when written (onReply)
            @Override public boolean wantsEarly() { return prefs.voiceReplies() && !paused && home == null && live == null && voice.canSpeakEarly(); }
            @Override public boolean early(String first) {
                if (gen != generation || paused || home != null || live != null) return false;
                main.post(() -> {
                    if (gen != generation || !busy || paused || home != null || live != null || early[0] != null) return;
                    Filler.stop();
                    if (!voice.speakFirst(first, prefs.speechRate())) return;
                    early[0] = first;
                    if (car != null) car.say(first);
                    if (thinkingView != null) { thinkingView.setText(first + " …"); thinkingView.setTextColor(Ui.TEXT); }
                    setOrb(OrbView.SPEAKING);
                    refreshAction();
                });
                return true;
            }
            // The red stop button (or leaving the screen) bumps generation: stop before the next round/tool.
            @Override public boolean cancelled() { return gen != generation; }
            // ⚡ F: a phone job inside a spoken answer: "ఒక్క క్షణం, చూస్తున్నాను" (once, and only if it isn't over at once)
            @Override public void toolRound(String tool) {
                if (!byVoice || !Filler.before(tool)) return;
                main.post(() -> {
                    if (gen != generation || fillerSaid[0] || !prefs.speedF() || !prefs.voiceReplies() || live != null) return;
                    fillerSaid[0] = true;
                    main.postDelayed(() -> {
                        if (gen == generation && busy && live == null && !voice.speaking && !voice.listening) Filler.play(MainActivity.this, prefs);
                    }, 500);
                });
            }
        };
        final boolean sentMe = seeMe;
        worker.submit(() -> { Http.CANCEL.set(cut); try {
            String reply = null, error = null;
            try {
                try {
                    reply = brain.ask(history, ask, photo, progress);
                } catch (Http.ApiError e) {
                    if (!sentMe || e.status != 400) throw e;
                    reply = brain.ask(history, askPlain, null, progress); // this model takes no pictures: the question alone
                }
            } catch (java.util.concurrent.CancellationException e) {
                return; // stopped by Anil: no error bubble
            } catch (Http.ApiError e) {
                error = describe(e);
            } catch (UnknownHostException e) {
                error = "ఇంటర్నెట్ కనెక్షన్ లేదు. నెట్ ఆన్ చేసి మళ్లీ అడగండి.";
            } catch (java.net.SocketTimeoutException e) {
                error = "సమాధానం రావడానికి చాలా ఆలస్యం అయింది. మళ్లీ అడగండి.";
            } catch (Exception e) {
                error = "ఏదో తప్పు జరిగింది: " + e.getMessage();
            }
            final String r = reply, err = error;
            final String from = error == null ? Brain.answeredBy() : ""; // 🔓 the free brain's model, shown on its bubble (never said)
            main.post(() -> { if (gen == generation) badgeNext = from.isEmpty() ? null : from; onReply(gen, r, err, early[0]); });
        } finally { Http.CANCEL.remove(); } }); // (the worker thread is shared: the handle never outlives this question)
    }

    private void onReply(int gen, String reply, String error, String early) {
        if (gen != generation) return; // Anil stopped this one
        busy = false;
        refreshBrainPill(); // (🔓 a spoken switch, or the free brain's 30 minutes starting again)
        if (error == null && (reply == null || reply.trim().isEmpty())) error = Brain.EMPTY; // (never a silent, stuck turn)
        showHeldReply();
        // ⚡ E: the words wait for the voice (they come on the screen together; 2.5 s at most); ⚡ B: the voice already began
        boolean hold = early == null && error == null && prefs.speedE() && prefs.voiceReplies() && !paused && home == null;
        if (!hold) removeThinking();
        if (error != null) {
            TextView t = addMessage("assistant", error, System.currentTimeMillis(), null);
            t.setTextColor(Ui.RED);
            if (home != null) home.say(error);
            if (car != null) car.say(error.replaceAll("\\n\\(.*$", "")); // (the car: the Telugu line, not the technical part)
            if (early != null && voice.finishOpen(null)) return; // ⚡ B: "the rest didn't come" after the first sentence; the turn ends with it
            finishTurn();
            return;
        }
        store.addChat("assistant", reply, false);
        lastReplyAsks = asksBack(reply);
        if (hold) {
            heldReply = reply;
            main.postDelayed(showHeld, 2500);
        } else {
            addMessage("assistant", reply, System.currentTimeMillis(), null);
        }
        if (face != null) face.setFeeling(prefs.emotions() ? Emotion.forText(reply) : Emotion.CALM);
        if (home != null) { home.setFeeling(prefs.emotions() ? Emotion.forText(reply) : Emotion.CALM); home.say(reply); }
        if (car != null) car.setFeeling(prefs.emotions() ? Emotion.forText(reply) : Emotion.CALM);
        if (car != null) car.say(reply);
        if (car != null && car.gameOn()) homeAskListen = true; // 🎲 a game on: Jarvis listens after each turn (a quiz ends with its "D) …", not a "?")
        if (early != null) { // ⚡ B: the rest after the first sentence, in the same voice
            if (voice.finishOpen(reply)) { if (!voice.isPaused()) setOrb(OrbView.SPEAKING); refreshAction(); }
            else finishTurn(); // (that speech was stopped meanwhile: the words are on the screen)
            return;
        }
        if (prefs.voiceReplies() && !paused) {
            voice.speak(reply, prefs.speechRate());
            setOrb(OrbView.SPEAKING);
            refreshAction();
        } else if (prefs.voiceReplies()) {
            voice.speak(reply, prefs.speechRate()); // keeps talking if another app was opened
            lastWasVoice = false;
        } else {
            finishTurn();
        }
    }

    private String describe(Http.ApiError e) {
        String m = String.valueOf(e.getMessage());
        String low = m.toLowerCase(Locale.ROOT);
        String te = Models.explain(prefs, e); // limits / balance / no model chosen, for the company it came from
        if (te != null) { /* said */ }
        else if (e.status == 401 || e.status == 403) te = "API key పనిచేయడం లేదు. సెట్టింగ్స్‌లో key సరిగ్గా పెట్టారో చెక్ చేయండి.";
        else if (e.status == 429) te = "చాలా ఎక్కువ ప్రశ్నలు ఒకేసారి. కొంచెం ఆగి అడగండి.";
        else if ((e.status == 400 || e.status == 404) && low.contains("model"))
            te = "మోడల్ పేరు \"" + prefs.model() + "\" పనిచేయలేదు. సెట్టింగ్స్‌లో 'అన్ని మోడల్స్ చూపించు' నొక్కి వేరే మోడల్ ఎంచుకోండి.";
        else if (e.status >= 500) te = "సర్వర్ బిజీగా ఉంది. కాసేపటి తర్వాత మళ్లీ అడగండి.";
        else if (e.status == 0) te = "సమాధానం రాలేదు. మళ్లీ అడగండి.";
        else te = "పొరపాటు జరిగింది (" + e.status + ").";
        return te + "\n(" + (m.length() > 180 ? m.substring(0, 180) : m) + ")";
    }

    private void finishTurn() {
        liveAfterSpeak = false; // (a stopped confirmation must not start Live with some later answer)
        if (busy || live != null) return;
        Filler.stop(); // (the turn is over, e.g. an error after a phone job: the wake mic may open now)
        Tools.takeInterpreter(); // an interpreter request that was never started must not start later
        setIdle();
        if (SheetActivity.talkingNow()) return; // the panel came over this screen and is talking: its talk, its mic
        talking(false);
        if (prefs.wakeReady()) WakeService.resume(this);
        if (home != null && !homeQueue.isEmpty()) main.postDelayed(this::homeDrain, 400);
        else if (home != null && gameLine != null) main.postDelayed(this::gameDrain, 250);
    }

    /** While Anil and Jarvis are talking the screen must not go dark. */
    private final Runnable letScreenSleep = () -> {
        if (home != null && home.keepOn()) return; // the home Jarvis's screen stays on in the day
        if (car != null) return; // the car's screen stays on while the car is on (the box is off with it)
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    };

    private void keepScreenOn() {
        main.removeCallbacks(letScreenSleep);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    /** After the talk ends, let the screen turn off on its own a little later. */
    private void screenMaySleepSoon() {
        main.removeCallbacks(letScreenSleep);
        main.postDelayed(letScreenSleep, 20000);
    }

    /** Shows / hides Jarvis's face and starts / stops the front camera, as the settings and the screen allow. */
    private void updateFace() {
        if (face == null || faceBox == null || cameraBox == null || isFinishing()) return;
        boolean place = FaceSight.faceOn(this) && tab == 0 && cameraBox.getVisibility() != View.VISIBLE;
        if (place && hudDash != null && !getPreferences(MODE_PRIVATE).getBoolean("face_dash_folded", false)) {
            hudDash.collapse(); // once, to make room for the face (a tap on the status line opens the tiles again)
            getPreferences(MODE_PRIVATE).edit().putBoolean("face_dash_folded", true).apply();
        }
        int room = faceRoom();
        if (room >= 0) faceRoom = room;
        int h = faceRoom < 0 ? dp(FaceSight.big(this) ? 230 : 160) : faceRoom;
        faceBox.setVisibility(place && !keyboardUp && h > 0 ? View.VISIBLE : View.GONE);
        face.setStyle(FaceSight.holo(this));
        boolean newJarvis = FaceSight.bodyFace(this) && phoneBody != null;
        face.twin = newJarvis ? phoneBody : null;
        face.setVisibility(newJarvis ? View.INVISIBLE : View.VISIBLE);
        if (phoneBody != null) {
            phoneBody.setVisibility(newJarvis ? View.VISIBLE : View.GONE);
            phoneBody.rig.setLook(prefs.bodyLook());
            phoneBody.rig.setSkin(prefs.bodySkin());
        }
        ViewGroup.LayoutParams lp = faceBox.getLayoutParams();
        if (lp != null && h > 0 && lp.height != h) { lp.height = h; faceBox.setLayoutParams(lp); }
        if (home != null) { updateHomeEyes(); return; } // (the home tablet: its own rules for the camera)
        FaceSight.homeEyes = false; // (a device taken out of home mode: the phone's camera rules again)
        if (place && visible && !FaceSight.asked(this) && !askingFace) askFaceCamera();
        // the eyes keep watching while he types (only the drawing makes room for the keyboard)
        boolean eyes = place && visible && FaceSight.camOn(this) && FaceSight.allowed(this) && !sightPaused && !Guard.running(this)
                && (lookUi == null || keyboardUp || faceBox.getVisibility() == View.VISIBLE); // (a look with no room for the face: no camera either)
        if (eyes) sight.start(); else sight.stop();
        faceNote.setText(sight.isOn() ? "👁" : sightPaused && place && FaceSight.camOn(this) ? "💤" : "");
        if (!sight.isOn()) face.look(false, 0, 0, 0);
    }

    private long homeEyesStopAt;

    /** The home tablet's camera: in the day while the screen is on (Anil's choice: no question); off at night. */
    private void updateHomeEyes() {
        if (sight == null || home == null || isFinishing()) return;
        FaceSight.homeEyes = true;
        if (sightPaused && System.currentTimeMillis() - homeEyesStopAt > 10 * 60_000L) sightPaused = false; // (try again now and then)
        android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
        boolean screen = pm == null || pm.isInteractive();
        boolean eyes = visible && screen && HomeEyes.camOn(this) && FaceSight.allowed(this) && !HomeCare.night() && !Guard.running(this) && !sightPaused;
        if (eyes) sight.start(); else sight.stop();
        if (!sight.isOn()) home.look(false, 0, 0);
    }

    /** HomeCare: look at the camera's rules again (each minute: day / night). */
    static void homeEyesCheck() {
        MainActivity a = homeNow;
        if (a != null && a.home != null) a.main.post(() -> { if (!a.isFinishing()) a.updateHomeEyes(); });
    }

    /** HomeEyes: the character's face for a feeling now ("caring"). */
    static void homeMood(String feeling) {
        MainActivity a = homeNow;
        if (a != null && a.home != null) a.main.post(() -> a.home.setFeeling(feeling));
    }

    /** HomeEyes: someone is up at night: the screen on, softly bright for two minutes. */
    static void homeNightLamp() {
        MainActivity a = homeNow;
        if (a == null || a.home == null) return;
        a.main.post(() -> {
            if (a.isFinishing()) return;
            a.wakeScreen();
            a.home.nightLamp(120_000L);
        });
    }

    /** The face's height that leaves the chat at least ~190dp (px): 0 when there is no room, -1 before the first layout. */
    private int faceRoom() {
        if (faceBox == null || stageView == null || keyboardUp) return -1;
        View root = (View) faceBox.getParent();
        int rootH = root == null ? 0 : root.getHeight();
        if (rootH <= 0 || stageView.getHeight() <= 0 && faceBox.getVisibility() != View.VISIBLE) return -1;
        int margin = ((LinearLayout.LayoutParams) faceBox.getLayoutParams()).topMargin;
        int faceNow = faceBox.getVisibility() == View.VISIBLE ? faceBox.getHeight() + margin : 0;
        int others = rootH - stageView.getHeight() - faceNow; // header, tabs, status tiles, dock
        int h = Math.min(dp(FaceSight.big(this) ? 230 : 160), rootH - others - dp(190) - margin);
        return h < dp(120) ? 0 : h;
    }

    /** Once: may Jarvis look at him through the front camera, and send his picture with questions? */
    private void askFaceCamera() {
        askingFace = true;
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Jarvis మిమ్మల్ని చూడాలా?")
                .setMessage("ముందు కెమెరాతో Jarvis మిమ్మల్ని చూస్తాడు: ముఖం మీ వైపు చూస్తుంది, మీరు నవ్వితే నవ్వుతుంది, మీరు పరిచయం చేసినవాళ్లను పేరుతో గుర్తుపడతాడు. "
                        + "Jarvis స్క్రీన్ తెరిచి ఉన్నప్పుడే (ముఖం పక్కన 👁); ఏదీ రికార్డ్ / సేవ్ అవ్వదు.\n\n"
                        + "'ఫోటోతో' అంటే: మీ ముఖం కనిపిస్తున్నప్పుడు అడిగే ప్రశ్నతో ఒక చిన్న ఫోటో మీరు ఎంచుకున్న AI కి వెళ్తుంది, మిమ్మల్ని చూసి మాట్లాడతాడు (API ఖర్చు కొంచెం పెరుగుతుంది).\n\n"
                        + "సెట్టింగ్స్ → Jarvis ముఖంలో ఎప్పుడైనా మార్చొచ్చు.")
                .setPositiveButton("చూడు + ఫోటోతో", (d, w) -> answerFace(true, true))
                .setNeutralButton("చూడు మాత్రమే", (d, w) -> answerFace(true, false))
                .setNegativeButton("కెమెరా వద్దు", (d, w) -> answerFace(false, false))
                .setOnDismissListener(d -> askingFace = false)
                .show();
    }

    private void answerFace(boolean cam, boolean seeMe) {
        getSharedPreferences("jarvis", MODE_PRIVATE).edit().putBoolean("face_asked", true).putBoolean("face_cam", cam).putBoolean("face_seeme", seeMe).apply();
        if (cam && !FaceSight.allowed(this)) requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_FACE_CAM);
    }

    private final FaceSight.Listener sightListener = new FaceSight.Listener() {
        @Override public void onSight(boolean present, float x, float y, float smile) {
            if (face != null) face.look(present, x, y, smile);
            if (home != null) home.look(present, x, y);
        }

        @Override public void onKnown(String name, boolean owner) { greetPerson(name, owner); }

        // ---- the home tablet: smile back, wink back, wave back, people it doesn't know
        @Override public void onFaceDetail(float smile, float leftOpen, float rightOpen, float yaw, boolean frontal) {
            if (home == null) return;
            String m = HomeEyes.face(smile, leftOpen, rightOpen, yaw, frontal, android.os.SystemClock.elapsedRealtime());
            if (m != null && !voice.speaking) home.body.rig.show(m, "wink".equals(m) ? 1300 : 2600);
        }

        private int waves;

        @Override public void onWave() {
            long now = android.os.SystemClock.elapsedRealtime();
            if (home == null || !HomeEyes.wave(now)) return;
            if ((++waves & 1) == 0) home.body.rig.highFive(); // (every other wave: a high-five back)
            else { home.body.rig.gesture("wave", 2400); home.body.rig.show("happy", 2400); }
            if (busy || live != null || voice.speaking || voice.listening || !HomeEyes.sayHi(now)) return;
            String names = FaceSight.whoNow(), name = "";
            if (!names.isEmpty() && !names.startsWith("someone") && Character.isLetter(names.charAt(0))) name = names.split("[,;]")[0].trim();
            if (name.matches(".*\\d.*")) name = ""; // ("1 person he has not introduced")
            homeSpeak("హాయ్" + (name.isEmpty() ? "" : " " + name) + "! 👋", "happy", false, 0);
        }

        @Override public void onStranger(byte[] jpeg) {
            if (home != null) HomeEyes.stranger(getApplicationContext(), jpeg, System.currentTimeMillis());
        }

        @Override public void onSightStopped(String why, boolean idle) {
            if (home != null) homeEyesStopAt = System.currentTimeMillis();
            sightPaused = true;
            if (face != null) face.look(false, 0, 0, 0);
            if (home != null) home.look(false, 0, 0);
            if (faceNote != null) faceNote.setText(idle ? "💤" : "");
            if (!idle && visible && why != null && sightErrorsShown.add(why)) Toast.makeText(MainActivity.this, why, Toast.LENGTH_LONG).show();
        }
    };

    /** Someone he introduced came into view: a smile, and a hello now and then (not more than once in 3 hours). */
    private void greetPerson(String name, boolean owner) {
        if (home != null) home.greet();
        if (face == null) return;
        face.greet();
        android.content.SharedPreferences gp = getSharedPreferences("jarvis_people", MODE_PRIVATE);
        String key = "greeted_" + name.toLowerCase(Locale.ROOT);
        long now = System.currentTimeMillis();
        if (now - gp.getLong(key, 0) < 3 * 3600_000L) return;
        if (busy || live != null || voice.speaking || voice.listening || !visible) return;
        gp.edit().putLong(key, now).apply();
        if (owner) { status.setText("హాయ్ " + name + " 👋"); return; }
        if (!FaceSight.greetOn(this) || !prefs.voiceReplies()) { status.setText("👋 " + name + " వచ్చారు"); return; }
        face.setFeeling("happy");
        feelingNext = "happy";
        voice.speak("హాయ్ " + name + "! బాగున్నారా?", prefs.speechRate());
    }

    /** What Jarvis is doing, on the hologram core and on his face. */
    private void setOrb(int s) {
        orb.setState(s);
        if (lookUi != null) lookUi.state(s);
        if (face != null) face.setState(s);
        if (car != null) car.setState(s);
        if (home != null) {
            home.setState(s);
            main.removeCallbacks(tvBackLater);
            if (s == OrbView.LISTENING || s == OrbView.SPEAKING || s == OrbView.THINKING) HomeCare.tvQuiet(this); // (the hall: TV quieter)
            else main.postDelayed(tvBackLater, 12_000L);
        }
    }

    private void setIdle() {
        screenMaySleepSoon();
        setOrb(prefs.hasBrain() ? OrbView.IDLE : OrbView.OFFLINE);
        status.setText(prefs.hasBrain() ? "సిద్ధంగా ఉన్నాను, " + prefs.name() : "మెదడు ఆఫ్‌లైన్: API key కావాలి");
        input.setHint("Jarvis ని అడగండి");
        refreshAction();
    }

    private void beep() {
        if (!prefs.sfx()) return; // "సౌండ్ ఎఫెక్ట్" off: no sound when he calls
        try {
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_MUSIC, 70);
            tg.startTone(ToneGenerator.TONE_PROP_BEEP, 150);
            main.postDelayed(tg::release, 400);
        } catch (Exception ignored) {}
    }

    // ================================================================ photos

    /** The ➕ menu, like ChatGPT's: camera, photos, files, and the live camera. */
    private void pickPhoto() {
        android.app.Dialog d = new android.app.Dialog(this);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.round(this, 0xF5121A33, 0x33FFFFFF, 24));
        card.setPadding(dp(8), dp(10), dp(8), dp(10));
        attachItem(card, d, IconView.SCAN, Ui.C_CYAN, "Jarvis కెమెరా", "చూపించి ఏదైనా అడగండి, 3D స్కాన్", () -> JarvisCamera.open(this, null, null));
        attachItem(card, d, IconView.CAMERA, Ui.C_BLUE, "Camera", "కెమెరాతో ఫోటో తీయండి", this::openCamera);
        attachItem(card, d, IconView.IMAGE, Ui.C_PINK, "Photos", "గ్యాలరీ నుంచి ఫోటో", this::openGallery);
        attachItem(card, d, IconView.CLIP, Ui.C_AMBER, "Files", "PDF, టెక్స్ట్, కోడ్ ఫైల్స్", this::openFiles);
        attachItem(card, d, IconView.SCAN, Ui.C_VIOLET, "Scan → PDF", "కాగితాలు స్కాన్ చేసి ఒక PDF", () -> Scanner.start(this));
        attachItem(card, d, IconView.VIDEO, Ui.C_GREEN, "Live కెమెరా", "Jarvis చూస్తూ మాట్లాడతాడు", this::toggleCamera);
        d.setContentView(card);
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
            w.setLayout(dp(280), android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            android.view.WindowManager.LayoutParams lp = w.getAttributes();
            lp.gravity = Gravity.BOTTOM | Gravity.START;
            lp.x = dp(12);
            lp.y = dp(78); // just above the message box
            lp.dimAmount = 0.45f;
            w.setAttributes(lp);
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        d.show();
    }

    private void attachItem(LinearLayout card, android.app.Dialog d, int icon, int color, String title, String sub, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(7), dp(8), dp(7));
        row.setBackground(Ui.ripple(this, 16));
        FrameLayout circle = new FrameLayout(this);
        circle.setBackground(Ui.round(this, (color & 0x00FFFFFF) | 0x33000000, 0, 22));
        circle.addView(new IconView(this, icon, color), new FrameLayout.LayoutParams(-1, -1));
        row.addView(circle, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(14), 0, 0, 0);
        texts.addView(Ui.text(this, title, 16.5f, Ui.TEXT));
        texts.addView(Ui.text(this, sub, 12.5f, Ui.MUTED));
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        row.setOnClickListener(v -> { d.dismiss(); action.run(); });
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private void openFiles() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/pdf", "text/*", "image/*", "application/json",
                        "application/xml", "application/javascript", "application/x-python"});
        try {
            startActivityForResult(i, REQ_FILE);
        } catch (Exception e) {
            Toast.makeText(this, "ఫైల్స్ తెరవలేకపోయాను", Toast.LENGTH_SHORT).show();
        }
    }

    private static final String[] TEXT_EXT = {".txt", ".md", ".csv", ".json", ".xml", ".html", ".htm", ".py", ".java", ".kt",
            ".js", ".ts", ".css", ".c", ".cpp", ".h", ".sql", ".yaml", ".yml", ".log", ".ini", ".sh", ".gradle", ".srt"};

    /** A picked file: photos go the photo way, a PDF goes to the AI as a document, a text/code file as text. */
    private void attachFile(Uri uri) {
        worker.submit(() -> {
            String name = "file", mime = null;
            long size = -1;
            try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    int ni = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                    int si = c.getColumnIndex(android.provider.OpenableColumns.SIZE);
                    if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni);
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si);
                }
            } catch (Exception ignored) {}
            try { mime = getContentResolver().getType(uri); } catch (Exception ignored) {}
            String low = name.toLowerCase(Locale.ROOT);
            boolean text = mime != null && (mime.startsWith("text/") || mime.contains("json") || mime.contains("xml") || mime.contains("javascript"));
            for (String ext : TEXT_EXT) if (low.endsWith(ext)) text = true;
            final String fname = name;
            try {
                if (mime != null && mime.startsWith("image/")) {
                    main.post(() -> attachImage(uri));
                } else if ("application/pdf".equals(mime) || low.endsWith(".pdf")) {
                    if (size > 10L * 1024 * 1024) { main.post(() -> { autoPrompt = null; autoLabel = null; }); toast("PDF 10 MB కంటే పెద్దది. చిన్న ఫైల్ ఎంచుకోండి."); return; }
                    byte[] bytes = readAll(uri, 10 * 1024 * 1024 + 1);
                    if (bytes.length > 10 * 1024 * 1024) { main.post(() -> { autoPrompt = null; autoLabel = null; }); toast("PDF 10 MB కంటే పెద్దది. చిన్న ఫైల్ ఎంచుకోండి."); return; }
                    String b64 = Base64.encodeToString(bytes, Base64.NO_WRAP);
                    main.post(() -> showFileAttached(Brain.PDF + b64 + "|" + fname, null, fname));
                } else if (text) {
                    byte[] bytes = readAll(uri, 400 * 1024);
                    String content = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
                    if (content.length() > 60000) content = content.substring(0, 60000) + "\n… (ఫైల్ ఇంకా ఉంది, మొదటి భాగం మాత్రమే)";
                    final String body = content;
                    main.post(() -> showFileAttached(null, body, fname));
                } else {
                    main.post(() -> { autoPrompt = null; autoLabel = null; });
                    toast("ఈ రకం ఫైల్ ఇంకా చదవలేను. PDF, టెక్స్ట్/కోడ్ ఫైల్స్, ఫోటోలు మాత్రమే.");
                }
            } catch (Exception e) {
                main.post(() -> { autoPrompt = null; autoLabel = null; });
                toast("ఫైల్ తెరవలేకపోయాను");
            }
        });
    }

    /** A scan became a PDF: share it, open it, or ask Jarvis about it. */
    private void scanDone(String name, byte[] pdf, int pages, Uri saved, String where) {
        if (isFinishing()) return;
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("PDF సిద్ధం ✓ (" + pages + " పేజీ" + (pages == 1 ? "" : "లు") + ")")
                .setMessage(where + "\n\nWhatsApp లో పంపాలంటే 'షేర్', Jarvis కి అందులో ఏముందో అడగాలంటే 'Jarvis ని అడుగు'.")
                .setPositiveButton("షేర్", (dl, w) -> {
                    try {
                        startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("application/pdf")
                                .putExtra(Intent.EXTRA_STREAM, saved).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "PDF షేర్ చేయండి"));
                    } catch (Exception ignored) {}
                })
                .setNeutralButton("తెరువు", (dl, w) -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(saved, "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                    } catch (Exception e) { Toast.makeText(this, "PDF చూసే యాప్ లేదు", Toast.LENGTH_SHORT).show(); }
                })
                .setNegativeButton("Jarvis ని అడుగు", (dl, w) -> {
                    if (pdf.length > 10 * 1024 * 1024) { Toast.makeText(this, "PDF 10 MB కంటే పెద్దది", Toast.LENGTH_LONG).show(); return; }
                    showFileAttached(Brain.PDF + Base64.encodeToString(pdf, Base64.NO_WRAP) + "|" + name, null, name);
                })
                .show();
    }

    private void toast(String s) { main.post(() -> Toast.makeText(this, s, Toast.LENGTH_LONG).show()); }

    private byte[] readAll(Uri uri, int max) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IllegalStateException("no stream");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0 && out.size() < max) out.write(buf, 0, Math.min(n, max - out.size()));
            return out.toByteArray();
        }
    }

    private void showFileAttached(String pdf, String text, String name) {
        clearAttachment();
        pendingPhoto = pdf;
        pendingFileText = text;
        pendingFileName = name;
        attachThumb.setVisibility(View.GONE);
        attachText.setText((pdf != null ? "📄 " : "📝 ") + name);
        attachRow.setVisibility(View.VISIBLE);
        input.setHint("ఫైల్ గురించి ఏం అడగాలి? (ఖాళీగా పంపితే సారాంశం)");
        showTab(0);
        refreshAction();
        String p = takeAuto(), label = autoLabel; // a text file is not what the chip asked for: it waits for his own question
        autoLabel = null;
        if (p != null && pdf != null) send(p, label != null ? label : "📄 " + name, false); // the report chip with a PDF: straight away
    }

    /** 🧾 A bill photo (camera or gallery) goes straight into his expenses. */
    private void billPhoto() {
        if (busy) return;
        if (live != null) { liveScreen.show(); return; }
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("🧾 బిల్లు ఫోటో")
                .setItems(new String[]{"📷 ఇప్పుడు ఫోటో తీయి", "🖼️ గ్యాలరీ నుంచి ఎంచుకో"}, (d, w) -> {
                    autoPrompt = BILL_PROMPT;
                    autoLabel = null;
                    autoAt = System.currentTimeMillis();
                    if (w == 0) openCamera(); else openGallery();
                })
                .setNegativeButton("వద్దు", null)
                .show();
    }

    /** A photo (camera or gallery) that goes to Jarvis with this request. */
    private void photoFor(String title, String prompt) {
        if (busy) return;
        if (live != null) { liveScreen.show(); return; }
        boolean report = REPORT_PROMPT.equals(prompt); // a lab report often comes as a PDF on WhatsApp
        String[] items = report ? new String[]{"📷 ఇప్పుడు ఫోటో తీయి", "🖼️ గ్యాలరీ నుంచి ఎంచుకో", "📄 PDF ఫైల్ ఎంచుకో"}
                : new String[]{"📷 ఇప్పుడు ఫోటో తీయి", "🖼️ గ్యాలరీ నుంచి ఎంచుకో"};
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(title)
                .setItems(items, (d, w) -> {
                    autoPrompt = prompt;
                    autoLabel = title;
                    autoAt = System.currentTimeMillis();
                    if (w == 0) openCamera(); else if (w == 1) openGallery(); else openFiles();
                })
                .setNegativeButton("వద్దు", null)
                .show();
    }

    private void openCamera() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_PHOTO_CAM);
            return;
        }
        File f = PhotoProvider.file(this);
        if (f.exists()) f.delete();
        Uri out = PhotoProvider.uri();
        Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        i.putExtra(MediaStore.EXTRA_OUTPUT, out);
        i.setClipData(ClipData.newRawUri("photo", out));
        i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_CAMERA);
        } catch (Exception e) {
            Toast.makeText(this, "కెమెరా యాప్ తెరవలేకపోయాను. గ్యాలరీ నుంచి ఎంచుకోండి.", Toast.LENGTH_LONG).show();
        }
    }

    private void openGallery() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(i, "ఫోటో ఎంచుకోండి"), REQ_GALLERY);
        } catch (Exception e) {
            Toast.makeText(this, "గ్యాలరీ తెరవలేకపోయాను", Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (result != RESULT_OK) {
            if (req == REQ_CAMERA || req == REQ_GALLERY || req == REQ_FILE) { autoPrompt = null; autoLabel = null; } // the photo / file was cancelled
            return;
        }
        final Uri uri;
        if (req == REQ_FILE && data != null && data.getData() != null) { attachFile(data.getData()); return; }
        if ((req == Scanner.REQ_SCAN || req == Scanner.REQ_PICK) && data != null) { Scanner.onResult(this, req, data, this::scanDone); return; }
        if (req == REQ_CAMERA) uri = PhotoProvider.uri();
        else if (req == REQ_GALLERY && data != null && data.getData() != null) uri = data.getData();
        else return;
        attachImage(uri);
    }

    private void attachImage(Uri uri) {
        worker.submit(() -> {
            try {
                Bitmap bmp = loadScaled(uri, 1280);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.JPEG, 85, out);
                String b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
                Bitmap thumb = Bitmap.createScaledBitmap(bmp, Math.max(1, bmp.getWidth() * 360 / Math.max(bmp.getWidth(), bmp.getHeight())),
                        Math.max(1, bmp.getHeight() * 360 / Math.max(bmp.getWidth(), bmp.getHeight())), true);
                main.post(() -> {
                    if (WARRANTY_PROMPT.equals(autoPrompt)) { // 🧾 B6 (11 Nov, his "ఫోన్‌లోనే"): the warranty bill is read here, never sent to the AI
                        takeAuto();
                        autoLabel = null;
                        warrantyOnPhone(uri, b64);
                        return;
                    }
                    if (MEET_PROMPT.equals(autoPrompt)) { // 👤 B: a face from a photo, learned on the phone (never sent to the AI)
                        takeAuto();
                        autoLabel = null;
                        final String nm = meetName;
                        FaceLearn.choose(this, uri, nm, meetOwner, r -> localSay("👤 ఫోటో నుంచి " + nm + " ని పరిచయం", FaceLearn.say(r, nm)));
                        return;
                    }
                    if (BILL_PROMPT.equals(autoPrompt)) { // 🧾 "బిల్లు → ఖర్చు" (11 Nov, his "C మాత్రమే చేయి"): read here too, never sent to the AI
                        takeAuto();
                        autoLabel = null;
                        expenseOnPhone(uri);
                        return;
                    }
                    clearAttachment();
                    pendingPhoto = b64;
                    pendingThumb = thumb;
                    attachThumb.setVisibility(View.VISIBLE);
                    attachText.setText("  ఫోటో జత చేశారు");
                    attachThumb.setImageBitmap(thumb);
                    attachRow.setVisibility(View.VISIBLE);
                    input.setHint("ఫోటో గురించి ఏం అడగాలి? (ఖాళీగా పంపితే వివరిస్తాను)");
                    showTab(0);
                    refreshAction();
                    String p = takeAuto(), label = autoLabel;
                    autoLabel = null;
                    if (p != null) // the 🧾 bill chip (and the other photo chips): send it straight away
                        send(p, label != null ? label : "🧾 ఈ బిల్లు నా ఖర్చుల్లో చేర్చు", false);
                });
            } catch (Exception e) {
                main.post(() -> { autoPrompt = null; autoLabel = null; Toast.makeText(this, "ఫోటో తెరవలేకపోయాను", Toast.LENGTH_SHORT).show(); });
            }
        });
    }

    /**
     * 🧾 B6: "బిల్ ఫోటో → వారంటీ" read on the phone (his choice, 11 Nov: nothing goes to the AI): the bought date, the warranty
     * months, the service numbers and a guess at the shop, shown in a small form where he names the thing and saves.
     */
    private void warrantyOnPhone(Uri uri, String b64) {
        Toast.makeText(this, "🧾 బిల్లు ఫోన్‌లోనే చదువుతున్నాను…", Toast.LENGTH_SHORT).show();
        worker.submit(() -> {
            BillText.Found f = null;
            try {
                Bitmap big = loadScaled(uri, 1600); // (upright, as the camera meant it)
                f = BillText.read(big);
                big.recycle();
            } catch (Throwable ignored) {}
            final BillText.Found got = f;
            main.post(() -> warrantyForm(b64, got));
        });
    }

    private void warrantyForm(String b64, BillText.Found f) {
        if (isFinishing() || isDestroyed()) return;
        int p = Ui.dp(this, 20);
        android.content.Context dc = new android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert); // (the dialog's own colours)
        LinearLayout box = new LinearLayout(dc);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(p, Ui.dp(this, 8), p, 0);
        java.time.format.DateTimeFormatter dmy = java.time.format.DateTimeFormatter.ofPattern("dd-MM-yyyy");
        StringBuilder sum = new StringBuilder(f == null ? "బిల్లులో రాత చదవలేకపోయాను (ఫోటో మసకగా ఉందేమో). వివరాలు మీరే రాయండి.\n"
                : "ఫోన్‌లోనే చదివాను, ఫోటో ఎక్కడికీ పంపలేదు:\n");
        if (f != null) {
            sum.append("📅 కొన్న తేదీ: ").append(f.date == null ? "దొరకలేదు" : dmy.format(f.date)).append("\n");
            sum.append("🛡️ వారంటీ: ").append(f.months > 0 ? f.months + " నెలలు" : "బిల్లులో లేదు").append("\n");
            sum.append("📞 సర్వీస్ నంబర్: ").append(f.service.isEmpty() ? "దొరకలేదు" : String.join(", ", f.service)).append("\n");
        }
        TextView head = new TextView(dc);
        head.setText(sum.toString().trim());
        head.setTextSize(14.5f);
        head.setPadding(0, 0, 0, Ui.dp(this, 8));
        box.addView(head);
        EditText item = formField(dc, box, "వస్తువు (ఉదా: Samsung TV, ఫ్యాన్)", "", InputType.TYPE_CLASS_TEXT);
        EditText date = formField(dc, box, "కొన్న తేదీ (ఉదా: 12-03-2025)", f != null && f.date != null ? dmy.format(f.date) : "", InputType.TYPE_CLASS_DATETIME);
        EditText months = formField(dc, box, "వారంటీ ఎన్ని నెలలు (ఉదా: 12)", f != null && f.months > 0 ? String.valueOf(f.months) : "", InputType.TYPE_CLASS_NUMBER);
        EditText shop = formField(dc, box, "షాప్ (అవసరం లేకపోతే ఖాళీ)", f != null && f.shop != null ? f.shop : "", InputType.TYPE_CLASS_TEXT);
        android.widget.ScrollView sv = new android.widget.ScrollView(dc);
        sv.addView(box);
        android.app.AlertDialog d = new android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("🧾 బిల్ ఫోటో → వారంటీ")
                .setView(sv)
                .setPositiveButton("సేవ్", null)
                .setNegativeButton("వద్దు", null)
                .create();
        d.setOnShowListener(x -> d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String it = item.getText().toString().trim(), sh = shop.getText().toString().trim();
            java.time.LocalDate b = Debts.parse(date.getText().toString());
            int m;
            try { m = Integer.parseInt(months.getText().toString().trim()); } catch (Exception e) { m = 0; }
            if (it.isEmpty()) { item.setError("వస్తువు పేరు రాయండి"); item.requestFocus(); return; }
            if (b == null || b.isAfter(java.time.LocalDate.now())) { date.setError("తేదీ ఇలా రాయండి: 12-03-2025"); date.requestFocus(); return; }
            if (m < 1 || m > 120) { months.setError("1 నుంచి 120 నెలల లోపు రాయండి"); months.requestFocus(); return; }
            d.dismiss();
            final int mm = m;
            Expiry.billPhoto = b64; // (kept with the warranty in Downloads/Jarvis/bills, as before)
            Expiry.billPhotoAt = System.currentTimeMillis();
            Expiry.billFound = f;
            worker.submit(() -> {
                org.json.JSONObject o = null;
                try { o = Expiry.addWarranty(this, it, b.toString(), mm, null, sh); } catch (Exception ignored) {}
                final org.json.JSONObject saved = o;
                main.post(() -> {
                    if (saved == null) { localSay("🧾 " + it + " బిల్ వారంటీ గుర్తుపెట్టుకో", "క్షమించండి Sir, వారంటీ సేవ్ చేయలేకపోయాను. మళ్ళీ ప్రయత్నించండి."); return; }
                    String until = dmy.format(java.time.LocalDate.parse(saved.optString("date")));
                    boolean svc = saved.optJSONArray("service") != null && saved.optJSONArray("service").length() > 0;
                    localSay("🧾 " + it + " బిల్ వారంటీ గుర్తుపెట్టుకో", "సరే Sir, " + it + " వారంటీ " + until + " వరకు గుర్తుపెట్టుకున్నాను. బిల్లు ఫోటో కూడా దాచాను"
                            + (svc ? ", సర్వీస్ నంబర్ కూడా" : "") + ". అయిపోవడానికి 30 రోజుల ముందు గుర్తుచేస్తాను.");
                });
            });
        }));
        d.show();
    }

    /** 🧾 "బిల్లు → ఖర్చు" read on the phone (his choice, 11 Nov: nothing goes to the AI): total, shop, day and kind, shown to check and save. */
    private void expenseOnPhone(Uri uri) {
        Toast.makeText(this, "🧾 బిల్లు ఫోన్‌లోనే చదువుతున్నాను…", Toast.LENGTH_SHORT).show();
        worker.submit(() -> {
            BillText.Spend f = null;
            try {
                Bitmap big = loadScaled(uri, 1600); // (upright, as the camera meant it)
                f = BillText.readSpend(big);
                big.recycle();
            } catch (Throwable ignored) {}
            final BillText.Spend got = f;
            main.post(() -> expenseForm(got));
        });
    }

    /** The expense kinds Jarvis counts by, with the words he sees. */
    private static final String[][] SPEND_KINDS = {{"groceries", "🛒 కిరాణా"}, {"food", "🍛 భోజనం, హోటల్"}, {"fuel", "⛽ పెట్రోల్ / డీజిల్"},
            {"charging", "🔌 ఛార్జింగ్"}, {"medicine", "💊 మందులు"}, {"bills", "🧾 బిల్లులు (కరెంట్, ఫోన్, గ్యాస్)"}, {"shopping", "🛍️ షాపింగ్"},
            {"travel", "🚌 ప్రయాణం"}, {"car", "🚗 కారు సర్వీస్ / రిపేర్"}, {"other", "📦 ఇతర"}};

    private static int spendKind(String key) {
        for (int i = 0; i < SPEND_KINDS.length; i++) if (SPEND_KINDS[i][0].equals(key)) return i;
        return SPEND_KINDS.length - 1;
    }

    private void expenseForm(BillText.Spend f) {
        if (isFinishing() || isDestroyed()) return;
        int p = Ui.dp(this, 20);
        android.content.Context dc = new android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert); // (the dialog's own colours)
        LinearLayout box = new LinearLayout(dc);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(p, Ui.dp(this, 8), p, 0);
        java.time.format.DateTimeFormatter dmy = java.time.format.DateTimeFormatter.ofPattern("dd-MM-yyyy");
        java.time.LocalDate today = java.time.LocalDate.now();
        boolean got = f != null && (f.total > 0 || f.date != null || f.shop != null);
        TextView head = new TextView(dc);
        head.setText(got ? "ఫోన్‌లోనే చదివాను, ఫోటో ఎక్కడికీ పంపలేదు. సరిగ్గా ఉన్నాయో చూసి సేవ్ నొక్కండి."
                : "బిల్లులో రాత చదవలేకపోయాను (ఫోటో మసకగా ఉందేమో). వివరాలు మీరే రాయండి.");
        head.setTextSize(14.5f);
        head.setPadding(0, 0, 0, Ui.dp(this, 8));
        box.addView(head);
        String amt = f == null || f.total <= 0 ? "" : f.total == Math.rint(f.total) ? String.valueOf((long) f.total) : String.format(Locale.ENGLISH, "%.2f", f.total);
        EditText amount = formField(dc, box, "మొత్తం ₹ (కట్టినది, GST తో)", amt, InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        EditText shop = formField(dc, box, "షాప్ (అవసరం లేకపోతే ఖాళీ)", f != null && f.shop != null ? f.shop : "", InputType.TYPE_CLASS_TEXT);
        java.time.LocalDate d0 = f != null && f.date != null && !f.date.isBefore(today.minusDays(365)) ? f.date : today;
        EditText date = formField(dc, box, "తేదీ (ఉదా: " + dmy.format(today) + ")", dmy.format(d0), InputType.TYPE_CLASS_DATETIME);
        final int[] kind = {spendKind(f == null ? "other" : f.category)};
        TextView kl = new TextView(dc);
        kl.setText("రకం (మార్చడానికి నొక్కండి)");
        kl.setTextSize(13f);
        kl.setPadding(0, Ui.dp(this, 8), 0, 0);
        box.addView(kl);
        Button kb = new Button(dc);
        kb.setAllCaps(false);
        kb.setText(SPEND_KINDS[kind[0]][1] + "  ▾");
        kb.setOnClickListener(v -> {
            String[] names = new String[SPEND_KINDS.length];
            for (int i = 0; i < names.length; i++) names[i] = SPEND_KINDS[i][1];
            new android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle("రకం")
                    .setSingleChoiceItems(names, kind[0], (dd, w) -> { kind[0] = w; kb.setText(SPEND_KINDS[w][1] + "  ▾"); dd.dismiss(); })
                    .show();
        });
        box.addView(kb);
        android.widget.ScrollView sv = new android.widget.ScrollView(dc);
        sv.addView(box);
        android.app.AlertDialog d = new android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("🧾 బిల్లు → ఖర్చు")
                .setView(sv)
                .setPositiveButton("సేవ్", null)
                .setNegativeButton("వద్దు", null)
                .create();
        d.setOnShowListener(x -> d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            double a;
            try { a = Double.parseDouble(amount.getText().toString().replace(",", "").replace("₹", "").trim()); } catch (Exception e) { a = 0; }
            java.time.LocalDate b = Debts.parse(date.getText().toString());
            if (a <= 0 || a > 1_000_000) { amount.setError("బిల్లులో కట్టిన మొత్తం రాయండి"); amount.requestFocus(); return; }
            if (b == null || b.isAfter(today) || b.isBefore(today.minusDays(365))) { date.setError("ఈ సంవత్సరంలోని తేదీ ఇలా రాయండి: " + dmy.format(today)); date.requestFocus(); return; }
            d.dismiss();
            final double money = a;
            final String sh = shop.getText().toString().trim(), cat = SPEND_KINDS[kind[0]][0], label = SPEND_KINDS[kind[0]][1].replaceAll("^\\S+\\s+", "");
            final String what = sh.isEmpty() ? label : label + " - " + sh;
            final long when = b.equals(today) ? System.currentTimeMillis() : b.atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
            final String rupees = "₹" + (money == Math.rint(money) ? String.valueOf((long) money) : String.format(Locale.ENGLISH, "%.2f", money));
            worker.submit(() -> {
                String say;
                try {
                    if (!prefs.homeMode() && Car.covers(this, money, when, cat)) // (a bunk / service bill he already told the car account: not twice)
                        say = "ఈ " + rupees + " ఇప్పటికే కారు లెక్కలో ఉంది Sir, మళ్ళీ రాయలేదు.";
                    else {
                        Money.add(this, money, what, sh, cat, when);
                        long month = today.withDayOfMonth(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
                        say = "సరే Sir, " + rupees + " ఖర్చు రాశాను: " + what + (b.equals(today) ? "" : ", " + dmy.format(b)) + ". ఈ నెల బిల్లుల మొత్తం ₹"
                                + Math.round(Money.totalSince(this, month)) + ".";
                    }
                } catch (Exception e) {
                    say = "క్షమించండి Sir, ఖర్చు రాయలేకపోయాను. మళ్ళీ ప్రయత్నించండి.";
                }
                final String s2 = say;
                main.post(() -> localSay("🧾 " + rupees + " బిల్లు నా ఖర్చుల్లో చేర్చు", s2));
            });
        }));
        d.show();
    }

    private EditText formField(android.content.Context dc, LinearLayout box, String hint, String value, int type) {
        TextView label = new TextView(dc);
        label.setText(hint);
        label.setTextSize(13f);
        label.setPadding(0, Ui.dp(this, 8), 0, 0);
        box.addView(label);
        EditText e = new EditText(dc);
        e.setSingleLine(true);
        e.setInputType(type);
        e.setText(value);
        box.addView(e);
        return e;
    }

    private Bitmap loadScaled(Uri uri, int maxSide) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(in, null, o); }
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2;
        BitmapFactory.Options o2 = new BitmapFactory.Options();
        o2.inSampleSize = sample;
        Bitmap bmp;
        try (InputStream in = getContentResolver().openInputStream(uri)) { bmp = BitmapFactory.decodeStream(in, null, o2); }
        if (bmp == null) throw new IllegalStateException("decode failed");
        int rotate = 0;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            int ori = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            if (ori == ExifInterface.ORIENTATION_ROTATE_90) rotate = 90;
            else if (ori == ExifInterface.ORIENTATION_ROTATE_180) rotate = 180;
            else if (ori == ExifInterface.ORIENTATION_ROTATE_270) rotate = 270;
        } catch (Exception ignored) {}
        float scale = Math.min(1f, (float) maxSide / Math.max(bmp.getWidth(), bmp.getHeight()));
        if (rotate != 0 || scale < 1f) {
            Matrix m = new Matrix();
            m.postScale(scale, scale);
            m.postRotate(rotate);
            bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
        }
        return bmp;
    }

    private void clearAttachment() {
        pendingPhoto = null;
        pendingThumb = null;
        pendingFileText = null;
        pendingFileName = null;
        attachRow.setVisibility(View.GONE);
        input.setHint("Jarvis ని అడగండి");
        refreshAction();
    }

    // ================================================================ Tools.Host

    @Override public Activity activity() { return this; }

    @Override public boolean confirm(String title, String message, String yes, int autoSeconds) {
        return Dialogs.confirm(this, title, message, yes, autoSeconds);
    }


    @Override public void askPermissions(String[] permissions) {
        runOnUiThread(() -> requestPermissions(permissions, REQ_PERMS));
    }

    @Override public void notice(String text) {
        runOnUiThread(() -> Toast.makeText(this, text, Toast.LENGTH_SHORT).show());
    }

    /** He tapped a station in the radio list: stop talking / listening, so the mic doesn't take the radio for his voice. */
    void radioPicked() {
        runOnUiThread(() -> {
            if (live != null) return;
            if (busy) { generation++; cutInflight(); busy = false; removeThinking(); } // "ఏ స్టేషన్?" still on its way: not over the radio
            if (voice.speaking) voice.stopSpeaking();
            if (voice.listening) voice.cancelListening();
            lastWasVoice = false;
            finishTurn();
        });
    }
}
