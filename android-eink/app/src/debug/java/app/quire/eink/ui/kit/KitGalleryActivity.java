package app.quire.eink.ui.kit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.widget.FrameLayout;

import java.util.ArrayList;

import app.quire.eink.R;

/**
 * DEBUG gallery of every kit component, paged with the hardware page keys.
 *   adb shell am start -n app.quire.eink/.ui.kit.KitGalleryActivity [--es mode grid|list] [--es open sheet|dialog|popover|toast|input]
 */
public class KitGalleryActivity extends KitActivity {
    private static final String TAG = "KitGallery";
    private static final int[] ALL_ICONS = {
            R.drawable.ic_back, R.drawable.ic_close, R.drawable.ic_more, R.drawable.ic_search, R.drawable.ic_settings, R.drawable.ic_contents,
            R.drawable.ic_bookmark, R.drawable.ic_bookmark_on, R.drawable.ic_type, R.drawable.ic_grid, R.drawable.ic_list, R.drawable.ic_sort,
            R.drawable.ic_filter, R.drawable.ic_chev_left, R.drawable.ic_chev_right, R.drawable.ic_chev_down, R.drawable.ic_check, R.drawable.ic_plus,
            R.drawable.ic_minus, R.drawable.ic_folder, R.drawable.ic_goto, R.drawable.ic_highlight, R.drawable.ic_note, R.drawable.ic_copy,
            R.drawable.ic_trash, R.drawable.ic_export, R.drawable.ic_collection, R.drawable.ic_prev_chapter, R.drawable.ic_next_chapter, R.drawable.ic_refresh,
            R.drawable.ic_fit, R.drawable.ic_contrast, R.drawable.ic_crop, R.drawable.ic_info, R.drawable.ic_edit, R.drawable.ic_book,
            R.drawable.ic_rotate, R.drawable.ic_battery};

    private final ArrayList<View> pages = new ArrayList<>();
    private TextInput input;
    private long t0;

