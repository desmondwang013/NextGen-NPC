package llmnpc.brain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import llmnpc.brain.Anchors.Anchor;
import llmnpc.brain.Body.Snapshot;
import llmnpc.brain.Handles.Known;
import llmnpc.brain.Search.Scored;
import llmnpc.brain.gen.TxtSearch;

/**
 * Her library (brain/library.py): everything she has seen and remembers, searched instead of sent.
 * Each call carries a short digest; the player's words pull the matching entries.
 */
public final class Library {
    static final List<String> DIGEST_USES = Contract.stringList(TxtSearch.DIGEST_USES);
    static final int DIGEST_LINES = 8, DIGEST_PER_USE = 2, MAX_EVENTS = 200;
    static final double EVENT_KEEP_S = 120.0;

    static String[] kindNames(String kind) {
        Object v = ((Map<?, ?>) TxtSearch.KIND_NAMES).get(kind);
        if (v == null) return null;
        List<?> l = (List<?>) v;
        return new String[]{(String) l.get(0), (String) l.get(1)};
    }

    public static final class Entry implements Search.Item {
        final String kind, text, line;
        final Double x, y, z;
        final boolean inView;
        final Map<String, Object> facts;
        final List<String> uses;

        Entry(String kind, String text, String line, Double x, Double y, boolean inView, Double z, Map<String, Object> facts,
              List<String> uses) {
            this.kind = kind;
            this.text = text;
            this.line = line;
            this.x = x;
            this.y = y;
            this.inView = inView;
            this.z = z;
            this.facts = facts;
            this.uses = uses == null ? List.of() : uses;
        }

        public String kind() { return kind; }
        public String text() { return text; }
        public String line() { return line; }
        public Double x() { return x; }
        public Double y() { return y; }
        public boolean inView() { return inView; }
        public Map<String, Object> facts() { return facts; }
        public List<String> uses() { return uses; }
    }

    record Happening(String text, double at) {}

    static String where(double x, double y, double toX, double toY) {
        String text = Narrator.where(x, y, toX, toY);
        return text.startsWith("right") ? text : text + " of you";
    }

    static String ago(double seconds) {
        if (seconds < 90) return Py.f0(seconds) + " s ago";
        if (seconds < 5400) return Py.f0(seconds / 60) + " min ago";
        return Py.f(seconds / 3600, 1) + " h ago";
    }

    static String joinNonEmpty(String sep, String... parts) {
        List<String> out = new ArrayList<>();
        for (String p : parts) if (p != null && !p.isEmpty()) out.add(p);
        return String.join(sep, out);
    }

    static String thingFacts(Known item) {
        Map<String, Object> f = item.facts;
        switch (item.kind) {
            case "V": {
                List<String> bits = new ArrayList<>();
                for (String k : new String[]{"model", "colour"}) if (Py.truthy(f.get(k))) bits.add(Narrator.fact(f, k));
                if (Py.truthy(f.get("fuel"))) bits.add("fuel " + Narrator.fact(f, "fuel"));
                return String.join(", ", bits);
            }
            case "O":
                return joinNonEmpty("; ", Narrator.fact(f, "colour"), Narrator.fact(f, "kind"),
                    Py.truthy(f.get("count")) ? Narrator.fact(f, "count") + " of them" : "",
                    Py.truthy(f.get("length")) ? Narrator.fact(f, "length") + " tiles long" : "",
                    Py.truthy(f.get("fuel")) ? "fuel " + Narrator.fact(f, "fuel") : "");
            case "C":
                return joinNonEmpty("; ", Narrator.fact(f, "colour"),
                    Py.truthy(f.get("holds")) ? "holds " + Narrator.fact(f, "holds").replace("/", ", ") : "");
            case "I":
                return joinNonEmpty("; ", Narrator.fact(f, "kind"), Py.truthy(f.get("count")) ? Narrator.fact(f, "count") + " of them" : "");
            case "B": {
                List<String> bits = new ArrayList<>();
                if (Py.truthy(f.get("area"))) {
                    String size = "floor area " + Narrator.fact(f, "area") + " tiles";
                    if (Py.truthy(f.get("width")) && Py.truthy(f.get("depth"))) {
                        size += " (" + Narrator.fact(f, "width") + " by " + Narrator.fact(f, "depth") + ")";
                    }
                    bits.add(size);
                }
                if (Py.truthy(f.get("floors"))) bits.add(Narrator.fact(f, "floors") + " floor" + (!"1".equals(f.get("floors")) ? "s" : ""));
                if (Py.truthy(f.get("walls"))) bits.add(Narrator.fact(f, "walls") + " outside walls");
                if (Py.truthy(f.get("burned"))) {
                    String burned = "yes".equals(f.get("burned")) ? "burned" : "partly burned";
                    if (Py.truthy(f.get("burnt_share"))) {
                        burned += " (about " + Narrator.fact(f, "burnt_share") + "% of what you have seen of it is burnt)";
                    }
                    bits.add(burned);
                }
                if (Py.truthy(f.get("rooms"))) {
                    String rooms = Narrator.fact(f, "rooms");
                    bits.add(!rooms.contains("(") ? rooms.replace("/", ", ") + " rooms" : "rooms: " + rooms.replace("/", ", "));
                }
                return String.join("; ", bits);
            }
            default:
                return "";
        }
    }

