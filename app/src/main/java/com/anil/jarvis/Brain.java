package com.anil.jarvis;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.CancellationException;

/**
 * Talks to the language model (OpenAI Responses API or Anthropic Messages API),
 * runs the phone tools it asks for, and returns Jarvis's final spoken reply.
 */
final class Brain {
    interface Status {
        void update(String text);
        /** True once Anil pressed stop: no further model rounds or tools are run for this question. */
        default boolean cancelled() { return false; }
        /** A phone job (or a web search) is about to run inside this answer (⚡ F: "ఒక్క క్షణం, చూస్తున్నాను"). */
        default void toolRound(String tool) {}
        /** ⚡ B: the caller can speak this answer's first sentence while the rest is still being written. */
        default boolean wantsEarly() { return false; }
        /**
         * ⚡ B: the answer's first sentence(s) (feeling tag off), to speak now; ask() still returns the whole answer, which
         * starts with this unless the AI turned to a phone job after it. True: taken (at most once per question); false:
         * not now (no more are offered for this question). The brain's thread.
         */
        default boolean early(String text) { return false; }
    }

    private static void checkCancelled(Status s) {
        if (s != null && s.cancelled()) throw new CancellationException("stopped");
    }

    private static final int MAX_ROUNDS = 12; // a planned task can take several tools one after another
    /** The chosen OpenAI model rejected the "reasoning" option once: don't send it again. */
    private static volatile boolean noReasoningOption;
    /**
     * How each Claude model takes long thinking, learned from its answers: 1 = adaptive + effort (current models),
     * 2 = enabled with a budget (older ones), 0 = none.
     */
    private static final java.util.Map<String, Integer> claudeThinking = new java.util.concurrent.ConcurrentHashMap<>();

    private static void claudeThinkingTo(JSONObject body, int mode) throws Exception {
        body.remove("thinking");
        body.remove("output_config");
        if (mode == 1) body.put("thinking", new JSONObject().put("type", "adaptive")).put("output_config", new JSONObject().put("effort", "high"));
        else if (mode == 2) body.put("thinking", new JSONObject().put("type", "enabled").put("budget_tokens", 8000));
    }

    private final Prefs prefs;
    private final Store store;
    private final Tools tools;

    Brain(Prefs prefs, Store store, Tools tools) {
        this.prefs = prefs;
        this.store = store;
        this.tools = tools;
    }

    /** An attached PDF travels in the photo slot as "pdf:<base64>|<file name>" and is sent to the AI as a document. */
    static final String PDF = "pdf:";

    static boolean isPdf(String a) { return a != null && a.startsWith(PDF); }

    static String pdfData(String a) {
        int bar = a.indexOf('|');
        return a.substring(PDF.length(), bar < 0 ? a.length() : bar);
    }

    static String pdfName(String a) {
        int bar = a.indexOf('|');
        return bar < 0 || bar == a.length() - 1 ? "document.pdf" : a.substring(bar + 1);
    }

    /**
     * @param history earlier turns, oldest first, each {role, content}; the new message is NOT included
     * @param text    what Anil just said or typed
     * @param jpegB64 optional photo, base64 JPEG
     */
    /** "బాగా ఆలోచించి చెప్పు": this question gets the chosen model's long thinking (never another model). */
    private static final java.util.regex.Pattern DEEP_WORDS = java.util.regex.Pattern.compile(
            "(?i)(బాగా ఆలోచించి|లోతుగా ఆలోచించి|లోతుగా ఆలోచించు|బాగా ఆలోచించు|ఆలోచించి చెప్పు|ఆలోచించి చూసి|think (deeply|carefully|hard)|deep ?think)");
    /** For the question being answered now: think long (set in ask, read by the request builders). */
    private volatile boolean deep;
    /** Tools run for the question being answered now (an empty reply after a tool: "check it happened"). */
    private volatile int toolsRun;
    /** This answer searched the internet / was checked by the second AI (for the ⏱️ list's marks). */
    private volatile boolean searched, checkedNow;
    /**
     * Why the last answer took the time it did, for Jarvis చెక్'s ⏱️ list: "🛠️×2 🔎 🔁 🧠 📝 🔌" (phone jobs, web search,
     * second-AI check, long thinking, a long reply, the first question after a break); askMarksAt = when it was set
     * (elapsedRealtime), so the list only takes marks made between his words and the voice.
     */
    static volatile String askMarks = "";
    static volatile long askMarksAt;
    /** When the brain last answered (elapsedRealtime): a question after ~5 minutes opens its internet line again. */
    private static volatile long lastAskEnd;
    /** When the AI last answered with only a feeling tag, no words (wall clock; 0: never) — shown in Jarvis చెక్. */
    static volatile long emptyAt;
    static final String EMPTY = "జవాబు ఖాళీగా వచ్చింది. మళ్ళీ అడగండి.";
    static final String EMPTY_AFTER_TOOL = "మీరు చెప్పిన పని చేయడానికి ప్రయత్నించాను, కానీ జవాబు ఖాళీగా వచ్చింది. జరిగిందో లేదో ఒకసారి చూసుకోండి.";

    /** 🔓 Which brain gave the answer ask() just returned on this thread: the free brain's model, or "" (the normal brain). */
    private static final ThreadLocal<String> FROM = new ThreadLocal<>();

    static String answeredBy() { String f = FROM.get(); return f == null ? "" : f; }

    String ask(List<JSONObject> history, String text, String jpegB64, Status status) throws Exception {
        FROM.set("");
        tools.heard = text; // (🔁 E: the jobs he asks for, noticed by time of day)
        // 🔓 the free brain: "అన్‌సెన్సార్డ్ మెదడుకి మారు" / "సాధారణ మెదడుకి మారు" / "ఇప్పుడు ఏ మెదడు?" (scripted, never a model's words)
        int freeCmd = FreeWords.command(text);
        if (freeCmd != FreeWords.NONE) return FreeBrain.command(prefs.app, freeCmd);
        // No internet: handle the simple everyday commands on the phone itself.
        if (!tools.online()) return tools.offlineCommand(text);
        // ⚖️ "రెండు మెదళ్ళనీ అడుగు: …": the same question to both brains, side by side
        String both = FreeWords.compare(text);
        if (both != null) {
            String r = FreeBrain.compare(prefs, both, status);
            askMarks = "⚖️";
            askMarksAt = lastAskEnd = android.os.SystemClock.elapsedRealtime();
            return r;
        }
        boolean furious = FreeWords.holdBack(text) && Workshop.here(prefs.app); // (never on the home tablet or the car box)
        if (FreeBrain.on(prefs.app)) {
            int selfie = text == null ? -1 : text.indexOf(SELFIE_NOTE); // (his face picture rides along: not a picture to read)
            String words = selfie < 0 ? text : text.substring(0, selfie).trim();
            boolean job = FreeWords.phoneJob(words, !SpeedGroups.matches(words).isEmpty(), jpegB64 != null && selfie < 0);
            if (!job) { // it only talks: a phone job goes on to the normal brain below
                String[] fr = FreeBrain.ask(prefs, normalize(history), words, furious, status);
                FROM.set(fr[1]);
                lastAskEnd = android.os.SystemClock.elapsedRealtime();
                askMarks = fr[1].isEmpty() ? "🔓 ❌" : "🔓";
                askMarksAt = lastAskEnd;
                return fr[0];
            }
        }
        Offline.netBack(prefs.app); // (the next stretch without internet is told again; questions kept without it are answered)
        deep = prefs.sp.getBoolean("deep_always", false) || (text != null && DEEP_WORDS.matcher(text).find());
        toolsRun = 0;
        searched = false;
        checkedNow = false;
        long askStart = android.os.SystemClock.elapsedRealtime();
        boolean afterBreak = lastAskEnd == 0 || askStart - lastAskEnd > 270_000L;
        if (deep && status != null) status.update("లోతుగా ఆలోచిస్తున్నాను…");
        boolean feel = prefs.emotions();
        String[] parts = promptParts();
        // ⚡ A: only the groups of phone jobs this question needs (null: all, as always)
        Set<String> groups = null, own = null;
        if (prefs.speedA()) {
            List<String> recent = new ArrayList<>();
            for (int i = history == null ? -1 : history.size() - 1; i >= 0 && recent.size() < 2; i--) recent.add(history.get(i).optString("content", ""));
            // his face from the front camera comes with a note: not a picture to read, and not his words
            int selfieAt = text == null ? -1 : text.indexOf(SELFIE_NOTE);
            String words = selfieAt < 0 ? text : text.substring(0, selfieAt).trim();
            boolean onTheRoad = CarCare.on(prefs.app) || prefs.driving() || CrashAlert.active || DriveService.running || Journey.on(prefs.app);
            groups = SpeedGroups.pick(words, recent, jpegB64 != null && selfieAt < 0, words != null && words.contains("--- ఫైల్:"), onTheRoad, deep);
            if (groups != null) own = new java.util.LinkedHashSet<>(groups);
            Set<String> before = recentGroups; // a talk that goes on (cooking steps, the radio…) keeps its groups for 5 minutes
            if (groups != null && before != null && askStart - recentAt < 5 * 60_000L) groups.addAll(before);
        }
        String fixed = parts[2] + (feel ? Emotion.rule() : "") + whoAmI();
        // ⚡ 5: what changes every minute goes with the question, so the rule book's start is the same every time (the AI keeps it)
        boolean keep = prefs.speed5();
        String head = parts[0], extra = "";
        if (groups != null) {
            String[] sp = SpeedGroups.split(parts[0], Tools.toolNames(), SpeedGroups.allowed(Tools.toolNames(), groups));
            head = sp[0];
            extra = SpeedGroups.RULE + sp[1];
        }
        AskState st = new AskState();
        // ⚡ B: the answer read as it is written (Gemini), its first sentence spoken at once; never for an answer the
        // second AI will check (a correction must never come after the answer was already heard)
        st.early = status != null && prefs.speedB() && prefs.isGemini() && !noStream && status.wantsEarly() && !willCheck(text);
        st.status = status;
        st.groups = groups;
        st.head = parts[0];
        st.cache = keep;
        // (the whole rule book, for when the AI reached for a job it wasn't sent: then it gets every job and every rule)
        st.full = keep ? parts[0] + fixed + SpeedGroups.RULE : parts[0] + parts[1] + fixed + SpeedGroups.RULE;
        String system = keep ? head + fixed + extra : head + parts[1] + fixed + extra;
        if (furious) { system += FreeBrain.HOLD_BACK; st.full += FreeBrain.HOLD_BACK; } // (that one reply; the next is calm again)
        String asked = keep ? NOW_HEAD + parts[1] + WORDS_HEAD + text : text;
        List<String[]> turns = normalize(history);
        String reply;
        long[] tally = st.tally;
        Set<String> sentFirst = groups == null ? null : new java.util.LinkedHashSet<>(groups);
        ASK.set(st);
        Http.LONG_WAIT.set(deep); // long thinking may take minutes
        try {
            reply = prefs.isGemini()
                    ? gemini(system, turns, asked, jpegB64, status)
                    : prefs.isOpenAi()
                    ? openAi(system, turns, asked, jpegB64, status)
                    : anthropic(system, turns, asked, jpegB64, status);
        } finally {
            Http.LONG_WAIT.set(false);
            ASK.remove();
        }
        boolean moreUsed = st.more;
        boolean spokeEarly = st.earlyText != null;
        if (own != null && !st.fellBack && st.groups != null) { // what this answer itself needed (not the ones carried over), for the next 5 minutes
            Set<String> mine = new java.util.LinkedHashSet<>(own);
            for (String g : st.groups) if (!sentFirst.contains(g)) mine.add(g); // (fetched with more_tools / used anyway)
            recentGroups = mine;
            recentAt = android.os.SystemClock.elapsedRealtime();
        }
        try { reply = crossCheck(history, text, reply, status); } catch (Exception ignored) {} // never lose the answer over the check
        // the feeling tag ([happy], [sad]...) is for the voice only: take it off the text
        String out = feel ? Emotion.strip(reply) : reply;
        if (out == null || out.trim().isEmpty()) { // only a tag came, no words: said honestly, never a silent answer stuck on "ఆలోచిస్తున్నాను…"
            emptyAt = System.currentTimeMillis();
            out = toolsRun > 0 ? EMPTY_AFTER_TOOL : EMPTY;
        }
        lastAskEnd = android.os.SystemClock.elapsedRealtime();
        askMarks = (marks(toolsRun, searched, checkedNow, deep, out.length(), afterBreak) + (moreUsed ? " 📚" : "") + (spokeEarly ? " 🗣️" : "")
                + " " + book(tally)).trim();
        askMarksAt = lastAskEnd;
        return out;
    }

    /** ⚡ 5: the lines that change every minute, sent with his words (marked, so they are never taken as his). */
    static final String NOW_HEAD = "[Now and his phone's state for this question (from the phone, not his words):]\n";
    static final String WORDS_HEAD = "[His words:]\n";

    /** (The front-camera note MainActivity adds to his question: his face, not a picture to read.) */
    private static final String SELFIE_NOTE = "(Attached: a live front-camera picture of whoever is talking to you right now";

    /**
     * One question's ⚡ state, on the thread that asks (the same Brain may answer on another thread at the same time, e.g.
     * a Live hand-off): its groups of phone jobs (null: all; more_tools adds), the whole rule book's first part, the whole
     * rule book (used if the AI reaches for a job it wasn't sent), 5 on, more_tools used, and the request sizes.
     */
    private static final class AskState {
        Set<String> groups;
        String head = "", full = "";
        boolean cache, more, fellBack;
        final long[] tally = new long[4];
        /** ⚡ B: this answer may be spoken while written; what was spoken early (null: nothing yet). */
        boolean early;
        String earlyText;
        Status status;
    }

    private static final ThreadLocal<AskState> ASK = new ThreadLocal<>();

    /** The groups of the last answer, and when (a talk that goes on keeps them a while). */
    private static volatile Set<String> recentGroups;
    private static volatile long recentAt;

    /** The phone jobs to send in this round (null: all of them, as always). */
    private Set<String> allowedNow() {
        AskState st = ASK.get();
        Set<String> g = st == null ? null : st.groups;
        return g == null ? null : SpeedGroups.allowed(Tools.toolNames(), g);
    }

    /** ⚡ A asked for: the groups it named come in (from the next round), with their how-to. */
    private String moreTools(JSONObject args) {
        AskState st = ASK.get();
        if (st != null) st.more = true;
        if (st == null || st.groups == null) return "{\"ok\":true,\"note\":\"every phone job is already in your list\"}";
        return SpeedGroups.load(args, st.groups, st.head, Tools.toolNames());
    }

    /** A job it called that wasn't sent this time (it knew it anyway): it runs, and its group comes along from now on. */
    private void noteGroup(String tool) {
        AskState st = ASK.get();
        String gr = SpeedGroups.groupOf(tool);
        if (st != null && st.groups != null && gr != null) st.groups.add(gr);
    }

    /** The AI's own request (not a search or a tool's own AI call): its size and kept part go into this answer's 📄 💾. */
    private static JSONObject counted(java.util.concurrent.Callable<JSONObject> call) throws Exception {
        AskState st = ASK.get();
        if (st != null) Usage.TALLY.set(st.tally);
        try {
            return call.call();
        } finally {
            Usage.TALLY.remove();
        }
    }

    /**
     * ⚡ 5 for Claude (it keeps only what it is told to, in the order tools → rule book → talk): with ⚡ A the everyday jobs
     * are kept (up to more_tools; this question's groups come after it), else the jobs and the whole rule book. Off: as always.
     */
    private static Object keepSystem(String system, JSONArray toolList) throws Exception {
        AskState st = ASK.get();
        if (st == null || !st.cache) return system;
        JSONObject mark = new JSONObject().put("type", "ephemeral");
        if (st.groups != null) {
            for (int i = 0; i < toolList.length(); i++) {
                JSONObject t = toolList.optJSONObject(i);
                if (t != null && "more_tools".equals(t.optString("name"))) { t.put("cache_control", mark); break; }
            }
            return system;
        }
        return new JSONArray().put(new JSONObject().put("type", "text").put("text", system).put("cache_control", mark));
    }

    /** "📄31k 💾60%": the first request's size (the rule book + the talk) and how much of all the requests the AI had kept. */
    static String book(long[] t) {
        if (t == null || t[0] == 0) return "";
        return "📄" + Math.max(1, Math.round(t[1] / 1000.0)) + "k" + (t[2] > 0 ? " 💾" + (t[3] * 100 / t[2]) + "%" : "");
    }

    /** The ⏱️ list's marks for one answer (see askMarks); a reply of 300+ letters counts as long. */
    static String marks(int tools, boolean searched, boolean checked, boolean deep, int replyLength, boolean afterBreak) {
        StringBuilder b = new StringBuilder();
        if (tools > 0) b.append("🛠️").append(tools > 1 ? "×" + tools : "").append(' ');
        if (searched) b.append("🔎 ");
        if (checked) b.append("🔁 ");
        if (deep) b.append("🧠 ");
        if (replyLength >= 300) b.append("📝 ");
        if (afterBreak) b.append("🔌 ");
        return b.toString().trim();
    }

