package llmnpc.brain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import llmnpc.brain.Conditions.Cond;
import llmnpc.brain.Conditions.CondError;
import llmnpc.brain.gen.TxtContract;

/**
 * Contract v1 (brain/contract.py): plans, module results and events, shared by every body.
 * This checks shape only; whether a handle exists is the interpreter's question (Handles.whyNot).
 */
public final class Contract {
    private Contract() {}

    public static final int VERSION = 1;
    public static final int MAX_STEPS = 4;
    public static final int MAX_PHASES = 6;
    public static final int MAX_SAY_CHARS = 320;   // the bubble shows long lines in pieces
    public static final int MAX_NOTE_CHARS = 200;
    public static final int MAX_TILES = 30;
    public static final int MAX_ITEM_CHARS = 40;
    public static final int MAX_LOOKUP_CHARS = 120;
    public static final int MAX_REMEMBER = 3;

    public static final Map<String, double[]> DIRECTIONS = new LinkedHashMap<>();
    public static final Set<String> EVENTS = strings(TxtContract.EVENTS);
    public static final Set<String> WAKES = strings(TxtContract.WAKES);
    public static final Map<String, double[]> INTERRUPT_LIMITS = new LinkedHashMap<>();
    public static final Map<String, List<String>> RULES = new LinkedHashMap<>();
    public static final Map<String, String> ACTION_ALIASES = new LinkedHashMap<>();
    public static final Set<String> RUNNER_ACTIONS = strings(TxtContract.RUNNER_ACTIONS);
    public static final Set<String> ITEM_MODULES = strings(TxtContract.ITEM_MODULES);
    public static final List<String> ANCHOR_KINDS = stringList(TxtContract.ANCHOR_KINDS);
    public static final List<String> ANCHOR_SHAPES = stringList(TxtContract.ANCHOR_SHAPES);
    public static final List<String> REMEMBER_KINDS = stringList(TxtContract.REMEMBER_KINDS);
    public static final Map<String, ModuleSpec> MODULES = new LinkedHashMap<>();

    private static final Pattern RULE = Pattern.compile("^\\s*([a-z_]+)\\s*(?:\\(\\s*([A-Za-z0-9_]*)\\s*\\))?\\s*$");

    static {
        for (Map.Entry<?, ?> e : ((Map<?, ?>) TxtContract.DIRECTIONS).entrySet()) {
            List<?> v = (List<?>) e.getValue();
            DIRECTIONS.put((String) e.getKey(), new double[]{Py.toDouble(v.get(0)), Py.toDouble(v.get(1))});
        }
        for (Map.Entry<?, ?> e : ((Map<?, ?>) TxtContract.INTERRUPT_LIMITS).entrySet()) {
            List<?> v = (List<?>) e.getValue();
            INTERRUPT_LIMITS.put((String) e.getKey(), new double[]{Py.toDouble(v.get(0)), Py.toDouble(v.get(1))});
        }
        for (Map.Entry<?, ?> e : ((Map<?, ?>) TxtContract.RULES).entrySet()) {
            RULES.put((String) e.getKey(), stringList(e.getValue()));
        }
        for (Map.Entry<?, ?> e : ((Map<?, ?>) TxtContract.ACTION_ALIASES).entrySet()) {
            ACTION_ALIASES.put((String) e.getKey(), (String) e.getValue());
        }
        for (Object row : TxtContract.MODULES) {
            List<?> r = (List<?>) row;
            ModuleSpec spec = new ModuleSpec((String) r.get(0), (String) r.get(1), (String) r.get(2),
                (Boolean) r.get(3), (String) r.get(4), (Boolean) r.get(5), (String) r.get(6), (Boolean) r.get(7));
            MODULES.put(spec.name, spec);
        }
    }

    static Set<String> strings(Object o) {
        Set<String> out = new LinkedHashSet<>();
        for (Object v : (java.util.Collection<?>) o) out.add((String) v);
        return out;
    }

    static List<String> stringList(Object o) {
        List<String> out = new ArrayList<>();
        for (Object v : (java.util.Collection<?>) o) out.add((String) v);
        return out;
    }

    /** Where hauling may take things: the player, a building, a container or furniture, a vehicle, an anchor. */
    static final ModuleSpec HAUL_TO = new ModuleSpec("haul", "", "PBCOVA", false, null, false, null, false);

    /** Where a generator may be moved to: beside the player, a named place, or beside a thing she knows. */
    static final ModuleSpec GENERATOR_TO = new ModuleSpec("generator", "", "PABCDOVI", false, null, false, null, false);

    public static final class ModuleSpec {
        public final String name;
        public final String prompt;          // with {{ }} as Python wrote it; Narrator unescapes
        public final String targets;
        public final boolean targetRequired;
        public final String defaultTarget;
        public final boolean openEnded;
        public final String action;
        public final boolean work;

        ModuleSpec(String name, String prompt, String targets, boolean targetRequired, String defaultTarget,
                   boolean openEnded, String action, boolean work) {
            this.name = name;
            this.prompt = prompt;
            this.targets = targets == null ? "" : targets;
            this.targetRequired = targetRequired;
            this.defaultTarget = defaultTarget;
            this.openEnded = openEnded;
            this.action = action;
            this.work = work;
        }
    }

    /** None (null) when this module may act on this handle, else the reason. */
    public interface Handles {
        String whyNot(String handle, ModuleSpec spec);

        /** The target to use for this one: itself, or null to leave out an optional target that means the default. */
        default String substitute(String handle, ModuleSpec spec) {
            return handle;
        }

        /** The kind letter of a handle she knows (O, C, I ...), or null. */
        default String kindOf(String handle) {
            return null;
        }
    }

    public static final class Step {
        public String module;
        public String target;
        public Map<String, Object> params = new LinkedHashMap<>();
        public Map<String, Object> interrupt = new LinkedHashMap<>();
        public Cond until;
        public List<String> rules = new ArrayList<>();
        public String onEnterSay = "";
        public String onExitSay = "";
        /** Code's own step back to her standing order after a job (Executor.goBack), and the spot it walks to. */
        public boolean back;
        public double[] backTo;
        /** Part of a plan made in answer to his words: a job in it that ends is told to her at once (2026-12-28). */
        public boolean asked;

        public Step(String module) {
            this.module = module;
        }

        public Step(String module, String target, Map<String, Object> params, Map<String, Object> interrupt) {
            this.module = module;
            this.target = target;
            if (params != null) this.params = params;
            if (interrupt != null) this.interrupt = interrupt;
        }

        public String describe() {
            List<String> args = new ArrayList<>();
            if (target != null && !target.isEmpty()) args.add(target);
            for (Map.Entry<String, Object> e : params.entrySet()) args.add(e.getKey() + "=" + Conditions.pyStr(e.getValue()));
            String text = module + "(" + String.join(", ", args) + ")";
            if (!rules.isEmpty()) text += " [" + String.join(", ", rules) + "]";
            if (until != null) text += " until " + until.describe();
            return !interrupt.isEmpty() ? text + " until " + Py.repr(interrupt) : text;
        }

        public boolean sameWork(Step other) {
            return other != null && module.equals(other.module) && java.util.Objects.equals(target, other.target)
                && params.equals(other.params);
        }
    }

