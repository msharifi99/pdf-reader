package app.quire.eink.ui.common;

import android.content.Context;
import android.view.View;
import android.view.inputmethod.InputMethodManager;

import app.quire.eink.ui.kit.Ink;
import app.quire.eink.ui.kit.KitActivity;
import app.quire.eink.ui.kit.KitDialog;
import app.quire.eink.ui.kit.TextInput;

/** Dialog recipes (DESIGN 4.13). All show inside the activity's Overlays. */
public final class Dialogs {
    private Dialogs() {}

    public interface OnText { void onText(String[] values); }

    public static void confirm(KitActivity a, String title, String message, String primary, Runnable ok) {
        new KitDialog(a, title).setMessage(message).secondary("Cancel", null).primary(primary, ok).show(a.overlays);
    }

    public static void message(KitActivity a, String title, String message) {
        new KitDialog(a, title).setMessage(message).primary("OK", null).show(a.overlays);
    }

    /** One or more text fields (keyboard up, dialog at the top), Cancel / Save. Empty first field is rejected. */
    public static void input(final KitActivity a, String title, String[] hints, String[] initial, String save, final OnText cb) {
        Column col = new Column(a);
        final TextInput[] in = new TextInput[hints.length];
        for (int i = 0; i < in.length; i++) {
            in[i] = new TextInput(a, hints[i]);
            if (initial != null && initial[i] != null) { in[i].setText(initial[i]); in[i].setSelection(in[i].length()); }
            col.add(in[i], i == 0 ? 0 : 12);
        }
        final Runnable hide = new Runnable() {
            @Override public void run() {
                InputMethodManager m = (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (m != null) m.hideSoftInputFromWindow(in[0].getWindowToken(), 0);
            }
        };
        KitDialog d = new KitDialog(a, title).setContent(col).setTopAligned(true);
        d.secondary("Cancel", hide);
        d.primary(save, new Runnable() {
            @Override public void run() {
                hide.run();
                String[] v = new String[in.length];
                for (int i = 0; i < v.length; i++) v[i] = in[i].getText().toString().trim();
                if (v[0].length() > 0) cb.onText(v);
            }
        });
        d.show(a.overlays);
        in[0].post(new Runnable() {
            @Override public void run() {
                in[0].requestFocus();
                InputMethodManager m = (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (m != null) m.showSoftInput(in[0], 0);
            }
        });
    }
}