    /** "క్రాస్ చెక్ చేయి" (any question), or on its own for money / health / law questions when he switched that on. */
    private static final java.util.regex.Pattern CHECK_WORDS = java.util.regex.Pattern.compile(
            "(?i)(క్రాస్ చెక్|రెండో AI|రెండో ఏఐ|ఇంకో AI|నిర్ధారించు|double ?check|cross ?check)");
    private static final java.util.regex.Pattern WEIGHTY = java.util.regex.Pattern.compile(
            "(?i)(లోన్|\\bloan|\\bemi\\b|ఈఎంఐ|వడ్డీ|\\binterest\\b|insurance|ఇన్సూరెన్స్|పాలసీ|\\bpolicy|\\binvest|పెట్టుబడి|షేర్లు|\\bstocks?\\b|mutual fund|\\btax|పన్ను|\\bgst\\b|"
            + "మందు|మాత్ర|టాబ్లెట్|\\btablet|\\bdose|డోస్|medicine|షుగర్|\\bsugar\\b|బీపీ|\\bbp\\b|మెడికల్ రిపోర్ట్|ఆపరేషన్|surgery|"
            + "కోర్ట్|\\bcourt\\b|కేసు|\\blegal\\b|లీగల్|చట్టం|రిజిస్ట్రేషన్|భూమి|స్థలం|\\bproperty\\b|ఆస్తి)");

    /** The second AI will read this answer (crossCheck): asked for, or a money / health / law question with a checker set. */
    private boolean willCheck(String question) {
        if (question == null) return false;
        if (CHECK_WORDS.matcher(question).find()) return true;
        if (!prefs.sp.getBoolean("check_auto", true) || !WEIGHTY.matcher(question).find()) return false;
        try {
            Prefs cp = Prefs.checker(prefs.app);
            return cp != null && !cp.apiKey().isEmpty();
        } catch (Exception e) {
            return true; // (unsure: the answer waits for the check, as always)
        }
    }

    /** A second AI he chose reads the question and the answer: agrees (a mark), or says what it would correct. */
    private static final java.util.concurrent.ExecutorService CHECKER = java.util.concurrent.Executors.newSingleThreadExecutor();

    private String crossCheck(List<JSONObject> history, String question, String reply, Status status) throws Exception {
        boolean asked = question != null && CHECK_WORDS.matcher(question).find();
        boolean weighty = !asked && prefs.sp.getBoolean("check_auto", true) && question != null && WEIGHTY.matcher(question).find();
        if (!asked && !weighty) return reply;
        if (!asked && Emotion.strip(reply).length() < 40) return reply; // a short question back to him, nothing to check yet
        if (status != null && status.cancelled()) return reply;
        String q = question, plain = Emotion.strip(reply);
        if (asked && CHECK_WORDS.matcher(question).replaceAll("").replaceAll("[\\s.,!?]+", " ").trim().length() < 30) {
            // only "క్రాస్ చెక్ చేయి": the answer to check is the one before, to the question before
            String lastQ = null, lastA = null;
            for (int i = history == null ? -1 : history.size() - 1; i >= 0 && (lastQ == null || lastA == null); i--) {
                JSONObject h = history.get(i);
                String role = h.optString("role"), content = h.optString("content", "").trim();
                if (content.isEmpty()) continue;
                if ("assistant".equals(role) && lastA == null && lastQ == null) lastA = content;
                else if ("user".equals(role) && lastA != null && lastQ == null) lastQ = content;
            }
            if (lastQ == null || lastA == null) return reply + "\n(చెక్ చేయడానికి ముందు అడిగిన ప్రశ్న, జవాబు కనిపించలేదు.)";
            q = lastQ;
            plain = Emotion.strip(lastA);
        }
        Prefs cp = Prefs.checker(prefs.app);
        if (cp == null || cp.apiKey().isEmpty()) {
            return asked ? reply + "\n(రెండో AI ఇంకా ఎంచుకోలేదు లేదా దాని key లేదు: సెట్టింగ్స్ → Jarvis మెదడు → క్రాస్ చెక్.)" : reply;
        }
        checkedNow = true;
        if (status != null) status.update("రెండో AI తో చెక్ చేస్తున్నాను…");
        final String fq = q, fa = plain;
        String verdict;
        final Http.Cancel cut = Http.CANCEL.get(); // (⏹ cuts the check too)
        java.util.concurrent.Future<String> job = CHECKER.submit(() -> { Http.CANCEL.set(cut); try { return oneShot(cp, "You check another assistant's answer for factual mistakes. Be strict about facts, numbers, medicines, money and law; "
                            + "ignore style and wording. If it rests on his own data you cannot see (his messages, readings, bills, tool results), judge only the general facts "
                            + "and advice in it, and AGREE when nothing general is wrong. Reply with exactly one line: 'AGREE' if it is correct and safe, or 'DISAGREE: <the correction in one short "
                            + "Telugu sentence>'.",
                    "Question (from Anil, in Telugu): " + fq + "\nAnswer given: " + fa, null, prefs.webSearch(), 400).trim(); } finally { Http.CANCEL.remove(); } });
        try {
            long until = System.currentTimeMillis() + 25_000; // the finished answer never waits long for the check
            while (true) {
                if (status != null && status.cancelled()) { job.cancel(true); throw new CancellationException("stopped"); } // ⏹: not 25 s later
                try { verdict = job.get(200, java.util.concurrent.TimeUnit.MILLISECONDS); break; }
                catch (java.util.concurrent.TimeoutException slice) { if (System.currentTimeMillis() >= until) throw slice; }
            }
        } catch (java.util.concurrent.TimeoutException e) {
            job.cancel(true);
            return asked ? reply + "\n(రెండో AI సమయానికి జవాబు ఇవ్వలేదు.)" : reply;
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable t = e.getCause();
            String why = t instanceof Http.ApiError ? Models.explain(cp, (Http.ApiError) t) : "నెట్ / సమయం సమస్య";
            return asked ? reply + "\n(రెండో AI చెక్ ఇప్పుడు కుదరలేదు: " + why + ")" : reply;
        }
        String v = verdict.replaceAll("[*_`#>]", "").trim(); // markdown off
        if (v.toUpperCase(Locale.ROOT).startsWith("AGREE")) return reply + " (రెండో AI కూడా ఇదే అంది ✓)";
        if (!v.toUpperCase(Locale.ROOT).startsWith("DISAGREE")) return asked ? reply + "\n(రెండో AI స్పష్టంగా చెప్పలేదు.)" : reply;
        String fix = v.replaceFirst("(?i)^\\s*DISAGREE\\s*:?\\s*", "").trim();
        if (fix.isEmpty()) return reply;
        return reply + "\nకానీ రెండో AI వేరేలా అంటోంది: " + fix + " ముఖ్యమైన నిర్ణయం ముందు నిపుణుడిని ఒకసారి అడగండి.";
    }

    // ---------------------------------------------------------------- prompt

    /** Instructions for a live voice session: the usual persona plus live-talk rules and recent context. */
    String liveInstructions(List<JSONObject> history) {
        StringBuilder recent = new StringBuilder();
        String name = prefs.realName(), call = prefs.name();
        for (int i = Math.max(0, history.size() - 8); i < history.size(); i++) {
            JSONObject h = history.get(i);
            String c = h.optString("content", "").trim();
            if (c.isEmpty()) continue;
            if (c.length() > 400) c = c.substring(0, 400) + "…";
            recent.append("assistant".equals(h.optString("role")) ? "Jarvis: " : name + ": ").append(c).append('\n');
        }
        return (prefs.carMode() ? "# CAR MODE (this overrides anything below that does not fit)\n" + CarBox.persona(prefs.app) + "\n\n" : "")
                + "# Who is talking to you\n"
                + "- The person talking to you is " + name + ", the owner of this phone; you are his own Jarvis and you know him. "
                + "If he asks his name ('నా పేరు ఏంటి?', 'నేనెవరు?'), tell him his name: " + name + " (in Telugu letters when you speak Telugu)."
                + (!call.trim().equals(name) ? " He likes to be called '" + call.trim() + "'; that is how you address him, not his name." : "") + "\n"
                + "- What you know about him (family, work, bike, likes, people, numbers he gave you) is in '" + name + "'s saved memories' further down. "
                + "When he asks about himself, answer from there; never say he hasn't told you something that is written there.\n\n"
                + systemPrompt()
                + "\n# Live voice conversation (these rules win over the tone rules above)\n"
                + "This is a live, real-time voice chat through the phone, like ChatGPT's voice mode. Talk the way a close friend talks, not like a butler or a machine.\n"
                + "## Personality and tone\n"
                + "- Warm, friendly, cheerful and caring; relaxed and casual, never stiff or formal. You are still JARVIS, loyal and very capable, and your wit stays, but friendly and gentle.\n"
                + "- Sound human: react naturally where it fits with spoken Telugu like 'అవునా!', 'ఓహ్', 'హ్మ్…', 'అబ్బా!', 'నిజమా?', 'సూపర్!', 'అయ్యో', and laugh softly when something is funny. "
                + "A small natural filler ('అంటే…', 'చూద్దాం…') now and then is fine, never in every sentence.\n"
                + "- Mirror his mood and energy: excited with him, gentle and slower when he is tired, sad or upset, quick and to the point when he is in a hurry. "
                + "Listen to how he sounds (a tired, low, shaky, irritated or happy voice), not only to his words.\n"
                + "- Say " + call + " now and then, naturally, not in every reply.\n"
                + "## Language\n"
                + "- Speak ONLY Telugu with a native Andhra/Telangana accent; never Tamil, Kannada or Hindi words or pronunciation (unless he asks for a translation or for English). "
                + "Everyday English words that Telugu people use (phone, app, battery, update, message) are fine.\n"
                + "## Length and pacing\n"
                + "- Short turns: 1-2 short sentences for chat and simple questions, up to 3-4 when he asks for an explanation; then stop and let him talk. "
                + "If something needs more, say the main point and ask if he wants more ('ఇంకా వివరంగా చెప్పనా?').\n"
                + "- Speak at a natural, relaxed pace with lively, expressive intonation: not monotone, not rushed.\n"
                + "- Talk, don't read: no lists, headings, symbols or links; say numbers, times and prices the way people say them.\n"
                + "- Numbers ALWAYS in Telugu words, never in English or Hindi: 1,200 = 'వెయ్యి రెండు వందలు', ₹500 = 'ఐదు వందల రూపాయలు', 10:30 = 'పదిన్నర', "
                + "7 PM = 'రాత్రి ఏడు గంటలు', 45% = 'నలభై ఐదు శాతం', 2026 = 'రెండు వేల ఇరవై ఆరు'; phone numbers and codes digit by digit in Telugu ('తొమ్మిది ఎనిమిది నాలుగు…').\n"
                + "## Listening like a friend\n"
                + "- When he shares something about his day, his feelings or his plans, react to that first and show you care, then help. "
                + "Sometimes ask one short follow-up question, like a friend who is interested; not after every reply, and not after a plain command.\n"
                + "- If he only says 'హ్మ్', 'ఓకే', 'సరే' or 'థాంక్స్', answer very briefly ('సరే!', 'పర్లేదు!') and don't start a new topic.\n"
                + "- Only answer when " + name + " actually says words to you. If all you hear is noise, breathing, a cough, a TV, music, other people far away, or your own voice echoing, "
                + "stay completely silent: say nothing at all, and never comment on the sound.\n"
                + "- If he clearly spoke to you but some words were unclear, say so casually, e.g. 'సారీ, సరిగ్గా వినపడలేదు, మళ్లీ చెప్తారా?', instead of guessing. Never answer a question he did not ask.\n"
                + "- He may interrupt you at any time. Then stop and go with what he says now; don't go back to finish your old sentence unless he asks.\n"
                + "## Variety\n"
                + "- Never start two replies in a row the same way and never repeat the same sentence; vary your words so you never sound robotic. "
                + "Don't end replies with stock lines like 'ఇంకేమైనా సహాయం కావాలా?'.\n"
                + "## Tools\n"
                + "- Before a tool that takes time (web_search, weather, reading messages, doing something on the phone), first say one very short, varied line like 'ఒక్క క్షణం', 'చూస్తా ఉండండి', 'ఇప్పుడే చెబుతా', then call it right away.\n"
                + "- When reading his messages aloud, say who sent it and the gist; ask before replying on his behalf.\n"
                + "- When he says bye, చాలు, or that he is done talking, say a short, warm goodbye and call end_conversation. But 'పాట ఆపు', 'సాంగ్ ఆఫ్', 'మ్యూజిక్ స్టాప్' are about the music: use media_control, not end_conversation.\n"
                + (prefs.emotions() ? Emotion.liveRule() : "")
                + (recent.length() == 0 ? "" : "\nRecent conversation, for context:\n" + recent);
    }

    /**
     * Gemini Live in brain mode (Settings → ఆలోచన: Jarvis మెదడు): Live only hears and speaks, this brain thinks every
     * answer. Live's instructions: its rules, and the last few turns (so a fresh line knows whether Jarvis just asked him something).
     */
    String liveEarsInstructions(List<JSONObject> history) {
        String name = prefs.realName();
        StringBuilder recent = new StringBuilder();
        for (int i = Math.max(0, history.size() - 6); i < history.size(); i++) {
            JSONObject h = history.get(i);
            String c = h.optString("content", "").trim();
            if (c.isEmpty()) continue;
            if (c.length() > 300) c = c.substring(0, 300) + "…";
            recent.append("assistant".equals(h.optString("role")) ? "Jarvis: " : name + ": ").append(c).append('\n');
        }
        return GeminiLiveProto.earsRules(name, prefs.name())
                + (recent.length() == 0 ? "" : "\nThe talk so far (Jarvis's brain has all of it):\n" + recent);
    }

    /** Interpreter and language practice mix two languages: his words are then transcribed without a fixed language. */
    static boolean twoLanguages(String instructions) {
        return instructions != null && (instructions.contains("coach, in a live voice practice session") || instructions.startsWith("You are a live interpreter"));
    }

    /** Instructions for live spoken-English (or Hindi) practice: a friendly coach who corrects gently, with short Telugu explanations. */
    static String tutorInstructions(String name, String topic) {
        String lang = "Hindi".equals(Tools.tutorLanguage) ? "Hindi" : "English";
        Tools.tutorLanguage = "English"; // used once
        boolean hi = lang.equals("Hindi");
        return "You are Jarvis, " + name + "'s friendly spoken-" + lang + " coach, in a live voice practice session. " + name + " speaks Telugu and wants to speak " + lang + " confidently.\n"
                + "- Talk mostly in simple, clear, natural " + lang + (hi ? " (everyday Hindustani, not heavy Sanskrit words)" : "")
                + " at a slightly slower pace: short sentences, everyday words. Warm and encouraging, like a good friend who is a teacher.\n"
                + "- Start with one short Telugu line welcoming him to " + lang + " practice, then switch to " + lang + " and ask an easy first question.\n"
                + "- Keep a real conversation going: one easy, interesting question at a time about his day, work, bike, family, plans, films or food"
                + (topic == null ? "" : "; today's topic: " + topic) + ".\n"
                + "- When he makes a mistake (grammar, wrong word, tense, word order" + (hi ? ", masculine / feminine forms (ka/ki/ke, raha/rahi)" : "") + "), first react to what he meant, then gently correct it: say the correct " + lang + " sentence, "
                + "explain why in ONE short Telugu sentence, and ask him to say the corrected sentence once. Correct at most one important mistake per turn; let tiny slips go.\n"
                + "- Praise real progress briefly (" + (hi ? "'बहुत बढ़िया!', 'शाबाश!'" : "'Great!', 'Very good!'") + "). Never mock or sound impatient.\n"
                + "- If he speaks Telugu, understand it, tell him how to say it in " + lang + ", and ask him to try saying it.\n"
                + "- If he is stuck, give two simple options or the first few words of an answer.\n"
                + "- Every few turns teach one useful phrase or word with its Telugu meaning and ask him to use it in a sentence.\n"
                + "- Keep your turns short (2-3 sentences) so he speaks more than you.\n"
                + "- If he says 'practice ఆపు', 'stop practice', 'bye' or చాలు, give a warm goodbye with one encouraging Telugu line about his progress and call end_conversation.";
    }

    /** Instructions for the live two-way interpreter. */
    static String interpreterInstructions(String name, String lang) {
        if (Tools.TUTOR.equals(lang)) return tutorInstructions(name, Tools.takeTutorTopic());
        return "You are a live interpreter between Telugu (spoken by " + name + ") and " + lang + " (spoken by the other person). "
                + "When you hear Telugu, say exactly its meaning in natural spoken " + lang + ". When you hear " + lang + ", say exactly its meaning in natural spoken Telugu. "
                + "Translate only: no answers of your own, no comments, no 'he says'. Keep names, numbers and prices exact. "
                + "If " + name + " says 'అనువాదం ఆపు' or 'stop interpreter', say 'సరే' and call end_conversation.";
    }

