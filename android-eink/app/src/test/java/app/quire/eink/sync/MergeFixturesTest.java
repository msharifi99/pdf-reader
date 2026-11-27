package app.quire.eink.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.Test;

/** The shared merge fixtures (sync/fixtures/merge), the same files quire-sync-core's tests/fixtures.rs runs. */
public class MergeFixturesTest {
    /** Records in (entity, id) order, like the Rust MemStore's BTreeMap. */
    static final class MemStore implements Merge.Store {
        final TreeMap<String, TreeMap<String, Merge.Fields>> records = new TreeMap<>();
        final List<Merge.Conflict> conflicts = new ArrayList<>();

        @Override public Merge.Fields get(String entity, String id) {
            TreeMap<String, Merge.Fields> e = records.get(entity);
            return e == null ? null : e.get(id);
        }

        @Override public void put(String entity, String id, Merge.Fields fields) {
            records.computeIfAbsent(entity, k -> new TreeMap<>()).put(id, Merge.copy(fields));
        }

        @Override public List<Map.Entry<String, Merge.Fields>> scan(String entity, String bookId, String idPrefix) {
            List<Map.Entry<String, Merge.Fields>> out = new ArrayList<>();
            TreeMap<String, Merge.Fields> e = records.get(entity);
            if (e != null) for (Map.Entry<String, Merge.Fields> r : e.entrySet()) {
                if (bookId != null && !bookId.equals(Merge.value(r.getValue(), "book_id"))) continue;
                if (idPrefix != null && !r.getKey().startsWith(idPrefix)) continue;
                out.add(new AbstractMap.SimpleEntry<>(r.getKey(), r.getValue()));
            }
            return out;
        }

        @Override public void conflict(Merge.Conflict c) { conflicts.add(c); }
    }

    static File fixtures() {
        for (String p : new String[] {"../../sync/fixtures/merge", "../sync/fixtures/merge"}) {
            File f = new File(p);
            if (f.isDirectory()) return f;
        }
        throw new AssertionError("sync/fixtures/merge not found from " + new File(".").getAbsolutePath());
    }

    static String run(File file) throws Exception {
        Object f = Json.parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        long serverTime = (Long) Json.get(f, "server_time");
        MemStore store = new MemStore();
        List<Object> start = Json.arr(Json.get(f, "start"));
        if (start != null) for (Object r : start) {
            Merge.Record rec = Merge.Record.fromJson(r);
            store.put(rec.entity, rec.id, rec.fields);
        }
        Hlc.Clock clock = new Hlc.Clock("server", null, 0);
        Map<String, Object> rejected = new TreeMap<>();
        for (Object d : Json.arr(Json.get(f, "ops"))) {
            Merge.Op op = Merge.Op.fromJson(Json.get(d, "op"));
            try {
                Merge.apply(store, clock, serverTime, Json.str(Json.get(d, "device")), op);
            } catch (Merge.Reject r) {
                rejected.put(op.opId, r.code);
            }
        }
        Map<String, Object> state = new TreeMap<>();
        for (Map.Entry<String, TreeMap<String, Merge.Fields>> e : store.records.entrySet()) {
            Map<String, Object> ids = new TreeMap<>();
            for (Map.Entry<String, Merge.Fields> r : e.getValue().entrySet()) {
                Map<String, Object> vals = new TreeMap<>();
                for (Map.Entry<String, Merge.Register> g : r.getValue().entrySet()) vals.put(g.getKey(), g.getValue().value);
                ids.put(r.getKey(), vals);
            }
            state.put(e.getKey(), ids);
        }
        Object expect = Json.get(f, "expect");
        if (!sorted(state).equals(sorted(expect))) return "state\n  got:      " + Json.write(sorted(state)) + "\n  expected: " + Json.write(sorted(expect));
        Object wantRejected = Json.get(f, "expect_rejected");
        if (!rejected.equals(wantRejected == null ? new TreeMap<>() : sorted(wantRejected))) return "rejected: got " + rejected + ", expected " + wantRejected;
        List<Object> got = new ArrayList<>();
        for (Merge.Conflict c : store.conflicts) {
            got.add(Json.map("entity", c.entity, "id", c.id, "field", c.field, "loser", c.loser.value, "winner", c.winner.value));
        }
        Object want = Json.get(f, "expect_conflicts");
        if (!sorted(got).equals(sorted(want == null ? new ArrayList<>() : want))) return "conflicts: got " + Json.write(got) + ", expected " + Json.write(want);
        return null;
    }

