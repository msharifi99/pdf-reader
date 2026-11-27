package app.quire.eink.ui.reader;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.view.ViewGroup;

import app.quire.eink.R;
import app.quire.eink.ui.kit.IconButton;
import app.quire.eink.ui.kit.Ink;

/** Reader chrome, top bar (DESIGN 4.6): back, title + chapter, contents, search, light, Aa/fit, bookmark, more. 96 px, 1 px ink rule. */
public final class TopChrome extends ViewGroup {
    public interface Actions {
        void back();
        void contents();
        void search();
        void typography();
        void light();
        void bookmark();
        void more(View anchor);
    }

    private final IconButton back, contents, search, light, type, bookmark, more;
    private final Paint pTitle, pSub;
    private String title = "", chapter, shownTitle, shownSub;

    public TopChrome(Context c, boolean fixedLayout, final Actions a) {
        super(c);
        setWillNotDraw(false);
        setBackgroundDrawable(null);
        pTitle = Ink.paint(c, Ink.T_TITLE);
        pTitle.setTextSize(Ink.pxf(22));
        pSub = Ink.paint(c, Ink.T_SUBTITLE);
        back = add(R.drawable.ic_back, new View.OnClickListener() { @Override public void onClick(View v) { a.back(); } });
        contents = add(R.drawable.ic_contents, new View.OnClickListener() { @Override public void onClick(View v) { a.contents(); } });
        search = add(R.drawable.ic_search, new View.OnClickListener() { @Override public void onClick(View v) { a.search(); } });
        light = add(R.drawable.ic_light, new View.OnClickListener() { @Override public void onClick(View v) { a.light(); } });
        type = add(fixedLayout ? R.drawable.ic_fit : R.drawable.ic_type, new View.OnClickListener() { @Override public void onClick(View v) { a.typography(); } });
        bookmark = add(R.drawable.ic_bookmark, new View.OnClickListener() { @Override public void onClick(View v) { a.bookmark(); } });
        more = add(R.drawable.ic_more, new View.OnClickListener() { @Override public void onClick(View v) { a.more(more); } });
    }

    private IconButton add(int res, View.OnClickListener l) {
        IconButton b = new IconButton(getContext(), res, l);
        addView(b);
        return b;
    }

    public void setTexts(String title, String chapter) {
        this.title = title == null ? "" : title;
        this.chapter = chapter;
        shownTitle = null;
        invalidate();
    }

    /** E6: bookmark state of the current page (filled icon). */
    public void setBookmarked(boolean on) { bookmark.setIcon(on ? R.drawable.ic_bookmark_on : R.drawable.ic_bookmark); }

    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws), box = MeasureSpec.makeMeasureSpec(Ink.px(Ink.ICON_BOX), MeasureSpec.EXACTLY);
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).measure(box, box);
        setMeasuredDimension(w, Ink.px(Ink.BAR_H));
        shownTitle = null;
    }

    @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
        int box = Ink.px(Ink.ICON_BOX), y = (getHeight() - box) / 2, x = Ink.px(14);
        back.layout(x, y, x + box, y + box);
        View[] right = {contents, search, light, type, bookmark, more};
        int rx = getWidth() - Ink.px(14) - right.length * box;
        for (View v : right) { v.layout(rx, y, rx + box, y + box); rx += box; }
    }

    @Override protected void onDraw(Canvas c) {
        Ink.rect(c, 0, 0, getWidth(), getHeight(), Ink.PAPER);
        if (shownTitle == null) {
            float max = Ink.px(758 - 14 - 6 * Ink.ICON_BOX - 8 - 92);   // up to the six right-hand icons
            shownTitle = Ink.ellipsize(title, pTitle, max);
            shownSub = chapter == null ? null : Ink.ellipsize(chapter, pSub, max);
        }
        float x = Ink.px(92);
        if (shownSub == null) c.drawText(shownTitle, x, Ink.baseline(pTitle, getHeight() / 2f), pTitle);
        else {
            c.drawText(shownTitle, x, Ink.baseline(pTitle, Ink.pxf(36)), pTitle);
            c.drawText(shownSub, x, Ink.baseline(pSub, Ink.pxf(62)), pSub);
        }
        Ink.rect(c, 0, getHeight() - Ink.px(1), getWidth(), getHeight(), Ink.INK);
    }
}
