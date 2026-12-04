package com.anil.jarvis;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * 📸 The studio's picture on the screen (camera + studio build 2): the edit (words / stickers drawn live on top, so
 * moving them is smooth), the cut box with its corners, the ↔️ before / after line, 🙈 areas to tap or draw, and a
 * tap point for "cut out this thing", and (build 4) a brush for 🧽 / 🩹 with two-finger zoom. It only shows and
 * reports; the screen (StudioActivity) keeps the edit.
 */
final class StudioView extends View {
    interface Listener {
        /** A word / sticker moved, grew or turned (done = finger lifted). */
        void layerMoved(int index, boolean done);
        /** A word / sticker tapped (to change it); −1 = tapped on nothing. */
        void layerTapped(int index);
        /** The cut box changed (0..1 of the shown frame; done = finger lifted). */
        void cropMoved(double[] crop, boolean done);
        /** A 🙈 area tapped (index into boxes) or drawn (index −1, box 0..1 of the shown picture). */
        void boxTapped(int index, float[] box);
        /** A point tapped (0..1 of the shown picture). */
        void pointTapped(float x, float y);
        /** 🧽 / 🩹 A brush stroke ended: points (x, y pairs, 0..1 of the shown picture), radius as a share of its width. */
        void strokeDone(float[] pts, float r);
    }

    static final int EDIT = 0, CROP = 1, COMPARE = 2, HIDE = 3, POINT = 4, PAINT = 5;

