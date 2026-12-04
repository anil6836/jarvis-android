package com.anil.jarvis;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 🖼️ The studio's picture-AI jobs (camera + studio build 5, 4 Dec 2026), pure Java (desk-tested): what each job asks the
 * AI (in English; his own words may be Telugu), which companies can do it, how big a picture each takes, what it costs
 * about, and what is refused. Paid, only on his tap (cost first); the AI and the model are always his choice (boxes
 * start empty; Jarvis never picks); the original is never changed; one photo goes to the one AI he chose.
 */
final class PhotoAiJobs {
    private PhotoAiJobs() {}

    static final int EDIT = 0, UP = 1, MASK = 2, PAD = 3, MULTI = 4, SEE = 5;

    static final class Job {
        final String id, name, help;
        final int kind;
        final String[][] options; // {id, Telugu name, English words}
        final boolean words;      // his words: needed ("words") or optional notes ("color")
        Job(String id, String name, int kind, String help, String[][] options, boolean words) {
            this.id = id; this.name = name; this.kind = kind; this.help = help; this.options = options; this.words = words;
        }
    }

    /** Never changed by any job (said to every picture AI). */
    static final String RULES = " Keep it looking like a real, natural photograph. Keep every person exactly as they are: the same face, identity, "
            + "age, body shape, skin colour, hair, expression and pose; never swap, replace or beautify faces. Do not add or remove people. "
            + "Do not add any text, letters, numbers, logos, brand names, signatures or watermarks.";

    /** For drawn styles: people stay themselves, nothing copied. */
    static final String STYLE_RULES = " Keep every person recognisable as themselves (the same features, skin colour, hair and clothes); never swap "
            + "faces. Do not imitate any named artist, studio, brand or existing character. Do not add any text, letters, logos or watermarks.";

    static final String[][] SKIES = {{"blue", "☀️ నీలాకాశం", "a clear blue sky with a few soft white clouds"},
            {"sunset", "🌇 సూర్యాస్తమయం", "a warm golden sunset sky"}, {"clouds", "⛅ మబ్బులు", "a dramatic sky with big clouds"},
            {"night", "🌙 నక్షత్రాలు", "a clear night sky full of stars"}};
    static final String[][] LIGHTS = {{"morning", "🌅 ఉదయం వెలుగు", "soft, warm early-morning sunlight"},
            {"golden", "🌇 సాయంత్రం బంగారు", "warm golden-hour evening light coming from the side"},
            {"studio", "💡 స్టూడియో వెలుగు", "soft, even studio lighting that removes harsh shadows"},
            {"soft", "☁️ మెత్తని వెలుగు", "soft, diffused light like a bright overcast day"}};
    static final String[][] SIDES = {{"more", "↔️ అన్ని వైపులా కొంచెం", ""}, {"wide", "🖥️ వెడల్పుగా (16:9)", ""},
            {"tall", "📱 పొడవుగా (9:16)", ""}, {"square", "⬛ చతురస్రం (1:1)", ""}};
    static final String[][] STYLES = {{"oil", "🖼️ నూనె పెయింటింగ్", "an oil painting with visible brush strokes"},
            {"water", "💧 వాటర్‌కలర్", "a soft watercolour painting"}, {"pencil", "✏️ పెన్సిల్ స్కెచ్", "a detailed pencil sketch on white paper"},
            {"cartoon", "🙂 కార్టూన్", "a clean, friendly cartoon illustration"}, {"clay", "🧸 మట్టి బొమ్మ", "a cute handmade clay-figure scene"},
            {"comic", "💥 కామిక్", "a bold comic-book drawing with ink lines and flat colours"}};
    static final String[][] POSTERS = {{"wedding", "💍 పెళ్ళి", "a wedding invitation"}, {"birthday", "🎂 పుట్టినరోజు", "a birthday celebration"},
            {"festival", "🪔 పండుగ", "a colourful Indian festival"}, {"home", "🏠 గృహప్రవేశం", "a house-warming (griha pravesham) ceremony"}};

