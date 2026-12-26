package llmnpc.brain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mission conditions (brain/conditions.py): named checks from a fixed whitelist, evaluated by code.
 * Every check answers TRUE, FALSE or null (unknown). Perceived checks are debounced.
 */
public final class Conditions {
    private Conditions() {}

    /** Her own name, lower case: a condition may name her by it ("self", "me" or her name). */
    public static volatile String selfName = "amy";

    public static final double DEBOUNCE_S = 1.0;
    public static final double UNKNOWN_ASK_S = 30.0;
    public static final int MAX_WORD_CHARS = 20;

    /** An anchor area as conditions need it (Anchors.Anchor). */
    public interface Area {
        boolean contains(double x, double y, Double z);

        double[] center();
    }

    public record Spec(String name, List<String> args, boolean compare, double low, double high,
                       boolean perceived, boolean built, String help) {}

    public static final Map<String, Spec> SPECS = new LinkedHashMap<>();

    private static void spec(String name, List<String> args, boolean compare, double low, double high,
                             boolean perceived, boolean built, String help) {
        SPECS.put(name, new Spec(name, args, compare, low, high, perceived, built, help));
    }

    static {
        spec("arrived", List.of(), false, 0, 100, false, true, "the phase's walk got there");
        spec("done", List.of(), false, 0, 100, false, true, "the phase's action finished");
        spec("time_elapsed", List.of("seconds"), false, 0, 100, false, true, "this many seconds since the phase began");
        spec("player_says", List.of("word"), false, 0, 100, false, true, "the player said this word since the phase began");
        spec("hp", List.of(), true, 0, 100, false, true, "your health, 0 to 100");
        spec("player_hp", List.of(), true, 0, 100, true, true, "the player's health, 0 to 100, if you can see them");
        spec("zombies_within", List.of("self", "tiles"), true, 0, 50, true, true,
            "zombies you can see within that many tiles of you");
        spec("zombies_visible", List.of(), true, 0, 100, true, true, "zombies you can see");
        spec("zombies_in", List.of("area"), true, 0, 100, true, true,
            "zombies you can see inside that anchor area; unknown when it is out of sight range");
        spec("player_in", List.of("area"), false, 0, 100, true, true,
            "the player is inside that anchor area, if you can see them");
        spec("door_open", List.of("object"), false, 0, 100, true, true,
            "that door or gate is open: its D handle (the one he points at or names). You can tell while you see it or are within 15 tiles of it");
        spec("ammo", List.of(), true, 0, 500, false, false, "");
    }

    private static final Pattern LEAF = Pattern.compile(
        "^\\s*([a-z_]+)\\s*(?:\\(([^()]*)\\))?\\s*(?:(<=|>=|==|!=|<|>)\\s*(-?\\d+(?:\\.\\d+)?))?\\s*$");
    private static final Pattern WORD = Pattern.compile("[a-z']+");

    public static class CondError extends RuntimeException {
        public CondError(String message) {
            super(message);
        }
    }

    /** A condition: a Leaf or a Group. */
    public interface Cond {
        String describe();
    }

    public static final class Leaf implements Cond {
        public final Spec spec;
        public final List<Object> args;   // Double or String
        public final String op;
        public final Double value;

        Leaf(Spec spec, List<Object> args, String op, Double value) {
            this.spec = spec;
            this.args = args;
            this.op = op;
            this.value = value;
        }

        @Override
        public String describe() {
            String text = spec.name();
            if (!spec.args().isEmpty()) {
                List<String> parts = new ArrayList<>();
                for (Object a : args) parts.add(a instanceof Double d ? Py.g(d) : String.valueOf(a));
                text += "(" + String.join(", ", parts) + ")";
            }
            if (op != null) text += " " + op + " " + Py.g(value);
            return text;
        }
    }

    public static final class Group implements Cond {
        public final String mode;    // all | any
        public final List<Cond> items;

        Group(String mode, List<Cond> items) {
            this.mode = mode;
            this.items = items;
        }

