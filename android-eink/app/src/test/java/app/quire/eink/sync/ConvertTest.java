package app.quire.eink.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.Map;
import org.junit.Test;

/** E-ink positions <-> Portable Positions; the desktop side is src-tauri/src/backend/sync/convert.rs. */
public class ConvertTest {
    @Test
    public void fixedRoundTripIsExact() {
        Map<String, Object> p = Convert.toPortable("pdf", "p:210", 0.43, null);
        assertNull(Merge.validatePosition(p));
        assertEquals(Json.map("page", 210L, "y", 0.0), p.get("fixed"));
        assertEquals("p:210", Convert.fromPortable("pdf", p));
        // The desktop's own position for page 210 (no mupdf native value) lands on the same page.
        Object desk = Json.parse("{\"fraction\":0.43,\"fixed\":{\"page\":210,\"y\":0.18},\"native\":{\"engine\":\"quire-desktop\",\"value\":\"{}\"}}");
        assertEquals("p:210", Convert.fromPortable("pdf", desk));
        assertNull(Convert.fromPortable("pdf", Json.parse("{\"fraction\":0.5}")));   // fraction only: locOf goes by fraction
    }

    @Test
    public void reflowGivesSpineAndQuoteAndKeepsItsOwnPosition() {
        String pos = "t:6:3:20:It was the best of times, it was the wor";
        Map<String, Object> p = Convert.toPortable("epub", pos, 0.5, null);
        assertNull(Merge.validatePosition(p));
        assertEquals(Json.map("spine", 6L, "quote", "It was the best of times, it was the wor"), p.get("reflow"));
        assertEquals(pos, Convert.fromPortable("epub", p));
        // From foliate: no mupdf value, so search spine 6 for the quote (cut to the 40-character anchor).
        Object desk = Json.parse("{\"fraction\":0.5,\"reflow\":{\"spine\":6,\"quote\":\"It was the best of times, it was the worst of times\"},"
                + "\"native\":{\"engine\":\"foliate\",\"value\":\"epubcfi(/6/14!/4/2/8:0)\"}}");
        assertEquals("t:6:0:1:It was the best of times, it was the wor", Convert.fromPortable("epub", desk));
        // MOBI is one MuPDF chapter: spine ignored, the search starts where the fraction says.
        assertEquals("t:0:500:1000:It was the best of times, it was the wor", Convert.fromPortable("mobi", desk));
    }

    @Test
    public void annotationsRoundTrip() {
        Map<String, Object> a = Convert.anchorToPortable("epub", "t:4:2:9:Call me Ishmael. Some years", 4, 0.2, "a damp, drizzly November", "it is ", " in my soul");
        assertNull(Merge.validateAnchor(a));
        assertEquals("a damp, drizzly November", Json.get(Json.get(Json.get(a, "start"), "reflow"), "quote"));
        Convert.Placed p = Convert.anchorFromPortable("epub", a);
        assertEquals("t:4:2:9:Call me Ishmael. Some years", p.position);
        assertEquals(4, p.unit);
        assertEquals("a damp, drizzly November", p.text);
        assertEquals("it is ", p.prefix);

        // A desktop highlight in a PDF: the page from fixed.page, the quote for Match.locate.
        Object desk = Json.parse("{\"quote\":{\"exact\":\"hello\",\"prefix\":\"say \",\"suffix\":\" world\"},"
                + "\"start\":{\"fraction\":0.1,\"fixed\":{\"page\":3,\"y\":0.2},\"native\":{\"engine\":\"quire-desktop\",\"value\":\"{}\"}},\"pdfQuads\":[[1,2,3,4]]}");
        p = Convert.anchorFromPortable("pdf", desk);
        assertEquals("p:3", p.position);
        assertEquals(3, p.unit);
        assertEquals(" world", p.suffix);

        // A desktop EPUB highlight: spine and quote, no CFI usable here.
        desk = Json.parse("{\"quote\":{\"exact\":\"a quote\",\"prefix\":\"\",\"suffix\":\"\"},\"start\":{\"fraction\":0.2,\"reflow\":{\"spine\":1,\"quote\":\"a quote\"},"
                + "\"native\":{\"engine\":\"foliate\",\"value\":\"epubcfi(/6/4!/4/2/1:0)\"}},\"cfiRange\":\"epubcfi(/6/4!/4/2,/1:0,/1:7)\"}");
        p = Convert.anchorFromPortable("epub", desk);
        assertEquals("t:1:0:1:a quote", p.position);
        assertEquals(1, p.unit);
    }

    @Test
    public void colorsMapToStyles() {
        assertEquals("blue", Convert.color(2));
        assertEquals(3, Convert.style("pink"));
        assertEquals(0, Convert.style("orange"));
        assertEquals(0, Convert.style(null));
    }
}