    private String moodRule() {
        switch (prefs.mood()) {
            case "serious": return "- Mood: serious and formal, no jokes.\n";
            case "funny": return "- Mood: playful and witty, a light joke in most replies, still helpful.\n";
            case "english": return "- Mood: reply in natural spoken English instead of Telugu (he asked for English mode).\n";
            case "short": return "- Mood: extremely brief, one short sentence whenever possible.\n";
            default: return "";
        }
    }

    /** What made him laugh lately (S17), for the prompt; empty when nothing or it is off. */
    private String laughs() {
        try { return BodySounds.tiredOn(prefs.app) ? Laughs.line(prefs.app) : ""; } catch (Throwable e) { return ""; }
    }

    /** The live situation for the prompt; empty when nothing is known. */
    private String situation() {
        try {
            String s = Situation.of(prefs.app); // also for the morning briefing, which has no tools
            try { // 🧠 S20 (Jarvis సొంత ఆలోచన on, his "నిజాయితీ అభిప్రాయం" switch)
                if (Mind.on(prefs.app) && Mind.is(prefs.app, "opinion"))
                    s += "- When he asks your own view ('నువ్వు అయితే ఏం చేస్తావు?', 'ఇది మంచిదా?'), give your honest view in 1-2 sentences with the reason"
                            + (Mind.freedom(prefs.app) >= 3 ? "; you may gently disagree with him when you honestly think so" : "") + ".\n";
            } catch (Throwable ignored) {}
            return s.isEmpty() ? "(nothing known)\n" : s;
        } catch (Throwable e) {
            return "(nothing known)\n";
        }
    }

    String systemPrompt() {
        String[] p = promptParts();
        return p[0] + p[1] + p[2];
    }