        @Override
        public String describe() {
            List<String> parts = new ArrayList<>();
            for (Cond c : items) parts.add(c.describe());
            return mode + "(" + String.join(", ", parts) + ")";
        }
    }

    private static double number(String text, double low, double high, String what) {
        double value;
        try {
            value = Double.parseDouble(Py.strip(text));
            if (!Py.strip(text).matches("[-+]?(\\d+\\.?\\d*|\\.\\d+)([eE][-+]?\\d+)?|[-+]?(inf|infinity|nan)")) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException e) {
            throw new CondError(what + " is not a number: " + Py.repr(text));
        }
        if (!(low <= value && value <= high)) throw new CondError(what + " out of range: " + Py.g(value));
        return value;
    }

    private static Object parseArg(String kind, String text, Map<String, String> places) {
        text = Py.strip(text);
        switch (kind) {
            case "seconds": return number(text, 1, 3600, "seconds");
            case "tiles": return number(text, 1, 30, "tiles");
            case "word": {
                String word = Py.strip(text, "'\" ").toLowerCase();
                if (!WORD.matcher(word).matches() || word.length() > MAX_WORD_CHARS) {
                    throw new CondError("not a single word: " + Py.repr(text));
                }
                return word;
            }
            case "self": {
                String low = text.toLowerCase();
                if (!(low.equals("self") || low.equals("me") || low.equals(selfName))) {
                    throw new CondError("expected self, got " + Py.repr(text));
                }
                return "self";
            }
            case "area":
            case "object": {
                if (!places.containsKey(text)) throw new CondError("unknown place or thing " + Py.repr(text));
                if (kind.equals("area") && !"area".equals(places.get(text))) {
                    throw new CondError(text + " is not an area anchor");
                }
                if (kind.equals("object") && !"door".equals(places.get(text)) && !"object".equals(places.get(text))) {
                    throw new CondError(text + " is not a door or gate: use the D handle of one");
                }
                return text;
            }
            default: throw new CondError("bad argument kind " + kind);
        }
    }

    public static Leaf parseLeaf(Object raw, Map<String, String> places) {
        if (places == null) places = Map.of();
        if (!(raw instanceof String text)) throw new CondError("condition is not a string: " + Py.repr(raw));
        Matcher m = LEAF.matcher(text);
        if (!m.matches()) throw new CondError("unreadable condition " + Py.repr(text));
        String name = m.group(1), rawArgs = m.group(2), op = m.group(3), rawValue = m.group(4);
        Spec spec = SPECS.get(name);
        if (spec == null) throw new CondError("unknown condition " + Py.repr(name));
        if (!spec.built()) throw new CondError("condition " + name + " is not available yet");
        List<String> parts = new ArrayList<>();
        if (rawArgs != null) {
            for (String p : Py.split(rawArgs, ",")) if (!Py.strip(p).isEmpty()) parts.add(p);
        }
        List<String> kinds = spec.args();
        if (!kinds.isEmpty() && kinds.get(0).equals("self") && parts.size() == kinds.size() - 1) {
            parts.add(0, "self");
        }
        if (parts.size() != kinds.size()) {
            throw new CondError(name + " takes " + kinds.size() + " argument(s), got " + parts.size());
        }
        List<Object> args = new ArrayList<>();
        for (int i = 0; i < kinds.size(); i++) args.add(parseArg(kinds.get(i), parts.get(i), places));
        if (spec.compare() != (op != null)) {
            throw new CondError(name + " " + (spec.compare() ? "needs" : "takes no") + " a comparison");
        }
        Double value = op != null ? number(rawValue, spec.low(), spec.high(), name) : null;
        return new Leaf(spec, args, op, value);
    }

    private static final List<String> OP_KEYS = List.of("op", "operator", "compare");
    private static final List<String> VALUE_KEYS = List.of("value", "val", "number", "count", "n", "threshold", "amount");
    private static final Pattern OP_START = Pattern.compile("^\\s*(<=|>=|==|!=|<|>)");

