package app.quire.eink.engine;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.SystemClock;

import com.artifex.mupdf.fitz.Archive;
import com.artifex.mupdf.fitz.ColorSpace;
import com.artifex.mupdf.fitz.Context;
import com.artifex.mupdf.fitz.Document;
import com.artifex.mupdf.fitz.Link;
import com.artifex.mupdf.fitz.Location;
import com.artifex.mupdf.fitz.Matrix;
import com.artifex.mupdf.fitz.Outline;
import com.artifex.mupdf.fitz.Page;
import com.artifex.mupdf.fitz.Pixmap;
import com.artifex.mupdf.fitz.Point;
import com.artifex.mupdf.fitz.Quad;
import com.artifex.mupdf.fitz.Rect;
import com.artifex.mupdf.fitz.StructuredText;
import com.artifex.mupdf.fitz.android.AndroidDrawDevice;

import app.quire.eink.core.SearchText;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * MuPDF document wrapper. NOT thread-safe: every call must run on the single worker thread
 * (QuireApp.get().worker). Pages are addressed by Location (chapter, page) so a reflowable book never has to be
 * laid out in full before reading: MuPDF lays out a chapter when it is first needed (about 30 ms each on the F1,
 * 10 s for a 300-chapter 1 MB book), and the global page numbers are filled in by countSome() in the background.
 * Positions are opaque strings, see positionOf().
 */
public final class Doc {
    public static final float DPI = 212f;         // panel density; layout units are points (1/72 inch)
    public static final int STRIP_OVERLAP = 48;   // px shared between screenfuls in fit-width mode

    public static float pt(float px) { return px * 72f / DPI; }

    private Document doc;
    private final String path, password;
    private final int w, h;
    public final boolean reflowable;
    /** Comics and scans count double for the full-refresh counter. Set by the owner from the file type. */
    public boolean heavy;
    private final Map<Long, float[]> cropCache = new HashMap<>();
    private final int[] row;                       // scratch row for contrast
    private final byte[] lut = new byte[256];
    private int lutFor = -1;

    // page counting
    private int chapters, counted;
    private int[] counts, prefix;
    private List<TocItem> toc;

    /** Hit-test result in screen px. */
    public static final class Hit { public String text; public Quad quad; }

    /** Opens path. Call setUserCss first for reflowable docs, then layout(). */
    public Doc(String path, String password, int w, int h) throws DocException {
        Context.init();
        this.w = w; this.h = h; this.path = path; this.password = password;
        row = new int[w];
        Document d;
        try {
            d = Document.openDocument(path);
        } catch (RuntimeException e) {
            String m = String.valueOf(e.getMessage()).toLowerCase();
            int kind = m.contains("password") ? DocException.PASSWORD
                    : m.contains("unknown document") || m.contains("cannot recognize") || m.contains("unsupported") ? DocException.UNSUPPORTED
                    : DocException.CORRUPT;
            throw new DocException(kind, e.getMessage(), e);
        }
        try {
            if (d.needsPassword() && (password == null || !d.authenticatePassword(password)))
                throw new DocException(DocException.PASSWORD, "password required", null);
            if (path.toLowerCase().endsWith(".epub") && isDrm(path))
                throw new DocException(DocException.DRM, "DRM-protected EPUB", null);
        } catch (DocException e) { d.destroy(); throw e; }
        catch (RuntimeException e) { d.destroy(); throw new DocException(DocException.CORRUPT, e.getMessage(), e); }
        doc = d;
        reflowable = doc.isReflowable();
        resetCounts();
    }

    /** encryption.xml with anything other than the two font-obfuscation algorithms means real DRM. */
    private static boolean isDrm(String path) {
        Archive a = null;
        try {
            a = new Archive(path);
            if (!a.hasEntry("META-INF/encryption.xml")) return false;
            String x = new String(a.readEntry("META-INF/encryption.xml").asByteArray(), "UTF-8");
            int i = 0;
            while ((i = x.indexOf("Algorithm=\"", i)) >= 0) {
                i += 11;
                String alg = x.substring(i, x.indexOf('"', i));
                if (!alg.equals("http://www.idpf.org/2008/embedding") && !alg.equals("http://ns.adobe.com/pdf/enc#RC")) return true;
            }
        } catch (Throwable ignored) {
        } finally { if (a != null) a.destroy(); }
        return false;
    }