    static String floorNote(double herZ, Double itsZ) {
        if (itsZ == null || Py.round(itsZ) == Py.round(herZ)) return "";
        long gap = Py.round(itsZ) - Py.round(herZ);
        String word = gap > 0 ? "up" : "down";
        return Math.abs(gap) == 1 ? ", one floor " + word : ", " + Math.abs(gap) + " floors " + word;
    }

    public final Handles registry;
    public final Anchors.Store anchors;
    public final Memory memory;
    public Search.Embedder embedder;
    List<Happening> events = new ArrayList<>();

    public Library(Handles registry, Anchors.Store anchors, Memory memory, Search.Embedder embedder) {
        this.registry = registry;
        this.anchors = anchors;
        this.memory = memory;
        this.embedder = embedder;
    }

    public void note(String text, double now) {
        if (text == null || text.isEmpty()) return;
        List<Happening> kept = new ArrayList<>();
        for (Happening e : events) if (now - e.at <= EVENT_KEEP_S) kept.add(e);
        if (kept.size() > MAX_EVENTS) kept = new ArrayList<>(kept.subList(kept.size() - MAX_EVENTS, kept.size()));
        kept.add(new Happening(text, now));
        events = kept;
    }

    public List<Entry> entries(Snapshot snap, double now) {
        List<Entry> out = new ArrayList<>();
        List<Known> things = new ArrayList<>(registry.things());
        things.sort(Comparator.comparingDouble(k -> (k.x - snap.x) * (k.x - snap.x) + (k.y - snap.y) * (k.y - snap.y)));
        for (Known item : things) {
            String facts = thingFacts(item);
            String seen = item.inView ? "in sight" : "out of sight, last seen " + ago(now - item.lastSeen);
            seen += !item.kind.equals("B") && !item.kind.equals("V") ? floorNote(snap.z, item.z) : "";
            String state = !item.state.isEmpty() ? ", " + item.state : "";
            List<String> uses = Search.Uses.usesOf(item.kind, item.label, item.facts);
            Map<String, Object> notes = item.notes;
            if (notes.get("searched") != null) seen += ", you searched it " + ago(now - Py.toDouble(notes.get("searched")));
            if (Py.truthy(notes.get("gone"))) {
                seen += ", gone since you looked before: " + notes.get("gone") + " (noticed " + ago(now - Py.toDouble(notes.get("gone_at"))) + ")";
            }
            String inside = inside(item);
            if (!inside.isEmpty()) seen += ", in " + inside;
            String line = item.handle + " " + item.label + state + (!facts.isEmpty() ? ": " + facts : "")
                + "; " + where(snap.x, snap.y, item.x, item.y) + ", " + seen + (!uses.isEmpty() ? "; " + Search.Uses.usesLine(uses) : "")
                + (item.kind.equals("O") && item.actions.contains("loot_container") ? " [loot_container]" : "");
            List<String> textParts = new ArrayList<>();
            String[] names = kindNames(item.kind);
            textParts.add(names != null ? names[0] : "thing");
            textParts.add(item.label);
            textParts.add(item.state);
            textParts.add(inside);
            for (Object v : item.facts.values()) textParts.add(Conditions.pyStr(v));
            textParts.add(facts);
            out.add(new Entry(item.kind, String.join(" ", textParts), line, item.x, item.y, item.inView, item.z, item.facts, uses));
        }
        for (Anchor a : anchors.anchors.values()) {
            double[] c = a.center();
            List<String> n = new ArrayList<>();
            n.add(a.name);
            n.addAll(a.aliases);
            String names = String.join(", ", n);
            out.add(new Entry("A", "named place " + names + " " + a.shape + " " + a.notes,
                a.id + " (" + names + "), a place you named together: " + where(snap.x, snap.y, c[0], c[1]), c[0], c[1], true, null, null, null));
        }
        List<Happening> reversed = new ArrayList<>(events);
        Collections.reverse(reversed);
        for (Happening e : reversed) {
            if (now - e.at <= EVENT_KEEP_S) out.add(new Entry("E", e.text, ago(now - e.at) + ": " + e.text, null, null, true, null, null, null));
        }
        for (Memory.Record r : memory.records) {
            out.add(new Entry("M", r.kind + " " + r.title + " " + r.text, "long-term (" + r.kind + "): " + r.text, null, null, true, null, null, null));
        }
        return out;
    }

