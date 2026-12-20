package com.anil.jarvis;

import android.content.Context;
import android.content.SharedPreferences;

/** Everything the user sets on the settings screen. Keys stay on the phone only. */
final class Prefs {
    static final String OPENAI = "openai";
    static final String ANTHROPIC = "anthropic";
    static final String GEMINI = "gemini";
    static final String DEFAULT_OPENAI_MODEL = "gpt-6-luna";
    static final String DEFAULT_ANTHROPIC_MODEL = "claude-haiku-4-5-20251001";

    final SharedPreferences sp;
    /** The app (for parts that read the phone's state, like the situation snapshot). */
    final Context app;

    Prefs(Context c) {
        sp = c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
        app = c.getApplicationContext() != null ? c.getApplicationContext() : c;
        Usage.init(c); // the API cost meter needs somewhere to keep its totals
    }

    /** Set only on the "second AI" prefs (cross-check): the provider and model he chose for checking. */
    private String overProvider, overModel;

    /** The second AI he chose for cross-checking answers, or null when none is chosen. */
    static Prefs checker(Context c) {
        Prefs p = new Prefs(c);
        String pr = p.sp.getString("check_provider", "").trim(), m = p.sp.getString("check_model", "").trim();
        if (pr.isEmpty() || m.isEmpty()) return null;
        p.overProvider = pr;
        p.overModel = m;
        return p;
    }

    /** 🧠 The model he chose for Jarvis's own thinking (Settings → 🧠 సొంత ఆలోచన), or null when none is chosen. */
    static Prefs mind(Context c) {
        Prefs p = new Prefs(c);
        String pr = p.sp.getString("mind_provider", "").trim(), m = p.sp.getString("mind_model", "").trim();
        if (pr.isEmpty() || m.isEmpty()) return null;
        p.overProvider = pr;
        p.overModel = m;
        return p;
    }

    /** 👀 (Anil, 20 Dec "A · కళ్ళకు వేరే చౌక మెదడు"): the model for the looks (screen coach, booking / shopping check, work / screen coaches); empty = the thinking brain. */
    static Prefs eyes(Context c) {
        Prefs p = new Prefs(c);
        String pr = p.sp.getString("mind_eyes_provider", "").trim(), m = p.sp.getString("mind_eyes_model", "").trim();
        if (pr.isEmpty() || m.isEmpty()) return mind(c);
        p.overProvider = pr;
        p.overModel = m;
        return p;
    }

    String name() { return sp.getString("name", "Anil"); }
    String provider() { return overProvider != null ? overProvider : sp.getString("provider", OPENAI); }
    boolean isOpenAi() { return OPENAI.equals(provider()); }
    boolean isGemini() { return GEMINI.equals(provider()); }

    String apiKey() { return sp.getString(isGemini() ? "gemini_key" : isOpenAi() ? "openai_key" : "anthropic_key", "").trim(); }
    String geminiKey() { return sp.getString("gemini_key", ""); }
    /** The Gemini model he chose in Settings (empty = not chosen yet: Jarvis asks him to choose, never picks one itself). */
    String geminiModel() { return sp.getString("gemini_model", ""); }
    String openAiKey() { return sp.getString("openai_key", ""); }
    String anthropicKey() { return sp.getString("anthropic_key", ""); }

    String model() {
        if (overModel != null) return overModel;
        if (isGemini()) {
            return geminiModel().trim(); // may be empty: the brain then asks him to choose one
        }
        String m = isOpenAi()
                ? sp.getString("openai_model", DEFAULT_OPENAI_MODEL)
                : sp.getString("anthropic_model", DEFAULT_ANTHROPIC_MODEL);
        m = m == null ? "" : m.trim();
        if (m.isEmpty()) m = isOpenAi() ? DEFAULT_OPENAI_MODEL : DEFAULT_ANTHROPIC_MODEL;
        return m;
    }
    String openAiModel() { return sp.getString("openai_model", DEFAULT_OPENAI_MODEL); }
    String anthropicModel() { return sp.getString("anthropic_model", DEFAULT_ANTHROPIC_MODEL); }

    boolean wakeWord() {
        if (!sp.getBoolean("wake_v3", false)) {
            // Older versions switched the wake word off for good with the notification's "ఆపు";
            // now that is only a pause, so switch it back on once for anyone who has set it up before.
            SharedPreferences.Editor e = sp.edit().putBoolean("wake_v3", true);
            if (sp.contains("wake_threshold")) e.putBoolean("wake", true);
            e.apply();
            if (sp.contains("wake_threshold")) return true;
        }
        return sp.getBoolean("wake", false);
    }
    /** Score needed to wake (lower = wakes more easily). */
    float wakeThreshold() { return sp.getFloat("wake_threshold", 0.5f); }
    boolean voiceReplies() { return sp.getBoolean("voice", true); }
    boolean followUp() { return sp.getBoolean("follow_up", true); }
    boolean webSearch() { return sp.getBoolean("web_search", true); }
    float speechRate() { return sp.getFloat("rate", 1.0f); }
    String listenLang() { return sp.getString("lang", "te-IN"); }

    boolean hasBrain() { return !apiKey().isEmpty(); }