    /** Models often write a condition as an object; the usual shapes become the string form. */
    private static String objectForm(Map<String, Object> raw) {
        String op = null;
        for (String k : OP_KEYS) if (raw.containsKey(k)) { op = pyStr(raw.get(k)); break; }
        Object value = null;
        boolean hasValue = false;
        for (String k : VALUE_KEYS) if (raw.containsKey(k)) { value = raw.get(k); hasValue = true; break; }
        List<String> rest = new ArrayList<>();
        for (String k : raw.keySet()) if (!OP_KEYS.contains(k) && !VALUE_KEYS.contains(k)) rest.add(k);
        if (rest.size() != 1) throw new CondError("bad condition " + Py.repr(raw));
        String name = rest.get(0);
        Object args = raw.get(name);
        if (op == null && args instanceof Map<?, ?> am && am.size() == 1) {
            Map.Entry<?, ?> e = am.entrySet().iterator().next();
            op = String.valueOf(e.getKey());
            value = e.getValue();
            hasValue = true;
            args = null;
        }
        if (op == null && args instanceof String as && OP_START.matcher(as).find()) {
            return name + " " + as;
        }
        if (args instanceof Map<?, ?> am && SPECS.containsKey(name)) {
            List<String> kinds = SPECS.get(name).args();
            boolean allKnown = true;
            for (Object k : am.keySet()) {
                if (!(kinds.contains(k) || "area".equals(k) || "object".equals(k))) allKnown = false;
            }
            List<Object> values = new ArrayList<>();
            if (allKnown) {
                for (String kind : kinds) {
                    Object v;
                    if (am.containsKey(kind)) v = am.get(kind);
                    else if (am.containsKey(kind.equals("object") ? "area" : kind)) v = am.get(kind.equals("object") ? "area" : kind);
                    else v = kind.equals("self") ? "self" : null;
                    values.add(v);
                }
            } else {
                values.addAll(am.values());
            }
            if (values.contains(null)) throw new CondError("bad condition " + Py.repr(raw));
            args = values;
        }
        String text;
        boolean empty = args == null || Boolean.TRUE.equals(args) || "".equals(args)
            || (args instanceof List<?> l && l.isEmpty());
        if (name.contains("(") || empty) {
            text = name;
        } else if (args instanceof List<?> l) {
            List<String> parts = new ArrayList<>();
            for (Object a : l) parts.add(pyStr(a));
            text = name + "(" + String.join(", ", parts) + ")";
        } else if (args instanceof String || (args instanceof Number) || args instanceof Boolean) {
            text = name + "(" + pyStr(args) + ")";
        } else {
            throw new CondError("bad condition " + Py.repr(raw));
        }
        if (op != null) {
            if (!hasValue || value == null) throw new CondError("bad condition " + Py.repr(raw));
            text += " " + op + " " + pyStr(value);
        }
        return text;
    }

    /** str(x) as Python prints it. */
    static String pyStr(Object o) {
        if (o == null) return "None";
        if (o instanceof Boolean b) return b ? "True" : "False";
        if (o instanceof Number) return Py.num(o);
        if (o instanceof String s) return s;
        return Py.repr(o);
    }

    public static Cond parse(Object raw, Map<String, String> places) {
        return parse(raw, places, 0);
    }

    @SuppressWarnings("unchecked")
    public static Cond parse(Object raw, Map<String, String> places, int depth) {
        if (raw instanceof String) return parseLeaf(raw, places);
        if (!(raw instanceof Map<?, ?> m) || m.isEmpty()) throw new CondError("bad condition " + Py.repr(raw));
        Map<String, Object> map = (Map<String, Object>) raw;
        if (depth > 1) throw new CondError("conditions nest at most one level");
        Set<String> groupKeys = Set.of("all", "any", "or_any");
        boolean anyGroup = false;
        for (String k : map.keySet()) if (groupKeys.contains(k)) anyGroup = true;
        if (!anyGroup) return parseLeaf(objectForm(map), places);
        TreeSet<String> unknown = new TreeSet<>();
        for (String k : map.keySet()) if (!groupKeys.contains(k)) unknown.add(k);
        if (!unknown.isEmpty()) throw new CondError("bad condition keys " + Py.repr(new ArrayList<>(unknown)));
        if (map.containsKey("or_any")) {
            if (!map.containsKey("all") || map.containsKey("any")) throw new CondError("or_any goes with all");
            List<Cond> items = new ArrayList<>();
            items.add(new Group("all", items(map, "all", places, depth)));
            items.addAll(items(map, "or_any", places, depth));
            return new Group("any", items);
        }
        if (map.containsKey("all") && map.containsKey("any")) throw new CondError("use all or any, not both");
        String mode = map.containsKey("all") ? "all" : "any";
        return new Group(mode, items(map, mode, places, depth));
    }