    static final Job[] JOBS = {
            new Job("repair", "🩹 పాత / పాడైన ఫోటో బాగుచేయి", EDIT, "గీతలు, మరకలు, చిరుగులు, పసుపు రంగు పోయి ఫోటో కొత్తగా అవుతుంది. ముఖాలు మార్చకూడదని AI కి చెబుతాను.", null, false),
            new Job("deblur", "🌫️ బాగా బ్లర్ సరిచేయి", EDIT, "చేయి కదిలి / ఫోకస్ తప్పి మసకైన ఫోటో స్పష్టంగా. బాగా మసకైతే ముఖాలు కొంచెం మారవచ్చు: ⚖️ తో పోల్చి చూడండి.", null, false),
            new Job("up4", "🔍 4× స్పష్టంగా పెద్దది", UP, "చిన్న ఫోటో 4 రెట్లు పెద్దగా, వివరాలతో (ప్రింట్‌కి). పెద్దది చేసే AI లు మాత్రమే (Venice, Stability, fal).", null, false),
            new Job("color", "⚫→🌈 నలుపు-తెలుపుకి రంగులు", EDIT, "నలుపు-తెలుపు / సెపియా ఫోటోకి సహజ రంగులు. రంగు తప్పితే \"చొక్కా నీలం\" లాగా రాసి మళ్ళీ.", null, true),
            new Job("words", "🪄 మాటలతో మార్చు", EDIT, "ఏం మార్చాలో తెలుగులో రాయండి / చెప్పండి (ఉదా: \"వెనకాల గోడ తెల్లగా చేయి\"). మిగతాది మారదు.", null, true),
            new Job("erase", "🧽 పెద్దవి చెరుపు (AI)", MASK, "నడిచే మనుషులు, కరెంట్ వైర్లు, పెద్ద వస్తువులు: వాటి మీద వేలితో ఎరుపు రంగు వేయండి.", null, false),
            new Job("sky", "🌅 ఆకాశం మార్చు", EDIT, "ఆకాశం మాత్రమే మారుతుంది; వెలుగు దానికి తగ్గట్టు.", SKIES, false),
            new Job("light", "💡 వెలుగు మార్చు", EDIT, "అదే ఫోటో, వేరే వెలుగుతో.", LIGHTS, false),
            new Job("expand", "↔️ అంచులు పెంచు", PAD, "ఫోటో అంచుల బయట కూడా దృశ్యం కొనసాగేలా AI నింపుతుంది (ఉదా: స్టేటస్‌కి పొడవుగా).", SIDES, false),
            new Job("style", "🎭 శైలి (పెయింటింగ్ / స్కెచ్…)", EDIT, "మా సొంత శైలులు, లేదా మీరు దాచుకున్న మాటలు. ఎవరి శైలినీ కాపీ చేయను.", STYLES, false),
            new Job("product", "📦 అమ్మకానికి వస్తువు ఫోటో", EDIT, "వస్తువు అలాగే, తెల్లని నేపథ్యం, స్టూడియో వెలుగు (OLX / WhatsApp లో అమ్మడానికి).", null, false),
            new Job("poster", "🎉 ఆహ్వానం / పోస్టర్ నేపథ్యం", EDIT, "ఫోటో చుట్టూ అలంకరణ, పైన / కింద అక్షరాలకి ఖాళీ. తెలుగు అక్షరాలు తర్వాత 🔤 తో ఫోన్ రాస్తుంది.", POSTERS, false),
            new Job("group", "👨‍👩‍👦 గుంపు ఫోటో: అందరూ బాగున్నది", MULTI, "ఒకే నిమిషంలో తీసిన 2–5 ఫోటోల నుంచి అందరి కళ్ళు తెరిచి, నవ్వుతూ ఉన్న ఒక్క ఫోటో (అవే మనుషులు).", null, false),
            new Job("score", "👁️ ఫోటోకి మార్కు", SEE, "మీ Jarvis మెదడు ఫోటో చూసి 10 కి మార్కు, ఏది బాగుంది, ఏది మార్చాలి చెబుతుంది.", null, false)};

    /** 👔 (build 6) the dress advisor's picture-AI jobs (not in the studio's list). */
    static final Job[] DRESS = {
            new Job("tryon", "🧍 వేసుకుని చూడు", MULTI, "మీ ఫోటో + మీ అల్మారాలోని బట్టలు: అవి వేసుకుంటే ఎలా ఉంటుందో (బొమ్మ AI, మీ టచ్‌తో).", null, false),
            new Job("hair", "✂️ హెయిర్ / గడ్డం", EDIT, "మీ సెల్ఫీ మీద వేరే హెయిర్ కట్ / గడ్డం ఎలా ఉంటుందో (బొమ్మ AI, మీ టచ్‌తో).", DressSense.HAIR, false)};

