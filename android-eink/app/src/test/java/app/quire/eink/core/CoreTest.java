package app.quire.eink.core;

import static org.junit.Assert.*;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

public class CoreTest {
    @Test public void namesSplitAuthorTitle() {
        assertArrayEquals(new String[]{"Dracula", "Bram Stoker"}, Names.parse("Bram_Stoker - Dracula.epub"));
        assertArrayEquals(new String[]{"My_Book".replace('_', ' '), ""}, Names.parse("/sdcard/Books/My_Book.pdf"));
        assertArrayEquals(new String[]{"1984 - Orwell", ""}, Names.parse("1984 - Orwell.mobi"));
        assertArrayEquals(new String[]{"B - C", "A"}, Names.parse("A - B - C.fb2"));
        assertEquals("epub", Names.extension("X.EPUB"));
    }

    @Test public void fingerprintIsStableAndContentSensitive() throws Exception {
        File a = File.createTempFile("fpt", ".bin"), b = File.createTempFile("fpt", ".bin");
        byte[] data = new byte[300000];
        for (int i = 0; i < data.length; i++) data[i] = (byte) (i * 31);
        try (FileOutputStream o = new FileOutputStream(a)) { o.write(data); }
        try (FileOutputStream o = new FileOutputStream(b)) { o.write(data); }
        assertEquals(Scanner.fingerprint(a), Scanner.fingerprint(b));
        data[data.length - 1] ^= 1;   // tail differs
        try (FileOutputStream o = new FileOutputStream(b)) { o.write(data); }
        assertNotEquals(Scanner.fingerprint(a), Scanner.fingerprint(b));
        assertEquals("", Scanner.fingerprint(new File("/nonexistent/x")));
        a.delete(); b.delete();
    }

    @Test public void queryBuilding() {
        List<String> args = new ArrayList<>();
        assertEquals("b.hidden=0 AND b.trashed=0", new LibQuery().where(args));
        assertTrue(new LibQuery().onDevice(true).where(args).contains("download_state IN ('local','downloaded')"));
        assertTrue(args.isEmpty());
        LibQuery q = new LibQuery().filter(LibQuery.FILTER_READING).format(LibQuery.FMT_OTHER).collection(7).search("50%_x");
        assertTrue(q.isFiltered());
        String w = q.where(args);
        assertTrue(w.contains("fraction,0)>0") && w.contains("NOT IN ('epub','pdf','cbz')") && w.contains("collection_id=?"));
        assertEquals(3, args.size());
        assertEquals("7", args.get(0));
        assertEquals("%50\\%\\_x%", args.get(1));
        assertTrue(new LibQuery().sort(LibQuery.SORT_TITLE).orderBy().startsWith("b.title"));
        assertFalse(new LibQuery().isFiltered());
    }

    @Test public void quantizeKeepsSixteenLevels() {
        int w = 64, h = 64;
        byte[] g = new byte[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) g[y * w + x] = (byte) (x * 255 / (w - 1));
        Covers.quantize(g, w, h);
        long sum = 0;
        for (byte v : g) { int u = v & 0xff; assertEquals(0, u % 17); sum += u; }
        assertTrue(Math.abs(sum / (double) (w * h) - 127.5) < 6);   // dithering keeps the average tone
        byte[] white = new byte[100], black = new byte[100];
        java.util.Arrays.fill(white, (byte) 255);
        Covers.quantize(white, 10, 10); Covers.quantize(black, 10, 10);
        for (int i = 0; i < 100; i++) { assertEquals(255, white[i] & 0xff); assertEquals(0, black[i] & 0xff); }
    }

    @Test public void typographyRoundTrip() {
        Typography t = Typography.DEFAULT.withSize(33).withLineSpacing(1.7f).withAlign(Typography.ALIGN_JUSTIFY).withWeight(Typography.WEIGHT_MEDIUM);
        assertEquals(t, Typography.fromJson(t.toJson(), Typography.DEFAULT));
        assertNotEquals(t, t.withWeight(Typography.WEIGHT_BOLD));
        assertEquals(Typography.WEIGHT_REGULAR, Typography.fromJson("{\"font\":1}", Typography.DEFAULT).weight);   // old saved JSON
        assertEquals(Typography.DEFAULT, Typography.fromJson(null, Typography.DEFAULT));
        assertEquals(Typography.DEFAULT.hashCode(), Typography.fromJson("garbage", Typography.DEFAULT).hashCode());
        assertNotEquals(t, Typography.DEFAULT);
    }

    @Test public void weightPicksTheBodyFace() {
        app.quire.eink.engine.ReflowStyle s = new app.quire.eink.engine.ReflowStyle();
        s.weight = app.quire.eink.engine.ReflowStyle.WEIGHT_MEDIUM;
        assertTrue(s.css("/f/").contains("/f/Literata-SemiBold.ttf\");}"));
        assertFalse(s.css("/f/").contains("Literata-Regular.ttf"));
        s.font = app.quire.eink.engine.ReflowStyle.FONT_BOOK; s.weight = app.quire.eink.engine.ReflowStyle.WEIGHT_BOLD;
        assertTrue(s.css("/f/").contains("font-weight:bold"));
    }

    @Test public void frontlightCurve() {
        assertEquals(5, app.quire.eink.eink.Frontlight.toValue(0));       // never 0/1: the driver reads those as full
        assertEquals(255, app.quire.eink.eink.Frontlight.toValue(100));
        assertEquals(255, app.quire.eink.eink.Frontlight.toValue(140));  // clamped
        for (int p = 1; p <= 100; p++) assertTrue(app.quire.eink.eink.Frontlight.toValue(p) > app.quire.eink.eink.Frontlight.toValue(p - 1));   // every % changes the light
        for (int p = 0; p <= 100; p++) assertEquals(p, app.quire.eink.eink.Frontlight.toPct(app.quire.eink.eink.Frontlight.toValue(p)));
        assertEquals(0, app.quire.eink.eink.Frontlight.toPct(1));
    }

    @Test public void timeLeft() {
        Book b = new Book(1, "p", "epub", "t", "a", 0, 0, 0, 0, 0, false, false, "b:1", 0.5f, false, 0, 36000, 12);
        assertEquals(18000, b.secondsLeft());
        assertEquals("5 h 0 min left", b.timeLeftText());
        Book few = new Book(1, "p", "epub", "t", "a", 0, 0, 0, 0, 0, false, false, "b:1", 0.5f, false, 0, 36000, 3);
        assertEquals("", few.timeLeftText());
    }

    @Test public void blankCoverDetected() {
        byte[] g = new byte[100];
        java.util.Arrays.fill(g, (byte) 250);
        assertTrue(Covers.isBlank(g));
        g[42] = (byte) 120;
        assertFalse(Covers.isBlank(g));
    }
}