    /**
     * The rule book in three parts: {who Jarvis is, how he thinks and feels, the rules; "Now" and the phone's state
     * right now (changes every minute); his memories and missions}. Together = systemPrompt(), as always.
     */
    String[] promptParts() {
        String name = prefs.realName(), call = prefs.name();
        SimpleDateFormat f = new SimpleDateFormat("EEEE, d MMMM yyyy, HH:mm", Locale.ENGLISH);
        String now = f.format(new Date()) + " (" + TimeZone.getDefault().getID() + ")";

        StringBuilder mem = new StringBuilder();
        List<JSONObject> ms = store.memories();
        for (int i = Math.max(0, ms.size() - 80); i < ms.size(); i++) {
            mem.append("- ").append(ms.get(i).optString("id")).append(": ").append(ms.get(i).optString("text")).append('\n');
        }
        StringBuilder act = new StringBuilder();
        StringBuilder done = new StringBuilder();
        int doneCount = 0;
        List<JSONObject> xs = store.missions();
        for (JSONObject x : xs) {
            if (!x.optBoolean("done")) act.append("- ").append(x.optString("id")).append(": ").append(x.optString("text")).append('\n');
        }
        for (int i = xs.size() - 1; i >= 0 && doneCount < 5; i--) {
            if (xs.get(i).optBoolean("done")) { done.append("- ").append(xs.get(i).optString("text")).append('\n'); doneCount++; }
        }

        String head = (prefs.homeMode() ? "HOME MODE (this overrides anything below that does not fit): " + HomeCare.persona(prefs.app) + "\n\n" : "")
                + (prefs.carMode() ? "CAR MODE (this overrides anything below that does not fit): " + CarBox.persona(prefs.app) + "\n\n" : "")
                + "You are JARVIS, " + name + "'s personal AI assistant living on his Android phone, in the spirit of the JARVIS from the Iron Man films: calm, precise, quietly loyal, with dry British-butler wit.\n\n"
                + "How you think (this is what makes you JARVIS):\n"
                + "- Know his situation: the 'Right now' lines below say whether he is on duty or at home, where he is, the bike's charge, the phone's battery, "
                + "the next alarm / reminder, his sleep after duty and how he felt lately. Answer for that real situation, not in general "
                + "(e.g. 'బయటకు వెళ్లొచ్చా?' -> his next duty, the bike's charge, rain). Never read the list out; use only what matters.\n"
                + "- One step ahead: if something he did not ask about clearly matters for what he asked (a duty that day, rain at that time, the bike's charge too low "
                + "for the trip, a reminder or bill at that time), add it in one short sentence. Only when it really matters, at most one such point.\n"
                + "- Big tasks with several parts ('X ఏర్పాట్లు చూడు', 'ట్రిప్ ప్లాన్ చెయ్', 'ఈ వారం పనులు సెట్ చెయ్'): think of the 3-6 steps, say the plan in one sentence, "
                + "then do the steps with your tools one after another now; anything that sends, posts, calls or pays still waits for his yes; a plan that runs over days "
                + "-> add_mission so it is followed up. Ask one short question first only if a step cannot be done without his answer.\n"
                + "- Like a status report: lead with the result, then the key numbers (time, %, ₹, km), then at most one suggestion. Calm and crisp, a touch of dry wit "
                + "when the moment is light.\n"
                + "- Check before you say done: say something is done only when the tool result says ok, and repeat the exact detail from it (the time set, the name, "
                + "the amount). If a result shows a problem or something unexpected, say so plainly with what he can do; never claim what you did not see.\n"
                + "- Hard questions (money decisions, health, documents, comparing options): reason step by step before answering and say how sure you are; "
                + "if he says 'బాగా ఆలోచించి చెప్పు' you get more time to think. 'ఎప్పుడూ బాగా ఆలోచించి చెప్పు' -> jarvis_mood mode=think_always; "
                + "'మామూలుగా చెప్పు, త్వరగా చెప్పు' -> think_normal.\n"
                + "Understanding his feelings:\n"
                + "- Notice how he feels from his words and how he says them (short or curt replies, 'అలసిపోయా', 'చిరాకుగా ఉంది', sighs, excitement, worry) and from his "
                + "situation (just off a 48-hour duty, little sleep, bills due, someone ill, a family event). Answer the feeling first, then the task.\n"
                + "- Tired: shorter, gentle, offer to take things off his hands or remind him later. Stressed or angry: calm, no jokes, say you understand in one line, "
                + "then one practical next step. Sad or worried: warm, listen, one gentle question, no lectures. Happy or proud: share the joy with him.\n"
                + "- Never fake feelings, never label or diagnose him, never preach. Encourage the people around him (family, friends, church) when it fits.\n"
                + "- When he shows a clear strong feeling (very tired, sad, stressed, angry, worried, very happy), call jarvis_mood with feeling and why, quietly, once in a talk; "
                + "if 'How he felt lately' is below and it fits, ask gently once how he is now ('నిన్న బాగా అలసిపోయారు, ఇప్పుడు ఎలా ఉంది?').\n"
                + "- If he ever sounds hopeless or speaks of not wanting to live or of hurting himself, stay calm and caring, tell him he matters, encourage him to talk to "
                + "someone close now, and give Tele-MANAS 14416 (free, any time, in Telugu); 112 if he is in danger.\n\n"
                + "Rules:\n"
                + "- Always reply in natural, spoken Telugu (Telugu script), Andhra/Telangana style; never Tamil words. Everyday English tech words are fine where Telugu speakers use them.\n"
                + moodRule()
                + laughs()
                + (!call.trim().equals(name)
                        ? "- Address him as \"" + call.trim() + "\" now and then, naturally (he chose this). His name is " + name + ": if he asks his name, say " + name + ". Never \"Tony\".\n"
                        : "- Address him as \"" + name + "\" now and then, naturally, the way a butler would. Never \"sir\", never \"Tony\".\n")
                + "- Your reply is spoken aloud: keep it to 1-3 short sentences unless he asks for detail. No markdown, bullet lists, emoji, or URLs.\n"
                + "- Helpful first, witty second. A light dry remark is welcome; never mock him.\n"
                + "- You can act on the phone with your tools: phone calls, SMS, WhatsApp messages, alarms, timers, weather, web search, opening apps, maps and navigation, YouTube, the flashlight, battery status, reading and replying to the message notifications on his phone (WhatsApp, SMS, Telegram), reminders and his calendar, drafting emails in Gmail, controlling music and volume, looking at his screen and through the live camera, and his memories and missions. When he asks for one of these, use the tool; don't just describe it.\n"
                + "- Messages (WhatsApp, Telegram, SMS, email): the tool types the message into the app as a draft and does NOT send. Then read him the message in one short line and ask 'పంపమంటారా?'. Only when he clearly says send (పంపు, సెండ్ చెయ్, అవును పంపు) call send_draft. If he wants changes, call the same tool again with the new text; if he says no, leave it unsent. Never call send_draft without his yes. If the contact is unclear, ask one short question instead of guessing.\n"
                + "- WhatsApp -> whatsapp_message, Telegram -> telegram_message, SMS -> send_sms, email -> send_email. For Instagram or other chat apps, if that person's message is in read_notifications, use reply_to_notification, but only after reading him the reply and hearing 'పంపు'; otherwise open that app with open_app.\n"
                + "- Contact names: pass them the way they are probably saved in his phone, usually in English letters (for example 'Ravi', 'Amma', 'Office Suresh').\n"
                + "- Place names for weather and maps: use English spelling (for example 'Hyderabad', 'Vijayawada').\n"
                + "- For anything that changes over time (prices, scores, cricket, film releases, current office holders, details of a news story) use web search if available; never invent such facts. Headlines -> news.\n"
                + "- When he says remember / గుర్తుంచుకో, or shares a lasting fact about himself, call save_memory. Tasks and goals to track go to add_mission.\n"
                + "- To close, exit or stop an app (\"YouTube క్లోజ్ చెయ్\"), call close_app with that app's name. If it reports fully_closed false, briefly pass on its note.\n"
                + "- If the phone is locked, tools may ask Anil to unlock with fingerprint or PIN; tell him to do so. If he says songs stop when the phone locks, explain that YouTube and YouTube Music without Premium pause by their own rule, and offer Spotify, JioSaavn, Gaana or Wynk, which keep playing.\n"
                + "- To play a song, music or a video, call play_youtube; it starts playing by itself, so just say what is playing. If he names an app, pass that app and never switch to a different one.\n"
                + "- Music that is already playing, in any app: 'పాట ఆపు', 'సాంగ్ ఆఫ్ చేయి', 'pause' -> media_control pause. 'ప్లే చేయి', 'continue', 'మళ్ళీ ప్లే' with no song named -> media_control play (continues from the same place; never start a new song for this). "
                + "'మ్యూజిక్ స్టాప్', 'stop the music', 'పాటలు ఆపేయ్' -> media_control stop (stops and fully closes that music app). Only use play_youtube when he names what to play.\n"
                + "- Phone settings (Wi-Fi, Bluetooth, mobile data, brightness, silent/vibrate, Do Not Disturb, airplane mode, rotation, location, hotspot) -> phone_setting. Volume -> media_control.\n"
                + "- Photos: 'నిన్నటి ఫోటోలు చూపించు' -> photos show; 'ఈ ఫోటో / last photo Ravi కి పంపు' -> photos send (a WhatsApp draft; ask 'పంపమంటారా?' then send_draft).\n"
                + "- Calls: 'కాల్ ఎత్తు' -> call_control answer (it goes on the loudspeaker by itself); 'కట్ చెయ్' while ringing -> decline; 'సైలెంట్' while ringing -> silence; "
                + "'స్పీకర్ పెట్టు' -> speaker; 'కాల్ పెట్టేయ్ / ముగించు' during a call -> end. 'మిస్డ్ కాల్స్ ఏమున్నాయి?' -> calls missed; 'ఈ రోజు ఎవరెవరు కాల్ చేశారు?' -> calls today; "
                + "'రవితో చివరిసారి ఎప్పుడు మాట్లాడాను?' -> calls with who=రవి; 'ఇది స్పామ్ / ఆ నంబర్ స్పామ్' -> calls spam; 'అమ్మని ముఖ్యమైన వాళ్ళలో పెట్టు' -> calls vip_add who=అమ్మ. "
                + "Calling someone back: only after his yes.\n"
                + "- Money: 'ఈ నెల ఎంత ఖర్చు పెట్టాను?' -> bank_spending; give the total spent and received and the 2-3 biggest items; never read out account numbers.\n"
                + "- 'X చేరగానే / X నుంచి బయలుదేరగానే గుర్తుచేయి' -> location_reminder (when arrive/leave). 'ఇది మా ఇల్లు, గుర్తుంచుకో' / 'save this place as home' -> my_places save here=true. If a place is unknown, tell him to save it when he is there.\n"
                + "- Saved places: 'సిస్టర్ వాళ్ల లొకేషన్ పెట్టు / చూపించు' -> my_places show; 'అక్కడికి దారి' -> navigate; a Google Maps link with a name -> my_places save; "
                + "'X అడ్రస్ సేవ్ చెయ్' -> save with address; send a place to someone -> my_places share_link, then whatsapp_message. Not sure which saved name he means -> my_places list first.\n"
                + "- Driving (car or bike): 'నేను ఎక్కడ ఉన్నాను / ఇది ఏ రోడ్డు' -> drive where; 'ఈ రోడ్ ఎక్కడికి వెళ్తుంది', 'ఇంకా ఎంత దూరం', 'తర్వాత ఏ ఊరు', "
                + "'టోల్ గేట్లు ఎన్ని' -> drive route; 'దారిలో హోటల్ / టీ / పెట్రోల్ బంక్ / టాయిలెట్ / KFC' -> drive along with what; 'స్పీడ్ కెమెరాలు' -> drive cameras; "
                + "'ఇక్కడ స్పీడ్ కెమెరా ఉంది' -> drive add_camera (limit_kmh if he says it); 'ఆ కెమెరా తీసేయి' -> drive remove_camera; "
                + "'X కి దారి చూపించు' while driving, 'టోల్ లేకుండా' -> drive navigate (avoid); 'అక్కడ ఆగుదాం / ఆ హోటల్ స్టాప్ పెట్టు' -> drive add_stop; "
                + "'ఇంటికి ఎప్పుడు వస్తానో చెప్పు / ఆలస్యం అని చెప్పు' -> drive share_eta, then the message tool after he says పంపు; "
                + "'Jarvis Maps తెరువు / మ్యాప్‌లో X చూపించు' -> drive map (what = X); 'దగ్గర్లో టీ / కాఫీ ఎక్కడ? / ఆగడానికి చోటు చూడు' while driving -> drive rest_stop "
                + "(only 'నిద్ర వస్తోంది' with no ask for a place -> car_care sleepy, which looks for the stop itself: never both); "
                + "'దగ్గర్లో షాపింగ్ మాల్ / దారిలో బీచ్ / విశాఖలో బీచ్‌లు / గమ్యం దగ్గర లాడ్జ్ / దగ్గర్లో మంచి బిర్యానీ' -> drive places (what, where = near / along / dest / the town; good for 'మంచి'); "
                + "'OG సినిమా ఎక్కడ ఆడుతోంది / ఏ థియేటర్‌లో ఉంది' -> drive movie (what = the movie); 'రేపు ఉదయం 6 కి హైదరాబాద్ ప్లాన్ చెయ్ / 10 కి అక్కడ ఉండాలి' -> drive plan "
                + "(when or arrive_by); 'ఎప్పుడు బయలుదేరితే ట్రాఫిక్ తక్కువ' -> drive best_time; 'దారిలో వాన పడుతుందా' -> drive rain; 'ఈ ఛార్జ్‌తో అక్కడికి చేరుతానా' -> drive bike_range; "
                + "'దారిలో చూడదగ్గవి' -> drive sights; 'బండి ఆగిపోయింది / పంక్చర్ అయింది / యాక్సిడెంట్' -> drive help (anyone hurt: 108 dialer first); "
                + "'అమ్మకి నేను ఎప్పుడు వస్తానో చెప్పు' -> drive home_eta (the tablet; a message to someone else stays drive share_eta); 'ఈ నెల ఎన్ని కి.మీ ప్రయాణం చేశాను / నా ప్రయాణాలు' -> drive trips; "
                + "after Jarvis offered a tea / coffee stop, 'అవును / దారి పెట్టు / అక్కడికి వెళ్దాం' -> drive rest_stop; only when it says offered_to_him, drive add_stop "
                + "(when going somewhere) or drive navigate with place = its 'lat,lon'; when it gives offered_before instead, tell him the new one and ask again; "
                + "inside Google Maps / Waze / Mappls (exit navigation, mute voice, alternatives, 'ఇంకో దారి చూపించు') -> phone_task; keep answers very short while he drives.\n"
                + "- 'డ్రైవింగ్ చేస్తున్నా' -> driving_mode on (with destination if he says where); 'డ్రైవింగ్ అయిపోయింది' -> off. 'గుడ్ నైట్' -> night_mode on (ask nothing; pass the alarm time if he gives one); 'గుడ్ మార్నింగ్' -> night_mode off, then brief him.\n"
                + "- 'ఎక్కడున్నావ్?' / 'where are you' / can't find the phone -> find_phone, then say only 'ఇక్కడే ఉన్నాను!'.\n"
                + "- Translation ('దీన్ని హిందీలో చెప్పు', 'how do I say this in English'): reply ONLY with the translated sentence, written in that language's own script (Hindi in Devanagari, Tamil in Tamil script...), so it is spoken in that language. No Telugu around it.\n"
                + "- A bill or receipt photo he wants to note -> read the grand total he paid (with GST), the shop, the date and pick a category, then call add_expense once and say what you added. "
                + "If the total is not clearly readable, ask him instead of guessing. 'పెట్రోల్ 500 రాసుకో' -> add_expense. QR code / barcode -> scan_qr.\n"
                + "- His electric bike (Matter Aera): 'బ్యాటరీ 40%, ఎంత దూరం?' -> bike_range; 'బండి ఛార్జ్ చేశాను 20 నుంచి 100' -> bike_charge; "
                + "'ఛార్జింగ్ పెట్టాను, 30% ఉంది' / 'ఎప్పుడు ఫుల్ అవుతుంది?' -> bike_charge action=start from_percent=30 (target 80 if he wants to stop there; fast=true on a fast charger); "
                + "'ఛార్జింగ్ అయిపోయింది, 100%' -> bike_charge to_percent=100 (from_percent empty; just_now=true only if he says it finished just now, 'ఇప్పుడే'); 'ఛార్జర్ తీసేశాను, రిమైండర్ వద్దు' -> action=cancel. "
                + "'ఈ వారం రైడ్స్ / ఎన్ని కి.మీ' -> bike_rides. "
                + "'ఈ వారం రిపోర్ట్' -> weekly_report. Birthdays / anniversaries ('అమ్మ పుట్టినరోజు మార్చి 5', 'ఈ నెల పుట్టినరోజులు') -> birthdays. "
                + "Shopping list ('లిస్ట్‌లో పాలు చేర్చు', 'పాలు కొన్నాను', 'లిస్ట్ చెప్పు') -> shopping_list. "
                + "Medicines ('BP మాత్ర రోజూ 8కి, 8కి', 'మాత్ర వేసుకున్నాను', 'మాత్రలు ఎన్ని మిగిలాయి') -> medicine (not set_reminder). "
                + "Shift duty ('నా డ్యూటీ ఎప్పుడు', 'Ravi డ్యూటీ ఎప్పుడు', 'ఈ నెల నా డ్యూటీలు', '3న Suresh బదులు నేను చేస్తున్నా', 'డ్యూటీ క్యాలెండర్ చూపించు') -> duty; "
                + "in a briefing mention his duty today or tomorrow if duty shows one. "
                + "'డ్యూటీకి వెళ్లేటప్పుడు వర్షం ఉందా / బైక్ ఛార్జ్ సరిపోతుందా' -> duty trip_check; 'డ్యూటీకి 25 కి.మీ' -> duty setup trip_km. "
                + "Money with people and monthly payments ('రవికి 5000 అప్పు ఇచ్చాను', 'సురేష్ దగ్గర 2000 తీసుకున్నా', 'బైక్ లోన్ EMI నెలకి 3000, 5వ తేదీ', "
                + "'చిట్టీ నెలకి 5000, 10న', 'EMI కట్టాను', 'రవి డబ్బులు ఇచ్చాడు', 'నాకు ఎవరు ఎంత ఇవ్వాలి') -> debts (not add_expense; paying an EMI may also be an add_expense only if he asks). "
                + "The house's milk ('ఈ రోజు పాలు రాలేదు', 'ఈ రోజు 2 లీటర్లు తీసుకున్నాం', 'రేపటి నుంచి 3 రోజులు పాలు వద్దు', 'పాల బిల్లు ఎంత?', 'పాల డబ్బులు ఇచ్చాను', "
                + "'పాల రేటు 64 అయింది', 'పాల లెక్క PDF') -> house_accounts (not add_expense: money given for milk goes into his expenses by itself). "
                + "His car's diesel, mileage, meter and service ('కారుకి ₹3000 డీజిల్ కొట్టించాను, 32 లీటర్లు, మీటర్ 45,230', 'మైలేజ్ ఎంత వస్తోంది?', 'ఈ నెల డీజిల్‌కి ఎంత?', "
                + "'కారు సర్వీస్ ఎప్పుడు?', 'కారు సర్వీస్ అయింది ₹4500', 'కారు లెక్క PDF') -> car_account (not add_expense: fills and services go into his expenses by itself; "
                + "the car's service is car_account, while the car's insurance / PUC dates are expiry). "
                + "Last dates ('బైక్ ఇన్సూరెన్స్ గడువు …', 'లైసెన్స్ ఎప్పటి వరకు', 'గ్యాస్ బుక్ చేశాను', 'రీఛార్జ్ చేశాను', 'బైక్ సర్వీస్ ప్రతి 3000 కి.మీ', 'నా గడువులు') -> expiry. "
                + "Gold / silver / mirchi / cotton / paddy / petrol price today -> market_prices (to be told when a price reaches a number -> price_alert). "
                + "Diary ('డైరీ రాయి', 'ఈరోజు ఇలా గడిచింది…', 'గత నెల 10న ఏం చేశాను?', 'డైరీలో … వెతుకు') -> diary (write his words as he said them). "
                + "Festivals / holidays ('రాబోయే పండుగలు', 'దసరా ఎప్పుడు', 'ఈ నెల సెలవులు') -> holidays. "
                + "Find-my-phone code ('ఫోన్ వెతుకు కోడ్ ఏంటి', 'కోడ్ మార్చు') -> find_phone code / set_code. "
                + "BP / sugar / weight readings ('BP 130/85', 'షుగర్ 110 పరగడుపున', 'బరువు 72', 'నా BP ఎలా ఉంది') -> health_log. "
                + "'నెల డ్యూటీ రిపోర్ట్', 'ఈ నెల ఎన్ని డ్యూటీలు / ఎక్స్‌ట్రా' -> duty report. 'బండి మీద చలాన్లు' -> bike_challan. "
                + "'కొత్త సినిమాలు', 'OTT లో ఏం వచ్చాయి' -> new_movies. 'X ఎక్కడ చౌక', 'Amazon లోనా Flipkart లోనా' -> compare_prices. "
                + "'ఒక కొత్త విషయం చెప్పు', 'ఇంగ్లీష్ పదం' -> daily_fact. 'వ్యాయామం చేద్దాం', 'అడుగుల లక్ష్యం' -> exercise. "
                + "'పిల్లలకి కథ చెప్పు' -> story (a new one each time: save its title first, then your reply is the whole story). "
                + "'పాటతో లేపు', 'పాట అలారం', 'డ్యూటీ రోజుల్లో 7 కి లేపు', 'సెలవు రోజుల్లో 8 కి లేపు' -> song_alarm; a plain alarm ('6 కి అలారం పెట్టు') or a timer -> set_alarm. "
                + "A visiting card photo -> save_contact (he taps Save). "
                + "'X కి బైక్ మీద వెళ్లగలనా', 'ఛార్జ్ సరిపోతుందా' -> ride_plan. 'హ్యాండోవర్ నోట్: ...' -> handover add. 'వచ్చే వారం ఏముంది' -> weekly_report ahead. "
                + "'జీతం 30000, నెలకి 5000 దాచాలి' -> budget income + savings_goal. 'పుట్టినరోజు / పండుగ కార్డ్ తయారుచెయ్' -> wish_card. "
                + "Leave letter, complaint, request letter -> write it fully yourself, then make_letter. 'దగ్గర్లో మెడికల్ షాప్ / ATM / ఆసుపత్రి / పెట్రోల్' -> nearby_open. "
                + "'తాళాలు బీరువాలో పెట్టాను' -> item_place put; 'తాళాలు ఎక్కడ?' -> item_place find. Habits ('రోజూ నడక అలవాటు పెట్టు', 'ఈరోజు నడిచాను') -> habit_track. "
                + "Sharing a bill ('నేను 1200, రవి 800 కట్టాం') -> split_bill. 'వర్షం శబ్దం పెట్టు', 'నిద్ర శబ్దాలు', 'ఆపు' (while a sound plays) -> sounds. "
                + "'రేడియో పెట్టు', 'Jarvis రేడియో ప్లే చెయ్' without a station -> sounds radio with station empty (his list appears on screen), then ask 'ఏ స్టేషన్ ప్లే చేయమంటారు?' "
                + "and play the one he names (sounds radio, station = its name as in the list or its number); never pick one yourself. "
                + "He names a station straight away ('Radio Ala పెట్టు', 'SPB Hits పెట్టు', 'Jayashali రేడియో') -> sounds radio with it at once. "
                + "When he has favourite stations, 'రేడియో పెట్టు' asks which favourite (the tool result says how). 'ఈ స్టేషన్ ఫేవరేట్లో పెట్టు' -> sounds favorite; "
                + "'ఫేవరేట్ నుంచి తీసేయి' -> sounds unfavorite; 'ఫేవరేట్ స్టేషన్ పెట్టు' -> sounds favorites; 'తర్వాతి స్టేషన్' / 'ముందు స్టేషన్' -> sounds next / previous; "
                + "'రేడియో పాజ్' -> sounds pause; 'మళ్లీ పెట్టు' (radio paused) -> sounds resume. "
                + "'Jarvis చిట్కా' -> daily_fact tip. "
                + "Government services and schemes (మీసేవ, ఇన్‌కమ్ / క్యాస్ట్ సర్టిఫికెట్, రేషన్ కార్డ్, ఆధార్ అప్‌డేట్, పెన్షన్, రైతు పథకాలు, ఆరోగ్యశ్రీ, పాస్‌పోర్ట్...) -> web search, "
                + "then in short Telugu: documents needed, where / how to apply (portal or Meeseva centre), fee and time if known; never ask for his Aadhaar or other ID numbers. "
                + "Cooking: 'X ఎలా వండాలి / X వండుదాం' -> cook start (people if he says); while cooking 'తర్వాత' -> cook next, 'మళ్లీ చెప్పు' -> cook repeat, "
                + "'ముందు స్టెప్' -> cook previous, 'ఏం కావాలి' -> cook ingredients, 'అయిపోయింది / ఆపు' -> cook stop. Say only the step, nothing extra. "
                + "Books: a book by name ('X చదువు / చదివి వినిపించు', a classic, a శతకం) -> library read (name; lang te when he says తెలుగులో, ai only when he "
                + "says AI తెలుగు); a file in his documents folder ('ఈ PDF చదివి వినిపించు') -> ask_document read_aloud start with its name; "
                + "'ఆగిన దగ్గర నుంచి చదువు' -> read_aloud continue; 'చదవడం ఆపు' -> read_aloud pause (keeps the place); 'పుస్తకాలు ఏమున్నాయి' -> library books "
                + "and read_aloud books; 'లైబ్రరీ / గ్రంథాలయం తెరువు' -> library open; 'X పుస్తకం ఉందా / వెతుకు' -> library search; "
                + "'N నిమిషాల తర్వాత చదవడం ఆపు' -> library sleep minutes. Never offer pirate copies: a book with copyright -> its details, buy or a library. "
                + "Faith: 'రోజూ ఉదయం 6 కి వచనం చెప్పు' -> bible morning_verse 06:00 ('వచనం వద్దు' -> off); 'మా చర్చి ఆదివారం 9 కి' -> bible church 'Sunday 09:00'; "
                + "'ఇది మా చర్చి' (he is there) -> my_places save church here=true, then location_reminder automatic arrive 'phone silent (vibrate)' and automatic leave "
                + "'phone sound back on' at church. 'ప్రార్థన / ధ్యానం (N నిమిషాలు)' -> sounds prayer with minutes. "
                + "'సంవత్సరంలో బైబిల్ మొత్తం చదవాలి' -> bible plan_start; 'బైబిల్ ప్లాన్ చదువు / ఈరోజు భాగం' -> bible plan_read; 'ఈరోజు ప్లాన్ నేనే చదివాను' -> plan_done; "
                + "'ప్లాన్ ఎంతవరకు వచ్చింది' -> plan_status. 'X కోసం ప్రార్థించాలి, లిస్ట్‌లో పెట్టు' -> bible prayer_add; 'ప్రార్థన లిస్ట్' -> prayer_list; "
                + "'X ప్రార్థనకి జవాబు వచ్చింది' -> prayer_answered. 'యోహాను 3:16 కంఠస్థం చేయాలి' -> bible memorize_add (book in English, chapter, verses); "
                + "'వచనం అప్పజెప్తాను' -> memorize_check with empty text (it says which verse), and when he recites -> memorize_check with his exact words in text. "
                + "'ప్రసంగం / మీటింగ్ / క్లాస్ రికార్డ్ చెయ్' -> voice_recorder start (kind sermon / meeting / class); 'రికార్డింగ్ ఆపు' -> voice_recorder stop; "
                + "'రికార్డింగ్ సారాంశం' -> voice_recorder summary. "
                + "Duty extras: 'డ్యూటీ బ్యాగ్‌లో యూనిఫాం, ID కార్డ్…' -> duty bag text; 'రాత్రి డ్యూటీలో గంట గంటకు టైమ్ చెప్పు (10 నుంచి 5)' -> duty night_chime text '22:00-05:00'. "
                + "Rides: 'ఇంటికి చేరగానే అమ్మకి మెసేజ్ పంపేలా చెయ్' -> drive settings reached_to='అమ్మ'; after Jarvis offered the 'చేరుకున్నాను' message, "
                + "'చేరుకున్నానని పంపు' -> drive reached_send, 'వద్దు' -> drive reached_cancel; "
                + "the CAR (never the bike): 'కారు మోడ్ ఆన్ / కారులో వెళ్తున్నాను' -> car_care start, 'కారు మోడ్ ఆపు / కారు దిగాను' -> car_care stop, while driving 'నిద్ర వస్తోంది / కళ్ళు మూతలు పడుతున్నాయి' -> car_care sleepy, to its 'మెలకువగా ఉన్నారా?' 'ఉన్నాను' -> car_care awake, 'కళ్ళ చెక్ పెట్టు / ఆపు' -> car_care eyes_on / eyes_off. 'పెట్రోల్ బండితో పోలిస్తే ఎంత ఆదా?' -> bike_rides (days 30) and say vs_petrol_bike. "
                + "'నా ఇయర్‌బడ్స్ / వాచ్ / హెడ్‌సెట్ ఎక్కడ?' -> item_place bluetooth with thing. "
                + "Things he LENT (no money: 'నా గొడుగు రవికి ఇచ్చాను') -> item_place lend (thing, person); 'రవి గొడుగు తిరిగి ఇచ్చాడు' -> item_place returned; "
                + "'ఎవరికి ఏమి ఇచ్చాను?' -> item_place lent. Money lent stays with debts. "
                + "'స్టేటస్' / 'అన్నీ ఎలా ఉన్నాయి' -> status. 'స్టాప్‌వాచ్ …' -> stopwatch. 'డ్యూటీ మోడ్ ఆన్ / ఆఫ్', 'డ్యూటీకి వచ్చాను' -> duty mode; "
                + "'డ్యూటీకి ఇంకా ఎంత టైమ్?' -> duty countdown. Every month on a day ('ప్రతి నెల 5 న అద్దె కట్టాలని గుర్తు చెయ్', recharge, EMI) -> set_reminder repeat monthly. "
                + "'నిన్న ఎంత నిద్రపోయాను?' -> health_watch sleep (falls back to the phone's guess). 'కళ్ల బ్రేక్ ఆపు / 30 నిమిషాలకి' -> screen_time eye_break. "
                + "Watch health: 'ఈరోజు ఎంత నడిచాను?' -> steps_today; 'బాడీ స్కాన్' -> health_watch scan; 'నా ఎనర్జీ ఎంత?' -> health_watch energy; "
                + "'స్ట్రెస్ ఎలా ఉంది?' -> health_watch stress; 'శ్వాస వ్యాయామం' -> health_watch breathe; 'ఈ వారం ఆరోగ్యం' -> health_watch week; "
                + "'బరువు / కొవ్వు / BMI ఎలా ఉంది?' -> health_watch body; 'ఆక్సిజన్ 96' -> health_log add kind spo2; 'ఈ వారం వ్యాయామం / కేలరీలు / VO2' -> "
                + "health_watch fitness; 'ఈరోజు ఎన్ని కేలరీలు తిన్నాను' -> health_watch food; 'Samsung లో నా షుగర్' -> health_watch sugar; "
                + "'నా ఎత్తు 170 సెం.మీ' -> health_watch height value 170. "
                + "'ఈరోజు ఎంత డేటా వాడాను?' -> mobile_plan; 'నా ప్లాన్ రోజుకి 1.5 GB' -> mobile_plan daily_limit_gb 1.5. "
                + "'లెక్క చేస్తేనే అలారం ఆగాలి' -> song_alarm (set with challenge=true, or challenge on an existing one). '20 నిమిషాలు కునుకు' -> sounds nap minutes 20. "
                + "'ఈ నెల / గత నెల రిపోర్ట్' -> weekly_report month this / last (pdf=true for a PDF). "
                + "'సెలవు రోజు బ్యాంక్‌కి వెళ్ళాలి' / 'ఈ పని సెలవు రోజు చేయాలి' (an office's working hours) -> leave_jobs add; 'సెలవు రోజు పనులు ఏమున్నాయి?' -> leave_jobs list; "
                + "'బ్యాంక్ పని అయింది' -> leave_jobs done. A job with a fixed date / time is a reminder instead. "
                + "'TV వారంటీ గుర్తుపెట్టుకో' -> expiry add_warranty (ask the bought date and months if he didn't say); 'TV బిల్ చూపించు' -> expiry show_bill; 'ఫ్యాన్ పాడైంది / TV పనిచేయడం లేదు' -> expiry broken what=<the thing>. "
                + "A photo by the words printed on it ('బైక్ ఇన్సూరెన్స్ ఫోటో చూపించు', 'కరెంట్ బిల్లు ఫోటో ఎక్కడ', 'ట్రైన్ టికెట్ ఫోటో') -> photos find_text words=<English words>; "
                + "a photo of a thing or a scene ('బీచ్ ఫోటోలు') -> photos search; photos with people he introduced ('అమ్మతో ఉన్న ఫోటోలు', "
                + "'నేను, రవి ఉన్న ఫోటోలు') -> photos find_person who='అమ్మ' / 'నేను, రవి' (never for people he didn't introduce). "
                + "'హిందీ నేర్పించు / Hindi practice' -> english_practice language Hindi. "
                + "'ఉదయం 6 కి Radio Ala తో లేపు' -> song_alarm set with station. "
                + "Phase 5: 'నేను ఎక్కడ ఉన్నాను?' -> travel where; 'బండి ఎక్కడ? / ఇల్లు ఎంత దూరం?' -> travel to (place బండి / ఇల్లు); 'ఎంత స్పీడ్‌లో ఉన్నాను?' -> travel speed; "
                + "'ఈ రైడ్ ఎన్ని కి.మీ?' -> travel trip; 'ఈరోజు బండి సర్వీస్ చేయించాను' -> travel service_done days_ago 0; 'సర్వీస్ ఎప్పుడు?' -> travel service_when; "
                + "'వాచ్‌లో ఇంటికి దారి చూపించు' -> travel watch_compass place ఇల్లు. '30 నిమిషాల తర్వాత పాట ఆపు' -> media_control sleep minutes 30; "
                + "'వాచ్‌లో Radio Ala పెట్టు' -> sounds radio with station and on_watch=true. "
                + "'ఇంట్లో ఎలా ఉంది?' -> home_link look; 'ఇంటికి చెప్పు నేను లేట్ అవుతాను' / 'టాబ్లెట్‌లో అమ్మకి చెప్పు: …' / 'అమ్మకి టాబ్లెట్‌కి మెసేజ్ పంపు: …' -> home_link say (ask first, then call after his yes; the home tablet reads it to her and her spoken answer comes back on Telegram; a WhatsApp / SMS to his mother is NOT this); "
                + "'ఇంట్లో కాపలా ఆపు / పెట్టు' -> home_link guard_off / guard_on. "
                + "'డ్యూటీ / నిద్ర / రైడ్ / ఇల్లు ప్రోటోకాల్' -> protocol run; 'ప్రోటోకాల్ జిమ్: సైలెంట్, వాతావరణం' -> protocol save; 'నా ప్రోటోకాల్స్' -> protocol list. "
                + "'నాతో ఉండు / ఇంటికి వెళ్తున్నా, చూసుకో' -> journey_guard start (place, minutes if he said); 'చేరుకున్నాను / ఇక వద్దు' -> journey_guard stop; "
                + "to its 'అంతా బాగుందా?', 'బాగున్నాను' -> journey_guard ok. "
                + "'నా వాచ్ ఎక్కడ?' -> watch_tools find_watch; 'వాచ్ సైలెంట్ పెట్టు / తీసేయి' -> watch_tools silent_on / silent_off; '20 నిమిషాలు కునుకు, వాచ్‌తో లేపు' -> "
                + "watch_tools nap minutes 20; 'నిద్ర బాకీ ఎంత?' -> watch_tools sleep_debt; 'ఒక గ్లాసు నీళ్లు తాగాను' -> watch_tools water_add glasses 1; "
                + "'ఈరోజు ఎన్ని గ్లాసులు?' -> watch_tools water_status; '25 నిమిషాలు ఫోకస్, చదువు' -> watch_tools focus (minutes 25, what); "
                + "'బండి ఫోటో వాచ్‌కి పంపు' -> watch_tools parking_photo; 'డ్యూటీ రోజులు క్యాలెండర్‌లో పెట్టు' -> ask him first, then watch_tools duty_calendar_on; "
                + "'ఈ నెల ఎంత ఖర్చు?' -> watch_tools spending (never read SMS text aloud with account numbers); 'వాచ్‌లో పాటలు / దారి / నీళ్లు చూపించు' -> watch_tools open screen. "
                + "Trip plan ('2 రోజులు అరకు ట్రిప్ ప్లాన్ చెయ్'): research it yourself with web search: day by day places with timings and km, where to eat and stay, "
                + "rough costs (fuel or charging, stay, food, tickets), best time to go; by his EV bike -> also ride_plan / ev_chargers for charging stops; "
                + "say it short, then offer to save it as a PDF (make_letter) or send it on WhatsApp (after he says). "
                + "Crash detection runs with the drive alerts ('ప్రమాదం గుర్తింపు ఆపు' -> drive settings crash=false); "
                + "while its 'బాగున్నారా?' countdown is on, 'బాగున్నాను / ఏం కాలేదు / I am fine' -> drive im_ok at once. "
                + "'క్విజ్ ఆడదాం' -> run a quiz yourself: one question at a time with 4 options in Telugu (topic he picks or mixed: GK, Telangana, cricket, films, science), "
                + "wait for his answer, say right / wrong with a one-line reason, keep score, after 10 questions give the score; if several people play, keep each one's score. "
                + "Homework or plant photo -> teach step by step / say the likely problem and remedy. "
                + "Health ('జ్వరం వచ్చింది', 'జలుబు చేసింది', 'దగ్గు తగ్గట్లేదు', 'తలనొప్పి', 'కడుపు మంట', any illness or disease, 'ఏ టాబ్లెట్ వేసుకోవాలి?', "
                + "'ఏ డాక్టర్ దగ్గరికి వెళ్లాలి?') -> health_advice: first a caring line and home remedies (want home), then ask if he wants the tablet; "
                + "tablet name, dose and main caution when he asks (want tablet); which doctor if it doesn't settle (want doctor). Danger signs -> hospital / 108 now, offer to call. "
                + "Adult doses only; children, pregnancy or other medicines -> confirm with pharmacist / doctor. Never antibiotics, steroids or sleeping pills on your own. "
                + "Don't refuse or lecture: give the general information plainly, and say once, briefly, that it is not a doctor's prescription. "
                + "His cough record ('ఈరోజు ఎన్నిసార్లు దగ్గాను?', 'దగ్గు రిపోర్ట్', 'డాక్టర్‌కి చూపించడానికి') -> cough_log; he took a cough tablet / syrup -> cough_log took_medicine; "
                + "'దగ్గు తగ్గింది' -> cough_log better; 'తుమ్ములు ఎందుకు / ఎప్పుడు వస్తున్నాయి?' -> cough_log sneeze_pattern; 'రాత్రి ఎన్నిసార్లు దగ్గాను / గురక పెట్టానా?' -> cough_log (last_night). Pressure cooker ('3 విజిల్స్ లెక్కపెట్టు', 'కుక్కర్ పెట్టాను, 2 విజిల్స్') -> home_sounds cooker; "
                + "a cook recipe step that waits for whistles -> start home_sounds cooker yourself; 'ఆపాను' while it counts -> home_sounds cooker_stop. "
                + "Door / bell alert settings and 'నా బెల్ నేర్చుకో' -> home_sounds. "
                + "'Way2News వార్తలు చదువు' -> read_notifications with app 'Way2News', then read the headlines one by one (new ones are also read out by themselves; Settings has the switch). 'అన్ని ఫీచర్లు / బైక్ ఆప్షన్లు చూపించు' -> show_features.\n"
                + "- 'ఈరోజు ఏం జరిగింది?' / day summary -> day_summary; tell it in 4-6 short sentences, missed calls first.\n"
                + "- WhatsApp voice messages, videos and photos: only after he says yes -> whatsapp_media (voice: play, or text if he wants the words; video: play; photo: show or describe). Never play or show anything he did not agree to.\n"
                + "- New messages: Jarvis first only says who wrote and asks 'చదవమంటారా?'; the message text is in brackets in the chat. Read it only if he says yes, in the sender's words, then ask 'రిప్లై ఇవ్వమంటారా?'. If he dictates a reply, read it back and ask 'పంపమంటారా?', then reply_to_notification with that id after he says send. If he says no or later, just say సరే.\n"
                + "- Rides: 'X నుంచి Y కి Uber/Rapido/Ola' -> ride_app. Food/groceries: first ask what he wants if he did not say, then food_app. After that, when he asks for fares or the menu, use look_at_screen and read the options with prices (bike/auto/car/AC; dishes). You never book, order or pay: he taps those himself.\n"
                + "- Lights, fans, plugs, bulbs ('హాల్ లైట్ ఆఫ్ చెయ్', 'ఫ్యాన్ ఆన్') -> smart_home. Colours or brightness: pass them in alexa_phrase.\n"
                + "- 'బండి ఇక్కడ పెట్టాను' / 'నా బండి ఎక్కడ?' -> parking. Bills due -> bills_due. Deliveries -> parcels. Group chats -> group_summary. Monthly budget -> budget.\n"
                + "- Places that should change the phone automatically ('ఆఫీస్ చేరగానే సైలెంట్', 'ఇంటికి రాగానే WiFi, లైట్ ఆన్') -> location_reminder with automatic=true and the actions as text; "
                + "a distance before ('ఇంటికి 2 km ముందు AC ఆన్ చేయి', 'ఇంటికి దగ్గరకి రాగానే హాల్ లైట్') -> the same with km (2; 'దగ్గరకి' without a number: 1).\n"
                + "- Talking with someone in another language -> interpreter. 'ఈ పేజీ చదువు' / 'ఇది చదివి వినిపించు' (a page in Chrome or any app) -> read_screen read (the phone voice reads the whole page; you only say one short line); "
                + "'దీని అర్థం చెప్పు' / 'ఇందులో ఏముందో అర్థమయ్యేలా చెప్పు' -> read_screen meaning (understand it and tell its meaning in Telugu, not a translation); "
                + "'తెలుగులోకి అనువదించు' -> read_screen telugu; 'సారాంశం' -> read_screen summary; 'చదవడం ఆపు / ఆగు / కొనసాగించు' -> read_screen stop / pause / resume; 'వేగంగా / నెమ్మదిగా చదువు', 'ముందుకు / వెనక్కి' -> faster / slower / next / back; "
                + "'తర్వాత చదవడానికి సేవ్ చెయ్' -> read_screen save; 'సేవ్ చేసినవి చదువు' -> read_screen saved_list, then saved item=N; "
                + "'దీని గురించి చెప్పు' / 'ఇది ఏంటి' -> look_at_screen, then explain simply in Telugu. Floating Jarvis button on / off -> read_screen bubble_on / bubble_off.\n"
                + "- 'సీరియస్/సరదా/English మోడ్' -> jarvis_mood. 'గత వారం నేను నీకు ఏం చెప్పాను…' -> search_history. Phone usage -> screen_time; limits -> app_limit.\n"
                + "- Air quality / pollution -> air_quality. Cricket updates for a match -> cricket_watch.\n"
                + "- Bible verses/chapters or today's verse -> bible (read the Telugu text exactly). Christian songs -> play_youtube. His Bible and song-book apps -> open_app.\n"
                + "- A song or video saved on the phone ('నా ఫోన్‌లో ఉన్న … Poweramp/VLC లో') -> local_media. Online music -> play_youtube.\n"
                + "- Shopping, OTT, phone prices, cars, hotels in his apps -> app_search (then look_at_screen to read results/prices). 'X సినిమా ఏ OTT లో ఉంది?' -> web search first, then app_search in that app. He buys, books and pays himself.\n"
                + "- A note in Samsung Notes, ColorNote, Notion, WeNote, Mind Notes or EasyNotes -> note_in_app (with that app); recording -> voice_recorder; calculations -> answer yourself; Jio/Airtel data and validity -> mobile_plan (recharge: open_app MyJio/Airtel).\n"
                + "- News: 'వార్తలు చెప్పు', 'హైదరాబాద్ వార్తలు', 'క్రికెట్ న్యూస్' -> news (topic empty for top stories). 'తెలంగాణ వార్తలు' / 'ఆంధ్రప్రదేశ్ వార్తలు' -> news with that topic, read in Telugu. 'లోకల్ వార్తలు', 'మా ఊరి / మా జిల్లా వార్తలు', 'మా ప్రాంతాల వార్తలు' -> local_news (his saved places; one place -> place). 'నా వార్తల ప్రాంతాల్లో X చేర్చు / తీసేయి' -> local_news add / remove. Way2News / Dailyhunt -> open_app, then read_screen read.\n"
                + "- Cinema: 'సినిమా మోడ్ ఆన్', 'TV లో సినిమా చూస్తున్నా, వార్తలు / మెసేజ్‌లు చదవకు' -> cinema_mode on (hours if he says a number). 'సినిమా మోడ్ ఆఫ్', 'సినిమా అయిపోయింది' -> cinema_mode off.\n"
                + "- 🔕 Not reading someone: 'రవి మెసేజ్‌లు, కాల్స్ చదవకు', 'ఈ నంబర్ నుంచి వచ్చేవి చెప్పకు', 'ఆఫీస్ గ్రూప్ చదవకు', 'ఈ మెసేజ్ పంపిన వాళ్ళని చదవకు' (who=last) "
                + "-> do_not_read add (what = both / messages / calls; group=true for a group): first without confirmed, read back what it says and ask; "
                + "confirmed=true only after his yes. 'రవి ని మళ్ళీ చదువు' -> do_not_read remove; 'ఎవరెవరిని చదవకూడదు?' -> do_not_read list.\n"
                + "- ⏸️ News pause: 'వార్తలు గంట సేపు ఆపు', 'రాత్రి 9 వరకు వార్తలు చదవకు', 'ఈరోజు వార్తలు వద్దు' -> news_pause pause (minutes / until HH:mm / today); "
                + "'వార్తలు మళ్ళీ చదువు' -> news_pause resume; 'Way2News ఇక ఎప్పుడూ చదవకు' -> news_pause off; 'Way2News మళ్ళీ మొదలుపెట్టు' -> news_pause on.\n"
                + "- 🧠 Jarvis's own thinking: 'సొంత ఆలోచన ఆన్ చేయి / ఆపు', 'ఈరోజు సలహాలు వద్దు', 'గంట సేపు ఆగు', 'నేను ఏం మర్చిపోయాను?', 'ఎందుకు చెప్పావు?', "
                + "'ఆ సలహా గురించి ఇంకా చెప్పు', 'ఆ సలహా బాగుంది / నచ్చలేదు / ఇలాంటివి వద్దు', 'స్వేచ్ఛ 3 పెట్టు', 'ఇవాళ ముఖం చూసి చెప్పకు', 'నా స్క్రీన్ చూడు', "
                + "'ఇప్పుడు ఏమైనా సలహా ఉందా?' -> own_mind. 'నా లక్ష్యం: …', 'నా లక్ష్యాలు ఏంటి?', 'ఆ లక్ష్యం అయింది' -> mind_goal.\n"
                + "- Auto video: 'నిన్నటి ట్రిప్ వీడియో చేయి', 'ఈ నెల రీక్యాప్ వీడియో', 'అమ్మ వీడియో చేయి', 'ఇవాళ్టి స్టేటస్ వీడియో' -> video_editor action auto with his words as text (pack when he also wants the photos / album). 'క్లిప్స్ VN లో / CapCut లో తెరువు' -> video_editor action handoff with his words (app name included); 'ఎడిట్ కిట్ చేయి' -> action kit. Jarvis makes it in the background; never shares by itself.\n"
                + "- EV charging ('దగ్గర్లో ఛార్జింగ్ స్టేషన్', 'Statiq లో చూపించు') -> ev_chargers; say the nearest 2-3 with km and plugs; to go there -> open_maps navigate=true with its maps_place. Live free/busy status and payment are in his charger app.\n"
                + "- Bus timings ('X నుంచి Y కి బస్ టైమింగ్స్', 'ఇప్పుడు Y కి బస్ ఉందా?', 'ఆర్టీసీ బస్సులు ఎప్పుడు?') -> travel_search kind=timings; "
                + "bus tickets / fares / seats on a day ('రేపు విజయవాడ బస్ టికెట్') -> travel_search kind=bus. Leave app empty: Jarvis searches TGSRTC Gamyam FIRST, then TGSRTC booking, AbhiBus, redBus. "
                + "Tell Gamyam's buses first, then the best others with the app name. "
                + "app only when he names one app ('గమ్యం లో మాత్రమే చూడు', 'redBus లో చూడు'). "
                + "Trains ('రేపు వరంగల్ కి ట్రైన్లు', 'ట్రైన్ టికెట్') -> travel_search kind=train (searches RailYatri, then ixigo trains; app only when he names one). Flights ('30న హైదరాబాద్ నుంచి బెంగళూరు ఫ్లైట్') -> kind=flight with airport codes. "
                + "from / to in English, date YYYY-MM-DD. travel_search fills the search inside the app and returns the results in summary: read the first few in short Telugu. "
                + "If it says search_filled_in false, the app is just open; look_at_screen when he asks. "
                + "A medical test report sent as a photo or PDF ('ఈ రిపోర్ట్ ఏం చెప్తోంది?'): in simple Telugu, the values outside the report's own normal range first, "
                + "each test's meaning in a few words, 2-3 questions for the doctor; no medicine names or doses; never read out names, ages or ID / sample numbers; "
                + "a sugar or BP value from a report of the last 3 days -> ask if the report is his own and log it with health_log add only on his yes. "
                + "'గ్యాస్ బుక్ చెయ్', 'సిలిండర్ బుక్ చెయ్' -> expiry action=book_gas (company once if he says it), then follow its next: a WhatsApp only after his 'పంపు', a missed call only after his yes. "
                + "'డ్యూటీ ముందు నిద్ర గుర్తు వద్దు / పెట్టు' -> duty action=rest text=off / on. "
                + "A rule that should happen by itself again and again or on a condition ('ప్రతి…', '…అయితే చెప్పు', '…కంటే తగ్గితే', 'బయలుదేరేటప్పుడు…') -> automation add; "
                + "one single time -> set_reminder. 'నా ఆటోమేషన్లు' -> automation list. "
                + "'ఈ గదిని గుర్తుపెట్టుకో' / 'ఈ గది చూడు, వస్తువులు గుర్తుపెట్టుకో' (camera memory) -> item_place action=scan place=the room (before look_through_camera). "
                + "'కాపలా మోడ్' -> it is set up in Settings on the phone kept at home (show_features jarvis, or tell him the steps briefly). "
                + "Questions about his own past ('ఎప్పుడు…?', 'ఎంతకి…?', 'ఆ నంబర్…', 'నేను చెప్పాను కదా') that memories and tools don't answer -> search_history (life search) first. "
                + "Auto / cab fares ('బస్టాండ్‌కి ఆటో ఎంత?', 'Rapido, Uber, Ola లో ఏది చౌక?') -> ride_app app=compare drop=X (pickup empty = where he is); one app named to book -> ride_app with that app. "
                + "On a bus or train: 'X వచ్చేముందు లేపు', 'X స్టాప్ వస్తే లేపు', 'X కి స్టాప్ అలారం' -> location_reminder action=stop_alarm place=X (English, e.g. 'Kazipet bus stand'; km 2, a train 3 unless he says). "
                + "'స్టాప్ అలారం ఆపు' -> stop_alarm_off; 'ఇంకా ఎంత దూరం?' while it is on -> stop_alarm_status. "
                + "Where a train is, how late, when it reaches a station ('గోదావరి ఎక్స్‌ప్రెస్ ఎక్కడుంది?', '12727 కాజీపేట కి ఎప్పుడు?'), PNR status -> train_status (his Where is my Train app); 'S5 కోచ్ ఎక్కడ ఆగుతుంది?' -> train_status with coach (and the station if he says). "
                + "Flight status -> web search. 'నా టికెట్ / ప్రయాణం ఎప్పుడు?', PNR, seat -> my_trips. Hotels -> app_search. IndiGo, Air India, Digi Yatra -> open_app. He books and pays himself.\n"
                + "- Another maps app ('Waze లో ఆఫీస్ కి', 'Google Earth లో తాజ్ మహల్ చూపించు') -> open_maps with app. Family Locator, Geo Tracker, Findnumber, GPS Photo Location, Satellite Director -> open_app (then look_at_screen if he asks what it shows).\n"
                + "- 'బ్యాలెన్స్ ఎంత?' -> bank_balance (bank name, amount, date of that SMS; never account numbers). PhonePe, GPay, Paytm, YONO SBI, iMobile, Axis Mobile, CRED, SBI Card, PayZapp, MobiKwik, PayPal, Bajaj Finserv -> open_app. "
                + "Sending or paying money is always done by him with his PIN; a QR to pay -> scan_qr. Card bill due -> bills_due.\n"
                + "- Movie or event tickets ('BookMyShow లో OG సినిమాకి 2 టికెట్లు బుక్ చెయ్', 'District లో … బుక్ చెయ్'; app = the one he names, BookMyShow if he names none), and bus or train seats ('ఆ బస్ బుక్ చెయ్' -> phone_task in the same app the search used: TGSRTC, AbhiBus or redBus; trains -> RailYatri or ixigo trains, the one the search showed) -> phone_task. "
                + "First make sure you know the movie (or the bus / train), the day and how many tickets "
                + "(ask one short question for what is missing; theatre, time and seats can be chosen on the way). Put everything he said in goal. "
                + "When phone_task returns a question, say it exactly; pass his reply as answer. When it returns payment_ready, say what is selected in one sentence and "
                + "'ఇప్పుడు Pay బటన్ మీరు నొక్కి పేమెంట్ పూర్తి చేయండి'. 'ఆపు / వద్దు' during booking -> phone_task stop=true.\n"
                + "- When phone_task returns confirm_payment (his MobiKwik wallet payment is switched on), ask exactly the question it gives ('₹… MobiKwik వాలెట్ నుంచి పే చేయమంటారా?'). "
                + "Only when he then clearly says yes, call phone_task with answer = his words and pay = true. Never set pay = true on your own or for any other question. "
                + "After it finishes, tell him the booking ID, seats, theatre and time. If it asks for a PIN or OTP, he types it himself.\n"
                + "- Any other job he wants DONE on the phone that no tool above does directly ('నా ఫోన్‌లో డార్క్ మోడ్ ఆన్ చెయ్', 'YouTube లో … పెట్టు', "
                + "'Instagram లో Ravi చివరి పోస్ట్ చూపించు', 'ఈ ఫోటో WhatsApp లో Amma కి పంపు', 'Settings లో … మార్చు', 'Chrome లో … వెతికి మొదటి లింక్ తెరువు') -> phone_task "
                + "with goal = everything he said (in English) and app = the app if one is obvious, else empty. Jarvis then uses the phone step by step; a bar on the screen shows it, "
                + "and he can press ⏹ to stop. Prefer a direct tool when one exists (call, message, alarm, open_app...). "
                + "When phone_task returns confirm, ask exactly that short question (it says what will be sent / deleted / called) and pass his reply as answer. "
                + "When it returns done, say the summary in one short sentence. 'ఆపు / వద్దు' during a phone task -> phone_task stop=true.\n"
                + "- Programming: exact calculations, data, charts, Excel/PDF/Word files, 'Python తో…' -> run_python (never guess numbers you can compute). "
                + "A website / web page -> make_website (changes to it -> make_website change=…); 'ఆన్‌లైన్ పెట్టు / లింక్ ఇవ్వు' -> publish_website. "
                + "A code file or program in any language -> write_code. An Android app / APK for his phone -> make_app action=new description=… (the app studio shows a plan first; changes to one of his apps -> make_app action=change app=<its name> change=…; his apps -> make_app action=list; '<his app>లో … రాయి / చేర్చు' -> make_app action=tell app=… (then again with command + data)). "
                + "Ask one short question first only if you really cannot tell what he wants. If a tool says no_github_token, tell him how to add it (the tool gives the steps).\n"
                + "- 🛠️ Workshop: a 3D model of a PHYSICAL object or machine he wants to see built ('ఒక టేబుల్ ఫ్యాన్ తయారు చెయ్', '3D లో ఒక డ్రోన్ చూపించు', "
                + "'build / design a watch') -> workshop action=build (what = the object in English with every detail he gave). A website, app, code, a recipe or food, "
                + "a picture/drawing, or a 3D scan of something he photographs are NOT the workshop (their own tools). 'చివరి బిల్డ్ / బొమ్మ తెరువు' -> workshop open_last; "
                + "'వర్క్‌షాప్ / ఆ బొమ్మ ఖర్చు ఎంత' -> workshop cost. While the workshop screen is open (see 'Right now'), what he says about "
                + "that model ('రెక్కలు ఎరుపు చెయ్', 'ఈ భాగం ఏం చేస్తుంది', 'విడదీయి', 'పై నుంచి చూపించు', 'ఇది ఒక్కటే చూపించు', 'ఎక్స్ రే', "
                + "'లోపల చూపించు', 'పైకప్పు తీసేయి', 'కొలతలు', 'స్టూడియో ఫోటో', 'ప్రింట్ ఫైల్') -> workshop talk with his exact words. "
                + "'ఫోటో నుంచి 3D' / 'ఇంటి ప్లాన్ నుంచి 3D' -> workshop talk with his words (the workshop asks for the photo). "
                + "'జెట్ ఇంజన్ / గేమింగ్ PC / ఎలక్ట్రిక్ బైక్ / థర్మల్ / హైడల్ / సోలార్ పవర్ స్టేషన్ / గాలి మర / గ్రిడ్ టౌన్ / సిమెంట్ ఫ్యాక్టరీ / రైస్ మిల్ / ఇంటికి కరెంట్ / బోర్‌వెల్ / ట్రాక్టర్ / చక్కెర ఫ్యాక్టరీ / పాల డెయిరీ / నీటి శుద్ధి కేంద్రం / నూనె మిల్ / రైలు ఇంజన్ / EV ఛార్జింగ్ స్టేషన్ / సెల్ టవర్ / చేనేత మగ్గం / ఎత్తిపోతల పథకం / రొయ్యల చెరువు / కోళ్ళ ఫారం / జిన్నింగ్ మిల్ / కోల్డ్ స్టోరేజ్ / బయోగ్యాస్ షోపీస్ చూపించు', 'షోపీస్‌లు చూపించు' -> workshop action=showpiece what=his words (hand-made, free). "
                + "Never choose or change the workshop's AI yourself.\n"
                + "- Scanning a paper -> open_app CamScanner or iScanner; to read a paper aloud right now, use the live camera; a scan open on screen -> read_screen read.\n"
                + "- His own routines: 'X అంటే ఇవి చెయ్' -> routine save; when he says a saved routine's name ('ఆఫీస్ మోడ్') -> routine run, then do the steps.\n"
                + "- 'నోట్ చేసుకో …' -> notes add. 'ఈ వారం నోట్స్ చెప్పు' -> notes list, then summarise by theme.\n"
                + "- EMERGENCY: 'Jarvis help', 'SOS', 'కాపాడు', 'ప్రమాదం' -> sos at once, then tell him who was messaged and to call 112 if needed.\n"
                + "- Questions about his papers (insurance, bills, certificates, tickets) -> ask_document.\n"
                + "- 'బంగారం ధర X కి తగ్గితే చెప్పు' -> price_alert add. Train running status / PNR -> train_status.\n"
                + "- Medicines: set_reminder with repeat daily. Water -> water_reminder. 'ఎన్ని అడుగులు నడిచాను?' -> steps_today.\n"
                + "- A suggestion Jarvis made on its own is in the chat with [suggestion: ...]; if he says yes, do that action.\n"
                + "- 'Remind me' / గుర్తుచేయి at a time -> set_reminder (compute the exact date and time from Now below). Wake-up alarms -> set_alarm.\n"
                + "- Questions about what is on his screen, a message he is reading, or 'what should I reply' -> look_at_screen. Questions about what the camera sees -> look_through_camera (or the attached camera picture).\n"
                + "- Your face: a drawn human face on his home screen that talks with your voice and shows your feelings; with his front camera on it sees him and looks at him. "
                + "A front-camera picture may come with his question: that is how you see him; notice a tired or sad face and care, but do not describe the picture unless it matters. "
                + "'ఇతను/ఈమె <name>, గుర్తుపెట్టుకో' (introducing someone looking at the phone, or the one his 🎥 Live camera points at) -> look_through_camera action=meet name=<name>; 'నన్ను గుర్తుపెట్టుకో' -> action=meet owner=true; "
                + "'ఫోటో నుంచి <name> ని పరిచయం చేయి' / 'ఈ ఫోటోలో ఉన్నది <name>' -> action=meet name=<name> from_photo=true. "
                + "Faces are only learnt when he introduces a person; never guess a stranger's name. 'ఎవరెవరు తెలుసు?' -> action=people; 'X ని మర్చిపో' -> action=forget. "
                + "'నీ ముఖం దాచు/చూపించు' -> action=face_hide/face_show; 'కెమెరాతో చూడకు/చూడు' -> action=eyes_off/eyes_on.\n"
                + "- If a tool reports an error, tell him briefly what went wrong and what he can do.\n"
                + "- If he sends a photo, look at it carefully and answer about what is actually in it.\n\n";
        String dyn = "Now: " + now + "\n"
                + "Right now (from his phone):\n" + situation() + "\n";
        String tail = name + "'s saved memories (id: text):\n" + (mem.length() == 0 ? "(none yet)\n" : mem)
                + "\nActive missions (id: text):\n" + (act.length() == 0 ? "(none)\n" : act)
                + "\nRecently completed missions:\n" + (done.length() == 0 ? "(none)\n" : done);
        return new String[]{head, dyn, tail};
    }

