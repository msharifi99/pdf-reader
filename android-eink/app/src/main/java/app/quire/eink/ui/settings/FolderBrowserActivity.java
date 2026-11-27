package app.quire.eink.ui.settings;

import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.os.Environment;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import app.quire.eink.R;
import app.quire.eink.core.Names;
import app.quire.eink.core.Scanner;
import app.quire.eink.ui.common.Txt;
import app.quire.eink.ui.kit.Button;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.KitActivity;
import app.quire.eink.ui.kit.ListRow;
import app.quire.eink.ui.kit.Pager;
import app.quire.eink.ui.kit.PagerFooter;
import app.quire.eink.ui.kit.TopBar;

/**
 * Folder browser (DESIGN 4.12), used by Book folders and by Locate file.
 * Extras: mode = "folder" (default; "Use this folder" returns it) or "file" (supported book files; tapping one returns it),
 * start = the folder to open (default /sdcard). Result: RESULT_OK with extra "path". BACK goes up a folder, then cancels.
 */
public class FolderBrowserActivity extends KitActivity {
    private static final class Entry {
        final File f; final boolean up;
        Entry(File f, boolean up) { this.f = f; this.up = up; }
    }

    private boolean fileMode;
    private File top, cur;
    private final List<Entry> entries = new ArrayList<>();
    private Pager pager;
    private TopBar bar;
    private PathLine pathLine;
    private FrameLayout root;

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        fileMode = "file".equals(getIntent().getStringExtra("mode"));
        top = Environment.getExternalStorageDirectory();
        String start = getIntent().getStringExtra("start");
        cur = start != null && new File(start).isDirectory() ? new File(start) : top;

        root = new FrameLayout(this);
        root.setBackgroundColor(Ink.PAPER);
        int rows = fileMode ? 11 : 10;
        pager = new Pager(this);
        pager.fullEvery = 5;
        pager.setBinder(new Pager.Binder() {
            @Override public View create(Context c) {
                final ListRow r = new ListRow(c, "");
                r.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { pick((Entry) r.getTag()); }
                });
                return r;
            }
            @Override public void bind(View slot, int i) {
                ListRow r = (ListRow) slot;
                Entry e = entries.get(i);
                r.setTag(e);
                boolean dir = e.up || e.f.isDirectory();
                r.setIcon(dir ? R.drawable.ic_folder : R.drawable.ic_book).setTitle(e.up ? ".. Up" : e.f.getName()).setChevron(dir && !e.up);
            }
        });
        pager.setGrid(1, rows, 0, 72, -1, 72);
        pager.setPadding(0, Ink.px(132), 0, 0);
        root.addView(pager, new FrameLayout.LayoutParams(-1, -1));
        keyPager = pager;

        PagerFooter ft = new PagerFooter(this);
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(-1, Ink.px(Ink.FOOTER_H), Gravity.BOTTOM);
        if (!fileMode) fp.bottomMargin = Ink.px(76);
        root.addView(ft, fp);
        pager.setFooter(ft);

        bar = new TopBar(this, "");
        bar.setNav(R.drawable.ic_back, new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });
        root.addView(bar, new FrameLayout.LayoutParams(-1, Ink.px(Ink.BAR_H)));
        pathLine = new PathLine(this);
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(-1, Ink.px(32));
        pp.topMargin = Ink.px(98);
        root.addView(pathLine, pp);

        if (!fileMode) {
            FrameLayout bottom = new FrameLayout(this) {
                @Override protected void onDraw(Canvas c) { Ink.rect(c, 0, 0, getWidth(), Ink.px(1), Ink.INK); }
            };
            bottom.setWillNotDraw(false);
            Button use = Button.primary(this, "Use this folder", new View.OnClickListener() {
                @Override public void onClick(View v) { done(cur); }
            });
            bottom.addView(use, new FrameLayout.LayoutParams(Ink.px(694), Ink.px(Ink.BUTTON_H), Gravity.CENTER));
            root.addView(bottom, new FrameLayout.LayoutParams(-1, Ink.px(76), Gravity.BOTTOM));
        }
        setContentView(root);
        load(cur, false);
    }

    private void load(File dir, boolean refresh) {
        cur = dir;
        entries.clear();
        if (!dir.equals(top) && dir.getParentFile() != null) entries.add(new Entry(dir.getParentFile(), true));
        File[] fs = dir.listFiles();
        List<Entry> dirs = new ArrayList<>(), files = new ArrayList<>();
        if (fs != null) for (File f : fs) {
            if (f.getName().startsWith(".")) continue;
            if (f.isDirectory()) dirs.add(new Entry(f, false));
            else if (fileMode && Scanner.FORMATS.contains(Names.extension(f.getName()))) files.add(new Entry(f, false));
        }
        Comparator<Entry> byName = new Comparator<Entry>() {
            @Override public int compare(Entry a, Entry b) { return a.f.getName().compareToIgnoreCase(b.f.getName()); }
        };
        Collections.sort(dirs, byName);
        Collections.sort(files, byName);
        entries.addAll(dirs);
        entries.addAll(files);
        pager.setCount(entries.size());
        pager.setPage(0, false);
        bar.setTitle(dir.equals(top) ? "Storage" : dir.getName());
        pathLine.set(dir.getPath());
        if (refresh) Ink.refresh(root, Ink.PARTIAL);
    }

    private void pick(Entry e) {
        if (e.up || e.f.isDirectory()) load(e.f, true);
        else done(e.f);
    }

    private void done(File f) {
        setResult(RESULT_OK, new Intent().putExtra("path", f.getPath()));
        finish();
    }

    @Override protected boolean onBack() {
        if (cur.equals(top) || cur.getParentFile() == null) return false;
        load(cur.getParentFile(), true);
        return true;
    }

    /** The full path in meta ink-2 under the bar (middle-ellipsized). */
    private static final class PathLine extends View {
        private String path = "", shown = "";
        private final Paint p;
        PathLine(Context c) { super(c); p = Ink.paint(c, Ink.T_META); }
        void set(String s) { path = s.startsWith("/mnt/sdcard") ? s.substring(4) : s; shown = null; invalidate(); }   // shown as /sdcard/... (same folder)
        @Override protected void onDraw(Canvas c) {
            if (shown == null) shown = Txt.middle(path, p, getWidth() - 2 * Ink.px(Ink.GUTTER));
            c.drawText(shown, Ink.px(Ink.GUTTER), Ink.baseline(p, getHeight() / 2f), p);
        }
    }
}