    String inside(Known item) {
        Map<String, Object> f = item.facts;
        String bkey = registry.byKey.get(Narrator.fact(f, "building"));
        Known building = bkey == null ? null : registry.known.get(bkey);
        String room = Narrator.fact(f, "room");
        String where = building != null ? building.handle + " " + building.label : "";
        if (!room.isEmpty() && (building == null || !building.label.contains(room))) {
            return !where.isEmpty() ? "the " + room + " of " + where : "the " + room;
        }
        return where;
    }

    public String digest(Snapshot snap, double now) {
        if (snap == null) return catalogue(snap, now);
        Map<String, List<Known>> byUse = new LinkedHashMap<>();
        for (Known item : registry.things()) {
            for (String use : Search.Uses.usesOf(item.kind, item.label, item.facts)) {
                if (DIGEST_USES.contains(use)) byUse.computeIfAbsent(use, k -> new ArrayList<>()).add(item);
            }
        }
        List<String> lines = new ArrayList<>();
        for (String use : DIGEST_USES) {
            List<Known> items = new ArrayList<>(byUse.getOrDefault(use, List.of()));
            items.sort(Comparator.comparing((Known k) -> k.kind.equals("B"))
                .thenComparingDouble(k -> (k.x - snap.x) * (k.x - snap.x) + (k.y - snap.y) * (k.y - snap.y)));
            if (items.isEmpty()) continue;
            List<String> shown = new ArrayList<>();
            for (Known item : items.subList(0, Math.min(DIGEST_PER_USE, items.size()))) shown.add(digestItem(item, snap, now));
            String more = items.size() > DIGEST_PER_USE ? " (+" + (items.size() - DIGEST_PER_USE) + " more)" : "";
            String note = condition(use, snap);
            lines.add("  " + Py.capitalize(use) + ": " + String.join("; ", shown) + more + (!note.isEmpty() ? " [" + note + "]" : ""));
            if (lines.size() >= DIGEST_LINES) break;
        }
        String rest = catalogue(snap, now).replace("Your library (what you have seen and remember): ", "");
        String head = "What you know of, by use (more in your library; nearest first):";
        if (lines.isEmpty()) return catalogue(snap, now);
        List<String> all = new ArrayList<>();
        all.add(head);
        all.addAll(lines);
        if (!rest.isEmpty()) all.add("  All you know: " + rest);
        return String.join("\n", all);
    }