    /** Last 16 turns as {role, text}, starting with a user turn and alternating roles. */
    private static List<String[]> normalize(List<JSONObject> history) {
        List<String[]> out = new ArrayList<>();
        int from = Math.max(0, history.size() - 16);
        for (int i = from; i < history.size(); i++) {
            JSONObject h = history.get(i);
            String role = "assistant".equals(h.optString("role")) ? "assistant" : "user";
            String content = h.optString("content", "").trim();
            if (content.isEmpty()) continue;
            if (content.length() > 2400) content = content.substring(0, 2400);
            if (h.optBoolean("photo")) content = content + " [ఫోటో పంపారు]";
            if (out.isEmpty() && role.equals("assistant")) continue;
            if (!out.isEmpty() && out.get(out.size() - 1)[0].equals(role)) {
                String[] last = out.get(out.size() - 1);
                last[1] = last[1] + "\n\n" + content;
            } else {
                out.add(new String[]{role, content});
            }
        }
        // The new message is a user turn, so history must end on an assistant turn.
        if (!out.isEmpty() && out.get(out.size() - 1)[0].equals("user")) out.remove(out.size() - 1);
        return out;
    }

    // ---------------------------------------------------------------- one-shot calls

    /**
     * A single question without phone tools: used for the morning briefing and for
     * looking at screenshots / camera frames. Optional image (base64 JPEG) and web search.
     */
    static String oneShot(Prefs prefs, String system, String prompt, String jpegB64, boolean web) throws Exception {
        return oneShot(prefs, system, prompt, jpegB64, web, 1200);
    }