    static Job job(String id) {
        for (Job j : JOBS) if (j.id.equals(id)) return j;
        for (Job j : DRESS) if (j.id.equals(id)) return j;
        return null;
    }

    static String[] option(Job j, String id) {
        if (j.options == null) return null;
        for (String[] o : j.options) if (o[0].equals(id)) return o;
        return j.options[0];
    }

    // ================================================================ what the AI is told

    /** How the picture reaches the AI for MASK / PAD jobs. */
    static final int PLAIN = 0, WITH_MASK = 1, MARKED = 2, MARKED_SECOND = 3, PADDED = 4;

    /** The English instruction for the picture AI (option = an option id or his saved style words; words = his words). */
    static String prompt(Job j, String option, String words, int way) {
        String w = words == null ? "" : words.trim();
        switch (j.id) {
            case "repair":
                return "Restore this old or damaged photograph: remove scratches, dust, spots, cracks, tears, stains and creases, fix faded or "
                        + "yellowed colours and low contrast, and gently reduce noise. Keep the composition, every object and the background "
                        + "exactly the same; do not invent new details." + RULES;
            case "deblur":
                return "This photo is blurry (camera shake or out of focus). Make it sharp and clear: recover crisp edges and fine detail where "
                        + "it is plausible, without changing anything in the picture." + RULES;
            case "up4":
                return "Make this photo sharper and more detailed at a higher resolution: clean edges, fine natural detail, no noise. Do not "
                        + "change the content." + RULES;
            case "color":
                return "Colorize this black-and-white (or faded sepia) photograph with natural, realistic colours true to the place and era: "
                        + "natural skin tones, clothes, sky, plants and objects. Keep all detail and change nothing else."
                        + (w.isEmpty() ? "" : " Colour notes from the owner (may be in Telugu): \"" + w + "\".") + RULES;
            case "words":
                return "Edit this photo exactly as the owner asks (the request may be in Telugu): \"" + w + "\". Change only what is asked; "
                        + "keep everything else the same." + RULES;
            case "erase":
                if (way == WITH_MASK) return "Remove the object(s) in the masked area and fill it naturally with the surrounding background, as "
                        + "if they were never there. Change nothing outside the masked area." + RULES.replace(" Do not add or remove people.", " Do not add people.");
                if (way == MARKED_SECOND) return "The second picture is the same photo with the area to clean painted in translucent red. In the "
                        + "first picture, remove the object(s) under the red paint and fill that area naturally with the surrounding background, "
                        + "as if they were never there. Return the first picture edited, with no red marks. Change nothing else."
                        + RULES.replace(" Do not add or remove people.", " Do not add people.");
                return "Remove the object(s) painted over with translucent red, and the red paint itself; fill that area naturally with the "
                        + "surrounding background, as if they were never there. Change nothing else." + RULES.replace(" Do not add or remove people.", " Do not add people.");
            case "sky":
                return "Replace only the sky in this photo with " + option(j, option)[2] + ". Match the light and colours of the rest of the "
                        + "photo naturally to the new sky; keep everything else the same." + RULES;
            case "light":
                return "Relight this photo with " + option(j, option)[2] + ", keeping the same scene, people and objects; only the lighting "
                        + "changes." + RULES;
            case "expand":
                if (way == PADDED) return "This photo has plain grey borders around it. Fill the grey borders by naturally continuing the scene "
                        + "beyond the original edges, matching perspective, light and detail. Do not change the original part; leave no grey." + RULES;
                return "Extend this photo into the empty border: continue the scene naturally beyond the original edges, matching perspective, "
                        + "light and detail. Do not change the original part." + RULES;
            case "style": {
                String[] o = option(j, option);
                String what = o != null && o[0].equals(option) ? o[2] : option; // (his own saved style words)
                return "Turn this photo into " + what + ". Keep the same composition and the same people, objects and places." + STYLE_RULES;
            }
            case "product":
                return "Make this into a clean product photo for selling online: the main object exactly as it is (the same shape, colours, "
                        + "size, details and any labels it already has), centred on a plain white background with soft studio light and a gentle "
                        + "shadow. Remove the clutter around it. Do not add any new text or logos.";
            case "poster":
                return "Turn this photo into a beautiful background for " + option(j, option)[2] + " poster: keep the people and the main "
                        + "subject exactly as they are, add a tasteful decorative setting around them (flowers, lights, soft patterns), and leave "
                        + "clear empty space at the top and at the bottom for text that will be added later." + RULES;
            case "tryon":
                return DressSense.tryOnPrompt(Math.max(1, parseInt(option, 1)));
            case "hair":
                return DressSense.hairPrompt(option);
            case "group":
                return "These photos were taken within the same minute, of the same people in the same place. Make one photo, based on the "
                        + "first one, where every person looks their best: eyes open, looking at the camera, natural smiles, using each person's own "
                        + "appearance from these photos. Every person stays exactly themselves (the same face, identity, body and clothes); do not "
                        + "add or remove anyone; keep the background real. Do not add any text, logos or watermarks.";
            default:
                return w;
        }
    }

