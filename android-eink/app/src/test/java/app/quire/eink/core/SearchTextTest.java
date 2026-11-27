package app.quire.eink.core;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.List;

public class SearchTextTest {
    @Test public void foldsCaseAndDiacritics() {
        assertEquals("cafe resume naive", SearchText.fold("Café RÉSUMÉ naïve", true).s);
        assertEquals("cafe resume", SearchText.forIndex("café résumé"));
        assertEquals("straße", SearchText.fold("Straße", true).s);   // sharp s stays one letter (index and query fold the same way)
        assertEquals("o'brien - x", SearchText.forIndex("O’Brien — x").toLowerCase());
    }

    @Test public void matchModeMapsBackToSource() {
        String src = "The  “Whale”, of Héloise.";
        String n = SearchText.norm(src);
        SearchText.Folded f = SearchText.fold(n, true);
        assertEquals("the whale of heloise", f.s);
        int at = f.s.indexOf("heloise");
        assertEquals("Héloise", n.substring(f.map[at], f.map[at + 6] + 1));
        at = f.s.indexOf("whale");
        assertEquals("Whale", n.substring(f.map[at], f.map[at + 4] + 1));
    }

    @Test public void queryBuildingEscapesSyntax() {
        assertEquals("text:white text:whale", SearchText.ftsQuery("White  Whale"));
        assertEquals("text:harp*", SearchText.ftsQuery("harp*"));
        assertEquals("text:don text:t", SearchText.ftsQuery("don't"));
        assertEquals("text:a text:or text:b", SearchText.ftsQuery("a OR \"b\" -"));   // operators become plain words (lower-cased: FTS ops are upper-case only after folding)
        assertNull(SearchText.ftsQuery("  ** \"\" "));
        assertEquals("text:cafe", SearchText.ftsQuery("Café"));
        assertEquals("white whale", SearchText.needle("White   whale*"));
    }

    @Test public void findAllIsNonOverlapping() {
        assertArrayEquals(new int[]{0, 3}, SearchText.findAll("aa aa", "aa"));
        assertArrayEquals(new int[]{}, SearchText.findAll("abc", "x"));
    }

    @Test public void snippetHighlightsMatch() {
        String s = "one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen";
        int ms = s.indexOf("eight");
        SearchText.Snip sn = SearchText.snippet(s, ms, ms + 5, 12, 12);
        assertTrue(sn.text.startsWith("…") && sn.text.endsWith("…"));
        assertEquals("eight", sn.text.substring(sn.hl[0], sn.hl[1]));
        SearchText.Snip all = SearchText.snippet("whale", 0, 5, 40, 40);
        assertEquals("whale", all.text);
    }

    @Test public void findInIndexTextHighlightsEveryTermToken() {
        List<SearchText.Term> t = SearchText.terms("harp whal*");
        SearchText.Found f = SearchText.find("a harp and a Whale swam by the whaler", t, 20, 20);
        assertNotNull(f);
        assertEquals("harp", f.token);
        assertEquals("harp", f.snip.text.substring(f.snip.hl[0], f.snip.hl[1]));
        assertTrue(f.snip.hl.length >= 4);
        assertNull(SearchText.find("nothing here", t, 20, 20));
    }
}