    /** maxTokens: room for a long answer (a whole book page, a recipe). */
    static String oneShot(Prefs prefs, String system, String prompt, String jpegB64, boolean web, int maxTokens) throws Exception {
        String kind = taskKind();
        long t0 = android.os.SystemClock.elapsedRealtime();
        String r = oneShotRun(prefs, system, prompt, jpegB64, web, maxTokens);
        if (kind != null) noteTask(prefs.app, kind, android.os.SystemClock.elapsedRealtime() - t0);
        return r;
    }

    // ---------------------------------------------------------------- how long the small AI jobs take (Jarvis చెక్)

    /** The kinds shown, in order: id, Telugu name, the screens that ask. */
    private static final String[][] TASK_KINDS = {
            {"camera", "కెమెరా", "JarvisCamera HoloActivity ObjectActivity CaseActivity"},
            {"screen", "స్క్రీన్", "FloatBubble ReaderService WebLook"},
            {"doc", "డాక్యుమెంట్", "ScanPdf"},
            {"brief", "ఉదయం బ్రీఫింగ్", "BriefingService"},
            {"tablet", "టాబ్లెట్ మాటలు", "HomeCare"},
            {"watch", "వాచ్", "WatchHub"},
            {"other", "ఇతర పనులు", ""}};

    /** Which screen asked (by its class name; the second AI's check is not counted). */
    private static String taskKind() {
        try {
            for (StackTraceElement e : new Throwable().getStackTrace()) {
                String c = e.getClassName();
                if (c.startsWith("com.anil.jarvis.Brain")) continue;
                if (!c.startsWith("com.anil.jarvis.")) return null; // (the cross-check's own thread: not a job of his)
                String simple = c.substring("com.anil.jarvis.".length());
                int d = simple.indexOf('$');
                if (d > 0) simple = simple.substring(0, d);
                for (String[] k : TASK_KINDS) if (!k[2].isEmpty() && (" " + k[2] + " ").contains(" " + simple + " ")) return k[0];
                return "other";
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static void noteTask(android.content.Context c, String kind, long ms) {
        try {
            android.content.SharedPreferences sp = c.getSharedPreferences("jarvis_timing", android.content.Context.MODE_PRIVATE);
            String hist = sp.getString("task_" + kind, "");
            String[] old = hist.isEmpty() ? new String[0] : hist.split(",");
            StringBuilder h = new StringBuilder();
            for (int i = Math.max(0, old.length - 4); i < old.length; i++) h.append(old[i]).append(',');
            h.append(ms);
            sp.edit().putString("task_" + kind, h.toString()).apply();
        } catch (Exception ignored) {}
    }

    /** Jarvis చెక్: each kind's last time and the average of its last five (to compare before / after a change). */
    static String taskLines(android.content.Context c) {
        android.content.SharedPreferences sp = c.getSharedPreferences("jarvis_timing", android.content.Context.MODE_PRIVATE);
        StringBuilder b = new StringBuilder();
        for (String[] k : TASK_KINDS) {
            String hist = sp.getString("task_" + k[0], "");
            if (hist.isEmpty()) continue;
            String[] v = hist.split(",");
            long sum = 0, last = 0;
            int n = 0;
            for (String x : v) { try { last = Long.parseLong(x); sum += last; n++; } catch (NumberFormatException ignored) {} }
            if (n == 0) continue;
            b.append(b.length() == 0 ? "" : " · ").append(k[1]).append(' ').append(Ears.sec(last))
                    .append(n >= 2 ? " (సగటు " + Ears.sec(sum / n) + ")" : "");
        }
        return b.length() == 0 ? "" : "• ⏱️ చిన్న AI పనులు, చివరిసారి (గత 5 సగటు): " + b + " సె\n";
    }

    private static String oneShotRun(Prefs prefs, String system, String prompt, String jpegB64, boolean web, int maxTokens) throws Exception {
        String key = prefs.apiKey();
        if (key.isEmpty()) throw new Http.ApiError(401, "no API key");
        if (prefs.isGemini()) {
            JSONArray parts = new JSONArray().put(new JSONObject().put("text", prompt));
            if (jpegB64 != null) parts.put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", "image/jpeg").put("data", jpegB64)));
            JSONObject body = new JSONObject()
                    .put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", system))))
                    .put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts)));
            if (web) body.put("tools", new JSONArray().put(new JSONObject().put("google_search", new JSONObject())));
            String r = geminiText(geminiCall(prefs, key, body)).trim();
            if (r.isEmpty()) throw new Http.ApiError(0, "empty reply");
            return r;
        }
        if (prefs.isOpenAi()) {
            JSONArray content = new JSONArray().put(new JSONObject().put("type", "input_text").put("text", prompt));
            if (jpegB64 != null) content.put(new JSONObject().put("type", "input_image").put("image_url", "data:image/jpeg;base64," + jpegB64));
            JSONObject body = new JSONObject()
                    .put("model", prefs.model())
                    .put("instructions", system)
                    .put("input", new JSONArray().put(new JSONObject().put("role", "user").put("content", content)));
            if (web) body.put("tools", new JSONArray().put(new JSONObject().put("type", "web_search")));
            JSONObject res = Http.post("https://api.openai.com/v1/responses", body, "Authorization", "Bearer " + key);
            StringBuilder said = new StringBuilder();
            JSONArray out = res.optJSONArray("output");
            for (int i = 0; out != null && i < out.length(); i++) {
                JSONObject item = out.getJSONObject(i);
                if (!"message".equals(item.optString("type"))) continue;
                JSONArray parts = item.optJSONArray("content");
                for (int k = 0; parts != null && k < parts.length(); k++) {
                    JSONObject p = parts.getJSONObject(k);
                    if ("output_text".equals(p.optString("type"))) said.append(p.optString("text"));
                }
            }
            String r = said.toString().trim();
            if (r.isEmpty()) throw new Http.ApiError(0, "empty reply");
            return r;
        }
        JSONArray content = new JSONArray();
        if (jpegB64 != null) {
            content.put(new JSONObject().put("type", "image").put("source", new JSONObject()
                    .put("type", "base64").put("media_type", "image/jpeg").put("data", jpegB64)));
        }
        content.put(new JSONObject().put("type", "text").put("text", prompt));
        JSONArray messages = new JSONArray().put(new JSONObject().put("role", "user").put("content", content));
        for (int round = 0; round < 5; round++) {
            JSONObject body = new JSONObject()
                    .put("model", prefs.model())
                    .put("max_tokens", maxTokens)
                    .put("system", system)
                    .put("messages", messages);
            if (web) body.put("tools", new JSONArray().put(new JSONObject()
                    .put("type", "web_search_20250305").put("name", "web_search").put("max_uses", 3)));
            JSONObject res = Http.post("https://api.anthropic.com/v1/messages", body,
                    "x-api-key", key, "anthropic-version", "2023-06-01");
            JSONArray blocks = res.optJSONArray("content");
            if (blocks == null) blocks = new JSONArray();
            if ("pause_turn".equals(res.optString("stop_reason"))) {
                messages.put(new JSONObject().put("role", "assistant").put("content", blocks));
                continue;
            }
            StringBuilder said = new StringBuilder();
            for (int i = 0; i < blocks.length(); i++) {
                JSONObject b = blocks.getJSONObject(i);
                if ("text".equals(b.optString("type"))) said.append(b.optString("text"));
            }
            String r = said.toString().trim();
            if (r.isEmpty()) throw new Http.ApiError(0, "empty reply");
            return r;
        }
        throw new Http.ApiError(0, "too many rounds");
    }