    /** Why his words are refused (faces swapped, documents, undressing, adding people), or null. */
    static String refused(String words) {
        if (words == null) return null;
        String w = " " + words.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ") + " ";
        if (has(w, "face swap", "faceswap", "swap face", "ఫేస్ స్వాప్", "ముఖం మార్చు", "ముఖం మార్చి", "ముఖం పెట్టు", "ముఖాన్ని పెట్టు", "ముఖం మార్పు", "లాగా కనిపించేలా"))
            return "ఒకరి ముఖం ఇంకొకరికి పెట్టను / ముఖాలు మార్చను.";
        if (has(w, "బట్టలు తీసే", "బట్టలు లేకుండా", "నగ్న", "nude", "naked", "undress", "remove clothes", "without clothes", "bikini"))
            return "బట్టలు తీసేయడం / అలాంటి మార్పులు చేయను.";
        if (has(w, "ఆధార్", "పాన్ కార్డ్", "సర్టిఫికెట్", "సర్టిఫికేట్", "బిల్లు మార్చు", "బిల్ మార్చు", "రసీదు", "ఐడీ కార్డ్", "aadhaar", "aadhar", "certificate",
                "pan card", "id card", "receipt", "invoice", "document", "సంతకం మార్చు", "signature"))
            return "పత్రాలు / ID లు / బిల్లులు / సంతకాలు మార్చను.";
        if (has(w, "మనిషిని పెట్టు", "మనిషిని కలుపు", "మనిషిని చేర్చు", "ని కూడా పెట్టు", "ని పక్కన పెట్టు", "add a person", "add person", "add someone", "add my", "put me with", "put my"))
            return "లేని మనిషిని ఫోటోలో పెట్టను (ఎవరూ అక్కడ లేనట్టు / ఉన్నట్టు చూపించను).";
        return null;
    }

    static int parseInt(String s, int dflt) { try { return Integer.parseInt(s.trim()); } catch (Exception e) { return dflt; } }

    static boolean has(String w, String... any) {
        for (String a : any) if (w.contains(a)) return true;
        return false;
    }

    // ================================================================ the companies

    static final String OPENAI = "openai", GEMINI = "gemini", VENICE = "venice", VENICE_UP = "venice-up", FAL = "fal", STABILITY = "stability";

    /** "company:model" → its parts. */
    static String company(String id) { int c = id == null ? -1 : id.indexOf(':'); return c < 0 ? "" : id.substring(0, c); }
    static String model(String id) { int c = id == null ? -1 : id.indexOf(':'); return c < 0 ? (id == null ? "" : id) : id.substring(c + 1); }

    static String companyName(String c) {
        switch (c) {
            case OPENAI: return "OpenAI";
            case GEMINI: return "Google Gemini";
            case VENICE: return "Venice.ai";
            case VENICE_UP: return "Venice.ai (పెద్దది)";
            case FAL: return "fal.ai";
            case STABILITY: return "Stability AI";
            default: return c;
        }
    }

    /** Stability's ready jobs: {model, name, credits ($0.01 each), which job}. */
    static final String[][] STABILITY_JOBS = {{"erase", "Erase (చెరుపు)", "5", "erase"}, {"outpaint", "Outpaint (అంచులు)", "4", "expand"},
            {"sky", "Search & replace (ఆకాశం)", "5", "sky"}, {"upscale-fast", "Fast 4× (చౌక)", "2", "up4"}, {"upscale-conservative", "Conservative (వివరంగా)", "40", "up4"}};

