package app.quire.eink.sync;

/**
 * Hybrid logical clock (ADR 0003), the Java port of quire-sync-core's hlc.rs. An Hlc is (wallMs, counter, device),
 * compared in that order; its string form {@code 0001764240000000-0000-<device>} sorts the same way.
 */
public final class Hlc implements Comparable<Hlc> {
    public final long wallMs;
    public final int counter;
    public final String device;

    public Hlc(long wallMs, int counter, String device) {
        this.wallMs = wallMs;
        this.counter = counter;
        this.device = device;
    }

    /** Null when malformed. */
    public static Hlc parse(String s) {
        if (s == null) return null;
        int a = s.indexOf('-');
        if (a != 16) return null;
        int b = s.indexOf('-', a + 1);
        if (b != a + 5 || b == s.length() - 1) return null;
        try {
            for (int i = 0; i < 16; i++) if (!Character.isDigit(s.charAt(i))) return null;
            return new Hlc(Long.parseLong(s.substring(0, a)), Integer.parseInt(s.substring(a + 1, b), 16), s.substring(b + 1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public String toString() {
        return String.format(java.util.Locale.ROOT, "%016d-%04x-%s", wallMs, counter, device);
    }

    @Override
    public int compareTo(Hlc o) {
        if (wallMs != o.wallMs) return wallMs < o.wallMs ? -1 : 1;
        if (counter != o.counter) return counter < o.counter ? -1 : 1;
        return device.compareTo(o.device);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Hlc && compareTo((Hlc) o) == 0;
    }

    @Override
    public int hashCode() {
        return (int) (wallMs * 31 + counter) * 31 + device.hashCode();
    }

    /** One Device's clock. Pure: callers pass the local wall time in. */
    public static final class Clock {
        private final String device;
        private Hlc last;
        private long offsetMs;
        private boolean synced;

        /** {@code last}: the highest HLC issued or seen (persist it); {@code offsetMs}: the stored server offset. */
        public Clock(String device, Hlc last, long offsetMs) {
            this.device = device;
            this.last = last != null ? last : new Hlc(0, 0, device);
            this.offsetMs = offsetMs;
            this.synced = offsetMs != 0;
        }

        public String device() { return device; }
        public Hlc last() { return last; }
        public long offsetMs() { return offsetMs; }

        /** Local time corrected by the smoothed server offset. */
        public long wall(long localMs) {
            return Math.max(0, localMs + offsetMs);
        }

        /** A new HLC, higher than anything issued or seen before. */
        public Hlc now(long localMs) {
            long wall = wall(localMs);
            Hlc next;
            if (wall > last.wallMs) next = new Hlc(wall, 0, device);
            else if (last.counter == 0xffff) next = new Hlc(last.wallMs + 1, 0, device);
            else next = new Hlc(last.wallMs, last.counter + 1, device);
            last = next;
            return next;
        }

        /** Remember a remote HLC so the next now() is above it. */
        public void observe(Hlc h) {
            if (h.wallMs > last.wallMs || (h.wallMs == last.wallMs && h.counter > last.counter)) last = new Hlc(h.wallMs, h.counter, device);
        }

        /** The server time from a sync response: the first sample as is, later ones smoothed (3/4 old + 1/4 new). */
        public void serverTime(long serverMs, long localMs) {
            long sample = serverMs - localMs;
            offsetMs = synced ? (offsetMs * 3 + sample) / 4 : sample;
            synced = true;
        }
    }
}