    // The faces her portrait can show for a line (2026-11-09/12). Hurt and asleep come from her body;
    // loving only once affinity allows it (levels 5-10 in certain conversations).
    // weeping: her portrait shows it only when she is really down or in a moment her pack opens for it (else sad).
    // shy, sulking (2026-12-10): flustered, or pouting at him; from affinity level 3 (else neutral).
    public static final List<String> FACES = List.of("neutral", "smile", "sad", "angry", "scared", "startled", "amused", "weeping",
        "shy", "sulking");

    public static List<String> facesAllowed(boolean loving) {
        List<String> out = new ArrayList<>(FACES);
        if (loving) out.add("loving");
        return out;
    }

    public static final class Plan {
        public List<Step> steps = new ArrayList<>();
        public String say = "";
        public String face = "";
        public String felt = "";
        public String memoryNote = "";
        public List<Map<String, Object>> remember = new ArrayList<>();
        public List<String> rejections = new ArrayList<>();
        public String intent = "";
        public Cond abortIf;
        public boolean mission = false;
        public Map<String, Object> anchor;
        public boolean keep = false;
        public String cue = "";       // with keep: the word her mission waits for, which she reads his line as giving
        public String lookup = "";
        public String gesture = "";   // one of GESTURES, made as she speaks
        public boolean shout = false; // her line shouted (his Q): loud, and the dead hear it
        public boolean join = false;  // she agrees to come along (only while she waits about, turned down)
        public String routine;        // a change to her timetable at home (checkRoutine), or null

        public boolean usable() {
            return !steps.isEmpty() || anchor != null || keep || !remember.isEmpty() || !lookup.isEmpty();
        }
    }

    public static Plan fallbackPlan() {
        Plan plan = new Plan();
        plan.steps.add(new Step("follow", "P1", null, null));
        return plan;
    }

    // ------------------------------------------------------------------ JSON out of a reply