    /** Can this company / model do this job at all (fal: its schema decides at run time). */
    static boolean fits(String company, String model, Job j) {
        switch (j.kind) {
            case EDIT: return company.equals(OPENAI) || company.equals(GEMINI) || company.equals(VENICE) || company.equals(FAL)
                    || company.equals(STABILITY) && stabilityJob(model).equals(j.id);
            case UP: return company.equals(VENICE_UP) || company.equals(FAL) || company.equals(STABILITY) && stabilityJob(model).equals(j.id);
            case MASK: case PAD: return company.equals(OPENAI) || company.equals(GEMINI) || company.equals(VENICE) || company.equals(FAL)
                    || company.equals(STABILITY) && stabilityJob(model).equals(j.id);
            case MULTI: return company.equals(OPENAI) || company.equals(GEMINI);
            default: return false;
        }
    }

    static String stabilityJob(String model) {
        for (String[] s : STABILITY_JOBS) if (s[0].equals(model)) return s[3];
        return "";
    }

    static int stabilityCredits(String model) {
        for (String[] s : STABILITY_JOBS) if (s[0].equals(model)) return Integer.parseInt(s[2]);
        return 5;
    }

    /** How a MASK / PAD job's picture goes to this company. */
    static int way(String company, Job j) {
        if (j.kind == MASK) return company.equals(OPENAI) || company.equals(STABILITY) || company.equals(FAL) ? WITH_MASK : company.equals(GEMINI) ? MARKED_SECOND : MARKED;
        if (j.kind == PAD) return company.equals(OPENAI) || company.equals(FAL) ? WITH_MASK : company.equals(STABILITY) ? PLAIN : PADDED;
        return PLAIN;
    }

    /** The upscalers' factor. */
    static int upScale(String company, String model) {
        if (company.equals(VENICE_UP)) return "2".equals(model) ? 2 : 4;
        return 4;
    }

    /** The biggest picture (pixels) sent for this job to this company (upscalers: the result stays ≤ ~16.7 MP; others: their sizes). */
    static long maxPixels(String company, String model, Job j) {
        if (j.kind == UP) {
            if (company.equals(VENICE_UP)) return 16_777_216L / ((long) upScale(company, model) * upScale(company, model));
            return 1_048_576L; // (Stability's fast upscaler takes ≤ 1 MP; fal / others ×4 → ≤ 16 MP)
        }
        if (company.equals(OPENAI)) return 1536L * 1024L;
        if (company.equals(STABILITY)) return 4_000_000L;
        return 2048L * 1536L;
    }

    /** The long side limit (Stability's fast upscaler: 1536 a side). */
    static int maxSide(String company, String model) { return company.equals(STABILITY) && model.startsWith("upscale") ? 1536 : company.equals(OPENAI) ? 1536 : 2048; }

    /** {w, h} fitted under maxPixels and maxSide, keeping the shape (never bigger than the picture). */
    static int[] fit(int w, int h, long maxPixels, int maxSide) {
        double k = Math.min(1.0, Math.sqrt(maxPixels / Math.max(1.0, (double) w * h)));
        k = Math.min(k, maxSide / (double) Math.max(w, h));
        return new int[]{Math.max(1, (int) Math.floor(w * k)), Math.max(1, (int) Math.floor(h * k))};
    }

    // ================================================================ money (about; ₹ at Usage.INR)

    /** Venice's list prices for edit models (1K, docs.venice.ai/models/image, Dec 2026); others: from its list or unknown. */
    static final Object[][] VENICE_PRICES = {{"firered-image-edit", 0.04}, {"qwen-image-2-edit", 0.05}, {"qwen-image-3-edit", 0.04},
            {"qwen-edit-uncensored", 0.04}, {"seedream-v4-edit", 0.05}, {"nano-banana-2-edit", 0.10}, {"nano-banana-pro-edit", 0.18},
            {"gpt-image-2-edit", 0.34}, {"grok-imagine-edit", 0.03}, {"muse-image-edit", 0.02}, {"flux-2-max-edit", 0.12}};

    static double veniceUsd(String model) {
        for (Object[] p : VENICE_PRICES) if (p[0].equals(model)) return (Double) p[1];
        return -1;
    }

