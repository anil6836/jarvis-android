package com.anil.jarvis;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.anil.jarvis.PhotoAiJobs.EDIT;
import static com.anil.jarvis.PhotoAiJobs.FAL;
import static com.anil.jarvis.PhotoAiJobs.GEMINI;
import static com.anil.jarvis.PhotoAiJobs.MARKED;
import static com.anil.jarvis.PhotoAiJobs.MARKED_SECOND;
import static com.anil.jarvis.PhotoAiJobs.MASK;
import static com.anil.jarvis.PhotoAiJobs.MULTI;
import static com.anil.jarvis.PhotoAiJobs.OPENAI;
import static com.anil.jarvis.PhotoAiJobs.PAD;
import static com.anil.jarvis.PhotoAiJobs.STABILITY;
import static com.anil.jarvis.PhotoAiJobs.UP;
import static com.anil.jarvis.PhotoAiJobs.VENICE;
import static com.anil.jarvis.PhotoAiJobs.VENICE_UP;
import static com.anil.jarvis.PhotoAiJobs.WITH_MASK;

/**
 * 🖼️ The studio's picture AI over the network (camera + studio build 5, 4 Dec 2026): OpenAI (gpt-image…), Google Gemini
 * (…image), Venice.ai (edit models + its upscaler), fal.ai (one key → many models; each model's own input schema is read
 * from fal) and Stability AI (erase / outpaint / sky / upscale). The model is always his pick (boxes start empty; an
 * empty box uses the workshop's "స్టూడియో ఫోటో AI" for picture edits); cost is shown first and he taps; only the one
 * picture goes to the one company he chose; nothing is kept elsewhere by Jarvis. Errors are said honestly — never
 * another model in its place. Call run() / choices() / see() from a worker thread.
 */
final class PhotoAi {
    private PhotoAi() {}

    static final String K_JOB = "photo_ai_", K_SAVED = "photo_ai_saved_";
    /** Written inside AI-made studio copies (🪪 passport photos refuse them, like 😊 touched-up ones). */
    static final String AI_MARK = "JarvisStudioAI";

    /** A reason a job can't run, in his words. */
    static final class Problem extends Exception { Problem(String s) { super(s); } }

    // ================================================================ keys and his choice

    static String falKey(Prefs p) { return p.sp.getString("fal_key", "").trim(); }
    static String stabilityKey(Prefs p) { return p.sp.getString("stability_key", "").trim(); }

    static String key(Context c, Prefs p, String company) {
        switch (company) {
            case OPENAI: return p.openAiKey().trim();
            case GEMINI: return p.geminiKey().trim();
            case VENICE: case VENICE_UP: return FreeBrain.key(c).replaceAll("[^\\x21-\\x7E]", "");
            case FAL: return falKey(p).replaceAll("[^\\x21-\\x7E]", "");
            case STABILITY: return stabilityKey(p).replaceAll("[^\\x21-\\x7E]", "");
            default: return "";
        }
    }

    /** The model he chose for this job ("company:model"); an empty box uses the workshop's studio photo AI for picture edits. */
    static String chosen(Prefs p, PhotoAiJobs.Job j) {
        String id = p.sp.getString(K_JOB + j.id, "").trim();
        if (!id.isEmpty()) return id;
        if (j.kind == EDIT || j.kind == MASK || j.kind == PAD || j.kind == MULTI) {
            String m = p.workshopImageModel().trim().replaceFirst("^models/", "");
            if (!m.isEmpty()) return (m.toLowerCase(Locale.ROOT).startsWith("gemini") ? GEMINI : OPENAI) + ":" + m;
        }
        return "";
    }

    static boolean fromWorkshop(Prefs p, PhotoAiJobs.Job j) { return p.sp.getString(K_JOB + j.id, "").trim().isEmpty() && !chosen(p, j).isEmpty(); }

    static String label(String id) { return PhotoAiJobs.companyName(PhotoAiJobs.company(id)) + " · " + PhotoAiJobs.model(id); }

    // ================================================================ cost (about)

    /** About how many rupees this job costs on this model (−1 = not known). outW / outH: the picture's size; images: how many go. */
    static double estimate(Context c, Prefs p, String id, PhotoAiJobs.Job j, int outW, int outH, int images) {
        if (j.kind == PhotoAiJobs.SEE) return Usage.cost(p.model(), PhotoAiJobs.SEE_TOKENS[0], 0, PhotoAiJobs.SEE_TOKENS[1]) * Usage.INR;
        String co = PhotoAiJobs.company(id), m = PhotoAiJobs.model(id);
        double usd;
        switch (co) {
            case OPENAI: return Workshop.imageRupees(m, 4000 + Math.max(0, images - 1) * 1500L, 1600);
            case GEMINI: return Workshop.imageRupees(m, 1800 + Math.max(0, images - 1) * 1300L, 1300);
            case VENICE:
                usd = PhotoAiJobs.veniceUsd(m);
                if (usd < 0) usd = p.sp.getFloat("pai_vp_" + m, -1f);
                break;
            case VENICE_UP: usd = PhotoAiJobs.veniceUpUsd(PhotoAiJobs.upScale(co, m)); break;
            case STABILITY: usd = PhotoAiJobs.stabilityUsd(m); break;
            case FAL: {
                String pr = p.sp.getString("pai_fp_" + m, "");
                int bar = pr.indexOf('|');
                double unit = -1;
                try { if (bar > 0) unit = Double.parseDouble(pr.substring(0, bar)); } catch (Exception ignored) {}
                double mp = outW * (double) outH / 1e6 * (j.kind == UP ? 16 : 1);
                usd = bar > 0 ? PhotoAiJobs.falUsd(unit, pr.substring(bar + 1), mp) : -1;
                break;
            }
            default: usd = -1;
        }
        return usd < 0 ? -1 : usd * Usage.INR;
    }