    // ---- natural voice (OpenAI text-to-speech)
    boolean naturalVoice() { return sp.getBoolean("natural_voice", true); }
    /** Speak with feelings: laugh, happy, sad, excited... (on by default). */
    boolean emotions() { return sp.getBoolean("emotions", true); }
    String naturalVoiceName() { return sp.getString("natural_voice_name", "cedar"); }
    /** The OpenAI model that speaks in the natural voice (he can change it in Settings). */
    String ttsModel() { String m = sp.getString("tts_model", "").trim(); return m.isEmpty() ? NaturalVoice.DEFAULT_MODEL : m; }
    /** Whose voice Jarvis speaks with: "openai" (as always), "gemini" or "sarvam" (Settings → సహజ గొంతు). Never switched by itself. */
    String voiceProvider() { return sp.getString("voice_provider", CloudVoice.OPENAI); }
    String geminiTtsModel() { String m = sp.getString("gemini_tts_model", "").trim(); return m.isEmpty() ? CloudVoice.GEMINI_DEFAULT_MODEL : m; }
    String geminiTtsVoice() { String v = sp.getString("gemini_tts_voice", "").trim(); return v.isEmpty() ? CloudVoice.GEMINI_DEFAULT_VOICE : v; }
    /** His Sarvam AI key (typed on the phone; never shown, sent or logged anywhere else). */
    String sarvamKey() { return sp.getString("sarvam_key", "").replaceAll("[^\\x21-\\x7E]", ""); } // (a pasted key can bring spaces or invisible marks)
    String sarvamTtsModel() { String m = sp.getString("sarvam_tts_model", "").trim(); return m.isEmpty() ? CloudVoice.SARVAM_DEFAULT_MODEL : m; }
    String sarvamVoice() { String v = sp.getString("sarvam_voice", "").trim(); return v.isEmpty() ? "shubh" : v; }
    /** Sarvam's ears (Saaras): the model that writes out what he says. */
    String sarvamEarsModel() { String m = sp.getString("sarvam_ears_model", "").trim(); return m.isEmpty() ? "saaras:v4" : m; }

    // ---- live (real-time) conversation
    static final String DEFAULT_REALTIME_MODEL = "gpt-realtime-2.1-mini";
    boolean liveMode() { return sp.getBoolean("live", false); }
    String realtimeModel() {
        String m = sp.getString("realtime_model", DEFAULT_REALTIME_MODEL);
        return m == null || m.trim().isEmpty() ? DEFAULT_REALTIME_MODEL : m.trim();
    }
    /** Let Anil interrupt Jarvis mid-sentence. Turn off if Jarvis keeps interrupting itself. */
    boolean bargeIn() { return sp.getBoolean("barge_in", true); }
    /**
     * Gemini Live on the phone's speaker, talking over Jarvis: "word" = it stops when he says "Jarvis" or "stop"
     * (heard on the phone, so Jarvis's own loud voice can't do it); "voice" = any loud talk stops it; "off" = it finishes.
     */
    String liveBarge() {
        String m = sp.getString("live_barge", "word");
        return "voice".equals(m) || "off".equals(m) ? m : "word";
    }
    int bargeSens() { return sp.getInt("barge_sens", 2); }
    /** Talk-over: Jarvis's voice through the phone-call path (strongest echo cancelling, but sounds like a call). */
    boolean bargeCallVoice() { return sp.getBoolean("barge_call_voice", false); }
    /** Gemini Live on the phone's speaker: Jarvis takes its own voice out of the mic (so he can talk over it, as in the Gemini app). */
    boolean liveAec() { return sp.getBoolean("live_aec", true); }
    /** Gemini Live: the last 30 s of the mic, Jarvis's voice and the cleaned mic are saved after each talk (for an echo check). */
    boolean echoRecord() { return sp.getBoolean("echo_record", false); }
    /** Whose live talk: "openai" (OpenAI Realtime) or "gemini" (Gemini Live). */
    String liveProvider() { return GEMINI.equals(sp.getString("live_provider", OPENAI)) ? GEMINI : OPENAI; }
    boolean liveGemini() { return GEMINI.equals(liveProvider()); }
    static final String DEFAULT_GEMINI_LIVE_MODEL = "gemini-3.8-live";
    /** The Gemini Live model he set (Gemini's own name for it). */
    String geminiLiveModel() {
        String m = sp.getString("gemini_live_model", "").trim();
        return m.isEmpty() ? DEFAULT_GEMINI_LIVE_MODEL : m;
    }
    /** Gemini Live's voice (one of Google's voice names). */
    String geminiLiveVoice() {
        String v = GeminiLiveProto.voiceName(sp.getString("gemini_live_voice", "")); // (any spelling; a name Gemini doesn't have: Charon)
        return v == null ? "Charon" : v;
    }
    /** The key the chosen live talk needs is in Settings. */
    boolean liveKeyReady() { return !(liveGemini() ? geminiKey() : openAiKey()).trim().isEmpty(); }
    boolean liveReady() { return liveMode() && liveKeyReady(); }
    /** Live: wait until he has finished his thought (not just a short pause) before answering, like ChatGPT's voice mode. */
    boolean livePatient() { return sp.getBoolean("live_patient", true); }
    /**
     * Gemini Live: who thinks. True (the default): Jarvis's brain (his chosen model, Settings → Jarvis మెదడు) thinks
     * every answer and Live only hears and speaks; false: Live thinks itself (faster, less deep).
     */
    boolean liveBrainThinks() { return !"live".equals(sp.getString("live_think", "brain")); }
    /**
     * No internet: Jarvis listens with the phone's own offline voice typing (whatever way of hearing is chosen) and does
     * the everyday tasks on the phone; back to the usual way when the internet is back. On by default.
     */
    boolean offlineAuto() { return sp.getBoolean("offline_auto", true); }
    /** Warn about scam-looking messages and new autopay mandates (checked on the phone only). */
    boolean scamGuard() { return sp.getBoolean("scam_guard", true); }

