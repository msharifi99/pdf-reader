package app.quire.eink.ui.library;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import app.quire.eink.QuireApp;
import app.quire.eink.R;
import app.quire.eink.core.BookStore;
import app.quire.eink.core.LibQuery;
import app.quire.eink.core.Worker;
import app.quire.eink.ui.common.Bg;
import app.quire.eink.ui.common.Column;
import app.quire.eink.ui.common.Dialogs;
import app.quire.eink.ui.common.LongRow;
import app.quire.eink.ui.kit.BottomSheet;
import app.quire.eink.ui.kit.Button;
import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.Pager;
import app.quire.eink.ui.kit.PagerFooter;
import app.quire.eink.ui.kit.PopoverMenu;

/**
 * Collections sheet (DESIGN 4.4). bookId == 0: pick the shelf to show ("All books", collections, New...), long press a
 * collection for Rename / Delete (and, once paired, Keep offline). bookId != 0: "Add to collection" with a check per collection and a Done button.
 * Seven rows per page; more collections page with the footer inside the sheet.
 */
final class CollectionsSheet {
    private CollectionsSheet() {}

    private static final int ALL = 0, COL = 1, NEW = 2, ROWS = 7;

    private static final class Item {
        final int kind; final BookStore.BookCollection col;
        Item(int kind, BookStore.BookCollection col) { this.kind = kind; this.col = col; }
    }

    static void show(final LibraryActivity a, final long bookId) {
        final QuireApp app = QuireApp.get();
        Bg.post(new Runnable() {
            @Override public void run() {
                final List<BookStore.BookCollection> cols = app.books.collections();
                final int all = app.books.count(new LibQuery());
                final Set<Long> member = bookId != 0 ? new HashSet<>(app.books.collectionsOf(bookId)) : null;
                app.worker.ui.post(new Runnable() { @Override public void run() { build(a, bookId, cols, all, member); } });
            }
        });
    }

