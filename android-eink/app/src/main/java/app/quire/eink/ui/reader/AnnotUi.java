package app.quire.eink.ui.reader;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

import com.artifex.mupdf.fitz.Location;

import app.quire.eink.QuireApp;
import app.quire.eink.annot.AnnotExport;
import app.quire.eink.annot.BookAnnots;
import app.quire.eink.annot.Match;
import app.quire.eink.annot.PageMarks;
import app.quire.eink.core.Annotations.Row;
import app.quire.eink.engine.Doc;
import app.quire.eink.engine.FixedStyle;
import app.quire.eink.engine.PageChars;
import app.quire.eink.engine.Reader;
import app.quire.eink.ui.common.Bg;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.KitDialog;
import app.quire.eink.ui.kit.Overlays;

/**
 * Everything the reader does with highlights, notes and bookmarks (E6): the selection (long press, handles), the popover,
 * the note editor, bookmarks, export. ReaderActivity forwards the PageView events here.
 *
 * Selections stay within the page on screen: a highlight cannot start on one page and end on the next (a book page is the
 * unit of text MuPDF hands us); a highlight that is split by a later re-layout is drawn on both pages.
 */
public final class AnnotUi {
    private static final String TAG = "QuireAnnot";

    public interface Host {
        void hideChrome();
        void hideIme();
        /** E7 hook: search the book for q. */
        void search(String q);
        /** Counts or lists changed (Contents tab labels). */
        void changed();
        void setBookmarked(boolean on);
        String chapter();
    }

    private final Activity act;
    private final FrameLayout root;
    private final PageView view;
    private final Overlays overlays;
    private final Reader reader;
    private final Host host;
    /** Set (on the worker, before the book opens) once the annotations are loaded; null for books not in the library. */
    public volatile BookAnnots annots;
    /** Called after any change; the open Contents tab rebuilds itself. */
    public Runnable onChange;

    // selection
    private PageChars pc;
    private int unit = -1, anchorA, anchorB, from, to;
    private Bitmap selBmp;
    private boolean fingerDown;
    private float px, py;
    private SelectionPopover pop;
    private Row existing;
    private NoteEditor note;
    private KitDialog discard;
    private boolean bookmarkBusy;

    public AnnotUi(Activity act, FrameLayout root, PageView view, Overlays overlays, Reader reader, Host host) {
        this.act = act; this.root = root; this.view = view; this.overlays = overlays; this.reader = reader; this.host = host;
    }

    public BookAnnots annots() { return annots; }
    public Overlays overlays() { return overlays; }
    public boolean noteOpen() { return note != null; }
    public boolean discardOpen() { return discard != null && discard.getParent() != null; }

    private int lastStyle() { return act.getSharedPreferences("quire_annot", Context.MODE_PRIVATE).getInt("lastStyle", 0); }
    private void setLastStyle(int s) { act.getSharedPreferences("quire_annot", Context.MODE_PRIVATE).edit().putInt("lastStyle", s).apply(); }

    // ---- page marks ---------------------------------------------------------------------------------------------

    /** Take the overlay the worker computed for bitmap b (call before PageView.show). */
    public void applyMarks(Bitmap b) {
        PageMarks pm = reader == null ? null : (PageMarks) reader.overlayFor(b);
        view.setMarks(pm);
        host.setBookmarked(pm != null && pm.bookmarked);
    }

    /** Quire Sync changed this book's annotations: reread them, then repaint the page's marks. */
    public void reload() {
        final BookAnnots a = annots;
        if (a == null) return;
        app.quire.eink.QuireApp.get().worker.post(app.quire.eink.core.Worker.RENDER, new Runnable() { @Override public void run() {
            a.load();
            view.post(new Runnable() { @Override public void run() { refresh(null); } });
        } });
    }

    /** Annotations changed: recompute this page's marks, repaint region r (or nothing). */
    private void refresh(final Rect region) {
        reader.refreshOverlays(new Runnable() { @Override public void run() {
            applyMarks(view.bitmap());
            if (region != null) Ink.refresh(view, Ink.PARTIAL, region); else view.invalidate();
            bookmarkBusy = false;
            host.changed();
            if (onChange != null) onChange.run();
        } });
    }

