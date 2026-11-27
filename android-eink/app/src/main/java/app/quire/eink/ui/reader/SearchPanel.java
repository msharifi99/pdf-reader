package app.quire.eink.ui.reader;

import android.content.Context;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import app.quire.eink.R;
import app.quire.eink.core.BookSearch;
import app.quire.eink.ui.common.HitView;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.Label;
import app.quire.eink.ui.kit.Pager;
import app.quire.eink.ui.kit.PagerFooter;
import app.quire.eink.ui.kit.TextInput;
import app.quire.eink.ui.kit.TopBar;

/** Full-screen in-book search (DESIGN 4.9): input on submit only, status line, 6 paged result rows. Pushed as an overlay. */
public final class SearchPanel extends FrameLayout {
    public interface Host {
        void submit(String query);
        void open(BookSearch.Hit h);
        void close();
    }

    public final TextInput input;
    private final Pager pager;
    private final PagerFooter footer;
    private final Label status, none;
    private List<BookSearch.Hit> hits = new ArrayList<>();

    public SearchPanel(final Context c, final Host host, boolean searchable) {
        super(c);
        setBackgroundColor(Ink.PAPER);
        setClickable(true);

        pager = new Pager(c);
        pager.fullEvery = 5;
        pager.setBinder(new Pager.Binder() {
            private final OnClickListener click = new OnClickListener() {
                @Override public void onClick(View v) { host.open(hits.get((Integer) v.getTag())); }
            };
            @Override public View create(Context ctx) { HitView v = new HitView(ctx, false, 21); v.setOnClickListener(click); return v; }
            @Override public void bind(View slot, int i) {
                BookSearch.Hit h = hits.get(i);
                ((HitView) slot).set(h.chapter == null ? "" : h.chapter, h.pageNo > 0 ? "p. " + h.pageNo : "", h.snip);
                slot.setTag(i);
            }
        });
        pager.setGrid(1, 6, 0, 120, -1, 120);
        pager.setPadding(0, Ink.px(144), 0, 0);
        addView(pager, new LayoutParams(-1, -1));
        footer = new PagerFooter(c);
        addView(footer, new LayoutParams(-1, Ink.px(Ink.FOOTER_H), Gravity.BOTTOM));
        pager.setFooter(footer);

        TopBar bar = new TopBar(c, "");
        bar.setNav(R.drawable.ic_back, new OnClickListener() { @Override public void onClick(View v) { hideKeyboard(); host.close(); } });
        bar.addAction(R.drawable.ic_close, new OnClickListener() { @Override public void onClick(View v) { input.setText(""); } });
        addView(bar, new LayoutParams(-1, Ink.px(Ink.BAR_H)));

        input = new TextInput(c, "Search in book");
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int action, KeyEvent e) {
                hideKeyboard();
                host.submit(input.getText().toString().trim());
                return true;
            }
        });
        LayoutParams ip = new LayoutParams(Ink.px(566), Ink.px(Ink.BUTTON_H));
        ip.leftMargin = Ink.px(92);
        ip.topMargin = Ink.px(20);
        addView(input, ip);

        status = new Label(c, "", Ink.T_META);
        LayoutParams sp = new LayoutParams(-2, -2);
        sp.leftMargin = Ink.px(Ink.GUTTER);
        sp.topMargin = Ink.px(104);
        addView(status, sp);
        none = new Label(c, "", Ink.T_TITLE).setMaxWidth(694);
        LayoutParams np = new LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        np.topMargin = Ink.px(300);
        addView(none, np);
        if (!searchable) {
            input.setVisibility(GONE);
            none.setText("This book has no searchable text");
        }
        pager.setCount(0);
        pager.setVisibility(GONE);
        footer.setVisibility(GONE);
    }

    public Pager pager() { return pager; }

    public void focus() {
        input.requestFocus();
        postDelayed(new Runnable() { @Override public void run() {
            InputMethodManager m = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (m != null) m.showSoftInput(input, 0);
        } }, 150);
    }

    public void hideKeyboard() {
        InputMethodManager m = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (m != null) m.hideSoftInputFromWindow(input.getWindowToken(), 0);
    }

    /** Results list (shared, grows while searching). */
    public void setHits(List<BookSearch.Hit> l) { hits = l; refreshList(); }

    public void refreshList() {
        int page = pager.page();
        pager.setCount(hits.size());
        pager.setPage(page, false);
        boolean any = !hits.isEmpty();
        pager.setVisibility(any ? VISIBLE : GONE);
        footer.setVisibility(any ? VISIBLE : GONE);
    }

    public void setStatus(String s) { status.setText(s); }
    public void setNone(String s) { none.setText(s); }
}
