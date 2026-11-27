package app.quire.eink.annot;

import android.os.Environment;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import app.quire.eink.QuireApp;
import app.quire.eink.core.Annotations;
import app.quire.eink.core.Book;

/** Writes /sdcard/Quire/Highlights/<Title>.md. Off the UI thread (DB reads, file I/O). */
public final class AnnotExport {
    private AnnotExport() {}

    public static final String SHOWN_DIR = "/sdcard/Quire/Highlights";

    static boolean fixedFormat(String f) {
        return f != null && f.toLowerCase(Locale.US).matches("pdf|xps|cbz|cbr|png|jpe?g|tiff?|gif|bmp");
    }

    /** Markdown text of one book's annotations (null when it has none). */
    public static String render(Book b, List<Annotations.Row> rows) {
        if (rows.isEmpty()) return null;
        boolean fixed = fixedFormat(b.format);
        List<Markdown.Item> items = new ArrayList<>();
        for (Annotations.Row r : rows) {
            String where = fixed ? "p. " + (r.unit + 1) : Math.round(r.fraction * 100) + "%";
            items.add(new Markdown.Item(r.isBookmark(), r.text, r.note, r.chapter, where, r.style));
        }
        return Markdown.toMarkdown(b.title, b.author, b.format == null ? "" : b.format.toLowerCase(Locale.US), items, new Date());
    }

    /** Exports one book. @return the path to show the user, or null when the book has no annotations. */
    public static String exportBook(QuireApp app, long bookId) throws IOException {
        Book b = app.books.get(bookId);
        if (b == null) return null;
        String md = render(b, new Annotations(app.db).list(bookId));
        if (md == null) return null;
        File dir = new File(Environment.getExternalStorageDirectory(), "Quire/Highlights");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        String name = Markdown.fileName(b.title);
        Writer w = new OutputStreamWriter(new FileOutputStream(new File(dir, name)), "UTF-8");
        try { w.write(md); } finally { w.close(); }
        return SHOWN_DIR + "/" + name;
    }

    /** Exports every book that has highlights. @return the number of files written. */
    public static int exportAll(QuireApp app) throws IOException {
        int n = 0;
        for (long[] b : new Annotations(app.db).booksWithHighlights()) if (exportBook(app, b[0]) != null) n++;
        return n;
    }
}