    // ---- wake words: "Jarvis" is the main one, "Hey Jarvis" the second
    boolean jarvisWord() { return sp.getBoolean("wake_jarvis", true); }
    /**
     * When the wake word may use the mic: "always" (default, so "Jarvis" also wakes a dark screen),
     * "screen_on" or "charging". Older versions defaulted to "screen_on"; move them over once.
     */
    String wakeWhen() {
        if (!sp.getBoolean("wake_when_v2", false)) {
            sp.edit().putString("wake_when", "always").putBoolean("wake_when_v2", true).apply();
        }
        return sp.getString("wake_when", "always");
    }
    /** Start listening as soon as Jarvis is opened (e.g. "Hey Google, open Jarvis"). */
    boolean listenOnOpen() { return sp.getBoolean("listen_on_open", true); }
    /** "Jarvis" opens a small Google-style panel over the current app instead of the full screen. */
    boolean compactPanel() { return sp.getBoolean("compact_panel", true); }
    /** How Jarvis hears him: "openai" / "gemini" (Jarvis's own mic, no beeps; the AI writes the words) or "google" (the phone's speech service, with its beeps). */
    String earsMode() { return sp.getString("ears_mode", "openai"); }
    /** The OpenAI speech-to-text model for "openai" (he sets it; the voice-message "మాటలు" model by default). */
    String earsModel() { String m = sp.getString("ears_model", "").trim(); return m.isEmpty() ? "gpt-4o-mini-transcribe" : m; }
    /**
     * OpenAI: his voice is sent while he is still talking (the answer comes sooner). Off by itself only if OpenAI ever
     * refuses a recording sent that way (then the whole recording is sent after he stops, as before); a new model name
     * in Settings tries it again.
     */
    boolean earsStream() { return sp.getBoolean("ears_stream", true); }
    void earsStreamOff() { sp.edit().putBoolean("ears_stream", false).apply(); }
    /** The Jarvis camera listens all the time (the phone's mic beeps each time it reopens), not only after "Jarvis" / 🎙️. */
    boolean camAlwaysListen() { return sp.getBoolean("cam_always_listen", false); }

    // ---- incoming calls
    boolean announceCalls() { return sp.getBoolean("announce_calls", true); }
    /** After saying who is calling, listen for "ఎత్తు" / "కట్" and answer or decline. */
    boolean callByVoice() { return sp.getBoolean("call_voice", true); }
    /** Read new WhatsApp / SMS / Telegram messages aloud and offer to reply. */
    boolean readMessages() { return sp.getBoolean("read_messages", true); }
    /** Group chat messages too (off: groups are chatty). */
    boolean readGroups() { return sp.getBoolean("read_groups", false); }
    /** Group chat messages: "all", "mine" (only when one of his names is in it) or "none". Before this choice existed, "read group messages" on meant all. */
    /** A message while he types (top card): "read" (told and asked like any time), "name" (who wrote only), "silent" (card only). */
    String typingMode() { return sp.getString("typing_mode", "read"); }
    /** 🗂️ The top card: seconds it stays when nobody taps it (5 / 10 / 20), bigger letters, a little lower on the screen. */
    int cardSecs() { int v = sp.getInt("card_secs", 10); return v == 5 || v == 20 ? v : 10; }
    boolean cardBig() { return sp.getBoolean("card_big", false); }
    boolean cardLow() { return sp.getBoolean("card_low", false); }
    String groupMode() { return sp.getString("group_mode", sp.getBoolean("read_groups", false) ? "all" : "mine"); }
    /** The names people call him by in groups (his name first; comma separated in settings). */
    String myNames() {
        String n = sp.getString("my_names", "").trim();
        if (!n.isEmpty()) return n;
        String name = name().trim();
        return name.isEmpty() || isAddress(name) ? "Anil" : name;
    }

    /** A way of addressing him rather than a name ("Sir", "సార్", "Boss" ...), chosen in Settings as what Jarvis calls him. */
    static boolean isAddress(String n) {
        String s = n == null ? "" : n.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("[.!,\\s]+", "");
        return s.isEmpty() || ADDRESS.contains(s);
    }

    private static final java.util.Set<String> ADDRESS = new java.util.HashSet<>(java.util.Arrays.asList(
            "sir", "sirji", "సర్", "సార్", "సారు", "boss", "బాస్", "బాసు", "master", "మాస్టర్", "యజమాని", "anna", "అన్నా", "అన్న",
            "babu", "బాబు", "dear", "garu", "గారు", "bossgaru", "బాస్గారు", "sirgaru", "సార్గారు", "mr", "శ్రీ"));

