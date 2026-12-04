package com.anil.jarvis;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 📸 One studio edit (camera + studio build 2, 4 Dec 2026): everything he changed, never the photo itself. The
 * original stays as it is; this list is replayed on the screen-size picture while he works and on the full-size one
 * when he saves (a new copy in Pictures/Jarvis/studio). Every step is a copy of this (↶ / ↷).
 * Places: turning / cutting = the photo's own frame; 🙈 areas and the ✂️ tap = 0..1 of the upright original (so a
 * later cut keeps them right); words / stickers = 0..1 of the finished picture.
 */
final class StudioDoc {
    // turning / straightening / cutting
    int rot90;
    boolean flip;
    double deg;
    double[] crop = {0, 0, 1, 1};
    int size; // StudioFx.SIZES (what the cut box keeps its shape to)

    // light / colour / look
    StudioFx.Adj adj = new StudioFx.Adj();

    // ✂️ background: "" none, "white", "color:#RRGGBB", "blur", "photo", "art:<id>"
    String bg = "";
    String cut = "";      // "person" | "thing"
    float tapX = -1, tapY = -1;
    String bgPhoto = "";  // his own photo behind (content uri)

    // 🙈 hidden areas
    final List<Hide> hides = new ArrayList<>();

    // frame / card
    String frame = "";
    String card = "";

    // words, stickers
    final List<Layer> layers = new ArrayList<>();

    static final class Hide {
        double l, t, r, b;
        int style;
        String why = "";

        Hide copy() { Hide h = new Hide(); h.l = l; h.t = t; h.r = r; h.b = b; h.style = style; h.why = why; return h; }
    }

    static final class Layer {
        String kind = "text"; // text | emoji | shape
        String text = "";
        String shape = "";
        int font;
        int color = 0xFFFFFFFF;
        int edge = 0xFF000000;
        boolean outline = true, shadow = true, box;
        float x = 0.5f, y = 0.8f, size = 0.08f, rot;
        boolean fromCard;

        Layer copy() {
            Layer l = new Layer();
            l.kind = kind; l.text = text; l.shape = shape; l.font = font; l.color = color; l.edge = edge; l.outline = outline;
            l.shadow = shadow; l.box = box; l.x = x; l.y = y; l.size = size; l.rot = rot; l.fromCard = fromCard;
            return l;
        }
    }

    boolean geometryChanged() { return rot90 != 0 || flip || Math.abs(deg) > 0.01 || crop[0] > 0.001 || crop[1] > 0.001 || crop[2] < 0.999 || crop[3] < 0.999; }

    boolean changed() {
        return geometryChanged() || !adj.none() || !bg.isEmpty() || !hides.isEmpty() || !frame.isEmpty() || !card.isEmpty() || !layers.isEmpty();
    }

    StudioDoc copy() {
        StudioDoc d = new StudioDoc();
        d.rot90 = rot90; d.flip = flip; d.deg = deg; d.crop = crop.clone(); d.size = size;
        d.adj = adj.copy();
        d.bg = bg; d.cut = cut; d.tapX = tapX; d.tapY = tapY; d.bgPhoto = bgPhoto;
        for (Hide h : hides) d.hides.add(h.copy());
        d.frame = frame; d.card = card;
        for (Layer l : layers) d.layers.add(l.copy());
        return d;
    }

    // ---------------------------------------------------------------- saved beside the photo (to open again)

    JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("rot90", rot90).put("flip", flip).put("deg", deg).put("size", size);
            o.put("crop", new JSONArray().put(crop[0]).put(crop[1]).put(crop[2]).put(crop[3]));
            JSONObject a = new JSONObject();
            a.put("light", adj.light).put("contrast", adj.contrast).put("color", adj.color).put("warmth", adj.warmth)
                    .put("sharp", adj.sharp).put("noise", adj.noise).put("shadows", adj.shadows).put("highlights", adj.highlights)
                    .put("look", adj.look).put("lookAmt", adj.lookAmt).put("night", adj.night);
            o.put("adj", a);
            o.put("bg", bg).put("cut", cut).put("tapX", tapX).put("tapY", tapY).put("bgPhoto", bgPhoto);
            JSONArray hs = new JSONArray();
            for (Hide h : hides) hs.put(new JSONObject().put("l", h.l).put("t", h.t).put("r", h.r).put("b", h.b).put("style", h.style).put("why", h.why));
            o.put("hides", hs);
            o.put("frame", frame).put("card", card);
            JSONArray ls = new JSONArray();
            for (Layer l : layers) ls.put(new JSONObject().put("kind", l.kind).put("text", l.text).put("shape", l.shape).put("font", l.font)
                    .put("color", l.color).put("edge", l.edge).put("outline", l.outline).put("shadow", l.shadow).put("box", l.box)
                    .put("x", l.x).put("y", l.y).put("size", l.size).put("rot", l.rot).put("fromCard", l.fromCard));
            o.put("layers", ls);
        } catch (Exception ignored) {}
        return o;
    }

    static StudioDoc fromJson(JSONObject o) {
        StudioDoc d = new StudioDoc();
        if (o == null) return d;
        d.rot90 = o.optInt("rot90");
        d.flip = o.optBoolean("flip");
        d.deg = o.optDouble("deg", 0);
        d.size = o.optInt("size");
        JSONArray c = o.optJSONArray("crop");
        if (c != null && c.length() == 4) d.crop = new double[]{c.optDouble(0, 0), c.optDouble(1, 0), c.optDouble(2, 1), c.optDouble(3, 1)};
        JSONObject a = o.optJSONObject("adj");
        if (a != null) {
            d.adj.light = (float) a.optDouble("light", 0); d.adj.contrast = (float) a.optDouble("contrast", 0);
            d.adj.color = (float) a.optDouble("color", 0); d.adj.warmth = (float) a.optDouble("warmth", 0);
            d.adj.sharp = (float) a.optDouble("sharp", 0); d.adj.noise = (float) a.optDouble("noise", 0);
            d.adj.shadows = (float) a.optDouble("shadows", 0); d.adj.highlights = (float) a.optDouble("highlights", 0);
            d.adj.look = a.optInt("look"); d.adj.lookAmt = (float) a.optDouble("lookAmt", 1); d.adj.night = a.optBoolean("night");
        }
        d.bg = o.optString("bg"); d.cut = o.optString("cut");
        d.tapX = (float) o.optDouble("tapX", -1); d.tapY = (float) o.optDouble("tapY", -1);
        d.bgPhoto = o.optString("bgPhoto");
        JSONArray hs = o.optJSONArray("hides");
        if (hs != null) for (int i = 0; i < hs.length(); i++) {
            JSONObject h = hs.optJSONObject(i);
            if (h == null) continue;
            Hide x = new Hide();
            x.l = h.optDouble("l"); x.t = h.optDouble("t"); x.r = h.optDouble("r"); x.b = h.optDouble("b"); x.style = h.optInt("style"); x.why = h.optString("why");
            d.hides.add(x);
        }
        d.frame = o.optString("frame"); d.card = o.optString("card");
        JSONArray ls = o.optJSONArray("layers");
        if (ls != null) for (int i = 0; i < ls.length(); i++) {
            JSONObject j = ls.optJSONObject(i);
            if (j == null) continue;
            Layer l = new Layer();
            l.kind = j.optString("kind", "text"); l.text = j.optString("text"); l.shape = j.optString("shape"); l.font = j.optInt("font");
            l.color = j.optInt("color", 0xFFFFFFFF); l.edge = j.optInt("edge", 0xFF000000); l.outline = j.optBoolean("outline", true);
            l.shadow = j.optBoolean("shadow", true); l.box = j.optBoolean("box"); l.x = (float) j.optDouble("x", 0.5); l.y = (float) j.optDouble("y", 0.8);
            l.size = (float) j.optDouble("size", 0.08); l.rot = (float) j.optDouble("rot", 0); l.fromCard = j.optBoolean("fromCard");
            d.layers.add(l);
        }
        return d;
    }
}