    /** Global user stylesheet for reflowable docs. MuPDF binds it when a document is parsed: see restyle(). */
    public static void setUserCss(String css) { Context.setUserCSS(css); }

    /**
     * Apply new CSS (typography other than size): reopens the file with the CSS and lays it out again (lazily).
     * Callers keep their place with positionOf/locOf around the call.
     */
    public void restyle(String css, float emPt) throws DocException {
        if (!reflowable) return;
        Document old = doc;
        setUserCss(css);
        try { doc = Document.openDocument(path); }
        catch (RuntimeException e) { doc = old; throw new DocException(DocException.CORRUPT, e.getMessage(), e); }
        old.destroy();
        if (doc.needsPassword()) doc.authenticatePassword(password);
        layout(emPt);
    }

    /** Re-flow at a new base size (the CSS stays). Lazy: only chapters that are rendered or counted get laid out. */
    public void layout(float emPt) {
        if (!reflowable) return;
        doc.layout(pt(w), pt(h), emPt);
        resetCounts();
    }

    // ---- page counting ------------------------------------------------------------------------------------------

    private void resetCounts() {
        chapters = Math.max(1, doc.countChapters());
        counts = new int[chapters]; prefix = new int[chapters + 1]; counted = 0;
        toc = null;
    }

    /** Count chapters until budgetMs has elapsed (at least one). @return true when every chapter is counted. */
    public boolean countSome(long budgetMs) {
        long end = budgetMs == Long.MAX_VALUE ? Long.MAX_VALUE : SystemClock.elapsedRealtime() + budgetMs;
        while (counted < chapters) {
            int n = 0;
            try { n = Math.max(0, doc.countPages(counted)); } catch (Throwable ignored) {}
            counts[counted] = n; prefix[counted + 1] = prefix[counted] + n; counted++;
            if (SystemClock.elapsedRealtime() >= end) break;
        }
        return counted >= chapters;
    }

    public boolean countingDone() { return counted >= chapters; }

    /** Total pages: exact once countingDone(), otherwise an estimate from the chapters counted so far. */
    public int pageCount() {
        if (counted >= chapters) return prefix[chapters];
        return prefix[counted] + (chapters - counted) * (counted > 0 ? Math.max(1, prefix[counted] / counted) : 4);
    }

    /** 0-based page index of a location, or -1 while earlier chapters are uncounted. */
    public int indexOf(Location l) { return l.chapter < counted ? prefix[l.chapter] + l.page : -1; }

    /** Location of global page n (counts chapters as needed; clamps to the book). */
    public Location locOf(int n) {
        n = Math.max(0, n);
        while (counted < chapters && prefix[counted] <= n) countSome(0);
        if (n >= prefix[counted]) return lastLoc();
        int c = 0;
        while (c + 1 < counted && prefix[c + 1] <= n) c++;
        return new Location(c, n - prefix[c]);
    }

    private Location lastLoc() {
        countSome(Long.MAX_VALUE);
        for (int c = chapters - 1; c >= 0; c--) if (counts[c] > 0) return new Location(c, counts[c] - 1);
        return new Location(0, 0);
    }

    public Location first() { return new Location(0, 0); }

    /** Following page, or null at the end of the book. */
    public Location next(Location l) { Location n = doc.nextPage(l); return n == null || n.equals(l) ? null : n; }
    public Location prev(Location l) { Location n = doc.previousPage(l); return n == null || n.equals(l) ? null : n; }

    // ---- positions ----------------------------------------------------------------------------------------------

    private static final int ANCHOR = 40;

    private static String norm(String t) { return t.replaceAll("[ \t\r\n\u00a0]+", " ").trim(); }

