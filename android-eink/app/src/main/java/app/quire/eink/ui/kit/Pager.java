package app.quire.eink.ui.kit;

import android.content.Context;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;

import app.quire.eink.QuireApp;
import app.quire.eink.core.Settings;
import app.quire.eink.eink.Keys;

/**
 * Paged container: N items per page in a grid (cols x rows) or a list (cols = 1). Slot views are created once and
 * re-bound on every page turn, so turning a page allocates nothing. Page keys: see {@link #onKey}.
 *
 * Geometry is in design px: {@code setGrid(cols, rows, pitchX, pitchY, slotW, slotH)}; slots start at the Pager's
 * padding. slotW = -1 means "the Pager's width minus padding" (list rows).
 */
public class Pager extends ViewGroup {
    public interface Binder {
        /** Make an empty slot view once. */
        View create(Context c);
        /** Fill the slot with item index (0-based over all items). */
        void bind(View slot, int index);
    }

    private final ArrayList<View> slots = new ArrayList<>();
    private Binder binder;
    private PagerFooter footer;
    private Runnable onPage;
    private int cols = 1, rows = 1, pitchX, pitchY, slotW = -1, slotH;
    private int count, page, turns;
    /** FULL refresh every Nth turn (DESIGN 3: 5 for library and lists); 0 = never. */
    public int fullEvery = 5;

    public Pager(Context c) { super(c); setBackgroundDrawable(null); setWillNotDraw(true); }

    public Pager setBinder(Binder b) { binder = b; return this; }
    public Pager setFooter(PagerFooter f) { footer = f; f.bind(this); f.set(page, pageCount()); return this; }
    /** Called after every page change (also for setPage/setCount). */
    public Pager setOnPage(Runnable r) { onPage = r; return this; }

    public Pager setGrid(int cols, int rows, int pitchX, int pitchY, int slotW, int slotH) {
        this.cols = cols; this.rows = rows;
        this.pitchX = Ink.px(pitchX); this.pitchY = Ink.px(pitchY);
        this.slotW = slotW < 0 ? -1 : Ink.px(slotW); this.slotH = Ink.px(slotH);
        page = Math.min(page, pageCount() - 1);
        bindAll();
        requestLayout();
        return this;
    }

    public Pager setCount(int n) {
        count = n;
        page = Math.max(0, Math.min(page, pageCount() - 1));
        bindAll();
        return this;
    }

    public int page() { return page; }
    public int perPage() { return cols * rows; }
    public int pageCount() { return Math.max(1, (count + perPage() - 1) / perPage()); }
    public int count() { return count; }
    /** Slot view for a visible position on this page (0..perPage-1), for covers arriving later. */
    public View slotAt(int pos) { return pos < slots.size() ? slots.get(pos) : null; }

    public boolean next() { return setPage(page + 1, true); }
    public boolean prev() { return setPage(page - 1, true); }

    /** Go to a page; refreshes PARTIAL, or FULL on every fullEvery-th turn. Returns false when out of range / unchanged. */
    public boolean setPage(int p, boolean refresh) {
        if (p < 0 || p >= pageCount() || p == page) return false;
        page = p;
        bindAll();
        if (refresh) {
            boolean full = fullEvery > 0 && ++turns >= fullEvery;
            if (full) turns = 0;
            Ink.refresh(this, full ? Ink.FULL : Ink.PARTIAL);
        }
        return true;
    }

    /** Page keys (respecting the swap and volume-key settings). Returns true if the key is a page key (turned or at the end). */
    public boolean onKey(int keyCode, KeyEvent e) {
        int d = Keys.pageDelta(keyCode);
        if (d == 0) return false;
        Settings s = QuireApp.get() != null ? QuireApp.get().settings : null;
        if (s != null) {
            if ((keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) && !s.volumeKeysTurnPages()) return false;
            if (s.swapPageKeys()) d = -d;
        }
        if (e == null || e.getRepeatCount() == 0) { if (d > 0) next(); else prev(); }
        return true;
    }

    private void bindAll() {
        int per = perPage();
        while (slots.size() < per) {
            View v = binder == null ? null : binder.create(getContext());
            if (v == null) break;
            slots.add(v);
            addView(v);
        }
        for (int i = 0; i < slots.size(); i++) {
            View v = slots.get(i);
            int idx = page * per + i;
            if (i < per && idx < count) {
                if (v.getVisibility() != VISIBLE) v.setVisibility(VISIBLE);
                binder.bind(v, idx);
            } else if (v.getVisibility() != GONE) v.setVisibility(GONE);
        }
        if (footer != null) footer.set(page, pageCount());
        if (onPage != null) onPage.run();
    }

    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws), h = MeasureSpec.getMode(hs) == MeasureSpec.UNSPECIFIED ? rows * pitchY + getPaddingTop() + getPaddingBottom() : MeasureSpec.getSize(hs);
        int sw = slotW < 0 ? w - getPaddingLeft() - getPaddingRight() : slotW;
        for (int i = 0; i < slots.size(); i++) {
            View v = slots.get(i);
            if (v.getVisibility() != GONE) v.measure(MeasureSpec.makeMeasureSpec(sw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(slotH, MeasureSpec.EXACTLY));
        }
        setMeasuredDimension(w, h);
    }

    @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
        for (int i = 0; i < slots.size(); i++) {
            View v = slots.get(i);
            if (v.getVisibility() == GONE) continue;
            int x = getPaddingLeft() + (i % cols) * pitchX, y = getPaddingTop() + (i / cols) * pitchY;
            v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
        }
    }
}