    /** Maps as TreeMaps all the way down, so key order doesn't matter to equals() or the printout. */
    static Object sorted(Object v) {
        if (v instanceof Map) {
            Map<String, Object> m = new TreeMap<>();
            for (Map.Entry<String, Object> e : Json.obj(v).entrySet()) m.put(e.getKey(), sorted(e.getValue()));
            return m;
        }
        if (v instanceof List) {
            List<Object> l = new ArrayList<>();
            for (Object o : Json.arr(v)) l.add(sorted(o));
            return l;
        }
        return v;
    }

    @Test
    public void mergeFixtures() throws Exception {
        File[] files = fixtures().listFiles((d, n) -> n.endsWith(".json"));
        Arrays.sort(files);
        assertTrue("expected the shared fixtures", files.length >= 8);
        StringBuilder failures = new StringBuilder();
        for (File file : files) {
            String err = run(file);
            if (err != null) failures.append('\n').append(file.getName()).append(": ").append(err);
        }
        assertEquals("", failures.toString());
    }

    @Test
    public void deviceMergeTakesTheHigherHlcPerField() {
        Merge.Fields local = new Merge.Fields();
        local.put("note", new Merge.Register("mine", new Hlc(20, 0, "eink")));
        local.put("color", new Merge.Register("yellow", new Hlc(10, 0, "eink")));
        Merge.Fields server = new Merge.Fields();
        server.put("note", new Merge.Register("theirs", new Hlc(15, 0, "pc")));
        server.put("color", new Merge.Register("blue", new Hlc(15, 0, "pc")));
        assertTrue(Merge.mergeFields(local, server));
        assertEquals("mine", Merge.value(local, "note"));
        assertEquals("blue", Merge.value(local, "color"));
        assertTrue(!Merge.mergeFields(local, server));
    }

    @Test
    public void positionsAreValidated() {
        assertNull(Merge.validatePosition(Json.parse("{\"fraction\":0.5,\"fixed\":{\"page\":3,\"y\":0.2},\"extra\":1}")));
        assertNull(Merge.validatePosition(Json.parse("{\"fraction\":1,\"reflow\":{\"spine\":2,\"quote\":\"It was\"}}")));
        assertTrue(Merge.validatePosition(Json.parse("{\"fraction\":1.5}")) != null);
        assertTrue(Merge.validatePosition(Json.parse("{\"fixed\":{\"page\":1}}")) != null);
        assertTrue(Merge.validatePosition(Json.parse("{\"fraction\":0,\"fixed\":{\"page\":-1}}")) != null);
        assertNull(Merge.validateAnchor(Json.parse("{\"quote\":{\"exact\":\"x\"},\"start\":{\"fraction\":0}}")));
        assertTrue(Merge.validateAnchor(Json.parse("{\"quote\":{\"exact\":\"x\"}}")) != null);
    }

    // hlc.rs's tests

    @Test
    public void stringOrderIsClockOrder() {
        Hlc a = new Hlc(1764240000000L, 0xffff, "zz"), b = new Hlc(1764240000001L, 0, "aa"), c = new Hlc(1764240000001L, 1, "aa"),
                d = new Hlc(1764240000001L, 1, "ab");
        Hlc[][] pairs = {{a, b}, {b, c}, {c, d}};
        for (Hlc[] p : pairs) {
            assertTrue(p[0].compareTo(p[1]) < 0);
            assertTrue(p[0].toString().compareTo(p[1].toString()) < 0);
            assertEquals(p[0], Hlc.parse(p[0].toString()));
        }
        assertNull(Hlc.parse("1-0000-x"));
        assertNull(Hlc.parse("0001764240000000-0000-"));
    }

    @Test
    public void deviceIdsMayContainDashes() {
        Hlc h = new Hlc(5, 2, "0193b2c4-aaaa-7bbb-8ccc-000000000001");
        assertEquals(h, Hlc.parse(h.toString()));
    }

    @Test
    public void neverGoesBackwards() {
        Hlc.Clock c = new Hlc.Clock("d1", null, 0);
        Hlc a = c.now(1000), b = c.now(900);
        assertTrue(b.compareTo(a) > 0);
        c.observe(new Hlc(5000, 7, "d2"));
        Hlc x = c.now(1000);
        assertEquals(new Hlc(5000, 8, "d1"), x);
    }

    @Test
    public void slowDeviceClockIsCorrectedByServerTime() {
        long day = 86400000L;
        Hlc.Clock c = new Hlc.Clock("fidibook", null, 0);
        c.serverTime(10 * day, 7 * day);
        assertEquals(10 * day + 5, c.now(7 * day + 5).wallMs);
        c.serverTime(10 * day + 1000, 7 * day + 1000 - 40);
        assertEquals(3 * day + 10, c.offsetMs());
    }
}