    /**
     * His own name: the name in Settings without any "Sir" / "గారు" around it; when it is only that, the first of the
     * names people call him by.
     */
    String realName() {
        StringBuilder b = new StringBuilder();
        for (String w : name().trim().split("\\s+")) {
            if (w.isEmpty() || isAddress(w)) continue;
            if (b.length() > 0) b.append(' ');
            b.append(w);
        }
        if (b.length() > 0) return b.toString();
        String first = myNames().split("[,،]")[0].trim();
        return first.isEmpty() || isAddress(first) ? "Anil" : first;
    }
    /** The floating button's menu with every option at once (else the 5 that fit the app, then "ఇంకా"). */
    boolean bubbleShowAll() { return sp.getBoolean("bubble_show_all", false); }
    /** Floating button options he switched off (their numbers, comma separated). */
    java.util.Set<String> bubbleOff() { return new java.util.HashSet<>(java.util.Arrays.asList(sp.getString("bubble_off", "").split(","))); }
    /** Apps where the floating button stays hidden. */
    java.util.Set<String> bubbleHiddenApps() {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (String x : sp.getString("bubble_hide_apps", "").split(",")) if (!x.trim().isEmpty()) out.add(x.trim());
        return out;
    }
    void setBubbleHiddenApps(java.util.Set<String> apps) { sp.edit().putString("bubble_hide_apps", android.text.TextUtils.join(",", apps)).apply(); }
    /** Way2News: read each news notification aloud as it comes. */
    boolean readNews() { return sp.getBoolean("read_news", true); }
    /** Places whose news he wants in Telugu (states, districts, towns), comma separated. He adds his own towns. */
    String newsPlaces() { return sp.getString("news_places", "తెలంగాణ, ఆంధ్రప్రదేశ్"); }
    void setNewsPlaces(String s) { sp.edit().putString("news_places", s == null ? "" : s.trim()).apply(); }
    /** Read the new local headlines by themselves at 8 am, 1 pm and 7 pm. */
    boolean newsAuto() { return sp.getBoolean("news_auto", true); }
    /** City for gold / silver / fuel prices. */
    String priceCity() { return sp.getString("price_city", "హైదరాబాద్"); }
    /** Prices said every morning at 10 (e.g. "బంగారం, వెండి, మిర్చి"); empty = off. */
    String dailyPrices() { return sp.getString("daily_prices", "").trim(); }
    /** Ask "ఈరోజు ఎలా గడిచింది?" at night and write the diary. */
    boolean diaryAsk() { return sp.getBoolean("diary_ask", true); }
    int diaryHour() { return Math.max(18, Math.min(23, sp.getInt("diary_hour", 22))); }
    /** Festivals and government holidays: said the evening before and on the morning. */
    boolean holidayRemind() { return sp.getBoolean("holiday_remind", true); }
    /** A message with this code (SMS / WhatsApp) makes the phone ring loud even on silent. */
    boolean findPhone() { return sp.getBoolean("find_phone", true); }
    /** Hear coughing / sneezing on the wake-word microphone and ask "<name>, ఏమైంది?". */
    boolean coughAsk() { return sp.getBoolean("cough_ask", true); }
    /** After a call of at least this long, ask "anything to remember?". */
    boolean callNote() { return sp.getBoolean("call_note", true); }
    int callNoteSeconds() { return Math.max(0, sp.getInt("call_note_sec", 60)); }
    /** After a 48-hour duty: remind to sleep, and keep quiet while he sleeps. */
    boolean restMode() { return sp.getBoolean("rest_mode", true); }
    /** Lock-screen emergency card. */
    boolean medIdOn() { return sp.getBoolean("medid_on", true); }
    String medBlood() { return sp.getString("medid_blood", "").trim(); }
    String medAllergy() { return sp.getString("medid_allergy", "").trim(); }
    String medNotes() { return sp.getString("medid_notes", "").trim(); }
    String medContact() { return sp.getString("medid_contact", "").trim(); }
    /** His bike's registration number (for the e-challan check). */
    String bikeNumber() { return sp.getString("bike_number", "").trim(); }
    /** New Telugu films and OTT releases every Friday evening. */
    boolean moviesWeekly() { return sp.getBoolean("movies_weekly", true); }
    /** A new fact and an English word every morning. */
    boolean dailyFact() { return sp.getBoolean("daily_fact", true); }
    int factHour() { return Math.max(6, Math.min(21, sp.getInt("fact_hour", 9))); }
    /** Steps a day; evening nudge when far short. 0 = no goal. */
    int stepGoal() { return Math.max(0, sp.getInt("step_goal", 6000)); }
    /** Morning stretches reminder on days off (hour, -1 = off). */
    int exerciseHour() { return sp.getInt("exercise_hour", 8); }
    /** Alarm song picked from the phone (content uri), or empty = the alarm tone. */
    String alarmSong() { return sp.getString("alarm_song", ""); }
    String alarmSongName() { return sp.getString("alarm_song_name", ""); }
    /** 9 pm: charge the bike tonight if it's low (before a duty, or under 25%). */
    boolean chargeRemind() { return sp.getBoolean("charge_remind", true); }
    /** Sunday evening: the coming week. */
    boolean weekPlan() { return sp.getBoolean("week_plan", true); }
    /** A Jarvis tip every day. */
    boolean dailyTip() { return sp.getBoolean("daily_tip", true); }
    /** Thunderstorm within the hour: warn. */
    boolean stormAlert() { return sp.getBoolean("storm_alert", true); }
    /** Monthly income and savings goal (rupees; 0 = not set). */
    int income() { return Math.max(0, sp.getInt("income", 0)); }
    int savingsGoal() { return Math.max(0, sp.getInt("savings_goal", 0)); }
    /** Habits: ask at night whether he did them (hour, -1 = off). */
    int habitHour() { return sp.getInt("habit_hour", 21); }
    /** After asking about a cough, how long before asking again (minutes; default 1 hour). */
    int coughGapMinutes() {
        // (Anil, 20 Dec, "B": ask about a cough / sneeze once a day. Moved once for him; he can still pick a shorter gap in Settings.)
        if (!sp.getBoolean("cough_gap_b", false)) sp.edit().putInt("cough_gap_min", 24 * 60).putBoolean("cough_gap_b", true).apply();
        return Math.max(10, Math.min(24 * 60, sp.getInt("cough_gap_min", 24 * 60)));
    }
    static String gapText(int min) {
        if (min >= 24 * 60) return "రోజుకి ఒకసారి";
        if (min % 60 == 0) return (min / 60) + (min == 60 ? " గంట" : " గంటలు");
        return min + " నిమిషాలు";
    }
    String findCode() {
        String c = sp.getString("find_code", "");
        if (c.isEmpty()) { // a different code on every phone, so strangers can't guess it
            c = "JARVIS " + (1000 + new java.security.SecureRandom().nextInt(9000));
            sp.edit().putString("find_code", c).apply();
        }
        return c;
    }
    /** Warn by voice when the battery gets low. */
    boolean batteryWarn() { return sp.getBoolean("battery_warn", true); }
    /** Driving: everything by voice, messages always read out. */
    boolean driving() { return sp.getBoolean("driving", false); }
    /** Night: quiet, nothing is read out until "good morning". */
    boolean night() { return sp.getBoolean("night", false); }
    void set(String key, boolean v) { sp.edit().putBoolean(key, v).apply(); }
    /** Jarvis speaks up on his own (meetings, rain, habits...). */
    boolean proactive() { return sp.getBoolean("proactive", true); }
    /** Iron Man style sound effects. */
    boolean sfx() { return sp.getBoolean("sfx", true); }
    /** The newest build he was already told about (one notification per build). */
    int notifiedBuild() { return sp.getInt("notified_build", 0); }
    void setNotifiedBuild(int b) { sp.edit().putInt("notified_build", b).apply(); }
    /** Newest Jarvis build seen on GitHub (the app shows "new version" when it is newer than this one). */
    int latestBuild() { return sp.getInt("latest_build", 0); }
    void setLatestBuild(int b) { sp.edit().putInt("latest_build", b).apply(); }
    /** The AI for code, websites and apps (e.g. gpt-6-astra, claude-opus-5-5); empty = his normal brain. */
    String codeModel() { return sp.getString("code_model", ""); }
    /** 🛠️ The AI that builds the workshop's 3D models: his own choice in ⚙️, empty until he picks one (Jarvis never picks). */
    String workshopModel() { return sp.getString("workshop_model", ""); }
    /** 🎮 ⚡ 📱 📚 A studio's own AI (Workshop.GAMES / LAB / APPS / BOOKS), his pick in ⚙️; empty = the workshop's AI (as before). */
    String studioModel(String key) { return sp.getString(key, ""); }
    void setStudioModel(String key, String m) { sp.edit().putString(key, m == null ? "" : m.trim()).apply(); }
    /** 📚 The library's AI (AI Telugu, Telugu page photos): picked in the library or in ⚙️; empty = the workshop's AI. */
    String libraryModel() { return studioModel(Workshop.BOOKS); }
    void setLibraryModel(String m) { setStudioModel(Workshop.BOOKS, m); }
    /** 🛠️ The workshop's spending limit for a month, in rupees (no new build starts once this month's spend reaches it). */
    int workshopLimit() { return sp.getInt("workshop_limit", Workshop.DEFAULT_LIMIT); }
    /** 🖼️ (A4) The image AI that turns a workshop model into a studio / miniature photo: his own choice, empty until he picks. */
    String workshopImageModel() { return sp.getString("workshop_image_model", ""); }
    /** GitHub token (on the phone only): puts websites online and builds his apps. */
    String githubToken() { return sp.getString("github_token", ""); }
    String lastSite() { return sp.getString("last_site", ""); }
    void setLastSite(String s) { sp.edit().putString("last_site", s).apply(); }
    String lastAppRepo() { return sp.getString("last_app_repo", ""); }
    String lastAppName() { return sp.getString("last_app_name", ""); }
    void setLastApp(String repo, String name) { sp.edit().putString("last_app_repo", repo).putString("last_app_name", name).apply(); }
    /** When he last started an update from Settings (to reopen Jarvis after it). */
    long updateStartedAt() { return sp.getLong("update_started_at", 0); }
    void setUpdateStartedAt(long t) { sp.edit().putLong("update_started_at", t).apply(); }
    /** After "Jarvis", keep listening at least this long for Anil to start speaking. */
    /**
     * The phone's voice typing (Google): the mic is opened once per listen and never reopened (one beep in, one out; songs
     * go quieter instead of being muted). Off: it is held open for the whole listen window and reopened when the phone
     * closes it early (his old way; on some phones that means the mic going on and off).
     */
    boolean micOnce() { return sp.getBoolean("mic_once", true); }
    int listenWindowSeconds() {
        int v = sp.getInt("listen_window", 8);
        // the home tablet: అమ్మగారు takes a moment to start after "Jarvis" — never less than 12 s with Google's voice typing
        // (it closes early and opens again); with Jarvis's own mic, which waits silently, 6 s (Anil, 24 Oct: "6 sec పెట్టు";
        // the slider doesn't change it there)
        if (homeMode()) return Ears.chosen(this) ? 6 : Math.max(v, 12);
        // 5 s (the old default) was too short on some phones: 8 s unless he set it himself in this version's settings
        return sp.getBoolean("listen_window_set", false) ? v : Math.max(v, 8);
    }
    /** Monthly budget in rupees (0 = none). */
    int budget() { return sp.getInt("budget", 0); }
    /** Bluetooth address of his car/bike; connecting turns on driving mode. */
    /** The bike's Bluetooth ("car_bt": once "కార్/బైక్"): ride log, charging, the bike's own words. */
    String carBluetooth() { return sp.getString("car_bt", ""); }
    /** The car's own Bluetooth (18 Oct): car mode and the car sleep alert. */
    String carOnlyBluetooth() { return sp.getString("car2_bt", ""); }
    /** "Jarvis" heard while Jarvis itself is announcing something stops it and listens (off: his own words never wake him). */
    boolean announceWake() { return sp.getBoolean("announce_wake", false); }
    /** How Jarvis talks: normal, serious, funny, english, short. */
    String mood() { return sp.getString("mood", "normal"); }
    boolean shakeWake() { return sp.getBoolean("shake_wake", true); }
    boolean faceDownSilent() { return sp.getBoolean("facedown_silent", true); }
    /** Every night around 9:30 Jarvis sums up the day and tomorrow. */
    boolean nightSummary() { return sp.getBoolean("night_summary", true); }
    /** Every Sunday evening: the week's report as a notification. */
    boolean weeklyReport() { return sp.getBoolean("weekly_report", true); }
    /** Smart home: one command per line, "name = URL" (Voice Monkey / URL Routine Trigger links). */
    String smartUrls() { return sp.getString("smart_urls", ""); }
    /** The app that controls the lights (Homemate, Zeb Home, Wipro Next...), used as a fallback. */
    String smartApp() { return sp.getString("smart_app", "Homemate"); }
    /** An Echo is near the phone: Jarvis may say "Alexa, ..." aloud. */
    boolean alexaSpeak() { return sp.getBoolean("alexa_speak", false); }
    /** Comma-separated contact names or numbers for SOS. */
    String sosContacts() { return sp.getString("sos_contacts", ""); }
    /** Folder picked for "read my documents" (a content:// tree), or "". */
    String docsTree() { return sp.getString("docs_tree", ""); }
    /** Only Anil's own voice wakes Jarvis. */
    boolean voiceLock() { return sp.getBoolean("voice_lock", false); }
    /** BookMyShow: Jarvis may pay from the MobiKwik wallet after Anil's spoken "yes" to the exact amount. Off by default. */
    boolean walletPay() { return sp.getBoolean("wallet_pay", false); }
    /** Most Jarvis may pay in one booking, in rupees. */
    int walletPayMax() { return sp.getInt("wallet_pay_max", 1000); }
    float voiceLockMax() { return sp.getFloat("voice_lock_max", 0.55f); }

