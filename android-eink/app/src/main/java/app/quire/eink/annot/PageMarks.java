package app.quire.eink.annot;

import java.util.ArrayList;
import java.util.List;

import app.quire.eink.core.Annotations;
import app.quire.eink.engine.PageChars;

/** What is drawn over one page: the highlights placed on it (screen px), whether the page is bookmarked, and the page's characters. */
public final class PageMarks {
    public static final class Mark {
        public final Annotations.Row row;
        /** Per line: left, top, right, bottom, baseline (flat). */
        public final float[] rects;
        /** x of the margin bar (style 3). */
        public final float barX;
        /** The note dot is drawn on this part (not on the first half of a highlight that crosses a page break). */
        public final boolean noteDot;
        public Mark(Annotations.Row row, float[] rects, float barX, boolean noteDot) { this.row = row; this.rects = rects; this.barX = barX; this.noteDot = noteDot; }
        public int lines() { return rects.length / 5; }
    }

    public final List<Mark> marks = new ArrayList<>();
    public boolean bookmarked;
    /** The bookmark row of this page, when bookmarked. */
    public Annotations.Row bookmark;
    public PageChars chars = PageChars.EMPTY;
}
