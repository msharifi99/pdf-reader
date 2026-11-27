package app.quire.eink.annot;

import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Markdown export, the same text as the desktop's src/lib/annotations/markdown.ts (Obsidian friendly). Pure. */
public final class Markdown {
    private Markdown() {}

    public static final String[] COLORS = {"yellow", "green", "blue", "pink"};

    public static String color(int style) { return COLORS[style >= 0 && style < 4 ? style : 0]; }

    /** One exported annotation, in reading order. where = "p. 12" or "34%"; chapter = "" when the book has no contents. */
    public static final class Item {
        public final boolean bookmark;
        public final String quote, note, chapter, where;
        public final int style;
        public Item(boolean bookmark, String quote, String note, String chapter, String where, int style) {
            this.bookmark = bookmark; this.quote = quote == null ? "" : quote; this.note = note; this.chapter = chapter == null ? "" : chapter;
            this.where = where; this.style = style;
        }
    }

    private static String oneLine(String s) { return s.replaceAll("\\s+", " ").trim(); }

    /** A JSON string is a valid double-quoted YAML scalar. */
    static String yaml(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') b.append("\\\""); else if (c == '\\') b.append("\\\\");
            else if (c == '\n') b.append("\\n"); else if (c == '\r') b.append("\\r"); else if (c == '\t') b.append("\\t");
            else if (c < 0x20) b.append(String.format(Locale.US, "\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }

    private static String quoteBlock(String s) {
        StringBuilder b = new StringBuilder();
        String[] ls = s.trim().split("\r?\n");
        for (int i = 0; i < ls.length; i++) {
            if (i > 0) b.append('\n');
            String l = ls[i].trim();
            b.append(l.length() > 0 ? "> " + l : ">");
        }
        return b.toString();
    }

    public static String toMarkdown(String title, String author, String format, List<Item> items, Date exported) {
        Calendar c = Calendar.getInstance();
        c.setTime(exported);
        String date = String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
        StringBuilder out = new StringBuilder();
        out.append("---\ntitle: ").append(yaml(title)).append("\nauthor: ").append(yaml(author)).append("\nformat: ").append(format)
                .append("\nexported: ").append(date).append("\ntags: [quire]\n---\n\n# ").append(oneLine(title)).append('\n');
        if (author.length() > 0) out.append("\n*").append(oneLine(author)).append("*\n");
        String chapter = null;
        for (Item it : items) {
            if (!it.chapter.equals(chapter)) {
                chapter = it.chapter;
                if (chapter.length() > 0) out.append("\n## ").append(oneLine(chapter)).append('\n');
            }
            out.append('\n');
            if (it.bookmark) {
                out.append("- **Bookmark**").append(it.quote.trim().length() > 0 ? ": " + oneLine(it.quote) : "").append(" · ").append(it.where).append('\n');
                continue;
            }
            out.append(quoteBlock(it.quote.trim().length() > 0 ? it.quote : "…")).append('\n');
            if (it.note != null && it.note.trim().length() > 0) out.append('\n').append(it.note.trim()).append('\n');
            out.append('\n').append(it.where).append(" · #highlight/").append(color(it.style)).append('\n');
        }
        return out.toString();
    }

    /** "Title.md" without characters FAT/Windows forbid; never empty. */
    public static String fileName(String title) {
        String t = oneLine(title == null ? "" : title).replaceAll("[<>:\"/\\\\|?*\u0000-\u001f]", "");
        t = t.replaceAll("^[.\\s]+|[.\\s]+$", "");
        if (t.length() > 100) t = t.substring(0, 100).trim();
        return (t.length() == 0 ? "Book" : t) + ".md";
    }
}
