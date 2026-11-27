package app.quire.eink.core;

/** One library row (books joined with progress). Immutable snapshot. */
public final class Book {
    public final long id;
    public final String path, format, title, author;
    public final long size, addedAt, lastOpenedAt;
    public final int pageCountHint, coverState;
    public final boolean missing, hidden;
    /** Opaque engine position ("b:<long>" / "p:<n>") or null if never read. */
    public final String position;
    public final float fraction;
    public final boolean finished;
    public final long readingSeconds;
    public final double secPerFraction;
    public final int histN;

    public Book(long id, String path, String format, String title, String author, long size, long addedAt,
                long lastOpenedAt, int pageCountHint, int coverState, boolean missing, boolean hidden,
                String position, float fraction, boolean finished, long readingSeconds, double secPerFraction, int histN) {
        this.id = id; this.path = path; this.format = format; this.title = title; this.author = author;
        this.size = size; this.addedAt = addedAt; this.lastOpenedAt = lastOpenedAt; this.pageCountHint = pageCountHint;
        this.coverState = coverState; this.missing = missing; this.hidden = hidden; this.position = position;
        this.fraction = fraction; this.finished = finished; this.readingSeconds = readingSeconds;
        this.secPerFraction = secPerFraction; this.histN = histN;
    }

    /** Never opened: the "New" label. */
    public boolean isNew() { return lastOpenedAt == 0 && fraction == 0 && !finished; }
    public boolean isStarted() { return fraction > 0 && !finished; }
    public int percent() { return finished ? 100 : Math.round(fraction * 100f); }

    /** Seconds left at the measured pace, or -1 until there is enough history (DESIGN: 10 pages). */
    public long secondsLeft() {
        if (finished || histN < 10 || secPerFraction <= 0) return -1;
        return Math.round((1f - fraction) * secPerFraction);
    }

    /** "3 h 43 min left" / "12 min left" / "" when unknown. */
    public String timeLeftText() {
        long s = secondsLeft();
        if (s < 0) return "";
        long min = Math.max(1, (s + 30) / 60);
        return min >= 60 ? (min / 60) + " h " + (min % 60) + " min left" : min + " min left";
    }
}
