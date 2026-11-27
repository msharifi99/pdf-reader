package app.quire.eink.sync;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The merge rules (ADR 0003, PRD D14/D15): the Java port of quire-sync-core's schema.rs, position.rs and merge.rs.
 * The e-ink app applies server records with {@link #mergeFields}; the rest is the server side, kept here so the
 * shared fixtures in sync/fixtures/merge run against the same rules in Java and Rust (MergeFixturesTest).
 */
public final class Merge {
    private Merge() {}

    // ---- protocol ---------------------------------------------------------------------------------------------

    public static final class Register {
        public final Object value;
        public final Hlc hlc;

        public Register(Object value, Hlc hlc) {
            this.value = value;
            this.hlc = hlc;
        }

        public Map<String, Object> toJson() { return Json.map("value", value, "hlc", hlc.toString()); }
    }

    /** Field name -> register, in name order (the Rust BTreeMap order, which decides conflict-log order). */
    public static final class Fields extends TreeMap<String, Register> {
        public static Fields fromJson(Object o) {
            Fields f = new Fields();
            Map<String, Object> m = Json.obj(o);
            if (m == null) throw new IllegalArgumentException("fields must be an object");
            for (Map.Entry<String, Object> e : m.entrySet()) {
                Hlc h = Hlc.parse(Json.str(Json.get(e.getValue(), "hlc")));
                if (h == null) throw new IllegalArgumentException("bad hlc in " + e.getKey());
                f.put(e.getKey(), new Register(Json.get(e.getValue(), "value"), h));
            }
            return f;
        }

        public Map<String, Object> toJson() {
            Map<String, Object> m = Json.map();
            for (Map.Entry<String, Register> e : entrySet()) m.put(e.getKey(), e.getValue().toJson());
            return m;
        }
    }

    public static final class Record {
        public final String entity, id;
        public final Fields fields;

        public Record(String entity, String id, Fields fields) {
            this.entity = entity;
            this.id = id;
            this.fields = fields;
        }

        public static Record fromJson(Object o) {
            return new Record(Json.str(Json.get(o, "entity")), Json.str(Json.get(o, "id")), Fields.fromJson(Json.get(o, "fields")));
        }

        public Map<String, Object> toJson() { return Json.map("entity", entity, "id", id, "fields", fields.toJson()); }
    }

    public static final class Op {
        public final String opId, entity, id;
        public final Fields fields;

        public Op(String opId, String entity, String id, Fields fields) {
            this.opId = opId;
            this.entity = entity;
            this.id = id;
            this.fields = fields;
        }

        public static Op fromJson(Object o) {
            return new Op(Json.str(Json.get(o, "op_id")), Json.str(Json.get(o, "entity")), Json.str(Json.get(o, "id")), Fields.fromJson(Json.get(o, "fields")));
        }

        public Map<String, Object> toJson() { return Json.map("op_id", opId, "entity", entity, "id", id, "fields", fields.toJson()); }
    }

    // ---- schema -----------------------------------------------------------------------------------------------

    public static final String BOOK = "book", PROGRESS = "progress", ANNOTATION = "annotation", COLLECTION = "collection",
            COLLECTION_BOOK = "collection_book", READING_SESSION = "reading_session";

    enum Kind { TEXT, INT, REAL, BOOL, JSON, POSITION, ANCHOR }

    static final class Field {
        final String name;
        final Kind kind;
        final boolean device;

        Field(String name, Kind kind, boolean device) {
            this.name = name;
            this.kind = kind;
            this.device = device;
        }
    }

    private static Field d(String n, Kind k) { return new Field(n, k, true); }
    private static Field s(String n, Kind k) { return new Field(n, k, false); }

    static final Map<String, List<Field>> ENTITIES = new TreeMap<>();
    static {
        ENTITIES.put(BOOK, Arrays.asList(s("sha256", Kind.TEXT), s("size", Kind.INT), s("format", Kind.TEXT), s("cover_rev", Kind.INT),
                s("added_by_device", Kind.TEXT), s("added_at", Kind.INT), s("purged", Kind.BOOL), d("title", Kind.TEXT), d("author", Kind.TEXT),
                d("series", Kind.TEXT), d("series_index", Kind.REAL), d("status", Kind.TEXT), d("meta_user", Kind.JSON), d("deleted", Kind.BOOL)));
        ENTITIES.put(PROGRESS, Collections.singletonList(d("position", Kind.POSITION)));
        ENTITIES.put(ANNOTATION, Arrays.asList(d("book_id", Kind.TEXT), d("kind", Kind.TEXT), d("color", Kind.TEXT), d("anchor", Kind.ANCHOR),
                d("note", Kind.TEXT), d("label", Kind.TEXT), d("created_at", Kind.INT), d("deleted", Kind.BOOL), s("merged_into", Kind.TEXT)));
        ENTITIES.put(COLLECTION, Arrays.asList(d("name", Kind.TEXT), d("keep_offline_devices", Kind.JSON), d("deleted", Kind.BOOL), s("merged_into", Kind.TEXT)));
        ENTITIES.put(COLLECTION_BOOK, Collections.singletonList(d("member", Kind.BOOL)));
        ENTITIES.put(READING_SESSION, Arrays.asList(d("book_id", Kind.TEXT), d("device_id", Kind.TEXT), d("started_at", Kind.INT),
                d("ended_at", Kind.INT), d("amount", Kind.REAL), d("unit", Kind.TEXT)));
    }

    static Field field(String entity, String name) {
        List<Field> fs = ENTITIES.get(entity);
        if (fs != null) for (Field f : fs) if (f.name.equals(name)) return f;
        return null;
    }

    static final int MAX_VALUE_BYTES = 256 * 1024;
    static final int MAX_QUOTE = 256;
    private static final Charset UTF8 = Charset.forName("UTF-8");

    /** Null when the value fits the field, else why not. */
    static String check(Field f, Object v) {
        if (v == null) return null;
        boolean ok;
        switch (f.kind) {
            case TEXT: ok = v instanceof String && ((String) v).getBytes(UTF8).length <= MAX_VALUE_BYTES; break;
            case INT: ok = v instanceof Long; break;
            case REAL: ok = v instanceof Long || v instanceof Double; break;
            case BOOL: ok = v instanceof Boolean; break;
            case JSON: ok = Json.write(v).getBytes(UTF8).length <= MAX_VALUE_BYTES; break;
            case POSITION: {
                String e = validatePosition(v);
                return e == null ? null : f.name + ": " + e;
            }
            case ANCHOR: {
                String e = validateAnchor(v);
                return e == null ? null : f.name + ": " + e;
            }
            default: ok = false;
        }
        if (ok && v instanceof String) {
            if (f.name.equals("status")) ok = Arrays.asList("unread", "reading", "finished").contains(v);
            if (f.name.equals("kind")) ok = Arrays.asList("highlight", "note", "bookmark").contains(v);
        }
        return ok ? null : "bad value for " + f.name;
    }

    // ---- Portable Positions -----------------------------------------------------------------------------------

    private static boolean isNum(Object v) { return v instanceof Long || v instanceof Double; }
    private static double num(Object v) { return ((Number) v).doubleValue(); }
    private static boolean isU32(Object v) { return v instanceof Long && (Long) v >= 0 && (Long) v <= 0xffffffffL; }
    private static boolean isU64(Object v) { return v instanceof Long && (Long) v >= 0; }
    private static int chars(String s) { return s.codePointCount(0, s.length()); }

    /** A progress value: {fraction, fixed?, reflow?, native?} plus any extra keys. Null when valid. */
    public static String validatePosition(Object v) {
        Map<String, Object> p = Json.obj(v);
        if (p == null) return "a position must be an object";
        Object fr = p.get("fraction");
        if (!isNum(fr)) return "missing field `fraction`";
        if (!(num(fr) >= 0 && num(fr) <= 1)) return "fraction must be within 0..=1";
        Object fixed = p.get("fixed");
        if (fixed != null) {
            if (Json.obj(fixed) == null || !isU32(Json.get(fixed, "page"))) return "bad fixed";
            Object y = Json.get(fixed, "y");
            if (y != null && !isNum(y)) return "bad fixed.y";
            if (y != null && !(num(y) >= 0 && num(y) <= 1)) return "fixed.y must be within 0..=1";
        }
        Object reflow = p.get("reflow");
        if (reflow != null) {
            if (Json.obj(reflow) == null || !isU32(Json.get(reflow, "spine")) || !(Json.get(reflow, "quote") instanceof String)) return "bad reflow";
            Object pre = Json.get(reflow, "prefix"), off = Json.get(reflow, "offset");
            if (pre != null && !(pre instanceof String)) return "bad reflow.prefix";
            if (off != null && !isU64(off)) return "bad reflow.offset";
            if (chars((String) Json.get(reflow, "quote")) > MAX_QUOTE || (pre != null && chars((String) pre) > MAX_QUOTE)) return "reflow quote too long";
        }
        Object nat = p.get("native");
        if (nat != null && (Json.obj(nat) == null || !(Json.get(nat, "engine") instanceof String) || !(Json.get(nat, "value") instanceof String))) return "bad native";
        return null;
    }

    /** An annotation anchor: {quote?, start, end?, pdfQuads?}. Null when valid. */
    public static String validateAnchor(Object v) {
        Map<String, Object> a = Json.obj(v);
        if (a == null) return "an anchor must be an object";
        Object q = a.get("quote");
        if (q != null) {
            if (Json.obj(q) == null || !(Json.get(q, "exact") instanceof String)) return "bad quote";
            for (String k : new String[] {"prefix", "suffix"}) {
                Object x = Json.get(q, k);
                if (x != null && !(x instanceof String)) return "bad quote." + k;
            }
        }
        if (!a.containsKey("start") || a.get("start") == null) return "missing field `start`";
        String e = validatePosition(a.get("start"));
        if (e != null) return e;
        return a.get("end") == null ? null : validatePosition(a.get("end"));
    }

    // ---- device side ------------------------------------------------------------------------------------------

    /** Merge a server record into the local copy, field by field (higher HLC wins). Returns whether anything changed. */
    public static boolean mergeFields(Fields local, Fields incoming) {
        boolean changed = false;
        for (Map.Entry<String, Register> e : incoming.entrySet()) {
            Register cur = local.get(e.getKey());
            if (cur == null || e.getValue().hlc.compareTo(cur.hlc) > 0) {
                local.put(e.getKey(), e.getValue());
                changed = true;
            }
        }
        return changed;
    }

    public static Object value(Fields f, String name) {
        Register r = f == null ? null : f.get(name);
        return r == null ? null : r.value;
    }

    public static boolean isDeleted(Fields f) { return Boolean.TRUE.equals(value(f, "deleted")); }

    // ---- server side ------------------------------------------------------------------------------------------

    /** How far ahead of the server's clock an op may be stamped. */
    public static final long MAX_CLOCK_AHEAD_MS = 10 * 60 * 1000;

    public static final class Reject extends Exception {
        public final String code;

        Reject(String code) {
            super(code);
            this.code = code;
        }
    }

    public static final class Conflict {
        public final String entity, id, field;
        public final Register loser, winner;

        Conflict(String entity, String id, String field, Register loser, Register winner) {
            this.entity = entity;
            this.id = id;
            this.field = field;
            this.loser = loser;
            this.winner = winner;
        }
    }

    /** Record storage for one user (the server's SQLite; MemStore in the tests). */
    public interface Store {
        Fields get(String entity, String id);
        void put(String entity, String id, Fields fields);
        /** All records of an entity; {@code bookId} / {@code idPrefix} narrow it when not null. In id order. */
        List<Map.Entry<String, Fields>> scan(String entity, String bookId, String idPrefix);
        void conflict(Conflict c);
    }

    static boolean validId(String id, boolean membership) {
        if (id == null || id.isEmpty() || id.getBytes(UTF8).length > 160 || id.startsWith(":") || id.endsWith(":")) return false;
        int colons = 0;
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            if (c == ':') colons++;
            else if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-' || c == '_')) return false;
        }
        return colons == (membership ? 1 : 0);
    }

    /** Trust-boundary checks on one op from {@code device}. */
    public static void validate(Op op, String device, long serverMs) throws Reject {
        if (!ENTITIES.containsKey(op.entity)) throw new Reject("unknown_entity");
        if (op.opId == null || op.opId.isEmpty() || op.opId.length() > 100 || !validId(op.id, op.entity.equals(COLLECTION_BOOK))) throw new Reject("bad_id");
        if (op.fields.isEmpty()) throw new Reject("bad_value");
        for (Map.Entry<String, Register> e : op.fields.entrySet()) {
            Field f = field(op.entity, e.getKey());
            if (f == null) throw new Reject("unknown_field");
            if (!f.device) throw new Reject("read_only_field");
            if (check(f, e.getValue().value) != null) throw new Reject("bad_value");
            if (!e.getValue().hlc.device.equals(device)) throw new Reject("foreign_hlc");
            if (e.getValue().hlc.wallMs > serverMs + MAX_CLOCK_AHEAD_MS) throw new Reject("clock_ahead");
        }
    }

    /** Validate and merge one Device op, then run the server rules (D14, D15). */
    public static void apply(Store store, Hlc.Clock clock, long nowMs, String device, Op op) throws Reject {
        validate(op, device, nowMs);
        String bookId = null;
        switch (op.entity) {
            case BOOK:
            case PROGRESS:
                bookId = op.id;
                break;
            case COLLECTION_BOOK:
                bookId = op.id.substring(op.id.indexOf(':') + 1);
                break;
            case ANNOTATION:
            case READING_SESSION: {
                Register r = op.fields.get("book_id");
                if (r != null) {
                    if (!(r.value instanceof String)) throw new Reject("bad_value");
                    bookId = (String) r.value;
                } else {
                    Object cur = value(store.get(op.entity, op.id), "book_id");
                    if (!(cur instanceof String)) throw new Reject("bad_value");
                    bookId = (String) cur;
                }
                break;
            }
            default:
        }
        if (bookId != null) {
            Fields book = store.get(BOOK, bookId);
            if (book == null) throw new Reject("unknown_book");
            if (Boolean.TRUE.equals(value(book, "purged"))) throw new Reject("book_purged");
        }
        write(store, clock, op.entity, op.id, op.fields);
        switch (op.entity) {
            case COLLECTION: mergeSameNameCollections(store, clock, nowMs, op.id); break;
            case ANNOTATION: mergeDuplicateHighlight(store, clock, nowMs, op.id); break;
            case COLLECTION_BOOK: mirrorMembership(store, clock, op.id, op.fields); break;
            default:
        }
    }

    /** Text a person typed: overwriting it from another Device keeps the old value in the conflict log. */
    static final List<String> LOGGED_FIELDS = Arrays.asList("note", "label", "title", "author", "series", "name");

    private static boolean eq(Object a, Object b) { return a == null ? b == null : a.equals(b); }

    /** Merge registers into a stored record (max HLC per field), logging cross-Device losers. */
    public static boolean write(Store store, Hlc.Clock clock, String entity, String id, Fields incoming) {
        Fields rec = store.get(entity, id);
        rec = rec == null ? new Fields() : copy(rec);
        boolean changed = false;
        for (Map.Entry<String, Register> e : incoming.entrySet()) {
            Register reg = e.getValue();
            clock.observe(reg.hlc);
            Register cur = rec.get(e.getKey());
            boolean wins = cur == null || reg.hlc.compareTo(cur.hlc) > 0;
            if (cur != null && LOGGED_FIELDS.contains(e.getKey()) && !cur.hlc.device.equals(reg.hlc.device) && !eq(cur.value, reg.value)) {
                store.conflict(wins ? new Conflict(entity, id, e.getKey(), cur, reg) : new Conflict(entity, id, e.getKey(), reg, cur));
            }
            if (wins) {
                rec.put(e.getKey(), reg);
                changed = true;
            }
        }
        if (changed) store.put(entity, id, rec);
        return changed;
    }

    static Fields copy(Fields f) {
        Fields c = new Fields();
        c.putAll(f);
        return c;
    }

    /** A change made by the server itself, stamped with the server clock. */
    public static boolean serverWrite(Store store, Hlc.Clock clock, long nowMs, String entity, String id, Object... kv) {
        Hlc h = clock.now(nowMs);
        Fields f = new Fields();
        for (int i = 0; i + 1 < kv.length; i += 2) f.put((String) kv[i], new Register(kv[i + 1], h));
        return write(store, clock, entity, id, f);
    }

    /** D14: live collections whose names match case-insensitively become one; the oldest id survives. */
    static void mergeSameNameCollections(Store store, Hlc.Clock clock, long nowMs, String id) {
        Fields rec = store.get(COLLECTION, id);
        if (rec == null || !(value(rec, "name") instanceof String) || isDeleted(rec)) return;
        String name = ((String) value(rec, "name")).toLowerCase(java.util.Locale.ROOT);
        List<String> same = new ArrayList<>();
        for (Map.Entry<String, Fields> e : store.scan(COLLECTION, null, null)) {
            Object n = value(e.getValue(), "name");
            if (!isDeleted(e.getValue()) && n instanceof String && ((String) n).toLowerCase(java.util.Locale.ROOT).equals(name)) same.add(e.getKey());
        }
        if (same.size() < 2) return;
        Collections.sort(same);
        String keep = same.get(0);
        for (String loser : same.subList(1, same.size())) {
            serverWrite(store, clock, nowMs, COLLECTION, loser, "deleted", Boolean.TRUE, "merged_into", keep);
            for (Map.Entry<String, Fields> m : store.scan(COLLECTION_BOOK, null, loser + ":")) {
                String book = m.getKey().substring(m.getKey().indexOf(':') + 1);
                write(store, clock, COLLECTION_BOOK, keep + ":" + book, m.getValue());
            }
        }
    }

    /** D14, later: a membership change on a merged-away collection also lands on the collection it merged into. */
    static void mirrorMembership(Store store, Hlc.Clock clock, String id, Fields fields) {
        int c = id.indexOf(':');
        if (c < 0) return;
        String cid = id.substring(0, c), book = id.substring(c + 1);
        for (int i = 0; i < 8; i++) {
            Object target = value(store.get(COLLECTION, cid), "merged_into");
            if (!(target instanceof String)) break;
            write(store, clock, COLLECTION_BOOK, target + ":" + book, fields);
            cid = (String) target;
        }
    }

    private static boolean liveHighlight(Fields f) { return !isDeleted(f) && "highlight".equals(value(f, "kind")); }

    /** D15: an exact duplicate highlight (same Book, same anchor) merges into the older id, keeping its note and label. */
    static void mergeDuplicateHighlight(Store store, Hlc.Clock clock, long nowMs, String id) {
        Fields rec = store.get(ANNOTATION, id);
        if (rec == null || !(value(rec, "book_id") instanceof String)) return;
        if (!liveHighlight(rec) || value(rec, "anchor") == null) return;
        List<Map.Entry<String, Fields>> dups = new ArrayList<>();
        for (Map.Entry<String, Fields> e : store.scan(ANNOTATION, (String) value(rec, "book_id"), null)) {
            if (liveHighlight(e.getValue()) && eq(value(e.getValue(), "anchor"), value(rec, "anchor"))) dups.add(e);
        }
        if (dups.size() < 2) return;
        Collections.sort(dups, (a, b) -> a.getKey().compareTo(b.getKey()));
        String keep = dups.get(0).getKey();
        for (Map.Entry<String, Fields> loser : dups.subList(1, dups.size())) {
            Fields kept = store.get(ANNOTATION, keep);
            Fields carry = new Fields();
            for (String k : new String[] {"note", "label"}) {
                if (value(kept, k) == null && value(loser.getValue(), k) != null) carry.put(k, loser.getValue().get(k));
            }
            if (!carry.isEmpty()) write(store, clock, ANNOTATION, keep, carry);
            serverWrite(store, clock, nowMs, ANNOTATION, loser.getKey(), "deleted", Boolean.TRUE, "merged_into", keep);
        }
    }
}
