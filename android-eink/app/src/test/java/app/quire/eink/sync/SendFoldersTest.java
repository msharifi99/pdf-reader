package app.quire.eink.sync;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import org.junit.Test;

/** Sync story 7: which books a "Send to Library" scan folder entry covers. */
public class SendFoldersTest {
    @Test public void foldersMatchLikeTheScanner() {
        Set<String> f = new HashSet<>(Arrays.asList("/sdcard/Books", "/mnt/sdcard/Download:flat"));
        assertTrue(SyncEngine.inFolders(f, "/sdcard/Books/a.epub"));
        assertTrue(SyncEngine.inFolders(f, "/mnt/sdcard/Books/Sci-fi/b.pdf"));
        assertFalse(SyncEngine.inFolders(f, "/sdcard/BooksOld/c.pdf"));
        assertTrue(SyncEngine.inFolders(f, "/sdcard/Download/d.pdf"));
        assertFalse(SyncEngine.inFolders(f, "/sdcard/Download/sub/e.pdf"));
        assertTrue(SyncEngine.inFolders(new HashSet<>(Arrays.asList("/sdcard:flat")), "/sdcard/top.pdf"));
        assertFalse(SyncEngine.inFolders(new HashSet<>(Arrays.asList("/sdcard:flat")), "/sdcard/Books/a.epub"));
    }
}
