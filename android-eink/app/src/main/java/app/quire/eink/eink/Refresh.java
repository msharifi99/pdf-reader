package app.quire.eink.eink;

import app.quire.eink.engine.Reader;

/** Refresh policy (DESIGN.md section 3): partial for turns, full every N turns, on open and on jumps. */
public final class Refresh {
    public static final int PARTIAL = 0, FULL = 1;

    /** Full refresh every N turns; 0 = never. Settings values Off/1..20 map here. */
    public int fullEvery = 6;
    private int turns;
    private boolean first = true;

    /** Decide the refresh for a page delivered by Reader (why = Reader.TURN/JUMP/RESTYLE, weight 1 or 2). */
    public int forPage(int why, int weight) {
        if (first || why == Reader.JUMP) { first = false; turns = 0; return FULL; }
        if (why == Reader.RESTYLE) return PARTIAL;   // the sheet's close does its own FULL
        turns += weight;
        if (fullEvery > 0 && turns >= fullEvery) { turns = 0; return FULL; }
        return PARTIAL;
    }
}