    private final Listener l;
    private Bitmap pic, before;
    private List<StudioDoc.Layer> layers = new ArrayList<>();
    private int mode = EDIT;
    private int selected = -1;
    private double[] crop = {0, 0, 1, 1};
    private double aspect; // 0 = free (w / h of the box in the shown frame's pixels)
    private float split = 0.5f;
    /** 🙈 boxes: {l, t, r, b (0..1 of the shown picture), state (0 found, 1 hidden)}. */
    private final List<float[]> boxes = new ArrayList<>();
    private float[] drawing;
    private String hint = "";
    private final RectF shown = new RectF();
    // 🧽 / 🩹 brush (build 4)
    private float brushPx;
    private final List<float[]> stroke = new ArrayList<>();
    private boolean painting, zooming;
    private float zoom = 1, panX, panY, zSpan, zZoom, zU, zV;
    // 🖼️ (build 5) strokes that stay on the picture until the AI runs: {r (share of the width), x0, y0, x1, y1…}
    private List<float[]> marks = new ArrayList<>();
    private String leftLabel = "ముందు", rightLabel = "తర్వాత";
    private final Paint img = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), dim = new Paint(), txt = new Paint(Paint.ANTI_ALIAS_FLAG), dash = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;

    StudioView(Context c, Listener l) {
        super(c);
        this.l = l;
        dp = c.getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2 * dp);
        line.setColor(Ui.CYAN);
        dim.setColor(0x99000000);
        txt.setColor(Color.WHITE);
        txt.setTextSize(13 * dp);
        txt.setShadowLayer(4 * dp, 0, 1, 0xCC000000);
        dash.setStyle(Paint.Style.STROKE);
        dash.setStrokeWidth(2 * dp);
        dash.setColor(0xFFF2B24C);
        dash.setPathEffect(new DashPathEffect(new float[]{8 * dp, 6 * dp}, 0));
        brushPx = 18 * dp;
    }

    // ---------------------------------------------------------------- what to show

    void show(Bitmap b, List<StudioDoc.Layer> ls) { pic = b; layers = ls == null ? new ArrayList<>() : ls; if (selected >= layers.size()) selected = -1; invalidate(); }
    void before(Bitmap b) { before = b; invalidate(); }
    void mode(int m) {
        if (m != mode) { zoom = 1; panX = panY = 0; }
        mode = m; drawing = null; stroke.clear(); painting = zooming = false;
        if (m != EDIT) selected = -1;
        invalidate();
    }
    /** 🖼️ Strokes kept on the picture (painting mode). */
    void marks(List<float[]> m) { marks = m == null ? new ArrayList<>() : m; invalidate(); }
    /** The before / after words (⚖️ A / B when two AIs are compared). */
    void labels(String left, String right) { leftLabel = left; rightLabel = right; invalidate(); }
    /** The brush radius on the screen (pixels). */
    void brush(float px) { brushPx = Math.max(2, px); invalidate(); }
    int mode() { return mode; }
    void crop(double[] c, double aspect) { crop = c.clone(); this.aspect = aspect; invalidate(); }
    void boxes(List<float[]> b) { boxes.clear(); if (b != null) boxes.addAll(b); invalidate(); }
    void hint(String h) { hint = h == null ? "" : h; invalidate(); }
    void select(int i) { selected = i; invalidate(); }
    int selected() { return selected; }
    RectF shownRect() { return new RectF(shown); }

    // ---------------------------------------------------------------- drawing

    @Override protected void onDraw(Canvas c) {
        c.drawColor(0xFF05090E);
        if (pic == null || pic.isRecycled()) return;
        RectF base = baseRect();
        if (mode == PAINT && zoom > 1.001f) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            shown.set(cx + (base.left - cx) * zoom + panX, cy + (base.top - cy) * zoom + panY, cx + (base.right - cx) * zoom + panX, cy + (base.bottom - cy) * zoom + panY);
        } else shown.set(base);
        float k = shown.width() / pic.getWidth();
        if (mode == COMPARE && before != null && !before.isRecycled()) {
            float x = shown.left + split * shown.width();
            c.save();
            c.clipRect(shown.left, shown.top, x, shown.bottom);
            c.drawBitmap(before, null, shown, img);
            c.restore();
            c.save();
            c.clipRect(x, shown.top, shown.right, shown.bottom);
            c.drawBitmap(pic, null, shown, img);
            drawLayers(c);
            c.restore();
            Paint p = new Paint(line);
            p.setColor(Color.WHITE);
            c.drawLine(x, shown.top, x, shown.bottom, p);
            Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
            knob.setColor(Color.WHITE);
            c.drawCircle(x, shown.centerY(), 14 * dp, knob);
            txt.setTextAlign(Paint.Align.LEFT);
            c.drawText(leftLabel, shown.left + 8 * dp, shown.top + 22 * dp, txt);
            txt.setTextAlign(Paint.Align.RIGHT);
            c.drawText(rightLabel, shown.right - 8 * dp, shown.top + 22 * dp, txt);
            txt.setTextAlign(Paint.Align.LEFT);
            return;
        }
        c.drawBitmap(pic, null, shown, img);
        if (mode == EDIT) drawLayers(c); // (hiding / tapping happen on the photo itself, without its words)
        if (mode == CROP) drawCrop(c);
        if (mode == HIDE) {
            for (float[] b : boxes) {
                RectF r = toScreen(b);
                if (b[4] > 0.5f) { Paint p = new Paint(line); p.setColor(0xFF6BE3A4); c.drawRect(r, p); c.drawText("🙈", r.left + 4 * dp, r.top + 16 * dp, txt); }
                else c.drawRect(r, dash);
            }
            if (drawing != null) c.drawRect(toScreen(drawing), line);
        }
        if (mode == PAINT && !marks.isEmpty()) {
            Paint mp = new Paint(Paint.ANTI_ALIAS_FLAG);
            mp.setColor(0x77FF3B5C);
            mp.setStyle(Paint.Style.STROKE);
            mp.setStrokeCap(Paint.Cap.ROUND);
            mp.setStrokeJoin(Paint.Join.ROUND);
            for (float[] m : marks) {
                if (m.length < 3) continue;
                float r = m[0] * shown.width();
                if (m.length < 5) { Paint dot = new Paint(mp); dot.setStyle(Paint.Style.FILL); c.drawCircle(shown.left + m[1] * shown.width(), shown.top + m[2] * shown.height(), r, dot); continue; }
                mp.setStrokeWidth(2 * r);
                Path path = new Path();
                for (int i = 1; i + 1 < m.length; i += 2) {
                    float sx = shown.left + m[i] * shown.width(), sy = shown.top + m[i + 1] * shown.height();
                    if (i == 1) path.moveTo(sx, sy); else path.lineTo(sx, sy);
                }
                c.drawPath(path, mp);
            }
        }
        if (mode == PAINT && !stroke.isEmpty()) {
            Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG);
            sp.setColor(0x88FF3B5C);
            sp.setStyle(Paint.Style.STROKE);
            sp.setStrokeWidth(2 * brushPx);
            sp.setStrokeCap(Paint.Cap.ROUND);
            sp.setStrokeJoin(Paint.Join.ROUND);
            Path path = new Path();
            for (int i = 0; i < stroke.size(); i++) {
                float[] q = stroke.get(i);
                float sx = shown.left + q[0] * shown.width(), sy = shown.top + q[1] * shown.height();
                if (i == 0) path.moveTo(sx, sy); else path.lineTo(sx, sy);
            }
            if (stroke.size() == 1) { Paint dot = new Paint(sp); dot.setStyle(Paint.Style.FILL); c.drawCircle(shown.left + stroke.get(0)[0] * shown.width(), shown.top + stroke.get(0)[1] * shown.height(), brushPx, dot); }
            else c.drawPath(path, sp);
        }
        if (mode == PAINT && zoom > 1.001f) {
            txt.setTextAlign(Paint.Align.RIGHT);
            c.drawText(String.format(java.util.Locale.ROOT, "🔍 %.1f×", zoom), getWidth() - 10 * dp, 22 * dp, txt);
            txt.setTextAlign(Paint.Align.LEFT);
        }
        if (mode == EDIT && selected >= 0 && selected < layers.size()) {
            RectF b = StudioRender.bounds(getContext(), layers.get(selected), pic.getWidth(), pic.getHeight());
            StudioDoc.Layer s = layers.get(selected);
            c.save();
            c.translate(shown.left, shown.top);
            c.scale(k, k);
            c.rotate(s.rot, s.x * pic.getWidth(), s.y * pic.getHeight());
            Paint p = new Paint(dash);
            p.setStrokeWidth(2 * dp / k);
            p.setColor(Ui.CYAN);
            p.setPathEffect(new DashPathEffect(new float[]{8 * dp / k, 6 * dp / k}, 0));
            c.drawRect(b, p);
            c.restore();
        }
        if (!hint.isEmpty()) {
            Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            bg.setColor(0xAA000000);
            float tw = txt.measureText(hint);
            float y = Math.min(shown.bottom, getHeight()) - 14 * dp;
            c.drawRoundRect(getWidth() / 2f - tw / 2 - 10 * dp, y - 18 * dp, getWidth() / 2f + tw / 2 + 10 * dp, y + 8 * dp, 12 * dp, 12 * dp, bg);
            txt.setTextAlign(Paint.Align.CENTER);
            c.drawText(hint, getWidth() / 2f, y, txt);
            txt.setTextAlign(Paint.Align.LEFT);
        }
    }

    private void drawLayers(Canvas c) {
        if (layers.isEmpty()) return;
        float k = shown.width() / pic.getWidth();
        c.save();
        c.translate(shown.left, shown.top);
        c.scale(k, k);
        c.clipRect(0, 0, pic.getWidth(), pic.getHeight());
        for (StudioDoc.Layer ly : layers) StudioRender.draw(getContext(), c, pic.getWidth(), pic.getHeight(), ly);
        c.restore();
    }

    private void drawCrop(Canvas c) {
        RectF r = new RectF((float) (shown.left + crop[0] * shown.width()), (float) (shown.top + crop[1] * shown.height()),
                (float) (shown.left + crop[2] * shown.width()), (float) (shown.top + crop[3] * shown.height()));
        Path out = new Path();
        out.addRect(shown, Path.Direction.CW);
        out.addRect(r, Path.Direction.CCW);
        c.drawPath(out, dim);
        Paint thin = new Paint(Paint.ANTI_ALIAS_FLAG);
        thin.setColor(0x88FFFFFF);
        thin.setStrokeWidth(1 * dp);
        for (int i = 1; i < 3; i++) {
            c.drawLine(r.left + r.width() * i / 3, r.top, r.left + r.width() * i / 3, r.bottom, thin);
            c.drawLine(r.left, r.top + r.height() * i / 3, r.right, r.top + r.height() * i / 3, thin);
        }
        c.drawRect(r, line);
        Paint h = new Paint(Paint.ANTI_ALIAS_FLAG);
        h.setColor(Color.WHITE);
        h.setStrokeWidth(4 * dp);
        float L = 18 * dp;
        float[][] cs = {{r.left, r.top, 1, 1}, {r.right, r.top, -1, 1}, {r.left, r.bottom, 1, -1}, {r.right, r.bottom, -1, -1}};
        for (float[] k : cs) { c.drawLine(k[0], k[1], k[0] + L * k[2], k[1], h); c.drawLine(k[0], k[1], k[0], k[1] + L * k[3], h); }
    }

    /** Where the whole picture sits without zoom. */
    private RectF baseRect() {
        float pad = 10 * dp;
        float W = getWidth() - 2 * pad, H = getHeight() - 2 * pad;
        float k = Math.min(W / pic.getWidth(), H / pic.getHeight());
        float w = pic.getWidth() * k, h = pic.getHeight() * k;
        return new RectF((getWidth() - w) / 2, (getHeight() - h) / 2, (getWidth() + w) / 2, (getHeight() + h) / 2);
    }

    /** 🧽 / 🩹 painting with one finger; two fingers zoom and move the picture. */
    private boolean paintTouch(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                zooming = false;
                painting = shown.contains(x, y);
                stroke.clear();
                if (painting) stroke.add(new float[]{nx(x), ny(y)});
                invalidate();
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (e.getPointerCount() >= 2) {
                    painting = false;
                    stroke.clear();
                    zooming = true;
                    zSpan = Math.max(1, span(e));
                    zZoom = zoom;
                    float mx = (e.getX(0) + e.getX(1)) / 2, my = (e.getY(0) + e.getY(1)) / 2;
                    zU = (mx - shown.left) / shown.width();
                    zV = (my - shown.top) / shown.height();
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (zooming && e.getPointerCount() >= 2) {
                    zoom = Math.max(1, Math.min(8, zZoom * span(e) / zSpan));
                    RectF b = baseRect();
                    float cx = getWidth() / 2f, cy = getHeight() / 2f;
                    float mx = (e.getX(0) + e.getX(1)) / 2, my = (e.getY(0) + e.getY(1)) / 2;
                    float left = mx - zU * b.width() * zoom, top = my - zV * b.height() * zoom;
                    panX = left - (cx + (b.left - cx) * zoom);
                    panY = top - (cy + (b.top - cy) * zoom);
                    // keep the picture over the middle of the screen
                    float L = cx + (b.left - cx) * zoom, T = cy + (b.top - cy) * zoom, w = b.width() * zoom, h = b.height() * zoom;
                    panX = Math.max(cx - (L + w), Math.min(cx - L, panX));
                    panY = Math.max(cy - (T + h), Math.min(cy - T, panY));
                    if (zoom <= 1.001f) { panX = panY = 0; }
                    invalidate();
                } else if (painting) {
                    float[] last = stroke.get(stroke.size() - 1);
                    float lx = shown.left + last[0] * shown.width(), ly = shown.top + last[1] * shown.height();
                    if (Math.hypot(x - lx, y - ly) >= Math.max(2 * dp, brushPx * 0.3f)) { stroke.add(new float[]{nx(x), ny(y)}); invalidate(); }
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (painting && !zooming && !stroke.isEmpty()) {
                    float[] pts = new float[stroke.size() * 2];
                    for (int i = 0; i < stroke.size(); i++) { pts[2 * i] = stroke.get(i)[0]; pts[2 * i + 1] = stroke.get(i)[1]; }
                    l.strokeDone(pts, brushPx / shown.width());
                }
                painting = false;
                zooming = false;
                stroke.clear();
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                painting = zooming = false;
                stroke.clear();
                invalidate();
                return true;
        }
        return true;
    }

    private RectF toScreen(float[] b) {
        return new RectF(shown.left + b[0] * shown.width(), shown.top + b[1] * shown.height(), shown.left + b[2] * shown.width(), shown.top + b[3] * shown.height());
    }

    // ---------------------------------------------------------------- touching

    private float downX, downY, lastX, lastY, startSpan, startAngle, startSize, startRot;
    private boolean moved, two;
    private int grab; // crop: 0 move, 1..4 corners (tl, tr, bl, br), 5..8 sides (l, t, r, b)
    private double[] startCrop;
    private long downAt;

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (pic == null) return false;
        if (mode == PAINT) return paintTouch(e);
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = x; downY = lastY = y; moved = false; two = false; downAt = e.getEventTime();
                if (mode == CROP) { grab = cropGrab(x, y); startCrop = crop.clone(); }
                if (mode == EDIT) {
                    int hit = hitLayer(x, y);
                    if (hit >= 0) selected = hit;
                    invalidate();
                }
                if (mode == HIDE && hitBox(x, y) < 0) drawing = new float[]{nx(x), ny(y), nx(x), ny(y), 0};
                if (mode == COMPARE) { split = clamp01((x - shown.left) / shown.width()); invalidate(); }
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (mode == EDIT && selected >= 0 && e.getPointerCount() == 2) {
                    two = true;
                    startSpan = span(e);
                    startAngle = angle(e);
                    startSize = layers.get(selected).size;
                    startRot = layers.get(selected).rot;
                }
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (Math.hypot(x - downX, y - downY) > 8 * dp) moved = true;
                if (mode == EDIT && selected >= 0 && selected < layers.size()) {
                    StudioDoc.Layer s = layers.get(selected);
                    if (two && e.getPointerCount() >= 2) {
                        float sp = span(e);
                        if (startSpan > 10) s.size = Math.max(0.015f, Math.min(0.5f, startSize * sp / startSpan));
                        s.rot = startRot + (angle(e) - startAngle);
                        if (Math.abs(s.rot % 90) < 3) s.rot = Math.round(s.rot / 90f) * 90f; // (snaps level)
                        moved = true;
                    } else if (!two && moved) {
                        s.x = clamp01(s.x + (x - lastX) / shown.width());
                        s.y = clamp01(s.y + (y - lastY) / shown.height());
                    }
                    l.layerMoved(selected, false);
                    invalidate();
                } else if (mode == CROP && moved) {
                    moveCrop(x, y);
                    l.cropMoved(crop, false);
                    invalidate();
                } else if (mode == HIDE && drawing != null) {
                    drawing[2] = nx(x); drawing[3] = ny(y);
                    invalidate();
                } else if (mode == COMPARE) {
                    split = clamp01((x - shown.left) / shown.width());
                    invalidate();
                }
                lastX = x; lastY = y;
                return true;
            }
            case MotionEvent.ACTION_UP: {
                boolean tap = !moved && e.getEventTime() - downAt < 450;
                if (mode == EDIT) {
                    if (tap) l.layerTapped(hitLayer(x, y));
                    else if (selected >= 0) l.layerMoved(selected, true);
                } else if (mode == CROP) {
                    if (moved) l.cropMoved(crop, true);
                } else if (mode == HIDE) {
                    if (tap) { int i = hitBox(x, y); if (i >= 0) l.boxTapped(i, boxes.get(i)); drawing = null; }
                    else if (drawing != null) {
                        float[] d = {Math.min(drawing[0], drawing[2]), Math.min(drawing[1], drawing[3]), Math.max(drawing[0], drawing[2]), Math.max(drawing[1], drawing[3]), 1};
                        drawing = null;
                        if ((d[2] - d[0]) * shown.width() > 12 * dp && (d[3] - d[1]) * shown.height() > 12 * dp) l.boxTapped(-1, d);
                    }
                    invalidate();
                } else if (mode == POINT && tap && shown.contains(x, y)) l.pointTapped(nx(x), ny(y));
                two = false;
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                drawing = null;
                two = false;
                invalidate();
                return true;
        }
        return true;
    }

    private float nx(float x) { return clamp01((x - shown.left) / shown.width()); }
    private float ny(float y) { return clamp01((y - shown.top) / shown.height()); }
    private static float clamp01(float v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
    private static float span(MotionEvent e) { return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)); }
    private static float angle(MotionEvent e) { return (float) Math.toDegrees(Math.atan2(e.getY(1) - e.getY(0), e.getX(1) - e.getX(0))); }

    private int hitLayer(float x, float y) {
        if (pic == null) return -1;
        float k = shown.width() / pic.getWidth();
        for (int i = layers.size() - 1; i >= 0; i--) {
            StudioDoc.Layer s = layers.get(i);
            RectF b = StudioRender.bounds(getContext(), s, pic.getWidth(), pic.getHeight());
            // the touch turned back by the layer's turn, in picture pixels
            float px = (x - shown.left) / k, py = (y - shown.top) / k;
            double a = Math.toRadians(-s.rot), cx = s.x * pic.getWidth(), cy = s.y * pic.getHeight();
            double rx = cx + (px - cx) * Math.cos(a) - (py - cy) * Math.sin(a), ry = cy + (px - cx) * Math.sin(a) + (py - cy) * Math.cos(a);
            b.inset(-12 * dp / k, -12 * dp / k);
            if (b.contains((float) rx, (float) ry)) return i;
        }
        return -1;
    }

    private int hitBox(float x, float y) {
        for (int i = boxes.size() - 1; i >= 0; i--) if (toScreen(boxes.get(i)).contains(x, y)) return i;
        return -1;
    }

    private int cropGrab(float x, float y) {
        float L = (float) (shown.left + crop[0] * shown.width()), T = (float) (shown.top + crop[1] * shown.height());
        float R = (float) (shown.left + crop[2] * shown.width()), B = (float) (shown.top + crop[3] * shown.height());
        float near = 30 * dp;
        float[][] cs = {{L, T}, {R, T}, {L, B}, {R, B}};
        for (int i = 0; i < 4; i++) if (Math.hypot(x - cs[i][0], y - cs[i][1]) < near) return i + 1;
        if (aspect <= 0) {
            if (Math.abs(x - L) < near && y > T && y < B) return 5;
            if (Math.abs(y - T) < near && x > L && x < R) return 6;
            if (Math.abs(x - R) < near && y > T && y < B) return 7;
            if (Math.abs(y - B) < near && x > L && x < R) return 8;
        }
        return 0;
    }

    private void moveCrop(float x, float y) {
        double dx = (x - downX) / shown.width(), dy = (y - downY) / shown.height();
        double[] c = startCrop.clone();
        double min = 0.08;
        if (grab == 0) {
            double w = c[2] - c[0], h = c[3] - c[1];
            c[0] = Math.max(0, Math.min(1 - w, c[0] + dx)); c[1] = Math.max(0, Math.min(1 - h, c[1] + dy));
            c[2] = c[0] + w; c[3] = c[1] + h;
            crop = c;
            return;
        }
        switch (grab) {
            case 1: c[0] += dx; c[1] += dy; break;
            case 2: c[2] += dx; c[1] += dy; break;
            case 3: c[0] += dx; c[3] += dy; break;
            case 4: c[2] += dx; c[3] += dy; break;
            case 5: c[0] += dx; break;
            case 6: c[1] += dy; break;
            case 7: c[2] += dx; break;
            case 8: c[3] += dy; break;
        }
        c[0] = Math.max(0, Math.min(c[2] - min, c[0])); c[1] = Math.max(0, Math.min(c[3] - min, c[1]));
        c[2] = Math.min(1, Math.max(c[0] + min, c[2])); c[3] = Math.min(1, Math.max(c[1] + min, c[3]));
        if (aspect > 0 && grab <= 4) {
            // keep the shape: the height follows the width (in the shown frame's pixels), anchored at the far corner
            double fw = shown.width(), fh = shown.height();
            double wpx = (c[2] - c[0]) * fw, hpx = wpx / aspect;
            double hN = hpx / fh;
            if (hN > 1) { hN = 1; wpx = fh * aspect; double wN = wpx / fw; if (grab == 1 || grab == 3) c[0] = c[2] - wN; else c[2] = c[0] + wN; }
            if (grab == 1 || grab == 2) c[1] = Math.max(0, c[3] - hN); else c[3] = Math.min(1, c[1] + hN);
            if (c[3] - c[1] < hN - 1e-6) { // hit the top / bottom: shrink the width to match
                double wN = (c[3] - c[1]) * fh * aspect / fw;
                if (grab == 1 || grab == 3) c[0] = c[2] - wN; else c[2] = c[0] + wN;
            }
        }
        crop = c;
    }
}