    private static List<Cond> items(Map<String, Object> raw, String key, Map<String, String> places, int depth) {
        Object value = raw.get(key);
        if (!(value instanceof List<?> list) || list.isEmpty()) throw new CondError(key + " must be a non-empty list");
        List<Cond> out = new ArrayList<>();
        for (Object item : list) out.add(parse(item, places, depth + 1));
        return out;
    }

    public static List<Leaf> leaves(Cond cond) {
        List<Leaf> out = new ArrayList<>();
        if (cond == null) return out;
        if (cond instanceof Leaf leaf) {
            out.add(leaf);
            return out;
        }
        for (Cond item : ((Group) cond).items) out.addAll(leaves(item));
        return out;
    }

    public static List<String> wordsOf(String text) {
        List<String> out = new ArrayList<>();
        Matcher m = WORD.matcher(text.toLowerCase());
        while (m.find()) out.add(m.group());
        return out;
    }

    /** What a condition may read. The perception filter has already run. */
    public static final class Senses {
        public double now;
        public double phaseStarted;
        public String moduleState;
        public List<Object[]> heard = new ArrayList<>();   // {Double when, String word}
        public Double health;
        public Double playerHealth;
        public List<double[]> zombies;                     // null when the body cannot locate
        public int unlocatedZombies = 0;
        public double x, y;
        public double[] player;                            // x, y, z, or null when not seen
        public Map<String, Area> areas = new HashMap<>();
        public double sightRange = 30.0;
        /** Where a handle or anchor is, as x, y, z; null when it is not known. */
        public java.util.function.Function<String, double[]> spotOf;
        /** Whether the door on that square is open; null when she cannot tell. */
        public java.util.function.Function<double[], Boolean> doorAt;
    }

    /** Double, Boolean or null. */
    private static Object value(Leaf leaf, Senses s) {
        String name = leaf.spec.name();
        switch (name) {
            case "arrived":
            case "done":
                return "succeeded".equals(s.moduleState);
            case "time_elapsed":
                return s.now - s.phaseStarted >= (Double) leaf.args.get(0);
            case "player_says":
                for (Object[] h : s.heard) {
                    if (h[1].equals(leaf.args.get(0)) && (Double) h[0] >= s.phaseStarted) return true;
                }
                return false;
            case "hp":
                return s.health;
            case "player_hp":
                return s.playerHealth;
            case "zombies_visible":
                if (s.zombies == null) return s.unlocatedZombies != 0 ? (double) s.unlocatedZombies : null;
                return (double) (s.zombies.size() + s.unlocatedZombies);
            case "zombies_within": {
                if (s.zombies == null) return null;
                double reach = (Double) leaf.args.get(1);
                int n = 0;
                for (double[] z : s.zombies) if (Math.hypot(z[0] - s.x, z[1] - s.y) <= reach) n++;
                return (double) n;
            }
            default:
                break;
        }
        if (name.equals("door_open")) {
            double[] spot = s.spotOf == null ? null : s.spotOf.apply(String.valueOf(leaf.args.get(0)));
            return spot == null || s.doorAt == null ? null : s.doorAt.apply(spot);
        }
        Area area = leaf.args.isEmpty() ? null : s.areas.get(String.valueOf(leaf.args.get(0)));
        if (name.equals("player_in")) {
            return s.player == null || area == null ? null : area.contains(s.player[0], s.player[1], s.player[2]);
        }
        if (name.equals("zombies_in")) {
            if (s.zombies == null || area == null) return null;
            double[] c = area.center();
            if (Math.hypot(c[0] - s.x, c[1] - s.y) > s.sightRange) return null;
            int n = 0;
            for (double[] z : s.zombies) if (area.contains(z[0], z[1], null)) n++;
            return (double) n;
        }
        return null;
    }

