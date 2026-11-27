package app.quire.eink.annot;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.Arrays;
import java.util.Calendar;
import java.util.List;

import app.quire.eink.core.Annotations;
import app.quire.eink.engine.PageChars;

public class AnnotTest {
    private static String cut(String page, int[] r) { return page.substring(r[0], r[1]); }

    @Test public void exactQuote() {
        String page = "It is a truth universally acknowledged, that a single man. ";
        List<int[]> r = Match.locate(page, "truth universally acknowledged", "It is a ", ", that a single");
        assertEquals(1, r.size());
        assertEquals("truth universally acknowledged", cut(page, r.get(0)));
    }

    @Test public void prefixSuffixPickTheRightRepeat() {
        String page = "the cat sat on the mat while the dog barked at the cat. ";
        // second "the cat" is the one before a period
        List<int[]> r = Match.locate(page, "the cat", "barked at ", ". ");
        assertEquals(1, r.size());
        assertEquals(page.lastIndexOf("the cat"), r.get(0)[0]);
        List<int[]> first = Match.locate(page, "the cat", "", " sat on the");
        assertEquals(0, first.get(0)[0]);
    }

    @Test public void shortQuoteWithWrongContextIsRejected() {
        assertTrue(Match.locate("alpha beta gamma delta. ", "beta", "zzzzzzzz ", " yyyyyyy").isEmpty());
    }

    @Test public void splitAcrossPages() {
        String quote = "she walked slowly down the long corridor";
        List<int[]> end = Match.locate("and then she walked slowly ", quote, "and then ", "");
        assertEquals(1, end.size());
        assertEquals("she walked slowly", "and then she walked slowly ".substring(end.get(0)[0], end.get(0)[1]));
        String next = "down the long corridor and into the hall. ";
        List<int[]> start = Match.locate(next, quote, "", " and into the hall");
        assertEquals(1, start.size());
        assertEquals("down the long corridor", cut(next, start.get(0)));
    }

    @Test public void fuzzyFallback() {
        String page = "Call me Ishmael. Some years ago - never mind how long precisely - having little money. ";
        // the stored quote has a typo and a different dash
        List<int[]> r = Match.locate(page, "Some years ago — never mind how long precicely — having little money", "Call me Ishmael. ", ". ");
        assertEquals(1, r.size());
        assertTrue(cut(page, r.get(0)).startsWith("Some years ago"));
        assertTrue(Match.locate(page, "Some completely different sentence that is not here at all", "", "").isEmpty());
    }

    @Test public void similarityBasics() {
        assertEquals(1.0, Match.similarity("A  b\nc", "a b c"), 0);
        assertTrue(Match.similarity("hello world", "hello wurld") > 0.85);
        assertTrue(Match.similarity("abc", "xyz") < 0.2);
    }

    @Test public void markdownMatchesDesktopFormat() {
        Calendar c = Calendar.getInstance();
        c.set(2026, Calendar.NOVEMBER, 3, 12, 0);
        List<Markdown.Item> items = Arrays.asList(
                new Markdown.Item(false, "A truth.\nSecond line", "My note", "Chapter 1", "p. 15", 2),
                new Markdown.Item(false, "Another", null, "Chapter 1", "p. 16", 0),
                new Markdown.Item(true, "Call me", null, "Chapter 2", "34%", 0));
        String md = Markdown.toMarkdown("Moby \"Dick\"", "Melville", "epub", items, c.getTime());
        String want = "---\ntitle: \"Moby \\\"Dick\\\"\"\nauthor: \"Melville\"\nformat: epub\nexported: 2026-11-03\ntags: [quire]\n---\n\n# Moby \"Dick\"\n\n*Melville*\n"
                + "\n## Chapter 1\n\n> A truth.\n> Second line\n\nMy note\n\np. 15 · #highlight/blue\n"
                + "\n> Another\n\np. 16 · #highlight/yellow\n"
                + "\n## Chapter 2\n\n- **Bookmark**: Call me · 34%\n";
        assertEquals(want, md);
    }

    @Test public void fileNames() {
        assertEquals("Moby Dick.md", Markdown.fileName("  Moby   Dick "));
        assertEquals("ab.md", Markdown.fileName("a/b:\"<>|?*"));
        assertEquals("Book.md", Markdown.fileName("///"));
        assertEquals("Book.md", Markdown.fileName(null));
        assertEquals("a.b.md", Markdown.fileName("a.b."));
        assertTrue(Markdown.fileName(new String(new char[300]).replace('\0', 'x')).length() <= 103);
    }

    @Test public void anchorRoundTrip() {
        Annotations.Row r = new Annotations.Row(0, 1, "highlight", "t:1:2:9:x", "q", "ch", 7, "pre fix", "suf fix", 1, null, 0.5f, 1);
        String[] a = Annotations.parseAnchor(r.anchor());
        assertEquals("7", a[0]); assertEquals("pre fix", a[1]); assertEquals("suf fix", a[2]);
        assertEquals("-1", Annotations.parseAnchor(null)[0]);
    }

    @Test public void pageCharsWordsAndRects() {
        PageChars.Builder b = new PageChars.Builder();
        String[] lines = {"Hello big", "world"};
        float y = 0;
        for (String l : lines) {
            for (int i = 0; i < l.length(); i++) b.add(l.charAt(i), i * 10, y, i * 10 + 10, y + 20, y + 15);
            b.endLine();
            y += 30;
        }
        PageChars p = b.build();
        assertEquals("Hello big world ", p.text);
        assertEquals(1, p.charAt(12, 5));
        int[] w = p.word(7);
        assertEquals("big", p.text.substring(w[0], w[1] + 1));
        float[] r = p.rects(6, 14);   // "big world" over two lines
        assertEquals(10, r.length);
        assertEquals(60f, r[0], 0);
        assertEquals(30f, r[6], 0);
        assertEquals("big world", p.slice(6, 14));
        assertEquals(p.text.indexOf("world"), p.charAt(5, 35));
    }
}