    // ---- daily morning briefing
    boolean briefingOn() { return sp.getBoolean("briefing", false); }
    int briefingHour() { return sp.getInt("briefing_hour", 7); }
    int briefingMinute() { return sp.getInt("briefing_minute", 0); }
    boolean briefingSpeak() { return sp.getBoolean("briefing_speak", true); }
    /** The wake word is on and not paused from the notification's "ఆపు" button. */
    boolean wakeReady() { return wakeWord() && !wakePaused(); }
    /** "ఆపు" in the notification pauses the mic only until Jarvis is opened again. */
    boolean wakePaused() { return sp.getBoolean("wake_paused", false); }
    void setWakePaused(boolean paused) { sp.edit().putBoolean("wake_paused", paused).apply(); }

    // ---- ⚡ వేగం (Round 2, build 1): each change has its own switch, on from the start; off = exactly the way before.
    // Never on the home tablet (her Jarvis stays as it is).
    /** G: the voice's line opened while the brain thinks, the speaker starts early, the silence before the first word skipped. */
    boolean speedG() { return !homeMode() && sp.getBoolean("speed_g", true); }
    /** K: Google voice typing: when it says he stopped, the words heard so far go at once (not waiting long for its final). */
    boolean speedK() { return !homeMode() && sp.getBoolean("speed_k", true); }
    /** F: "ఒక్క క్షణం, చూస్తున్నాను" while a phone job runs inside an answer. */
    boolean speedF() { return !homeMode() && sp.getBoolean("speed_f", true); }
    /** E: the answer's words come on the screen when its voice starts (at most 2.5 s later). */
    boolean speedE() { return !homeMode() && sp.getBoolean("speed_e", true); }
    /** A (build 2): the brain gets only the phone jobs (and their rules) this question needs; the rest it can fetch. */
    boolean speedA() { return !homeMode() && sp.getBoolean("speed_a", true); }
    /** 5 (build 2): what changes every minute goes with the question, so the AI can keep the rule book's start. */
    boolean speed5() { return !homeMode() && sp.getBoolean("speed_5", true); }
    /**
     * ♻️ గొంతు కాపలా: the OpenAI voice must really be heard: no words in 6 s, or the sound stopping for 4 s, and the same
     * voice is asked once more on a line of its own (part-way: from the start of that sentence); then the phone's voice.
     */
    boolean voiceGuard() { return !homeMode() && sp.getBoolean("voice_guard", true); }
    /**
     * B (build 3): the brain's answer read as it is written (Gemini), and its first sentence spoken at once with the OpenAI
     * voice while the rest is written; never for an answer the second AI checks.
     */
    boolean speedB() { return !homeMode() && sp.getBoolean("speed_b", true); }
    /** The switches that are off now (for the ⏱️ list: "G K"), empty when all are on. */
    String speedOff() {
        if (homeMode()) return "";
        StringBuilder b = new StringBuilder();
        for (String k : new String[]{"g", "k", "f", "e", "a", "5", "b"}) if (!sp.getBoolean("speed_" + k, true)) b.append(k.toUpperCase(java.util.Locale.ROOT)).append(' ');
        if (!sp.getBoolean("voice_guard", true)) b.append("♻️");
        return b.toString().trim();
    }

