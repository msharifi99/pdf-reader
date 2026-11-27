package app.quire.eink.engine;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/** MuPDF cannot read APK assets, so the bundled TTFs are copied once to filesDir/fonts. */
public final class Fonts {
    private Fonts() {}
    private static String dir;

    /** Directory installed by install() (with trailing slash). */
    public static String dir() { return dir; }

    /** @return directory with trailing slash. Idempotent: files with a matching size are not rewritten. */
    public static String install(Context c) {
        File d = new File(c.getFilesDir(), "fonts");
        d.mkdirs();
        try {
            String[] names = c.getAssets().list("fonts");
            byte[] buf = new byte[32768];
            for (String n : names) {
                if (!n.endsWith(".ttf")) continue;
                File f = new File(d, n);
                InputStream in = c.getAssets().open("fonts/" + n);
                try {
                    if (f.length() == in.available() && f.length() > 0) continue;
                    FileOutputStream out = new FileOutputStream(f);
                    try { int r; while ((r = in.read(buf)) > 0) out.write(buf, 0, r); } finally { out.close(); }
                } finally { in.close(); }
            }
        } catch (Exception e) { android.util.Log.w("QuireFonts", "font copy failed: " + e); }
        Fonts.dir = d.getAbsolutePath() + "/";
        return Fonts.dir;
    }
}
