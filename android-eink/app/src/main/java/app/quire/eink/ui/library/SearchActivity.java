package app.quire.eink.ui.library;

import android.content.Context;
import android.content.Intent;
import app.quire.eink.BuildConfig;
import android.os.Bundle;
import android.os.Handler;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import app.quire.eink.QuireApp;
import app.quire.eink.R;
import app.quire.eink.core.Book;
import app.quire.eink.core.Indexer;
import app.quire.eink.core.LibQuery;
import app.quire.eink.ui.common.Bg;
import app.quire.eink.ui.common.HitView;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.KitActivity;
import app.quire.eink.ui.kit.Label;
import app.quire.eink.ui.kit.Pager;
import app.quire.eink.ui.kit.PagerFooter;
import app.quire.eink.ui.kit.TextInput;
import app.quire.eink.ui.kit.TopBar;

/**
 * Library search (DESIGN 4.9). Title and author matches update 400 ms after typing stops (DB LIKE on the Bg thread);
 * the Search key adds the full-text (FTS4) matches: "IN BOOK TEXT" rows under a short BOOKS group. One paged list of
 * entries: a String is a group heading, a Book is a list row, an Indexer.Hit is a text hit.
 */
public class SearchActivity extends KitActivity implements BookView.Host {
    private static final long DEBOUNCE_MS = 400;
    private static final int BOOKS_WITH_TEXT = 3;

    private QuireApp app;
    private final Handler h = new Handler();
    private FrameLayout root;
    private TextInput input;
    private Pager pager;
    private PagerFooter footer;
    private Label none, sub;
    private final List<Book> results = new ArrayList<>();
    private final List<Object> entries = new ArrayList<>();
    private List<Indexer.Hit> textHits;
    private String textQuery = "", shownQuery = "";
    private int gen;
    private boolean coverPending;

