package com.anil.jarvis;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 📒 A small PDF writer (camera + studio build 7): one JPEG picture per page, written straight out page by page, so
 * an album of 50 photos never holds more than one page in memory (Android's own PdfDocument keeps every page's
 * pictures until the end). The pages are drawn by the phone (Telugu words included) and saved as JPEG at print
 * resolution. No Android here (desk-tested with pdfinfo / pdftoppm).
 */
final class JpegPdf {
    private final OutputStream out;
    private long pos;
    private final List<Long> offsets = new ArrayList<>(); // [object number − 1]
    private final List<Integer> pages = new ArrayList<>();
    private boolean done;

    JpegPdf(OutputStream out) throws IOException {
        this.out = out;
        offsets.add(-1L); // 1: catalog (written at the end)
        offsets.add(-1L); // 2: page tree (written at the end)
        raw("%PDF-1.4\n%âãÏÓ\n".getBytes(StandardCharsets.ISO_8859_1));
    }

    int pages() { return pages.size(); }

    /** One page of ptW × ptH points (1/72 inch) filled by this JPEG (pxW × pxH pixels, RGB, baseline). */
    void page(byte[] jpeg, int pxW, int pxH, float ptW, float ptH) throws IOException {
        if (done) throw new IllegalStateException("finished");
        int img = next();
        text(img + " 0 obj\n<< /Type /XObject /Subtype /Image /Width " + pxW + " /Height " + pxH
                + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length " + jpeg.length + " >>\nstream\n");
        raw(jpeg);
        text("\nendstream\nendobj\n");
        String w = num(ptW), h = num(ptH);
        byte[] content = ("q " + w + " 0 0 " + h + " 0 0 cm /Im0 Do Q\n").getBytes(StandardCharsets.ISO_8859_1);
        int cs = next();
        text(cs + " 0 obj\n<< /Length " + content.length + " >>\nstream\n");
        raw(content);
        text("endstream\nendobj\n");
        int pg = next();
        text(pg + " 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + w + " " + h + "] /Resources << /XObject << /Im0 " + img
                + " 0 R >> >> /Contents " + cs + " 0 R >>\nendobj\n");
        pages.add(pg);
    }

    /** The page tree, catalog, cross-reference table and trailer. */
    void finish() throws IOException {
        if (done) return;
        done = true;
        StringBuilder kids = new StringBuilder();
        for (int p : pages) kids.append(p).append(" 0 R ");
        offsets.set(1, pos);
        text("2 0 obj\n<< /Type /Pages /Kids [" + kids.toString().trim() + "] /Count " + pages.size() + " >>\nendobj\n");
        offsets.set(0, pos);
        text("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
        long xref = pos;
        StringBuilder x = new StringBuilder("xref\n0 " + (offsets.size() + 1) + "\n0000000000 65535 f \n");
        for (long o : offsets) x.append(String.format(Locale.ROOT, "%010d 00000 n \n", o));
        text(x.toString());
        text("trailer\n<< /Size " + (offsets.size() + 1) + " /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n");
        out.flush();
    }

    private int next() {
        offsets.add(pos);
        return offsets.size();
    }

    private void text(String s) throws IOException { raw(s.getBytes(StandardCharsets.ISO_8859_1)); }

    private void raw(byte[] b) throws IOException {
        out.write(b);
        pos += b.length;
    }

    static String num(float v) {
        String s = String.format(Locale.ROOT, "%.2f", v);
        return s.endsWith(".00") ? s.substring(0, s.length() - 3) : s;
    }

    /** Points for millimetres. */
    static float pt(double mm) { return (float) (mm / 25.4 * 72.0); }

    /** Pixels for millimetres at this many dots per inch. */
    static int px(double mm, int dpi) { return (int) Math.round(mm / 25.4 * dpi); }
}