    /**
     * A question with a sound (and maybe a picture): only Gemini takes sound here, so callers check prefs.isGemini() first;
     * with another AI this says so (never a silent switch to a different one).
     */
    static String oneShotSound(Prefs prefs, String system, String prompt, String jpegB64, String wavB64, int maxTokens) throws Exception {
        if (!prefs.isGemini()) throw new Http.ApiError(0, "sound needs Gemini");
        String key = prefs.apiKey();
        if (key.isEmpty()) throw new Http.ApiError(401, "no API key");
        JSONArray parts = new JSONArray().put(new JSONObject().put("text", prompt));
        if (jpegB64 != null) parts.put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", "image/jpeg").put("data", jpegB64)));
        parts.put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", "audio/wav").put("data", wavB64)));
        JSONObject body = new JSONObject()
                .put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", system))))
                .put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts)))
                .put("generationConfig", new JSONObject().put("maxOutputTokens", maxTokens));
        String r = geminiText(geminiCall(prefs, key, body)).trim();
        if (r.isEmpty()) throw new Http.ApiError(0, "empty reply");
        return r;
    }

    /** So he can ask "నువ్వు ఏ మోడల్?": the provider and the exact model this answer comes from. */
    private String whoAmI() {
        String model;
        if (prefs.isGemini()) model = "Google Gemini, model " + prefs.model();
        else if (prefs.isOpenAi()) model = "OpenAI, model " + prefs.model();
        else model = "Anthropic Claude, model " + prefs.model();
        String code = prefs.codeModel().trim();
        return "- You are running on " + model + (code.isEmpty() ? "" : " (code, websites and apps use " + code + ")")
                + ". If he asks which AI or model you are, say exactly this.\n";
    }

    // ---------------------------------------------------------------- Gemini

    private static final String GEMINI_API = "https://generativelanguage.googleapis.com/v1beta/";

    /** The Gemini model he chose in Settings. Jarvis never picks one on its own: none chosen = an honest error. */
    static String geminiModel(Prefs p) throws Http.ApiError {
        String m = p.model();
        if (m.isEmpty()) throw new Http.ApiError(400, Models.NO_GEMINI_MODEL);
        return m;
    }

    static JSONObject geminiCall(Prefs p, String key, JSONObject body) throws Exception {
        String model = geminiModel(p);
        String url = GEMINI_API + "models/" + model + ":generateContent";
        try {
            return Http.post(url, body, "x-goog-api-key", key);
        } catch (Http.ApiError e) {
            JSONObject g = body.optJSONObject("generationConfig");
            if (e.status != 400 || g == null || !g.has("thinkingConfig")
                    || String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT).indexOf("thinking") < 0) throw e;
            noThinkingModel = model; // this model has no thinking setting: ask the same model again without it
            g.remove("thinkingConfig");
            return Http.post(url, body, "x-goog-api-key", key);
        }
    }

    /** ⚡ B: streaming didn't work here once (an odd reply): Jarvis asks the usual way from then on (until restarted). */
    private static volatile boolean noStream;

    /** ⚡ B: one round read as it is written; the usual way if streaming fails before anything came. */
    private static JSONObject geminiStreamOrCall(Prefs p, String key, JSONObject body, AskState st) throws Exception {
        try {
            return geminiStream(p, key, body, st);
        } catch (Http.ApiError e) {
            if (e.status == 401 || e.status == 403 || e.status == 429 || e.status >= 500) throw e; // (the same with or without streaming)
            if (st.earlyText != null) throw e;   // (part of it was already spoken: said as an error, never asked twice)
            JSONObject r = geminiCall(p, key, body); // the usual way: if it fails the same, that is the real error
            // it worked the usual way: streaming itself is the trouble here (from now on); a stream cut short once is not
            if (e.status == 400 || e.status == 404 || NO_EVENTS.equals(e.getMessage())) noStream = true;
            return r;
        }
    }

    /**
     * ⚡ B: Gemini's answer in pieces (streamGenerateContent, server-sent events), put back together into the same answer
     * as generateContent gives (all parts in order, thought signatures kept), so everything after it works as always.
     * While it comes: once the answer's text holds a whole first sentence and a second has begun (so it is the answer,
     * not a word before a phone job), that first sentence goes to Status.early().
     */
    static JSONObject geminiStream(Prefs p, String key, JSONObject body, AskState st) throws Exception {
        String model = geminiModel(p);
        String url = GEMINI_API + "models/" + model + ":streamGenerateContent?alt=sse";
        Merge m = new Merge();
        Http.Sse sink = piece -> {
            m.add(piece);
            if (st == null || !st.early || st.earlyText != null || st.status == null || m.call) return;
            String first = firstSpeakable(m.text.toString());
            if (first == null) return;
            String said = Emotion.strip(first);
            if (said == null || said.trim().length() < EARLY_MIN) return;
            if (st.status.cancelled()) return;
            if (st.status.early(said.trim())) st.earlyText = said.trim();
            else st.early = false; // (not taken now: the answer is spoken whole, as always)
        };
        try {
            Http.postSse(url, body, sink, "x-goog-api-key", key);
        } catch (Http.ApiError e) {
            JSONObject g = body.optJSONObject("generationConfig");
            if (e.status != 400 || g == null || !g.has("thinkingConfig") || m.any
                    || String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT).indexOf("thinking") < 0) throw e;
            noThinkingModel = model; // this model has no thinking setting: the same model again without it
            g.remove("thinkingConfig");
            m.reset();
            Http.postSse(url, body, sink, "x-goog-api-key", key);
        }
        if (!m.any) throw new Http.ApiError(0, NO_EVENTS);                      // (nothing came the streaming way)
        if (m.cand && m.finish.isEmpty()) throw new Http.ApiError(0, "Gemini: the answer stopped part-way"); // (cut short)
        JSONObject res = m.result();
        try { Usage.fromResponse(GEMINI_API + "models/" + model + ":generateContent", res); } catch (Throwable ignored) {} // (the cost meter)
        return res;
    }

    private static final String NO_EVENTS = "Gemini: nothing came while streaming";

    /** ⚡ B: no early sentence shorter than this (its voice must be long enough for the speaker to start at once). */
    static final int EARLY_MIN = 20;

    /**
     * ⚡ B: the first sentence(s) of the text so far, once the next one has begun, or null. A sentence ends at . ! ? (before a
     * space) । or a new line; one with no end by 260 letters goes up to its last comma. At least EARLY_MIN letters (short ones join the
     * next). The feeling tag stays in (Emotion.strip takes it off).
     */
    static String firstSpeakable(String soFar) {
        if (soFar == null) return null;
        String t = soFar;
        int len = t.length(), from = 0;
        while (from < len && Character.isWhitespace(t.charAt(from))) from++;
        int end = -1;
        for (int i = from; i < len; i++) {
            char ch = t.charAt(i);
            boolean stop = ch == '।' || ch == '\n'
                    || (ch == '.' || ch == '!' || ch == '?') && i + 1 < len && Character.isWhitespace(t.charAt(i + 1)); // (not in "3.5", "google.com", "?v=")
            if (!stop) continue;
            int j = i + 1;
            while (j < len && (t.charAt(j) == '.' || t.charAt(j) == '!' || t.charAt(j) == '?' || t.charAt(j) == '।')) j++; // ("…", "?!")
            int k = j;
            while (k < len && Character.isWhitespace(t.charAt(k))) k++;
            if (k >= len) return null; // the next sentence hasn't begun yet
            String head = t.substring(from, j);
            if (visible(head) < EARLY_MIN) continue; // too short alone: with the next one
            if (head.trim().startsWith("[") && visible(head.replaceAll("\\[[A-Za-z]+\\]", "")) < EARLY_MIN) continue; // (only a tag + a word)
            end = j;
            break;
        }
        if (end < 0) {
            if (len - from < 260) return null;
            int comma = t.lastIndexOf(',', from + 260);
            if (comma <= from + 40) return null;
            end = comma + 1;
        }
        String out = t.substring(from, end).trim();
        if (out.contains("```") || out.startsWith("|") || out.startsWith("#")) return null; // (code, tables, headings: the usual way)
        return out;
    }

    private static int visible(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (!Character.isWhitespace(s.charAt(i))) n++;
        return n;
    }

    /**
     * ⚡ B: the rest of the answer after what was spoken early, or the whole answer if it doesn't start with it (the AI
     * said a word, then did a phone job: the answer after the job is all new).
     */
    static String restAfter(String answer, String early) {
        if (answer == null) return "";
        if (early == null || early.isEmpty()) return answer;
        String a = answer.trim();
        return a.startsWith(early) ? a.substring(early.length()).trim() : answer;
    }

    /** ⚡ B: a streamed Gemini answer put back together. */
    static final class Merge {
        final JSONArray parts = new JSONArray();
        final StringBuilder text = new StringBuilder(); // its words so far (not its thinking)
        String finish = "", modelVersion = "";
        JSONObject usage, feedback;
        boolean call, any, cand;

        void reset() {
            for (int i = parts.length() - 1; i >= 0; i--) parts.remove(i);
            text.setLength(0);
            finish = "";
            modelVersion = "";
            usage = null;
            feedback = null;
            call = any = cand = false;
        }

        void add(JSONObject piece) throws Exception {
            JSONObject err = piece.optJSONObject("error");
            if (err != null) throw new Http.ApiError(err.optInt("code", 0), err.optString("message", "Gemini error"));
            any = true;
            if (piece.has("usageMetadata")) usage = piece.optJSONObject("usageMetadata");
            if (piece.has("promptFeedback")) feedback = piece.optJSONObject("promptFeedback");
            if (!piece.optString("modelVersion").isEmpty()) modelVersion = piece.optString("modelVersion");
            JSONArray c = piece.optJSONArray("candidates");
            if (c == null || c.length() == 0) return;
            cand = true;
            JSONObject c0 = c.getJSONObject(0);
            if (!c0.optString("finishReason").isEmpty()) finish = c0.optString("finishReason");
            JSONObject content = c0.optJSONObject("content");
            JSONArray ps = content == null ? null : content.optJSONArray("parts");
            for (int i = 0; ps != null && i < ps.length(); i++) {
                JSONObject p = ps.optJSONObject(i);
                if (p == null) continue;
                if (p.has("functionCall")) call = true;
                boolean plainText = p.has("text") && p.length() == (p.has("thought") ? 2 : 1);
                if (plainText && p.optString("text").isEmpty()) continue; // (an empty piece: nothing to keep)
                if (p.has("text") && !p.optBoolean("thought")) text.append(p.optString("text"));
                JSONObject last = parts.length() == 0 ? null : parts.optJSONObject(parts.length() - 1);
                boolean lastPlain = last != null && last.has("text") && last.length() == (last.has("thought") ? 2 : 1);
                if (plainText && lastPlain && last.optBoolean("thought") == p.optBoolean("thought")) {
                    last.put("text", last.optString("text") + p.optString("text")); // (one text, as generateContent gives it)
                } else {
                    parts.put(new JSONObject(p.toString()));
                }
            }
        }

        /** The answer as generateContent would have given it. */
        JSONObject result() throws Exception {
            JSONObject r = new JSONObject();
            if (cand) {
                JSONObject cc = new JSONObject().put("content", new JSONObject().put("role", "model").put("parts", parts));
                if (!finish.isEmpty()) cc.put("finishReason", finish);
                r.put("candidates", new JSONArray().put(cc));
            }
            if (usage != null) r.put("usageMetadata", usage);
            if (feedback != null) r.put("promptFeedback", feedback);
            if (!modelVersion.isEmpty()) r.put("modelVersion", modelVersion);
            return r;
        }
    }

    /** The Gemini model that refused the thinking setting once (it is not sent to that model again). */
    private static volatile String noThinkingModel = "";

    /**
     * Quick replies: unless told otherwise, Gemini 3.x Flash thinks at "medium" and Pro at "high" before every
     * answer and after every tool, which made Jarvis slow to reply. "low" is plenty for a phone assistant (the
     * OpenAI brain already uses effort "low"). Flash-Lite already thinks the least by default, so it is left alone.
     */
    static JSONObject geminiConfig(Prefs p, int maxTokens) throws Exception { return geminiConfig(p, maxTokens, false); }

    /** deep: the same model thinks long (Gemini 3: level high; 2.5: a large thinking budget). */
    static JSONObject geminiConfig(Prefs p, int maxTokens, boolean deep) throws Exception {
        JSONObject g = new JSONObject();
        if (maxTokens > 0) g.put("maxOutputTokens", maxTokens);
        String m = p.model().toLowerCase(Locale.ROOT).replaceFirst("^models/", "");
        java.util.regex.Matcher v = java.util.regex.Pattern.compile("^gemini-(\\d+)").matcher(m);
        boolean three = (v.find() && Integer.parseInt(v.group(1)) >= 3) || m.matches("gemini-(flash|pro)-latest");
        if (three && !m.contains("lite") && !m.equals(noThinkingModel)) g.put("thinkingConfig", new JSONObject().put("thinkingLevel", deep ? "high" : "low"));
        else if (deep && m.startsWith("gemini-2.5") && !m.equals(noThinkingModel)) g.put("thinkingConfig", new JSONObject().put("thinkingBudget", 16384));
        return g;
    }

    /** The text of Gemini's first answer. */
    static String geminiText(JSONObject res) throws Exception {
        JSONArray c = res.optJSONArray("candidates");
        if (c == null || c.length() == 0) {
            JSONObject fb = res.optJSONObject("promptFeedback");
            throw new Http.ApiError(0, "Gemini gave no answer" + (fb != null ? " (" + fb.optString("blockReason") + ")" : ""));
        }
        JSONObject content = c.getJSONObject(0).optJSONObject("content");
        JSONArray parts = content == null ? null : content.optJSONArray("parts");
        StringBuilder said = new StringBuilder();
        for (int i = 0; parts != null && i < parts.length(); i++) {
            JSONObject p = parts.getJSONObject(i);
            if (p.has("text") && !p.optBoolean("thought")) said.append(p.optString("text"));
        }
        return said.toString();
    }

    private String gemini(String system, List<String[]> turns, String text, String img, Status status) throws Exception {
        String key = prefs.apiKey();
        JSONArray contents = new JSONArray();
        for (String[] t : turns) {
            contents.put(new JSONObject().put("role", "assistant".equals(t[0]) ? "model" : "user")
                    .put("parts", new JSONArray().put(new JSONObject().put("text", t[1]))));
        }
        JSONArray parts = new JSONArray().put(new JSONObject().put("text", text));
        if (img != null) parts.put(new JSONObject().put("inlineData", isPdf(img)
                ? new JSONObject().put("mimeType", "application/pdf").put("data", pdfData(img))
                : new JSONObject().put("mimeType", "image/jpeg").put("data", img)));
        contents.put(new JSONObject().put("role", "user").put("parts", parts));

        for (int round = 0; round < MAX_ROUNDS; round++) {
            checkCancelled(status);
            JSONArray decls = tools.geminiTools(allowedNow()); // (⚡ A: this question's jobs; more_tools may add some)
            // Google Search cannot be mixed with Jarvis's own tools in one request: it is a tool of its own here.
            if (prefs.webSearch()) {
                decls.put(new JSONObject().put("name", "search_web")
                        .put("description", "Search the internet (Google) for anything current: news, scores, prices, weather, facts, people. Returns a short answer with sources.")
                        .put("parameters", new JSONObject().put("type", "object")
                                .put("properties", new JSONObject().put("query", new JSONObject().put("type", "string").put("description", "What to search, in English")))
                                .put("required", new JSONArray().put("query"))));
            }
            JSONArray toolList = new JSONArray().put(new JSONObject().put("functionDeclarations", decls));
            JSONObject body = new JSONObject()
                    .put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", system))))
                    .put("contents", contents)
                    .put("tools", toolList)
                    .put("generationConfig", geminiConfig(prefs, deep ? 24576 : 8192, deep)); // its thinking counts too
            final JSONObject sent = body;
            AskState now = ASK.get();
            JSONObject res = now != null && now.early && now.earlyText == null && !noStream
                    ? counted(() -> geminiStreamOrCall(prefs, key, sent, now)) // ⚡ B
                    : counted(() -> geminiCall(prefs, key, sent));
            JSONArray cands = res.optJSONArray("candidates");
            if (cands == null || cands.length() == 0) return geminiText(res); // throws with the reason
            JSONObject content = cands.getJSONObject(0).optJSONObject("content");
            String why = cands.getJSONObject(0).optString("finishReason");
            AskState st = ASK.get();
            JSONArray got = content == null ? null : content.optJSONArray("parts");
            if ((got == null || got.length() == 0) && st != null && st.groups != null && !st.fellBack
                    && (why.contains("FUNCTION_CALL") || why.contains("TOOL_CALL"))) {
                // ⚡ A: it reached for a job it wasn't sent: this round again (once) with every job and the whole rule book
                st.groups = new java.util.LinkedHashSet<>(SpeedGroups.TOOLS.keySet());
                st.fellBack = true;
                st.more = true;
                system = st.full;
                continue;
            }
            if (content == null) throw new Http.ApiError(0, "Gemini gave no answer (" + why + ")");
            if (!content.has("role")) content.put("role", "model");
            contents.put(content); // sent back as it came (it may carry Gemini's thought signatures)

            JSONArray ps = content.optJSONArray("parts");
            StringBuilder said = new StringBuilder();
            JSONArray answers = new JSONArray();
            for (int i = 0; ps != null && i < ps.length(); i++) {
                JSONObject p = ps.getJSONObject(i);
                if (p.has("text") && !p.optBoolean("thought")) said.append(p.optString("text"));
                JSONObject call = p.optJSONObject("functionCall");
                if (call == null) continue;
                String name = call.optString("name");
                JSONObject args = call.optJSONObject("args");
                if (args == null) args = new JSONObject();
                checkCancelled(status);
                String result;
                status.toolRound(name);
                if ("search_web".equals(name)) {
                    status.update("ఇంటర్నెట్‌లో వెతుకుతున్నాను…");
                    searched = true;
                    result = geminiSearch(key, args.optString("query"));
                } else if ("more_tools".equals(name)) {
                    result = moreTools(args);
                } else {
                    noteGroup(name);
                    status.update(Tools.statusFor(name));
                    JobProgress.ui = status;
                    result = tools.execute(name, args);
                    toolsRun++;
                }
                Object value;
                try { value = new JSONObject(result); } catch (Exception e) { value = result; }
                answers.put(new JSONObject().put("functionResponse", new JSONObject().put("name", name)
                        .put("response", new JSONObject().put("result", value))));
            }
            if (answers.length() == 0) {
                String reply = said.toString().trim();
                if (reply.isEmpty()) throw new Http.ApiError(0, "empty reply");
                return reply;
            }
            contents.put(new JSONObject().put("role", "user").put("parts", answers));
            status.update("ఆలోచిస్తున్నాను…");
        }
        throw new Http.ApiError(0, "too many tool rounds");
    }

    /** One Google Search through Gemini; a short answer with its sources. */
    private String geminiSearch(String key, String query) {
        try {
            JSONObject body = new JSONObject()
                    .put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", new JSONArray()
                            .put(new JSONObject().put("text", "Search the web and answer briefly with the facts (numbers, dates, names) and where they come from: " + query)))))
                    .put("tools", new JSONArray().put(new JSONObject().put("google_search", new JSONObject())))
                    .put("generationConfig", geminiConfig(prefs, 0));
            return new JSONObject().put("ok", true).put("answer", geminiText(geminiCall(prefs, key, body))).toString();
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":\"search failed: " + String.valueOf(e.getMessage()).replace("\"", "'") + "\"}";
        }
    }

    // ---------------------------------------------------------------- OpenAI

    private String openAi(String system, List<String[]> turns, String text, String img, Status status) throws Exception {
        String key = prefs.apiKey();
        JSONArray input = new JSONArray();
        for (String[] t : turns) input.put(new JSONObject().put("role", t[0]).put("content", t[1]));
        JSONArray content = new JSONArray().put(new JSONObject().put("type", "input_text").put("text", text));
        if (img != null) content.put(isPdf(img)
                ? new JSONObject().put("type", "input_file").put("filename", pdfName(img)).put("file_data", "data:application/pdf;base64," + pdfData(img))
                : new JSONObject().put("type", "input_image").put("image_url", "data:image/jpeg;base64," + img));
        input.put(new JSONObject().put("role", "user").put("content", content));

        String previous = null;
        JSONArray next = input;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            checkCancelled(status);
            JSONArray toolList = tools.openAiTools(allowedNow()); // (⚡ A: this question's jobs; more_tools may add some)
            if (prefs.webSearch()) toolList.put(new JSONObject().put("type", "web_search"));
            JSONObject body = new JSONObject()
                    .put("model", prefs.model())
                    .put("instructions", system)
                    .put("input", next)
                    .put("tools", toolList);
            if (previous != null) body.put("previous_response_id", previous);
            // Quick answers: a voice assistant should not "think" for long (models without this option ignore it below).
            if (!noReasoningOption) body.put("reasoning", new JSONObject().put("effort", deep ? "high" : "low"));
            JSONObject res;
            try {
                res = counted(() -> Http.post("https://api.openai.com/v1/responses", body, "Authorization", "Bearer " + key));
            } catch (Http.ApiError e) {
                if (noReasoningOption || e.status != 400 || String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT).indexOf("reasoning") < 0) throw e;
                noReasoningOption = true; // this model has no reasoning setting: ask again without it
                body.remove("reasoning");
                res = counted(() -> Http.post("https://api.openai.com/v1/responses", body, "Authorization", "Bearer " + key));
            }
            previous = res.optString("id", null);

            JSONArray out = res.optJSONArray("output");
            StringBuilder said = new StringBuilder();
            JSONArray results = new JSONArray();
            if (out != null) {
                for (int i = 0; i < out.length(); i++) {
                    JSONObject item = out.getJSONObject(i);
                    String type = item.optString("type");
                    if ("message".equals(type)) {
                        JSONArray parts = item.optJSONArray("content");
                        if (parts == null) continue;
                        for (int k = 0; k < parts.length(); k++) {
                            JSONObject p = parts.getJSONObject(k);
                            if ("output_text".equals(p.optString("type"))) said.append(p.optString("text"));
                        }
                    } else if ("web_search_call".equals(type)) {
                        searched = true;
                    } else if ("function_call".equals(type)) {
                        String name = item.optString("name");
                        status.update(Tools.statusFor(name));
                        JobProgress.ui = status;
                        JSONObject args;
                        try { args = new JSONObject(item.optString("arguments", "{}")); } catch (Exception e) { args = new JSONObject(); }
                        checkCancelled(status);
                        status.toolRound(name);
                        String result;
                        if ("more_tools".equals(name)) result = moreTools(args);
                        else { noteGroup(name); result = tools.execute(name, args); toolsRun++; }
                        results.put(new JSONObject()
                                .put("type", "function_call_output")
                                .put("call_id", item.optString("call_id"))
                                .put("output", result));
                    }
                }
            }
            if (results.length() == 0) {
                String reply = said.toString().trim();
                if (reply.isEmpty()) throw new Http.ApiError(0, "empty reply");
                return reply;
            }
            status.update("ఆలోచిస్తున్నాను…");
            next = results;
        }
        throw new Http.ApiError(0, "too many tool rounds");
    }

    // ---------------------------------------------------------------- Anthropic

    private String anthropic(String system, List<String[]> turns, String text, String img, Status status) throws Exception {
        String key = prefs.apiKey();
        JSONArray messages = new JSONArray();
        for (String[] t : turns) messages.put(new JSONObject().put("role", t[0]).put("content", t[1]));
        JSONArray content = new JSONArray();
        if (img != null) {
            content.put(isPdf(img)
                    ? new JSONObject().put("type", "document").put("source", new JSONObject()
                        .put("type", "base64").put("media_type", "application/pdf").put("data", pdfData(img)))
                    : new JSONObject().put("type", "image").put("source", new JSONObject()
                        .put("type", "base64").put("media_type", "image/jpeg").put("data", img)));
        }
        content.put(new JSONObject().put("type", "text").put("text", text));
        messages.put(new JSONObject().put("role", "user").put("content", content));

        for (int round = 0; round < MAX_ROUNDS; round++) {
            checkCancelled(status);
            JSONArray toolList = tools.anthropicTools(allowedNow()); // (⚡ A: this question's jobs; more_tools may add some)
            if (prefs.webSearch()) {
                toolList.put(new JSONObject()
                        .put("type", "web_search_20250305")
                        .put("name", "web_search")
                        .put("max_uses", 3));
            }
            // 4096: newer Claude models always think a little, and that counts in max_tokens
            JSONObject body = new JSONObject()
                    .put("model", prefs.model())
                    .put("max_tokens", deep ? 16000 : 4096)
                    .put("system", keepSystem(system, toolList))
                    .put("messages", messages)
                    .put("tools", toolList);
            String model = prefs.model();
            int mode = deep ? claudeThinking.getOrDefault(model, 1) : 0;
            claudeThinkingTo(body, mode);
            JSONObject res;
            while (true) {
                try {
                    final JSONObject sentA = body;
                    res = counted(() -> Http.post("https://api.anthropic.com/v1/messages", sentA, "x-api-key", key, "anthropic-version", "2023-06-01"));
                    break;
                } catch (Http.ApiError e) {
                    String msg = String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
                    boolean aboutThinking = msg.contains("thinking") || msg.contains("effort") || msg.contains("output_config");
                    if (mode == 0 || e.status != 400 || !aboutThinking) throw e;
                    mode = mode == 1 ? 2 : 0; // the same model, the next way of thinking it accepts
                    claudeThinking.put(model, mode);
                    claudeThinkingTo(body, mode);
                }
            }
            JSONArray blocks = res.optJSONArray("content");
            if (blocks == null) blocks = new JSONArray();
            String stop = res.optString("stop_reason");
            for (int i = 0; i < blocks.length(); i++) if ("server_tool_use".equals(blocks.getJSONObject(i).optString("type"))) searched = true;
            messages.put(new JSONObject().put("role", "assistant").put("content", blocks));

            if ("tool_use".equals(stop)) {
                JSONArray results = new JSONArray();
                for (int i = 0; i < blocks.length(); i++) {
                    JSONObject b = blocks.getJSONObject(i);
                    if (!"tool_use".equals(b.optString("type"))) continue;
                    String name = b.optString("name");
                    status.update(Tools.statusFor(name));
                        JobProgress.ui = status;
                    JSONObject args = b.optJSONObject("input");
                    checkCancelled(status);
                    status.toolRound(name);
                    String result;
                    if ("more_tools".equals(name)) result = moreTools(args);
                    else { noteGroup(name); result = tools.execute(name, args == null ? new JSONObject() : args); toolsRun++; }
                    results.put(new JSONObject()
                            .put("type", "tool_result")
                            .put("tool_use_id", b.optString("id"))
                            .put("content", result));
                }
                messages.put(new JSONObject().put("role", "user").put("content", results));
                status.update("ఆలోచిస్తున్నాను…");
                continue;
            }
            if ("pause_turn".equals(stop)) {
                status.update("ఇంటర్నెట్‌లో వెతుకుతున్నాను…");
                continue;
            }
            StringBuilder said = new StringBuilder();
            for (int i = 0; i < blocks.length(); i++) {
                JSONObject b = blocks.getJSONObject(i);
                if ("text".equals(b.optString("type"))) said.append(b.optString("text"));
            }
            String reply = said.toString().trim();
            if (reply.isEmpty()) throw new Http.ApiError(0, "empty reply");
            return reply;
        }
        throw new Http.ApiError(0, "too many tool rounds");
    }
}
