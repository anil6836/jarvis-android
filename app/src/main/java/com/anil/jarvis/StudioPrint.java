package com.anil.jarvis;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.FileOutputStream;
import java.util.List;
import java.util.Locale;

/**
 * 🖨️ Printing at the REAL size (camera + studio build 2, 4 Dec 2026): a PDF whose page is the paper (4×6 inch photo
 * paper, A4, 5×7) with photos placed in millimetres, thin cut lines around each, and a line "print at 100 %".
 * His tap sends it to Android's print screen (his printer) or saves the PDF in Downloads/Jarvis/print and opens the
 * share sheet (for a shop). Nothing is sent by itself.
 */
final class StudioPrint {
    private StudioPrint() {}

    static float pt(double mm) { return (float) (mm / 25.4 * 72.0); }

    /** Small photos (passport and the like) filling a sheet; count 0 = as many as fit. */
    static byte[] sheet(Bitmap photo, double sheetW, double sheetH, double pw, double ph, int count, boolean borderless, String note) {
        double margin = borderless ? 0 : 3, gap = borderless ? 0 : 2; // (3 mm edge: 8 passport photos fit on 4×6)
        int[] way = StudioFx.bestWay(sheetW, sheetH, pw, ph, margin, gap);
        double W = way[0] == 1 ? sheetH : sheetW, H = way[0] == 1 ? sheetW : sheetH;
        List<double[]> cells = StudioFx.layout(W, H, pw, ph, margin, gap, count);
        PdfDocument doc = new PdfDocument();
        PdfDocument.Page page = doc.startPage(new PdfDocument.PageInfo.Builder(Math.round(pt(W)), Math.round(pt(H)), 1).create());
        Canvas c = page.getCanvas();
        c.drawColor(Color.WHITE);
        Paint img = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        Paint cut = new Paint(Paint.ANTI_ALIAS_FLAG);
        cut.setStyle(Paint.Style.STROKE);
        cut.setStrokeWidth(0.3f);
        cut.setColor(0xFF9AA3AD);
        cut.setPathEffect(new DashPathEffect(new float[]{2f, 1.5f}, 0));
        for (double[] k : cells) {
            RectF r = new RectF(pt(k[0]), pt(k[1]), pt(k[0] + k[2]), pt(k[1] + k[3]));
            c.drawBitmap(photo, null, r, img);
            c.drawRect(r, cut);
        }
        if (!borderless && note != null) footer(c, pt(W), pt(H), note);
        doc.finishPage(page);
        return bytes(doc);
    }

    /** A normal photo: 1, 2 or 4 on the sheet (fill = cut to fill each box, else the whole photo with white sides). */
    static byte[] photos(Bitmap photo, double sheetW, double sheetH, int per, boolean fill, String note) {
        boolean land = photo.getWidth() > photo.getHeight();
        double W = sheetW, H = sheetH;
        if (per == 1 && land) { W = sheetH; H = sheetW; } // (the paper turned to the photo)
        if (per == 2 && !land) { W = sheetH; H = sheetW; }
        PdfDocument doc = new PdfDocument();
        PdfDocument.Page page = doc.startPage(new PdfDocument.PageInfo.Builder(Math.round(pt(W)), Math.round(pt(H)), 1).create());
        Canvas c = page.getCanvas();
        c.drawColor(Color.WHITE);
        double m = per == 1 && fill ? 0 : 5, g = 4;
        int cols = per == 4 ? 2 : per == 2 ? 2 : 1, rows = per == 4 ? 2 : 1;
        double cw = (W - 2 * m - (cols - 1) * g) / cols, ch = (H - 2 * m - (rows - 1) * g) / rows;
        Paint img = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        for (int r = 0; r < rows; r++) for (int k = 0; k < cols; k++) {
            RectF box = new RectF(pt(m + k * (cw + g)), pt(m + r * (ch + g)), pt(m + k * (cw + g) + cw), pt(m + r * (ch + g) + ch));
            if (fill) { c.save(); c.clipRect(box); StudioRender.cover(c, photo, box, 0, 0); c.restore(); }
            else {
                float s = Math.min(box.width() / photo.getWidth(), box.height() / photo.getHeight());
                float w = photo.getWidth() * s, h = photo.getHeight() * s;
                c.drawBitmap(photo, null, new RectF(box.centerX() - w / 2, box.centerY() - h / 2, box.centerX() + w / 2, box.centerY() + h / 2), img);
            }
        }
        if (m >= 5 && note != null) footer(c, pt(W), pt(H), note);
        doc.finishPage(page);
        return bytes(doc);
    }

