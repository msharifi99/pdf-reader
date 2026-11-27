package app.quire.eink.core;

/** Pure helpers: file name to title/author, extension. */
public final class Names {
    private Names() {}

    /** Returns {title, author} (author may be ""). "Author - Title.epub" splits on the first " - ". */
    public static String[] parse(String fileName) {
        String s = fileName;
        int slash = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        if (slash >= 0) s = s.substring(slash + 1);
        int dot = s.lastIndexOf('.');
        if (dot > 0 && s.length() - dot <= 6) s = s.substring(0, dot);
        s = s.replace('_', ' ').replaceAll("\\s+", " ").trim();
        String author = "";
        int i = s.indexOf(" - ");
        if (i > 0 && i + 3 < s.length()) {
            String left = s.substring(0, i).trim(), right = s.substring(i + 3).trim();
            if (!left.matches("[0-9.\\s]+") && left.length() <= 60 && right.length() > 0) { author = left; s = right; }
        }
        if (s.length() == 0) s = fileName;
        return new String[]{s, author};
    }

    public static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(java.util.Locale.US);
    }
}