    static String digestItem(Known item, Snapshot snap, double now) {
        String state = !item.state.isEmpty() ? ", " + item.state : "";
        String seen = item.inView ? "" : ", seen " + ago(now - item.lastSeen);
        String floor = !item.kind.equals("B") && !item.kind.equals("V") ? floorNote(snap.z, item.z) : "";
        return item.handle + " " + item.label + state + ", " + where(snap.x, snap.y, item.x, item.y) + floor + seen;
    }

    static String condition(String use, Snapshot snap) {
        String text = Search.Uses.condition(use);
        String utilities = snap.utilities == null ? "" : snap.utilities;
        if (text.contains("power") && !utilities.isEmpty()) text += "; " + Py.strip(Py.split(utilities, ",").get(0)) + " now";
        if (text.contains("water may be off") && utilities.contains("tap water")) {
            List<String> parts = Py.split(utilities, ",");
            text = Py.strip(parts.get(parts.size() - 1));
        }
        return text;
    }

    public String catalogue(Snapshot snap, double now) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Known item : registry.things()) counts.merge(item.kind, 1, Integer::sum);
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(counts.entrySet());
        sorted.sort((a, b) -> Integer.compare(-a.getValue(), -b.getValue()));
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Integer> e : sorted) {
            String[] names = kindNames(e.getKey());
            if (names != null) parts.add(e.getValue() + " " + names[e.getValue() != 1 ? 1 : 0]);
        }
        if (anchors.size() != 0) parts.add(anchors.size() + " named place" + (anchors.size() != 1 ? "s" : ""));
        int recent = 0;
        for (Happening e : events) if (now - e.at <= EVENT_KEEP_S) recent++;
        if (recent != 0) parts.add(recent + " events in the last 2 minutes");
        if (!memory.records.isEmpty()) parts.add(memory.records.size() + " long-term memories");
        if (parts.isEmpty()) return "";
        return "Your library (what you have seen and remember): " + String.join(", ", parts) + ".";
    }

    @SuppressWarnings("unchecked")
    public List<String> lookup(String text, Snapshot snap, double now, String header) {
        List<String> out = new ArrayList<>();
        if (snap == null) return out;
        List<double[]> here = List.of(new double[]{snap.x, snap.y}, new double[]{snap.playerX, snap.playerY});
        Object[] r = Search.search(text, entries(snap, now), embedder, here, Search.MAX_RESULTS);
        List<Scored> found = (List<Scored>) r[0];
        Search.Query query = (Search.Query) r[1];
        if (found.isEmpty()) {
            if (header != null && !header.isEmpty()) out.add(header + ": nothing matches.");
            return out;
        }
        String title = header != null && !header.isEmpty() ? header : "From your library, for the player's words (facts; compare them yourself)";
        if (!query.compare.isEmpty()) {
            TreeSet<String> kinds = new TreeSet<>(query.kinds);
            List<String> plural = new ArrayList<>(), single = new ArrayList<>();
            for (String k : kinds) {
                String[] names = kindNames(k);
                plural.add(names != null ? names[1] : k);
                single.add(names != null ? names[0] : k);
            }
            if (query.total <= found.size()) {
                title += "; every " + String.join("/", single) + " you know of";
            } else {
                String word = switch (query.compare) {
                    case "far" -> "furthest";
                    case "near" -> "nearest";
                    case "big" -> "biggest";
                    case "small" -> "smallest";
                    default -> "nearest";
                };
                title += "; the " + found.size() + " " + word + " of the " + query.total + " " + String.join("/", plural) + " you know of";
            }
        } else if (query.total > found.size()) {
            long things = 0;
            for (Scored s : query.matched) {
                Map<String, Object> f = s.entry().facts();
                Object c = f == null ? null : f.get("count");
                long n = 1;
                if (Py.truthy(c)) {
                    try {
                        n = (long) Double.parseDouble(Conditions.pyStr(c));
                    } catch (NumberFormatException e) {
                        n = 1;
                    }
                }
                things += n;
            }
            title += "; the best " + found.size() + " of " + query.total + " matches, " + things + " things in all counting groups";
        }
        out.add(title + ":");
        for (Scored s : found) out.add("  " + ((Entry) s.entry()).line());
        return out;
    }
}