    // ================================================================ 🔁 the lists from each company (his pick)

    static final class Choice {
        final String id, label;
        final double rupees;
        Choice(String id, String label, double rupees) { this.id = id; this.label = label; this.rupees = rupees; }
    }

    /** What fal is searched for, per job. */
    private static String falQuery(PhotoAiJobs.Job j) {
        switch (j.id) {
            case "repair": return "restore";
            case "deblur": return "deblur";
            case "up4": return "upscale";
            case "color": return "colorize";
            case "erase": return "object removal";
            case "expand": return "outpaint";
            default: return "image edit";
        }
    }

    /** Every model of every company he has a key for that can do this job, with its cost (cheapest first). */
    static List<Choice> choices(Context c, Prefs p, PhotoAiJobs.Job j, int w, int h, int images, StringBuilder problems) {
        List<Choice> out = new ArrayList<>();
        String[] cos = {OPENAI, GEMINI, VENICE, VENICE_UP, FAL, STABILITY};
        for (String co : cos) {
            if (co.equals(STABILITY) ? stabilityFor(j).isEmpty() : !PhotoAiJobs.fits(co, "", j)) continue;
            String k = key(c, p, co);
            if (k.isEmpty()) continue;
            try {
                switch (co) {
                    case OPENAI:
                        for (Models.Item it : Models.list(Models.OPENAI_IMAGE, k)) add(out, c, p, OPENAI + ":" + it.id, "OpenAI · " + it.id, j, w, h, images);
                        break;
                    case GEMINI:
                        for (Models.Item it : Models.list(Models.GEMINI_IMAGE, k))
                            add(out, c, p, GEMINI + ":" + it.id, "Gemini · " + (it.name.isEmpty() ? it.id : it.name + " (" + it.id + ")"), j, w, h, images);
                        break;
                    case VENICE:
                        for (String[] m : veniceEdits(p, k)) add(out, c, p, VENICE + ":" + m[0], "Venice · " + m[1], j, w, h, images);
                        break;
                    case VENICE_UP:
                        add(out, c, p, VENICE_UP + ":2", "Venice · upscaler 2×", j, w, h, images);
                        add(out, c, p, VENICE_UP + ":4", "Venice · upscaler 4×", j, w, h, images);
                        break;
                    case FAL:
                        for (String[] m : falModels(p, k, falQuery(j))) add(out, c, p, FAL + ":" + m[0], "fal · " + m[1], j, w, h, images);
                        break;
                    case STABILITY:
                        for (String[] s : PhotoAiJobs.STABILITY_JOBS) if (s[3].equals(j.id)) add(out, c, p, STABILITY + ":" + s[0], "Stability · " + s[1], j, w, h, images);
                        break;
                }
            } catch (Exception e) {
                problems.append(PhotoAiJobs.companyName(co)).append(": ").append(why(e)).append('\n');
            }
        }
        out.sort((a, b) -> Double.compare(a.rupees < 0 ? 1e9 : a.rupees, b.rupees < 0 ? 1e9 : b.rupees));
        return out;
    }

    private static String stabilityFor(PhotoAiJobs.Job j) {
        for (String[] s : PhotoAiJobs.STABILITY_JOBS) if (s[3].equals(j.id)) return s[0];
        return "";
    }

    private static void add(List<Choice> out, Context c, Prefs p, String id, String label, PhotoAiJobs.Job j, int w, int h, int images) {
        if (!PhotoAiJobs.fits(PhotoAiJobs.company(id), PhotoAiJobs.model(id), j)) return;
        double r = estimate(c, p, id, j, w, h, images);
        out.add(new Choice(id, label + " · " + (r < 0 ? "ధర తెలియదు" : "సుమారు " + PhotoAiJobs.rupees(r)), r));
    }

    /** Venice's edit models {id, name} (its list; kept price per model when it gives one). */
    private static List<String[]> veniceEdits(Prefs p, String key) throws Exception {
        List<String[]> out = new ArrayList<>();
        for (String type : new String[]{"inpaint", "image"}) {
            JSONObject res;
            try { res = Http.get(FreeBrain.BASE + "/models?type=" + type, "Authorization", "Bearer " + key); }
            catch (Http.ApiError e) { if (e.status == 400 || e.status == 404) continue; throw e; }
            JSONArray data = res.optJSONArray("data");
            for (int i = 0; data != null && i < data.length(); i++) {
                JSONObject o = data.optJSONObject(i);
                String id = o == null ? "" : o.optString("id");
                if (id.isEmpty() || !id.toLowerCase(Locale.ROOT).contains("edit")) continue;
                boolean dup = false;
                for (String[] x : out) if (x[0].equals(id)) { dup = true; break; }
                if (dup) continue;
                JSONObject spec = o.optJSONObject("model_spec");
                String name = spec == null ? "" : spec.optString("name");
                double usd = firstUsd(spec == null ? null : spec.opt("pricing"));
                if (usd > 0) p.sp.edit().putFloat("pai_vp_" + id, (float) usd).apply();
                out.add(new String[]{id, name.isEmpty() ? id : name + " (" + id + ")"});
            }
            if (!out.isEmpty()) break;
        }
        if (out.isEmpty()) out.add(new String[]{"firered-image-edit", "firered-image-edit"}); // (Venice's default edit model)
        return out;
    }