    /** Venice's upscaler: $0.02 for 2×, $0.08 for 4×. */
    static double veniceUpUsd(int scale) { return scale <= 2 ? 0.02 : 0.08; }

    static double stabilityUsd(String model) { return stabilityCredits(model) * 0.01; }

    /** fal's price for one run from its unit: per image / request, per megapixel of the result, per second (a guess of 10 s). −1 unknown. */
    static double falUsd(double unitPrice, String unit, double outMp) {
        if (unitPrice < 0 || unit == null) return -1;
        String u = unit.toLowerCase(Locale.ROOT);
        if (u.contains("megapixel") || u.equals("mp")) return unitPrice * Math.max(1, Math.ceil(outMp));
        if (u.contains("second")) return unitPrice * 10;
        if (u.contains("image") || u.contains("request") || u.contains("call") || u.contains("generation") || u.contains("unit") || u.contains("run")) return unitPrice;
        return -1;
    }

    /** "సుమారు ₹12" / "₹0.40" / "ధర తెలియదు". */
    static String rupees(double r) {
        if (r < 0) return "ధర తెలియదు";
        return r < 10 ? String.format(Locale.ENGLISH, "₹%.2f", r) : String.format(Locale.ENGLISH, "₹%.0f", r);
    }

    // ================================================================ ↔️ expanding

    /** The new canvas for expanding: {newW, newH, left, top}. */
    static int[] padding(int w, int h, String option) {
        int nw = w, nh = h;
        switch (option == null ? "more" : option) {
            case "wide": nw = Math.max(w, (int) Math.round(h * 16 / 9.0)); nh = Math.max(h, (int) Math.round(nw * 9 / 16.0)); break;
            case "tall": nh = Math.max(h, (int) Math.round(w * 16 / 9.0)); nw = Math.max(w, (int) Math.round(nh * 9 / 16.0)); break;
            case "square": nw = nh = Math.max(w, h); break;
            default: nw = (int) Math.round(w * 1.5); nh = (int) Math.round(h * 1.5);
        }
        if (nw == w && nh == h) { nw = (int) Math.round(w * 1.25); nh = (int) Math.round(h * 1.25); } // (already that shape: a little more each side)
        return new int[]{nw, nh, (nw - w) / 2, (nh - h) / 2};
    }

    // ================================================================ 👨‍👩‍👦 the same moment

    /** All taken within 3 minutes of each other (times in ms; 0 = unknown → false). */
    static boolean sameMoment(long[] times) {
        if (times == null || times.length < 2) return false;
        long lo = Long.MAX_VALUE, hi = Long.MIN_VALUE;
        for (long t : times) { if (t <= 0) return false; lo = Math.min(lo, t); hi = Math.max(hi, t); }
        return hi - lo <= 3 * 60_000L;
    }

    // ================================================================ 👁️ what his brain is asked (answers in Telugu)

    static final String SEE_SYSTEM = "You are Jarvis, a friendly photography coach for Anil. Answer in simple Telugu (Telugu script), short lines, "
            + "with the emojis given. Never identify, name or guess who any person is; speak of people only by their place in the picture. "
            + "Do not comment on anyone's body or looks; talk about the photo (light, focus, framing, background, moment, pose).";

    static String seePrompt(String what) {
        switch (what) {
            case "score":
                return "Look at this photo. Give it a mark out of 10 for an ordinary viewer (light, focus, framing, background, moment). Then: "
                        + "'✅' two things that are good, '⚠️' two things that hold it back, and '👉' one change for next time. Start with '⭐ N/10'.";
            case "coach":
                return "This is what the camera sees right now. Give three ideas for a better photo here. For each: '📍' where to stand and the "
                        + "camera height / angle, '🧍' the pose, '☀️' where the light should come from. Number them 1–3. Keep each idea to 3 short lines.";
            case "recipe":
                return "This is a photo Anil likes and wants to take himself. Explain how to take one like it: '🕒' time of day and light "
                        + "direction, '🔭' lens / zoom and distance, '📏' camera height and angle, '🧍' pose, '⚙️' settings (exposure, blur behind, "
                        + "colour), and '📍' what kind of place. Short lines.";
            case "choose":
                return "The top-left picture (marked 0) is what the camera sees now. The others (marked 1, 2, 3) are reference photos he likes. "
                        + "Which reference fits the current scene and light best, and why? Then say what to change now to get close to it. "
                        + "Start with '👉 N'.";
            default:
                return "Describe this photo briefly.";
        }
    }