    private static Boolean raw(Leaf leaf, Senses s) {
        Object value = value(leaf, s);
        if (value == null) return null;
        if (leaf.op == null) return Py.truthy(value);
        double v = value instanceof Boolean b ? (b ? 1 : 0) : (Double) value;
        double t = leaf.value;
        return switch (leaf.op) {
            case "<" -> v < t;
            case "<=" -> v <= t;
            case ">" -> v > t;
            case ">=" -> v >= t;
            case "==" -> v == t;
            default -> v != t;
        };
    }

    /** One condition tree being watched, with debounce and unknown tracking. */
    public static final class Watch {
        public final Cond cond;
        private final Map<Leaf, Double> trueSince = new IdentityHashMap<>();
        public Double unknownSince = null;
        public boolean toldUnknown = false;

        public Watch(Cond cond) {
            this.cond = cond;
        }

        public Boolean check(Senses s) {
            Boolean result = eval(cond, s);
            if (result == null) {
                if (unknownSince == null) unknownSince = s.now;
            } else {
                unknownSince = null;
            }
            return result;
        }

        public boolean unknownTooLong(double now) {
            if (toldUnknown || unknownSince == null || now - unknownSince < UNKNOWN_ASK_S) return false;
            toldUnknown = true;
            return true;
        }

        private Boolean eval(Cond c, Senses s) {
            if (c instanceof Leaf leaf) {
                Boolean r = raw(leaf, s);
                if (!leaf.spec.perceived() || !Boolean.TRUE.equals(r)) {
                    trueSince.remove(leaf);
                    return r;
                }
                Double since = trueSince.computeIfAbsent(leaf, k -> s.now);
                return s.now - since >= DEBOUNCE_S;
            }
            Group g = (Group) c;
            List<Boolean> results = new ArrayList<>();
            for (Cond item : g.items) results.add(eval(item, s));
            if (g.mode.equals("all")) {
                if (results.contains(Boolean.FALSE)) return false;
                return results.contains(null) ? null : true;
            }
            if (results.contains(Boolean.TRUE)) return true;
            return results.contains(null) ? null : false;
        }

        public Set<String> listensFor() {
            Set<String> out = new LinkedHashSet<>();
            for (Leaf leaf : leaves(cond)) if (leaf.spec.name().equals("player_says")) out.add((String) leaf.args.get(0));
            return out;
        }
    }

    /** The older per-step interrupt object, as a condition. */
    public static Cond fromInterrupt(Map<String, Object> interrupt) {
        List<Cond> items = new ArrayList<>();
        if (interrupt.containsKey("zombies_within")) {
            Object min = interrupt.getOrDefault("min_zombies", 1L);
            items.add(parseLeaf("zombies_within(self, " + pyStr(interrupt.get("zombies_within")) + ") >= " + pyStr(min), null));
        }
        if (interrupt.containsKey("health_below")) items.add(parseLeaf("hp < " + pyStr(interrupt.get("health_below")), null));
        if (interrupt.containsKey("player_health_below")) {
            items.add(parseLeaf("player_hp < " + pyStr(interrupt.get("player_health_below")), null));
        }
        if (items.isEmpty()) return null;
        return items.size() == 1 ? items.get(0) : new Group("any", items);
    }

    /** One line per available condition, for the system prompt. */
    public static String promptLines() {
        List<String> out = new ArrayList<>();
        for (Spec spec : SPECS.values()) {
            if (!spec.built()) continue;
            String args = spec.args().isEmpty() ? "" : "(" + String.join(", ", spec.args()) + ")";
            String compare = spec.compare() ? " <op> <number>" : "";
            out.add("  " + spec.name() + args + compare + ": " + spec.help());
        }
        return String.join("\n", out);
    }
}