    static String dropUnmatchedClosers(String text) {
        StringBuilder out = new StringBuilder();
        List<Character> stack = new ArrayList<>();
        boolean inString = false, escaped = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (inString) {
                out.append(ch);
                if (escaped) escaped = false;
                else if (ch == '\\') escaped = true;
                else if (ch == '"') inString = false;
                continue;
            }
            if (ch == '"') {
                inString = true;
            } else if (ch == '{' || ch == '[') {
                stack.add(ch);
            } else if (ch == '}' || ch == ']') {
                char open = ch == '}' ? '{' : '[';
                if (stack.isEmpty() || stack.get(stack.size() - 1) != open) continue;
                stack.remove(stack.size() - 1);
                out.append(ch);
                if (stack.isEmpty()) break;
                continue;
            }
            out.append(ch);
        }
        return out.toString();
    }

    private static final Pattern FENCE = Pattern.compile("```(?:json)?");

    /** Pull the JSON object out of a reply, tolerating fences and chatter. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> extractJson(String text) {
        text = Py.strip(FENCE.matcher(text == null ? "" : text).replaceAll(""));
        int start = text.indexOf('{');
        if (start < 0) throw new IllegalArgumentException("no JSON object in reply");
        Object data;
        try {
            data = Py.rawDecode(text, start)[0];
        } catch (IllegalArgumentException e) {
            data = Py.rawDecode(dropUnmatchedClosers(text.substring(start)), 0)[0];
        }
        if (!(data instanceof Map)) throw new IllegalArgumentException("reply is not a JSON object");
        return (Map<String, Object>) data;
    }

    // ------------------------------------------------------------------ steps

    private static Object[] checkMoveDir(Map<String, Object> params) {
        String direction = Conditions.pyStr(params.getOrDefault("direction", "")).toLowerCase();
        if (direction.equals("up") || direction.equals("down") || direction.equals("upstairs") || direction.equals("downstairs")) {
            Map<String, Object> floor = new LinkedHashMap<>();
            floor.put("direction", direction.startsWith("up") ? "up" : "down");   // a floor up or down by the stairs
            floor.put("tiles", 1L);
            return new Object[]{floor, null};
        }
        if (!DIRECTIONS.containsKey(direction)) return new Object[]{null, "move_dir: bad direction " + Py.repr(direction)};
        Object raw = params.getOrDefault("tiles", 0L);
        long tiles;
        try {
            if (raw instanceof Boolean b) tiles = b ? 1 : 0;
            else if (raw instanceof Number n) tiles = (long) n.doubleValue();   // int() truncates
            else if (raw instanceof String s) tiles = Long.parseLong(Py.strip(s));
            else throw new NumberFormatException();
        } catch (NumberFormatException e) {
            return new Object[]{null, "move_dir: bad tiles " + Py.repr(params.get("tiles"))};
        }
        if (!(1 <= tiles && tiles <= MAX_TILES)) return new Object[]{null, "move_dir: tiles out of range: " + tiles};
        Map<String, Object> clean = new LinkedHashMap<>();
        clean.put("direction", direction);
        clean.put("tiles", tiles);
        return new Object[]{clean, null};
    }

    private static Map<String, Object> checkInterrupt(Object raw, String module, List<String> rejections) {
        Map<String, Object> clean = new LinkedHashMap<>();
        if (raw == null || (raw instanceof Map<?, ?> m && m.isEmpty())) return clean;
        if (!(raw instanceof Map<?, ?> map)) {
            rejections.add(module + ": interrupt is not an object");
            return clean;
        }
        for (Map.Entry<?, ?> e : map.entrySet()) {
            String key = String.valueOf(e.getKey());
            Object value = e.getValue();
            double[] limits = INTERRUPT_LIMITS.get(key);
            if (limits != null && Py.isNumber(value) && limits[0] <= Py.toDouble(value) && Py.toDouble(value) <= limits[1]) {
                clean.put(key, value);
            } else {
                rejections.add(module + ": bad interrupt " + key + "=" + Py.repr(value));
            }
        }
        return clean;
    }

    /** {Step, null} or {null, why}. */
    @SuppressWarnings("unchecked")
    static Object[] validateStep(Object raw, Handles handles, Set<String> modules, List<String> rejections) {
        if (!(raw instanceof Map<?, ?>)) return new Object[]{null, "step is not an object: " + Py.repr(raw)};
        Map<String, Object> step = (Map<String, Object>) raw;
        Object nameObj = step.get("module");
        if (!(nameObj instanceof String)) return new Object[]{null, "unknown module: " + Py.repr(nameObj)};
        String name = ACTION_ALIASES.getOrDefault((String) nameObj, (String) nameObj);
        // "Pick up" said of a thing that stands placed (a sleeping bag laid out, a chair) is the furniture step
        // (2026-12-20: pick_up(O594), dropped five times as the wrong kind of target).
        if (name.equals("pick_up") && step.get("target") instanceof String aimed && modules.contains("take_furniture")) {
            String kind = handles.kindOf(aimed);
            if ("O".equals(kind) || "C".equals(kind)) name = "take_furniture";
        }
        if (RUNNER_ACTIONS.contains(name)) return runnerStep(name, step);
        if (!MODULES.containsKey(name)) return new Object[]{null, "unknown module: " + Py.repr(name)};
        if (!modules.contains(name)) return new Object[]{null, "this body has no module " + name};
        ModuleSpec spec = MODULES.get(name);
        Object rawParams = step.get("params");
        if (!Py.truthy(rawParams)) rawParams = new LinkedHashMap<String, Object>();
        if (!(rawParams instanceof Map)) return new Object[]{null, name + ": params is not an object"};
        Map<String, Object> params = (Map<String, Object>) rawParams;

        String target = null;
        // Hauling out of her own things ("put the food you've gathered in the fridge", 2026-12-26: she had no way to
        // say it, named the player instead, and was refused every time).
        boolean fromHerself = name.equals("haul") && step.get("target") instanceof String own
            && Set.of("ME", "MYSELF", "SELF", "BAG", "MY BAG").contains(Py.strip(own).toUpperCase());
        if (name.equals("haul") && "P1".equals(step.get("target"))) {
            return new Object[]{null, "haul: P1 is the player, not a place to take things from; for what you carry yourself the target is ME"};
        }
        if (!spec.targets.isEmpty() && !fromHerself) {
            Object t = step.get("target");
            Object chosen = Py.truthy(t) ? t : spec.defaultTarget;
            if (chosen instanceof String s && !spec.targetRequired) chosen = handles.substitute(s, spec);
            if (chosen == null && spec.targetRequired) return new Object[]{null, name + ": needs a target"};
            if (chosen != null) {
                String why = chosen instanceof String s ? handles.whyNot(s, spec) : "bad handle " + Py.repr(chosen);
                if (why != null && !why.isEmpty()) return new Object[]{null, name + ": " + why};
                target = (String) chosen;
            }
        }

        if (name.equals("move_dir")) {
            Object[] checked = checkMoveDir(params);
            if (checked[1] != null) return new Object[]{null, checked[1]};
            params = (Map<String, Object>) checked[0];
        } else if (name.equals("loot_container")) {
            Object tagsRaw = params.get("priority_tags");
            List<String> tags = new ArrayList<>();
            if (tagsRaw instanceof List<?> l) for (Object tag : l) tags.add(Conditions.pyStr(tag));
            for (String tag : tags) {
                if (Py.strip(tag).toLowerCase().equals("look")) {
                    tags = new ArrayList<>(List.of("look"));
                    break;
                }
            }
            Object lootCount = params.get("count");
            params = new LinkedHashMap<>();
            if (!tags.isEmpty()) params.put("priority_tags", tags);
            if (lootCount != null) params.put("count", clampInt(lootCount, 20, 1, 20));
        } else if (name.equals("give") || name.equals("take")) {
            // One kind or several, and how many of each (2026-11-28: one bandage when he asked for three).
            Object item = params.get("item");
            String w = item instanceof List<?> l ? String.join(",", l.stream().map(String::valueOf).toList())
                : item instanceof String s0 ? s0 : "";
            w = Py.cut(Py.strip(w), 120).replace(":", " ").replace("|", " ");
            Object count = params.get("count");
            params = new LinkedHashMap<>();
            if (!w.isEmpty() && !w.startsWith("<")) params.put("item", w);
            if (count != null) params.put("count", clampInt(count, 1, 1, 20));
        } else if (name.equals("barricade")) {
            params = new LinkedHashMap<>(Map.of("count", clampInt(params.get("count"), target != null ? 1 : 4, 1, 10),
                "planks", clampInt(params.get("planks"), 2, 1, 4)));
        } else if (name.equals("chop_trees")) {
            params = new LinkedHashMap<>(Map.of("count", clampInt(params.get("count"), 1, 1, 10),
                "tiles", clampInt(params.get("tiles"), 10, 3, 20)));
        } else if (name.equals("garden")) {
            Object task = params.get("task");
            String t = task instanceof String s0 && List.of("all", "harvest", "sow", "water", "dig", "grass").contains(Py.strip(s0).toLowerCase())
                ? Py.strip(s0).toLowerCase() : "all";
            Object seed = params.get("seed");
            String seedText = seed instanceof String s1 ? Py.cut(Py.strip(s1), MAX_ITEM_CHARS).replace(":", " ") : "";
            params = new LinkedHashMap<>();
            params.put("task", t);
            if (!seedText.isEmpty()) params.put("seed", seedText);
            // How many new furrows to dig, or squares of grass to pull up (2026-11-20).
            if (t.equals("dig") || t.equals("grass")) {
                params.put("count", clampInt(step.get("params") instanceof Map<?, ?> m ? m.get("count") : null, 4, 1, 20));
            } else if (!t.equals("all") && step.get("params") instanceof Map<?, ?> m && Py.isNumber(m.get("count"))) {
                // For one task alone, how many plots at most ("plant exactly three"); left out: every plot that needs it.
                params.put("count", clampInt(m.get("count"), 1, 1, 20));
            }
            params.put("tiles", clampInt(step.get("params") instanceof Map<?, ?> m ? m.get("tiles") : null, 10, 3, 20));
        } else if (name.equals("chores")) {
            // Chores at home (2026-12-10): a routine of one job, for now animal care, done whenever it is needed.
            Object task = params.get("task");
            String t = task instanceof String s0 && List.of("all", "water", "feed", "eggs", "milk", "shear", "treat", "clean").contains(Py.strip(s0).toLowerCase())
                ? Py.strip(s0).toLowerCase() : "all";
            Object which = params.get("which");
            String w = which instanceof String s1 ? Py.cut(Py.strip(s1), MAX_ITEM_CHARS).replace(":", " ").replace("|", " ") : "";
            params = new LinkedHashMap<>();
            params.put("job", "animals");
            params.put("task", t);
            if (!w.isEmpty() && !w.startsWith("<")) params.put("which", w);
        } else if (name.equals("tend_animals")) {
            // Animal care (job list, 2026-11-25): one task or all; which animals by a word from their kind.
            Object task = params.get("task");
            String t = task instanceof String s0 && List.of("all", "water", "feed", "eggs", "milk", "shear", "pet", "treat", "clean").contains(Py.strip(s0).toLowerCase())
                ? Py.strip(s0).toLowerCase() : "all";
            Object which = params.get("which");
            String w = which instanceof String s1 ? Py.cut(Py.strip(s1), MAX_ITEM_CHARS).replace(":", " ") : "";
            params = new LinkedHashMap<>();
            params.put("task", t);
            if (!w.isEmpty() && !w.startsWith("<")) params.put("which", w);
            params.put("tiles", clampInt(step.get("params") instanceof Map<?, ?> m ? m.get("tiles") : null, 10, 3, 20));
        } else if (name.equals("haul")) {
            // Hauling (job list, 2026-11-25): from the target (or the floor around her) to "to", in trips.
            Object what = params.get("what");
            String w = what instanceof List<?> l ? String.join(",", l.stream().map(String::valueOf).toList())
                : what instanceof String s0 ? s0 : "";
            w = Py.cut(Py.strip(w), 80).replace(":", " ").replace("|", " ");
            Object to = params.get("to");
            if (!(to instanceof String toS) || Py.strip(toS).isEmpty()) return new Object[]{null, "haul: needs \"to\", where to take it"};
            // "SORT": each thing to where its kind is kept (a sorting job, asked for by players, 2026-12-26).
            boolean sort = Py.strip(toS).equalsIgnoreCase("SORT");
            if (sort) toS = "SORT";
            String why = sort ? null : handles.whyNot(Py.strip(toS), HAUL_TO);
            if (why != null && !why.isEmpty()) return new Object[]{null, "haul: to: " + why};
            params = new LinkedHashMap<>();
            if (!w.isEmpty() && !w.startsWith("<")) params.put("what", w);
            params.put("to", Py.strip(toS));
            if (fromHerself) params.put("mine", true);
            params.put("count", clampInt(step.get("params") instanceof Map<?, ?> m ? m.get("count") : null, 50, 1, 50));
        } else if (name.equals("unbarricade")) {
            // Taking boards down (job list, 2026-11-26): the one named, or all on her floor; count only when said.
            Object count = params.get("count");
            params = new LinkedHashMap<>();
            if (count != null) params.put("count", clampInt(count, 50, 1, 50));
        } else if (name.equals("clean")) {
            // Cleaning (job list, 2026-11-26): the game's Clean Blood and Clean Graffiti.
            Object task = params.get("task");
            String t = task instanceof String s0 && Py.strip(s0).equalsIgnoreCase("graffiti") ? "graffiti" : "blood";
            Object where = params.get("where");
            String w = where instanceof String s1 && Py.strip(s1).equalsIgnoreCase("room") && target == null ? "room" : "building";
            Object count = params.get("count");
            params = new LinkedHashMap<>();
            params.put("task", t);
            params.put("where", w);
            if (count != null) params.put("count", clampInt(count, 50, 1, 50));
        } else if (name.equals("repair")) {
            // Repairs (job list, 2026-11-26): what she carries or wears; item narrows it, clothes for holes only.
            Object item = params.get("item");
            String w = item instanceof String s0 ? Py.cut(Py.strip(s0), 80).replace("|", " ") : "";
            Object count = params.get("count");
            params = new LinkedHashMap<>();
            if (!w.isEmpty() && !w.startsWith("<")) params.put("item", w);
            if (count != null) params.put("count", clampInt(count, 20, 1, 20));
        } else if (name.equals("journal")) {
            // Her journal (2026-11-25): the entry, in her words; one page holds about 1100 characters.
            Object text = params.get("text");
            String w = text instanceof String s0 ? Py.strip(s0) : "";
            if (w.isEmpty() || w.startsWith("<")) return new Object[]{null, "journal: needs \"text\", the entry to write"};
            params = new LinkedHashMap<>();
            params.put("text", Py.cut(plainText(w), 1000));
        } else if (name.equals("media")) {
            // TV and radio (2026-12-14): which, the channel by a word from its name, for how many game minutes.
            Object device = params.get("device");
            String d = device instanceof String s0 && Py.strip(s0).equalsIgnoreCase("radio") ? "radio" : "tv";
            Object channel = params.get("channel");
            String ch = channel instanceof String s1 && !Py.strip(s1).startsWith("<") ? Py.cut(plainText(Py.strip(s1)), 40) : "";
            int minutes = (int) Math.max(10, Math.min(180, Py.toDouble(params.getOrDefault("minutes", 60))));
            params = new LinkedHashMap<>();
            params.put("device", d);
            if (!ch.isEmpty()) params.put("channel", ch);
            params.put("minutes", minutes);
        } else if (name.equals("lights")) {
            // Light switches (job list, electrical, 2026-11-25): on or off, in her room or the whole building.
            Object task = params.get("task");
            String t = task instanceof String s0 && List.of("on", "off").contains(Py.strip(s0).toLowerCase()) ? Py.strip(s0).toLowerCase() : null;
            if (t == null) return new Object[]{null, "lights: task must be on or off"};
            Object where = params.get("where");
            String w = where instanceof String s1 && Py.strip(s1).equalsIgnoreCase("room") && target == null ? "room" : "building";
            // Her own flashlight (2026-12-21), not a switch on a wall.
            if (where instanceof String s2 && Py.strip(s2).toLowerCase().contains("flashlight")) w = "flashlight";
            params = new LinkedHashMap<>();
            params.put("task", t);
            params.put("where", w);
        } else if (name.equals("generator")) {
            // Generators (job list, 2026-11-25): on, off, connect, disconnect, fix, take, move (to a place).
            Object task = params.get("task");
            String t = task instanceof String s0 && List.of("on", "off", "connect", "disconnect", "fix", "take", "move").contains(Py.strip(s0).toLowerCase())
                ? Py.strip(s0).toLowerCase() : null;
            if (t == null) return new Object[]{null, "generator: task must be on, off, connect, disconnect, fix, take or move"};
            Object to = params.get("to");
            params = new LinkedHashMap<>();
            params.put("task", t);
            if (t.equals("move")) {
                if (!(to instanceof String toS) || Py.strip(toS).isEmpty()) return new Object[]{null, "generator: move needs \"to\", where to set it down"};
                String why = handles.whyNot(Py.strip(toS), GENERATOR_TO);
                if (why != null && !why.isEmpty()) return new Object[]{null, "generator: to: " + why};
                params.put("to", Py.strip(toS));
            }
        } else if (name.equals("drop")) {
            // Dropping things where she stands (2026-11-25): what he names, heavy (heaviest first until no heavy
            // load) or everything; count only when he says how many.
            Object item = params.get("item");
            String w = item instanceof List<?> l ? String.join(",", l.stream().map(String::valueOf).toList())
                : item instanceof String s0 ? s0 : "";
            w = Py.cut(Py.strip(w), 200).replace(":", " ").replace("|", " ");
            if (w.isEmpty() || w.startsWith("<")) return new Object[]{null, "drop: needs \"item\", what to drop (a word from its name, heavy, or everything)"};
            Object count = params.get("count");
            params = new LinkedHashMap<>();
            params.put("item", w);
            if (count != null) params.put("count", clampInt(count, 50, 1, 50));
        } else if (name.equals("fuel")) {
            // Siphoning and refuelling (job list, 2026-11-25): fill gas cans from a pump or a vehicle's tank,
            // or pour fuel into a vehicle or a generator.
            Object task = params.get("task");
            String t = task instanceof String s0 && List.of("fill", "refuel").contains(Py.strip(s0).toLowerCase())
                ? Py.strip(s0).toLowerCase() : "fill";
            if (t.equals("refuel") && target == null) {
                return new Object[]{null, "fuel: refuel needs a target, the V or O handle (a generator) to put fuel into"};
            }
            Object count = step.get("params") instanceof Map<?, ?> m ? m.get("count") : null;
            params = new LinkedHashMap<>();
            params.put("task", t);
            // Only when he says how many cans: a default count in her plan read as cans still to fill, and she
            // started the finished job again (2026-11-25).
            if (t.equals("fill") && count != null) params.put("count", clampInt(count, 20, 1, 20));
        } else if (name.equals("slaughter_animals")) {
            // Slaughter and butchering (job list, 2026-11-25): only when he asks; one animal unless he says more.
            Object task = params.get("task");
            String t = task instanceof String s0 && List.of("all", "kill", "butcher").contains(Py.strip(s0).toLowerCase())
                ? Py.strip(s0).toLowerCase() : "all";
            Object which = params.get("which");
            String w = which instanceof String s1 ? Py.cut(Py.strip(s1), MAX_ITEM_CHARS).replace(":", " ") : "";
            params = new LinkedHashMap<>();
            params.put("task", t);
            if (!w.isEmpty() && !w.startsWith("<")) params.put("which", w);
            params.put("count", clampInt(step.get("params") instanceof Map<?, ?> m ? m.get("count") : null, 1, 1, 10));
            params.put("tiles", clampInt(step.get("params") instanceof Map<?, ?> m ? m.get("tiles") : null, 10, 3, 20));
        } else if (name.equals("herd_animals")) {
            // Herding (job list, 2026-11-25): lead on a rope, into the pen, tie up, untie, let go.
            Object task = params.get("task");
            String t = task instanceof String s0 && List.of("lead", "pen", "tie", "untie", "release").contains(Py.strip(s0).toLowerCase())
                ? Py.strip(s0).toLowerCase() : "lead";
            Object which = params.get("which");
            String w = which instanceof String s1 ? Py.cut(Py.strip(s1), MAX_ITEM_CHARS).replace(":", " ") : "";
            params = new LinkedHashMap<>();
            params.put("task", t);
            if (!w.isEmpty() && !w.startsWith("<")) params.put("which", w);
            params.put("count", clampInt(step.get("params") instanceof Map<?, ?> m ? m.get("count") : null, 20, 1, 20));
            params.put("tiles", clampInt(step.get("params") instanceof Map<?, ?> m ? m.get("tiles") : null, 15, 3, 30));
        } else if (name.equals("trap")) {
            // set, check, take or all (job list, 2026-11-21); count: how many of the traps she carries to set.
            Object task = params.get("task");
            String t = task instanceof String s0 && List.of("all", "set", "check", "take").contains(Py.strip(s0).toLowerCase())
                ? Py.strip(s0).toLowerCase() : "all";
            // alive: keep a live catch alive in her arms (only when he wants it; killed by default, 2026-12-14).
            boolean alive = Boolean.TRUE.equals(params.get("alive")) || "true".equals(String.valueOf(params.get("alive")));
            params = new LinkedHashMap<>(Map.of("task", t, "count", clampInt(params.get("count"), 20, 1, 20),
                "tiles", clampInt(params.get("tiles"), 15, 3, 30)));
            if (alive) params.put("alive", true);
        } else if (name.equals("fish")) {
            params = new LinkedHashMap<>(Map.of("count", clampInt(params.get("count"), 3, 1, 10),
                "tiles", clampInt(params.get("tiles"), 20, 5, 30)));
        } else if (name.equals("scrap_furniture") || name.equals("take_furniture")) {
            params = new LinkedHashMap<>(Map.of("count", clampInt(params.get("count"), 1, 1, 10)));
        } else if (name.equals("forage")) {
            params = new LinkedHashMap<>(Map.of("count", clampInt(params.get("count"), 10, 1, 40),
                "tiles", clampInt(params.get("tiles"), 15, 4, 30)));
        } else if (name.equals("craft")) {
            Object what = params.get("recipe");
            String text = what instanceof String s ? Py.cut(Py.strip(s), MAX_ITEM_CHARS) : "";
            if (text.isEmpty()) return new Object[]{null, "craft: needs params.recipe, the thing to make"};
            int count = 1;
            Object n = params.get("count");
            if (n instanceof Number num) count = num.intValue();
            else if (n instanceof String ns && ns.matches("[0-9]+")) count = Integer.parseInt(ns);
            // "all": as many as the materials give (2026-12-17: "saw the logs" became 1 or 4 with nine lying there).
            boolean all = n instanceof String word && word.trim().equalsIgnoreCase("all");
            params = new LinkedHashMap<>();
            params.put("recipe", text);
            if (all) params.put("count", "all");
            else params.put("count", Math.max(1, Math.min(50, count)));
        } else if (name.equals("pick_up")) {
            // How many of that kind (2026-11-26: asked for one of three gas cans, she took all three).
            Object count = params.get("count");
            params = new LinkedHashMap<>();
            if (count != null) params.put("count", clampInt(count, 20, 1, 20));
        } else if (ITEM_MODULES.contains(name)) {
            Object item = params.get("item");
            String text = item instanceof String s ? Py.cut(Py.strip(s), MAX_ITEM_CHARS) : "";
            params = new LinkedHashMap<>();
            if (!text.isEmpty()) params.put("item", text);
        } else {
            params = new LinkedHashMap<>();
        }
        Map<String, Object> interrupt = checkInterrupt(step.get("interrupt"), name, rejections);
        return new Object[]{new Step(name, target, params, interrupt), null};
    }

    /** Punctuation the game's font draws: dashes, curly quotes and the ellipsis made plain, and nothing past Latin-1
     *  (an em dash in her journal, 2026-11-26). */
    static String plainText(String text) {
        String t = text.replace("—", " - ").replace("–", "-").replace("‘", "'").replace("’", "'")
            .replace("“", "\"").replace("”", "\"").replace("…", "...").replace("  ", " ");
        StringBuilder out = new StringBuilder();
        for (char ch : t.toCharArray()) if (ch < 0x100) out.append(ch);
        return out.toString();
    }

    private static int clampInt(Object raw, int otherwise, int least, int most) {
        int n = otherwise;
        if (raw instanceof Number num) n = num.intValue();
        else if (raw instanceof String s && s.matches("[0-9]+")) n = Integer.parseInt(s);
        return Math.max(least, Math.min(most, n));
    }

    @SuppressWarnings("unchecked")
    private static Object[] runnerStep(String name, Map<String, Object> raw) {
        Map<String, Object> params = raw.get("params") instanceof Map ? (Map<String, Object>) raw.get("params") : raw;
        if (name.equals("mark_map")) {
            // A place she knows, put on his map (2026-12-16): its kind, as her prompt lists it.
            Object place = params.get("place");
            if (!(place instanceof String w) || Py.strip(w).isEmpty() || Py.strip(w).startsWith("<")) {
                return new Object[]{null, "mark_map: needs \"place\", the kind of place as listed"};
            }
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("place", Py.cut(plainText(Py.strip(w)), 40));
            return new Object[]{new Step(name, null, p, null), null};
        }
        Object text = params.get("text");
        if (!(text instanceof String s) || Py.strip(s).isEmpty()) return new Object[]{null, name + ": needs text"};
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("text", Py.cutSpoken(Py.strip(s), MAX_SAY_CHARS));
        return new Object[]{new Step(name, null, p, null), null};
    }

    /** {List<String> rules, null} or {null, why}. */
    private static Object[] checkRules(Object raw, Set<String> rules, Map<String, String> places) {
        if (raw == null || (raw instanceof List<?> l0 && l0.isEmpty())) return new Object[]{new ArrayList<String>(), null};
        if (!(raw instanceof List<?> list)) return new Object[]{new ArrayList<String>(), "rules is not a list"};
        List<String> clean = new ArrayList<>();
        for (Object item : list) {
            Matcher m = item instanceof String s ? RULE.matcher(s) : null;
            if (m == null || !m.matches() || !RULES.containsKey(m.group(1))) {
                return new Object[]{new ArrayList<String>(), "unknown rule " + Py.repr(item)};
            }
            String name = m.group(1), arg = m.group(2);
            List<String> kinds = RULES.get(name);
            boolean hasArg = arg != null && !arg.isEmpty();
            if (!kinds.isEmpty() != hasArg) {
                return new Object[]{new ArrayList<String>(), "rule " + name + " " + (!kinds.isEmpty() ? "needs" : "takes no") + " an argument"};
            }
            if (kinds.equals(List.of("player")) && !("player".equals(arg) || "P1".equals(arg))) {
                return new Object[]{new ArrayList<String>(), "rule " + name + " protects only the player"};
            }
            if (!kinds.isEmpty() && (kinds.get(0).equals("area") || kinds.get(0).equals("target")) && !places.containsKey(arg)) {
                return new Object[]{new ArrayList<String>(), "rule " + name + ": unknown place or thing " + Py.repr(arg)};
            }
            if (!rules.contains(name)) return new Object[]{new ArrayList<String>(), "this body cannot keep the rule " + name + " yet"};
            clean.add(hasArg ? name + "(" + arg + ")" : name);
        }
        return new Object[]{clean, null};
    }

    /** {anchor map or null, why or null}. */
    @SuppressWarnings("unchecked")
    static Object[] checkAnchor(Object raw) {
        if (raw == null || (raw instanceof Map<?, ?> m0 && m0.isEmpty())) return new Object[]{null, null};
        if (!(raw instanceof Map<?, ?>) || !(((Map<String, Object>) raw).get("name") instanceof String n)
                || Py.strip(n).isEmpty()) {
            return new Object[]{null, "anchor needs a name"};
        }
        Map<String, Object> a = (Map<String, Object>) raw;
        Object kind = a.getOrDefault("kind", "area");
        Object shape = Py.truthy(a.get("shape")) ? a.get("shape") : "";
        if (!ANCHOR_KINDS.contains(kind)) return new Object[]{null, "anchor: bad kind " + Py.repr(kind)};
        if (!ANCHOR_SHAPES.contains(shape)) return new Object[]{null, "anchor: bad shape " + Py.repr(shape)};
        Object size = a.get("size");
        if (size != null && !(Py.isNumber(size) && 2 <= Py.toDouble(size) && Py.toDouble(size) <= 20)) {
            return new Object[]{null, "anchor: size out of range " + Py.repr(size)};
        }
        Object target = a.get("target");
        if ("object".equals(kind) && !(target instanceof String)) return new Object[]{null, "anchor: an object needs a target handle"};
        List<String> aliases = new ArrayList<>();
        if (a.get("aliases") instanceof List<?> l) for (Object x : l) if (x instanceof String s) aliases.add(s);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", Py.strip((String) a.get("name")));
        out.put("kind", kind);
        out.put("shape", shape);
        out.put("size", size);
        out.put("aliases", aliases);
        out.put("target", target);
        return new Object[]{out, null};
    }

    /** What her chores timetable can hold, by job (2026-12-12/13; LLMNPC_Schedule.JOBS runs them). */
    public static final Map<String, List<String>> ROUTINE_TASKS = new LinkedHashMap<>();
    static {
        ROUTINE_TASKS.put("animals", List.of("all", "feed", "water", "eggs", "milk", "shear", "clean", "treat"));
        ROUTINE_TASKS.put("garden", List.of("all", "water", "harvest", "grass"));
        ROUTINE_TASKS.put("water", List.of("fill"));
        ROUTINE_TASKS.put("generator", List.of("refuel", "on", "off"));
        ROUTINE_TASKS.put("lights", List.of("off", "on"));
        ROUTINE_TASKS.put("traps", List.of("check"));
        ROUTINE_TASKS.put("media", List.of("tv", "radio"));
    }

    /** "routine": {"add": [{"at": "07:00", "job": "animals", "task": "feed", "which": "chicken"}], "remove": ["18:00"],
     *  "clear": true, "rounds": true}: as one line for the game, "clear;rounds=on;add=07:00/animals.feed/chicken;
     *  remove=18:00/", or null. */
    @SuppressWarnings("unchecked")
    static String checkRoutine(Object raw, List<String> rejections) {
        if (raw == null) return null;
        if (!(raw instanceof Map<?, ?> m)) {
            rejections.add("routine must be an object");
            return null;
        }
        Map<String, Object> r = (Map<String, Object>) m;
        List<String> parts = new ArrayList<>();
        if (Boolean.TRUE.equals(r.get("clear"))) parts.add("clear");
        if (r.get("rounds") instanceof Boolean b) parts.add("rounds=" + (b ? "on" : "off"));
        for (String key : new String[]{"add", "remove"}) {
            Object list = r.get(key);
            if (list == null) continue;
            if (!(list instanceof List<?> l)) {
                rejections.add("routine: " + key + " must be a list");
                continue;
            }
            for (Object e : l) {
                String at, task = "", which = "", job = "";
                if (e instanceof String str) {
                    String[] bits = Py.strip(str).split("\\s+", 2);
                    at = bits[0];
                    if (bits.length > 1) task = bits[1];
                } else if (e instanceof Map<?, ?> em) {
                    at = String.valueOf(em.get("at"));
                    task = em.get("task") instanceof String t ? t : "";
                    job = em.get("job") instanceof String j ? Py.strip(j).toLowerCase() : "";
                    which = em.get("which") instanceof String w ? w : "";
                } else {
                    rejections.add("routine: bad " + key + " entry " + Py.repr(e));
                    continue;
                }
                java.util.regex.Matcher time = java.util.regex.Pattern.compile("^(\\d{1,2}):(\\d{2})$").matcher(Py.strip(at));
                if (!time.matches() || Integer.parseInt(time.group(1)) > 23 || Integer.parseInt(time.group(2)) > 59) {
                    rejections.add("routine: time must be HH:MM, not " + Py.repr(at));
                    continue;
                }
                task = Py.strip(task).toLowerCase();
                int dot = task.indexOf('.');
                if (dot > 0) {   // "garden.water"
                    job = task.substring(0, dot);
                    task = task.substring(dot + 1);
                }
                if (job.isEmpty() && !task.isEmpty()) job = "animals";
                if (!job.isEmpty() && !ROUTINE_TASKS.containsKey(job)) {
                    rejections.add("routine: unknown job " + Py.repr(job) + " (one of " + String.join(", ", ROUTINE_TASKS.keySet()) + ")");
                    continue;
                }
                if (key.equals("add") && job.isEmpty()) job = "animals";
                if (key.equals("add") && task.isEmpty()) task = ROUTINE_TASKS.get(job).get(0);
                if (!task.isEmpty() && !ROUTINE_TASKS.get(job).contains(task)) {
                    rejections.add("routine: " + job + " has no task " + Py.repr(task) + " (one of " + String.join(", ", ROUTINE_TASKS.get(job)) + ")");
                    continue;
                }
                String hhmm = String.format("%02d:%s", Integer.parseInt(time.group(1)), time.group(2));
                parts.add(key + "=" + hhmm + "/" + (task.isEmpty() ? "" : job + "." + task) + "/" + Py.strip(which).replaceAll("[;/|]", " "));
            }
        }
        return parts.isEmpty() ? null : String.join(";", parts);
    }

    static String line(Object raw) {
        return raw instanceof String s ? Py.cutSpoken(Py.strip(s), MAX_SAY_CHARS) : "";
    }

    @SuppressWarnings("unchecked")
    private static Object[] validatePhase(Object raw, Handles handles, Set<String> modules, Set<String> rules,
                                          Map<String, String> places, List<String> rejections) {
        if (!(raw instanceof Map<?, ?>) || !(((Map<String, Object>) raw).get("do") instanceof Map)) {
            return new Object[]{null, "phase has no do: " + Py.repr(raw)};
        }
        Map<String, Object> phase = (Map<String, Object>) raw;
        Map<String, Object> d = new LinkedHashMap<>((Map<String, Object>) phase.get("do"));
        Object module = d.containsKey("action") ? d.remove("action") : d.get("module");
        d.put("module", module);
        if (!d.containsKey("params")) {
            Map<String, Object> extra = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : d.entrySet()) {
                if (!List.of("module", "target", "interrupt").contains(e.getKey())) extra.put(e.getKey(), e.getValue());
            }
            if (!extra.isEmpty()) {
                Map<String, Object> rebuilt = new LinkedHashMap<>();
                rebuilt.put("module", d.get("module"));
                rebuilt.put("target", d.get("target"));
                rebuilt.put("params", extra);
                d = rebuilt;
            }
        }
        Object[] checked = validateStep(d, handles, modules, rejections);
        if (checked[0] == null) return checked;
        Step step = (Step) checked[0];
        try {
            Object until = phase.get("until");
            step.until = until != null && !"done".equals(until) ? Conditions.parse(until, places) : null;
        } catch (CondError exc) {
            return new Object[]{null, step.module + ": until: " + exc.getMessage()};
        }
        Object[] r = checkRules(phase.get("rules"), rules, places);
        step.rules = (List<String>) r[0];
        if (r[1] != null) return new Object[]{null, step.module + ": " + r[1]};
        step.onEnterSay = line(phase.get("on_enter_say"));
        step.onExitSay = line(phase.get("on_exit_say"));
        return new Object[]{step, null};
    }

    private static Plan rejected(List<String> rejections, String why, boolean mission) {
        Plan p = new Plan();
        p.rejections = new ArrayList<>(rejections);
        p.rejections.add(why);
        p.mission = mission;
        return p;
    }

    /** cook -> other work -> cook is "put it on, do that while it cooks, come back for it" whether or not she wrote
     *  "leave" on the first: without it the first cook waits at the stove until the food is done (2026-12-23). In a
     *  plan and in a mission's phases alike (the first version sat in the plan path only, and her reply was a mission). */
    private static void cookAndComeBack(List<Step> steps) {
        for (int i = 0; i < steps.size() - 2; i++) {
            if (!"cook".equals(steps.get(i).module) || "cook".equals(steps.get(i + 1).module)) continue;
            for (int j = i + 2; j < steps.size(); j++) {
                if ("cook".equals(steps.get(j).module)) {
                    steps.get(i).params.put("leave", true);
                    steps.get(j).params.remove("leave");
                    break;
                }
            }
        }
    }

    private static Plan validateMission(Map<String, Object> data, Handles handles, Set<String> modules, Set<String> rules,
                                        Map<String, String> places, List<String> rejections) {
        Object rawPhases = data.get("phases");
        if (!(rawPhases instanceof List<?> phases) || phases.isEmpty()) return rejected(rejections, "phases is not a list", true);
        if (phases.size() > MAX_PHASES) {
            return rejected(rejections, "mission has " + phases.size() + " phases, at most " + MAX_PHASES, true);
        }
        List<Step> steps = new ArrayList<>();
        int number = 0;
        for (Object raw : phases) {
            number++;
            Object[] checked = validatePhase(raw, handles, modules, rules, places, rejections);
            if (checked[0] == null) return rejected(rejections, "phase " + number + ": " + checked[1], true);
            steps.add((Step) checked[0]);
        }
        cookAndComeBack(steps);
        Cond abortIf = null;
        if (Py.truthy(data.get("abort_if"))) {
            Object rawAbort = data.get("abort_if");
            if (rawAbort instanceof List) {
                Map<String, Object> wrapped = new LinkedHashMap<>();
                wrapped.put("any", rawAbort);
                rawAbort = wrapped;
            }
            try {
                abortIf = Conditions.parse(rawAbort, places);
            } catch (CondError exc) {
                return rejected(rejections, "abort_if: " + exc.getMessage(), true);
            }
        }
        String say = line(data.get("say"));
        if (say.isEmpty()) say = line(data.get("readback"));
        Object[] anchor = checkAnchor(data.get("anchor"));
        if (anchor[1] != null) rejections.add((String) anchor[1]);
        Plan plan = new Plan();
        plan.steps = steps;
        plan.say = say;
        plan.memoryNote = line(data.get("memory_note"));
        plan.rejections = rejections;
        plan.intent = line(data.get("intent"));
        plan.abortIf = abortIf;
        plan.mission = true;
        plan.anchor = castMap(anchor[0]);
        return plan;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> castMap(Object o) {
        return (Map<String, Object>) o;
    }

    /** Turn raw LLM text into a Plan. Never throws; bad input yields rejections. */
    public static Plan validatePlan(String replyText, Handles handles, Set<String> modules, Set<String> rules,
                                    Map<String, String> places) {
        if (modules == null) modules = MODULES.keySet();
        if (rules == null) rules = Set.of();
        if (places == null) places = Map.of();
        Map<String, Object> data;
        try {
            data = extractJson(replyText);
        } catch (IllegalArgumentException exc) {
            Plan p = new Plan();
            p.rejections.add("broken JSON: " + exc.getMessage());
            return p;
        }
        Object lookupRaw = data.get("lookup");
        String lookup = lookupRaw instanceof String s ? Py.cut(Py.strip(s), MAX_LOOKUP_CHARS) : "";
        if (!lookup.isEmpty() && !data.containsKey("plan") && !data.containsKey("phases")) {
            Plan p = new Plan();
            p.say = line(data.get("say"));
            p.lookup = lookup;
            return p;
        }
        Plan plan = validateData(data, handles, modules, rules, places);
        plan.lookup = lookup;
        plan.face = face(data.get("face"));
        plan.felt = felt(data.get("felt"));
        plan.routine = checkRoutine(data.get("routine"), plan.rejections);
        Object gesture = data.get("gesture");
        if (gesture instanceof String g && GESTURES.contains(Py.strip(g).toLowerCase())) plan.gesture = Py.strip(g).toLowerCase();
        plan.shout = Boolean.TRUE.equals(data.get("shout"));
        plan.join = Boolean.TRUE.equals(data.get("join"));
        List<String> why = new ArrayList<>();
        plan.remember = checkRemember(data, why);
        plan.rejections.addAll(why);
        return plan;
    }

    /** Her gestures: the player's emote wheel (ISEmoteRadialMenu). */
    public static final List<String> GESTURES = List.of("wavehi", "wavebye", "clap", "thumbsup", "thankyou", "insult", "stop",
        "surrender", "thumbsdown", "followme", "comehere", "yes", "no", "shrug", "undecided", "ceasefire", "signalok", "moveout",
        "freeze", "followbehind", "signalfire", "comefront", "salute");

    public static final List<String> FELT = List.of("warm", "neutral", "hurtful", "romantic", "platonic");

    /** How the player's line made her feel, if the reply says one of the known words. */
    public static String felt(Object raw) {
        if (!(raw instanceof String s)) return "";
        String name = Py.strip(s).toLowerCase();
        return FELT.contains(name) ? name : "";
    }

    /** The face a reply names, if it is one the portrait has ("" otherwise: her rules choose). */
    public static String face(Object raw) {
        if (!(raw instanceof String s)) return "";
        String name = Py.strip(s).toLowerCase();
        return FACES.contains(name) || name.equals("loving") ? name : "";
    }

    /**
     * Drop steps one after another, each naming one thing and no count, become one step with the list: "drop those
     * clothes and diaries" came as a drop per garment, and the plan was cut at four (2026-11-27).
     */
    @SuppressWarnings("unchecked")
    static List<Object> mergeDrops(List<?> raw) {
        List<Object> out = new ArrayList<>();
        for (Object o : raw) {
            Map<String, Object> m = o instanceof Map ? (Map<String, Object>) o : null;
            Map<String, Object> p = m != null && m.get("params") instanceof Map ? (Map<String, Object>) m.get("params") : null;
            boolean plainDrop = m != null && "drop".equals(m.get("module")) && p != null && p.get("count") == null
                && (p.get("item") instanceof String || p.get("item") instanceof List);
            Object last = out.isEmpty() ? null : out.get(out.size() - 1);
            Map<String, Object> lm = last instanceof Map ? (Map<String, Object>) last : null;
            Map<String, Object> lp = lm != null && lm.get("params") instanceof Map ? (Map<String, Object>) lm.get("params") : null;
            boolean lastPlainDrop = lm != null && "drop".equals(lm.get("module")) && lp != null && lp.get("count") == null
                && lp.get("item") instanceof List && lm.get("interrupt") == null;
            if (plainDrop && lastPlainDrop && m.get("interrupt") == null) {
                List<Object> items = (List<Object>) lp.get("item");
                if (p.get("item") instanceof List<?> l) items.addAll(l);
                else items.add(p.get("item"));
                continue;
            }
            if (plainDrop) {
                Map<String, Object> copy = new LinkedHashMap<>(m);
                Map<String, Object> params = new LinkedHashMap<>(p);
                List<Object> items = new ArrayList<>();
                if (p.get("item") instanceof List<?> l) items.addAll(l);
                else items.add(p.get("item"));
                params.put("item", items);
                copy.put("params", params);
                out.add(copy);
                continue;
            }
            out.add(o);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> checkRemember(Map<String, Object> data, List<String> why) {
        Object raw = data.get("remember");
        List<Object> items = new ArrayList<>();
        if (raw instanceof Map) items.add(raw);
        else if (raw instanceof List<?> l) items.addAll(l);
        Object note = data.get("memory_note");
        if (note instanceof String s && !Py.strip(s).isEmpty()) {
            Map<String, Object> fact = new LinkedHashMap<>();
            fact.put("kind", "fact");
            fact.put("text", note);
            items.add(fact);
        }
        List<Map<String, Object>> kept = new ArrayList<>();
        for (Object item : items.subList(0, Math.min(MAX_REMEMBER, items.size()))) {
            Map<String, Object> m = item instanceof Map ? (Map<String, Object>) item : null;
            if (m == null || !REMEMBER_KINDS.contains(m.get("kind")) || !(m.get("text") instanceof String t)
                    || Py.strip(t).isEmpty()) {
                why.add(Py.cut("remember: bad item " + Py.repr(item), 120));
                continue;
            }
            String title = m.get("title") instanceof String ts ? ts : "";
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("kind", m.get("kind"));
            out.put("text", Py.cut(Py.strip((String) m.get("text")), MAX_NOTE_CHARS));
            out.put("title", Py.cut(Py.strip(title), 40));
            // The title of the earlier memory this one changes (a new meeting spot over the old one, 2026-11-28).
            if (m.get("replaces") instanceof String rs && !Py.strip(rs).isEmpty()) out.put("replaces", Py.cut(Py.strip(rs), 40));
            kept.add(out);
        }
        return kept;
    }

    private static Plan validateData(Map<String, Object> data, Handles handles, Set<String> modules, Set<String> rules,
                                     Map<String, String> places) {
        List<String> rejections = new ArrayList<>();
        Object v = data.get("v");
        if (!(v == null || (Py.isNumber(v) && Py.toDouble(v) == VERSION))) {
            rejections.add("unknown version: " + Py.repr(v));
        }
        if (data.containsKey("phases")) return validateMission(data, handles, modules, rules, places, rejections);
        if (Boolean.TRUE.equals(data.get("keep_mission"))) {
            Object[] anchor = checkAnchor(data.get("anchor"));
            Plan p = new Plan();
            p.say = line(data.get("say"));
            p.memoryNote = line(data.get("memory_note"));
            p.rejections = rejections;
            if (anchor[1] != null) p.rejections.add((String) anchor[1]);
            p.anchor = castMap(anchor[0]);
            p.routine = checkRoutine(data.get("routine"), p.rejections);
            p.keep = true;
            if (data.get("cue") instanceof String word) {
                List<String> words = Conditions.wordsOf(word);
                if (words.size() == 1) p.cue = words.get(0);
            }
            return p;
        }
        Object rawSteps = data.get("plan");
        if (!(rawSteps instanceof List<?> given)) return rejected(rejections, "plan is not a list", false);
        List<?> list = mergeDrops(given);
        List<Step> steps = new ArrayList<>();
        for (Object raw : list.subList(0, Math.min(MAX_STEPS, list.size()))) {
            Object[] checked = validateStep(raw, handles, modules, rejections);
            if (checked[0] != null) steps.add((Step) checked[0]);
            else rejections.add((String) checked[1]);
        }
        if (list.size() > MAX_STEPS) rejections.add("plan cut to " + MAX_STEPS + " steps from " + list.size());
        cookAndComeBack(steps);
        for (int i = 0; i < steps.size() - 1; i++) {
            Step step = steps.get(i);
            ModuleSpec spec = MODULES.get(step.module);
            if (spec != null && spec.openEnded && step.interrupt.isEmpty()) {
                return rejected(rejections, step.module + " never ends by itself, so in a plan the steps after it start at once: "
                    + "write this as a mission with an until on that phase", false);
            }
        }
        Object say = data.get("say");
        Object note = data.get("memory_note");
        Object[] anchor = checkAnchor(data.get("anchor"));
        if (anchor[1] != null) rejections.add((String) anchor[1]);
        Plan plan = new Plan();
        plan.steps = steps;
        plan.anchor = castMap(anchor[0]);
        plan.routine = checkRoutine(data.get("routine"), rejections);
        plan.say = say instanceof String s ? Py.cutSpoken(Py.strip(s), MAX_SAY_CHARS) : "";
        plan.memoryNote = note instanceof String s ? Py.cut(Py.strip(s), MAX_NOTE_CHARS) : "";
        plan.rejections = rejections;
        return plan;
    }
}