    /** The first dollar price inside a pricing object (its smallest positive "usd"), or −1. */
    private static double firstUsd(Object o) {
        double best = -1;
        if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            for (Iterator<String> it = j.keys(); it.hasNext(); ) {
                String k = it.next();
                Object v = j.opt(k);
                double d = -1;
                if (k.equalsIgnoreCase("usd") && v instanceof Number) d = ((Number) v).doubleValue();
                else d = firstUsd(v);
                if (d > 0 && (best < 0 || d < best)) best = d;
            }
        } else if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) { double d = firstUsd(a.opt(i)); if (d > 0 && (best < 0 || d < best)) best = d; }
        }
        return best;
    }

    /** fal's models for these words {endpoint id, name} (image ones only), their prices kept. */
    private static List<String[]> falModels(Prefs p, String key, String q) throws Exception {
        JSONObject res = Http.get("https://api.fal.ai/v1/models?status=active&limit=40&q=" + URLEncoder.encode(q, "UTF-8"), "Authorization", "Key " + key);
        JSONArray ms = res.optJSONArray("models");
        List<String[]> out = new ArrayList<>();
        StringBuilder ids = new StringBuilder();
        for (int i = 0; ms != null && i < ms.length(); i++) {
            JSONObject o = ms.optJSONObject(i);
            if (o == null) continue;
            String id = o.optString("endpoint_id");
            JSONObject md = o.optJSONObject("metadata");
            String cat = md == null ? "" : md.optString("category").toLowerCase(Locale.ROOT);
            if (id.isEmpty() || !(cat.contains("image-to-image") || cat.contains("upscal") || cat.contains("image-editing") || cat.isEmpty())) continue;
            if (cat.contains("video") || cat.contains("audio") || cat.contains("3d")) continue;
            out.add(new String[]{id, (md == null || md.optString("display_name").isEmpty() ? id : md.optString("display_name") + " (" + id + ")")});
            if (out.size() <= 50) ids.append(ids.length() == 0 ? "" : ",").append(id);
        }
        if (ids.length() > 0) {
            try {
                JSONObject pr = Http.get("https://api.fal.ai/v1/models/pricing?endpoint_id=" + URLEncoder.encode(ids.toString(), "UTF-8").replace("%2C", ","),
                        "Authorization", "Key " + key);
                JSONArray ps = pr.optJSONArray("prices");
                android.content.SharedPreferences.Editor e = p.sp.edit();
                for (int i = 0; ps != null && i < ps.length(); i++) {
                    JSONObject o = ps.optJSONObject(i);
                    if (o == null || !"USD".equalsIgnoreCase(o.optString("currency", "USD"))) continue;
                    e.putString("pai_fp_" + o.optString("endpoint_id"), o.optDouble("unit_price", -1) + "|" + o.optString("unit"));
                }
                e.apply();
            } catch (Exception ignored) {} // (no prices: "ధర తెలియదు" beside them)
        }
        return out;
    }

    static String why(Exception e) {
        if (e instanceof Http.ApiError) {
            Http.ApiError x = (Http.ApiError) e;
            if (x.status == 401 || x.status == 403) return "key పనిచేయడం లేదు (" + x.status + "). ⚙️ లో key సరిగ్గా ఉందో చూడండి.";
            if (x.status == 402) return "ఆ ఖాతాలో డబ్బు / క్రెడిట్స్ అయిపోయాయి (402).";
            if (x.status == 429) return "చాలా అడిగాం / ఖాతా హద్దు (429): కాసేపు ఆగి మళ్ళీ.";
            if (x.status == 422 || x.status == 400 && String.valueOf(x.getMessage()).toLowerCase(Locale.ROOT).matches(".*(safety|policy|moderat|content).*"))
                return "AI ఈ ఫోటో / మాటలు చేయనంది (" + x.status + "): " + short200(x.getMessage());
            return "(" + x.status + ") " + short200(x.getMessage());
        }
        if (e instanceof java.net.UnknownHostException) return "ఇంటర్నెట్ లేదు.";
        if (e instanceof java.net.SocketTimeoutException) return "చాలా సేపు జవాబు రాలేదు.";
        if (e instanceof Problem) return e.getMessage();
        return short200(String.valueOf(e.getMessage()));
    }

    private static String short200(String s) { return s == null ? "" : s.length() > 200 ? s.substring(0, 200) + "…" : s; }

    // ================================================================ running a job

    static final class Out {
        byte[] bytes;
        String mime = "image/png";
        double rupees = -1;
    }

    /**
     * One job on one model. in = the picture (already the right size); area = where to edit (alpha > 0; MASK jobs);
     * pad = {newW, newH, left, top} (PAD jobs); more = the other photos (MULTI).
     */
    static Out run(Context c, Prefs p, String id, PhotoAiJobs.Job j, Bitmap in, Bitmap area, int[] pad, List<Bitmap> more, String option, String words) throws Exception {
        String co = PhotoAiJobs.company(id), m = PhotoAiJobs.model(id);
        if (co.isEmpty() || m.isEmpty()) throw new Problem("ఈ పనికి AI ఇంకా ఎంచుకోలేదు.");
        if (!PhotoAiJobs.fits(co, m, j)) throw new Problem(label(id) + " ఈ పని చేయదు: వేరే AI ఎంచుకోండి.");
        String key = key(c, p, co);
        if (key.isEmpty()) throw new Problem(PhotoAiJobs.companyName(co) + " key లేదు: ⚙️ లో పెట్టండి (మీరే టైప్ చేయాలి).");
        String refusal = PhotoAiJobs.refused(words);
        if (refusal != null) throw new Problem(refusal);
        int way = PhotoAiJobs.way(co, j);
        Bitmap pic = in, edit = area;
        boolean padMade = false;
        if (j.kind == PAD && !co.equals(STABILITY)) { pic = padded(in, pad); edit = border(pad, in.getWidth(), in.getHeight()); padMade = true; }
        String prompt = PhotoAiJobs.prompt(j, option, words, way);
        Out o;
        try {
            switch (co) {
                case OPENAI: o = openAi(key, m, j, pic, way == WITH_MASK ? edit : null, more, prompt); break;
                case GEMINI: {
                    List<Bitmap> imgs = new ArrayList<>();
                    imgs.add(pic);
                    if (way == MARKED_SECOND) imgs.add(marked(pic, edit));
                    if (more != null) imgs.addAll(more);
                    o = gemini(key, m, imgs, prompt);
                    break;
                }
                case VENICE: o = veniceEdit(key, m, way == MARKED ? marked(pic, edit) : pic, prompt); break;
                case VENICE_UP: o = veniceUp(key, PhotoAiJobs.upScale(co, m), pic); break;
                case STABILITY: o = stability(key, m, j, pic, edit, pad, option); break;
                case FAL: o = fal(p, key, m, j, pic, edit, way, prompt); break;
                default: throw new Problem("తెలియని AI: " + co);
            }
        } finally {
            if (padMade) { pic.recycle(); if (edit != null) edit.recycle(); }
        }
        if (o.rupees < 0) {
            int[] sz = size(o.bytes);
            o.rupees = estimate(c, p, id, j, sz[0] > 0 ? sz[0] : in.getWidth(), sz[1] > 0 ? sz[1] : in.getHeight(), 1 + (more == null ? 0 : more.size()));
        }
        return o;
    }

    private static int[] size(byte[] b) {
        if (b == null) return new int[]{0, 0};
        BitmapFactory.Options op = new BitmapFactory.Options();
        op.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(b, 0, b.length, op);
        return new int[]{op.outWidth, op.outHeight};
    }

    // ---- the pictures sent

    static byte[] jpeg(Bitmap b, int q) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, q, o);
        return o.toByteArray();
    }

    static byte[] png(Bitmap b) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, o);
        return o.toByteArray();
    }

    /** Is this pixel of the area to edit (alpha > half). */
    private static boolean[] editBits(Bitmap area, int w, int h) {
        Bitmap a = area.getWidth() == w && area.getHeight() == h ? area : Bitmap.createScaledBitmap(area, w, h, true);
        Bitmap al = a.getConfig() == Bitmap.Config.ALPHA_8 ? a : a.extractAlpha();
        int rb = al.getRowBytes();
        byte[] buf = new byte[rb * h];
        al.copyPixelsToBuffer(ByteBuffer.wrap(buf));
        boolean[] out = new boolean[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) out[y * w + x] = (buf[y * rb + x] & 255) > 127;
        if (al != a) al.recycle();
        if (a != area) a.recycle();
        return out;
    }

    /** OpenAI's mask: see-through where to edit, solid elsewhere (PNG, the picture's size). */
    static byte[] maskClear(Bitmap area, int w, int h) {
        boolean[] e = editBits(area, w, h);
        int[] px = new int[w * h];
        for (int i = 0; i < px.length; i++) px[i] = e[i] ? 0x00000000 : 0xFF000000;
        Bitmap b = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        byte[] out = png(b);
        b.recycle();
        return out;
    }

    /** Stability's / fal's mask: white where to edit, black elsewhere (PNG). */
    static byte[] maskWhite(Bitmap area, int w, int h) {
        boolean[] e = editBits(area, w, h);
        int[] px = new int[w * h];
        for (int i = 0; i < px.length; i++) px[i] = e[i] ? 0xFFFFFFFF : 0xFF000000;
        Bitmap b = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        byte[] out = png(b);
        b.recycle();
        return out;
    }

    /** The picture with the area painted translucent red (for AIs that take no mask). */
    static Bitmap marked(Bitmap pic, Bitmap area) {
        Bitmap b = pic.copy(Bitmap.Config.ARGB_8888, true);
        if (area == null) return b;
        boolean[] e = editBits(area, b.getWidth(), b.getHeight());
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        for (int i = 0; i < px.length; i++) if (e[i]) px[i] = StudioAi.mix(px[i], 0xFFFF1E3C, 0.62f);
        b.setPixels(px, 0, w, 0, 0, w, h);
        return b;
    }

    /** ↔️ The picture on a bigger grey canvas. */
    static Bitmap padded(Bitmap in, int[] pad) {
        Bitmap b = Bitmap.createBitmap(pad[0], pad[1], Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF808080);
        c.drawBitmap(in, pad[2], pad[3], new Paint(Paint.FILTER_BITMAP_FLAG));
        return b;
    }

    /** ↔️ The border to fill (a few pixels into the photo, so the join blends). */
    static Bitmap border(int[] pad, int w, int h) {
        Bitmap a = Bitmap.createBitmap(pad[0], pad[1], Bitmap.Config.ALPHA_8);
        Canvas c = new Canvas(a);
        c.drawColor(Color.BLACK);
        Paint clear = new Paint();
        clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        int in = Math.max(2, Math.min(w, h) / 150);
        c.drawRect(new Rect(pad[2] + in, pad[3] + in, pad[2] + w - in, pad[3] + h - in), clear);
        return a;
    }

    // ---- OpenAI (gpt-image…: the image-edit API; usage tokens → rupees)

    private static Out openAi(String key, String model, PhotoAiJobs.Job j, Bitmap pic, Bitmap edit, List<Bitmap> more, String prompt) throws Exception {
        boolean fidelity = model.toLowerCase(Locale.ROOT).startsWith("gpt-image-1") && !model.toLowerCase(Locale.ROOT).contains("mini");
        for (int round = 0; round < 2; round++) {
            Form f = new Form();
            f.field("model", model).field("prompt", prompt).field("n", "1");
            if (round == 0) { f.field("size", "auto").field("quality", "medium"); if (fidelity) f.field("input_fidelity", "high"); }
            boolean many = more != null && !more.isEmpty();
            f.file(many ? "image[]" : "image", "photo.jpg", "image/jpeg", jpeg(pic, 92));
            if (many) for (int i = 0; i < more.size(); i++) f.file("image[]", "photo" + (i + 2) + ".jpg", "image/jpeg", jpeg(more.get(i), 92));
            if (edit != null) f.file("mask", "mask.png", "image/png", maskClear(edit, pic.getWidth(), pic.getHeight()));
            Reply r = send("POST", "https://api.openai.com/v1/images/edits", f.done(), f.type(), "Authorization", "Bearer " + key);
            if (r.status >= 400) {
                String msg = errorText(r);
                String low = msg.toLowerCase(Locale.ROOT);
                if (round == 0 && r.status == 400 && (low.contains("size") || low.contains("quality") || low.contains("fidelity"))) continue; // (the same model without them)
                throw new Http.ApiError(r.status, msg);
            }
            JSONObject res = new JSONObject(new String(r.body, StandardCharsets.UTF_8));
            JSONArray data = res.optJSONArray("data");
            JSONObject d0 = data == null ? null : data.optJSONObject(0);
            if (d0 == null || !d0.has("b64_json")) throw new Http.ApiError(0, "బొమ్మ రాలేదు (ఈ మోడల్ బొమ్మని నేరుగా ఇవ్వలేదు)");
            Out o = new Out();
            o.bytes = Base64.decode(d0.optString("b64_json"), Base64.DEFAULT);
            o.mime = "image/" + res.optString("output_format", "png");
            JSONObject u = res.optJSONObject("usage");
            if (u != null) o.rupees = Workshop.imageRupees(model, u.optLong("input_tokens"), u.optLong("output_tokens"));
            return o;
        }
        throw new Http.ApiError(0, "బొమ్మ రాలేదు");
    }

    // ---- Google Gemini (…image models: pictures in, a picture out)

    private static Out gemini(String key, String model, List<Bitmap> imgs, String prompt) throws Exception {
        JSONArray parts = new JSONArray();
        for (Bitmap b : imgs) parts.put(new JSONObject().put("inline_data", new JSONObject().put("mime_type", "image/jpeg").put("data", Base64.encodeToString(jpeg(b, 90), Base64.NO_WRAP))));
        parts.put(new JSONObject().put("text", prompt));
        JSONObject body = new JSONObject()
                .put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts)))
                .put("generationConfig", new JSONObject().put("responseModalities", new JSONArray().put("TEXT").put("IMAGE")));
        Http.LONG_WAIT.set(true);
        JSONObject res;
        try { res = Http.post("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent", body, "x-goog-api-key", key); }
        finally { Http.LONG_WAIT.set(false); }
        JSONArray cands = res.optJSONArray("candidates");
        JSONObject c0 = cands == null ? null : cands.optJSONObject(0);
        JSONArray ps = c0 == null || c0.optJSONObject("content") == null ? null : c0.optJSONObject("content").optJSONArray("parts");
        Out o = new Out();
        for (int i = 0; ps != null && i < ps.length(); i++) {
            JSONObject pt = ps.optJSONObject(i);
            JSONObject d = pt == null ? null : (pt.has("inlineData") ? pt.optJSONObject("inlineData") : pt.optJSONObject("inline_data"));
            if (d != null && d.has("data")) {
                o.bytes = Base64.decode(d.optString("data"), Base64.DEFAULT);
                o.mime = d.optString("mimeType", d.optString("mime_type", "image/png"));
                break;
            }
        }
        if (o.bytes == null) {
            String fr = c0 == null ? "" : c0.optString("finishReason");
            JSONObject fb = res.optJSONObject("promptFeedback");
            String block = fb == null ? "" : fb.optString("blockReason");
            throw new Http.ApiError(0, "బొమ్మ రాలేదు" + (!block.isEmpty() ? " (AI చేయనంది: " + block + ")" : !fr.isEmpty() ? " (" + fr + ")" : ""));
        }
        JSONObject u = res.optJSONObject("usageMetadata");
        if (u != null) o.rupees = Workshop.imageRupees(model, u.optLong("promptTokenCount"), u.optLong("candidatesTokenCount") + u.optLong("thoughtsTokenCount"));
        return o;
    }

    // ---- Venice.ai (edit models; its upscaler)

    private static Out veniceEdit(String key, String model, Bitmap pic, String prompt) throws Exception {
        JSONObject body = new JSONObject().put("image", Base64.encodeToString(jpeg(pic, 92), Base64.NO_WRAP)).put("prompt", prompt).put("model", model);
        return binary(send("POST", FreeBrain.BASE + "/image/edit", body.toString().getBytes(StandardCharsets.UTF_8), "application/json", "Authorization", "Bearer " + key));
    }

    private static Out veniceUp(String key, int scale, Bitmap pic) throws Exception {
        JSONObject body = new JSONObject().put("image", Base64.encodeToString(jpeg(pic, 95), Base64.NO_WRAP)).put("scale", scale);
        return binary(send("POST", FreeBrain.BASE + "/image/upscale", body.toString().getBytes(StandardCharsets.UTF_8), "application/json", "Authorization", "Bearer " + key));
    }

    private static Out binary(Reply r) throws Exception {
        if (r.status >= 400) throw new Http.ApiError(r.status, errorText(r));
        if (r.type != null && r.type.contains("json")) throw new Http.ApiError(r.status, "బొమ్మ రాలేదు: " + short200(new String(r.body, StandardCharsets.UTF_8)));
        Out o = new Out();
        o.bytes = r.body;
        o.mime = r.type == null ? "image/png" : r.type;
        if (o.bytes == null || o.bytes.length < 100) throw new Http.ApiError(r.status, "బొమ్మ రాలేదు");
        return o;
    }

    // ---- Stability AI (its ready jobs)

    private static Out stability(String key, String model, PhotoAiJobs.Job j, Bitmap pic, Bitmap edit, int[] pad, String option) throws Exception {
        Form f = new Form();
        f.file("image", "photo.jpg", "image/jpeg", jpeg(pic, 93));
        String path;
        switch (model) {
            case "erase":
                path = "edit/erase";
                if (edit != null) f.file("mask", "mask.png", "image/png", maskWhite(edit, pic.getWidth(), pic.getHeight()));
                break;
            case "outpaint": {
                path = "edit/outpaint";
                int w = pic.getWidth(), h = pic.getHeight();
                int left = Math.min(2000, pad[2]), up = Math.min(2000, pad[3]), right = Math.min(2000, pad[0] - w - pad[2]), down = Math.min(2000, pad[1] - h - pad[3]);
                f.field("left", String.valueOf(Math.max(0, left))).field("right", String.valueOf(Math.max(0, right)))
                        .field("up", String.valueOf(Math.max(0, up))).field("down", String.valueOf(Math.max(0, down)));
                break;
            }
            case "sky":
                path = "edit/search-and-replace";
                f.field("search_prompt", "sky").field("prompt", PhotoAiJobs.option(j, option)[2]);
                break;
            case "upscale-fast": path = "upscale/fast"; break;
            case "upscale-conservative":
                path = "upscale/conservative";
                f.field("prompt", "a sharp, detailed, natural photograph");
                break;
            default: throw new Problem("Stability లో ఈ పని లేదు");
        }
        f.field("output_format", "jpeg");
        Http.LONG_WAIT.set(true);
        try {
            return binary(send("POST", "https://api.stability.ai/v2beta/stable-image/" + path, f.done(), f.type(), "Authorization", "Bearer " + key, "Accept", "image/*"));
        } finally { Http.LONG_WAIT.set(false); }
    }

    // ---- fal.ai (any model: its own input schema decides what is sent)

    /** {properties…} and {required…} of a fal model's input (read once from fal, kept). */
    static String[][] falSchema(Prefs p, String key, String endpoint) throws Exception {
        String kept = p.sp.getString("pai_fs_" + endpoint, "");
        if (!kept.isEmpty()) { String[] two = kept.split("\\|", -1); return new String[][]{two[0].isEmpty() ? new String[0] : two[0].split(","), two.length > 1 && !two[1].isEmpty() ? two[1].split(",") : new String[0]}; }
        JSONObject res = Http.get("https://api.fal.ai/v1/models?endpoint_id=" + URLEncoder.encode(endpoint, "UTF-8") + "&expand=openapi-3.0", "Authorization", "Key " + key);
        JSONArray ms = res.optJSONArray("models");
        JSONObject api = ms == null || ms.length() == 0 ? null : ms.optJSONObject(0).optJSONObject("openapi");
        List<String> props = new ArrayList<>(), req = new ArrayList<>();
        if (api != null) {
            JSONObject paths = api.optJSONObject("paths");
            JSONObject schema = null;
            for (Iterator<String> it = paths == null ? null : paths.keys(); it != null && it.hasNext() && schema == null; ) {
                JSONObject path = paths.optJSONObject(it.next());
                JSONObject post = path == null ? null : path.optJSONObject("post");
                schema = post == null ? null : requestSchema(api, post);
            }
            if (schema != null) {
                JSONObject pr = schema.optJSONObject("properties");
                for (Iterator<String> it = pr == null ? null : pr.keys(); it != null && it.hasNext(); ) props.add(it.next());
                JSONArray r = schema.optJSONArray("required");
                for (int i = 0; r != null && i < r.length(); i++) req.add(r.optString(i));
            }
        }
        p.sp.edit().putString("pai_fs_" + endpoint, String.join(",", props) + "|" + String.join(",", req)).apply();
        return new String[][]{props.toArray(new String[0]), req.toArray(new String[0])};
    }

    private static JSONObject requestSchema(JSONObject api, JSONObject post) {
        JSONObject rb = post.optJSONObject("requestBody");
        JSONObject content = rb == null ? null : rb.optJSONObject("content");
        JSONObject json = content == null ? null : content.optJSONObject("application/json");
        JSONObject s = json == null ? null : json.optJSONObject("schema");
        for (int depth = 0; s != null && depth < 5; depth++) {
            if (s.has("$ref")) { s = ref(api, s.optString("$ref")); continue; }
            JSONArray all = s.optJSONArray("allOf");
            if (all != null && all.length() > 0 && !s.has("properties")) { s = all.optJSONObject(0); continue; }
            return s;
        }
        return s;
    }

    private static JSONObject ref(JSONObject api, String ref) {
        if (!ref.startsWith("#/")) return null;
        Object o = api;
        for (String part : ref.substring(2).split("/")) { if (!(o instanceof JSONObject)) return null; o = ((JSONObject) o).opt(part); }
        return o instanceof JSONObject ? (JSONObject) o : null;
    }

    private static String pick(String[] props, String... names) {
        for (String n : names) for (String p : props) if (p.equals(n)) return p;
        return null;
    }

    private static Out fal(Prefs p, String key, String endpoint, PhotoAiJobs.Job j, Bitmap pic, Bitmap edit, int way, String prompt) throws Exception {
        String[][] sc = falSchema(p, key, endpoint);
        String[] props = sc[0], req = sc[1];
        if (props.length == 0) props = new String[]{"image_url", "prompt"};
        String img = pick(props, "image_url", "image", "input_image_url", "init_image_url", "image_urls"), mask = pick(props, "mask_url", "mask_image_url", "mask");
        String text = pick(props, "prompt", "instruction", "edit_prompt"), scale = pick(props, "upscale_factor", "scale", "upscaling_factor", "scale_factor");
        if (img == null) throw new Problem("ఈ fal మోడల్ ఫోటో తీసుకోదు: ఈ పనికి సరిపోదు.");
        boolean useMask = way == WITH_MASK && edit != null;
        Bitmap send = pic;
        if (useMask && mask == null) { // (no mask field: the area shown in red, said in words)
            if (text == null) throw new Problem("ఈ fal మోడల్‌కి ఎక్కడ మార్చాలో చెప్పే దారి లేదు: ఈ పనికి సరిపోదు.");
            send = marked(pic, edit);
            prompt = PhotoAiJobs.prompt(j, "", "", MARKED);
            useMask = false;
        }
        JSONObject body = new JSONObject();
        String dataUri = "data:image/jpeg;base64," + Base64.encodeToString(jpeg(send, 92), Base64.NO_WRAP);
        if (send != pic) send.recycle();
        if (img.equals("image_urls")) body.put(img, new JSONArray().put(dataUri)); else body.put(img, dataUri);
        if (useMask) body.put(mask, "data:image/png;base64," + Base64.encodeToString(maskWhite(edit, pic.getWidth(), pic.getHeight()), Base64.NO_WRAP));
        if (text != null) body.put(text, prompt);
        if (scale != null && j.kind == UP) body.put(scale, 4);
        List<String> known = java.util.Arrays.asList(img, mask, text, scale);
        for (String r : req) if (!known.contains(r)) throw new Problem("ఈ fal మోడల్‌కి \"" + r + "\" కూడా కావాలి: ఈ పనికి సరిపోదు, వేరే మోడల్ ఎంచుకోండి.");
        Http.LONG_WAIT.set(true);
        Reply r;
        try { r = send("POST", "https://fal.run/" + endpoint, body.toString().getBytes(StandardCharsets.UTF_8), "application/json", "Authorization", "Key " + key); }
        finally { Http.LONG_WAIT.set(false); }
        if (r.status >= 400) throw new Http.ApiError(r.status, errorText(r));
        JSONObject res = new JSONObject(new String(r.body, StandardCharsets.UTF_8));
        String url = imageUrl(res);
        if (url == null) throw new Http.ApiError(0, "బొమ్మ రాలేదు (fal జవాబులో బొమ్మ లేదు)");
        Out o = new Out();
        if (url.startsWith("data:")) {
            int comma = url.indexOf(',');
            o.bytes = Base64.decode(url.substring(comma + 1), Base64.DEFAULT);
            o.mime = url.substring(5, Math.max(5, url.indexOf(';')));
        } else {
            Reply g = send("GET", url, null, null);
            if (g.status >= 400) throw new Http.ApiError(g.status, "fal బొమ్మ తేలేకపోయాను");
            o.bytes = g.body;
            o.mime = g.type == null ? "image/png" : g.type;
        }
        String units = header(r, "X-Fal-Billable-Units");
        String pr = p.sp.getString("pai_fp_" + endpoint, "");
        int bar = pr.indexOf('|');
        try { if (units != null && bar > 0) o.rupees = Double.parseDouble(units) * Double.parseDouble(pr.substring(0, bar)) * Usage.INR; } catch (Exception ignored) {}
        return o;
    }

    /** The first picture's address in a fal answer ("image" / "images" first). */
    static String imageUrl(Object o) {
        if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            String u = j.optString("url", "");
            String ct = j.optString("content_type", "");
            if (!u.isEmpty() && (ct.startsWith("image/") || u.startsWith("data:image") || u.toLowerCase(Locale.ROOT).matches(".*\\.(png|jpe?g|webp)(\\?.*)?$"))) return u;
            for (String k : new String[]{"image", "images", "output", "result", "results"}) { Object v = j.opt(k); if (v != null) { String f = imageUrl(v); if (f != null) return f; } }
            for (Iterator<String> it = j.keys(); it.hasNext(); ) { String f = imageUrl(j.opt(it.next())); if (f != null) return f; }
            if (!u.isEmpty() && ct.isEmpty()) return u;
        } else if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) { String f = imageUrl(a.opt(i)); if (f != null) return f; }
        } else if (o instanceof String) {
            String s = (String) o;
            if (s.startsWith("data:image") || s.startsWith("https://") && s.toLowerCase(Locale.ROOT).matches(".*\\.(png|jpe?g|webp)(\\?.*)?$")) return s;
        }
        return null;
    }

    // ================================================================ 👁️ his brain looks (answers in Telugu)

    static String see(Prefs p, String what, Bitmap pic) throws Exception { return look(p, PhotoAiJobs.seePrompt(what), pic); }

    /** (build 6) His brain looks at one picture with this question (Telugu answer; nobody named). */
    static String look(Prefs p, String prompt, Bitmap pic) throws Exception {
        if (p.apiKey().isEmpty()) throw new Problem("మీ Jarvis మెదడుకి API key లేదు: ⚙️ లో పెట్టండి.");
        Bitmap s = pic;
        int big = Math.max(pic.getWidth(), pic.getHeight());
        if (big > 1280) { float k = 1280f / big; s = Bitmap.createScaledBitmap(pic, Math.round(pic.getWidth() * k), Math.round(pic.getHeight() * k), true); }
        String b64 = Base64.encodeToString(jpeg(s, 88), Base64.NO_WRAP);
        if (s != pic) s.recycle();
        return Brain.oneShot(p, PhotoAiJobs.SEE_SYSTEM, prompt, b64, false, 900);
    }

    // ================================================================ the wire (binary answers too)

    static final class Reply {
        int status;
        String type;
        byte[] body;
        Map<String, List<String>> headers;
    }

    private static String header(Reply r, String name) {
        if (r.headers == null) return null;
        for (Map.Entry<String, List<String>> e : r.headers.entrySet())
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name) && !e.getValue().isEmpty()) return e.getValue().get(0);
        return null;
    }

    static Reply send(String method, String url, byte[] body, String contentType, String... headers) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(20000);
            c.setReadTimeout(300000);
            for (int i = 0; i + 1 < headers.length; i += 2) c.setRequestProperty(headers[i], headers[i + 1]);
            if (body != null) {
                c.setDoOutput(true);
                if (contentType != null) c.setRequestProperty("Content-Type", contentType);
                c.setFixedLengthStreamingMode(body.length);
                try (OutputStream out = c.getOutputStream()) { out.write(body); }
            }
            Reply r = new Reply();
            r.status = c.getResponseCode();
            r.type = c.getContentType();
            r.headers = c.getHeaderFields();
            InputStream in = r.status >= 400 ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            if (in != null) {
                byte[] b = new byte[65536];
                int n;
                long total = 0;
                while ((n = in.read(b)) > 0) { o.write(b, 0, n); total += n; if (total > 120_000_000L) throw new IOException("too big"); }
                in.close();
            }
            r.body = o.toByteArray();
            return r;
        } finally {
            c.disconnect();
        }
    }

    /** An error answer in words (JSON "error" / "message" / "detail" / "errors", else the text). */
    static String errorText(Reply r) {
        String t = r.body == null ? "" : new String(r.body, StandardCharsets.UTF_8);
        try {
            JSONObject j = new JSONObject(t);
            Object e = j.opt("error");
            if (e instanceof JSONObject) return ((JSONObject) e).optString("message", e.toString());
            if (e instanceof String) return (String) e;
            if (j.has("message")) return j.optString("message");
            if (j.has("detail")) return String.valueOf(j.opt("detail"));
            JSONArray errs = j.optJSONArray("errors");
            if (errs != null && errs.length() > 0) return errs.optString(0);
        } catch (Exception ignored) {}
        return short200(t);
    }

    /** A multipart form (fields and files). */
    static final class Form {
        private final String boundary = "----jarvis" + Long.toHexString(System.nanoTime());
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Form field(String name, String value) {
            write("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n");
            return this;
        }

        Form file(String name, String fileName, String mime, byte[] data) {
            write("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"; filename=\"" + fileName + "\"\r\nContent-Type: " + mime + "\r\n\r\n");
            out.write(data, 0, data.length);
            write("\r\n");
            return this;
        }

        byte[] done() { write("--" + boundary + "--\r\n"); return out.toByteArray(); }

        String type() { return "multipart/form-data; boundary=" + boundary; }

        private void write(String s) { byte[] b = s.getBytes(StandardCharsets.UTF_8); out.write(b, 0, b.length); }
    }
}