    /**
     * Stable position of a page: reflowable "t:CHAPTER:PAGE:PAGES:ANCHOR" (the page's first words plus where it sat in the
     * chapter), fixed "p:INDEX". MuPDF's own bookmarks are memory addresses and do not survive reopening a file, so
     * positions are text-anchored. Costs one text extraction (about 10 ms).
     */
    public String positionOf(Location l) {
        if (!reflowable) return "p:" + Math.max(0, indexOf(l));
        String a = "";
        try { a = norm(pageText(l)); } catch (Throwable ignored) {}
        if (a.length() > ANCHOR) a = a.substring(0, ANCHOR);
        int n = 1;
        try { n = Math.max(1, doc.countPages(l.chapter)); } catch (Throwable ignored) {}
        return "t:" + l.chapter + ":" + l.page + ":" + n + ":" + a;
    }

    /**
     * Location for a position string, falling back to fraction (0..1) if the position is missing or unresolvable.
     * For "t:" positions only the target chapter is laid out; the page is found by searching outward from where the
     * page sat in the chapter, so it still resolves after a font-size or style change.
     */
    public Location locOf(String position, float fraction) {
        try {
            if (position != null && position.startsWith("t:") && reflowable) {
                String[] f = position.split(":", 5);
                int c = Math.max(0, Math.min(chapters - 1, Integer.parseInt(f[1])));
                int old = Integer.parseInt(f[2]), oldN = Math.max(1, Integer.parseInt(f[3]));
                int now = Math.max(1, doc.countPages(c));
                int hint = Math.max(0, Math.min(now - 1, Math.round(old / (float) oldN * now)));
                String anchor = f.length > 4 ? f[4] : "";
                if (anchor.length() == 0 || now == 1) return new Location(c, hint);
                for (int pass = 0; pass < 2; pass++) {
                    String needle = pass == 0 ? anchor : anchor.substring(0, Math.min(15, anchor.length()));
                    for (int d = 0; d < now && d < 60; d++) {
                        for (int sgn = 1; sgn >= -1; sgn -= 2) {
                            int p = hint + sgn * d;
                            if (p < 0 || p >= now || (d == 0 && sgn < 0)) continue;
                            if (norm(pageText(new Location(c, p))).contains(needle)) return new Location(c, p);
                        }
                    }
                }
                return new Location(c, hint);
            } else if (position != null && position.startsWith("p:")) {
                return locOf(Integer.parseInt(position.substring(2)));
            }
        } catch (Throwable ignored) {}
        if (fraction <= 0) return first();
        if (!reflowable) return locOf(Math.round(fraction * Math.max(0, pageCount() - 1)));
        return new Location(Math.min(chapters - 1, (int) (fraction * chapters)), 0);
    }

    /** Progress 0..1: exact by pages once counted, otherwise by chapters. */
    public float fractionOf(Location l) {
        float f;
        if (counted >= chapters) { int t = prefix[chapters]; f = t <= 1 ? 0f : (prefix[l.chapter] + l.page) / (float) (t - 1); }
        else {
            int n = 4;
            try { n = Math.max(1, l.chapter < counted ? counts[l.chapter] : doc.countPages(l.chapter)); } catch (Throwable ignored) {}
            f = (l.chapter + l.page / (float) n) / chapters;
        }
        return Math.max(0f, Math.min(1f, f));
    }

    // ---- contents / metadata ------------------------------------------------------------------------------------

    public String title() { return meta(Document.META_INFO_TITLE); }
    public String author() { return meta(Document.META_INFO_AUTHOR); }
    private String meta(String k) { try { return doc.getMetaData(k); } catch (Throwable t) { return null; } }

    /** Flattened contents (document order) with levels; jump with Reader.goToToc. Built once per layout. */
    public List<TocItem> toc() {
        if (toc != null) return toc;
        List<TocItem> out = new ArrayList<>();
        try {
            Outline[] o = doc.loadOutline();
            if (o != null) walk(o, 0, out);
        } catch (Throwable ignored) {}
        return toc = out;
    }

    /** Rebuild the contents with page indexes (call once countingDone()). */
    public List<TocItem> refreshTocPages() {
        List<TocItem> out = new ArrayList<>();
        for (TocItem t : toc())
            out.add(new TocItem(t.title, t.level, t.chapter, t.chapterPage, indexOf(new Location(t.chapter, t.chapterPage))));
        return toc = out;
    }