    private static Rect regionOf(float[] rects, int w) {
        if (rects == null || rects.length == 0) return null;
        float t = 1e9f, b = -1e9f;
        for (int i = 0; i < rects.length; i += 5) { t = Math.min(t, rects[i + 1]); b = Math.max(b, rects[i + 3]); }
        return new Rect(0, (int) t - 12, w, (int) b + 40);
    }

    // ---- selection ------------------------------------------------------------------------------------------------

    /** Long press on the page: select the word under the finger. */
    public void longPress(float x, float y) {
        if (annots == null || reader == null || !reader.isOpen() || view.bitmap() == null) return;
        dismiss();
        host.hideChrome();
        px = x; py = y; fingerDown = true;
        final Bitmap b = selBmp = view.bitmap();
        reader.onWorkerPage(new Reader.PageTask() { @Override public void run(Doc d, Location loc, int strip, FixedStyle fs) {
            long t = SystemClock.elapsedRealtime();
            final PageChars c = d.chars(loc, strip, fs);
            final int u = d.unitOf(loc);
            Log.i(TAG, "chars " + c.length() + " " + (SystemClock.elapsedRealtime() - t) + " ms");
            view.post(new Runnable() { @Override public void run() { begin(b, c, u); } });
        } });
    }

    private void begin(Bitmap b, PageChars c, int u) {
        if (view.bitmap() != b || selBmp != b || c.length() == 0) { fingerDown = false; return; }
        int i = c.charAt(px, py);
        if (i < 0) return;
        pc = c; unit = u;
        int[] w = c.word(i);
        anchorA = from = w[0]; anchorB = to = w[1];
        showSelection();
        if (!fingerDown) showPopover(pc.rects(from, to), -1, new int[]{SelectionPopover.NOTE, SelectionPopover.COPY, SelectionPopover.SEARCH});
    }

    /** Finger moves (or lifts) after the long press: extends the end of the selection. */
    public void longPressDrag(float x, float y, boolean up) {
        if (pc == null) { if (up) fingerDown = false; return; }
        if (!up) {
            int i = pc.charAt(x, y);
            if (i >= 0) { from = Math.min(anchorA, i); to = Math.max(anchorB, i); showSelection(); }
        } else { fingerDown = false; settleSelection(); }
    }

    /** A handle was dragged: which 0 = start, 1 = end. The finger is on the knob, below the line. */
    public void handleDrag(int which, float x, float y, boolean up) {
        if (pc == null) return;
        if (!up) {
            int i = pc.charAt(x, y - Ink.px(30));
            if (i < 0) return;
            if (which == 0) from = Math.min(i, to); else to = Math.max(i, from);
            showSelection();
        } else settleSelection();
    }

    /** On release the ends snap to whole words, then the popover appears. */
    private void settleSelection() {
        while (to > from && pc.isSpace(to)) to--;
        from = pc.word(from)[0];
        to = pc.word(to)[1];
        showSelection();
        showPopover(pc.rects(from, to), -1, new int[]{SelectionPopover.NOTE, SelectionPopover.COPY, SelectionPopover.SEARCH});
    }

    private void showSelection() {
        view.interceptTaps = true;
        view.setSelection(pc.rects(from, to), true);
    }

    private String selectedText() { return pc == null ? "" : pc.slice(from, to); }

    // ---- popover --------------------------------------------------------------------------------------------------

    private void showPopover(float[] rects, int marked, int[] actions) {
        removePopover(false);
        if (rects.length == 0) return;
        pop = new SelectionPopover(act, marked, actions, new SelectionPopover.Listener() {
            @Override public void style(int s) { onStyle(s); }
            @Override public void action(int a) { onAction(a); }
        });
        int halo = SelectionPopover.halo(), ph = pop.fullHeight() - 2 * halo;
        float firstTop = rects[1], lastBottom = rects[rects.length - 2];
        float y = lastBottom + Ink.px(36);
        if (y + ph > Ink.px(940)) y = firstTop - Ink.px(24) - ph;
        y = Math.max(halo, y);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(pop.fullWidth(), pop.fullHeight(), Gravity.TOP | Gravity.LEFT);
        lp.leftMargin = Ink.px(32) - halo + (actions.length == 0 ? 0 : 0);
        lp.topMargin = (int) y - halo;
        root.addView(pop, lp);
        view.interceptTaps = true;
        Ink.refresh(act.getWindow().getDecorView(), Ink.PARTIAL, new Rect(lp.leftMargin, lp.topMargin, lp.leftMargin + lp.width, lp.topMargin + lp.height));
    }