    /** Absolute layout in design px: add(view, x, y, w, h); w/h -1 = wrap. */
    static final class Page extends ViewGroup {
        Page(Context c) { super(c); setWillNotDraw(true); }
        <T extends View> T add(T v, int x, int y, int w, int h) { v.setTag(new int[]{x, y, w, h}); addView(v); return v; }
        @Override protected void onMeasure(int ws, int hs) {
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                int[] g = (int[]) v.getTag();
                v.measure(g[2] >= 0 ? MeasureSpec.makeMeasureSpec(Ink.px(g[2]), MeasureSpec.EXACTLY) : MeasureSpec.makeMeasureSpec(Ink.screenW(), MeasureSpec.AT_MOST),
                        g[3] >= 0 ? MeasureSpec.makeMeasureSpec(Ink.px(g[3]), MeasureSpec.EXACTLY) : MeasureSpec.makeMeasureSpec(Ink.screenH(), MeasureSpec.AT_MOST));
            }
            ViewGroup.LayoutParams lp = getLayoutParams();
            int h = MeasureSpec.getSize(hs);
            setMeasuredDimension(MeasureSpec.getSize(ws), lp != null && lp.height > 0 ? Math.min(lp.height, h) : h);
        }
        @Override protected void onLayout(boolean c, int l, int t, int r, int b) {
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                int[] g = (int[]) v.getTag();
                int x = Ink.px(g[0]), y = Ink.px(g[1]);
                v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
            }
        }
    }

    private final class Say implements View.OnClickListener, Runnable {
        final String what;
        Say(String w) { what = w; }
        @Override public void onClick(View v) { run(); }
        @Override public void run() {
            long lat = SystemClock.uptimeMillis() - Press.upAt;
            Log.i(TAG, "tap->action " + lat + " ms: " + what);
            overlays.toast(what + " (" + lat + " ms)");
        }
    }

    private Say say(String what) { return new Say(what); }

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        t0 = SystemClock.elapsedRealtime();
        Press.trace = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
        String mode = getIntent().getStringExtra("mode");
        TextInput.hideSystemCursor = !getIntent().getBooleanExtra("nativecursor", false);
        final FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ink.PAPER);
        final Pager pager = new Pager(this);
        PagerFooter footer = new PagerFooter(this);
        root.addView(pager, new FrameLayout.LayoutParams(-1, Ink.px(964)));
        root.addView(footer, new FrameLayout.LayoutParams(-1, Ink.px(Ink.FOOTER_H), android.view.Gravity.BOTTOM));
        pager.setFooter(footer);
        keyPager = pager;
        if ("grid".equals(mode) || "list".equals(mode)) {
            final boolean grid = "grid".equals(mode);
            pager.setBinder(new Pager.Binder() {
                @Override public View create(Context c) { return new Tile(c, grid); }
                @Override public void bind(View v, int i) { ((Tile) v).n = i + 1; v.invalidate(); }
            });
            if (grid) pager.setGrid(4, 3, 183, 272, 183, 260); else pager.setGrid(1, 8, 0, 108, -1, 108);
            pager.setPadding(Ink.px(32), Ink.px(40), 0, 0);
            pager.setCount(37);
        } else {
            pages.add(settingsPage());
            pages.add(controlsPage());
            pages.add(iconsPage());
            pages.add(overlaysPage());
            pages.add(contentsPage());
            pager.setBinder(new Pager.Binder() {
                @Override public View create(Context c) { return new FrameLayout(c); }
                @Override public void bind(View slot, int i) {
                    FrameLayout f = (FrameLayout) slot;
                    f.removeAllViews();
                    f.addView(pages.get(i), new FrameLayout.LayoutParams(-1, -1));
                }
            });
            pager.setGrid(1, 1, 0, 964, -1, 964);
            pager.setCount(pages.size());
        }
        setContentView(root);
        getWindow().getDecorView().getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                getWindow().getDecorView().getViewTreeObserver().removeOnPreDrawListener(this);
                Log.i(TAG, "onCreate->first draw " + (SystemClock.elapsedRealtime() - t0) + " ms");
                return true;
            }
        });
        final String open = getIntent().getStringExtra("open");
        if (open != null) root.post(new Runnable() { @Override public void run() { openDemo(open, root); } });
        final String press = getIntent().getStringExtra("press");   // "x,y[,dx,dy]": hold a finger there for 4 s (screenshots)
        if (press != null) root.postDelayed(new Runnable() { @Override public void run() {
            String[] a = press.split(",");
            float x = Float.parseFloat(a[0]), y = Float.parseFloat(a[1]);
            long t = SystemClock.uptimeMillis();
            final View d = getWindow().getDecorView();
            d.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, x, y, 0));
            if (a.length > 3) d.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t + 50, android.view.MotionEvent.ACTION_MOVE, x + Float.parseFloat(a[2]), y + Float.parseFloat(a[3]), 0));
            final float ux = a.length > 3 ? x + Float.parseFloat(a[2]) : x, uy = a.length > 3 ? y + Float.parseFloat(a[3]) : y;
            d.postDelayed(new Runnable() { @Override public void run() {
                long u = SystemClock.uptimeMillis();
                d.dispatchTouchEvent(android.view.MotionEvent.obtain(u, u, android.view.MotionEvent.ACTION_UP, ux, uy, 0));
            } }, 4000);
        } }, 600);
        int p = getIntent().getIntExtra("page", 0);
        if (p > 0) pager.setPage(p, false);
    }

    private void openDemo(String what, View anchor) {
        if ("sheet".equals(what)) typographySheet().show(overlays);
        else if ("dialog".equals(what)) deleteDialog().show(overlays);
        else if ("popover".equals(what)) popover().showBelow(overlays, anchor);
        else if ("toast".equals(what)) overlays.toast("Highlights exported");
        else if ("input".equals(what) && input != null) {
            input.requestFocus();
            final android.os.Handler h = new android.os.Handler();
            final int[] n = {0};
            h.post(new Runnable() { @Override public void run() {
                Log.i(TAG, "input draws t=" + n[0] + "s: " + input.draws);
                if (++n[0] <= 6) h.postDelayed(this, 1000);
            } });
        }
    }

    // ---- demo tile for Pager ----
    private static final class Tile extends View {
        int n; final Paint p; final boolean grid;
        Tile(Context c, boolean grid) { super(c); this.grid = grid; p = Ink.paint(c, Ink.T_BODY_MED); }
        @Override protected void onDraw(Canvas c) {
            if (grid) { Ink.box(c, 0, 0, Ink.px(144), Ink.px(208), Ink.px(4), 1, Ink.INK, Ink.TINT); c.drawText("Book " + n, 0, Ink.px(238), p); }
            else { Ink.box(c, 0, Ink.px(12), Ink.px(56), Ink.px(96), Ink.px(4), 1, Ink.INK, Ink.TINT); c.drawText("Row " + n, Ink.px(76), Ink.px(60), p); }
        }
    }

    // ---- page 1: settings (mockup settings.png) ----
    private View settingsPage() {
        Page p = new Page(this);
        TopBar bar = p.add(new TopBar(this, "Settings"), 0, 0, 758, 96);
        bar.setNav(R.drawable.ic_back, say("Back"));
        p.add(new Label(this, "Reading", Ink.T_BADGE), 32, 109, -1, 24);
        final int[] every = {6};
        final Stepper[] ref = new Stepper[1];
        ref[0] = new Stepper(this, "6 pages", new Stepper.OnStep() {
            @Override public void onStep(int d) {
                every[0] = Math.max(1, Math.min(20, every[0] + d));
                ref[0].setValue(every[0] + " pages");
                ref[0].setLimits(every[0] > 1, every[0] < 20);
            }
        });
        final Stepper st = ref[0];
        p.add(new ListRow(this, "Full refresh every").setSubtitle("Clears ghosting. Lower is cleaner, slower.").setTrailing(sized(st, 216, 56)), 0, 137, 758, 80);
        p.add(new ListRow(this, "Tap zones").setSubtitle("Left third goes back, the rest forward").setChevron(true), 0, 217, 758, 80).setOnClickListener(say("Tap zones"));
        p.add(new ListRow(this, "Swap page-turn keys").setSubtitle("Top key goes forward").setSwitch(false, null), 0, 297, 758, 80);
        p.add(new ListRow(this, "Volume keys turn pages").setSwitch(true, null), 0, 381, 758, 72);
        p.add(new ListRow(this, "Status line").setSubtitle("Chapter · page · time").setChevron(true), 0, 457, 758, 80).setOnClickListener(say("Status line"));
        p.add(new Label(this, "Library", Ink.T_BADGE), 32, 565, -1, 24);
        p.add(new ListRow(this, "Book folders").setSubtitle("/sdcard/Books · /sdcard/Download").setChevron(true), 0, 593, 758, 80).setOnClickListener(say("Folders"));
        p.add(new ListRow(this, "Rescan library").setSubtitle("214 books · scanned 2 min ago").setTrailing(Button.secondary(this, "Scan now", say("Scan now"))), 0, 673, 758, 80);
        p.add(new ListRow(this, "Show “Continue reading”").setSwitch(true, null), 0, 757, 758, 72);
        p.add(new Label(this, "Data", Ink.T_BADGE), 32, 861, -1, 24);
        p.add(new ListRow(this, "Export highlights & notes").setSubtitle("Markdown, to /sdcard/Quire/Highlights").setChevron(true), 0, 885, 758, 80).setOnClickListener(say("Export"));
        return p;
    }

    private static View sized(View v, int w, int h) { v.setLayoutParams(new ViewGroup.LayoutParams(Ink.px(w), Ink.px(h))); return v; }

    // ---- page 2: controls ----
    private View controlsPage() {
        Page p = new Page(this);
        TopBar bar = p.add(new TopBar(this, "Controls"), 0, 0, 758, 96).setRule(true);
        bar.setNav(R.drawable.ic_close, say("Close"));
        bar.addAction(R.drawable.ic_more, say("More"));
        bar.addAction(R.drawable.ic_search, say("Search"));
        p.add(new Label(this, "Buttons", Ink.T_BADGE), 32, 110, -1, 24);
        p.add(Button.primary(this, "Resume", say("Resume")), 32, 140, -1, 56);
        p.add(Button.secondary(this, "Choose folders", say("Choose folders")), 176, 140, -1, 56);
        Button off = Button.secondary(this, "Disabled", null); off.setEnabled(false);
        p.add(off, 408, 140, -1, 56);
        p.add(Button.text(this, "Cancel", say("Cancel")), 560, 136, -1, 64);
        p.add(new Label(this, "Chips and segments", Ink.T_BADGE), 32, 214, -1, 24);
        Chip sel = new Chip(this, "Recent", R.drawable.ic_sort, say("Chip"));
        p.add(sel, 32, 238, -1, 64);
        Chip c2 = new Chip(this, "Unread", say("Unread")); c2.setSelected(true);
        p.add(c2, 190, 238, -1, 64);
        p.add(new Chip(this, "Finished", say("Finished")), 300, 238, -1, 64);
        Chip c4 = new Chip(this, "EPUB", null); c4.setEnabled(false);
        p.add(c4, 430, 238, -1, 64);
        Segmented view = Segmented.icons(this, R.drawable.ic_grid, R.drawable.ic_list).setOnSelect(new Segmented.OnSelect() {
            @Override public void onSelect(int i) { Log.i(TAG, "view " + i); }
        });
        view.setSelectedIndex(0);
        p.add(view, 606, 244, 120, 44);
        Segmented seg = Segmented.text(this, "Keep", "Fonts", "All");
        seg.setSelectedIndex(0);
        p.add(seg, 32, 318, 400, 56);
        Segmented seg2 = Segmented.glyphs(this, lines(3, 8), lines(3, 11), lines(3, 15), lines(2, 22));
        seg2.setSelectedIndex(1);
        p.add(seg2, 32, 390, 400, 56);
        Segmented seg3 = Segmented.text(this, "Left", "Justified");
        seg3.setSelectedIndex(0);
        p.add(seg3, 460, 318, 266, 56);
        Stepper st = new Stepper(this, "28 px", null);
        p.add(st, 460, 390, 266, 56);
        p.add(new Label(this, "Switch, progress", Ink.T_BADGE), 32, 470, -1, 24);
        p.add(new InkSwitch(this, false, null), 32, 494, 64, 64);
        p.add(new InkSwitch(this, true, null), 112, 494, 64, 64);
        ProgressBar pb = p.add(new ProgressBar(this), 200, 522, 220, 4);
        pb.setProgress(0.42f);
        ProgressBar pb2 = p.add(new ProgressBar(this), 440, 522, 220, 4);
        pb2.setProgress(0.9f);
        p.add(new Label(this, "Text input", Ink.T_BADGE), 32, 580, -1, 24);
        input = p.add(new TextInput(this, "Search in book"), 32, 608, 694, 56);
        p.add(new TextInput(this, "Note", 3), 32, 680, 694, 130);
        p.add(new Label(this, "Icon buttons: normal, disabled", Ink.T_BADGE), 32, 830, -1, 24);
        p.add(new IconButton(this, R.drawable.ic_bookmark, say("Bookmark")), 28, 860, 68, 68);
        IconButton dis = new IconButton(this, R.drawable.ic_trash, null); dis.setEnabled(false);
        p.add(dis, 110, 860, 68, 68);
        p.add(new Label(this, "Pressing any control inverts it; try tapping.", Ink.T_META), 200, 876, -1, 32);
        return p;
    }

    private static Segmented.Glyph lines(final int n, final int gap) {
        return new Segmented.Glyph() {
            @Override public void draw(Canvas c, float cx, float cy, int color) {
                float w = Ink.px(32), g = Ink.pxf(gap), y0 = cy - g * (n - 1) / 2f;
                for (int i = 0; i < n; i++) {
                    float y = y0 + i * g;
                    Ink.rect(c, cx - w / 2, y - Ink.px(1), cx + (i == n - 1 && n > 2 ? 0 : w / 2), y + Ink.px(1), color);
                }
            }
        };
    }

    private static Segmented.Glyph letterA(final float size) {
        return new Segmented.Glyph() {
            Paint p;
            @Override public void draw(Canvas c, float cx, float cy, int color) {
                if (p == null) { p = new Paint(Paint.ANTI_ALIAS_FLAG); p.setTypeface(Ink.Typefaces.literata); p.setTextAlign(Paint.Align.CENTER); }
                p.setTextSize(Ink.pxf(size));
                p.setColor(color);
                c.drawText("A", cx, Ink.baseline(p, cy), p);
            }
        };
    }

    // ---- page 3: icons ----
    private View iconsPage() {
        Page p = new Page(this);
        p.add(new TopBar(this, "Icons"), 0, 0, 758, 96);
        p.add(new View(this) {
            @Override protected void onDraw(Canvas c) {
                int cols = 7, pitch = Ink.px(94), x0 = (Ink.screenW() - cols * pitch) / 2 + pitch / 2;
                for (int i = 0; i < ALL_ICONS.length; i++)
                    Icons.draw(c, getContext(), ALL_ICONS[i], x0 + (i % cols) * pitch, pitch / 2f + (i / cols) * pitch, Ink.INK);
                for (int i = 0; i < cols; i++) {   // inverted (pressed) and gray (disabled) samples
                    float cx = x0 + i * pitch, y = pitch / 2f + 6 * pitch;
                    Ink.rect(c, cx - Ink.px(34), y - Ink.px(34), cx + Ink.px(34), y + Ink.px(34), Ink.INK);
                    Icons.draw(c, getContext(), ALL_ICONS[i], cx, y, Ink.PAPER);
                    Icons.draw(c, getContext(), ALL_ICONS[i], cx, y + pitch, Ink.GRAY);
                }
            }
        }, 0, 96, 758, 868);
        return p;
    }

    // ---- page 4: overlays ----
    private View overlaysPage() {
        Page p = new Page(this);
        p.add(new TopBar(this, "Overlays").setRule(true), 0, 0, 758, 96);
        p.add(new Label(this, "Page text stays still under a sheet, dialog or popover.", Ink.T_LITERATA), 54, 130, 650, 80)
                .setMaxLines(6).setMaxWidth(650);
        p.add(Button.primary(this, "Typography sheet", new View.OnClickListener() {
            @Override public void onClick(View v) { typographySheet().show(overlays); }
        }), 32, 420, -1, 56);
        p.add(Button.secondary(this, "Dialog", new View.OnClickListener() {
            @Override public void onClick(View v) { deleteDialog().show(overlays); }
        }), 32, 500, -1, 56);
        final IconButton more = p.add(new IconButton(this, R.drawable.ic_more, null), 662, 14, 68, 68);
        more.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { popover().showBelow(overlays, more); }
        });
        p.add(Button.secondary(this, "Toast", new View.OnClickListener() {
            @Override public void onClick(View v) { overlays.toast("Highlights exported to /sdcard/Quire"); }
        }), 200, 500, -1, 56);
        p.add(Button.text(this, "Dialog with input", new View.OnClickListener() {
            @Override public void onClick(View v) { editDialog().show(overlays); }
        }), 32, 580, -1, 64);
        return p;
    }

    private BottomSheet typographySheet() {
        final BottomSheet sh = new BottomSheet(this, "Typography");
        Page c = new Page(this);
        row(c, "Size", Segmented.glyphs(this, letterA(15), new Segmented.Glyph() {
            Paint p;
            @Override public void draw(Canvas cv, float cx, float cy, int color) {
                if (p == null) { p = Ink.paint(KitGalleryActivity.this, Ink.T_META); p.setTextAlign(Paint.Align.CENTER); }
                p.setColor(color); cv.drawText("28 px", cx, Ink.baseline(p, cy), p);
            }
        }, letterA(26)).setWeights(1f, 1.4f, 1f), -1, -1, 24);
        row(c, "Line spacing", Segmented.glyphs(this, lines(4, 7), lines(3, 11), lines(3, 15), lines(2, 22)), 1, 1, 104);
        row(c, "Alignment", Segmented.text(this, "Left", "Justified"), 0, -1, 184);
        row(c, "Publisher styles", Segmented.text(this, "Keep", "Fonts", "All"), 0, -1, 264);
        c.add(new Spacer(this), 0, 344, 758, 24);
        c.setLayoutParams(new ViewGroup.LayoutParams(Ink.px(758), Ink.px(368)));
        sh.setContent(c);
        sh.addAction(R.drawable.ic_refresh, say("Reset"));
        sh.addTrailing(new InkSwitch(this, false, null));
        sh.addTrailing(new Label(this, "This book only", Ink.T_META));
        return sh;
    }

    private static final class Spacer extends View { Spacer(Context c) { super(c); } }

    private void row(Page c, String label, Segmented seg, int sel, int dummy, int y) {
        c.add(new Label(this, label, Ink.T_BODY), 32, y + 16, -1, 28);
        seg.setSelectedIndex(sel);
        c.add(seg, 326, y, 400, 56);
    }

    private KitDialog deleteDialog() {
        return new KitDialog(this, "Delete ‘Dracula’?")
                .setMessage("The file is removed from the device. This can’t be undone.")
                .secondary("Cancel", null).primary("Delete", new Runnable() { @Override public void run() { overlays.toast("Deleted"); } });
    }

    private KitDialog editDialog() {
        Page f = new Page(this);
        f.add(new TextInput(this, "Title"), 0, 0, 598, 56);
        f.add(new TextInput(this, "Author"), 0, 72, 598, 56);
        f.setLayoutParams(new ViewGroup.LayoutParams(Ink.px(598), Ink.px(128)));
        return new KitDialog(this, "Edit title & author").setContent(f).setTopAligned(true)
                .secondary("Cancel", null).primary("Save", null);
    }

    private PopoverMenu popover() {
        return new PopoverMenu(this)
                .add(R.drawable.ic_refresh, "Clean screen", say("Clean screen"))
                .add(R.drawable.ic_export, "Export notes", say("Export"))
                .add(R.drawable.ic_info, "About Quire", say("About"));
    }

    // ---- page 5: contents panel ----
    private View contentsPage() {
        Page p = new Page(this);
        TopBar bar = p.add(new TopBar(this, "Moby-Dick"), 0, 0, 758, 96);
        bar.setNav(R.drawable.ic_close, say("Close"));
        bar.addAction(R.drawable.ic_export, say("Export"));
        Tabs t = p.add(new Tabs(this, null, "Contents", "Bookmarks · 3", "Highlights · 12"), 0, 96, 758, 64);
        String[] names = {"Etymology", "Extracts", "Supplied by a Sub-Sub-Librarian", "1. Loomings", "2. The Carpet-Bag", "3. The Spouter-Inn", "4. The Counterpane", "5. Breakfast", "6. The Street", "7. The Chapel", "8. The Pulpit"};
        String[] pg = {"1", "4", "4", "9", "15", "20", "33", "37", "40", "43", "47"};
        for (int i = 0; i < names.length; i++) {
            ListRow r = new ListRow(this, names[i]).setValue(pg[i]);
            if (i == 2) r.setIndent(32).setMuted(true);
            if (i == 3) r.setCurrent(true);
            r.setOnClickListener(say(names[i]));
            p.add(r, 0, 176 + i * 72, 758, 72);
        }
        return p;
    }
}