    private void walk(Outline[] items, int level, List<TocItem> out) {
        for (Outline it : items) {
            try {
                Location l = doc.resolveLink(it);
                if (l != null && l.chapter >= 0 && l.page >= 0)
                    out.add(new TocItem(it.title == null ? "" : it.title.trim(), level, l.chapter, l.page, indexOf(l)));
            } catch (Throwable ignored) {}
            if (it.down != null) walk(it.down, level + 1, out);
        }
    }

    private static boolean le(TocItem t, Location l) { return t.chapter < l.chapter || (t.chapter == l.chapter && t.chapterPage <= l.page); }
    private static boolean before(TocItem a, TocItem b) { return a.chapter < b.chapter || (a.chapter == b.chapter && a.chapterPage < b.chapterPage); }

    /** Title of the last contents entry at or before l, or null. Pure bookkeeping: no MuPDF calls. */
    public String chapterTitle(Location l) {
        TocItem best = null;
        for (TocItem t : toc()) if (le(t, l) && (best == null || !before(t, best))) best = t;
        return best == null ? null : best.title;
    }

    /** Index into toc() of the last entry at or before l, or -1. */
    public int tocIndex(Location l) {
        List<TocItem> t = toc();
        int best = -1;
        for (int i = 0; i < t.size(); i++) if (le(t.get(i), l) && (best < 0 || !before(t.get(i), t.get(best)))) best = i;
        return best;
    }

    /** Pages after l before the next contents entry (or the end), or -1 if the counts needed are not known yet. */
    public int pagesLeftInChapter(Location l) {
        TocItem nxt = null;
        for (TocItem t : toc()) if (!le(t, l) && (nxt == null || before(t, nxt))) nxt = t;
        int here = indexOf(l);
        if (here < 0) return -1;
        if (nxt == null) return counted >= chapters ? prefix[chapters] - 1 - here : -1;
        int there = indexOf(new Location(nxt.chapter, nxt.chapterPage));
        return there < 0 ? -1 : there - here - 1;
    }

    // ---- fixed-layout geometry ----------------------------------------------------------------------------------

    private static final class Geo { Matrix m; int strips = 1; }

    private static long key(Location l) { return ((long) l.chapter << 32) | l.page; }

    private Geo geo(Page pg, Location loc, int strip, FixedStyle fs) {
        Geo g = new Geo();
        Rect b = pg.getBounds();
        if (reflowable) {   // layout already matches the screen: 1 px = 1/DPI inch
            float s = Math.min(w / (b.x1 - b.x0), h / (b.y1 - b.y0));
            g.m = new Matrix(s, 0, 0, s, (w - (b.x1 - b.x0) * s) / 2f - b.x0 * s, (h - (b.y1 - b.y0) * s) / 2f - b.y0 * s);
            return g;
        }
        Rect c = fs.crop ? cropRect(pg, loc, b) : b;
        Matrix r = fs.rotate == 90 ? Matrix.Rotate(90) : new Matrix();
        Rect rc = new Rect(c).transform(r);
        float cw = rc.x1 - rc.x0, ch = rc.y1 - rc.y0;
        float s = fs.fit == FixedStyle.FIT_WIDTH ? w / cw : fs.fit == FixedStyle.FIT_HEIGHT ? h / ch : Math.min(w / cw, h / ch);
        float total = ch * s, ox = (w - cw * s) / 2f, oy;
        if (fs.fit == FixedStyle.FIT_WIDTH && total > h) {
            int step = h - STRIP_OVERLAP;
            g.strips = 1 + (int) Math.ceil((total - h) / step);
            oy = -Math.min(strip * step, total - h);
        } else oy = (h - total) / 2f;
        g.m = new Matrix(r).concat(Matrix.Translate(-rc.x0, -rc.y0)).concat(Matrix.Scale(s)).concat(Matrix.Translate(ox, oy));
        return g;
    }

    /** Screenfuls for a page in the current fit mode (always 1 unless fit = width). */
    public int strips(Location loc, FixedStyle fs) {
        if (reflowable || fs.fit != FixedStyle.FIT_WIDTH) return 1;
        Page pg = doc.loadPage(loc);
        try { return geo(pg, loc, 0, fs).strips; } finally { pg.destroy(); }
    }