    private void removePopover(boolean refresh) {
        if (pop == null) return;
        Rect r = new Rect(pop.getLeft(), pop.getTop(), pop.getRight(), pop.getBottom());
        root.removeView(pop);
        pop = null;
        if (refresh) Ink.refresh(act.getWindow().getDecorView(), Ink.PARTIAL, r);
    }

    public boolean active() { return pop != null || pc != null || existing != null; }

    /** Closes the selection and popover. Returns true if something was open. */
    public boolean dismiss() {
        boolean was = active();
        removePopover(true);
        view.setSelection(null, false);
        view.interceptTaps = false;
        pc = null; existing = null; fingerDown = false; selBmp = null;
        return was;
    }

    /** A tap on an existing highlight: its popover. Returns false if no highlight is there. */
    public boolean tapAt(float x, float y) {
        final PageMarks.Mark m = view.markAt(x, y);
        if (m == null || annots == null) return false;
        dismiss();
        host.hideChrome();
        existing = m.row;
        showPopover(m.rects, m.row.style, new int[]{SelectionPopover.NOTE, SelectionPopover.COPY, SelectionPopover.DELETE});
        return true;
    }

    private void onStyle(int s) {
        setLastStyle(s);
        if (existing != null) { annots.setStyle(existing, s); Rect r = regionOf(markRects(existing), view.getWidth()); dismiss(); refresh(r); }
        else if (pc != null) { create(s, null); }
    }

    private float[] markRects(Row r) {
        PageMarks pm = view.marks();
        if (pm != null) for (PageMarks.Mark m : pm.marks) if (m.row == r) return m.rects;
        return null;
    }

    private void onAction(int a) {
        final Row row = existing;
        if (a == SelectionPopover.COPY) { copy(row != null ? row.text : selectedText()); dismiss(); }
        else if (a == SelectionPopover.SEARCH) { String q = selectedText(); dismiss(); host.search(q); }
        else if (a == SelectionPopover.NOTE) {
            Row r = row != null ? row : create(lastStyle(), null, false);
            dismiss();
            if (r != null) editNote(r);
        } else if (a == SelectionPopover.DELETE && row != null) { dismiss(); confirmDelete(row); }
    }

    private Row create(int style, String noteText) { return create(style, noteText, true); }

    private Row create(int style, String noteText, boolean close) {
        if (pc == null || annots == null) return null;
        int tt = to;
        while (tt > from && pc.isSpace(tt)) tt--;
        String q = pc.slice(from, tt);
        String prefix = pc.text.substring(Math.max(0, from - Match.CONTEXT), from);
        String suffix = pc.text.substring(Math.min(pc.length(), tt + 1), Math.min(pc.length(), tt + 1 + Match.CONTEXT));
        if (q.length() == 0) return null;
        Row r = annots.addHighlight(q, prefix, suffix, unit, reader.position(), host.chapter(), reader.fraction(), style, noteText);
        setLastStyle(style);
        Rect region = regionOf(pc.rects(from, tt), view.getWidth());
        if (close) { dismiss(); refresh(region); }
        else refresh(region);
        return r;
    }