    // ---- the home Jarvis (a tablet at home: big screen with the new Jarvis, for the family)
    /** This device is the home Jarvis (home screen, landscape, anyone at home may talk). */
    boolean homeMode() { return sp.getBoolean("home_mode", false); }
    void setHomeMode(boolean on) { sp.edit().putBoolean("home_mode", on).apply(); }
    // ---- 🚗 the car Jarvis (his car's Android box: big car screen, the car's mic and speakers; CarBox)
    /** This device is the car Jarvis (the Android box in his car). Never together with the home tablet's mode. */
    boolean carMode() { return !homeMode() && sp.getBoolean("car_mode", false); }
    void setCarMode(boolean on) { sp.edit().putBoolean("car_mode", on).apply(); }
    /** His phone: the car has its own Jarvis (the box), so in car mode the phone stays quiet (no "Jarvis", no sleep questions). */
    boolean boxInCar() { return sp.getBoolean("box_in_car", false); }
    // 🎨 the car screen's look (the box): theme 1–10, his car's colour, the dance, fewer movements
    int carTheme() { return sp.getInt("car_theme", 1); }
    int carColour() { return sp.getInt("car_colour", CarTheme.CAR_COLOURS[0]); }
    /** "always" (songs on the road too — his wish, the passengers watch), "parked", "off". */
    String carDance() { return sp.getString("car_dance", "always"); }
    boolean carLowMotion() { return sp.getBoolean("car_low_motion", false); }
    int carAccent() { return sp.getInt("car_accent", 0); }
    /** The gauge: "" the theme's (or the 3D shape's) own, "arc", "needle", "digits". */
    String carGauge() { return sp.getString("car_gauge", ""); }
    /** 🌙 The parked screensaver clock (on by default). */
    boolean carSaver() { return sp.getBoolean("car_saver", true); }
    /** 🧩 The car screen's shape (CarLayout): ① "cockpit", ② "chrome", ③ "map3d", ④ "mapcards", ⑥ "classic" (today's three columns), ⑦ "halfmap". */
    String carLayout() { return sp.getString("car_layout", CarLayout.CLASSIC); }
    /** 🗺️ When a Google Maps trip starts: a shape without the map turns into a map screen until the trip ends. */
    boolean carNavMap() { return sp.getBoolean("car_nav_map", true); }
    /** 🎛️ His six buttons ("talk,maps,…"; "" the shape's own: CarDeck.six). */
    String carButtons() { return sp.getString("car_buttons", ""); }
    /** ②'s three dials ("fuel,drive,engine"; CarDeck.three). */
    String carDials() { return sp.getString("car_dials", ""); }
    /** The buttons' look: "" by the shape, "glass", "round". */
    String carBtnStyle() { return sp.getString("car_btn_style", ""); }
    /** Jarvis's size on the car screen and the words' size: "s", "" (normal), "l". */
    String carJarvis() { return sp.getString("car_jarvis", ""); }
    String carText() { return sp.getString("car_text", ""); }
    /** The car map's colours ("auto": dark at night, "day", "night") and zoom ("auto" with the speed, "near", "", "far"). */
    String carMapNight() { return sp.getString("car_map_night", "auto"); }
    String carMapZoom() { return sp.getString("car_map_zoom", ""); }
    /** ③: the map card leans back (3D). */
    boolean carMapTilt() { return sp.getBoolean("car_map_tilt", true); }
    /** 🗺️ The car's map: "g1" Jarvis's own map on the car screen, "g2" the Google Maps app beside Jarvis (the box's window). */
    String carMapMode() { return sp.getString("car_map_mode", "g1"); }
    /** 🫧 The small Jarvis over other apps while the car screen is away. */
    /** ⑧ On only when he puts it on (⚙️, the song strip, a button of his six, his words), until he puts it off. */
    boolean carStage() { return sp.getBoolean("car_stage_on", false); }
    boolean carBubble() { return sp.getBoolean("car_bubble", true); }
    /** 🎚️ The colourful equalizer behind the song strip: "off", "dim", "full" — his choice only (never switched by moving / parked). */
    String carEqLevel() { return sp.getString("car_eq_level", "full"); }
    boolean carEq() { return !"off".equals(carEqLevel()); }
    /** 💡 With a song, the cards' edges light up on the beat (on / off: his choice only). */
    boolean carBeatLights() { return sp.getBoolean("car_beat_lights", true); }
    /** 🎨 While a song plays the screen takes the song picture's colour; 🚗 the welcome when the box starts with the car. */
    boolean carArtColour() { return sp.getBoolean("car_art_colour", true); }
    boolean carWelcome() { return sp.getBoolean("car_welcome", true); }
    /** 🌌 The moving background ("" none, "stars", "rain", "road", "clouds"); 🕐 the clock ("" bold, "thin", "led", "analog"). */
    String carBgMotion() { return sp.getString("car_bg_motion", ""); }
    String carClock() { return sp.getString("car_clock", ""); }
    /** 🔆 At night Jarvis's screen light ("" the box's, "mid", "low"); 🌗 his day and night themes ("d,n", "" off). His switches only. */
    String carNightDim() { return sp.getString("car_night_dim", ""); }
    String carDayNight() { return sp.getString("car_dn", ""); }
    // ✨ his pictures' looks (CarStyle; every one his choice): the numbers' font, the cards, the icons, the equalizer, the welcome, Jarvis
    String carFont() { return sp.getString("car_font", ""); }
    String carCard() { return sp.getString("car_card", ""); }
    String carIcons() { return sp.getString("car_icons", ""); }
    String carEqStyle() { return sp.getString("car_eq_style", ""); }
    String carWelcomeLook() { return sp.getString("car_welcome_look", ""); }
    String carJarvisLook() { return sp.getString("car_jarvis_look", ""); }
    /** 27: the car drawing on a lit ring stage instead of the road (his switch: the same driving or parked). */
    boolean carPlatform() { return sp.getBoolean("car_platform", false); }
    /** 23: the song picture on a turning record with a ring of how far; 24: little waves under the song's name. */
    boolean carVinyl() { return sp.getBoolean("car_vinyl", false); }
    boolean carWave() { return sp.getBoolean("car_wave", false); }
    /** 19–22 on the car map: the way lit with flowing arrows, the turn's arrows, the limit sign with the speed, the arrival pills. */
    boolean carRouteGlow() { return sp.getBoolean("car_route_glow", true); }
    boolean carTurnArrows() { return sp.getBoolean("car_turn_arrows", true); }
    boolean carMapLimit() { return sp.getBoolean("car_map_limit", true); }
    boolean carMapPills() { return sp.getBoolean("car_map_pills", true); }
    /** ⑨'s big right dial (one of CarDeck.DIALS). */
    String carClusterDial() { String d = sp.getString("car_cluster_dial", "compass"); return CarDeck.dialIndex(d) < 0 ? "compass" : d; }
    // ⑪ (26 Oct): Jarvis's side and light, the rings under him; the car on the map, the map turning with the car, the map's pictures
    String carJarvisSide() { return sp.getString("car_jarvis_side", ""); }
    String carJarvisGlow() { return sp.getString("car_jarvis_glow", ""); }
    String carJarvisRing() { return sp.getString("car_jarvis_ring", ""); }
    /** 🎬 (31 Oct) Jarvis on the car screen: "film" his own AI clips (the pack on the box; none → the drawn one), "2d" the drawn Jarvis. */
    String carJarvisKind() { return sp.getString("car_jarvis_kind", "film"); }
    /** 🎬 With a song, once a song the set with the heroines (his switch). */
    boolean carFilmSets() { return sp.getBoolean("car_film_sets", true); }
    /** 🎛️ ⑪ keeps its own six ("car_buttons_sp"): a change there never changes the other shapes' six (and theirs never ⑪'s). */
    static String buttonsKey(String shape) { return CarLayout.family(shape) ? "car_buttons_sp" : "car_buttons"; } // (⑫ ⑬ ⑭ share ⑪'s six)
    /** ⑫ at night: "" the white glass stays, "dark" the dark colours (his choice). */
    String carGlassNight() { return sp.getString("car_glass_night", ""); }
    /** ⑰ ⑲ ⑳ day ("") or night ("dark"): his tap only (31 Oct). */
    String carNewNight() { return sp.getString("car_new_night", ""); }
    /** 🎵 the player's look (CarStyle.PLAYERS; "": the shape's own). */
    String carPlayerLook() { return sp.getString("car_player_look", ""); }
    /** 🎛️'s page: "" the new glass, "old". */
    String carHubLook() { return sp.getString("car_hub_look", ""); }
    /** 🎙️ the orb: "" in ⑰–⑳, "all" ⑪–⑳, "off". */
    String carOrb() { return sp.getString("car_orb", ""); }
    /** ⑯'s HUD: "" as it was, "neon", "white" (31 Oct). */
    String car16Hud() { return sp.getString("car_16_hud", ""); }
    String carButtonsFor(String shape) { return sp.getString(buttonsKey(shape), ""); }
    /** 💬 ⑪: his last words in a bubble beside Jarvis. */
    boolean carTalkBubble() { return sp.getBoolean("car_talk_bubble", true); }
    String carMapCar() { String k = sp.getString("car_map_car", ""); return CarDeck.mapCarIndex(k) < 0 ? "" : k; }
    /** 🧭 The map turns so the way ahead is up (off: north up, as it always was). */
    boolean carMapRotate() { return sp.getBoolean("car_map_rotate", false); }
    /** 🗺️ Our map's pictures: "" Google's (with his key), "osm" the free OpenStreetMap (his choice). */
    String carMapSrc() { return "osm".equals(sp.getString("car_map_src", "")) ? "osm" : ""; }
    /** 🔇 Quiet for this trip: until when (0: off). Jarvis speaks only when called; the safety alerts still speak. */
    long carQuietUntil() { return sp.getLong("car_quiet_until", 0); }

    /** A kept look put on (CarDeck.back: a key with null goes back to its default). */
    void applyLook(java.util.Map<String, Object> m) {
        android.content.SharedPreferences.Editor e = sp.edit();
        for (java.util.Map.Entry<String, Object> x : m.entrySet()) {
            Object v = x.getValue();
            if (v == null) e.remove(x.getKey());
            else if (v instanceof Integer) e.putInt(x.getKey(), (Integer) v);
            else if (v instanceof Boolean) e.putBoolean(x.getKey(), (Boolean) v);
            else e.putString(x.getKey(), String.valueOf(v));
        }
        e.apply();
    }
    /** The new Jarvis's look: a = navy jacket, b = kurta, c = zip jacket (Anil's pick). */
    String bodyLook() { return sp.getString("body_look", "c"); }
    /** Skin tone 1 (lighter) .. 3 (deeper). */
    String bodySkin() { return sp.getString("body_skin", "2"); }
}
