package app.quire.eink.core;

import java.util.List;

/** What the library screen asks for. Pure (no Android classes) so the SQL building is unit-tested on the JVM. */
public final class LibQuery {
    public static final int SORT_RECENT = 0, SORT_TITLE = 1, SORT_AUTHOR = 2, SORT_PROGRESS = 3, SORT_ADDED = 4;
    public static final int FILTER_ALL = 0, FILTER_UNREAD = 1, FILTER_READING = 2, FILTER_FINISHED = 3;
    public static final int FMT_ALL = 0, FMT_EPUB = 1, FMT_PDF = 2, FMT_COMICS = 3, FMT_OTHER = 4;

    public int sort = SORT_RECENT, filter = FILTER_ALL, format = FMT_ALL;
    public long collectionId = 0;      // 0 = all books
    public String search = "";         // title/author substring (LIKE)
    public int offset = 0, limit = 12; // limit <= 0 = no limit
    public boolean onDevice = false;   // Quire Sync: only books whose file is here

    public LibQuery sort(int v) { sort = v; return this; }
    public LibQuery filter(int v) { filter = v; return this; }
    public LibQuery format(int v) { format = v; return this; }
    public LibQuery collection(long v) { collectionId = v; return this; }
    public LibQuery search(String v) { search = v == null ? "" : v.trim(); return this; }
    public LibQuery page(int offset, int limit) { this.offset = offset; this.limit = limit; return this; }
    public LibQuery onDevice(boolean v) { onDevice = v; return this; }

    /** True when the library UI should hide the "continue reading" hero (any filter, collection or search active). */
    public boolean isFiltered() {
        return filter != FILTER_ALL || format != FMT_ALL || collectionId != 0 || search.length() > 0 || onDevice;
    }

    /** WHERE clause body (always starts with hidden=0); appends bind args. Tables: books b LEFT JOIN progress p. */
    public String where(List<String> args) {
        StringBuilder w = new StringBuilder("b.hidden=0 AND b.trashed=0");   // Synced Books in the server Trash never show
        if (onDevice) w.append(" AND b.download_state IN ('local','downloaded')");
        if (filter == FILTER_UNREAD) w.append(" AND COALESCE(p.finished,0)=0 AND COALESCE(p.fraction,0)=0");
        else if (filter == FILTER_READING) w.append(" AND COALESCE(p.finished,0)=0 AND COALESCE(p.fraction,0)>0");
        else if (filter == FILTER_FINISHED) w.append(" AND p.finished=1");
        if (format == FMT_EPUB) w.append(" AND b.format='epub'");
        else if (format == FMT_PDF) w.append(" AND b.format='pdf'");
        else if (format == FMT_COMICS) w.append(" AND b.format='cbz'");
        else if (format == FMT_OTHER) w.append(" AND b.format NOT IN ('epub','pdf','cbz')");
        if (collectionId != 0) {
            w.append(" AND b.id IN (SELECT book_id FROM collection_books WHERE collection_id=?)");
            args.add(Long.toString(collectionId));
        }
        if (search.length() > 0) {
            String like = "%" + search.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            w.append(" AND (b.title LIKE ? ESCAPE '\\' OR b.author LIKE ? ESCAPE '\\')");
            args.add(like); args.add(like);
        }
        return w.toString();
    }

    public String orderBy() {
        switch (sort) {
            case SORT_TITLE: return "b.title COLLATE LOCALIZED ASC, b.id";
            case SORT_AUTHOR: return "(b.author='') ASC, b.author COLLATE LOCALIZED ASC, b.title COLLATE LOCALIZED ASC, b.id";
            case SORT_PROGRESS: return "COALESCE(p.fraction,0) DESC, b.last_opened_at DESC, b.id";
            case SORT_ADDED: return "b.added_at DESC, b.id DESC";
            default: return "b.last_opened_at DESC, b.added_at DESC, b.id DESC";   // never-opened (0) sink to the end
        }
    }
}