    private static void build(final LibraryActivity a, final long bookId, List<BookStore.BookCollection> cols, final int all, final Set<Long> member) {
        final QuireApp app = QuireApp.get();
        final boolean assign = bookId != 0;
        final ArrayList<Item> items = new ArrayList<>();
        if (!assign) items.add(new Item(ALL, null));
        for (BookStore.BookCollection c : cols) items.add(new Item(COL, c));
        items.add(new Item(NEW, null));

        final BottomSheet sh = new BottomSheet(a, assign ? "Add to collection" : "Collections");
        final Pager pg = new Pager(a);
        pg.fullEvery = 0;
        pg.setBinder(new Pager.Binder() {
            @Override public View create(Context c) {
                final LongRow r = new LongRow(c, "");
                r.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { tap(a, sh, pg, (Item) r.getTag(), bookId, member, items); }
                });
                return r;
            }
            @Override public void bind(View slot, int i) {
                final LongRow r = (LongRow) slot;
                final Item it = items.get(i);
                r.setTag(it);
                r.setCurrent(false).setCheck(false).setValue(null).setIcon(0);
                r.setOnLong(null);
                if (it.kind == ALL) {
                    boolean cur = a.collection() == 0;
                    r.setTitle("All books").setValue(String.valueOf(all)).setCurrent(cur).setCheck(cur);
                } else if (it.kind == COL) {
                    r.setTitle(it.col.name).setValue(String.valueOf(it.col.count));
                    if (assign) r.setCheck(member.contains(it.col.id));
                    else {
                        boolean cur = a.collection() == it.col.id;
                        r.setCurrent(cur).setCheck(cur);
                        r.setOnLong(new Runnable() { @Override public void run() { menu(a, sh, r, it.col); } });
                    }
                } else r.setTitle("New collection…").setIcon(R.drawable.ic_plus);
            }
        });
        int rows = Math.min(items.size(), ROWS);
        pg.setGrid(1, rows, 0, 72, -1, 72);
        pg.setCount(items.size());
        pg.setLayoutParams(new ViewGroup.LayoutParams(-1, Ink.px(rows * 72)));
        Column col = new Column(a);
        col.add(pg, 0);
        if (pg.pageCount() > 1) {
            PagerFooter ft = new PagerFooter(a).setCompact(true).setRule(true);
            pg.setFooter(ft);
            col.add(ft, 0);
        }
        sh.setContent(col);
        if (assign) sh.addTrailing(Button.text(a, "Done", new View.OnClickListener() { @Override public void onClick(View v) { sh.close(); } }));
        else sh.addClose();
        sh.show(a.overlays);
    }

    private static void tap(final LibraryActivity a, BottomSheet sh, Pager pg, Item it, final long bookId, Set<Long> member, List<Item> items) {
        final QuireApp app = QuireApp.get();
        if (it.kind == NEW) { sh.close(); promptNew(a, bookId); return; }
        if (bookId == 0) {
            sh.close();
            if (it.kind == ALL) a.setCollection(0, null); else a.setCollection(it.col.id, it.col.name);
            return;
        }
        final long cid = it.col.id;
        final boolean add = member.add(cid);
        if (!add) member.remove(cid);
        it.col.count += add ? 1 : -1;
        Bg.post(new Runnable() {
            @Override public void run() {
                if (add) app.books.addToCollection(cid, bookId); else app.books.removeFromCollection(cid, bookId);
            }
        });
        pg.setCount(items.size());   // rebinds the rows: the check moves
        Ink.refresh(sh, Ink.PARTIAL);
    }

    private static void promptNew(final LibraryActivity a, final long bookId) {
        Dialogs.input(a, "New collection", new String[]{"Name"}, null, "Create", new Dialogs.OnText() {
            @Override public void onText(final String[] v) {
                final QuireApp app = QuireApp.get();
                Bg.post(new Runnable() {
                    @Override public void run() {
                        long id = app.books.createCollection(v[0]);
                        if (bookId != 0) app.books.addToCollection(id, bookId);
                        app.worker.ui.post(new Runnable() { @Override public void run() { show(a, bookId); } });
                    }
                });
            }
        });
    }

    private static void menu(final LibraryActivity a, final BottomSheet sh, View anchor, final BookStore.BookCollection c) {
        PopoverMenu m = new PopoverMenu(a);
        if (QuireApp.get().sync.status().paired()) m.add(R.drawable.ic_check, c.offline ? "Don’t keep offline" : "Keep offline on this Device", new Runnable() {
            @Override public void run() {
                sh.close();
                QuireApp.get().sync.keepCollectionOffline(c.id, !c.offline);
                a.overlays.toast(c.offline ? "‘" + c.name + "’ is no longer kept offline" : "‘" + c.name + "’ downloads on the next sync and stays here");
            }
        });
        m
                .add(R.drawable.ic_edit, "Rename…", new Runnable() {
                    @Override public void run() {
                        sh.close();
                        Dialogs.input(a, "Rename collection", new String[]{"Name"}, new String[]{c.name}, "Save", new Dialogs.OnText() {
                            @Override public void onText(final String[] v) {
                                final QuireApp app = QuireApp.get();
                                Bg.post(new Runnable() {
                                    @Override public void run() {
                                        final boolean ok = app.books.renameCollection(c.id, v[0]);
                                        app.worker.ui.post(new Runnable() {
                                            @Override public void run() {
                                                if (!ok) a.overlays.toast("That name is already used");
                                                else if (a.collection() == c.id) a.setCollection(c.id, v[0]);
                                                show(a, 0);
                                            }
                                        });
                                    }
                                });
                            }
                        });
                    }
                })
                .add(R.drawable.ic_trash, "Delete", new Runnable() {
                    @Override public void run() {
                        sh.close();
                        Dialogs.confirm(a, "Delete ‘" + c.name + "’?", "The books stay in your library.", "Delete", new Runnable() {
                            @Override public void run() {
                                final QuireApp app = QuireApp.get();
                                Bg.post(new Runnable() {
                                    @Override public void run() {
                                        app.books.deleteCollection(c.id);
                                        app.worker.ui.post(new Runnable() {
                                            @Override public void run() {
                                                if (a.collection() == c.id) a.setCollection(0, null);
                                                show(a, 0);
                                            }
                                        });
                                    }
                                });
                            }
                        });
                    }
                })
                .showBelow(a.overlays, anchor);
    }
}
