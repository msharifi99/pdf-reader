package app.quire.eink.ui.common;

import android.content.Context;
import android.view.MotionEvent;

import app.quire.eink.ui.kit.ListRow;

/** ListRow with a long-press action (collections: rename / delete). */
public class LongRow extends ListRow {
    private final LongPress lp;
    private Runnable onLong;

    public LongRow(Context c, String title) {
        super(c, title);
        lp = new LongPress(this, new Runnable() { @Override public void run() { if (onLong != null) onLong.run(); } });
    }

    public LongRow setOnLong(Runnable r) { onLong = r; return this; }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (onLong != null) lp.track(e);
        return super.onTouchEvent(e);
    }
}