    /** About how many tokens a 👁️ question takes {in, out}. */
    static final long[] SEE_TOKENS = {1900, 700};

    // ================================================================ his saved wordings (🪄 / 🎭)

    /** "name\twords" lines, newest first, at most 20, no duplicates. */
    static List<String[]> savedAdd(List<String[]> list, String name, String words) {
        List<String[]> out = new ArrayList<>();
        out.add(new String[]{name.trim(), words.trim()});
        for (String[] s : list) if (out.size() < 20 && !s[1].equals(words.trim()) && !s[0].equals(name.trim())) out.add(s);
        return out;
    }

    static String pack(List<String[]> list) {
        StringBuilder b = new StringBuilder();
        for (String[] s : list) b.append(s[0].replace('\t', ' ').replace('\n', ' ')).append('\t').append(s[1].replace('\t', ' ').replace('\n', ' ')).append('\n');
        return b.toString();
    }

    static List<String[]> unpack(String s) {
        List<String[]> out = new ArrayList<>();
        if (s == null) return out;
        for (String line : s.split("\n")) {
            int t = line.indexOf('\t');
            if (t > 0 && t < line.length() - 1) out.add(new String[]{line.substring(0, t), line.substring(t + 1)});
        }
        return out;
    }

    /** The jobs his voice can start: {words…} → job id (checked before the studio's other words). */
    static String[] voice(String said) {
        if (said == null) return null;
        String w = " " + said.toLowerCase(Locale.ROOT).replaceAll("[.,!?।]", " ").replaceAll("\\s+", " ").trim() + " ";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^ (?:ai|ఏఐ|ఎఐ) ?(?:తో|తోటి) (.+) $").matcher(w);
        if (m.find()) {
            String rest = m.group(1).trim();
            if (has(" " + rest + " ", "చెరిపే", "చెరుపు", "తీసేయి", "erase", "remove")) return new String[]{"erase", ""};
            String[] k = voice(rest);
            if (k != null && !k[0].equals("words")) return k;
            return new String[]{"words", rest};
        }
        if (has(w, "పాత ఫోటో బాగు", "పాడైన ఫోటో", "ఫోటో బాగుచేయి పాత", "చిరిగిన ఫోటో", "restore", "రీస్టోర్")) return new String[]{"repair", ""};
        if (has(w, "బ్లర్ పోగొట్టు", "మసక పోగొట్టు", "deblur", "బాగా బ్లర్")) return new String[]{"deblur", ""};
        if (has(w, " 4x ", "4×", "నాలుగు రెట్లు")) return new String[]{"up4", ""};
        if (has(w, "రంగులు పెట్టు", "రంగులు వేయి", "రంగుల్లోకి", "రంగులు నింపు", "colorize", "colourise", "colorise")) return new String[]{"color", ""};
        if (has(w, "ఆకాశం")) return new String[]{"sky", ""};
        if (has(w, "లైటింగ్ మార్చు", "వెలుగు మార్చు", "relight")) return new String[]{"light", ""};
        if (has(w, "అంచులు పెంచు", "అంచులు పెద్ద", "expand", "outpaint")) return new String[]{"expand", ""};
        if (has(w, "పెయింటింగ్", "స్కెచ్", "కార్టూన్", "వాటర్‌కలర్", "శైలి", "painting", "sketch", "cartoon")) return new String[]{"style", ""};
        if (has(w, "అమ్మకానికి", "ప్రోడక్ట్ ఫోటో", "product photo", "ఓఎల్ఎక్స్", "olx")) return new String[]{"product", ""};
        if (has(w, "పోస్టర్", "poster", "ఆహ్వానం నేపథ్యం")) return new String[]{"poster", ""};
        if (has(w, "గుంపు ఫోటో", "అందరూ బాగున్న", "group photo")) return new String[]{"group", ""};
        if (has(w, "మార్కు", "మార్కులు", "score", "రేటింగ్")) return new String[]{"score", ""};
        return null;
    }

    static List<String> ids() {
        List<String> l = new ArrayList<>();
        for (Job j : JOBS) l.add(j.id);
        return l;
    }

    static boolean anyOf(String v, String... list) { return Arrays.asList(list).contains(v); }
}