    /** Content box of a page (page units), cached. Auto-trim: small gray scan, luma below 245, ignoring specks. */
    private Rect cropRect(Page pg, Location loc, Rect b) {
        float[] c = cropCache.get(key(loc));
        if (c == null) {
            float bw = b.x1 - b.x0, s = 160f / bw;
            Pixmap pm = pg.toPixmap(Matrix.Scale(s).translate(-b.x0 * s, -b.y0 * s), ColorSpace.DeviceGray, false);
            try {
                int pw = pm.getWidth(), ph = pm.getHeight(), st = pm.getStride();
                byte[] px = pm.getSamples();
                int[] cols = new int[pw], rows = new int[ph];
                for (int y = 0; y < ph; y++) for (int x = 0; x < pw; x++) if ((px[y * st + x] & 0xff) < 245) { cols[x]++; rows[y]++; }
                int x0 = first(cols), x1 = last(cols), y0 = first(rows), y1 = last(rows);
                if (x0 < 0 || y0 < 0) c = new float[]{b.x0, b.y0, b.x1, b.y1};
                else {
                    float padX = 0.02f * pw, padY = 0.02f * ph;
                    c = new float[]{b.x0 + Math.max(0, x0 - padX) / s, b.y0 + Math.max(0, y0 - padY) / s,
                                    b.x0 + Math.min(pw, x1 + 1 + padX) / s, b.y0 + Math.min(ph, y1 + 1 + padY) / s};
                }
            } finally { pm.destroy(); }
            cropCache.put(key(loc), c);
        }
        return new Rect(c[0], c[1], c[2], c[3]);
    }

    private static int first(int[] a) { for (int i = 0; i < a.length; i++) if (a[i] >= 2) return i; return -1; }   // rows/cols with 2+ dark px = not a speck
    private static int last(int[] a) { for (int i = a.length - 1; i >= 0; i--) if (a[i] >= 2) return i; return -1; }

    // ---- rendering ----------------------------------------------------------------------------------------------

    /** Draw a page (and screenful strip for fit-width) into bmp (w x h ARGB_8888). fs is ignored for reflowable docs. */
    public void render(Location loc, int strip, Bitmap bmp, FixedStyle fs) {
        Page page = doc.loadPage(loc);
        try {
            Geo g = geo(page, loc, strip, fs);
            bmp.eraseColor(Color.WHITE);
            AndroidDrawDevice dev = new AndroidDrawDevice(bmp, 0, 0, 0, 0, w, h);
            try { page.run(dev, g.m); dev.close(); } finally { dev.destroy(); }
            if (!reflowable && fs.contrast != FixedStyle.CONTRAST_OFF) contrast(bmp, fs.contrast);
        } finally { page.destroy(); }
    }