    private static void footer(Canvas c, float W, float H, String note) {
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setColor(0xFF8A939C);
        t.setTextSize(5.5f);
        t.setTextAlign(Paint.Align.CENTER);
        c.drawText(note, W / 2, H - 3.2f, t);
    }

    private static byte[] bytes(PdfDocument doc) {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            doc.writeTo(bo);
            return bo.toByteArray();
        } catch (Exception e) {
            return new byte[0];
        } finally {
            doc.close();
        }
    }

    /** Android's print screen for this PDF (he chooses the printer and presses print). */
    static void print(Activity a, byte[] pdf, String job, double sheetW, double sheetH) { print(a, pdf, job, sheetW, sheetH, 1); }

    /** The same for a PDF of many pages (📒 album, 📅 calendar: build 7). */
    static void print(Activity a, byte[] pdf, String job, double sheetW, double sheetH, int pages) {
        PrintManager pm = (PrintManager) a.getSystemService(Context.PRINT_SERVICE);
        if (pm == null) { Toast.makeText(a, "ఈ ఫోన్‌లో ప్రింట్ సేవ లేదు, PDF పంపండి", Toast.LENGTH_LONG).show(); return; }
        PrintAttributes.MediaSize ms = Math.abs(Math.min(sheetW, sheetH) - 210) < 1 ? PrintAttributes.MediaSize.ISO_A4
                : Math.abs(Math.min(sheetW, sheetH) - 101.6) < 1 ? PrintAttributes.MediaSize.NA_INDEX_4X6
                : new PrintAttributes.MediaSize("jarvis_" + Math.round(sheetW) + "x" + Math.round(sheetH), String.format(Locale.ROOT, "%.0f × %.0f mm", sheetW, sheetH),
                (int) Math.round(Math.min(sheetW, sheetH) / 25.4 * 1000), (int) Math.round(Math.max(sheetW, sheetH) / 25.4 * 1000));
        PrintAttributes at = new PrintAttributes.Builder().setMediaSize(ms).setColorMode(PrintAttributes.COLOR_MODE_COLOR)
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS).build();
        pm.print(job, new PrintDocumentAdapter() {
            @Override public void onLayout(PrintAttributes o, PrintAttributes n, CancellationSignal cs, LayoutResultCallback cb, Bundle extras) {
                if (cs.isCanceled()) { cb.onLayoutCancelled(); return; }
                cb.onLayoutFinished(new PrintDocumentInfo.Builder(job + ".pdf").setContentType(pages > 1 ? PrintDocumentInfo.CONTENT_TYPE_DOCUMENT : PrintDocumentInfo.CONTENT_TYPE_PHOTO).setPageCount(Math.max(1, pages)).build(), true);
            }

            @Override public void onWrite(PageRange[] pages, ParcelFileDescriptor dst, CancellationSignal cs, WriteResultCallback cb) {
                try (FileOutputStream o = new FileOutputStream(dst.getFileDescriptor())) {
                    o.write(pdf);
                    cb.onWriteFinished(new PageRange[]{PageRange.ALL_PAGES});
                } catch (Exception e) {
                    cb.onWriteFailed(e.getMessage());
                }
            }
        }, at);
    }

    /** The PDF in Downloads/Jarvis/print (for the shop), then the share sheet on his tap. */
    static Uri savePdf(Context c, byte[] pdf, String name) throws Exception {
        return Coder.save(c, "Jarvis/print", name, "application/pdf", pdf).uri;
    }

    // ---------------------------------------------------------------- the print choices (one dialog)

    /** Passport-type photo (pw×ph mm): which paper, how many, then print / PDF. */
    static void small(Activity a, Bitmap photo, double pw, double ph, String what) {
        String[] items = {
                "4 × 6 అంగుళాల ఫోటో పేపర్: " + count(101.6, 152.4, pw, ph, false) + " ఫోటోలు",
                "4 × 6 అంచు లేకుండా (borderless ప్రింటర్): " + count(101.6, 152.4, pw, ph, true) + " ఫోటోలు",
                "A4 పేపర్: " + count(210, 297, pw, ph, false) + " ఫోటోలు",
                "5 × 7 అంగుళాలు: " + count(127, 177.8, pw, ph, false) + " ఫోటోలు"};
        double[][] sheets = {{101.6, 152.4, 0}, {101.6, 152.4, 1}, {210, 297, 0}, {127, 177.8, 0}};
        new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("🖨️ ఏ పేపర్? (" + what + ")")
                .setItems(items, (d, i) -> {
                    double[] s = sheets[i];
                    String note = String.format(Locale.ROOT, "Jarvis · %s · ప్రింటర్‌లో 100%% / Actual size ఎంచుకోండి (Fit to page వద్దు)", what);
                    byte[] pdf = sheet(photo, s[0], s[1], pw, ph, 0, s[2] > 0, note);
                    after(a, pdf, "jarvis_print_" + StudioRender.stamp(), s[0], s[1]);
                }).setNegativeButton("వద్దు", null).show();
    }

    static int count(double sw, double sh, double pw, double ph, boolean borderless) {
        return StudioFx.bestWay(sw, sh, pw, ph, borderless ? 0 : 3, borderless ? 0 : 2)[1];
    }

    /** A normal photo: paper and how many per sheet. */
    static void photo(Activity a, Bitmap photo) {
        String[] items = {"4 × 6 ఫోటో (పూర్తి, అంచు లేకుండా)", "4 × 6 ఫోటో (మొత్తం ఫోటో, తెల్ల అంచులతో)", "5 × 7 ఫోటో", "A4 లో 1 పెద్ద ఫోటో", "A4 లో 2 ఫోటోలు", "A4 లో 4 ఫోటోలు"};
        double[][] spec = {{101.6, 152.4, 1, 1}, {101.6, 152.4, 1, 0}, {127, 177.8, 1, 0}, {210, 297, 1, 0}, {210, 297, 2, 0}, {210, 297, 4, 0}};
        new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("🖨️ ఎలా ప్రింట్ చేయాలి?")
                .setItems(items, (d, i) -> {
                    double[] s = spec[i];
                    byte[] pdf = photos(photo, s[0], s[1], (int) s[2], s[3] > 0, "Jarvis · ప్రింటర్‌లో 100% / Actual size ఎంచుకోండి");
                    after(a, pdf, "jarvis_photo_" + StudioRender.stamp(), s[0], s[1]);
                }).setNegativeButton("వద్దు", null).show();
    }

    private static void after(Activity a, byte[] pdf, String name, double sw, double sh) {
        if (pdf.length == 0) { Toast.makeText(a, "PDF తయారు కాలేదు", Toast.LENGTH_SHORT).show(); return; }
        new AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle("PDF రెడీ (" + (pdf.length / 1024) + " KB)")
                .setMessage("ప్రింటర్‌లో \"100%\" లేదా \"Actual size\" ఎంచుకోండి; \"Fit to page\" ఎంచుకుంటే ఫోటో సైజు మారుతుంది.")
                .setPositiveButton("🖨️ ప్రింటర్‌కి", (d, w) -> print(a, pdf, name, sw, sh))
                .setNeutralButton("📄 PDF సేవ్ / పంపు", (d, w) -> {
                    try {
                        Uri u = savePdf(a, pdf, name + ".pdf");
                        Toast.makeText(a, "📄 Downloads/Jarvis/print లో సేవ్ అయింది", Toast.LENGTH_LONG).show();
                        if (u != null) StudioRender.share(a, u, "application/pdf");
                    } catch (Exception e) {
                        Toast.makeText(a, "PDF సేవ్ కాలేదు", Toast.LENGTH_SHORT).show();
                    }
                }).setNegativeButton("మూసేయి", null).show();
    }
}