    private void copy(String text) {
        try {
            ((ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Quire", text));
            overlays.toast("Copied");
        } catch (Throwable t) { Log.w(TAG, "copy failed: " + t); }
    }

    public void copyRow(Row r) { copy(r.text); }

    // ---- note editor ---------------------------------------------------------------------------------------------

    public void editNote(final Row r) {
        if (note != null) return;
        host.hideChrome();
        final NoteEditor ed = new NoteEditor(act, r.text, r.note, new NoteEditor.Callback() {
            @Override public void save(String text) {
                annots.setNote(r, text);
                close(note);
                refresh(regionOf(markRects(r), view.getWidth()));
            }
            @Override public void cancel(boolean changed) { noteCancel(); }
        });
        note = ed;
        overlays.push(ed, Gravity.TOP | Gravity.LEFT, 0, 0, Overlays.MATCH, Ink.px(NoteEditor.HEIGHT), false, new Runnable() {
            @Override public void run() { note = null; host.hideIme(); }
        });
        ed.input.requestFocus();
        ed.input.postDelayed(new Runnable() { @Override public void run() {
            ((android.view.inputmethod.InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(ed.input, 0);
        } }, 150);
    }

    private void close(NoteEditor ed) { if (ed != null) overlays.pop(ed, false); }

    /** BACK while the editor is up: same as Cancel. Returns true if handled. */
    public boolean back() {
        if (note != null && !discardOpen()) { noteCancel(); return true; }
        return dismiss();
    }

    private void noteCancel() {
        if (!note.changed()) { close(note); return; }
        discard = new KitDialog(act, "Discard this note?").setMessage("Your changes to this note will be lost.")
                .secondary("Keep editing", null)
                .primary("Discard", new Runnable() { @Override public void run() { close(note); } });
        discard.show(overlays);
    }

    // ---- delete ----------------------------------------------------------------------------------------------------

    public void confirmDelete(final Row r) {
        String q = r.text.length() > 120 ? r.text.substring(0, 117) + "…" : r.text;
        new KitDialog(act, r.isBookmark() ? "Delete bookmark?" : "Delete highlight?")
                .setMessage(r.isBookmark() ? "This bookmark will be removed." : "“" + q + "”" + (r.hasNote() ? "\nThe note is deleted with it." : ""))
                .secondary("Cancel", null)
                .primary("Delete", new Runnable() { @Override public void run() { delete(r); } })
                .show(overlays);
    }

    public void delete(Row r) {
        Rect region = regionOf(markRects(r), view.getWidth());
        annots.remove(r);
        refresh(region);
    }

    public void setStyle(Row r, int style) {
        Rect region = regionOf(markRects(r), view.getWidth());
        annots.setStyle(r, style);
        refresh(region);
    }

    // ---- bookmarks ------------------------------------------------------------------------------------------------

    public void toggleBookmark() {
        if (annots == null || reader == null || !reader.isOpen() || bookmarkBusy) return;
        PageMarks pm = view.marks();
        bookmarkBusy = true;
        final Rect corner = new Rect(view.getWidth() - 60, 0, view.getWidth(), 60);
        if (pm != null && pm.bookmark != null) { annots.remove(pm.bookmark); refresh(corner); return; }
        final String pos = reader.position();
        final float fr = reader.fraction();
        final String chapter = host.chapter();
        reader.onWorkerPage(new Reader.PageTask() { @Override public void run(Doc d, Location loc, int strip, FixedStyle fs) {
            final String label = firstWords(d.chars(loc, strip, fs).text);
            final int u = d.unitOf(loc);
            view.post(new Runnable() { @Override public void run() { annots.addBookmark(label, u, pos == null ? "" : pos, chapter, fr); refresh(corner); } });
        } });
    }

    private static String firstWords(String t) {
        t = t.trim();
        if (t.length() <= 60) return t;
        int i = t.lastIndexOf(' ', 60);
        return t.substring(0, i > 20 ? i : 60);
    }

    // ---- export ---------------------------------------------------------------------------------------------------

    public void export() {
        final long id = annots == null ? -1 : annots.bookId;
        if (id <= 0) return;
        Bg.post(new Runnable() { @Override public void run() {
            String msg;
            try {
                String p = AnnotExport.exportBook(QuireApp.get(), id);
                msg = p == null ? "No highlights to export yet" : "Saved to " + p;
            } catch (Throwable t) { Log.w(TAG, "export failed", t); msg = "Export failed"; }
            final String m = msg;
            view.post(new Runnable() { @Override public void run() { overlays.toast(m); } });
        } });
    }
}
