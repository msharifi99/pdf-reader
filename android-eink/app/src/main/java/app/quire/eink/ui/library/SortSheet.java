package app.quire.eink.ui.library;

import android.view.View;

import app.quire.eink.core.LibQuery;
import app.quire.eink.core.Settings;
import app.quire.eink.ui.common.Column;
import app.quire.eink.ui.common.Rows;
import app.quire.eink.ui.kit.BottomSheet;
import app.quire.eink.ui.kit.Button;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.Label;
import app.quire.eink.ui.kit.ListRow;

/** Sort & filter sheet (DESIGN 4.4). Choices apply when the sheet closes. */
final class SortSheet {
    private SortSheet() {}

    private static final String[] SORTS = {"Recently read", "Recently added", "Title", "Author", "Progress"};
    private static final int[] ORDER = {LibQuery.SORT_RECENT, LibQuery.SORT_ADDED, LibQuery.SORT_TITLE, LibQuery.SORT_AUTHOR, LibQuery.SORT_PROGRESS};
    private static final String[] SHOW = {"All", "Unread", "Reading", "Finished"};
    private static final String[] FORMATS = {"All", "EPUB", "PDF", "Comics", "Other"};

    static void show(final LibraryActivity a) {
        final Settings st = a.settingsRef();
        final int[] v = {st.sort(), st.filter(), st.formatFilter(), st.libOnDevice() ? 1 : 0};
        final int[] orig = v.clone();
        final BottomSheet sh = new BottomSheet(a, "Sort & filter");
        sh.addClose();
        Column col = new Column(a);
        col.add(new Label(a, "Sort", Ink.T_BADGE), 8, 32, -2);
        final ListRow[] rows = new ListRow[SORTS.length];
        for (int i = 0; i < rows.length; i++) {
            final int idx = i;
            rows[i] = new ListRow(a, SORTS[i]).setRowHeight(64);
            rows[i].setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View x) { v[0] = ORDER[idx]; paint(rows, v[0]); Ink.refresh(sh, Ink.PARTIAL); }
            });
            col.add(rows[i], i == 0 ? 4 : 0);
        }
        paint(rows, v[0]);
        col.add(new Label(a, "Show", Ink.T_BADGE), 24, 32, -2);   // DESIGN 2.7: a group label sits 24 px under the previous group
        final Rows.Chips show = new Rows.Chips(a, SHOW, v[1], new Rows.Chips.OnPick() { @Override public void onPick(int i) { v[1] = i; } });
        col.add(show, 0);
        col.add(new Label(a, "Format", Ink.T_BADGE), 20, 32, -2);
        final Rows.Chips fmt = new Rows.Chips(a, FORMATS, v[2], new Rows.Chips.OnPick() { @Override public void onPick(int i) { v[2] = i; } });
        col.add(fmt, 0);
        final boolean paired = app.quire.eink.QuireApp.get().sync.status().paired();
        final Rows.Chips where = paired ? new Rows.Chips(a, new String[]{"All", "On this Device"}, v[3], new Rows.Chips.OnPick() { @Override public void onPick(int i) { v[3] = i; } }) : null;
        if (where != null) {   // Quire Sync (PRD story 12)
            col.add(new Label(a, "Books", Ink.T_BADGE), 20, 32, -2);
            col.add(where, 0);
        }
        Rows.Buttons bb = new Rows.Buttons(a);
        bb.addView(Button.secondary(a, "Reset", new View.OnClickListener() {
            @Override public void onClick(View x) {
                v[0] = LibQuery.SORT_RECENT; v[1] = LibQuery.FILTER_ALL; v[2] = LibQuery.FMT_ALL; v[3] = 0;
                paint(rows, v[0]); show.select(v[1]); fmt.select(v[2]);
                if (where != null) where.select(0);
                Ink.refresh(sh, Ink.PARTIAL);
            }
        }));
        bb.addView(Button.primary(a, "Done", new View.OnClickListener() { @Override public void onClick(View x) { sh.close(); } }));
        col.add(bb, 0);
        sh.setContent(col);
        sh.setOnClose(new Runnable() {
            @Override public void run() {
                if (v[0] == orig[0] && v[1] == orig[1] && v[2] == orig[2] && v[3] == orig[3]) return;
                st.setSort(v[0]); st.setFilter(v[1]); st.setFormatFilter(v[2]); st.setLibOnDevice(v[3] == 1);
                a.reload(true, true);
            }
        });
        sh.show(a.overlays);
    }

    private static void paint(ListRow[] rows, int sel) {
        for (int i = 0; i < rows.length; i++) rows[i].setCurrent(ORDER[i] == sel).setCheck(ORDER[i] == sel);
    }
}