    /** One pager slot: a heading, a book row or a text hit; only one child is visible. */
    private final class Slot extends FrameLayout {
        final Row row; final HitView hit; final Label head;
        Slot(Context c) {
            super(c);
            row = new Row(c, SearchActivity.this);
            hit = new HitView(c, true, 19);
            hit.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) { openHit((Indexer.Hit) v.getTag()); }
            });
            head = new Label(c, "", Ink.T_BADGE);
            addView(row, new LayoutParams(-1, -1));
            addView(hit, new LayoutParams(-1, -1));
            FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(-2, -2, Gravity.LEFT | Gravity.BOTTOM);
            hp.leftMargin = Ink.px(Ink.GUTTER);
            hp.bottomMargin = Ink.px(8);
            addView(head, hp);
        }
        void bind(Object e) {
            row.setVisibility(e instanceof Book ? VISIBLE : GONE);
            hit.setVisibility(e instanceof Indexer.Hit ? VISIBLE : GONE);
            head.setVisibility(e instanceof String ? VISIBLE : GONE);
            if (e instanceof Book) row.bind((Book) e, false);
            else if (e instanceof String) head.setText((String) e);
            else {
                Indexer.Hit x = (Indexer.Hit) e;
                hit.set(x.title, x.fixed ? "p. " + (x.unit + 1) : "ch. " + (x.unit + 1), x.snip);
                hit.setTag(x);
            }
        }
    }

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        app = QuireApp.get();
        root = new FrameLayout(this);
        root.setBackgroundColor(Ink.PAPER);

        pager = new Pager(this);
        pager.fullEvery = 5;
        pager.setBinder(new Pager.Binder() {
            @Override public View create(Context c) { return new Slot(c); }
            @Override public void bind(View slot, int i) { ((Slot) slot).bind(entries.get(i)); }
        });
        pager.setGrid(1, 7, 0, 112, -1, 112);
        pager.setPadding(0, Ink.px(100), 0, 0);
        root.addView(pager, new FrameLayout.LayoutParams(-1, -1));
        footer = new PagerFooter(this);
        root.addView(footer, new FrameLayout.LayoutParams(-1, Ink.px(Ink.FOOTER_H), Gravity.BOTTOM));
        pager.setFooter(footer);
        keyPager = pager;

        TopBar bar = new TopBar(this, "");
        bar.setNav(R.drawable.ic_back, new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });
        bar.addAction(R.drawable.ic_close, new View.OnClickListener() {
            @Override public void onClick(View v) { input.setText(""); }
        });
        root.addView(bar, new FrameLayout.LayoutParams(-1, Ink.px(Ink.BAR_H)));

        input = new TextInput(this, "Titles, authors and text");
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int action, KeyEvent e) {
                hideKeyboard();
                onSubmit(input.getText().toString().trim());
                return true;
            }
        });
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(Ink.px(566), Ink.px(Ink.BUTTON_H));
        ip.leftMargin = Ink.px(92);
        ip.topMargin = Ink.px(20);
        root.addView(input, ip);

        none = new Label(this, "", Ink.T_TITLE).setMaxWidth(694);
        FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        np.topMargin = Ink.px(280);
        root.addView(none, np);
        sub = new Label(this, "", Ink.T_BODY).setMaxWidth(560).setMaxLines(4).setColor(Ink.INK2);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        sp.topMargin = Ink.px(340);
        root.addView(sub, sp);
        setContentView(root);

        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence a, int b, int c, int d) {}
            @Override public void onTextChanged(CharSequence a, int b, int c, int d) {}
            @Override public void afterTextChanged(Editable e) {
                h.removeCallbacks(run);
                h.postDelayed(run, DEBOUNCE_MS);
            }
        });
        String q = BuildConfig.DEBUG ? getIntent().getStringExtra("q") : null;
        if (q != null) input.setText(q);
        input.post(new Runnable() {
            @Override public void run() {
                input.requestFocus();
                InputMethodManager m = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (m != null) m.showSoftInput(input, 0);
            }
        });
        showResults("", results);
        if (getIntent().getBooleanExtra("submit", false) && q != null) onSubmit(q);   // debug: run the full-text search at once
    }

    private final Runnable run = new Runnable() {
        @Override public void run() { search(input.getText().toString().trim()); }
    };

    /** The Search key: title and author matches (already live) plus the full-text matches from the index. */
    protected void onSubmit(final String query) {
        search(query);
        if (query.length() == 0) return;
        final int g = gen;
        Bg.post(new Runnable() {
            @Override public void run() {
                final List<Indexer.Hit> l = app.indexer.search(query);
                final int[] st = app.indexer.status();
                app.worker.ui.post(new Runnable() { @Override public void run() {
                    if (g != gen) return;
                    textHits = l; textQuery = query;
                    showResults(query, results);
                    if (l.isEmpty() && results.isEmpty())
                        sub.setText("Text search covers books that finished indexing (" + st[0] + " of " + st[1] + ").");
                } });
            }
        });
    }

    private void search(final String q) {
        final int g = ++gen;
        if (!q.equals(textQuery)) textHits = null;
        if (q.length() == 0) { textHits = null; showResults("", new ArrayList<Book>()); return; }
        Bg.post(new Runnable() {
            @Override public void run() {
                final List<Book> l = app.books.list(new LibQuery().search(q).page(0, 500));
                app.worker.ui.post(new Runnable() { @Override public void run() { if (g == gen) showResults(q, l); } });
            }
        });
    }

    /** Applies the title/author matches and any text hits for the same query. */
    protected void showResults(String q, List<Book> l) {
        if (l != results) { results.clear(); results.addAll(l); }
        shownQuery = q;
        boolean text = textHits != null && !textHits.isEmpty() && q.equals(textQuery);
        entries.clear();
        if (!results.isEmpty()) {
            entries.add("Books · " + results.size());
            for (int i = 0; i < results.size() && (!text || i < BOOKS_WITH_TEXT); i++) entries.add(results.get(i));
        }
        if (text) {
            entries.add("In book text · " + textHits.size());
            entries.addAll(textHits);
        }
        pager.setCount(entries.size());
        pager.setPage(0, false);
        pager.setVisibility(entries.isEmpty() ? View.GONE : View.VISIBLE);
        footer.setVisibility(entries.isEmpty() ? View.GONE : View.VISIBLE);
        none.setText(q.length() > 0 && entries.isEmpty() ? "No matches for ‘" + q + "’" : "");
        sub.setText("");
        Ink.refresh(root, Ink.PARTIAL);
    }

    private void openHit(final Indexer.Hit x) {
        hideKeyboard();
        Bg.post(new Runnable() { @Override public void run() {
            final Book b = app.books.get(x.bookId);
            app.worker.ui.post(new Runnable() { @Override public void run() { if (b != null) Open.bookAt(SearchActivity.this, b, x.token, x.unit, x.fixed); } });
        } });
    }

    private void hideKeyboard() {
        InputMethodManager m = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (m != null) m.hideSoftInputFromWindow(input.getWindowToken(), 0);
    }

    @Override public void onOpen(Book b) {
        if (b.missing) { hideKeyboard(); setResult(RESULT_OK, new Intent().putExtra("missingId", b.id)); finish(); return; }
        hideKeyboard();
        Open.book(this, b);
    }

    @Override public void onMenu(Book b) { onOpen(b); }

    @Override public void onCoverReady(BookView v) {
        if (coverPending) return;
        coverPending = true;
        h.postDelayed(new Runnable() {
            @Override public void run() { coverPending = false; Ink.refresh(pager, Ink.PARTIAL); }
        }, 500);
    }

    @Override protected void onPause() {
        super.onPause();
        hideKeyboard();
    }
}