    private void contrast(Bitmap bmp, int level) {
        if (lutFor != level) {
            boolean med = level == FixedStyle.CONTRAST_MEDIUM;
            float gamma = med ? 1.4f : 1.8f, bp = med ? 0.08f : 0.15f, wp = med ? 1f : 0.92f;
            for (int v = 0; v < 256; v++) {
                float x = Math.max(0f, Math.min(1f, (v / 255f - bp) / (wp - bp)));
                lut[v] = (byte) Math.round(255f * (float) Math.pow(x, gamma));
            }
            lutFor = level;
        }
        for (int y = 0; y < h; y++) {
            bmp.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) {
                int p = row[x], v = lut[((p >> 16 & 0xff) * 77 + (p >> 8 & 0xff) * 151 + (p & 0xff) * 28) >> 8] & 0xff;
                row[x] = 0xff000000 | v << 16 | v << 8 | v;
            }
            bmp.setPixels(row, 0, w, 0, y, w, 1);
        }
    }

    // ---- links (E5) ---------------------------------------------------------------------------------------------

    /** A link on a rendered page: bounds in screen px, internal target (null when external) or the external URI. */
    public static final class LinkHit { public float l, t, r, b; public String uri; public Location target; }

    /** Links of a page as rendered with the same strip/style. Costs one page load: call it off the turn path. */
    public List<LinkHit> links(Location loc, int strip, FixedStyle fs) {
        List<LinkHit> out = new ArrayList<>();
        Page page = doc.loadPage(loc);
        try {
            Link[] ls = page.getLinks();
            if (ls == null || ls.length == 0) return out;
            Geo g = geo(page, loc, strip, fs);
            for (Link k : ls) {
                try {
                    Rect b = new Rect(k.getBounds()).transform(g.m);
                    LinkHit h = new LinkHit();
                    h.l = b.x0; h.t = b.y0; h.r = b.x1; h.b = b.y1; h.uri = k.getURI();
                    if (!k.isExternal()) { h.target = doc.resolveLink(k); if (h.target == null || h.target.page < 0) continue; }
                    out.add(h);
                } catch (Throwable ignored) {}
            }
        } finally { page.destroy(); }
        return out;
    }

    // ---- text (E6 highlights, E7 search build on these) ---------------------------------------------------------

    /** Plain text of a page (empty for scans without a text layer). */
    public String pageText(Location loc) {
        Page page = doc.loadPage(loc);
        try {
            StructuredText st = page.toStructuredText();
            try { return st.asText(); } finally { st.destroy(); }
        } finally { page.destroy(); }
    }

    /** Word under a screen point as rendered with the same strip/style, or null. */
    public Hit wordAt(Location loc, int strip, FixedStyle fs, float sx, float sy) {
        Page page = doc.loadPage(loc);
        try {
            Geo g = geo(page, loc, strip, fs);
            Point p = new Point(sx, sy).transform(Matrix.Inverted(g.m));
            StructuredText st = page.toStructuredText();
            try {
                Quad q = st.snapSelection(p, p, StructuredText.SELECT_WORDS);
                if (q == null || !q.isValid()) return null;
                String t = st.copy(new Point(q.ul_x + 0.5f, (q.ul_y + q.ll_y) / 2f), new Point(q.ur_x - 0.5f, (q.ur_y + q.lr_y) / 2f));   // mid-line, or the copy runs on to the next line
                if (t == null || t.trim().isEmpty()) return null;
                Hit hit = new Hit();
                hit.text = t.trim();
                hit.quad = q.transformed(g.m);
                return hit;
            } finally { st.destroy(); }
        } finally { page.destroy(); }
    }

    // ---- search (E7) --------------------------------------------------------------------------------------------

    public int chapterCount() { return chapters; }

    /** Pages of one chapter (lays it out: about 30 ms the first time). */
    public int pagesInChapter(int c) { try { return Math.max(0, doc.countPages(c)); } catch (Throwable t) { return 0; } }

    /**
     * Position string for a search hit. Reflowable: "t:C:P:N:anchor" with the anchor = normalised text around the match, so
     * locOf finds the page again after a re-layout; fixed: "p:INDEX".
     */
    public String matchPosition(Location l, String anchor) {
        if (!reflowable) { countSome(Long.MAX_VALUE); return "p:" + Math.max(0, indexOf(l)); }
        return "t:" + l.chapter + ":" + l.page + ":" + Math.max(1, pagesInChapter(l.chapter)) + ":" + anchor;
    }

    /** Where a search match sits on a rendered page: the strip (fit-width) that shows it and its boxes as l,t,r,b screen px. */
    public static final class MatchBox { public int strip; public float[] rects = new float[0]; }

    /**
     * Boxes of one match on a page. The match is found again from the text: the occurrence nearest to (anchor start + delta)
     * when the anchor is on the page (it survives a re-layout), else the occ-th one. Query is what the user typed.
     */
    public MatchBox matchBox(Location loc, FixedStyle fs, String query, String anchor, int delta, int occ) {
        MatchBox mb = new MatchBox();
        Page page = doc.loadPage(loc);
        try {
            String text;
            StructuredText st = page.toStructuredText();
            try { text = st.asText(); } finally { st.destroy(); }
            String n = SearchText.norm(text);
            SearchText.Folded f = SearchText.fold(n, true);
            String q = SearchText.needle(query);
            int[] starts = SearchText.findAll(f.s, q);
            if (starts.length == 0) return mb;
            int ai = anchor == null || anchor.length() == 0 ? -1 : n.indexOf(anchor), pick = 0;
            if (ai >= 0) {
                int best = Integer.MAX_VALUE;
                for (int i = 0; i < starts.length; i++) {
                    int d = Math.abs(f.map[starts[i]] - (ai + delta));
                    if (d < best) { best = d; pick = i; }
                }
            } else pick = Math.max(0, Math.min(starts.length - 1, occ));
            int os = f.map[starts[pick]], oe = f.map[starts[pick] + q.length() - 1] + 1;
            String needle = n.substring(os, oe);
            int nth = 0;
            for (int s : SearchText.findAll(SearchText.lower(n), SearchText.lower(needle))) if (s < os) nth++;
            Quad[][] hits = page.search(needle);
            if (hits == null || hits.length == 0) return mb;
            Quad[] h = hits[Math.min(nth, hits.length - 1)];
            int strips = reflowable ? 1 : Math.max(1, geo(page, loc, 0, fs).strips);
            for (int s = 0; s < strips; s++) {
                Geo g = geo(page, loc, s, fs);
                float[] r = new float[h.length * 4];
                for (int i = 0; i < h.length; i++) {
                    Rect b = h[i].transformed(g.m).toRect();
                    r[4 * i] = b.x0; r[4 * i + 1] = b.y0; r[4 * i + 2] = b.x1; r[4 * i + 3] = b.y1;
                }
                mb.strip = s; mb.rects = r;
                // the match bar covers the bottom 80 px of every strip but the last: a match under it belongs to the next strip
                if (r.length >= 4 && (r[1] + r[3]) / 2 >= 0 && (r[1] + r[3]) / 2 <= (s == strips - 1 ? this.h : this.h - 80)) break;
            }
            return mb;
        } finally { page.destroy(); }
    }

    public void close() { doc.destroy(); }

    // ---- E6: per-character boxes (highlights, selection) ---------------------------------------------------------

    /**
     * Text and character boxes of a page in the screen space of the rendered bitmap (same strip/style as render()).
     * One structured-text pass: ~10-30 ms. Image-only pages give PageChars.EMPTY.
     */
    public PageChars chars(Location loc, int strip, FixedStyle fs) {
        Page page = doc.loadPage(loc);
        try {
            Geo g = geo(page, loc, strip, fs);
            StructuredText st = page.toStructuredText();
            try {
                PageChars.Builder b = new PageChars.Builder();
                StructuredText.TextBlock[] blocks = st.getBlocks();
                if (blocks == null) return PageChars.EMPTY;
                for (StructuredText.TextBlock tb : blocks) {
                    if (tb == null || tb.lines == null) continue;
                    for (StructuredText.TextLine ln : tb.lines) {
                        if (ln == null || ln.chars == null) continue;
                        for (StructuredText.TextChar ch : ln.chars) {
                            if (ch == null || ch.quad == null) continue;
                            Quad q = ch.quad.transformed(g.m);
                            float l = Math.min(Math.min(q.ul_x, q.ur_x), Math.min(q.ll_x, q.lr_x)), r = Math.max(Math.max(q.ul_x, q.ur_x), Math.max(q.ll_x, q.lr_x));
                            float t = Math.min(Math.min(q.ul_y, q.ur_y), Math.min(q.ll_y, q.lr_y)), bt = Math.max(Math.max(q.ul_y, q.ur_y), Math.max(q.ll_y, q.lr_y));
                            float base = ch.origin == null ? bt : new Point(ch.origin.x, ch.origin.y).transform(g.m).y;
                            b.add(ch.c, l, t, r, bt, base);
                        }
                        b.endLine();
                    }
                }
                return b.build();
            } finally { st.destroy(); }
        } finally { page.destroy(); }
    }

    /** Index of a location for annotations: chapter for reflowable books, page for fixed ones. */
    public int unitOf(Location l) { return reflowable ? l.chapter : Math.max(0, indexOf(l)); }
}
